/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.history.migrator;

import static io.camunda.migration.data.constants.MigratorConstants.LEGACY_ID_VAR_NAME;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_PARENT_FLOW_NODE;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_PARENT_PROCESS_INSTANCE;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_PROCESS_DEFINITION;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE_LEGACY_DATA;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.logInsertLegacyIdAsVariable;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.HISTORY_FLOW_NODE;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.HISTORY_PROCESS_INSTANCE;
import static io.camunda.migration.data.impl.util.ConverterUtil.getNextKey;

import io.camunda.db.rdbms.write.domain.ProcessInstanceDbModel;
import io.camunda.db.rdbms.write.domain.ProcessInstanceDbModel.ProcessInstanceDbModelBuilder;
import io.camunda.db.rdbms.write.domain.VariableDbModel;
import io.camunda.migration.data.exception.EntityInterceptorException;
import io.camunda.migration.data.exception.VariableInterceptorException;
import io.camunda.migration.data.impl.history.C7Entity;
import io.camunda.migration.data.impl.logging.HistoryMigratorLogs;
import io.camunda.migration.data.impl.persistence.IdKeyMapper;
import io.camunda.migration.data.impl.util.SkipReasons;
import io.camunda.search.entities.ProcessInstanceEntity;
import java.util.Date;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.Objects;
import org.camunda.bpm.engine.history.HistoricActivityInstance;
import org.camunda.bpm.engine.history.HistoricProcessInstance;
import org.springframework.stereotype.Service;

/**
 * Service class responsible for migrating process instances from Camunda 7 to Camunda 8.
 */
@Service
public class ProcessInstanceMigrator extends HistoryEntityMigrator<HistoricProcessInstance, ProcessInstanceDbModel> {

  @Override
  public BiConsumer<Consumer<HistoricProcessInstance>, Date> fetchForMigrateHandler() {
    return c7Client::fetchAndHandleHistoricProcessInstances;
  }

  @Override
  public Function<String, HistoricProcessInstance> fetchForRetryHandler() {
    return c7Client::getHistoricProcessInstance;
  }

  @Override
  public IdKeyMapper.TYPE getType() {
    return HISTORY_PROCESS_INSTANCE;
  }

