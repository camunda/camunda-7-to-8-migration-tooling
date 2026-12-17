/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data;

import static io.camunda.migration.data.MigratorMode.LIST_MIGRATED;
import static io.camunda.migration.data.MigratorMode.LIST_SKIPPED;
import static io.camunda.migration.data.MigratorMode.MIGRATE;
import static io.camunda.migration.data.MigratorMode.RETRY_SKIPPED;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.RUNTIME_PROCESS_INSTANCE;

import io.camunda.client.api.response.ActivatedJob;
import io.camunda.migration.data.impl.BatchedTransaction;
import io.camunda.migration.data.impl.DataSourceRegistry;
import io.camunda.migration.data.config.property.MigratorProperties;
import io.camunda.migration.data.exception.VariableInterceptorException;
import io.camunda.migration.data.impl.RuntimeValidator;
import io.camunda.migration.data.impl.VariableService;
import io.camunda.migration.data.impl.clients.C7Client;
import io.camunda.migration.data.impl.clients.C8Client;
import io.camunda.migration.data.impl.clients.DbClient;
import io.camunda.migration.data.impl.logging.RuntimeMigratorLogs;
import io.camunda.migration.data.impl.model.FlowNode;
import io.camunda.migration.data.impl.model.FlowNodeActivation;
import io.camunda.migration.data.impl.persistence.IdKeyDbModel;
import io.camunda.migration.data.impl.util.C7Utils;
import io.camunda.migration.data.impl.util.ExceptionUtils;
import io.camunda.migration.data.impl.util.PrintUtils;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.camunda.bpm.engine.runtime.ActivityInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
public class RuntimeMigrator {

  @Autowired
  protected C7Client c7Client;

  @Autowired
  protected C8Client c8Client;

  @Autowired
  protected DbClient dbClient;

  @Autowired
  protected VariableService variableService;

  @Autowired
  protected RuntimeValidator runtimeValidator;

  @Autowired
  protected MigratorProperties migratorProperties;

  @Autowired
  protected DataSourceRegistry dataSourceRegistry;

  protected MigratorMode mode = MIGRATE;

  public void start() {
    try {
      ExceptionUtils.setContext(ExceptionUtils.ExceptionContext.RUNTIME);
      if (LIST_SKIPPED.equals(mode)) {
        PrintUtils.printSkippedInstancesHeader(dbClient.countSkippedByType(TYPE.RUNTIME_PROCESS_INSTANCE),
          TYPE.RUNTIME_PROCESS_INSTANCE);
        dbClient.listSkippedEntitiesByType(TYPE.RUNTIME_PROCESS_INSTANCE);
      } else if (LIST_MIGRATED.equals(mode)) {
        PrintUtils.printMigratedMappingsHeader(dbClient.countMigratedByType(TYPE.RUNTIME_PROCESS_INSTANCE),
          TYPE.RUNTIME_PROCESS_INSTANCE);
        dbClient.listMigratedMappingsByType(TYPE.RUNTIME_PROCESS_INSTANCE);
      } else {
        migrate();
      }
    } finally {
      ExceptionUtils.clearContext();
    }
  }

  protected void migrate() {
    try (BatchedTransaction batch = dataSourceRegistry.createMigratorBatchedTransaction(migratorProperties.getBatchSize())) {
      fetchProcessInstancesToMigrate(c7ProcessInstance -> batch.execute(() -> {
        String c7ProcessInstanceId = c7ProcessInstance.getC7Id();
        Date createTime = c7ProcessInstance.getCreateTime();
        String skipReason = getSkipReason(c7ProcessInstanceId);
        if (skipReason == null && shouldStartProcessInstance(c7ProcessInstanceId)) {
          startProcessInstance(c7ProcessInstanceId, createTime);
        } else if (isUnknown(c7ProcessInstanceId)) {
          dbClient.insert(c7ProcessInstanceId, (Long) null, createTime, TYPE.RUNTIME_PROCESS_INSTANCE, skipReason);
        } else {
          dbClient.updateSkipReason(c7ProcessInstanceId, TYPE.RUNTIME_PROCESS_INSTANCE, skipReason);
        }
      }));
      batch.commit();
    }

    activateMigratorJobs();
  }

  protected String getSkipReason(String c7ProcessInstanceId) {
    try {
      runtimeValidator.validateProcessInstanceState(c7ProcessInstanceId);
      return null;
    } catch (IllegalStateException e) {
      RuntimeMigratorLogs.skippingProcessInstanceValidationError(c7ProcessInstanceId, e.getMessage());
      return e.getMessage();
    }
  }

  protected boolean shouldStartProcessInstance(String c7ProcessInstanceId) {
    return RETRY_SKIPPED.equals(mode) || isUnknown(c7ProcessInstanceId);
  }

