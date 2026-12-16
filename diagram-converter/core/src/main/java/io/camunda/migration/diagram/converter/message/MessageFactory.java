/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.message;

import io.camunda.migration.diagram.converter.FormKeyRedactor;
import io.camunda.migration.diagram.converter.FormKeyType;
import java.util.Collections;
import java.util.Map;
import org.apache.commons.lang3.StringUtils;

public class MessageFactory {
  private static final String FORM_FEEL_EXPRESSIONS_LINK =
      "https://docs.camunda.io/docs/components/modeler/feel/what-is-feel/";
  private static final MessageFactory INSTANCE = new MessageFactory();

  private final MessageTemplateProvider messageTemplateProvider = new MessageTemplateProvider();
  private final MessageTemplateProcessor messageTemplateProcessor = new MessageTemplateProcessor();

  private MessageFactory() {}

  public static Message elementAvailableInFutureVersion(
      String elementLocalName, String semanticVersion, String futureVersion) {
    ComposedMessage message =
        INSTANCE.composeMessage(
            "element-available-in-future-version",
            ContextBuilder.builder()
                .context(elementNotSupportedPrefix(elementLocalName, semanticVersion))
                .entry("futureVersion", futureVersion)
                .build());
    message.setPlannedTargetVersion(futureVersion);
    return message;
  }

  public static Message inclusiveGatewayJoin() {
    return INSTANCE.staticMessage("inclusive-gateway-join");
  }

  public static Message collectionHint() {
    return INSTANCE.staticMessage("collection-hint");
  }

  public static Message elementNotSupportedHint(String elementLocalName, String semanticVersion) {
    return INSTANCE.composeMessage(
        "element-not-supported-hint",
        ContextBuilder.builder()
            .context(elementNotSupportedPrefix(elementLocalName, semanticVersion))
            .build());
  }

  public static Message collection(
      String attributeLocalName,
      String elementLocalName,
      String juelExpression,
      String feelExpression) {
    return INSTANCE.composeMessage(
        "collection",
        ContextBuilder.builder()
            .context(
                supportedAttributeExpression(
                    attributeLocalName, elementLocalName, juelExpression, feelExpression))
            .build());
  }

  public static Message conditionExpressionFeel(
      String oldFeelExpression, String newFeelExpression) {
    return INSTANCE.composeMessage(
        "condition-expression-feel",
        ContextBuilder.builder()
            .context(expressionTransformationResult(oldFeelExpression, newFeelExpression))
            .build());
  }

  public static Message inputOutputParameterIsNoExpression(
      String elementLocalName, String parameterName) {
    return INSTANCE.composeMessage(
        "input-output-parameter-is-no-expression",
        ContextBuilder.builder()
            .context(elementNotTransformablePrefix(elementLocalName))
            .entry("parameterName", parameterName)
            .build());
  }

  public static Message inputOutputParameterFeelScript(
      String elementLocalName, String parameterName, String feelScript) {
    return INSTANCE.composeMessage(
        "input-output-parameter-feel-script",
        ContextBuilder.builder()
            .entry("parameterName", parameterName)
            .context(elementTransformedPrefix(elementLocalName))
            .entry("feelScript", feelScript)
            .build());
  }

  public static Message localVariablePropagationNotSupported() {
    return INSTANCE.staticMessage("local-variable-propagation-not-supported-hint");
  }

  public static Message inAllHint() {
    return INSTANCE.staticMessage("in-all-hint");
  }

  public static Message outAllHint() {
    return INSTANCE.staticMessage("out-all-hint");
  }

  public static Message outAllMappingConflict() {
    return INSTANCE.staticMessage("out-all-mapping-conflict");
  }

  public static Message inOutBusinessKeyNotSupported(String elementLocalName) {
    return INSTANCE.composeMessage(
        "in-out-business-key-not-supported",
        ContextBuilder.builder()
            .context(businessKeyNotSupported())
            .context(elementNotTransformablePrefix(elementLocalName))
            .build());
  }

  public static Message inOutBusinessKey(String businessKey) {
    return INSTANCE.composeMessage(
        "in-out-business-key", ContextBuilder.builder().entry("businessKey", businessKey).build());
  }