  /**
   * Migrates a historic process instance from Camunda 7 to Camunda 8.
   *
   * <p>This method handles the migration of process instances, including their parent-child relationships.
   * The migration process follows these steps:
   * <ol>
   *   <li>Checks if the process instance should be migrated based on the current mode</li>
   *   <li>Configures the process instance builder with keys, parent/root relationships, dates, and the number
   *   of open incidents</li>
   *   <li>Creates entity conversion context for interceptor processing</li>
   *   <li>Converts the C7 process instance to C8 format</li>
   *   <li>Validates dependencies and either inserts or marks as skipped</li>
   * </ol>
   *
   * <p>Skip scenarios (all applicable reasons are collected and reported together):
   * <ul>
   *   <li>Process definition not yet migrated - skipped with {@code SKIP_REASON_MISSING_PROCESS_DEFINITION}</li>
   *   <li>Parent process instance not yet migrated (for call activities/sub-processes) - skipped with {@code SKIP_REASON_MISSING_PARENT_PROCESS_INSTANCE}</li>
   *   <li>Root process instance not yet migrated (when part of a process hierarchy) - skipped with {@code SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE}</li>
   *   <li>Interceptor error during conversion - skipped with the exception message</li>
   * </ul>
   *
   * @param c7ProcessInstance the historic process instance from Camunda 7 to be migrated
   * @throws EntityInterceptorException if an error occurs during entity conversion (handled internally, entity marked as skipped)
   * @throws VariableInterceptorException if an error occurs during variable interception (handled internally, entity marked as skipped)
   */
  @Override
  public MigrationResult migrateTransactionally(HistoricProcessInstance c7ProcessInstance) {
    String c7ProcessInstanceId = c7ProcessInstance.getId();
    if (shouldMigrate(c7ProcessInstanceId, HISTORY_PROCESS_INSTANCE)) {
      HistoryMigratorLogs.migratingProcessInstance(c7ProcessInstanceId);
      var skipReasons = new SkipReasons();
      Long processDefinitionKey = findProcessDefinitionKey(c7ProcessInstance.getProcessDefinitionId(), skipReasons);

      var builder = new ProcessInstanceDbModelBuilder();

      Long processInstanceKey = getNextKey();
      builder.processInstanceKey(processInstanceKey);

      Long rootProcessInstanceKey = null;

      String c7RootProcessInstanceId = c7ProcessInstance.getRootProcessInstanceId();

      String c7SuperProcessInstanceId = c7ProcessInstance.getSuperProcessInstanceId();
      if (c7SuperProcessInstanceId != null) {
        ProcessInstanceEntity parentInstance = findProcessInstanceByC7Id(c7SuperProcessInstanceId, skipReasons);
        if (parentInstance != null) {
          Long parentProcessInstanceKey = parentInstance.processInstanceKey();
          builder.parentProcessInstanceKey(parentProcessInstanceKey);
          resolveParentFlowNodeInstanceKey(builder, c7SuperProcessInstanceId, c7ProcessInstanceId);
        }
      }

      if (c7RootProcessInstanceId != null && c7RootProcessInstanceId.equals(c7ProcessInstanceId)) {
        builder.rootProcessInstanceKey(processInstanceKey);

        int partitionId = partitionSupplier.getRandomPartitionId();
        builder.partitionId(partitionId);

      } else if (c7RootProcessInstanceId != null && isMigrated(c7RootProcessInstanceId, HISTORY_PROCESS_INSTANCE)) {
        int partitionId = partitionSupplier.getPartitionIdByRootProcessInstance(c7RootProcessInstanceId);
        builder.partitionId(partitionId);

        ProcessInstanceEntity rootProcessInstance = findProcessInstanceByC7Id(c7RootProcessInstanceId, skipReasons);
        if (rootProcessInstance != null) {
          rootProcessInstanceKey = rootProcessInstance.processInstanceKey();
          builder.rootProcessInstanceKey(rootProcessInstance.processInstanceKey());
        }
      }

      if (processDefinitionKey != null) {
        builder.processDefinitionKey(processDefinitionKey);
      }

      Date c7EndTime = c7ProcessInstance.getEndTime();
      var c8EndTime = calculateEndDate(c7EndTime);
      var c8HistoryCleanupDate = calculateHistoryCleanupDate(c8EndTime, c7ProcessInstance.getRemovalTime());

      builder
          .historyCleanupDate(c8HistoryCleanupDate)
          .endDate(c8EndTime)
          .treePath(generateTreepath(rootProcessInstanceKey, processInstanceKey))
          .numIncidents(countOpenIncidents(c7ProcessInstanceId));

      var c7Entity = C7Entity.of(c7ProcessInstance);
      ProcessInstanceDbModel dbModel = convert(c7Entity, builder, skipReasons);

      skipReasons.addIf(dbModel.processDefinitionKey() == null, SKIP_REASON_MISSING_PROCESS_DEFINITION);

      boolean parentProcessInstanceMissing = false;
      if (c7SuperProcessInstanceId != null) {
        parentProcessInstanceMissing = dbModel.parentProcessInstanceKey() == null;
        skipReasons.addIf(parentProcessInstanceMissing, SKIP_REASON_MISSING_PARENT_PROCESS_INSTANCE);
        // the parent flow node can only be resolved once the parent process instance is migrated
        skipReasons.addIf(!parentProcessInstanceMissing && dbModel.parentElementInstanceKey() == null,
            SKIP_REASON_MISSING_PARENT_FLOW_NODE);
      }

      if (c7RootProcessInstanceId == null) {
        skipReasons.add(SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE_LEGACY_DATA);
      } else {
        skipReasons.addIf(isMissingRootProcessInstance(dbModel.rootProcessInstanceKey(), c7RootProcessInstanceId,
            c7SuperProcessInstanceId, parentProcessInstanceMissing), SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE);
      }

      throwIfSkipped(c7Entity, skipReasons);

      c8Client.insertProcessInstance(dbModel);
      insertLegacyIdAsVariable(dbModel, c7ProcessInstanceId);
      if (dbModel.tags() != null && !dbModel.tags().isEmpty()) {
        c8Client.insertProcessInstanceTags(dbModel);
      }

      return MigrationResult.of(dbModel.processInstanceKey(), dbModel.partitionId());
    }
    return null;
  }