  protected boolean isUnknown(String c7ProcessInstanceId) {
    return MIGRATE.equals(mode) && !dbClient.checkExistsByC7IdAndType(c7ProcessInstanceId, RUNTIME_PROCESS_INSTANCE);
  }

  protected void startProcessInstance(String c7ProcessInstanceId, Date createTime) {
    RuntimeMigratorLogs.startingNewC8ProcessInstance(c7ProcessInstanceId);

    try {
      Long processInstanceKey = startNewProcessInstance(c7ProcessInstanceId);
      RuntimeMigratorLogs.startedC8ProcessInstance(processInstanceKey);

      if (processInstanceKey != null) {
        cancelOnRollback(c7ProcessInstanceId, processInstanceKey);
        saveRecord(c7ProcessInstanceId, createTime, processInstanceKey);
      }
    } catch (VariableInterceptorException e) {
      handleVariableInterceptorException(e, c7ProcessInstanceId, createTime);
    }
  }

  /**
   * Creating a C8 process instance is not part of the migrator transaction. When the transaction that
   * should store the mapping is rolled back, the C8 process instance is canceled so that the C7 process
   * instance can be migrated again without creating a duplicate. When the outcome of the transaction is
   * unknown, the affected instance is reported for manual reconciliation instead.
   */
  protected void cancelOnRollback(String c7ProcessInstanceId, Long processInstanceKey) {
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      return;
    }

    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
      @Override
      public void afterCompletion(int status) {
        if (status == STATUS_ROLLED_BACK) {
          cancelProcessInstance(c7ProcessInstanceId, processInstanceKey);
        } else if (status != STATUS_COMMITTED) {
          // the mapping may or may not have been stored, so canceling could revert a successful migration
          RuntimeMigratorLogs.unknownTransactionOutcome(processInstanceKey, c7ProcessInstanceId);
        }
      }
    });
  }

  protected void cancelProcessInstance(String c7ProcessInstanceId, Long processInstanceKey) {
    RuntimeMigratorLogs.cancelingProcessInstanceAfterRollback(processInstanceKey, c7ProcessInstanceId);
    try {
      c8Client.cancelProcessInstance(processInstanceKey);
    } catch (RuntimeException e) {
      RuntimeMigratorLogs.failedToCancelProcessInstanceAfterRollback(processInstanceKey, c7ProcessInstanceId, e);
    }
  }

  protected void handleVariableInterceptorException(VariableInterceptorException e, String c7ProcessInstanceId, Date createTime) {
    RuntimeMigratorLogs.skippingProcessInstanceVariableError(c7ProcessInstanceId, e.getMessage());
    RuntimeMigratorLogs.stacktrace(e);

    if (MIGRATE.equals(mode)) {
      dbClient.insert(c7ProcessInstanceId, (Long) null, createTime, TYPE.RUNTIME_PROCESS_INSTANCE, e.getMessage());
    } else if (RETRY_SKIPPED.equals(mode)) {
      dbClient.updateSkipReason(c7ProcessInstanceId, TYPE.RUNTIME_PROCESS_INSTANCE, e.getMessage());
    }
  }

  protected void saveRecord(String c7ProcessInstanceId, Date createTime, Long processInstanceKey) {
    if (RETRY_SKIPPED.equals(mode)) {
      dbClient.updateC8KeyByC7IdAndType(c7ProcessInstanceId, processInstanceKey, TYPE.RUNTIME_PROCESS_INSTANCE);
    } else if (MIGRATE.equals(mode)) {
      dbClient.insert(c7ProcessInstanceId, processInstanceKey, createTime, TYPE.RUNTIME_PROCESS_INSTANCE);
    }
  }

  protected void fetchProcessInstancesToMigrate(Consumer<IdKeyDbModel> storeMappingConsumer) {
    RuntimeMigratorLogs.fetchingProcessInstances();

    if (RETRY_SKIPPED.equals(mode)) {
      dbClient.fetchAndHandleSkippedForType(TYPE.RUNTIME_PROCESS_INSTANCE, storeMappingConsumer);
    } else {
      RuntimeMigratorLogs.fetchingLatestCreateTime();
      Date latestCreateTime = dbClient.findLatestCreateTimeByType(TYPE.RUNTIME_PROCESS_INSTANCE);
      RuntimeMigratorLogs.latestCreateTime(latestCreateTime);

      c7Client.fetchAndHandleHistoricRootProcessInstances(storeMappingConsumer, latestCreateTime);
    }
  }

  protected Long startNewProcessInstance(String c7ProcessInstanceId) throws VariableInterceptorException {
    var processInstance = c7Client.getProcessInstance(c7ProcessInstanceId);
    if (processInstance != null) {
      String bpmnProcessId = processInstance.getProcessDefinitionKey();

      // Ensure all variables are fetched and can be transformed before starting the new instance
      Map<String, Object> globalVariables = variableService.getGlobalVariables(c7ProcessInstanceId);

      return c8Client.createProcessInstance(bpmnProcessId, processInstance.getTenantId(), globalVariables,
          processInstance.getBusinessKey())
          .getProcessInstanceKey();
    } else {
      RuntimeMigratorLogs.processInstanceNotExists(c7ProcessInstanceId);
      return null;
    }
  }

  protected void activateMigratorJobs() {
    RuntimeMigratorLogs.activatingMigratorJobs();
    List<ActivatedJob> migratorJobs;
    do {
      migratorJobs = c8Client.activateJobs(migratorProperties.getJobActivationType());

      RuntimeMigratorLogs.migratorJobsFound(migratorJobs.size());

      migratorJobs.forEach(job -> {
        boolean externallyStarted = variableService.isExternallyStartedJob(job);
        if (!externallyStarted) {
          String c7Id = variableService.getC7IdFromJob(job);
          var activityInstanceTree = c7Client.getActivityInstance(c7Id);

          RuntimeMigratorLogs.collectingActiveDescendantActivities(activityInstanceTree.getActivityId());
          Map<String, FlowNode> activityInstanceMap = C7Utils.getActiveActivityIdsById(
              activityInstanceTree, new LinkedHashMap<>());
          RuntimeMigratorLogs.foundActiveActivitiesToActivate(activityInstanceMap.size());
          Map<String, Map<String, Map<String, Object>>> scopedVariablesByActivityInstanceId =
              getSubprocessScopeVariablesByActivityInstanceId(activityInstanceTree, activityInstanceMap);

          long processInstanceKey = job.getProcessInstanceKey();
          List<FlowNodeActivation> flowNodeActivations = activityInstanceMap.entrySet().stream()
              .filter(entry -> {
                FlowNode flowNode = entry.getValue();
                if (runtimeValidator.isNotActivatedInC8(flowNode)) {
                  RuntimeMigratorLogs.notActivatingJoiningParallelGateway(flowNode.activityId(), processInstanceKey, c7Id);
                  return false;
                }
                return true;
              })
              .map(entry -> {
                String activityInstanceId = entry.getKey();
                FlowNode flowNode = entry.getValue();

                Map<String, Object> localVariables = variableService.getLocalVariables(activityInstanceId, flowNode.subProcessInstanceId());
                String activityId = flowNode.activityId();
                return new FlowNodeActivation(activityId, localVariables,
                    scopedVariablesByActivityInstanceId.getOrDefault(activityInstanceId, Map.of()));
              })
              .collect(Collectors.toList());

          long elementInstanceKey = job.getElementInstanceKey();
          c8Client.modifyProcessInstance(processInstanceKey, elementInstanceKey, flowNodeActivations);
          // no need to complete the job since the modification canceled the migrator job in the start event
        } else {
          RuntimeMigratorLogs.externallyStartedProcessInstance(job.getProcessInstanceKey());
        }
      });

    } while (!migratorJobs.isEmpty());
  }

  protected Map<String, Map<String, Map<String, Object>>> getSubprocessScopeVariablesByActivityInstanceId(
      ActivityInstance activityInstanceTree, Map<String, FlowNode> activityInstanceMap) {
    Map<String, Map<String, Map<String, Object>>> variablesByActivityInstanceId = new HashMap<>();
    collectSubprocessScopeVariables(activityInstanceTree, activityInstanceMap, variablesByActivityInstanceId);
    return variablesByActivityInstanceId;
  }

  protected void collectSubprocessScopeVariables(
      ActivityInstance activityInstance,
      Map<String, FlowNode> activityInstanceMap,
      Map<String, Map<String, Map<String, Object>>> variablesByActivityInstanceId) {
    for (ActivityInstance child : activityInstance.getChildActivityInstances()) {
      if (C7Utils.SUB_PROCESS_ACTIVITY_TYPE.equals(child.getActivityType())) {
        String activationId = C7Utils.findFirstActivatableActivityInstanceId(
            child, activityInstanceMap, flowNode -> !runtimeValidator.isNotActivatedInC8(flowNode));
        if (activationId != null) {
          Map<String, Object> variables = variableService.getLocalVariables(child.getId(), null);
          if (!variables.isEmpty()) {
            variablesByActivityInstanceId.computeIfAbsent(activationId, key -> new HashMap<>())
                .put(child.getActivityId(), variables);
          }
        }
      }
      collectSubprocessScopeVariables(child, activityInstanceMap, variablesByActivityInstanceId);
    }
  }

  public void setMode(MigratorMode mode) {
    this.mode = mode;
  }

}