  public static Message elementNotSupported(String elementLocalName, String semanticVersion) {
    return INSTANCE.composeMessage(
        "element-not-supported",
        ContextBuilder.builder()
            .context(elementNotSupportedPrefix(elementLocalName, semanticVersion))
            .build());
  }

  public static Message script() {
    return INSTANCE.staticMessage("script");
  }

  public static Message scriptConnector() {
    return INSTANCE.staticMessage("script-connector");
  }

  public static Message scriptConnectorMappedContext() {
    return INSTANCE.staticMessage("script-connector-mapped-context");
  }

  public static Message scriptConnectorContextConflict() {
    return INSTANCE.staticMessage("script-connector-context-conflict");
  }

  public static Message scriptConnectorInputConflict(String input) {
    return INSTANCE.composeMessage(
        "script-connector-input-conflict", ContextBuilder.builder().entry("input", input).build());
  }

  public static Message scriptConnectorInputShadowed(String input, String ancestor) {
    return INSTANCE.composeMessage(
        "script-connector-input-shadowed",
        ContextBuilder.builder().entry("input", input).entry("ancestor", ancestor).build());
  }

  public static Message scriptConnectorModelerTemplate(String attributeName, String value) {
    return INSTANCE.composeMessage(
        "script-connector-modeler-template",
        ContextBuilder.builder()
            .entry("attributeName", attributeName)
            .entry("value", value)
            .build());
  }

  public static Message scriptConnectorResourceUnknownLanguage(
      String resource, String scriptFormat) {
    return INSTANCE.composeMessage(
        "script-connector-resource-unknown-language",
        ContextBuilder.builder()
            .entry("resource", resource)
            .entry("scriptFormat", scriptFormat)
            .build());
  }

  public static Message scriptConnectorResourceUnsupportedLanguage(String resource) {
    return INSTANCE.composeMessage(
        "script-connector-resource-unsupported-language",
        ContextBuilder.builder().entry("resource", resource).build());
  }

  public static Message scriptConnectorResourceLanguageMismatch(
      String resource, String scriptFormat, String resourceLanguage) {
    return INSTANCE.composeMessage(
        "script-connector-resource-language-mismatch",
        ContextBuilder.builder()
            .entry("resource", resource)
            .entry("scriptFormat", scriptFormat)
            .entry("resourceLanguage", resourceLanguage)
            .build());
  }

  public static Message scriptConnectorEmbedded() {
    return INSTANCE.staticMessage("script-connector-embedded");
  }

  public static Message scriptConnectorFormat(String scriptFormat) {
    return INSTANCE.composeMessage(
        "script-connector-format",
        ContextBuilder.builder().entry("scriptFormat", scriptFormat).build());
  }

  public static Message scriptConnectorResource(String resource, String connectorResource) {
    return INSTANCE.composeMessage(
        "script-connector-resource",
        ContextBuilder.builder()
            .entry("resource", resource)
            .entry("connectorResource", connectorResource)
            .build());
  }

  public static Message scriptConnectorResourceManual(String resource) {
    return INSTANCE.composeMessage(
        "script-connector-resource-manual",
        ContextBuilder.builder().entry("resource", resource).build());
  }

  public static Message loopCardinality() {
    return INSTANCE.staticMessage("loop-cardinality");
  }

  public static Message scriptFormat(String headerName, String scriptFormat) {
    return INSTANCE.composeMessage(
        "script-format",
        ContextBuilder.builder()
            .entry("headerName", headerName)
            .entry("scriptFormat", scriptFormat)
            .build());
  }

  public static Message scriptJobType(String elementLocalName, String jobType) {
    return INSTANCE.composeMessage(
        "script-job-type",
        ContextBuilder.builder()
            .context(elementTransformedPrefix(elementLocalName))
            .entry("jobType", jobType)
            .build());
  }

  public static Message synchronousServiceTask() {
    return INSTANCE.staticMessage("synchronous-service-task");
  }

  public static Message attributeNotSupported(
      String attributeLocalName, String elementLocalName, String attributeValue) {
    return INSTANCE.composeMessage(
        "attribute-not-supported",
        ContextBuilder.builder()
            .context(
                attributeNotSupportedPrefix(attributeLocalName, elementLocalName, attributeValue))
            .build());
  }

