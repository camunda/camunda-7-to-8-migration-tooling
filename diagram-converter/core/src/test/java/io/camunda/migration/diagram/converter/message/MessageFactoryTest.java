/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.message;

import static io.camunda.migration.diagram.converter.message.MessageFactory.*;
import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.*;

import io.camunda.migration.diagram.converter.DiagramCheckResult.Severity;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.Test;

// TODO create more fine-grained tests
public class MessageFactoryTest {

  private static String random() {
    return RandomStringUtils.secure().nextAlphabetic(10);
  }

  @Test
  void shouldBuildScriptJobType() {
    Message message = MessageFactory.scriptJobType(random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildInclusiveGatewayJoin() {
    Message message = MessageFactory.inclusiveGatewayJoin();
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildMap() {
    Message message = MessageFactory.map();
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildScript() {
    Message message = MessageFactory.script();
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildCollection() {
    Message message = MessageFactory.collection(random(), random(), random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildProperty() {
    Message message = MessageFactory.property(random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildResource() {
    Message message = MessageFactory.resource(random(), random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildInputOutputParameterIsNoExpression() {
    Message message = MessageFactory.inputOutputParameterIsNoExpression(random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildLocalVariablePropagationNotSupported() {
    Message message = MessageFactory.localVariablePropagationNotSupported();
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildInOutBusinessKeyNotSupported() {
    Message message = MessageFactory.inOutBusinessKeyNotSupported(random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildTopic() {
    Message message = MessageFactory.topic(random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildFormData() {
    Message message = MessageFactory.formData(random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildFormKey() {
    for (io.camunda.migration.diagram.converter.FormKeyType formKeyType :
        io.camunda.migration.diagram.converter.FormKeyType.values()) {
      Message message = MessageFactory.formKey(random(), random(), random(), formKeyType);
      assertNotNull(message);
      assertNotNull(message.getMessage());
    }
  }

  @Test
  void shouldBuildScriptFormat() {
    Message message = MessageFactory.scriptFormat(random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildInAllNotRecommendedHint() {
    Message message = MessageFactory.inAllHint();
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildOutAllNotRecommendedHint() {
    Message message = MessageFactory.outAllHint();
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildElementNotSupported() {
    Message message = MessageFactory.elementNotSupported(random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildLoopCardinality() {
    Message message = MessageFactory.loopCardinality();
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildAttributeNotSupported() {
    Message message = MessageFactory.attributeNotSupported("attributeName", "element", "value");
    assertNotNull(message);
    assertThat(message.getMessage())
        .isEqualTo("Attribute 'attributeName' with value 'value' on 'element' is not supported.");
  }

  @Test
  void shouldBuildAttributeRemoved() {
    Message message = MessageFactory.attributeRemoved(random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildCorrelationKeyHint() {
    Message message = MessageFactory.correlationKeyHint();
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildConnectorId() {
    Message message = MessageFactory.connectorId(random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildResultVariableBusinessRule() {
    Message message = MessageFactory.resultVariableBusinessRule(random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildResultVariableRest() {
    Message message = MessageFactory.resultVariableRest(random(), random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildElementVariable() {
    Message message = MessageFactory.elementVariable(random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildFailedJobRetryTimeCycle() {
    Message message = MessageFactory.failedJobRetryTimeCycle(random(), random(), 3, random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildFailedJobRetryTimeCycleRemoved() {
    Message message = MessageFactory.failedJobRetryTimeCycleRemoved(random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildFailedJobRetryTimeCycleError() {
    Message message = MessageFactory.failedJobRetryTimeCycleError(random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildErrorEventDefinition() {
    Message message = MessageFactory.errorEventDefinition(random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildTaskListener() {
    Message message =
        MessageFactory.taskListenerNotSupported(
            "create", "delegateExpression", "my tasklistener implementation");
    assertNotNull(message);
    assertThat(message.getMessage())
        .isEqualTo(
            "Task Listener at 'create' with implementation 'delegateExpression' 'my tasklistener implementation' cannot be transformed.");
  }

  @Test
  void shouldBuildPotentialStarter() {
    Message message = MessageFactory.potentialStarter(random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildDelegateImplementation() {
    Message message = MessageFactory.delegateImplementation(random(), random(), random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildFieldContent() {
    Message message = MessageFactory.fieldContent(random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildInputOutput() {
    Message message = MessageFactory.inputOutput();
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildCamundaScript() {
    Message message =
        MessageFactory.camundaScript("var message = \"hello world\"", "javascript", "taskListener");
    assertNotNull(message);
    assertThat(message.getMessage())
        .isEqualTo(
            "Element 'script' cannot be transformed. Script 'var message = \"hello world\"' with format 'javascript' on 'taskListener'.");
  }

  @Test
  void shouldBuildConnectorHint() {
    Message message = MessageFactory.connectorHint();
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildCollectionHint() {
    Message message = MessageFactory.collectionHint();
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildExecutionListener() {
    Message message =
        MessageFactory.executionListenerNotSupported(
            "start", "delegateExpression", "${myExecutionListener}");
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertThat(message.getMessage())
        .isEqualTo(
            "Execution Listener at 'start' with implementation 'delegateExpression' '${myExecutionListener}' cannot be transformed.");
  }

  @Test
  void shouldBuildExecutionListenerOnStartEvent() {
    Message message =
        MessageFactory.executionListenerOnStartEventNotSupported(
            "start", "delegateExpression", "${myExecutionListener}");
    assertThat(message.getSeverity()).isEqualTo(Severity.TASK);
    assertThat(message.getMessage())
        .isEqualTo(
            "Execution Listener at 'start' with implementation 'delegateExpression' '${myExecutionListener}' on a BPMN start event cannot be transformed. For Camunda 8.6 or later, review moving it to the containing process or subprocess start listener. For earlier targets, use a manual migration.");
    assertThat(message.getLink())
        .isEqualTo(
            "https://docs.camunda.io/docs/components/concepts/execution-listeners/#limitations");
  }

  @Test
  void shouldBuildExecutionListenerSupported() {
    Message message = MessageFactory.executionListenerSupported("start", "${myExecutionListener}");
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertThat(message.getMessage())
        .isEqualTo(
            "Execution Listener at 'start' with implementation '${myExecutionListener}' can be transformed to a job worker. Please adjust the job type.");
  }

  @Test
  void shouldBuildElementNotSupportedHint() {
    Message message = MessageFactory.elementNotSupportedHint(random(), random());
    assertNotNull(message);
    assertNotNull(message.getMessage());
  }

  @Test
  void shouldBuildElementAvailableInFutureVersion() {
    Message message =
        MessageFactory.elementAvailableInFutureVersion("inclusiveGateway", "8.0.0", "8.1.0");
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertThat(message.getMessage())
        .isEqualTo(
            "Element 'inclusiveGateway' is not supported in Zeebe version '8.0.0'. It is available in version '8.1.0'.");
    assertThat(message.getPlannedTargetVersion()).isEqualTo("8.1.0");
  }

  @Test
  void shouldBuildInternalScript() {
    Message message = MessageFactory.internalScript();
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertNotNull(message.getSeverity());
    assertThat(message.getMessage()).isEqualTo("Script is transformed to Zeebe script.");
  }

  @Test
  void shouldBuildResultVariableInternalScript() {
    Message message = MessageFactory.resultVariableInternalScript();
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertNotNull(message.getSeverity());
    assertThat(message.getMessage())
        .isEqualTo("Result variable is set to Zeebe script result variable.");
  }

  @Test
  void shouldBuildErrorCodeNoExpression() {
    Message message = errorCodeNoExpression();
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertNotNull(message.getSeverity());
    assertThat(message.getMessage()).isEqualTo("Error code cannot be an expression.");
  }

  @Test
  void shouldBuildEscalationCodeNoExpression() {
    Message message = escalationCodeNoExpression();
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertNotNull(message.getSeverity());
    assertThat(message.getMessage()).isEqualTo("Escalation code cannot be an expression.");
  }

  @Test
  void shouldBuildDelegateImplementationNoDefaultJobType() {
    String implementationType = random();
    String binding = random();
    Message message = delegateImplementationNoDefaultJobType(implementationType, binding);
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertNotNull(message.getSeverity());
    assertThat(message.getMessage())
        .isEqualTo(
            "Job type for delegate of type '"
                + implementationType
                + "' bound to '"
                + binding
                + "' was intentionally left blank.");
  }

  @Test
  void shouldBuildTimerExpressionNotSupported() {
    String timerType = random();
    String timerValue = random();
    String eventType = random();
    String semanticVersion = random();
    Message message =
        timerExpressionNotSupported(timerType, timerValue, eventType, semanticVersion);
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertNotNull(message.getSeverity());
    assertThat(message.getMessage())
        .isEqualTo(
            "Timer of type '"
                + timerType
                + "' with value '"
                + timerValue
                + "' is not supported for event type '"
                + eventType
                + "' in Zeebe version '"
                + semanticVersion
                + "'.");
  }

  @Test
  void shouldBuildResourceOnConditionalFlow() {
    String resource = random();
    Message message = resourceOnConditionalFlow(resource);
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertNotNull(message.getSeverity());
    assertThat(message.getMessage())
        .isEqualTo("Please translate the content from '%s' to a valid FEEL expression.", resource);
  }

  @Test
  void shouldBuildScriptOnConditionalFlow() {
    String script = random();
    String language = random();
    Message message = scriptOnConditionalFlow(language, script);
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertNotNull(message.getSeverity());
    assertThat(message.getMessage())
        .isEqualTo(
            "Please translate the %s script from '%s' to a valid FEEL expression.",
            language, script);
  }

  @Test
  void shouldBuildConditionExpressionFeel() {
    String oldExpression = random();
    String newExpression = random();
    Message message = conditionExpressionFeel(oldExpression, newExpression);
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertNotNull(message.getSeverity());
    assertThat(message.getMessage())
        .isEqualTo(
            "FEEL Condition expression: Please review transformed expression: '%s' -> '%s'. Check for custom FEEL functions as they are not supported by Zeebe.",
            oldExpression, newExpression);
  }

  @Test
  void shouldBuildResourceOnConditionalEvent() {
    String resource = random();
    Message message = resourceOnConditionalEvent(resource);
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertNotNull(message.getSeverity());
    assertThat(message.getMessage())
        .isEqualTo("Please translate the content from '%s' to a valid FEEL expression.", resource);
  }

  @Test
  void shouldBuildScriptOnConditionalEvent() {
    String script = random();
    String language = random();
    Message message = scriptOnConditionalEvent(language, script);
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertNotNull(message.getSeverity());
    assertThat(message.getMessage())
        .isEqualTo(
            "Please translate the %s script from '%s' to a valid FEEL expression.",
            language, script);
  }

  @Test
  void shouldBuildDelegateExpressionAsJobType() {
    String jobType = random();
    String expression = random();
    Message message = delegateExpressionAsJobType(jobType, expression);
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertNotNull(message.getSeverity());
    assertThat(message.getMessage())
        .isEqualTo(
            "Delegate class or expression '%s' has been transformed to job type '%s'.",
            expression, jobType);
  }

  @Test
  void shouldBuildDelegateExpressionAsJobTypeNull() {
    String jobType = random();
    Message message = delegateExpressionAsJobTypeNull(jobType);
    assertNotNull(message);
    assertNotNull(message.getMessage());
    assertNotNull(message.getSeverity());
    assertThat(message.getMessage())
        .isEqualTo(
            "Delegate expression %s could not be transformed to job type. Please define manually.",
            jobType);
  }

  @Test
  void shouldBuildInputOutputParameterFeelScript() {
    String elementLocalName = random();
    String parameterName = random();
    String feelScript = random();
    Message message =
        MessageFactory.inputOutputParameterFeelScript(elementLocalName, parameterName, feelScript);
    assertNotNull(message);
    assertThat(message.getMessage())
        .isEqualTo(
            "Element '%s' was transformed. Parameter '%s': '%s' has been mapped.",
            elementLocalName, parameterName, feelScript);
  }

  @Test
  void shouldBuildExpressionMethodAsJobType() {
    String jobType = random();
    String expression = random();
    Message message = expressionMethodAsJobType(jobType, expression);
    assertThat(message).isNotNull();
    assertThat(message.getMessage())
        .isEqualTo(
            "Expression '%s' was written to a header attribute and job type set to '%s'.",
            expression, jobType);
  }

  @Test
  void shouldBuildDataMigrationStartListenerAdded() {
    String elementLocalName = random();
    String listenerJobType = random();
    Message message = dataMigrationStartListenerAdded(listenerJobType, elementLocalName);
    assertThat(message).isNotNull();
    assertThat(message.getMessage())
        .isEqualTo(
            "Added execution listener '%s' to blank start event '%s' to be used by Camunda 7 Data Migrator.",
            listenerJobType, elementLocalName);
  }

  @Test
  void shouldBuildAllInSignalEvent() {
    Message message = allInSignalEvent();
    assertThat(message).isNotNull();
    assertThat(message.getMessage())
        .isEqualTo("Propagating all variables into a signal event is not possible with Camunda 8.");
  }

  @Test
  void shouldBuildDeleteEventFilterOnConditionalEvent() {
    String elementId = random();
    Message message = deleteEventFilterOnConditionalEvent(elementId);
    assertThat(message).isNotNull();
    assertThat(message.getMessage())
        .isEqualTo(
            "Variable event 'delete' is not supported in conditional event filter on '%s'. C8 only supports 'create' and 'update'. IMPORTANT: The condition will no longer trigger when variables are deleted. Please redesign if your process relies on delete events (e.g., set variables to null instead of deleting them).",
            elementId);
  }

  @Test
  void shouldBuildVariableNameFilterOnConditionalEvent() {
    String elementId = random();
    Message message = variableNameFilterOnConditionalEvent(elementId);
    assertThat(message).isNotNull();
    assertThat(message.getMessage())
        .isEqualTo(
            "Variable name filter is not supported in conditional event on '%s'. Camunda 8 determines when to evaluate the FEEL expression from the expression itself.",
            elementId);
  }

  @Test
  void shouldBuildPriorityScalesMerged() {
    Message message = priorityScalesMerged();
    assertThat(message).isNotNull();
    assertThat(message.getSeverity()).isEqualTo(Severity.REVIEW);
    assertThat(message.getMessage())
        .isEqualTo(
            "'camunda:jobPriority' and 'camunda:taskPriority' have been mapped into a single Camunda 8 priority range ('zeebe:jobPriorityDefinition'). Verify that the numeric scales are consistent with your runtime expectations.");
  }

  @Test
  void shouldBuildJobPriorityCollision() {
    String elementLocalName = "serviceTask";
    String jobPriority = "20";
    String taskPriority = "80";
    Message message = jobPriorityCollision(elementLocalName, jobPriority, taskPriority);
    assertThat(message).isNotNull();
    assertThat(message.getSeverity()).isEqualTo(Severity.REVIEW);
    assertThat(message.getMessage())
        .isEqualTo(
            "Both 'camunda:jobPriority' (value '20') and 'camunda:taskPriority' (value '80') are defined on 'serviceTask'. Camunda 8 has a single job priority slot; the converter used 'taskPriority' and ignored 'jobPriority'.");
  }

  @Test
  void shouldBuildUserTaskPriorityCollision() {
    Message message = userTaskPriorityCollision("review", "20", "80");
    assertThat(message).isNotNull();
    assertThat(message.getSeverity()).isEqualTo(Severity.REVIEW);
    assertThat(message.getMessage())
        .isEqualTo(
            "Both 'camunda:jobPriority' (value '20') and 'camunda:taskPriority' (value '80') are defined on user task 'review'. Neither priority maps to the Camunda 8 user-task priority slot. Handle both priorities manually.");
    assertThat(message.getLink())
        .isEqualTo(
            "https://docs.camunda.io/docs/components/modeler/bpmn/user-tasks/#define-user-task-priority");
  }

  @Test
  void shouldBuildPriorityInvalid() {
    String elementLocalName = "serviceTask";
    String value = "9999999999";
    Message message = priorityInvalid(elementLocalName, value);
    assertThat(message).isNotNull();
    assertThat(message.getSeverity()).isEqualTo(Severity.TASK);
    assertThat(message.getMessage())
        .isEqualTo(
            "Priority '9999999999' on 'serviceTask' is not a valid Camunda 8 priority value. Priority was not set; please define a valid expression or integer value manually.");
  }

  @Test
  void shouldBuildPriorityNotMigrated() {
    String elementType = "userTask";
    String elementId = "review";
    String value = "30";
    Message message = priorityNotMigrated(elementType, elementId, value);
    assertThat(message).isNotNull();
    assertThat(message.getSeverity()).isEqualTo(Severity.WARNING);
    assertThat(message.getMessage())
        .isEqualTo(
            "Camunda 8 has no job-priority slot for 'userTask'. Priority '30' on 'userTask' 'review' was not migrated. Handle the priority manually.");
  }

  @Test
  void shouldBuildPriorityNotMigratedWithBlankId() {
    Message message = priorityNotMigrated("messageEventDefinition", null, "23");
    assertThat(message).isNotNull();
    assertThat(message.getSeverity()).isEqualTo(Severity.WARNING);
    assertThat(message.getMessage())
        .isEqualTo(
            "Camunda 8 has no job-priority slot for 'messageEventDefinition'. Priority '23' on 'messageEventDefinition' with null id was not migrated. Handle the priority manually.");
  }

  @Test
  void shouldBuildUserTaskPriorityNotMigrated() {
    Message message = userTaskPriorityNotMigrated("jobPriority", "review", "30");
    assertThat(message).isNotNull();
    assertThat(message.getSeverity()).isEqualTo(Severity.TASK);
    assertThat(message.getMessage())
        .isEqualTo(
            "Camunda 7 'jobPriority' value '30' on user task 'review' has no direct equivalent for a Camunda 8 user task and was not migrated. Preserve the user-task implementation and handle this priority manually.");
    assertThat(message.getLink())
        .isEqualTo(
            "https://docs.camunda.io/docs/components/modeler/bpmn/user-tasks/#define-user-task-priority");
  }

  @Test
  void shouldBuildGeneratedIdOnConditionalEventDefinition() {
    String parentElementId = random();
    String generatedId = "ConditionalEventDefinition_" + random();
    Message message = generatedIdOnConditionalEventDefinition(parentElementId, generatedId);
    assertThat(message).isNotNull();
    assertThat(message.getMessage())
        .isEqualTo(
            "Generated id '%s' for conditionalEventDefinition on element '%s'. Camunda 8 requires an 'id' on conditionalEventDefinition elements.",
            generatedId, parentElementId);
  }
}
