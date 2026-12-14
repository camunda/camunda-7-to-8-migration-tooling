/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.qa.history;

import static io.camunda.migration.data.constants.MigratorConstants.C8_DEFAULT_TENANT;
import static io.camunda.migration.data.impl.util.ConverterUtil.convertDate;
import static io.camunda.migration.data.impl.util.ConverterUtil.prefixDefinitionId;
import static io.camunda.migration.data.qa.extension.HistoryMigrationExtension.USER_TASK_ID;
import static io.camunda.search.entities.DecisionInstanceEntity.DecisionInstanceState.EVALUATED;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.db.rdbms.config.VendorDatabaseProperties;
import io.camunda.db.rdbms.read.domain.FlowNodeInstanceDbQuery;
import io.camunda.db.rdbms.read.service.AuditLogDbReader;
import io.camunda.db.rdbms.read.service.DecisionDefinitionDbReader;
import io.camunda.db.rdbms.read.service.DecisionInstanceDbReader;
import io.camunda.db.rdbms.read.service.DecisionRequirementsDbReader;
import io.camunda.db.rdbms.read.service.FlowNodeInstanceDbReader;
import io.camunda.db.rdbms.read.service.FormDbReader;
import io.camunda.db.rdbms.read.service.IncidentDbReader;
import io.camunda.db.rdbms.read.service.JobDbReader;
import io.camunda.db.rdbms.read.service.ProcessDefinitionDbReader;
import io.camunda.db.rdbms.read.service.ProcessInstanceDbReader;
import io.camunda.db.rdbms.read.service.UserTaskDbReader;
import io.camunda.db.rdbms.read.service.VariableDbReader;
import io.camunda.db.rdbms.sql.FlowNodeInstanceMapper;
import io.camunda.db.rdbms.write.domain.FlowNodeInstanceDbModel;
import io.camunda.db.rdbms.write.domain.IncidentDbModel;
import io.camunda.db.rdbms.write.service.RdbmsPurger;
import io.camunda.migration.data.HistoryMigrator;
import io.camunda.migration.data.config.C8DataSourceConfigured;
import io.camunda.migration.data.config.MigratorAutoConfiguration;
import io.camunda.migration.data.impl.clients.DbClient;
import io.camunda.migration.data.impl.util.ConverterUtil;
import io.camunda.migration.data.qa.AbstractMigratorTest;
import io.camunda.migration.data.qa.extension.RdbmsQueryExtension;
import io.camunda.migration.data.qa.util.WithSpringProfile;
import io.camunda.search.entities.AuditLogEntity;
import io.camunda.search.entities.DecisionDefinitionEntity;
import io.camunda.search.entities.DecisionInstanceEntity;
import io.camunda.search.entities.DecisionRequirementsEntity;
import io.camunda.search.entities.FlowNodeInstanceEntity;
import io.camunda.search.entities.FormEntity;
import io.camunda.search.entities.IncidentEntity;
import io.camunda.search.entities.JobEntity;
import io.camunda.search.entities.ProcessDefinitionEntity;
import io.camunda.search.entities.ProcessInstanceEntity;
import io.camunda.search.entities.UserTaskEntity;
import io.camunda.search.entities.VariableEntity;
import io.camunda.search.filter.FilterBuilders;
import io.camunda.search.page.SearchQueryPage;
import io.camunda.search.query.AuditLogQuery;
import io.camunda.search.query.DecisionDefinitionQuery;
import io.camunda.search.query.DecisionInstanceQuery;
import io.camunda.search.query.DecisionRequirementsQuery;
import io.camunda.search.query.FlowNodeInstanceQuery;
import io.camunda.search.query.FormQuery;
import io.camunda.search.query.IncidentQuery;
import io.camunda.search.query.JobQuery;
import io.camunda.search.query.ProcessDefinitionQuery;
import io.camunda.search.query.ProcessInstanceQuery;
import io.camunda.search.query.UserTaskQuery;
import io.camunda.search.query.VariableQuery;
import io.camunda.search.result.DecisionInstanceQueryResultConfig;
import io.camunda.search.result.DecisionRequirementsQueryResultConfig;
import io.camunda.search.sort.SortOptionBuilders;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import org.apache.ibatis.session.SqlSessionFactory;
import org.camunda.bpm.engine.HistoryService;
import org.camunda.bpm.engine.impl.util.ClockUtil;
import org.camunda.bpm.engine.task.Task;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