  public static Message errorCodeVariable(String elementLocalName, String attributeValue) {
    return INSTANCE.composeMessage(
        "error-code-variable",
        ContextBuilder.builder()
            .context(
                attributeNotSupportedPrefix("errorCodeVariable", elementLocalName, attributeValue))
            .build());
  }

  public static Message errorMessageVariable(String elementLocalName, String attributeValue) {
    return INSTANCE.composeMessage(
        "error-message-variable",
        ContextBuilder.builder()
            .context(
                attributeNotSupportedPrefix(
                    "errorMessageVariable", elementLocalName, attributeValue))
            .build());
  }

  public static Message attributeRemoved(String attributeLocalName, String elementLocalName) {
    return INSTANCE.composeMessage(
        "attribute-removed",
        ContextBuilder.builder()
            .entry("attributeLocalName", attributeLocalName)
            .entry("elementLocalName", elementLocalName)
            .build());
  }

  public static Message correlationKeyHint() {
    return INSTANCE.staticMessage("correlation-key-hint");
  }

  public static Message connectorId(String elementLocalName) {
    return INSTANCE.composeMessage(
        "connector-id",
        ContextBuilder.builder().context(elementTransformedPrefix(elementLocalName)).build());
  }

  public static Message property(String elementLocalName, String propertyName) {
    return INSTANCE.composeMessage(
        "property",
        ContextBuilder.builder()
            .entry("propertyName", propertyName)
            .context(elementTransformedPrefix(elementLocalName))
            .build());
  }

  public static Message executionListenerNotSupported(
      String event, String type, String implementation) {
    return INSTANCE.composeMessage(
        "execution-listener",
        ContextBuilder.builder()
            .entry("event", event)
            .entry("type", type)
            .entry("implementation", implementation)
            .build());
  }

  public static Message executionListenerOnStartEventNotSupported(
      String event, String type, String implementation) {
    return INSTANCE.composeMessage(
        "execution-listener-on-start-event",
        ContextBuilder.builder()
            .entry("event", event)
            .entry("type", type)
            .entry("implementation", implementation)
            .build());
  }

  public static Message executionListenerSupported(String event, String implementation) {
    return INSTANCE.composeMessage(
        "execution-listener-supported",
        ContextBuilder.builder()
            .entry("event", event)
            .entry("implementation", implementation)
            .build());
  }

  public static Message executionListenerField(String fieldName) {
    return INSTANCE.composeMessage(
        "execution-listener-field", ContextBuilder.builder().entry("fieldName", fieldName).build());
  }

  public static Message taskListenerNotSupported(String event, String type, String implementation) {
    return INSTANCE.composeMessage(
        "task-listener",
        ContextBuilder.builder()
            .entry("event", event)
            .entry("type", type)
            .entry("implementation", implementation)
            .build());
  }

  public static Message taskListenerSupported(String event, String implementation) {
    return INSTANCE.composeMessage(
        "task-listener-supported",
        ContextBuilder.builder()
            .entry("event", event)
            .entry("implementation", implementation)
            .build());
  }

  public static Message taskListenerField(String fieldName) {
    return INSTANCE.composeMessage(
        "task-listener-field", ContextBuilder.builder().entry("fieldName", fieldName).build());
  }

  public static Message taskListenerFieldConflict(String elementLocalName, String fieldName) {
    return INSTANCE.composeMessage(
        "task-listener-field-conflict",
        ContextBuilder.builder()
            .context(elementNotTransformablePrefix(elementLocalName))
            .entry("fieldName", fieldName)
            .build());
  }

  public static Message taskListenerFieldHeaderConflict(String elementLocalName, String fieldName) {
    return INSTANCE.composeMessage(
        "task-listener-field-header-conflict",
        ContextBuilder.builder()
            .context(elementNotTransformablePrefix(elementLocalName))
            .entry("fieldName", fieldName)
            .build());
  }

