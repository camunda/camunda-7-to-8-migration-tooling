/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.clients;

import static io.camunda.migration.data.impl.logging.C7ClientLogs.FAILED_TO_FETCH_ACTIVITY_INSTANCE;
import static io.camunda.migration.data.impl.logging.C7ClientLogs.FAILED_TO_FETCH_AUTHORIZATIONS;
import static io.camunda.migration.data.impl.logging.C7ClientLogs.FAILED_TO_FETCH_BPMN_XML;
import static io.camunda.migration.data.impl.logging.C7ClientLogs.FAILED_TO_FETCH_DEPLOYMENT_TIME;
import static io.camunda.migration.data.impl.logging.C7ClientLogs.FAILED_TO_FETCH_DMN_XML;
import static io.camunda.migration.data.impl.logging.C7ClientLogs.FAILED_TO_FETCH_FORM;
import static io.camunda.migration.data.impl.logging.C7ClientLogs.FAILED_TO_FETCH_FORM_FOR_PD;
import static io.camunda.migration.data.impl.logging.C7ClientLogs.FAILED_TO_FETCH_FORM_FOR_PD_AND_TDK;
import static io.camunda.migration.data.impl.logging.C7ClientLogs.FAILED_TO_FETCH_GROUP;
import static io.camunda.migration.data.impl.logging.C7ClientLogs.FAILED_TO_FETCH_HISTORIC_ELEMENT;
import static io.camunda.migration.data.impl.logging.C7ClientLogs.FAILED_TO_FETCH_PROCESS_INSTANCE;
import static io.camunda.migration.data.impl.logging.C7ClientLogs.FAILED_TO_FETCH_TENANT;
import static io.camunda.migration.data.impl.logging.C7ClientLogs.FAILED_TO_FETCH_USER;
import static io.camunda.migration.data.impl.util.ExceptionUtils.callApi;
import static java.lang.String.format;
import static java.util.stream.Collectors.toList;
import static org.camunda.bpm.engine.ActivityTypes.CALL_ACTIVITY;

import io.camunda.migration.data.config.property.MigratorProperties;
import io.camunda.migration.data.impl.Pagination;
import io.camunda.migration.data.impl.persistence.IdKeyDbModel;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;
import org.camunda.bpm.engine.AuthorizationService;
import org.camunda.bpm.engine.HistoryService;
import org.camunda.bpm.engine.IdentityService;
import org.camunda.bpm.engine.RepositoryService;
import org.camunda.bpm.engine.RuntimeService;
import org.camunda.bpm.engine.authorization.Authorization;
import org.camunda.bpm.engine.authorization.AuthorizationQuery;
import org.camunda.bpm.engine.delegate.Expression;
import org.camunda.bpm.engine.history.HistoricActivityInstance;
import org.camunda.bpm.engine.history.HistoricDecisionInstance;
import org.camunda.bpm.engine.history.HistoricIncident;
import org.camunda.bpm.engine.history.HistoricExternalTaskLog;
import org.camunda.bpm.engine.history.HistoricJobLog;
import org.camunda.bpm.engine.history.HistoricProcessInstance;
import org.camunda.bpm.engine.history.HistoricIdentityLinkLog;
import org.camunda.bpm.engine.history.HistoricTaskInstance;
import org.camunda.bpm.engine.history.HistoricVariableInstance;
import org.camunda.bpm.engine.history.UserOperationLogEntry;
import org.camunda.bpm.engine.identity.Group;
import org.camunda.bpm.engine.identity.GroupQuery;
import org.camunda.bpm.engine.identity.Tenant;
import org.camunda.bpm.engine.identity.TenantQuery;
import org.camunda.bpm.engine.identity.User;
import org.camunda.bpm.engine.identity.UserQuery;
import org.camunda.bpm.engine.impl.AuthorizationQueryImpl;
import org.camunda.bpm.engine.impl.GroupQueryImpl;
import org.camunda.bpm.engine.impl.HistoricActivityInstanceQueryImpl;
import org.camunda.bpm.engine.impl.HistoricDecisionInstanceQueryImpl;
import org.camunda.bpm.engine.impl.HistoricIdentityLinkLogQueryImpl;
import org.camunda.bpm.engine.impl.HistoricIncidentQueryImpl;
import org.camunda.bpm.engine.impl.HistoricExternalTaskLogQueryImpl;
import org.camunda.bpm.engine.impl.HistoricJobLogQueryImpl;
import org.camunda.bpm.engine.impl.HistoricProcessInstanceQueryImpl;
import org.camunda.bpm.engine.impl.HistoricTaskInstanceQueryImpl;
import org.camunda.bpm.engine.impl.HistoricVariableInstanceQueryImpl;
import org.camunda.bpm.engine.impl.ProcessDefinitionQueryImpl;
import org.camunda.bpm.engine.impl.TenantQueryImpl;
import org.camunda.bpm.engine.impl.UserOperationLogQueryImpl;
import org.camunda.bpm.engine.impl.UserQueryImpl;
import org.camunda.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.camunda.bpm.engine.impl.cmd.GetCamundaFormDefinitionCmd;
import org.camunda.bpm.engine.impl.form.CamundaFormRefImpl;
import org.camunda.bpm.engine.impl.form.FormDefinition;
import org.camunda.bpm.engine.impl.interceptor.Command;
import org.camunda.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity;
import org.camunda.bpm.engine.repository.CamundaFormDefinition;
import org.camunda.bpm.engine.repository.CamundaFormDefinitionQuery;
import org.camunda.bpm.engine.repository.DecisionDefinition;
import org.camunda.bpm.engine.repository.DecisionDefinitionQuery;
import org.camunda.bpm.engine.repository.DecisionRequirementsDefinition;
import org.camunda.bpm.engine.repository.DecisionRequirementsDefinitionQuery;
import org.camunda.bpm.engine.repository.ProcessDefinition;
import org.camunda.bpm.engine.runtime.ActivityInstance;
import org.camunda.bpm.engine.runtime.Execution;
import org.camunda.bpm.engine.runtime.ExecutionQuery;
import org.camunda.bpm.engine.runtime.ProcessInstance;
import org.camunda.bpm.engine.runtime.ProcessInstanceQuery;
import org.camunda.bpm.engine.runtime.VariableInstance;
import org.camunda.bpm.engine.runtime.VariableInstanceQuery;
import org.camunda.bpm.engine.task.IdentityLinkType;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.dmn.DmnModelInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

