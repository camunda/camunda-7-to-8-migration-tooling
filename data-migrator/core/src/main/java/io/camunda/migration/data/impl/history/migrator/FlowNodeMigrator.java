/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.history.migrator;

import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_PARENT_FLOW_NODE;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_PROCESS_DEFINITION;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_PROCESS_INSTANCE;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_REQUIRED_FIELD_NULL;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.HISTORY_FLOW_NODE;
import static io.camunda.migration.data.impl.util.ConverterUtil.getNextKey;

import io.camunda.db.rdbms.write.domain.FlowNodeInstanceDbModel;
import io.camunda.migration.data.exception.EntityInterceptorException;
import io.camunda.migration.data.impl.history.C7Entity;
import io.camunda.migration.data.impl.util.SkipReasons;
import io.camunda.migration.data.impl.logging.HistoryMigratorLogs;
import io.camunda.migration.data.impl.persistence.IdKeyMapper;
import java.util.Date;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import org.camunda.bpm.engine.history.HistoricActivityInstance;
import org.springframework.stereotype.Service;

/**
 * Service class responsible for migrating flow node instances from Camunda 7 to Camunda 8.
 */
@Service
public class FlowNodeMigrator extends HistoryEntityMigrator<HistoricActivityInstance, FlowNodeInstanceDbModel> {

  @Override
  public BiConsumer<Consumer<HistoricActivityInstance>, Date> fetchForMigrateHandler() {
    return c7Client::fetchAndHandleHistoricFlowNodes;
  }

  @Override
  public Function<String, HistoricActivityInstance> fetchForRetryHandler() {
    return c7Client::getHistoricActivityInstance;
  }

  @Override
  public IdKeyMapper.TYPE getType() {
    return HISTORY_FLOW_NODE;
  }