  public static Message taskHeaderConflict(String elementLocalName, String headerName) {
    return INSTANCE.composeMessage(
        "task-header-conflict",
        ContextBuilder.builder()
            .entry("elementLocalName", elementLocalName)
            .entry("headerName", headerName)
            .build());
  }

  public static Message resultVariableBusinessRule(
      String attributeLocalName, String elementLocalName) {
    return INSTANCE.composeMessage(
        "result-variable-business-rule",
        ContextBuilder.builder()
            .context(supportedAttributePrefix(attributeLocalName, elementLocalName))
            .build());
  }

  public static Message resultVariableRest(
      String attributeLocalName, String elementLocalName, String headerName) {
    return INSTANCE.composeMessage(
        "result-variable-rest",
        ContextBuilder.builder()
            .context(supportedAttributePrefix(attributeLocalName, elementLocalName))
            .entry("headerName", headerName)
            .build());
  }

  public static Message elementVariable(String attributeLocalName, String elementLocalName) {
    return INSTANCE.composeMessage(
        "element-variable",
        ContextBuilder.builder()
            .context(supportedAttributePrefix(attributeLocalName, elementLocalName))
            .build());
  }

  public static Message resource(
      String attributeLocalName, String elementLocalName, String headerName) {
    return INSTANCE.composeMessage(
        "resource",
        ContextBuilder.builder()
            .context(supportedAttributePrefix(attributeLocalName, elementLocalName))
            .entry("headerName", headerName)
            .build());
  }

  public static Message failedJobRetryTimeCycle(
      String elementLocalName, String timecycle, int retries, String timeout) {
    return INSTANCE.composeMessage(
        "failed-job-retry-time-cycle",
        ContextBuilder.builder()
            .context(elementTransformedPrefix(elementLocalName))
            .entry("timecycle", timecycle)
            .entry("retries", String.valueOf(retries))
            .entry("timeout", timeout)
            .build());
  }

  public static Message failedJobRetryTimeCycleRemoved(String elementLocalName, String timecycle) {
    return INSTANCE.composeMessage(
        "failed-job-retry-time-cycle-removed",
        ContextBuilder.builder()
            .context(elementNotTransformablePrefix(elementLocalName))
            .entry("timecycle", timecycle)
            .build());
  }

  public static Message failedJobRetryTimeCycleError(String elementLocalName, String timecycle) {
    return INSTANCE.composeMessage(
        "failed-job-retry-time-cycle-error",
        ContextBuilder.builder()
            .context(elementNotTransformablePrefix(elementLocalName))
            .entry("timecycle", timecycle)
            .build());
  }

  public static Message errorEventDefinition(String elementLocalName) {
    return INSTANCE.composeMessage(
        "error-event-definition",
        ContextBuilder.builder().context(elementNotTransformablePrefix(elementLocalName)).build());
  }

  public static Message formData(String elementLocalName) {
    return INSTANCE.composeMessage(
        "form-data",
        ContextBuilder.builder().context(elementNotTransformablePrefix(elementLocalName)).build());
  }

  public static Message topic(String attributeLocalName, String elementLocalName) {
    return INSTANCE.composeMessage(
        "topic",
        ContextBuilder.builder()
            .context(supportedAttributePrefix(attributeLocalName, elementLocalName))
            .build());
  }

  public static Message potentialStarter(String elementLocalName) {
    return INSTANCE.composeMessage(
        "potential-starter",
        ContextBuilder.builder().context(elementNotTransformablePrefix(elementLocalName)).build());
  }

  public static Message formKey(
      String attributeLocalName, String elementLocalName, String formKey, FormKeyType formKeyType) {
    return INSTANCE.composeMessage(
        formKeyMessageId(formKeyType),
        ContextBuilder.builder()
            .context(supportedAttributePrefix(attributeLocalName, elementLocalName))
            .entry("formKey", FormKeyRedactor.redact(formKey))
            .build());
  }

  private static String formKeyMessageId(FormKeyType formKeyType) {
    return switch (formKeyType) {
      case CAMUNDA_FORM -> "form-key-camunda-form";
      case EMBEDDED -> "form-key-embedded";
      case EXPRESSION -> "form-key-expression";
      case EXTERNAL -> "form-key-external";
    };
  }