  /**
   * Counts the incidents of the process instance that are still open in Camunda 7.
   *
   * <p>Like {@code NUM_INCIDENTS} in Camunda 8, the count only covers unresolved incidents, so
   * {@code hasIncident} is {@code true} only for instances that were blocked by an incident at
   * migration time. Instances that completed or were terminated in Camunda 7 have no open
   * incidents and get {@code 0}. Incidents of called sub-process instances are not included.
   *
   * @param c7ProcessInstanceId the historic process instance ID from Camunda 7
   * @return the number of open incidents
   */
  protected int countOpenIncidents(String c7ProcessInstanceId) {
    return Math.toIntExact(c7Client.countOpenHistoricIncidents(c7ProcessInstanceId));
  }

  /**
   * Finds and sets the parent flow node instance key for a process instance.
   *
   * @param builder the process instance builder
   * @param c7SuperProcessInstanceId the historic parent process instance ID from Camunda 7
   * @param c7ProcessInstanceId the historic process instance ID from Camunda 7
   */
  protected void resolveParentFlowNodeInstanceKey(
      ProcessInstanceDbModel.ProcessInstanceDbModelBuilder builder,
      String c7SuperProcessInstanceId,
      String c7ProcessInstanceId) {
    HistoricActivityInstance callActivity =
        c7Client.findCallActivityByCalledProcessInstanceId(c7SuperProcessInstanceId, c7ProcessInstanceId);

    if (callActivity != null && isMigrated(callActivity.getId(), HISTORY_FLOW_NODE)) {
      Long parentFlowNodeInstanceKey = dbClient.findC8KeyByC7IdAndType(callActivity.getId(), HISTORY_FLOW_NODE);
      if (parentFlowNodeInstanceKey != null) {
        builder.parentElementInstanceKey(parentFlowNodeInstanceKey);
      }
    }
  }

  /**
   * Generates a tree path for process instances in the format:
   *    PI_rootProcessInstanceKey/PI_processInstanceKey or
   *    PI_processInstanceKey if this instance is the root of the hierarchy
   *
   * @param rootProcessInstanceKey the root process instance key
   * @param processInstanceKey the process instance key
   * @return the tree path string
   */
  public static String generateTreepath(Long rootProcessInstanceKey, Long processInstanceKey) {
    return rootProcessInstanceKey == null || Objects.equals(rootProcessInstanceKey, processInstanceKey) ?
        "PI_" + processInstanceKey :
        "PI_" + rootProcessInstanceKey + "/PI_" + processInstanceKey;
  }

  /**
   * Inserts the legacy Camunda 7 process instance ID as a variable in Camunda 8 for traceability.
   *
   * <p>This method creates a variable with a predefined name (LEGACY_ID_VAR_NAME) and the value of the C7 process instance ID.
   * The variable is associated with the migrated process instance and is stored in the same partition as C7 history data for consistency.
   *
   * @param dbModel the database model of the migrated process instance
   * @param c7ProcessInstanceId the Camunda 7 process instance ID to be stored as a variable
   */
  protected void insertLegacyIdAsVariable(ProcessInstanceDbModel dbModel, String c7ProcessInstanceId) {
    var varBuilder = new VariableDbModel.VariableDbModelBuilder();
    varBuilder.variableKey(getNextKey())
        .rootProcessInstanceKey(dbModel.rootProcessInstanceKey())
        .processInstanceKey(dbModel.processInstanceKey())
        .processDefinitionId(dbModel.processDefinitionId())
        .name(LEGACY_ID_VAR_NAME)
        .value(String.format("\"%s\"", c7ProcessInstanceId))
        .elementInstanceKey(dbModel.processInstanceKey())
        .scopeKey(dbModel.processInstanceKey())
        .partitionId(dbModel.partitionId())
        .tenantId(dbModel.tenantId());
    c8Client.insertVariable(varBuilder.build());
    logInsertLegacyIdAsVariable(c7ProcessInstanceId);
  }

}