@Import({
    HistoryMigrationAbstractTest.HistoryCustomConfiguration.class,
    MigratorAutoConfiguration.class
})
@WithSpringProfile("history-level-full")
public abstract class HistoryMigrationAbstractTest extends AbstractMigratorTest {

  // Migrator ---------------------------------------

  @Autowired
  protected HistoryMigrator historyMigrator;

  // C8 ---------------------------------------

  @Autowired
  protected RdbmsPurger rdbmsPurger;

  @Autowired
  protected ProcessDefinitionDbReader processDefinitionReader;

  @Autowired
  protected DecisionDefinitionDbReader decisionDefinitionReader;

  @Autowired
  protected DecisionRequirementsDbReader decisionRequirementsReader;

  @Autowired
  protected AuditLogDbReader auditLogReader;

  @Autowired
  protected ProcessInstanceDbReader processInstanceReader;

  @Autowired
  protected DecisionInstanceDbReader decisionInstanceReader;

  @Autowired
  protected UserTaskDbReader userTaskReader;

  @Autowired
  protected FlowNodeInstanceDbReader flowNodeInstanceReader;

  @Autowired
  protected IncidentDbReader incidentReader;

  @Autowired
  protected VariableDbReader variableReader;

  @Autowired
  protected JobDbReader jobReader;

  @Autowired
  protected FormDbReader formReader;

  @Autowired
  protected FlowNodeInstanceMapper flowNodeInstanceMapper;

  @RegisterExtension
  @Autowired
  protected RdbmsQueryExtension rdbmsQuery = new RdbmsQueryExtension();

  // C7 ---------------------------------------

  @Autowired
  protected HistoryService historyService;

  @Autowired
  protected DbClient dbClient;

  @AfterEach
  public void cleanup() {
    // C7
    ClockUtil.reset();
    repositoryService.createDeploymentQuery().list().forEach(d -> repositoryService.deleteDeployment(d.getId(), true));
    historyService.createUserOperationLogQuery().list().forEach(log -> historyService.deleteUserOperationLogEntry(log.getId()));

    // Migrator
    dbClient.deleteAllMappings();

    // C8
    rdbmsPurger.purgeRdbms();
  }

  public ProcessDefinitionEntity searchHistoricProcessDefinition(String processDefinitionId) {
    return searchHistoricProcessDefinitions(processDefinitionId).getFirst();
  }

  public List<ProcessDefinitionEntity> searchHistoricProcessDefinitions(String processDefinitionId) {
    return processDefinitionReader
        .search(ProcessDefinitionQuery.of(queryBuilder ->
            queryBuilder.filter(filterBuilder ->
                filterBuilder.processDefinitionIds(prefixDefinitionId(processDefinitionId)))))
        .items();
  }

  public List<ProcessDefinitionEntity> searchHistoricProcessDefinitionsWithBpmnXml(String processDefinitionId) {
    return processDefinitionReader
        .search(ProcessDefinitionQuery.of(queryBuilder ->
            queryBuilder
                .filter(filterBuilder ->
                    filterBuilder.processDefinitionIds(prefixDefinitionId(processDefinitionId)))
                .resultConfig(b -> b.includeXml(true))))
        .items();
  }

  public List<DecisionDefinitionEntity> searchHistoricDecisionDefinitions(String decisionDefinitionId) {
    return decisionDefinitionReader
        .search(DecisionDefinitionQuery.of(queryBuilder ->
            queryBuilder.filter(filterBuilder ->
                filterBuilder.decisionDefinitionIds(prefixDefinitionId(decisionDefinitionId)))))
        .items();
  }