  public static Message delegateImplementation(
      String attributeLocalName, String elementLocalName, String binding, String jobType) {
    return INSTANCE.composeMessage(
        "delegate-implementation",
        ContextBuilder.builder()
            .context(supportedAttributePrefix(attributeLocalName, elementLocalName))
            .entry("binding", binding)
            .entry("jobType", jobType)
            .build());
  }

  public static Message delegateImplementationNoDefaultJobType(
      String implementationType, String binding) {
    return INSTANCE.composeMessage(
        "delegate-implementation-no-default-job-type",
        ContextBuilder.builder()
            .entry("implementationType", implementationType)
            .entry("binding", binding)
            .build());
  }

  public static Message fieldContent(String elementLocalName) {
    return INSTANCE.composeMessage(
        "field-content",
        ContextBuilder.builder().context(elementNotTransformablePrefix(elementLocalName)).build());
  }

  public static Message inputOutput() {
    return INSTANCE.emptyMessage();
  }

  public static Message inputOutputScript() {
    return INSTANCE.emptyMessage();
  }

  public static Message camundaScript(String script, String scriptFormat, String parentElement) {
    return INSTANCE.composeMessage(
        "camunda-script",
        ContextBuilder.builder()
            .context(elementNotTransformablePrefix("script"))
            .entry("script", script)
            .entry("scriptFormat", scriptFormat)
            .entry("parentElement", parentElement)
            .build());
  }

  public static Message connectorHint() {
    return INSTANCE.staticMessage("connector-hint");
  }

  private static Map<String, String> attributeNotSupportedPrefix(
      String attributeLocalName, String elementLocalName, String attributeValue) {
    return ContextBuilder.builder()
        .entry("attributeLocalName", attributeLocalName)
        .entry("elementLocalName", elementLocalName)
        .entry("attributeValue", attributeValue)
        .build();
  }

  private static Map<String, String> businessKeyNotSupported() {
    return ContextBuilder.builder().build();
  }

  private static Map<String, String> supportedAttributeExpression(
      String attributeLocalName,
      String elementLocalName,
      String juelExpression,
      String feelExpression) {
    return ContextBuilder.builder()
        .context(supportedAttributePrefix(attributeLocalName, elementLocalName))
        .context(expressionTransformationResult(juelExpression, feelExpression))
        .build();
  }

  private static Map<String, String> expressionTransformationResult(
      String juelExpression, String feelExpression) {
    return ContextBuilder.builder()
        .entry("oldExpression", juelExpression)
        .entry("newExpression", feelExpression)
        .build();
  }

  private static Map<String, String> supportedAttributePrefix(
      String attributeLocalName, String elementLocalName) {
    return ContextBuilder.builder()
        .entry("attributeLocalName", attributeLocalName)
        .entry("elementLocalName", elementLocalName)
        .build();
  }

  private static Map<String, String> elementNotSupportedPrefix(
      String elementLocalName, String semanticVersion) {
    return ContextBuilder.builder()
        .entry("elementLocalName", elementLocalName)
        .entry("semanticVersion", semanticVersion)
        .build();
  }

  private static Map<String, String> elementTransformedPrefix(String elementLocalName) {
    return ContextBuilder.builder().entry("elementLocalName", elementLocalName).build();
  }

  private static Map<String, String> elementNotTransformablePrefix(String elementLocalName) {
    return ContextBuilder.builder().entry("elementLocalName", elementLocalName).build();
  }

  public static Message list() {
    return INSTANCE.emptyMessage();
  }

  public static Message generatedFormData() {
    return INSTANCE.emptyMessage();
  }

  public static Message value() {
    return INSTANCE.emptyMessage();
  }

  public static Message properties() {
    return INSTANCE.emptyMessage();
  }

  public static Message entry() {
    return INSTANCE.emptyMessage();
  }

  public static Message map() {
    return INSTANCE.emptyMessage();
  }

  public static Message conditionalFlow() {
    return INSTANCE.staticMessage("conditional-flow");
  }

  public static Message internalScript() {
    return INSTANCE.staticMessage("internal-script");
  }

  public static Message resultVariableInternalScript() {
    return INSTANCE.staticMessage("result-variable-internal-script");
  }

