/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.qa.runtime.element;

import static io.camunda.migration.data.constants.MigratorConstants.LEGACY_ID_VAR_NAME;
import static io.camunda.migration.data.config.property.JoiningParallelGatewayStrategy.MIGRATE_WITHOUT_GATEWAY;
import static io.camunda.migration.data.config.property.JoiningParallelGatewayStrategy.SKIP;
import static io.camunda.migration.data.impl.logging.RuntimeMigratorLogs.NOT_ACTIVATING_JOINING_PARALLEL_GATEWAY;
import static io.camunda.migration.data.impl.logging.RuntimeMigratorLogs.SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.ACTIVE_JOINING_PARALLEL_GATEWAY_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.EMBEDDED_SUBPROCESS_SCOPE;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.ONLY_ACTIVE_JOINING_PARALLEL_GATEWAYS_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.PROCESS_SCOPE;
import static io.camunda.migration.data.qa.util.LogMessageFormatter.formatMessage;
import static io.camunda.process.test.api.CamundaAssert.assertThat;
import static io.camunda.process.test.api.assertions.ElementSelectors.byId;
import static io.camunda.process.test.api.assertions.ProcessInstanceSelectors.byProcessId;

import io.camunda.migration.data.RuntimeMigrator;
import io.camunda.migration.data.config.property.MigratorProperties;
import io.camunda.migration.data.qa.runtime.RuntimeMigrationAbstractTest;
import io.camunda.process.test.api.CamundaProcessTestContext;
import io.github.netmikey.logunit.api.LogCapturer;
import java.util.Map;
import org.camunda.bpm.engine.RuntimeService;
import org.camunda.bpm.engine.runtime.ProcessInstance;
import org.camunda.bpm.engine.variable.Variables;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
public class GatewayMigrationTest extends RuntimeMigrationAbstractTest {

  @RegisterExtension
  protected final LogCapturer logs = LogCapturer.create().captureForType(RuntimeMigrator.class);

  @Autowired
  protected RuntimeService runtimeService;


  @Autowired
  protected MigratorProperties migratorProperties;

  @Autowired
  protected CamundaProcessTestContext processTestContext;

  @AfterEach
  void cleanUp() {
    migratorProperties.setSaveSkipReason(Boolean.FALSE);
    migratorProperties.setActiveJoiningParallelGatewayStrategy(SKIP);
  }

  @Test
  public void shouldMigrateEventBasedActivityInstance() {
    // given
    deployer.deployProcessInC7AndC8("eventGateway.bpmn");

    // For C8 correlation variables are required
    Map<String, Object> variables = Variables.createVariables()
        .putValue("catchEvent1CorrelationVariable", "12345")
        .putValue("catchEvent2CorrelationVariable", 99.9);

    ProcessInstance instance = runtimeService.startProcessInstanceByKey("eventGatewayProcessId", variables);

    // when
    runtimeMigrator.start();

    // then
    assertThat(byProcessId("eventGatewayProcessId")).isActive()
        .hasActiveElements(byId("eventGatewayElementId"))
        .hasVariables(Map.of(
            LEGACY_ID_VAR_NAME, instance.getProcessInstanceId(),
            "catchEvent1CorrelationVariable", "12345",
            "catchEvent2CorrelationVariable", 99.9
        ));
    
  }
  