  public List<DecisionRequirementsEntity> searchHistoricDecisionRequirementsDefinition(String decisionRequirementsId) {
    return decisionRequirementsReader
        .search(DecisionRequirementsQuery.of(queryBuilder -> queryBuilder.filter(
                filterBuilder -> filterBuilder.decisionRequirementsIds(prefixDefinitionId(decisionRequirementsId)))
            .resultConfig(
                DecisionRequirementsQueryResultConfig.of(builder -> builder.includeXml(true)))))
        .items();
  }

  public List<ProcessInstanceEntity> searchHistoricProcessInstances(String processDefinitionId) {
    return searchHistoricProcessInstances(processDefinitionId, false);
  }

  public List<AuditLogEntity> searchAuditLogs(String processDefinitionId) {
    return auditLogReader
        .search(AuditLogQuery.of(q -> q.filter(f ->
            f.processDefinitionIds(prefixDefinitionId(processDefinitionId)))))
        .items();
  }

  public List<AuditLogEntity> searchAuditLogsByCategory(String name) {
    return auditLogReader
        .search(AuditLogQuery.of(q -> q.filter(f ->
            f.categories(name))))
        .items();
  }

  /**
   * When the built-in ProcessInstanceTransformer is disabled, the processDefinitionId
   * is NOT prefixed during migration. This method allows searching with or without prefixing.
   */
  public List<ProcessInstanceEntity> searchHistoricProcessInstances(String processDefinitionId,
                                                                    boolean builtInTransformerDisabled) {
    String finalProcessDefinitionId = builtInTransformerDisabled ?
        processDefinitionId :
        prefixDefinitionId(processDefinitionId);
    return processInstanceReader
        .search(ProcessInstanceQuery.of(queryBuilder -> queryBuilder.filter(
            filterBuilder -> filterBuilder.processDefinitionIds(finalProcessDefinitionId))))
        .items();
  }

  public List<DecisionInstanceEntity> searchHistoricDecisionInstances(String... decisionDefinitionIds) {
    return decisionInstanceReader
        .search(DecisionInstanceQuery.of(queryBuilder -> queryBuilder.filter(
                filterBuilder -> filterBuilder.decisionDefinitionIds(Arrays.stream(decisionDefinitionIds).map(ConverterUtil::prefixDefinitionId).toList()))
            .resultConfig(DecisionInstanceQueryResultConfig.of(DecisionInstanceQueryResultConfig.Builder::includeAll))))
        .items();
  }

  public List<UserTaskEntity> searchHistoricUserTasks(long processInstanceKey) {
    return userTaskReader
        .search(UserTaskQuery.of(queryBuilder ->
            queryBuilder.filter(filterBuilder ->
                filterBuilder.processInstanceKeys(processInstanceKey))))
        .items();
  }

  public List<UserTaskEntity> searchHistoricUserTasks() {
    return userTaskReader
        .search(new UserTaskQuery(FilterBuilders.userTask().build(), SortOptionBuilders.userTask().build(), SearchQueryPage.of((b) -> b)))
        .items();
  }

  public List<FlowNodeInstanceEntity> searchHistoricFlowNodesForType(long processInstanceKey, FlowNodeInstanceEntity.FlowNodeType type) {
    return flowNodeInstanceReader
        .search(FlowNodeInstanceQuery.of(queryBuilder ->
            queryBuilder.filter(filterBuilder ->
                filterBuilder.processInstanceKeys(processInstanceKey).types(type))))
        .items();
  }

  public List<FlowNodeInstanceEntity> searchHistoricFlowNodes(long processInstanceKey) {
    return flowNodeInstanceReader
        .search(FlowNodeInstanceQuery.of(queryBuilder ->
            queryBuilder.filter(filterBuilder ->
                filterBuilder.processInstanceKeys(processInstanceKey))))
        .items();
  }

  public List<FlowNodeInstanceDbModel> searchFlowNodeInstancesByName(String flowNodeName) {
    return flowNodeInstanceMapper.search(
        FlowNodeInstanceDbQuery.of(b -> b.filter(f -> f.flowNodeNames(flowNodeName))));
  }