  public static Message errorCodeNoExpression() {
    return INSTANCE.staticMessage("error-code-no-expression");
  }

  public static Message escalationCodeNoExpression() {
    return INSTANCE.staticMessage("escalation-code-no-expression");
  }

  public static Message timerExpressionNotSupported(
      String timerType, String timerExpression, String eventType, String semanticVersion) {
    return INSTANCE.composeMessage(
        "timer-expression-not-supported",
        ContextBuilder.builder()
            .entry("timerType", timerType)
            .entry("timerExpression", timerExpression)
            .entry("eventType", eventType)
            .entry("semanticVersion", semanticVersion)
            .build());
  }

  public static Message resourceOnConditionalFlow(String resource) {
    return INSTANCE.composeMessage(
        "resource-on-conditional-flow",
        ContextBuilder.builder().entry("resource", resource).build());
  }

  public static Message scriptOnConditionalFlow(String language, String script) {
    return INSTANCE.composeMessage(
        "script-on-conditional-flow",
        ContextBuilder.builder().entry("language", language).entry("script", script).build());
  }

  public static Message resourceOnConditionalEvent(String resource) {
    return INSTANCE.composeMessage(
        "resource-on-conditional-event",
        ContextBuilder.builder().entry("resource", resource).build());
  }

  public static Message scriptOnConditionalEvent(String language, String script) {
    return INSTANCE.composeMessage(
        "script-on-conditional-event",
        ContextBuilder.builder().entry("language", language).entry("script", script).build());
  }

  public static Message variableNameFilterOnConditionalEvent(String elementId) {
    return INSTANCE.composeMessage(
        "variable-name-filter-not-supported",
        ContextBuilder.builder().entry("elementId", elementId).build());
  }

  public static Message deleteEventFilterOnConditionalEvent(String elementId) {
    return INSTANCE.composeMessage(
        "delete-variable-event-not-supported",
        ContextBuilder.builder().entry("elementId", elementId).build());
  }

  public static Message generatedIdOnConditionalEventDefinition(
      String parentElementId, String generatedId) {
    return INSTANCE.composeMessage(
        "conditional-event-definition-generated-id",
        ContextBuilder.builder()
            .entry("parentElementId", parentElementId)
            .entry("generatedId", generatedId)
            .build());
  }

  public static Message oldInAllHint() {
    return INSTANCE.staticMessage("old-in-all-hint");
  }

  public static Message versionTag() {
    return INSTANCE.staticMessage("version-tag");
  }

  public static Message formRefBinding() {
    return INSTANCE.staticMessage("form-ref-binding");
  }

  public static Message decisionRefVersionTag() {
    return INSTANCE.staticMessage("decision-ref-version-tag");
  }

  public static Message decisionRefBinding() {
    return INSTANCE.staticMessage("decision-ref-binding");
  }

  public static Message calledElementRefVersionTag() {
    return INSTANCE.staticMessage("called-element-ref-version-tag");
  }

  public static Message calledElementRefBinding() {
    return INSTANCE.staticMessage("called-element-ref-binding");
  }

  public static Message delegateExpressionAsJobType(String jobType, String delegateExpression) {
    return INSTANCE.composeMessage(
        "delegate-expression-as-job-type",
        ContextBuilder.builder()
            .entry("jobType", jobType)
            .entry("delegateExpression", delegateExpression)
            .build());
  }

  public static Message expressionMethodAsJobType(String jobType, String expressionMethod) {
    return INSTANCE.composeMessage(
        "expression-method-as-job-type",
        ContextBuilder.builder()
            .entry("jobType", jobType)
            .entry("expressionMethod", expressionMethod)
            .build());
  }

  public static Message delegateExpressionAsJobTypeNull(String delegateExpression) {
    return INSTANCE.composeMessage(
        "delegate-expression-as-job-type-null",
        ContextBuilder.builder().entry("delegateExpression", delegateExpression).build());
  }

  public static Message noExpressionTransformation() {
    return INSTANCE.emptyMessage();
  }