@Component
public class C7Client {


  @Autowired
  protected RuntimeService runtimeService;

  @Autowired
  protected HistoryService historyService;

  @Autowired
  protected RepositoryService repositoryService;

  @Autowired
  protected MigratorProperties properties;

  @Autowired
  protected ApplicationContext context;

  @Autowired
  protected IdentityService identityService;

  @Autowired
  protected AuthorizationService authorizationService;

  @Autowired
  protected ProcessEngineConfigurationImpl processEngineConfiguration;

  /**
   * Gets a single process instance by ID.
   */
  public ProcessInstance getProcessInstance(String processInstanceId) {
    var query = runtimeService.createProcessInstanceQuery().processInstanceId(processInstanceId);
    return callApi(query::singleResult, FAILED_TO_FETCH_PROCESS_INSTANCE + processInstanceId);
  }

  /**
   * Gets a single process definition by ID.
   */
  public ProcessDefinition getProcessDefinition(String c7Id) {
    var query = repositoryService.createProcessDefinitionQuery().processDefinitionId(c7Id);
    return callApi(query::singleResult, format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "ProcessDefinition", c7Id));
  }

  /**
   * Gets a single decision requirements definition by ID.
   */
  public DecisionRequirementsDefinition getDecisionRequirementsDefinition(String c7Id) {
    var query = repositoryService.createDecisionRequirementsDefinitionQuery().decisionRequirementsDefinitionId(c7Id);
    return callApi(query::singleResult,
        format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "DecisionRequirementsDefinition", c7Id));
  }

  /**
   * Gets a single decision definition by ID.
   */
  public DecisionDefinition getDecisionDefinition(String c7Id) {
    var query = repositoryService.createDecisionDefinitionQuery().decisionDefinitionId(c7Id);
    return callApi(query::singleResult, format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "DecisionDefinition", c7Id));
  }

  /**
   * Gets a single historic decision instance by ID.
   */
  public HistoricDecisionInstance getHistoricDecisionInstance(String c7Id) {
    var query = historyService.createHistoricDecisionInstanceQuery()
        .includeInputs()
        .includeOutputs()
        .disableCustomObjectDeserialization()
        .decisionInstanceId(c7Id);

    return callApi(query::singleResult, format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "HistoricDecisionInstance", c7Id));
  }

  /**
   * Finds all child decision instances for a given root decision instance ID.
   */
  public List<HistoricDecisionInstance> getHistoricChildDecisionInstances(String rootDecisionInstanceId) {
    HistoricDecisionInstanceQueryImpl query = (HistoricDecisionInstanceQueryImpl) historyService.createHistoricDecisionInstanceQuery()
        .rootDecisionInstanceId(rootDecisionInstanceId)
        .childrenDecisionInstancesOnly()
        .includeInputs()
        .includeOutputs()
        .disableCustomObjectDeserialization()
        .orderByEvaluationTime()
        .asc()
        .orderByDecisionInstanceId()
        .asc();

    return callApi(query::list,
        format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "child HistoricDecisionInstance with rootID", rootDecisionInstanceId));
  }

  /**
   * Gets a single historic process instance by ID.
   */
  public HistoricProcessInstance getHistoricProcessInstance(String c7Id) {
    var query = historyService.createHistoricProcessInstanceQuery().processInstanceId(c7Id);
    return callApi(query::singleResult, format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "HistoricProcessInstance", c7Id));
  }

  /**
   * Gets a single historic activity instance by ID.
   */
  public HistoricActivityInstance getHistoricActivityInstance(String c7Id) {
    var query = historyService.createHistoricActivityInstanceQuery().activityInstanceId(c7Id);
    return callApi(query::singleResult, format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "HistoricActivityInstance", c7Id));
  }

  /**
   * Finds all historic activity instances for a given BPMN activity ID within a process instance.
   *
   * <p>This is used to detect multi-instance activities: when more than one activity instance exists
   * for the same {@code activityId} within a process instance, the activity is part of a
   * multi-instance configuration.
   *
   * @param activityId        the BPMN element ID (e.g., {@code "userTask1"})
   * @param processInstanceId the C7 process instance ID
   * @return list of matching historic activity instances, empty if none exist
   */
  public List<HistoricActivityInstance> findHistoricActivityInstances(String activityId, String processInstanceId) {
    var query = historyService.createHistoricActivityInstanceQuery()
        .activityId(activityId)
        .processInstanceId(processInstanceId);
    return callApi(query::list, format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "HistoricActivityInstance", activityId));
  }

  /**
   * Finds the activity that started a child process instance.
   */
  public HistoricActivityInstance findCallActivityByCalledProcessInstanceId(String parentProcessInstanceId,
                                                                            String childProcessInstanceId) {
    var query = historyService.createHistoricActivityInstanceQuery()
        .processInstanceId(parentProcessInstanceId)
        .calledProcessInstanceId(childProcessInstanceId)
        .activityType(CALL_ACTIVITY)
        .orderByHistoricActivityInstanceId()
        .asc();
    return callApi(query::singleResult,
        format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "Parent activity for child process instance", childProcessInstanceId));
  }

  /**
   * Gets a single historic task instance by ID.
   */
  public HistoricTaskInstance getHistoricTaskInstance(String c7Id) {
    var query = historyService.createHistoricTaskInstanceQuery().taskId(c7Id);
    return callApi(query::singleResult, format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "HistoricTaskInstance", c7Id));
  }

  /**
   * Gets a single historic variable instance by ID.
   */
  public HistoricVariableInstance getHistoricVariableInstance(String c7Id) {
    var query = historyService.createHistoricVariableInstanceQuery()
        .disableCustomObjectDeserialization()
        .variableId(c7Id);
    return callApi(query::singleResult, format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "HistoricVariableInstance", c7Id));
  }

  /**
   * Gets a single historic incident by ID.
   */
  public HistoricIncident getHistoricIncident(String c7Id) {
    var query = historyService.createHistoricIncidentQuery().incidentId(c7Id);
    return callApi(query::singleResult, format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "HistoricIncident", c7Id));
  }

  /**
   * Counts the open (neither resolved nor deleted) historic incidents of a process instance.
   */
  public long countOpenHistoricIncidents(String processInstanceId) {
    var query = historyService.createHistoricIncidentQuery().processInstanceId(processInstanceId).open();
    return callApi(query::count, format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "HistoricIncident count", processInstanceId));
  }

  /**
   * Gets the activity instance tree for a process instance.
   */
  public ActivityInstance getActivityInstance(String processInstanceId) {
    return callApi(() -> runtimeService.getActivityInstance(processInstanceId),
        FAILED_TO_FETCH_ACTIVITY_INSTANCE + processInstanceId);
  }

  /**
   * Gets all variables for a process instance with pagination and variable transformation.
   */
  public List<VariableInstance> getAllVariables(String c7ProcessInstanceId) {
    VariableInstanceQuery variableQuery = runtimeService.createVariableInstanceQuery()
        .disableCustomObjectDeserialization()
        .processInstanceIdIn(c7ProcessInstanceId);

    return new Pagination<VariableInstance>().pageSize(properties.getPageSize()).query(variableQuery).toList();
  }

  /**
   * Gets local variables for an activity instance with pagination and variable transformation.
   */
  public List<VariableInstance> getLocalVariables(String activityInstanceId) {
    VariableInstanceQuery variableQuery = runtimeService.createVariableInstanceQuery()
        .disableCustomObjectDeserialization()
        .activityInstanceIdIn(activityInstanceId);

    return new Pagination<VariableInstance>().pageSize(properties.getPageSize()).query(variableQuery).toList();
  }

  /**
   * Gets a resource as string by ID and name.
   */
  public String getResourceAsString(String resourceId, String resourceName) {
    return callApi(() -> new String(processEngineConfiguration.getCommandExecutorTxRequiresNew()
        .execute(commandContext -> commandContext.getResourceManager()
            .findResourceByDeploymentIdAndResourceName(resourceId, resourceName)
            .getBytes()), Charset.defaultCharset()));
  }

  /**
   * Gets a resource as string by ID and name.
   */
  public InputStream getResourceAsStream(String resourceId, String resourceName) {
    return callApi(() -> repositoryService.getResourceAsStream(resourceId, resourceName));
  }

  /**
   * Gets the BPMN model instance by process definition ID.
   */
  public BpmnModelInstance getBpmnModelInstance(String processDefinitionId) {
    return callApi(() -> repositoryService.getBpmnModelInstance(processDefinitionId),
        FAILED_TO_FETCH_BPMN_XML + processDefinitionId);
  }

  /**
   * Gets the form definition by definition ID.
   */
  public CamundaFormDefinition getForm(String c7FormId) {
    return callApi(() -> processEngineConfiguration.getCommandExecutorTxRequiresNew()
            .execute(commandContext -> commandContext.getCamundaFormDefinitionManager().findLatestDefinitionById(c7FormId)),
        FAILED_TO_FETCH_FORM + " with ID " + c7FormId);
  }

  /**
   * Gets the DMN model instance by decision definition ID.
   */
  public DmnModelInstance getDmnModelInstance(String decisionDefinitionId) {
    return callApi(() -> repositoryService.getDmnModelInstance(decisionDefinitionId),
        FAILED_TO_FETCH_DMN_XML + decisionDefinitionId);
  }

  /**
   * Gets the definition deployment time by definition deployment ID.
   */
  public Date getDefinitionDeploymentTime(String definitionDeploymentId) {
    var query = repositoryService.createDeploymentQuery().deploymentId(definitionDeploymentId);
    return callApi(query::singleResult, FAILED_TO_FETCH_DEPLOYMENT_TIME + definitionDeploymentId).getDeploymentTime();
  }

  /**
   * Processes process instances for a given root process instance ID with pagination.
   */
  public void fetchAndHandleProcessInstances(Consumer<ProcessInstance> callback, String rootProcessInstanceId) {
    ProcessInstanceQuery query = runtimeService.createProcessInstanceQuery()
        .rootProcessInstanceId(rootProcessInstanceId);

    new Pagination<ProcessInstance>().pageSize(properties.getPageSize())
        .maxCount(query::count)
        .query(query)
        .callback(callback);
  }

  /**
   * Processes historic root process instances with pagination using the provided callback consumer.
   */
  public void fetchAndHandleHistoricRootProcessInstances(Consumer<IdKeyDbModel> callback, Date startedAfter) {
    var query = historyService.createHistoricProcessInstanceQuery()
        .startedAfter(startedAfter)
        .rootProcessInstances()
        .unfinished()
        .orderByProcessInstanceStartTime()
        .asc()
        // Ensure order is predictable with two order criteria:
        // Without second criteria and PIs have same start time, order is non-deterministic.
        .orderByProcessInstanceId()
        .asc();

    new Pagination<IdKeyDbModel>().pageSize(properties.getPageSize())
        .maxCount(query::count)
        .page(offset -> query.listPage(offset, properties.getPageSize())
            .stream()
            .map(hpi -> new IdKeyDbModel(hpi.getId(), hpi.getStartTime()))
            .collect(toList()))
        .callback(callback);
  }

  /**
   * Processes historic process instances with pagination using the provided callback consumer.
   */
  public void fetchAndHandleHistoricProcessInstances(Consumer<HistoricProcessInstance> callback, Date startedAfter) {
    HistoricProcessInstanceQueryImpl query = (HistoricProcessInstanceQueryImpl) historyService.createHistoricProcessInstanceQuery()
        .orderByProcessInstanceStartTime()
        .asc()
        .orderByProcessInstanceId()
        .asc();

    if (startedAfter != null) {
      query.startedAfter(startedAfter);
    }

    new Pagination<HistoricProcessInstance>().pageSize(properties.getPageSize())
        .query(query)
        .maxCount(query::count)
        .callback(callback);
  }

  /**
   * Processes historic decision instances with pagination using the provided callback consumer.
   */
  public void fetchAndHandleHistoricDecisionInstances(Consumer<HistoricDecisionInstance> callback,
                                                      Date evaluatedAfter) {
    HistoricDecisionInstanceQueryImpl query = (HistoricDecisionInstanceQueryImpl) historyService.createHistoricDecisionInstanceQuery()
        .includeInputs()
        .includeOutputs()
        .disableCustomObjectDeserialization()
        .rootDecisionInstancesOnly()
        .orderByEvaluationTime()
        .asc()
        .orderByDecisionInstanceId()
        .asc();

    if (evaluatedAfter != null) {
      query.evaluatedAfter(evaluatedAfter);
    }

    new Pagination<HistoricDecisionInstance>().pageSize(properties.getPageSize())
        .query(query)
        .maxCount(query::count)
        .callback(callback);
  }

  /**
   * Processes process definitions with pagination using the provided callback consumer.
   */
  public void fetchAndHandleProcessDefinitions(Consumer<ProcessDefinition> callback, Date deployedAfter) {
    ProcessDefinitionQueryImpl query = (ProcessDefinitionQueryImpl) repositoryService.createProcessDefinitionQuery()
        .orderByDeploymentTime()
        .asc()
        .orderByProcessDefinitionId()
        .asc();

    if (deployedAfter != null) {
      query.deployedAfter(deployedAfter);
    }

    fetchAndHandleProcessDefinitions(query, callback);
  }

  /**
   * Processes process definitions with pagination using the provided callback consumer.
   */
  public void fetchAndHandleProcessDefinitions(ProcessDefinitionQueryImpl query, Consumer<ProcessDefinition> callback) {
    new Pagination<ProcessDefinition>().pageSize(properties.getPageSize())
        .query(query)
        .maxCount(query::count)
        .callback(callback);
  }

  /**
   * Processes decision definitions with pagination using the provided callback consumer.
   */
  public void fetchAndHandleDecisionDefinitions(Consumer<DecisionDefinition> callback, Date deployedAfter) {
    DecisionDefinitionQuery query = repositoryService.createDecisionDefinitionQuery()
        .orderByDeploymentTime()
        .asc()
        .orderByDecisionDefinitionId()
        .asc();

    if (deployedAfter != null) {
      query.deployedAfter(deployedAfter);
    }

    new Pagination<DecisionDefinition>().pageSize(properties.getPageSize())
        .query(query)
        .maxCount(query::count)
        .callback(callback);
  }

  /**
   * Processes decision requirements with pagination using the provided callback consumer.
   */
  public void fetchAndHandleDecisionRequirementsDefinitions(Consumer<DecisionRequirementsDefinition> callback, Date deployedAfter) {
    DecisionRequirementsDefinitionQuery query = repositoryService.createDecisionRequirementsDefinitionQuery()
        .orderByDeploymentTime()
        .asc()
        .orderByDecisionRequirementsDefinitionId()
        .asc();

    if (deployedAfter != null) {
      query.deployedAfter(deployedAfter);
    }

    new Pagination<DecisionRequirementsDefinition>().pageSize(properties.getPageSize())
        .query(query)
        .maxCount(query::count)
        .callback(callback);
  }

  /**
   * Processes historic incidents with pagination using the provided callback consumer.
   */
  public void fetchAndHandleHistoricIncidents(Consumer<HistoricIncident> callback, Date createdAfter) {
    HistoricIncidentQueryImpl query = (HistoricIncidentQueryImpl) historyService.createHistoricIncidentQuery()
        .orderByCreateTime()
        .asc()
        .orderByIncidentId()
        .asc();

    if (createdAfter != null) {
      query.createTimeAfter(createdAfter);
    }

    new Pagination<HistoricIncident>().pageSize(properties.getPageSize())
        .query(query)
        .maxCount(query::count)
        .callback(callback);
  }

  /**
   * Processes variables with pagination using the provided callback consumer.
   */
  public void fetchAndHandleHistoricVariables(Consumer<HistoricVariableInstance> callback, Date createdAfter) {
    HistoricVariableInstanceQueryImpl query = (HistoricVariableInstanceQueryImpl) historyService.createHistoricVariableInstanceQuery()
        .disableCustomObjectDeserialization()
        .orderByCreationTime()
        .asc()
        .orderByVariableId()
        .asc();

    if (createdAfter != null) {
      query.createdAfter(createdAfter);
    }

    new Pagination<HistoricVariableInstance>().pageSize(properties.getPageSize())
        .query(query)
        .maxCount(query::count)
        .callback(callback);
  }

  /**
   * Processes historic user task instances with pagination using the provided callback consumer.
   */
  public void fetchAndHandleHistoricUserTasks(Consumer<HistoricTaskInstance> callback, Date startedAfter) {
    HistoricTaskInstanceQueryImpl query = (HistoricTaskInstanceQueryImpl) historyService.createHistoricTaskInstanceQuery()
        .orderByHistoricActivityInstanceStartTime()
        .asc()
        .orderByTaskId()
        .asc();

    if (startedAfter != null) {
      query.startedAfter(startedAfter);
    }

    new Pagination<HistoricTaskInstance>().pageSize(properties.getPageSize())
        .query(query)
        .maxCount(query::count)
        .callback(callback);
  }

  /**
   * Processes historic flow node instances with pagination using the provided callback consumer.
   */
  public void fetchAndHandleHistoricFlowNodes(Consumer<HistoricActivityInstance> callback, Date startedAfter) {
    HistoricActivityInstanceQueryImpl query = (HistoricActivityInstanceQueryImpl) historyService.createHistoricActivityInstanceQuery()
        .orderByHistoricActivityInstanceStartTime()
        .asc()
        .orderByHistoricActivityInstanceId()
        .asc();

    if (startedAfter != null) {
      query.startedAfter(startedAfter);
    }

    new Pagination<HistoricActivityInstance>().pageSize(properties.getPageSize())
        .query(query)
        .maxCount(query::count)
        .callback(callback);
  }

  /**
   * Processes historic user operation log entries with pagination using the provided callback consumer.
   */
  public void fetchAndHandleUserOperationLogEntries(Consumer<UserOperationLogEntry> callback, Date timestampAfter) {
    UserOperationLogQueryImpl query = (UserOperationLogQueryImpl) historyService.createUserOperationLogQuery()
        .orderByTimestamp()
        .asc()
        .orderByOperationId()
        .asc();

    if (timestampAfter != null) {
      query.afterTimestamp(timestampAfter);
    }

    new Pagination<UserOperationLogEntry>().pageSize(properties.getPageSize())
        .query(query)
        .maxCount(query::count)
        .callback(callback);
  }

  /**
   * Gets a single user operation log entry by ID.
   */
  public UserOperationLogEntry getUserOperationLogEntry(String c7Id) {
    var query = historyService.createUserOperationLogQuery().operationId(c7Id).orderByTimestamp().asc().orderByOperationId().asc();
    var results = callApi(query::list,
        format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "UserOperationLogEntry with operationId", c7Id));
    return results.isEmpty() ? null : results.getFirst();
  }

  /**
   * Fetches the first historic job log entry for the given job ID, ordered by timestamp ascending.
   * Used for retry mode, where the job ID is the tracking key.
   */
  public HistoricJobLog getHistoricJobLog(String jobId) {
    HistoricJobLogQueryImpl query = (HistoricJobLogQueryImpl) historyService.createHistoricJobLogQuery()
        .jobId(jobId)
        .orderByTimestamp()
        .asc()
        .orderByJobId()
        .asc();
    List<HistoricJobLog> results = callApi(query::list,
        format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "HistoricJobLog with jobId", jobId));
    return results.isEmpty() ? null : results.getFirst();
  }

  /**
   * Fetches the most recent historic job log entry for the given job ID, ordered by timestamp descending.
   * Used to source `lastUpdateTime` on migrated jobs — the timestamp of the final C7 lifecycle event.
   */
  public HistoricJobLog getHistoricJobLogLatest(String jobId) {
    HistoricJobLogQueryImpl query = (HistoricJobLogQueryImpl) historyService.createHistoricJobLogQuery()
        .jobId(jobId)
        .orderByTimestamp()
        .desc()
        .orderByJobId()
        .desc();
    List<HistoricJobLog> results = callApi(() -> query.listPage(0, 1),
        format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "HistoricJobLog with jobId", jobId));
    return results.isEmpty() ? null : results.getFirst();
  }

  /**
   * Processes historic job log entries with pagination using the provided callback consumer.
   */
  public void fetchAndHandleHistoricJobLogs(Consumer<HistoricJobLog> callback, Date timestampAfter) {
    HistoricJobLogQueryImpl query = (HistoricJobLogQueryImpl) historyService.createHistoricJobLogQuery()
        .orderByTimestamp()
        .asc()
        .orderByJobId()
        .asc();

    if (timestampAfter != null) {
      query.timestampAfter(timestampAfter);
    }

    new Pagination<HistoricJobLog>().pageSize(properties.getPageSize())
        .query(query)
        .callback(callback);
  }

  /**
   * Fetches the first historic external task log entry for the given external task ID, ordered by timestamp ascending.
   * Used for retry mode, where the external task ID is the tracking key.
   */
  public HistoricExternalTaskLog getHistoricExternalTaskLog(String externalTaskId) {
    HistoricExternalTaskLogQueryImpl query = (HistoricExternalTaskLogQueryImpl) historyService.createHistoricExternalTaskLogQuery()
        .externalTaskId(externalTaskId)
        .orderByTimestamp()
        .asc();
    List<HistoricExternalTaskLog> results = callApi(query::list,
        format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "HistoricExternalTaskLog with externalTaskId", externalTaskId));
    return results.isEmpty() ? null : results.getFirst();
  }

  /**
   * Fetches the most recent historic external task log entry for the given external task ID, ordered by timestamp descending.
   * Used to source `lastUpdateTime` on migrated jobs — the timestamp of the final C7 lifecycle event.
   */
  public HistoricExternalTaskLog getHistoricExternalTaskLogLatest(String externalTaskId) {
    HistoricExternalTaskLogQueryImpl query = (HistoricExternalTaskLogQueryImpl) historyService.createHistoricExternalTaskLogQuery()
        .externalTaskId(externalTaskId)
        .orderByTimestamp()
        .desc();
    List<HistoricExternalTaskLog> results = callApi(() -> query.listPage(0, 1),
        format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "HistoricExternalTaskLog with externalTaskId", externalTaskId));
    return results.isEmpty() ? null : results.getFirst();
  }

  /**
   * Processes historic external task log entries with pagination using the provided callback consumer.
   */
  public void fetchAndHandleHistoricExternalTaskLogs(Consumer<HistoricExternalTaskLog> callback, Date timestampAfter) {
    HistoricExternalTaskLogQueryImpl query = (HistoricExternalTaskLogQueryImpl) historyService.createHistoricExternalTaskLogQuery()
        .orderByTimestamp()
        .asc()
        .orderByExternalTaskId()
        .asc();

    if (timestampAfter != null) {
      query.timestampAfter(timestampAfter);
    }

    new Pagination<HistoricExternalTaskLog>().pageSize(properties.getPageSize())
        .query(query)
        .callback(callback);
  }

  /**
   * Processes user entities with pagination using the provided callback consumer.
   */
  public void fetchAndHandleUsers(Consumer<User> callback, String idAfter) {
    UserQueryImpl query = (UserQueryImpl) ((UserQueryImpl) identityService.createUserQuery()).idAfter(idAfter)
        .orderByUserId()
        .asc();

    new Pagination<User>().pageSize(properties.getPageSize()).query(query).maxCount(query::count).callback(callback);
  }

  /**
   * Processes group entities with pagination using the provided callback consumer.
   */
  public void fetchAndHandleGroups(Consumer<Group> callback, String idAfter) {
    GroupQueryImpl query = (GroupQueryImpl) ((GroupQueryImpl) identityService.createGroupQuery()).idAfter(idAfter)
        .orderByGroupId()
        .asc();

    new Pagination<Group>().pageSize(properties.getPageSize()).query(query).maxCount(query::count).callback(callback);
  }

  /**
   * Processes tenant entities with pagination using the provided callback consumer.
   */
  public void fetchAndHandleTenants(Consumer<Tenant> callback, String idAfter) {
    TenantQueryImpl query = (TenantQueryImpl) ((TenantQueryImpl) identityService.createTenantQuery()).idAfter(idAfter)
        .orderByTenantId()
        .asc();

    new Pagination<Tenant>().pageSize(properties.getPageSize()).query(query).maxCount(query::count).callback(callback);
  }

  /**
   * Gets a single user by ID.
   */
  public User getUser(String userId) {
    UserQuery query = identityService.createUserQuery().userId(userId);
    return callApi(query::singleResult, FAILED_TO_FETCH_USER);
  }

  /**
   * Gets a single group by ID.
   */
  public Group getGroup(String groupId) {
    GroupQuery query = identityService.createGroupQuery().groupId(groupId);
    return callApi(query::singleResult, FAILED_TO_FETCH_GROUP);
  }

  /**
   * Gets a single tenant by ID.
   */
  public Tenant getTenant(String tenantId) {
    TenantQuery query = identityService.createTenantQuery().tenantId(tenantId);
    return callApi(query::singleResult, FAILED_TO_FETCH_TENANT);
  }

  /**
   * Processes authorization entities with pagination using the provided callback consumer.
   */
  public void fetchAndHandleAuthorizations(Consumer<Authorization> callback, String idAfter) {
    AuthorizationQueryImpl query = (AuthorizationQueryImpl) ((AuthorizationQueryImpl) (((AuthorizationQueryImpl) authorizationService.createAuthorizationQuery())).idAfter(
        idAfter)).orderByAuthorizationId().asc();

    new Pagination<Authorization>().pageSize(properties.getPageSize())
        .query(query)
        .maxCount(query::count)
        .callback(callback);
  }

  /**
   * Gets a single authorization by ID.
   */
  public Authorization getAuthorization(String authorizationId) {
    AuthorizationQuery query = authorizationService.createAuthorizationQuery().authorizationId(authorizationId);
    return callApi(query::singleResult, FAILED_TO_FETCH_AUTHORIZATIONS);
  }

  /**
   * Processes historic flow node instances with pagination using the provided callback consumer.
   */
  public void fetchAndHandleForms(Consumer<CamundaFormDefinition> callback, Date deployedAfter) {
    CamundaFormDefinitionQuery query = repositoryService.createCamundaFormDefinitionQuery()
        .orderByDeploymentTime()
        .asc()
        .orderById()
        .asc();

    if (deployedAfter != null) {
      query.deployedAfter(deployedAfter);
    }

    new Pagination<CamundaFormDefinition>().pageSize(properties.getPageSize())
        .query(query)
        .maxCount(query::count)
        .callback(callback);
  }

  public String getFormId(String processDefinitionId, String taskDefinitionKey) {
    Command<String> command = commandContext -> {
      var c7ProcessDefinition = (ProcessDefinitionEntity) getProcessDefinition(processDefinitionId);
      ProcessDefinitionEntity processDefinitionEntity = processEngineConfiguration.getDeploymentCache()
          .resolveProcessDefinition(c7ProcessDefinition);
      FormDefinition formDefinition = processDefinitionEntity.getTaskDefinitions()
          .get(taskDefinitionKey)
          .getFormDefinition();
      Expression camundaFormDefinitionKey = formDefinition.getCamundaFormDefinitionKey();
      String camundaFormDefinitionBinding = formDefinition.getCamundaFormDefinitionBinding();

      Expression version = formDefinition.getCamundaFormDefinitionVersion();
      if (camundaFormDefinitionKey != null && (camundaFormDefinitionBinding != null || version != null)) {
        CamundaFormRefImpl camundaFormRef = new CamundaFormRefImpl(camundaFormDefinitionKey.getExpressionText(),
            camundaFormDefinitionBinding);
        if (version != null) {
          String camundaFormDefinitionVersion = version.getExpressionText();
          camundaFormRef.setVersion(Integer.valueOf(camundaFormDefinitionVersion));
        }

        String deploymentId = c7ProcessDefinition.getDeploymentId();
        String tenantId = c7ProcessDefinition.getTenantId();
        var camundaFormDefinition = new GetCamundaFormDefinitionCmd(camundaFormRef, deploymentId, tenantId).execute(
            commandContext);
        if (camundaFormDefinition != null) {
          return camundaFormDefinition.getId();
        } else {
          return null;
        }

      } else {
        return null;
      }
    };

    return callApi(() -> processEngineConfiguration.getCommandExecutorTxRequiresNew().execute(command),
        String.format(FAILED_TO_FETCH_FORM_FOR_PD_AND_TDK, processDefinitionId, taskDefinitionKey));
  }

  public String getStartFormId(ProcessDefinition c7ProcessDefinition) {
    Command<String> command = commandContext -> {
      var processDefinitionEntity = processEngineConfiguration.getDeploymentCache()
          .resolveProcessDefinition((ProcessDefinitionEntity) c7ProcessDefinition);
      FormDefinition startFormDefinition = processDefinitionEntity.getStartFormDefinition();
      if (startFormDefinition != null) {
        Expression camundaFormDefinitionKey = startFormDefinition.getCamundaFormDefinitionKey();
        if (camundaFormDefinitionKey != null) {
          return camundaFormDefinitionKey.getExpressionText();
        } else {
          return null;
        }
      } else {
        return null;
      }
    };

    return callApi(() -> processEngineConfiguration.getCommandExecutorTxRequiresNew().execute(command),
        String.format(FAILED_TO_FETCH_FORM_FOR_PD, c7ProcessDefinition.getId()));
  }

  /**
   * Checks if there is an active execution waiting in a specific activity of a process instance.
   */
  public boolean hasWaitingExecution(String processInstanceId, String activityId) {
    ExecutionQuery query = runtimeService
        .createExecutionQuery()
        .processInstanceId(processInstanceId)
        .activityId(activityId)
        .active();

    List<Execution> execution = callApi(query::list, format("Failed to retrieve executions for process instance [%s]", processInstanceId));
    return !execution.isEmpty();
  }

  /**
   * Fetches all historic identity link logs for a given task, ordered by time ascending.
   * This includes both ADD and DELETE operations for candidate users and candidate groups.
   */
  public List<HistoricIdentityLinkLog> getHistoricIdentityLinkLogs(String taskId) {
    HistoricIdentityLinkLogQueryImpl query = (HistoricIdentityLinkLogQueryImpl) historyService
        .createHistoricIdentityLinkLogQuery()
        .type(IdentityLinkType.CANDIDATE)
        .taskId(taskId)
        .orderByTime()
        .asc();

    return callApi(query::list,
        format(FAILED_TO_FETCH_HISTORIC_ELEMENT, "HistoricIdentityLinkLog", taskId));
  }

  /**
   * Fetches user members for a given group
   */
  public List<User> findUsersForGroup(String groupId) {
    UserQuery query = identityService.createUserQuery().memberOfGroup(groupId);

    return new Pagination<User>()
        .pageSize(properties.getPageSize())
        .query(query)
        .maxCount(query::count)
        .toList();
  }

  /**
   * Fetches user members for a given tenant
   */
  public List<User> findUsersForTenant(String tenantId) {
    UserQuery query = identityService.createUserQuery().memberOfTenant(tenantId);

    return new Pagination<User>()
        .pageSize(properties.getPageSize())
        .query(query)
        .maxCount(query::count)
        .toList();
  }

  /**
   * Fetches group members for a given tenant
   */
  public List<Group> findGroupsForTenant(String tenantId) {
    GroupQuery query = identityService.createGroupQuery().memberOfTenant(tenantId);

    return new Pagination<Group>()
        .pageSize(properties.getPageSize())
        .query(query)
        .maxCount(query::count)
        .toList();
  }
}
