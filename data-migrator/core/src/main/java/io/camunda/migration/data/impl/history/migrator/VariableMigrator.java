/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.history.migrator;

import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_BELONGS_TO_SKIPPED_TASK;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_PROCESS_INSTANCE;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_SCOPE_KEY;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_UNSUPPORTED_CMMN_VARIABLES;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.HISTORY_FLOW_NODE;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.HISTORY_PROCESS_INSTANCE;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.HISTORY_VARIABLE;

import io.camunda.db.rdbms.config.VendorDatabaseProperties;
import io.camunda.db.rdbms.write.domain.VariableDbModel;
import io.camunda.db.rdbms.write.domain.VariableDbModel.VariableDbModelBuilder;
import io.camunda.migration.data.exception.EntityInterceptorException;
import io.camunda.migration.data.exception.VariableInterceptorException;
import io.camunda.migration.data.impl.history.C7Entity;
import io.camunda.migration.data.impl.history.EntitySkippedException;
import io.camunda.migration.data.impl.util.SkipReasons;
import io.camunda.migration.data.impl.logging.HistoryMigratorLogs;
import io.camunda.migration.data.impl.persistence.IdKeyMapper;
import io.camunda.search.entities.ProcessInstanceEntity;
import java.util.Date;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import org.camunda.bpm.engine.history.HistoricVariableInstance;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Service class responsible for migrating variables from Camunda 7 to Camunda 8.
 */
@Service
public class VariableMigrator extends HistoryEntityMigrator<HistoricVariableInstance, VariableDbModel> {

  @Autowired(required = false)
  protected VendorDatabaseProperties vendorDatabaseProperties;

  @Override
  public BiConsumer<Consumer<HistoricVariableInstance>, Date> fetchForMigrateHandler() {
    return c7Client::fetchAndHandleHistoricVariables;
  }

  @Override
  public Function<String, HistoricVariableInstance> fetchForRetryHandler() {
    return c7Client::getHistoricVariableInstance;
  }

  @Override
  public IdKeyMapper.TYPE getType() {
    return HISTORY_VARIABLE;
  }

  /**
   * Migrates a historic variable instance from Camunda 7 to Camunda 8.
   *
   * <p>Variables can be scoped to either:
   * <ul>
   *   <li>A user task (taskId != null)</li>
   *   <li>A process instance with optional activity instance scope</li>
   * </ul>
   *
   * <p>This method validates that all parent entities (process instance, task, activity instance)
   * have been migrated before attempting to migrate the variable.
   *
   * <p>Skip scenarios:
   * <ul>
   *   <li>Process instance not yet migrated - skipped with {@code SKIP_REASON_MISSING_PROCESS_INSTANCE}</li>
   *   <li>User task not yet migrated (for task-scoped variables) - skipped with {@code SKIP_REASON_BELONGS_TO_SKIPPED_TASK}</li>
   *   <li>Scope key missing (flow node or process instance) - skipped with {@code SKIP_REASON_MISSING_SCOPE_KEY}</li>
   *   <li>Root process instance not yet migrated - skipped with {@code SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE}</li>
   *   <li>Interceptor error during conversion - skipped with the exception message</li>
   * </ul>
   *
   * @param c7Variable the historic variable instance from Camunda 7 to be migrated
   * @throws EntityInterceptorException if an error occurs during entity conversion (handled internally, entity marked as skipped)
   * @throws VariableInterceptorException if an error occurs during variable interception (handled internally, entity marked as skipped)
   */
  @Override
  public MigrationResult migrateTransactionally(HistoricVariableInstance c7Variable) {
    String c7VariableId = c7Variable.getId();
    if (shouldMigrate(c7VariableId, HISTORY_VARIABLE)) {
      HistoryMigratorLogs.migratingHistoricVariable(c7VariableId);

      if (c7Variable.getCaseInstanceId() != null) {
        throw new EntitySkippedException(c7Variable, SKIP_REASON_UNSUPPORTED_CMMN_VARIABLES);
      }

      var skipReasons = new SkipReasons();
      var builder = new VariableDbModelBuilder();

      String c7ProcessInstanceId = c7Variable.getProcessInstanceId();
      if (c7ProcessInstanceId != null && isMigrated(c7ProcessInstanceId, HISTORY_PROCESS_INSTANCE)) {
        ProcessInstanceEntity processInstance = findProcessInstanceByC7Id(c7ProcessInstanceId, skipReasons);
        if (processInstance != null) {
          builder.processInstanceKey(processInstance.processInstanceKey());
        }
      }

      String c7RootProcessInstanceId = c7Variable.getRootProcessInstanceId();
      Long rootProcessInstanceKey = findRootProcessInstanceKey(c7RootProcessInstanceId, skipReasons);
      if (rootProcessInstanceKey != null) {
        builder.rootProcessInstanceKey(rootProcessInstanceKey)
            .partitionId(partitionSupplier.getPartitionIdByRootProcessInstance(c7RootProcessInstanceId));
      }

      String activityInstanceId = c7Variable.getActivityInstanceId();
      if (isMigrated(activityInstanceId, HISTORY_FLOW_NODE) || isMigrated(activityInstanceId, HISTORY_PROCESS_INSTANCE)) {
        Long scopeKey = findScopeKey(activityInstanceId);
        if (scopeKey != null) {
          builder.scopeKey(scopeKey)
              .elementInstanceKey(scopeKey);
        }
      }

      var c7Entity = C7Entity.of(c7Variable);
      VariableDbModel dbModel = convertAndTruncateDbModel(c7Variable, builder, skipReasons);

      boolean processInstanceMissing = dbModel.processInstanceKey() == null;
      skipReasons.addIf(processInstanceMissing, SKIP_REASON_MISSING_PROCESS_INSTANCE);

      // the scope (flow node or process instance) can only be migrated once the process instance is migrated
      if (!processInstanceMissing && dbModel.scopeKey() == null) {
        skipReasons.add(c7Variable.getTaskId() != null ? SKIP_REASON_BELONGS_TO_SKIPPED_TASK : SKIP_REASON_MISSING_SCOPE_KEY);
      }

      skipReasons.addIf(isMissingRootProcessInstance(dbModel.rootProcessInstanceKey(), c7RootProcessInstanceId,
          c7ProcessInstanceId, processInstanceMissing), SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE);

      throwIfSkipped(c7Entity, skipReasons);

      c8Client.insertVariable(dbModel);

      return MigrationResult.of(dbModel.variableKey());
    }

    return null;
  }

  protected @NonNull VariableDbModel convertAndTruncateDbModel(HistoricVariableInstance c7Variable,
                                                             VariableDbModelBuilder builder,
                                                             SkipReasons skipReasons) {
    VariableDbModel dbModel = convert(C7Entity.of(c7Variable), builder, skipReasons);
    return dbModel.truncateValue(vendorDatabaseProperties.variableValuePreviewSize(),
        vendorDatabaseProperties.charColumnMaxBytes());
  }

  protected Long findScopeKey(String instanceId) {
    Long key = findFlowNodeInstanceKey(instanceId);
    if (key != null) {
      return key;
    }

    return dbClient.findC8KeyByC7IdAndType(instanceId, HISTORY_PROCESS_INSTANCE);
  }

}