  public static Message expression(
      String context, String juelExpression, String feelExpression, String link) {
    return INSTANCE.composeMessageWithCustomLink(
        "expression",
        ContextBuilder.builder()
            .entry("context", context)
            .context(expressionTransformationResult(juelExpression, feelExpression))
            .build(),
        link);
  }

  public static Message expressionExecutionNotAvailable(
      String context, String juelExpression, String feelExpression, String link) {
    return INSTANCE.composeMessageWithCustomLink(
        "expression-execution-not-available",
        ContextBuilder.builder()
            .entry("context", context)
            .context(expressionTransformationResult(juelExpression, feelExpression))
            .build(),
        link);
  }

  public static Message expressionMethodNotPossible(
      String context, String juelExpression, String feelExpression, String link) {
    return INSTANCE.composeMessageWithCustomLink(
        "expression-method-not-possible",
        ContextBuilder.builder()
            .entry("context", context)
            .context(expressionTransformationResult(juelExpression, feelExpression))
            .build(),
        link);
  }

  public static Message expressionNotConvertible(
      String context, String juelExpression, String feelExpression, String link) {
    return INSTANCE.composeMessageWithCustomLink(
        "expression-not-convertible",
        ContextBuilder.builder()
            .entry("context", context)
            .context(expressionTransformationResult(juelExpression, feelExpression))
            .build(),
        link);
  }

  public static Message expressionMapped(
      String context, String juelExpression, String feelExpression) {
    return INSTANCE.composeMessage(
        "expression-mapped",
        ContextBuilder.builder()
            .entry("context", context)
            .context(expressionTransformationResult(juelExpression, feelExpression))
            .build());
  }

  public static Message onlyFeelSupported() {
    return INSTANCE.staticMessage("only-feel-supported");
  }

  public static Message inputVariableNotSupported() {
    return INSTANCE.staticMessage("input-variable-not-supported");
  }

  public static Message numberType() {
    return INSTANCE.staticMessage("number-type");
  }

  public static Message requiredDecisionOutputReference(
      String expression, String name, String decisionId, String replacement, boolean indirect) {
    return INSTANCE.composeMessage(
        indirect
            ? "required-decision-output-reference-indirect"
            : "required-decision-output-reference",
        ContextBuilder.builder()
            .entry("expression", expression)
            .entry("name", name)
            .entry("decisionId", decisionId)
            .entry("replacement", replacement)
            .build());
  }

  public static Message requiredDecisionOutputReferenceFixed(
      String expression, String name, String decisionId, String replacement, boolean indirect) {
    return INSTANCE.composeMessage(
        indirect
            ? "required-decision-output-reference-fixed-indirect"
            : "required-decision-output-reference-fixed",
        ContextBuilder.builder()
            .entry("expression", expression)
            .entry("name", name)
            .entry("decisionId", decisionId)
            .entry("replacement", replacement)
            .build());
  }

  public static Message ambiguousRequiredDecisionOutputReference(
      String expression, String name, String decisionIds) {
    return INSTANCE.composeMessage(
        "required-decision-output-reference-ambiguous",
        ContextBuilder.builder()
            .entry("expression", expression)
            .entry("name", name)
            .entry("decisionIds", decisionIds)
            .build());
  }

  public static Message dataMigrationStartListenerAdded(
      String listenerJobType, String elementLocalName) {
    return INSTANCE.composeMessage(
        "data-migration-listener-added",
        ContextBuilder.builder()
            .context(
                ContextBuilder.builder()
                    .entry("elementLocalName", elementLocalName)
                    .entry("listenerJobType", listenerJobType)
                    .build())
            .build());
  }

  public static Message allInSignalEvent() {
    return INSTANCE.staticMessage("all-in-signal-event");
  }

  public static Message modelerTemplate() {
    return INSTANCE.staticMessage("modeler-template");
  }

  public static Message jobPriorityCollision(
      String elementLocalName, String jobPriority, String taskPriority) {
    return INSTANCE.composeMessage(
        "job-priority-collision",
        ContextBuilder.builder()
            .entry("elementLocalName", elementLocalName)
            .entry("jobPriority", jobPriority)
            .entry("taskPriority", taskPriority)
            .build());
  }