  public List<FlowNodeInstanceDbModel> searchFlowNodeInstancesByProcessInstanceKeyAndReturnAsDbModel(Long processInstanceKey) {
    return flowNodeInstanceMapper.search(
        FlowNodeInstanceDbQuery.of(b -> b.filter(f -> f.processInstanceKeys(processInstanceKey))));
  }

  public List<IncidentEntity> searchHistoricIncidents(String processDefinitionId) {
    return incidentReader
        .search(IncidentQuery.of(queryBuilder ->
            queryBuilder.filter(filterBuilder ->
                filterBuilder.processDefinitionIds(prefixDefinitionId(processDefinitionId)))))
        .items();
  }

  public List<IncidentDbModel> searchIncidentsByProcessInstanceKeyAndReturnAsDbModel(Long processInstanceKey) {
    String sql = "SELECT INCIDENT_KEY, TREE_PATH, PROCESS_INSTANCE_KEY, FLOW_NODE_INSTANCE_KEY " +
        "FROM INCIDENT WHERE PROCESS_INSTANCE_KEY = ?";

    return rdbmsQuery.query(sql, (rs, rowNum) -> {
      IncidentDbModel.Builder builder = new IncidentDbModel.Builder();
      builder.incidentKey(rs.getLong("INCIDENT_KEY"));
      builder.treePath(rs.getString("TREE_PATH"));
      builder.processInstanceKey(rs.getLong("PROCESS_INSTANCE_KEY"));
      builder.flowNodeInstanceKey(rs.getLong("FLOW_NODE_INSTANCE_KEY"));
      return builder.build();
    }, processInstanceKey);
  }

  public int searchProcessInstancePartitionId(Long processInstanceKey) {
    String sql = "SELECT PARTITION_ID FROM PROCESS_INSTANCE WHERE PROCESS_INSTANCE_KEY = ?";
    return rdbmsQuery.query(sql, (rs, rowNum) -> rs.getInt("PARTITION_ID"), processInstanceKey).getFirst();
  }

  public List<Integer> searchDecisionInstancePartitionIds(Long decisionInstanceKey) {
    String sql = "SELECT PARTITION_ID FROM DECISION_INSTANCE WHERE DECISION_INSTANCE_KEY = ?";
    return rdbmsQuery.query(sql, (rs, rowNum) -> rs.getInt("PARTITION_ID"), decisionInstanceKey);
  }

  public int searchVariablePartitionId(Long variableKey) {
    String sql = "SELECT PARTITION_ID FROM VARIABLE WHERE VAR_KEY = ?";
    return rdbmsQuery.query(sql, (rs, rowNum) -> rs.getInt("PARTITION_ID"), variableKey).getFirst();
  }

  public int searchUserTaskPartitionId(Long userTaskKey) {
    String sql = "SELECT PARTITION_ID FROM USER_TASK WHERE USER_TASK_KEY = ?";
    return rdbmsQuery.query(sql, (rs, rowNum) -> rs.getInt("PARTITION_ID"), userTaskKey).getFirst();
  }

  public List<VariableEntity> searchHistoricVariables(String varName) {
    return variableReader
        .search(VariableQuery.of(queryBuilder ->
            queryBuilder.filter(filterBuilder ->
                filterBuilder.names(varName))))
        .items();
  }

  public List<VariableEntity> searchHistoricVariables(Long processInstanceKey) {
    return variableReader
        .search(VariableQuery.of(queryBuilder ->
            queryBuilder.filter(filterBuilder ->
                filterBuilder.processInstanceKeys(processInstanceKey))))
        .items();
  }

  public List<VariableEntity> searchHistoricVariables() {
    return variableReader
        .search(new VariableQuery(FilterBuilders.variable().build(), SortOptionBuilders.variable().build(), SearchQueryPage.of((b) -> b)))
        .items();
  }

  public List<JobEntity> searchJobs(long processInstanceKey) {
    return jobReader
        .search(JobQuery.of(queryBuilder ->
            queryBuilder.filter(filterBuilder ->
                filterBuilder.processInstanceKeys(processInstanceKey))))
        .items();
  }