  /**
   * Migrates a historic flow node instance from Camunda 7 to Camunda 8.
   *
   * <p>Flow nodes represent individual steps in a process execution (activities, gateways, events, etc.).
   * This method validates that the parent process instance has been migrated before attempting to migrate
   * the flow node instance.
   *
   * <p>The migration process:
   * <ol>
   *   <li>Checks if the flow node should be migrated based on the current mode</li>
   *   <li>Validates the parent process instance exists in C8</li>
   *   <li>Retrieves the process definition key</li>
   *   <li>Converts the C7 flow node to C8 format</li>
   *   <li>Either inserts the flow node or marks it as skipped if dependencies are missing</li>
   * </ol>
   *
   * <p>Skip scenarios:
   * <ul>
   *   <li>Process instance not yet migrated - skipped with {@code SKIP_REASON_MISSING_PROCESS_INSTANCE}</li>
   *   <li>Parent flow node (scope) not yet migrated - skipped with {@code SKIP_REASON_MISSING_PARENT_FLOW_NODE}</li>
   *   <li>Root process instance not yet migrated (when part of a process hierarchy) - skipped with {@code SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE}</li>
   *   <li>Interceptor error during conversion - skipped with the exception message</li>
   * </ul>
   *
   * @param c7FlowNode the historic activity instance from Camunda 7 to be migrated
   * @throws EntityInterceptorException if an error occurs during entity conversion (handled internally, entity marked as skipped)
   */
  @Override
  public MigrationResult migrateTransactionally(HistoricActivityInstance c7FlowNode) {
    var c7FlowNodeId = c7FlowNode.getId();
    if (shouldMigrate(c7FlowNodeId, HISTORY_FLOW_NODE)) {
      HistoryMigratorLogs.migratingHistoricFlowNode(c7FlowNodeId);

      var flowNodeInstanceKey = getNextKey();
      var builder = new FlowNodeInstanceDbModel.FlowNodeInstanceDbModelBuilder();
      builder.flowNodeInstanceKey(flowNodeInstanceKey);

      String c7ProcessInstanceId = c7FlowNode.getProcessInstanceId();
      builder.processDefinitionKey(findProcessDefinitionKey(c7FlowNode.getProcessDefinitionId()));
      var processInstance = findProcessInstanceByC7Id(c7ProcessInstanceId);
      if (processInstance != null) {
        var processInstanceKey = processInstance.processInstanceKey();

        builder.processInstanceKey(processInstanceKey)
            .treePath(generateTreePath(processInstanceKey, flowNodeInstanceKey))
            .endDate(calculateCompletionDateForChild(processInstance.endDate(), c7FlowNode.getEndTime()));

        Long flowNodeScopeKey = resolveFlowNodeScopeKey(c7FlowNode, processInstanceKey);
        if (flowNodeScopeKey != null) {
          builder.flowNodeScopeKey(flowNodeScopeKey);
        }
      }

      String c7RootProcessInstanceId = c7FlowNode.getRootProcessInstanceId();
      Long rootProcessInstanceKey = findRootProcessInstanceKey(c7RootProcessInstanceId);
      if (rootProcessInstanceKey != null) {
        builder.rootProcessInstanceKey(rootProcessInstanceKey)
            .partitionId(partitionSupplier.getPartitionIdByRootProcessInstance(c7RootProcessInstanceId));
      }

      var c7Entity = C7Entity.of(c7FlowNode);
      var skipReasons = new SkipReasons();
      FlowNodeInstanceDbModel dbModel = convert(c7Entity, builder, skipReasons);
      boolean conversionFailed = !skipReasons.isEmpty();

      boolean processInstanceMissing = dbModel.processInstanceKey() == null;
      skipReasons.addIf(processInstanceMissing, SKIP_REASON_MISSING_PROCESS_INSTANCE);
      skipReasons.addIf(dbModel.processDefinitionKey() == null, SKIP_REASON_MISSING_PROCESS_DEFINITION);
      // the parent flow node can only be resolved once the process instance is migrated
      skipReasons.addIf(!processInstanceMissing && dbModel.flowNodeScopeKey() == null, SKIP_REASON_MISSING_PARENT_FLOW_NODE);
      skipReasons.addIf(isMissingRootProcessInstance(dbModel.rootProcessInstanceKey(), c7RootProcessInstanceId,
          c7ProcessInstanceId, processInstanceMissing), SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE);

      if (!conversionFailed) {
        // The built-in FlowNodeTransformer always sets these, but a custom interceptor may null them.
        // C8 enforces them as non-null, so skip rather than write a row Operate cannot read.
        addIfRequiredFieldMissing(skipReasons, "flowNodeInstanceKey", dbModel.flowNodeInstanceKey());
        addIfRequiredFieldMissing(skipReasons, "flowNodeId", dbModel.flowNodeId());
        addIfRequiredFieldMissing(skipReasons, "type", dbModel.type());
        addIfRequiredFieldMissing(skipReasons, "state", dbModel.state());
        addIfRequiredFieldMissing(skipReasons, "processDefinitionId", dbModel.processDefinitionId());
        addIfRequiredFieldMissing(skipReasons, "tenantId", dbModel.tenantId());
      }

      throwIfSkipped(c7Entity, skipReasons);

      c8Client.insertFlowNodeInstance(dbModel);

      return MigrationResult.of(dbModel.flowNodeInstanceKey());
    }

    return null;
  }

  /**
   * Generates a tree path for flow nodes in the format: processInstanceKey/elementInstanceKey
   *
   * @param processInstanceKey the process instance key
   * @param elementInstanceKey the element instance key (flow node)
   * @return the tree path string
   */
  public static String generateTreePath(Long processInstanceKey, Long elementInstanceKey) {
    return processInstanceKey + "/" + elementInstanceKey;
  }

  protected void addIfRequiredFieldMissing(SkipReasons skipReasons, String field, Object value) {
    skipReasons.addIf(value == null, String.format(SKIP_REASON_REQUIRED_FIELD_NULL, field));
  }

  protected Long resolveFlowNodeScopeKey(HistoricActivityInstance c7FlowNode,
                                         Long c8ProcessInstanceKey) {
    var c7ParentActivityInstanceId = c7FlowNode.getParentActivityInstanceId();

    if (c7ParentActivityInstanceId == null) {
      return null;
    } else if (c7ParentActivityInstanceId.equals(c7FlowNode.getProcessInstanceId())) {
      return c8ProcessInstanceKey;
    }

    return dbClient.findC8KeyByC7IdAndType(c7ParentActivityInstanceId, HISTORY_FLOW_NODE);
  }
}