  @Test
  public void shouldSkipProcessInstanceWithActiveJoiningParallelGatewayByDefault() {
    // given
    deployer.deployProcessInC7AndC8("parallelGateway.bpmn");
    ProcessInstance instance = runtimeService.startProcessInstanceByKey("ParallelGatewayProcess");

    // when
    runtimeMigrator.start();

    // then
    logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, instance.getId(),
        formatMessage(ACTIVE_JOINING_PARALLEL_GATEWAY_ERROR, "mergingGatewayActivity", instance.getId())));
    assertThatProcessInstanceCountIsEqualTo(0);
  }

  @Test
  public void shouldMigrateProcessInstanceWithActiveJoiningParallelGatewayWithoutActivatingGateway() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployer.deployProcessInC7AndC8("parallelGateway.bpmn");
    ProcessInstance instance = runtimeService.startProcessInstanceByKey("ParallelGatewayProcess");

    // when
    runtimeMigrator.start();

    // then
    assertThat(byProcessId("ParallelGatewayProcess")).isActive()
        .hasActiveElements(byId("usertaskActivity"))
        .hasNotActivatedElements(byId("mergingGatewayActivity"), byId("Event_1nwat0j"))
        .hasVariables(Map.of(LEGACY_ID_VAR_NAME, instance.getProcessInstanceId()));
    logs.assertDoesNotContain(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, instance.getId(),
        formatMessage(ACTIVE_JOINING_PARALLEL_GATEWAY_ERROR, "mergingGatewayActivity", instance.getId())));
    Long c8ProcessInstanceKey = camundaClient.newProcessInstanceSearchRequest()
        .filter(filter -> filter.processDefinitionId("ParallelGatewayProcess"))
        .execute()
        .items()
        .getFirst()
        .getProcessInstanceKey();
    logs.assertContains(formatMessage(NOT_ACTIVATING_JOINING_PARALLEL_GATEWAY, "mergingGatewayActivity",
        c8ProcessInstanceKey, instance.getId()));

    // when the remaining branch reaches the gateway
    processTestContext.completeUserTask("usertaskActivity");

    // then the gateway keeps waiting for the branch that already arrived in C7
    assertThat(byProcessId("ParallelGatewayProcess")).isActive()
        .hasCompletedElements(byId("usertaskActivity"))
        .hasNotActivatedElements(byId("mergingGatewayActivity"), byId("Event_1nwat0j"));
  }

  @Test
  public void shouldSkipProcessInstanceWithOnlyActiveJoiningParallelGateway() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployOnlyJoiningGatewayRemainsActiveModels();
    ProcessInstance instance = runtimeService.startProcessInstanceByKey("onlyJoiningGatewayProcessId");

    // when
    runtimeMigrator.start();

    // then
    logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, instance.getId(),
        formatMessage(ONLY_ACTIVE_JOINING_PARALLEL_GATEWAYS_ERROR, "[join]", PROCESS_SCOPE, instance.getId())));
    assertThatProcessInstanceCountIsEqualTo(0);
  }

  @Test
  public void shouldSkipProcessInstanceWhenActiveTaskCannotReachOmittedJoiningGateway() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployJoiningGatewayWithUnreachableActiveTaskModels();
    ProcessInstance instance = runtimeService.startProcessInstanceByKey("unreachableJoiningGatewayProcessId");

    // when
    runtimeMigrator.start();

    // then
    logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, instance.getId(),
        formatMessage(ONLY_ACTIVE_JOINING_PARALLEL_GATEWAYS_ERROR, "[join]", PROCESS_SCOPE, instance.getId())));
    assertThatProcessInstanceCountIsEqualTo(0);
  }

  @Test
  public void shouldSkipProcessInstanceWhenActiveTaskCanReachOmittedJoiningGatewayOnlyConditionally() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployJoiningGatewayWithConditionallyUnreachableActiveTaskModels();
    ProcessInstance instance =
        runtimeService.startProcessInstanceByKey("conditionallyUnreachableJoiningGatewayProcessId");

    // when
    runtimeMigrator.start();

    // then
    logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, instance.getId(),
        formatMessage(ONLY_ACTIVE_JOINING_PARALLEL_GATEWAYS_ERROR, "[join]", PROCESS_SCOPE, instance.getId())));
    assertThatProcessInstanceCountIsEqualTo(0);
  }

  @Test
  public void shouldSkipProcessInstanceWhenActiveTaskCanReachOmittedJoiningGatewayOnlyConditionallyInSubprocess() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployJoiningGatewayWithConditionallyUnreachableActiveTaskInSubprocessModels();
    ProcessInstance instance =
        runtimeService.startProcessInstanceByKey("conditionallyUnreachableJoiningGatewayInSubprocessProcessId");

    // when
    runtimeMigrator.start();

    // then
    logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, instance.getId(),
        formatMessage(ONLY_ACTIVE_JOINING_PARALLEL_GATEWAYS_ERROR, "[join]",
            formatMessage(EMBEDDED_SUBPROCESS_SCOPE, "subProcess"), instance.getId())));
    assertThatProcessInstanceCountIsEqualTo(0);
  }

  @Test
  public void shouldSkipProcessInstanceWithOnlyJoiningGatewayInSubprocess() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployJoiningGatewayInSubprocessModels();
    ProcessInstance instance = runtimeService.startProcessInstanceByKey("joiningGatewayInSubprocessProcessId");

    // when
    runtimeMigrator.start();

    // then
    logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, instance.getId(),
        formatMessage(ONLY_ACTIVE_JOINING_PARALLEL_GATEWAYS_ERROR, "[join]",
            formatMessage(EMBEDDED_SUBPROCESS_SCOPE, "subProcess"), instance.getId())));
    assertThatProcessInstanceCountIsEqualTo(0);
  }

  @Test
  public void shouldSkipProcessInstanceWhenActiveTaskCannotReachOmittedJoiningGatewayInSubprocess() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployJoiningGatewayWithUnreachableActiveTaskInSubprocessModels();
    ProcessInstance instance =
        runtimeService.startProcessInstanceByKey("unreachableJoiningGatewayInSubprocessProcessId");

    // when
    runtimeMigrator.start();

    // then
    logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, instance.getId(),
        formatMessage(ONLY_ACTIVE_JOINING_PARALLEL_GATEWAYS_ERROR, "[join]",
            formatMessage(EMBEDDED_SUBPROCESS_SCOPE, "subProcess"), instance.getId())));
    assertThatProcessInstanceCountIsEqualTo(0);
  }

  @Test
  public void shouldNameInnermostSubprocessWhenOnlyJoiningGatewayInNestedSubprocess() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployJoiningGatewayInNestedSubprocessModels();
    ProcessInstance instance = runtimeService.startProcessInstanceByKey("joiningGatewayInNestedSubprocessProcessId");

    // when
    runtimeMigrator.start();

    // then
    logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, instance.getId(),
        formatMessage(ONLY_ACTIVE_JOINING_PARALLEL_GATEWAYS_ERROR, "[join]",
            formatMessage(EMBEDDED_SUBPROCESS_SCOPE, "innerSubProcess"), instance.getId())));
    assertThatProcessInstanceCountIsEqualTo(0);
  }

  @Test
  public void shouldSkipProcessInstanceWhenOmittedJoiningGatewayIsNotParallelGatewayInC8() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployJoiningGatewayChangedToExclusiveMergeModels();
    ProcessInstance instance = runtimeService.startProcessInstanceByKey("joiningGatewayChangedToExclusiveMergeProcessId");

    // when
    runtimeMigrator.start();

    // then
    logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, instance.getId(),
        formatMessage(ONLY_ACTIVE_JOINING_PARALLEL_GATEWAYS_ERROR, "[join]", PROCESS_SCOPE, instance.getId())));
    assertThatProcessInstanceCountIsEqualTo(0);
  }

  @Test
  public void shouldSkipProcessInstanceWhenActiveTaskCanLeavePathToOmittedJoiningGatewayThroughInterruptingTimer() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployJoiningGatewayWithInterruptingTimerOnActiveTaskModels();
    ProcessInstance instance = runtimeService.startProcessInstanceByKey("joiningGatewayWithInterruptingTimerProcessId");

    // when
    runtimeMigrator.start();

    // then
    logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, instance.getId(),
        formatMessage(ONLY_ACTIVE_JOINING_PARALLEL_GATEWAYS_ERROR, "[join]", PROCESS_SCOPE, instance.getId())));
    assertThatProcessInstanceCountIsEqualTo(0);
  }

  @Test
  public void shouldMigrateProcessInstanceWhenRemainingBranchToOmittedJoiningGatewayIsInSubprocess() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployJoiningGatewayReachedFromSubprocessModels();
    ProcessInstance instance = runtimeService.startProcessInstanceByKey("joiningGatewayReachedFromSubprocessProcessId");

    // when
    runtimeMigrator.start();

    // then
    assertThat(byProcessId("joiningGatewayReachedFromSubprocessProcessId")).isActive()
        .hasActiveElements(byId("subProcess"), byId("innerTask"))
        .hasNotActivatedElements(byId("join"), byId("end"))
        .hasVariables(Map.of(LEGACY_ID_VAR_NAME, instance.getProcessInstanceId()));

    // when the remaining branch leaves the subprocess and reaches the gateway
    processTestContext.completeUserTask("innerTask");

    // then the gateway keeps waiting for the branch that already arrived in C7
    assertThat(byProcessId("joiningGatewayReachedFromSubprocessProcessId")).isActive()
        .hasCompletedElements(byId("subProcess"))
        .hasNotActivatedElements(byId("join"), byId("end"));
  }

  @Test
  public void shouldSkipProcessInstanceWhenSubprocessTaskIsRelocatedOutsideSubprocessInC8() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployJoiningGatewayWithSubprocessTaskRelocatedInC8Models();
    ProcessInstance instance = runtimeService.startProcessInstanceByKey("subprocessTaskRelocatedProcessId");

    // when
    runtimeMigrator.start();

    // then
    logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, instance.getId(),
        formatMessage(ONLY_ACTIVE_JOINING_PARALLEL_GATEWAYS_ERROR, "[join]", PROCESS_SCOPE, instance.getId())));
    assertThatProcessInstanceCountIsEqualTo(0);
  }

  @Test
  public void shouldSkipProcessInstanceWhenRemainingBranchesCanTakeAllIncomingFlowsOfReducedJoinInC8() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployJoiningGatewayWithReducedIncomingFlowsModels();
    ProcessInstance instance = runtimeService.startProcessInstanceByKey("reducedJoiningGatewayProcessId");

    // when
    runtimeMigrator.start();

    // then
    logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, instance.getId(),
        formatMessage(ONLY_ACTIVE_JOINING_PARALLEL_GATEWAYS_ERROR, "[join]", PROCESS_SCOPE, instance.getId())));
    assertThatProcessInstanceCountIsEqualTo(0);
  }

  @Test
  public void shouldMigrateProcessInstanceInSubprocessWithDifferentIdInC8ByDefault() {
    // given
    deploySubprocessWithDifferentIdInC8Models();
    ProcessInstance instance = runtimeService.startProcessInstanceByKey("renamedSubprocessProcessId");

    // when
    runtimeMigrator.start();

    // then
    assertThat(byProcessId("renamedSubprocessProcessId")).isActive()
        .hasActiveElements(byId("renamedSubProcess"), byId("innerTask"))
        .hasVariables(Map.of(LEGACY_ID_VAR_NAME, instance.getProcessInstanceId()));
  }

  @Test
  public void shouldMigrateProcessInstanceWhenRemainingBranchReachesOmittedJoiningGatewayThroughExclusiveMerge() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployJoiningGatewayReachedThroughExclusiveMergeModels();
    ProcessInstance instance = runtimeService.startProcessInstanceByKey("exclusiveMergeBeforeJoinProcessId",
        Map.of("takeTaskB", true));

    // when
    runtimeMigrator.start();

    // then
    assertThat(byProcessId("exclusiveMergeBeforeJoinProcessId")).isActive()
        .hasActiveElements(byId("taskB"))
        .hasNotActivatedElements(byId("join"), byId("end"))
        .hasVariables(Map.of(LEGACY_ID_VAR_NAME, instance.getProcessInstanceId()));

    // when the remaining branch passes the merge and reaches the gateway
    processTestContext.completeUserTask("taskB");

    // then the gateway keeps waiting for the branch that already arrived in C7
    assertThat(byProcessId("exclusiveMergeBeforeJoinProcessId")).isActive()
        .hasCompletedElements(byId("taskB"), byId("merge"))
        .hasNotActivatedElements(byId("join"), byId("end"));
  }

  @Test
  public void shouldMigrateProcessInstanceWhenRemainingBranchReachesOmittedJoiningGatewayThroughLinkEvent() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployJoiningGatewayReachedThroughLinkEventModels();
    ProcessInstance instance = runtimeService.startProcessInstanceByKey("linkEventBeforeJoinProcessId");

    // when
    runtimeMigrator.start();

    // then
    assertThat(byProcessId("linkEventBeforeJoinProcessId")).isActive()
        .hasActiveElements(byId("taskB"))
        .hasNotActivatedElements(byId("join"), byId("end"))
        .hasVariables(Map.of(LEGACY_ID_VAR_NAME, instance.getProcessInstanceId()));

    // when the remaining branch passes the link event and reaches the gateway
    processTestContext.completeUserTask("taskB");

    // then the gateway keeps waiting for the branch that already arrived in C7
    assertThat(byProcessId("linkEventBeforeJoinProcessId")).isActive()
        .hasCompletedElements(byId("taskB"), byId("linkThrow"), byId("linkCatch"))
        .hasNotActivatedElements(byId("join"), byId("end"));
  }

  @Test
  public void shouldMigrateProcessInstanceWhenRemainingBranchReachesOmittedJoiningGatewayThroughOneOfDistinctLinks() {
    // given
    migratorProperties.setActiveJoiningParallelGatewayStrategy(MIGRATE_WITHOUT_GATEWAY);
    deployJoiningGatewayReachedThroughDistinctLinkEventsModels();
    ProcessInstance instance = runtimeService.startProcessInstanceByKey("distinctLinksBeforeJoinProcessId");

    // when
    runtimeMigrator.start();

    // then the link throw of taskB only reaches the catch event with the same link name
    assertThat(byProcessId("distinctLinksBeforeJoinProcessId")).isActive()
        .hasActiveElements(byId("taskB"))
        .hasNotActivatedElements(byId("join"), byId("end"))
        .hasVariables(Map.of(LEGACY_ID_VAR_NAME, instance.getProcessInstanceId()));

    // when the remaining branch passes its link event and reaches the gateway
    processTestContext.completeUserTask("taskB");

    // then the gateway keeps waiting for the branch that already arrived in C7
    assertThat(byProcessId("distinctLinksBeforeJoinProcessId")).isActive()
        .hasCompletedElements(byId("taskB"), byId("linkThrowB"), byId("linkCatchB"))
        .hasNotActivatedElements(byId("linkCatchA"), byId("join"), byId("end"));
  }

  protected void deployOnlyJoiningGatewayRemainsActiveModels() {
    String process = "onlyJoiningGatewayProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .parallelGateway("fork")
        .manualTask("task")
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .exclusiveGateway("decide")
        .condition("toBranchEnd", "${true}")
        .endEvent("branchEnd")
        .moveToNode("decide")
        .condition("toJoin", "${false}")
        .connectTo("join")
        .done();

    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .parallelGateway("fork")
        .manualTask("task")
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .exclusiveGateway("decide")
        .defaultFlow()
        .connectTo("join")
        .moveToNode("decide")
        .conditionExpression("true")
        .endEvent("branchEnd")
        .done();

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void deployJoiningGatewayWithUnreachableActiveTaskModels() {
    String process = "unreachableJoiningGatewayProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .parallelGateway("fork")
        .userTask("task")
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .connectTo("join")
        .done();

    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .parallelGateway("fork")
        .userTask("task")
        .zeebeUserTask()
        .endEvent("branchEnd")
        .moveToNode("fork")
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .manualTask("otherTask")
        .connectTo("join")
        .done();

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void deployJoiningGatewayWithConditionallyUnreachableActiveTaskModels() {
    String process = "conditionallyUnreachableJoiningGatewayProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .parallelGateway("fork")
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .userTask("task")
        .exclusiveGateway("route")
        .endEvent("branchEnd")
        .moveToNode("route")
        .condition("toJoin", "${false}")
        .connectTo("join")
        .done();

    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .parallelGateway("fork")
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .userTask("task")
        .zeebeUserTask()
        .exclusiveGateway("route")
        .defaultFlow()
        .endEvent("branchEnd")
        .moveToNode("route")
        .conditionExpression("false")
        .connectTo("join")
        .done();

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void deployJoiningGatewayWithConditionallyUnreachableActiveTaskInSubprocessModels() {
    String process = "conditionallyUnreachableJoiningGatewayInSubprocessProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .subProcess("subProcess")
        .embeddedSubProcess()
        .startEvent("innerStart")
        .parallelGateway("fork")
        .parallelGateway("join")
        .endEvent("innerEnd")
        .moveToNode("fork")
        .userTask("task")
        .exclusiveGateway("route")
        .endEvent("branchEnd")
        .moveToNode("route")
        .condition("toJoin", "${false}")
        .connectTo("join")
        .subProcessDone()
        .endEvent("end")
        .done();

    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .subProcess("subProcess")
        .embeddedSubProcess()
        .startEvent("innerStart")
        .parallelGateway("fork")
        .parallelGateway("join")
        .endEvent("innerEnd")
        .moveToNode("fork")
        .userTask("task")
        .zeebeUserTask()
        .exclusiveGateway("route")
        .defaultFlow()
        .endEvent("branchEnd")
        .moveToNode("route")
        .conditionExpression("false")
        .connectTo("join")
        .subProcessDone()
        .endEvent("end")
        .done();

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void deployJoiningGatewayInSubprocessModels() {
    String process = "joiningGatewayInSubprocessProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .parallelGateway("outerFork")
        .subProcess("subProcess")
        .embeddedSubProcess()
        .startEvent("innerStart")
        .parallelGateway("innerFork")
        .manualTask("innerTask")
        .parallelGateway("join")
        .endEvent("innerEnd")
        .moveToNode("innerFork")
        .exclusiveGateway("decide")
        .condition("toBranchEnd", "${true}")
        .endEvent("branchEnd")
        .moveToNode("decide")
        .condition("toJoin", "${false}")
        .connectTo("join")
        .subProcessDone()
        .parallelGateway("outerJoin")
        .endEvent("end")
        .moveToNode("outerFork")
        .userTask("outsideTask")
        .connectTo("outerJoin")
        .done();

    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .parallelGateway("outerFork")
        .subProcess("subProcess")
        .embeddedSubProcess()
        .startEvent("innerStart")
        .parallelGateway("innerFork")
        .manualTask("innerTask")
        .parallelGateway("join")
        .endEvent("innerEnd")
        .moveToNode("innerFork")
        .exclusiveGateway("decide")
        .defaultFlow()
        .connectTo("join")
        .moveToNode("decide")
        .conditionExpression("true")
        .endEvent("branchEnd")
        .subProcessDone()
        .parallelGateway("outerJoin")
        .endEvent("end")
        .moveToNode("outerFork")
        .userTask("outsideTask")
        .zeebeUserTask()
        .connectTo("outerJoin")
        .done();

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void deployJoiningGatewayWithUnreachableActiveTaskInSubprocessModels() {
    String process = "unreachableJoiningGatewayInSubprocessProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .parallelGateway("outerFork")
        .subProcess("subProcess")
        .embeddedSubProcess()
        .startEvent("innerStart")
        .parallelGateway("innerFork")
        .userTask("innerTask")
        .parallelGateway("join")
        .endEvent("innerEnd")
        .moveToNode("innerFork")
        .connectTo("join")
        .subProcessDone()
        .parallelGateway("outerJoin")
        .endEvent("end")
        .moveToNode("outerFork")
        .userTask("outsideTask")
        .connectTo("outerJoin")
        .done();

    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .parallelGateway("outerFork")
        .subProcess("subProcess")
        .embeddedSubProcess()
        .startEvent("innerStart")
        .parallelGateway("innerFork")
        .userTask("innerTask")
        .zeebeUserTask()
        .endEvent("branchEnd")
        .moveToNode("innerFork")
        .parallelGateway("join")
        .endEvent("innerEnd")
        .moveToNode("innerFork")
        .manualTask("otherInnerTask")
        .connectTo("join")
        .subProcessDone()
        .parallelGateway("outerJoin")
        .endEvent("end")
        .moveToNode("outerFork")
        .userTask("outsideTask")
        .zeebeUserTask()
        .connectTo("outerJoin")
        .done();

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void deployJoiningGatewayInNestedSubprocessModels() {
    String process = "joiningGatewayInNestedSubprocessProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .parallelGateway("outerFork")
        .subProcess("outerSubProcess")
        .embeddedSubProcess()
        .startEvent("outerSubStart")
        .subProcess("innerSubProcess")
        .embeddedSubProcess()
        .startEvent("innerStart")
        .parallelGateway("innerFork")
        .manualTask("innerTask")
        .parallelGateway("join")
        .endEvent("innerEnd")
        .moveToNode("innerFork")
        .exclusiveGateway("decide")
        .condition("toBranchEnd", "${true}")
        .endEvent("branchEnd")
        .moveToNode("decide")
        .condition("toJoin", "${false}")
        .connectTo("join")
        .subProcessDone()
        .endEvent("outerSubEnd")
        .subProcessDone()
        .parallelGateway("outerJoin")
        .endEvent("end")
        .moveToNode("outerFork")
        .userTask("outsideTask")
        .connectTo("outerJoin")
        .done();

    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .parallelGateway("outerFork")
        .subProcess("outerSubProcess")
        .embeddedSubProcess()
        .startEvent("outerSubStart")
        .subProcess("innerSubProcess")
        .embeddedSubProcess()
        .startEvent("innerStart")
        .parallelGateway("innerFork")
        .manualTask("innerTask")
        .parallelGateway("join")
        .endEvent("innerEnd")
        .moveToNode("innerFork")
        .exclusiveGateway("decide")
        .defaultFlow()
        .connectTo("join")
        .moveToNode("decide")
        .conditionExpression("true")
        .endEvent("branchEnd")
        .subProcessDone()
        .endEvent("outerSubEnd")
        .subProcessDone()
        .parallelGateway("outerJoin")
        .endEvent("end")
        .moveToNode("outerFork")
        .userTask("outsideTask")
        .zeebeUserTask()
        .connectTo("outerJoin")
        .done();

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void deployJoiningGatewayChangedToExclusiveMergeModels() {
    String process = "joiningGatewayChangedToExclusiveMergeProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .parallelGateway("fork")
        .userTask("task")
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .connectTo("join")
        .done();

    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .parallelGateway("fork")
        .userTask("task")
        .zeebeUserTask()
        .exclusiveGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .connectTo("join")
        .done();

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void deployJoiningGatewayWithInterruptingTimerOnActiveTaskModels() {
    String process = "joiningGatewayWithInterruptingTimerProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .parallelGateway("fork")
        .userTask("task")
        .boundaryEvent("timer")
        .timerWithDuration("PT1H")
        .endEvent("timerEnd")
        .moveToActivity("task")
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .connectTo("join")
        .done();

    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .parallelGateway("fork")
        .userTask("task")
        .zeebeUserTask()
        .boundaryEvent("timer")
        .timerWithDuration("PT1H")
        .endEvent("timerEnd")
        .moveToActivity("task")
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .connectTo("join")
        .done();

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void deployJoiningGatewayReachedFromSubprocessModels() {
    String process = "joiningGatewayReachedFromSubprocessProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .parallelGateway("fork")
        .subProcess("subProcess")
        .embeddedSubProcess()
        .startEvent("innerStart")
        .userTask("innerTask")
        .endEvent("innerEnd")
        .subProcessDone()
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .connectTo("join")
        .done();

    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .parallelGateway("fork")
        .subProcess("subProcess")
        .embeddedSubProcess()
        .startEvent("innerStart")
        .userTask("innerTask")
        .zeebeUserTask()
        .endEvent("innerEnd")
        .subProcessDone()
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .connectTo("join")
        .done();

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void deployJoiningGatewayWithSubprocessTaskRelocatedInC8Models() {
    String process = "subprocessTaskRelocatedProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .parallelGateway("fork")
        .subProcess("subProcess")
        .embeddedSubProcess()
        .startEvent("innerStart")
        .userTask("innerTask")
        .endEvent("innerEnd")
        .subProcessDone()
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .connectTo("join")
        .done();

    // innerTask moves to a separate root-level path, so activating it no longer recreates the subprocess
    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .parallelGateway("fork")
        .subProcess("subProcess")
        .embeddedSubProcess()
        .startEvent("innerStart")
        .manualTask("otherInnerTask")
        .endEvent("innerEnd")
        .subProcessDone()
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .connectTo("join")
        .moveToNode("fork")
        .userTask("innerTask")
        .zeebeUserTask()
        .endEvent("innerTaskEnd")
        .done();

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void deployJoiningGatewayWithReducedIncomingFlowsModels() {
    String process = "reducedJoiningGatewayProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .parallelGateway("fork")
        .manualTask("taskA")
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .userTask("taskB")
        .connectTo("join")
        .moveToNode("fork")
        .userTask("taskC")
        .connectTo("join")
        .moveToNode("fork")
        .userTask("taskD")
        .connectTo("join")
        .done();

    // taskB reaches the join directly and taskC/taskD through an exclusive merge, so the remaining branches alone
    // take both incoming flows of the join
    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .parallelGateway("fork")
        .userTask("taskB")
        .zeebeUserTask()
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .userTask("taskC")
        .zeebeUserTask()
        .exclusiveGateway("merge")
        .connectTo("join")
        .moveToNode("fork")
        .userTask("taskD")
        .zeebeUserTask()
        .connectTo("merge")
        .done();

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void deploySubprocessWithDifferentIdInC8Models() {
    String process = "renamedSubprocessProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .subProcess("subProcess")
        .embeddedSubProcess()
        .startEvent("innerStart")
        .userTask("innerTask")
        .endEvent("innerEnd")
        .subProcessDone()
        .endEvent("end")
        .done();

    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .subProcess("renamedSubProcess")
        .embeddedSubProcess()
        .startEvent("innerStart")
        .userTask("innerTask")
        .zeebeUserTask()
        .endEvent("innerEnd")
        .subProcessDone()
        .endEvent("end")
        .done();

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void deployJoiningGatewayReachedThroughExclusiveMergeModels() {
    String process = "exclusiveMergeBeforeJoinProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .parallelGateway("fork")
        .manualTask("taskA")
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .exclusiveGateway("decide")
        .condition("toTaskB", "${takeTaskB}")
        .userTask("taskB")
        .exclusiveGateway("merge")
        .connectTo("join")
        .moveToNode("decide")
        .condition("toTaskC", "${!takeTaskB}")
        .userTask("taskC")
        .connectTo("merge")
        .done();

    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .parallelGateway("fork")
        .manualTask("taskA")
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .exclusiveGateway("decide")
        .defaultFlow()
        .userTask("taskC")
        .zeebeUserTask()
        .exclusiveGateway("merge")
        .connectTo("join")
        .moveToNode("decide")
        .conditionExpression("takeTaskB")
        .userTask("taskB")
        .zeebeUserTask()
        .connectTo("merge")
        .done();

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void deployJoiningGatewayReachedThroughLinkEventModels() {
    String process = "linkEventBeforeJoinProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .parallelGateway("fork")
        .manualTask("taskA")
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .userTask("taskB")
        .connectTo("join")
        .done();

    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .parallelGateway("fork")
        .manualTask("taskA")
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .userTask("taskB")
        .zeebeUserTask()
        .intermediateThrowEvent("linkThrow")
        .link("toJoin")
        .done();
    addLinkCatchEventTo(c8Model, process, "linkCatch", "toJoin", "join");

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void deployJoiningGatewayReachedThroughDistinctLinkEventsModels() {
    String process = "distinctLinksBeforeJoinProcessId";
    var c7Model = org.camunda.bpm.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .parallelGateway("fork")
        .manualTask("taskA")
        .parallelGateway("join")
        .endEvent("end")
        .moveToNode("fork")
        .userTask("taskB")
        .connectTo("join")
        .done();

    // each branch reaches its own incoming flow of the join through a differently named link
    var c8Model = io.camunda.zeebe.model.bpmn.Bpmn.createExecutableProcess(process)
        .startEvent("start")
        .zeebeEndExecutionListener("migrator")
        .parallelGateway("fork")
        .manualTask("taskA")
        .intermediateThrowEvent("linkThrowA")
        .link("toJoinA")
        .moveToNode("fork")
        .userTask("taskB")
        .zeebeUserTask()
        .intermediateThrowEvent("linkThrowB")
        .link("toJoinB")
        .moveToNode("fork")
        .parallelGateway("join")
        .endEvent("end")
        .done();
    removeSequenceFlowBetween(c8Model, "fork", "join");
    addLinkCatchEventTo(c8Model, process, "linkCatchA", "toJoinA", "join");
    addLinkCatchEventTo(c8Model, process, "linkCatchB", "toJoinB", "join");

    deployer.deployModelInstance(process, c7Model, c8Model);
  }

  protected void removeSequenceFlowBetween(io.camunda.zeebe.model.bpmn.BpmnModelInstance model, String sourceId,
      String targetId) {
    io.camunda.zeebe.model.bpmn.instance.FlowNode source = model.getModelElementById(sourceId);
    io.camunda.zeebe.model.bpmn.instance.FlowNode target = model.getModelElementById(targetId);
    var sequenceFlow = source.getOutgoing().stream()
        .filter(flow -> flow.getTarget() == target)
        .findFirst()
        .orElseThrow();
    source.getOutgoing().remove(sequenceFlow);
    target.getIncoming().remove(sequenceFlow);
    model.getModelElementsByType(io.camunda.zeebe.model.bpmn.instance.bpmndi.BpmnEdge.class)
        .stream()
        .filter(edge -> edge.getBpmnElement() == sequenceFlow)
        .toList()
        .forEach(edge -> edge.getParentElement().removeChildElement(edge));
    sequenceFlow.getParentElement().removeChildElement(sequenceFlow);
  }

  protected void addLinkCatchEventTo(io.camunda.zeebe.model.bpmn.BpmnModelInstance model, String processId,
      String catchEventId, String linkName, String targetId) {
    io.camunda.zeebe.model.bpmn.instance.Process process = model.getModelElementById(processId);
    io.camunda.zeebe.model.bpmn.instance.FlowNode target = model.getModelElementById(targetId);

    var linkEventDefinition = model.newInstance(io.camunda.zeebe.model.bpmn.instance.LinkEventDefinition.class);
    linkEventDefinition.setId(catchEventId + "Definition");
    linkEventDefinition.setName(linkName);
    var catchEvent = model.newInstance(io.camunda.zeebe.model.bpmn.instance.IntermediateCatchEvent.class);
    catchEvent.setId(catchEventId);
    catchEvent.getEventDefinitions().add(linkEventDefinition);
    process.addChildElement(catchEvent);

    var sequenceFlow = model.newInstance(io.camunda.zeebe.model.bpmn.instance.SequenceFlow.class);
    sequenceFlow.setId(catchEventId + "To" + targetId);
    process.addChildElement(sequenceFlow);
    sequenceFlow.setSource(catchEvent);
    sequenceFlow.setTarget(target);
    catchEvent.getOutgoing().add(sequenceFlow);
    target.getIncoming().add(sequenceFlow);
  }
}