  public List<JobEntity> searchJobs() {
    return jobReader
        .search(new JobQuery(FilterBuilders.job().build(), SortOptionBuilders.job().build(), SearchQueryPage.of((b) -> b)))
        .items();
  }

  public List<FormEntity> searchForms(String... formIds) {
    if (formIds.length != 0) {
      return formReader
          .search(FormQuery.of(queryBuilder ->
              queryBuilder.filter(filterBuilder ->
                  filterBuilder.formIds(Arrays.stream(formIds).map(ConverterUtil::prefixDefinitionId).toList())))).items();
    }

    return formReader.search(new FormQuery(FilterBuilders.form().build(), SortOptionBuilders.form().build(), SearchQueryPage.of((b) -> b))).items();
  }

  @Configuration
  public static class HistoryCustomConfiguration {

    @Bean
    @Conditional(C8DataSourceConfigured.class)
    public RdbmsPurger rdbmsPurger(
        @Qualifier("c8SqlSessionFactory") SqlSessionFactory sqlSessionFactory,
        VendorDatabaseProperties vendorDatabaseProperties) {
      return new RdbmsPurger(sqlSessionFactory, vendorDatabaseProperties);
    }

  }

  protected void completeAllUserTasksWithDefaultUserTaskId() {
    for (Task task : taskService.createTaskQuery().taskDefinitionKey(USER_TASK_ID).list()) {
      taskService.complete(task.getId());
    }
  }

  protected void assertDecisionInstance(
      DecisionInstanceEntity instance,
      String decisionDefinitionId,
      Date evaluationDate,
      Long flowNodeInstanceKey,
      Long processInstanceKey,
      Long processDefinitionKey,
      Long decisionDefinitionKey,
      Long rootDecisionDefinitionKey,
      DecisionInstanceEntity.DecisionDefinitionType decisionDefinitionType,
      String result,
      String inputName,
      String inputValue,
      String outputName,
      String outputValue,
      String outputRuleId,
      int outputRuleIndex) {
    assertThat(instance.decisionInstanceId()).isNotNull();
    assertThat(instance.decisionInstanceKey()).isNotNull();
    assertThat(instance.state()).isEqualTo(EVALUATED);
    assertThat(instance.evaluationDate()).isEqualTo(convertDate(evaluationDate));
    assertThat(instance.evaluationFailure()).isNull();
    assertThat(instance.evaluationFailureMessage()).isNull();
    assertThat(instance.flowNodeInstanceKey()).isEqualTo(flowNodeInstanceKey);
    assertThat(instance.processInstanceKey()).isEqualTo(processInstanceKey);
    assertThat(instance.processDefinitionKey()).isEqualTo(processDefinitionKey);
    assertThat(instance.decisionDefinitionKey()).isEqualTo(decisionDefinitionKey);
    assertThat(instance.rootDecisionDefinitionKey()).isEqualTo(rootDecisionDefinitionKey);
    assertThat(instance.decisionDefinitionId()).isEqualTo(prefixDefinitionId(decisionDefinitionId));
    assertThat(instance.tenantId()).isEqualTo(C8_DEFAULT_TENANT);
    assertThat(instance.decisionDefinitionType()).isEqualTo(decisionDefinitionType);
    assertThat(instance.result()).isEqualTo(result);
    assertThat(instance.evaluatedInputs()).singleElement().satisfies(input -> {
      assertThat(input.inputId()).isNotNull();
      assertThat(input.inputName()).isEqualTo(inputName);
      assertThat(input.inputValue()).isEqualTo(inputValue);
    });
    assertThat(instance.evaluatedOutputs()).singleElement().satisfies(output -> {
      assertThat(output.outputId()).isNotNull();
      assertThat(output.outputName()).isEqualTo(outputName);
      assertThat(output.outputValue()).isEqualTo(outputValue);
      assertThat(output.ruleId()).isEqualTo(outputRuleId);
      assertThat(output.ruleIndex()).isEqualTo(outputRuleIndex);
    });
  }
}