  public static Message userTaskPriorityCollision(
      String elementId, String jobPriority, String taskPriority) {
    String elementIdLabel = StringUtils.isBlank(elementId) ? "with null id" : "'" + elementId + "'";
    return INSTANCE.composeMessage(
        "user-task-priority-collision",
        ContextBuilder.builder()
            .entry("elementId", elementIdLabel)
            .entry("jobPriority", jobPriority)
            .entry("taskPriority", taskPriority)
            .build());
  }

  public static Message priorityInvalid(String elementLocalName, String value) {
    return INSTANCE.composeMessage(
        "priority-invalid",
        ContextBuilder.builder()
            .entry("elementLocalName", elementLocalName)
            .entry("value", value)
            .build());
  }

  public static Message userTaskPriorityNotMigrated(
      String attributeName, String elementId, String value) {
    String elementIdLabel = StringUtils.isBlank(elementId) ? "with null id" : "'" + elementId + "'";
    return INSTANCE.composeMessage(
        "user-task-priority-not-migrated",
        ContextBuilder.builder()
            .entry("attributeName", attributeName)
            .entry("elementId", elementIdLabel)
            .entry("value", value)
            .build());
  }

  public static Message priorityScalesMerged() {
    return INSTANCE.staticMessage("priority-scales-merged");
  }

  public static Message priorityNotMigrated(String elementType, String elementId, String value) {
    String elementIdLabel = StringUtils.isBlank(elementId) ? "with null id" : "'" + elementId + "'";
    return INSTANCE.composeMessage(
        "priority-not-migrated",
        ContextBuilder.builder()
            .entry("elementType", elementType)
            .entry("elementId", elementIdLabel)
            .entry("value", value)
            .build());
  }

  public static Message modelerTemplateVersion() {
    return INSTANCE.staticMessage("modeler-template-version");
  }

  public static Message formAlreadyCamunda8(String executionPlatform) {
    return INSTANCE.composeMessage(
        "form-already-camunda-8",
        ContextBuilder.builder().entry("executionPlatform", executionPlatform).build());
  }

  public static Message formSchemaVersionOutdated(
      String schemaVersion, String latestSchemaVersion) {
    return INSTANCE.composeMessage(
        "form-schema-version-outdated",
        ContextBuilder.builder()
            .entry("schemaVersion", schemaVersion)
            .entry("latestSchemaVersion", latestSchemaVersion)
            .build());
  }

  public static Message formSchemaVersionMissing(String latestSchemaVersion) {
    return INSTANCE.composeMessage(
        "form-schema-version-missing",
        ContextBuilder.builder().entry("latestSchemaVersion", latestSchemaVersion).build());
  }

  public static Message formJuelExpression(String expression, String propertyName) {
    return INSTANCE.composeMessage(
        "form-juel-expression",
        ContextBuilder.builder()
            .entry("expression", expression)
            .entry("propertyName", propertyName)
            .build());
  }

  public static Message formExpressionTransformed(
      String juelExpression, String feelExpression, String propertyName) {
    return expression(
        "Form property '" + propertyName + "'",
        juelExpression,
        feelExpression,
        FORM_FEEL_EXPRESSIONS_LINK);
  }

  public static Message formComponentUnknown(String componentType) {
    return INSTANCE.composeMessage(
        "form-component-unknown",
        ContextBuilder.builder().entry("componentType", componentType).build());
  }

  private ComposedMessage composeMessage(String templateName, Map<String, String> context) {
    ComposedMessage message = new ComposedMessage();
    MessageTemplate template = messageTemplateProvider.getMessageTemplate(templateName);
    message.setMessage(messageTemplateProcessor.decorate(template, context));
    message.setLink(template.getLink());
    message.setSeverity(template.getSeverity());
    message.setId(templateName);
    return message;
  }

  private ComposedMessage composeMessageWithCustomLink(
      String templateName, Map<String, String> context, String link) {
    ComposedMessage message = composeMessage(templateName, context);
    message.setLink(link);
    return message;
  }

  private Message staticMessage(String templateName) {
    return composeMessage(templateName, Collections.emptyMap());
  }

  private Message emptyMessage() {
    return new EmptyMessage();
  }
}
