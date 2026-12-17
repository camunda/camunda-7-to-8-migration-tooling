/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter;

import static io.camunda.migration.diagram.converter.NamespaceUri.*;
import static io.camunda.migration.diagram.converter.TestUtil.*;
import static io.camunda.migration.diagram.converter.bpmn.BpmnTestcaseUtils.wrapSnippetInProcess;
import static org.assertj.core.api.Assertions.*;

import io.camunda.migration.diagram.converter.DiagramCheckResult.ElementCheckMessage;
import io.camunda.migration.diagram.converter.DiagramCheckResult.ElementCheckResult;
import io.camunda.migration.diagram.converter.DiagramCheckResult.Severity;
import io.camunda.migration.diagram.converter.exception.DiagramAlreadyConvertedException;
import io.camunda.migration.diagram.converter.message.MessageFactory;
import java.io.ByteArrayInputStream;
import java.io.StringWriter;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.dmn.Dmn;
import org.camunda.bpm.model.dmn.DmnModelInstance;
import org.camunda.bpm.model.xml.ModelInstance;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class DiagramConverterTest {
  private static final Logger LOG = LoggerFactory.getLogger(DiagramConverterTest.class);

  @ParameterizedTest
  @CsvSource(
      value = {
        "example-c7.bpmn",
        "example-c7_2.bpmn",
        "old-process.bpmn20.xml",
        "collaboration.bpmn",
        "internal-script.bpmn",
        "collaboration.bpmn",
        "empty-input-parameter.bpmn",
        "flexible-timer-event.bpmn",
        "message-event-definition-handling.bpmn",
        "escalation-code.bpmn",
        "version-tag.bpmn",
        "form-ref-version.bpmn",
        "form-ref-deployment.bpmn",
        "feel_expr_not_tranformed.bpmn",
        "start-event-form-ref-deployment.bpmn",
        "task-listener-timeout.bpmn",
        "signal-throw-in.bpmn",
        "subprocess-with-start-event.bpmn",
        "element-template.bpmn",
        "static-expression-input-output.bpmn"
      })
  public void shouldConvertBpmn(String bpmnFile) {
    DiagramConverter converter = DiagramConverterFactory.getInstance().get();
    ConverterProperties properties = ConverterPropertiesFactory.getInstance().get();
    BpmnModelInstance modelInstance =
        Bpmn.readModelFromStream(this.getClass().getClassLoader().getResourceAsStream(bpmnFile));
    printModel(modelInstance);
    DiagramCheckResult result = converter.check(bpmnFile, modelInstance, properties);
    printModel(modelInstance);
    StringWriter writer = new StringWriter();
    converter.printXml(modelInstance.getDocument(), true, writer);
    ByteArrayInputStream stream = new ByteArrayInputStream(writer.toString().getBytes());
    io.camunda.zeebe.model.bpmn.Bpmn.readModelFromStream(stream);
  }

  @ParameterizedTest
  @CsvSource(value = {"first.dmn", "testing-dmn.dmn"})
  public void shouldConvertDmn(String dmnFile) {
    DiagramConverter converter = DiagramConverterFactory.getInstance().get();
    ConverterProperties properties = ConverterPropertiesFactory.getInstance().get();
    DmnModelInstance modelInstance =
        Dmn.readModelFromStream(this.getClass().getClassLoader().getResourceAsStream(dmnFile));
    printModel(modelInstance);
    DiagramCheckResult result = converter.check(dmnFile, modelInstance, properties);
    printModel(modelInstance);
    StringWriter writer = new StringWriter();
    converter.printXml(modelInstance.getDocument(), true, writer);
    ByteArrayInputStream stream = new ByteArrayInputStream(writer.toString().getBytes());
  }

  private void printModel(ModelInstance modelInstance) {
    StringWriter writer = new StringWriter();
    DiagramConverterFactory.getInstance().get().printXml(modelInstance.getDocument(), true, writer);
    String[] processModel = writer.toString().split("\n");
    for (int i = 0; i < processModel.length; i++) {
      LOG.debug("{}     {}", i, processModel[i]);
    }
  }

  @Test
  public void shouldNotConvertC8() {
    DiagramConverter converter = DiagramConverterFactory.getInstance().get();
    ConverterProperties properties = ConverterPropertiesFactory.getInstance().get();
    BpmnModelInstance modelInstance =
        Bpmn.readModelFromStream(
            this.getClass().getClassLoader().getResourceAsStream("c8_simple.bpmn"));
    Assertions.assertThrows(
        DiagramAlreadyConvertedException.class, () -> converter.convert(modelInstance, properties));
  }

  @Test
  public void shouldFailPreFlightAndLeaveC8DiagramUnmodified() {
    DiagramConverter converter = DiagramConverterFactory.getInstance().get();
    ConverterProperties properties = ConverterPropertiesFactory.getInstance().get();
    BpmnModelInstance modelInstance =
        Bpmn.readModelFromStream(
            this.getClass().getClassLoader().getResourceAsStream("c8_simple.bpmn"));
    String xmlBefore = Bpmn.convertToString(modelInstance);

    DiagramAlreadyConvertedException thrown =
        Assertions.assertThrows(
            DiagramAlreadyConvertedException.class,
            () -> converter.convert(modelInstance, properties));

    assertThat(thrown).hasMessageContaining("already a Camunda 8 diagram");
    String xmlAfter = Bpmn.convertToString(modelInstance);
    assertThat(xmlAfter)
        .as("pre-flight check must reject the diagram before any modification")
        .isEqualTo(xmlBefore);
  }

  @Test
  void shouldFilterDocumentationMessagesWithoutFilteringAnalysisResults() {
    DefaultConverterProperties filteredProperties = new DefaultConverterProperties();
    filteredProperties.setAppendDocumentationOnlyTaskAndWarning(true);
    filteredProperties.setPlatformVersion("8.9");
    ConverterProperties properties =
        ConverterPropertiesFactory.getInstance().merge(filteredProperties);
    assertThat(properties.getPlatformVersion()).isEqualTo("8.9");
    BpmnModelInstance filteredModel = mixedSeverityModel();

    DiagramConverter converter = DiagramConverterFactory.getInstance().get();
    DiagramCheckResult filteredResult =
        converter.check("mixed-severity.bpmn", filteredModel, properties);

    String filteredDocumentation = documentation(filteredModel);
    assertThat(filteredDocumentation).contains("- WARNING:").doesNotContain("- REVIEW:");
    assertThat(filteredResult.getResult("mixedTask").getMessages())
        .extracting(ElementCheckMessage::getSeverity)
        .contains(Severity.WARNING, Severity.REVIEW);
  }

  @Test
  void shouldAppendAllDocumentationMessagesByDefault() {
    DefaultConverterProperties converterProperties = new DefaultConverterProperties();
    converterProperties.setAppendDocumentation(true);
    converterProperties.setPlatformVersion("8.9");
    ConverterProperties properties =
        ConverterPropertiesFactory.getInstance().merge(converterProperties);
    assertThat(properties.getPlatformVersion()).isEqualTo("8.9");
    BpmnModelInstance modelInstance = mixedSeverityModel();

    DiagramConverter converter = DiagramConverterFactory.getInstance().get();
    converter.convert(modelInstance, properties);

    assertThat(documentation(modelInstance)).contains("- WARNING:", "- REVIEW:");
  }

  @Test
  void shouldRemoveEmptyDocumentationAfterConversionAndPreserveNonEmptyDocumentation() {
    BpmnModelInstance modelInstance =
        wrapSnippetInProcess(
            """
            <bpmn:startEvent id="conditionalStart">
              <bpmn:conditionalEventDefinition camunda:variableEvents="create">
                <bpmn:condition xsi:type="bpmn:tFormalExpression" language="feel">variable = 1</bpmn:condition>
              </bpmn:conditionalEventDefinition>
            </bpmn:startEvent>
            <bpmn:serviceTask id="documentedTask">
              <bpmn:documentation>Keep this documentation.</bpmn:documentation>
            </bpmn:serviceTask>
            """);
    DefaultConverterProperties defaultConverterProperties = new DefaultConverterProperties();
    defaultConverterProperties.setPlatformVersion("8.9");
    ConverterProperties properties =
        ConverterPropertiesFactory.getInstance().merge(defaultConverterProperties);

    DiagramConverter converter = DiagramConverterFactory.getInstance().get();
    converter.convert(modelInstance, properties);

    DomElement conditionalEventDefinition =
        modelInstance
            .getDocument()
            .getElementById("conditionalStart")
            .getChildElementsByNameNs(BPMN, "conditionalEventDefinition")
            .get(0);
    assertThat(conditionalEventDefinition.getChildElementsByNameNs(BPMN, "documentation"))
        .isEmpty();

    DomElement documentedTask = modelInstance.getDocument().getElementById("documentedTask");
    assertThat(documentedTask.getChildElementsByNameNs(BPMN, "documentation"))
        .singleElement()
        .extracting(DomElement::getTextContent)
        .isEqualTo("Keep this documentation.");
  }

  private BpmnModelInstance mixedSeverityModel() {
    return wrapSnippetInProcess(
        """
        <bpmn:serviceTask
            id="mixedTask"
            camunda:class="com.example.MyDelegate"
            camunda:taskPriority="100" />
        """);
  }

  private String documentation(BpmnModelInstance modelInstance) {
    DomElement element = modelInstance.getDocument().getElementById("mixedTask");
    return element.getChildElementsByNameNs(BPMN, "documentation").get(0).getTextContent();
  }

  @Test
  void testOrGateways() {
    DiagramCheckResult result = loadAndCheckAgainstVersion("or-gateways.bpmn", "8.0.0");
    ElementCheckResult forkGateway = result.getResult("ForkGateway");
    assertThat(forkGateway.getMessages()).hasSize(1);
    assertThat(forkGateway.getMessages().get(0).getMessage())
        .isEqualTo(
            "Element 'Inclusive Gateway' is not supported in Zeebe version '8.0.0'. It is available in version '8.1.0'.");
    assertThat(forkGateway.getMessages().get(0).getPlannedTargetVersion()).isEqualTo("8.1.0");
    ElementCheckResult joinGateway = result.getResult("JoinGateway");
    assertThat(joinGateway.getMessages()).hasSize(1);
    assertThat(joinGateway.getMessages().get(0).getMessage())
        .isEqualTo(
            "Element 'Inclusive Gateway' is not supported in Zeebe version '8.0.0'. It is available in version '8.6.0'.");
    assertThat(joinGateway.getMessages().get(0).getPlannedTargetVersion()).isEqualTo("8.6.0");
  }

  @Test
  void testOrGateways_8_1() {
    String bpmnFile = "or-gateways.bpmn";
    DiagramCheckResult result = loadAndCheckAgainstVersion(bpmnFile, "8.1.0");
    ElementCheckResult joinGateway = result.getResult("JoinGateway");
    assertThat(joinGateway.getMessages()).hasSize(1);
    assertThat(joinGateway.getMessages().get(0).getMessage())
        .isEqualTo(
            "Element 'Inclusive Gateway' is not supported in Zeebe version '8.1.0'. It is available in version '8.6.0'.");
  }

  @Test
  void testReferences() {
    DiagramCheckResult result = loadAndCheck("message-example.bpmn");
    ElementCheckResult receiveTask = result.getResult("Receive1Task");
    assertThat(receiveTask).isNotNull();
    assertThat(receiveTask.getReferences()).hasSize(1);
    assertThat(receiveTask.getReferences().get(0)).isEqualTo("Receive1Message");
    ElementCheckResult message = result.getResult("Receive1Message");
    assertThat(message).isNotNull();
    assertThat(message.getReferencedBy()).hasSize(1);
    assertThat(message.getReferencedBy().get(0)).isEqualTo("Receive1Task");
  }

  @Test
  void testInternalScript_8_2() {
    DiagramCheckResult result = loadAndCheckAgainstVersion("internal-script.bpmn", "8.2.0");
    assertThat(result)
        .isNotNull()
        .extracting(r -> r.getResult("FeelScriptTask"))
        .isNotNull()
        .extracting(ElementCheckResult::getMessages)
        .asList()
        .hasSize(2);
    assertThat(result.getResult("FeelScriptTask").getMessages().get(0).getMessage())
        .isEqualTo("Result variable is set to Zeebe script result variable.");
    assertThat(result.getResult("FeelScriptTask").getMessages().get(1).getMessage())
        .isEqualTo("Script is transformed to Zeebe script.");
  }

  @Test
  void testInternalScript_8_1() {
    DiagramCheckResult result = loadAndCheckAgainstVersion("internal-script.bpmn", "8.1.0");
    assertThat(result)
        .isNotNull()
        .extracting(r -> r.getResult("FeelScriptTask"))
        .isNotNull()
        .extracting(ElementCheckResult::getMessages)
        .asList()
        .hasSize(4);
    assertThat(result.getResult("FeelScriptTask").getMessages().get(0).getMessage())
        .isEqualTo("Script format 'feel' was set to header 'language'. Please review.");
    assertThat(result.getResult("FeelScriptTask").getMessages().get(1).getMessage())
        .isEqualTo(
            "Element 'scriptTask' was transformed. Currently, script tasks are implemented like service tasks with job type 'script'. Please review your implementation.");
    assertThat(result.getResult("FeelScriptTask").getMessages().get(2).getMessage())
        .isEqualTo(
            "Attribute 'resultVariable' on 'scriptTask' was mapped. Is now available as header 'resultVariable'.");
    assertThat(result.getResult("FeelScriptTask").getMessages().get(3).getMessage())
        .isEqualTo("Script was set to header 'script'. Please review.");
  }

  @Test
  void testEmptyInputParameterMapping() {
    DiagramCheckResult result = loadAndCheck("empty-input-parameter.bpmn");
    List<ElementCheckMessage> messages = result.getResult("AUserTaskTask").getMessages();
    assertThat(messages).hasSize(1);
    ElementCheckMessage message = messages.get(0);
    assertThat(message.getMessage())
        .isEqualTo(
            "Input parameter 'inputParameterName': Please review transformed expression: '' -> '=null'.");
  }

  @Test
  void testErrorCodeShouldPersist() {
    BpmnModelInstance modelInstance = loadAndConvert("error-code.bpmn");
    assertThat(
            modelInstance.getDocument().getElementById("Error_16zktjx").getAttribute("errorCode"))
        .isEqualTo("someCode");
  }

  @Test
  void testErrorCodeMayBeNull() {
    BpmnModelInstance modelInstance = loadAndConvert("null-error-code.bpmn");
    assertThat(
            modelInstance.getDocument().getElementById("Error_16zktjx").getAttribute("errorCode"))
        .isNull();
  }

  @ParameterizedTest
  @CsvSource(
      value = {
        "FlexibleDurationEvent,=duration",
        "FlexibleDateEvent,=date",
        "FlexibleCycleEvent,=cycle",
        "FixedDurationEvent,PT1S",
        "FixedDateEvent,2019-10-01T12:00:00Z",
        "FixedCycleEvent,R3/PT1S"
      })
  void testTimerEvents(String elementId, String expectedExpression) {
    BpmnModelInstance modelInstance = loadAndConvert("flexible-timer-event.bpmn");
    String timerExpression =
        modelInstance
            .getDocument()
            .getElementById(elementId)
            .getChildElementsByNameNs(BPMN, "timerEventDefinition")
            .get(0)
            .getChildElements()
            .get(0)
            .getTextContent();
    assertThat(timerExpression).isEqualTo(expectedExpression);
  }

  @ParameterizedTest
  @CsvSource(
      value = {
        // start events
        "CycleStartEvent,true",
        "DurationStartEvent,false",
        "DateStartEvent,true",
        // intermediate events
        "FlexibleDurationEvent,true",
        "FlexibleDateEvent,true",
        "FlexibleCycleEvent,false",
        // boundary events
        "DurationBoundaryEvent,true",
        "DateBoundaryEvent,true",
        "CycleBoundaryEvent,false",
        // boundary events non-interrupting
        "DurationNonInterruptingBoundaryEvent,true",
        "DateNonInterruptingBoundaryEvent,true",
        "CycleNonInterruptingBoundaryEvent,true",
        // event sub process
        "DateEventSubprocessStartEvent,true",
        "DurationEventSubprocessStartEvent,true",
        "CycleEventSubprocessStartEvent,false",
        // event sub process non-interrupting
        "DateEventSubprocessNonInterruptingStartEvent,true",
        "DurationEventSubprocessNonInterruptingStartEvent,true",
        "CycleEventSubprocessNonInterruptingStartEvent,true"
      })
  void testTimerEventMessages(String elementId, boolean allowed) {
    DiagramCheckResult result = loadAndCheck("flexible-timer-event.bpmn");
    ElementCheckResult elementResult = result.getResult(elementId);
    assertThat(elementResult).isNotNull();
    List<ElementCheckMessage> warningMessages =
        elementResult.getMessages().stream()
            .filter(m -> m.getSeverity().equals(Severity.WARNING))
            .collect(Collectors.toList());
    if (allowed) {
      assertThat(warningMessages).isEmpty();
    } else {
      assertThat(warningMessages).hasSize(1);
    }
  }

  @Test
  void testUnconvertibleTimerExpressionsKeepFallbackValueAndEmitTaskMessages() {
    DiagramCheckResult result = loadAndCheck("flexible-timer-event.bpmn");

    assertThat(result.getResult("MethodDateEvent").getMessages())
        .extracting(ElementCheckMessage::getMessage)
        .anyMatch(message -> message.contains("Method invocation is not possible in FEEL."));
    assertThat(result.getResult("ExecutionDurationEvent").getMessages())
        .extracting(ElementCheckMessage::getMessage)
        .anyMatch(message -> message.contains("'execution' is not available in FEEL."));
    assertThat(result.getResult("MethodCycleBoundaryEvent").getMessages())
        .extracting(ElementCheckMessage::getMessage)
        .anyMatch(message -> message.contains("Method invocation is not possible in FEEL."));

    BpmnModelInstance modelInstance = loadAndConvert("flexible-timer-event.bpmn");

    assertThat(timerExpression(modelInstance, "MethodDateEvent")).isEqualTo("${myBean.calc()}");
    assertThat(timerExpression(modelInstance, "ExecutionDurationEvent"))
        .isEqualTo("${execution.hasVariable('whatever')}");
    assertThat(timerExpression(modelInstance, "MethodCycleBoundaryEvent"))
        .isEqualTo("${execution.getVariable(\"a\").size()}");
  }

  @Test
  void testEscalationCode() {
    BpmnModelInstance modelInstance = loadAndConvert("escalation-code.bpmn");
    DomElement escalation = modelInstance.getDocument().getElementById("Escalation_2ja61hj");
    assertThat(escalation.getAttribute(BPMN, "name")).isEqualTo("EscalationName");
    assertThat(escalation.getAttribute(BPMN, "escalationCode")).isEqualTo("EscalationCode");
  }

  private String timerExpression(BpmnModelInstance modelInstance, String elementId) {
    return modelInstance
        .getDocument()
        .getElementById(elementId)
        .getChildElementsByNameNs(BPMN, "timerEventDefinition")
        .get(0)
        .getChildElements()
        .get(0)
        .getTextContent();
  }

  @Test
  void testExpressionCodesShouldKeepWarningsAndFallbackValue() {
    DiagramCheckResult result = loadAndCheck("error-escalation-expression-codes.bpmn");
    List<String> messages =
        result.getResults().stream()
            .flatMap(r -> r.getMessages().stream())
            .map(ElementCheckMessage::getMessage)
            .collect(Collectors.toList());
    assertThat(messages)
        .contains("Error code cannot be an expression.")
        .contains("Escalation code cannot be an expression.");

    BpmnModelInstance modelInstance = loadAndConvert("error-escalation-expression-codes.bpmn");
    assertThat(
            modelInstance
                .getDocument()
                .getElementById("Error_16zktjx")
                .getAttribute(BPMN, "errorCode"))
        .isEqualTo("${execution.hasVariable('whatever')}");
    assertThat(
            modelInstance
                .getDocument()
                .getElementById("Escalation_2ja61hj")
                .getAttribute(BPMN, "escalationCode"))
        .isEqualTo("${execution.hasVariable('whatever')}");
  }

  @Test
  void testMessageEventDefinitionOnThrowEvents() {
    BpmnModelInstance modelInstance = loadAndConvert("message-event-definition-handling.bpmn");
    DomElement catchEvent = modelInstance.getDocument().getElementById("CatchEvent");
    DomElement throwEvent = modelInstance.getDocument().getElementById("ThrowEvent");
    DomElement endEvent = modelInstance.getDocument().getElementById("EndEndEvent");
    DomElement message = modelInstance.getDocument().getElementById("Message_1o49fvh");
    assertThat(catchEvent).isNotNull();
    assertThat(throwEvent).isNotNull();
    assertThat(endEvent).isNotNull();
    assertThat(message).isNotNull();
    assertThat(throwEvent.getChildElementsByNameNs(BPMN, "extensionElements")).isEmpty();
    assertThat(endEvent.getChildElementsByNameNs(BPMN, "extensionElements")).isEmpty();
    assertThat(catchEvent.getChildElementsByNameNs(BPMN, "extensionElements")).hasSize(1);
    assertThat(message.getChildElementsByNameNs(BPMN, "extensionElements")).hasSize(1);
    assertThat(throwEvent.getChildElementsByNameNs(BPMN, "messageEventDefinition")).hasSize(1);
    assertThat(endEvent.getChildElementsByNameNs(BPMN, "messageEventDefinition")).hasSize(1);
    assertThat(catchEvent.getChildElementsByNameNs(BPMN, "messageEventDefinition")).hasSize(1);
    assertThat(
            message
                .getChildElementsByNameNs(BPMN, "extensionElements")
                .get(0)
                .getChildElementsByNameNs(CONVERSION, "referencedBy"))
        .hasSize(1);
    assertThat(
            message
                .getChildElementsByNameNs(BPMN, "extensionElements")
                .get(0)
                .getChildElementsByNameNs(CONVERSION, "referencedBy")
                .get(0)
                .getTextContent())
        .isEqualTo("CatchEvent");
  }

  @Test
  void testZeebeUserTask() {
    BpmnModelInstance modelInstance = loadAndConvert("example-c7_2.bpmn");
    DomElement userTask = modelInstance.getDocument().getElementById("Activity_1b9oq8z");
    assertThat(userTask).isNotNull();
    DomElement extensionElements =
        userTask.getChildElementsByNameNs(BPMN, "extensionElements").get(0);
    DomElement zeebeUserTask = extensionElements.getChildElementsByNameNs(ZEEBE, "userTask").get(0);
    assertThat(zeebeUserTask).isNotNull();
  }

  @Test
  void testZeebeUserTask_pre_8_5() {
    BpmnModelInstance modelInstance = loadAndConvert("example-c7_2.bpmn", "8.4");
    DomElement userTask = modelInstance.getDocument().getElementById("Activity_1b9oq8z");
    assertThat(userTask).isNotNull();
    assertThat(userTask.getChildElementsByNameNs(BPMN, "extensionElements")).isEmpty();
  }

  @Test
  void testEscalationEventOnServiceTask() {
    DiagramCheckResult bpmnDiagramCheckResult =
        loadAndCheckAgainstVersion("escalation-on-service-task.bpmn", "8.5");
    ElementCheckResult itEscalatesBoundaryEvent =
        bpmnDiagramCheckResult.getResult("ItEscalatesBoundaryEvent");
    assertThat(itEscalatesBoundaryEvent).isNotNull();
    assertThat(itEscalatesBoundaryEvent.getMessages()).hasSize(1);
    assertThat(itEscalatesBoundaryEvent.getMessages().get(0).getMessage())
        .isEqualTo(
            "Element 'Escalation Boundary Event attached to Service Task' is not supported in Zeebe version '8.5'. Please review.");
  }

  @Test
  void testEscalationEventOnSubProcess() {
    DiagramCheckResult bpmnDiagramCheckResult = loadAndCheck("escalation-on-subprocess.bpmn");
    ElementCheckResult itEscalatesBoundaryEvent =
        bpmnDiagramCheckResult.getResult("ItEscalatesBoundaryEvent");
    assertThat(itEscalatesBoundaryEvent).isNotNull();
    assertThat(itEscalatesBoundaryEvent.getMessages()).isEmpty();
  }

  @Test
  void testVersionTagConversion() {
    BpmnModelInstance modelInstance = loadAndConvert("version-tag.bpmn");
    DomElement process = modelInstance.getDocument().getElementById("process");
    assertThat(process).isNotNull();
    assertThat(process.getChildElementsByNameNs(BPMN, "extensionElements")).hasSize(1);
    assertThat(
            process
                .getChildElementsByNameNs(BPMN, "extensionElements")
                .get(0)
                .getChildElementsByNameNs(ZEEBE, "versionTag"))
        .hasSize(1);
    assertThat(
            process
                .getChildElementsByNameNs(BPMN, "extensionElements")
                .get(0)
                .getChildElementsByNameNs(ZEEBE, "versionTag")
                .get(0)
                .getAttribute(ZEEBE, "value"))
        .isEqualTo("1.0");
  }

  @Test
  void testFormRefDeploymentBindingConversion() {
    BpmnModelInstance modelInstance = loadAndConvert("form-ref-deployment.bpmn");
    DomElement userTask = modelInstance.getDocument().getElementById("userTask");
    assertThat(userTask).isNotNull();
    assertThat(userTask.getChildElementsByNameNs(BPMN, "extensionElements")).hasSize(1);
    assertThat(
            userTask
                .getChildElementsByNameNs(BPMN, "extensionElements")
                .get(0)
                .getChildElementsByNameNs(ZEEBE, "formDefinition"))
        .hasSize(1);
    assertThat(
            userTask
                .getChildElementsByNameNs(BPMN, "extensionElements")
                .get(0)
                .getChildElementsByNameNs(ZEEBE, "formDefinition")
                .get(0)
                .getAttribute(ZEEBE, "bindingType"))
        .isEqualTo("deployment");
  }

  @Test
  void testFeelScriptInputShouldBeTransformed() {
    BpmnModelInstance modelInstance = loadAndConvert("feel_expr_not_tranformed.bpmn");
    DomElement serviceTask = modelInstance.getDocument().getElementById("Activity_1s02kf9");
    assertThat(serviceTask).isNotNull();
    DomElement extensionElements =
        serviceTask.getChildElementsByNameNs(BPMN, "extensionElements").get(0);
    assertThat(extensionElements).isNotNull();
    DomElement ioMapping = extensionElements.getChildElementsByNameNs(ZEEBE, "ioMapping").get(0);
    assertThat(ioMapping).isNotNull();
    DomElement input =
        ioMapping.getChildElementsByNameNs(ZEEBE, "input").stream()
            .filter(e -> e.getAttribute(ZEEBE, "target").equals("HinweisText"))
            .findFirst()
            .get();
    assertThat(input).isNotNull();
    assertThat(input.getAttribute(ZEEBE, "target")).isEqualTo("HinweisText");
    assertThat(input.getAttribute(ZEEBE, "source"))
        .isEqualTo("=\"Vorgang automatisiert durchgeführt und abgeschlossen\"");
  }

  @Test
  void testNonFeelScriptInputShouldNotBeTransformed() {
    BpmnModelInstance modelInstance = loadAndConvert("feel_expr_not_tranformed.bpmn");
    DomElement serviceTask = modelInstance.getDocument().getElementById("Activity_1s02kf9");
    assertThat(serviceTask).isNotNull();
    DomElement extensionElements =
        serviceTask.getChildElementsByNameNs(BPMN, "extensionElements").get(0);
    assertThat(extensionElements).isNotNull();
    DomElement ioMapping = extensionElements.getChildElementsByNameNs(ZEEBE, "ioMapping").get(0);
    assertThat(ioMapping).isNotNull();
    Optional<DomElement> input =
        ioMapping.getChildElementsByNameNs(ZEEBE, "input").stream()
            .filter(e -> e.getAttribute(ZEEBE, "target").equals("anotherReference"))
            .findFirst();
    assertThat(input).isEmpty();
  }

  @Test
  void testStaticExpressionInputOutputShouldHaveEqualsPrefix() {
    BpmnModelInstance modelInstance = loadAndConvert("static-expression-input-output.bpmn");
    DomElement userTask = modelInstance.getDocument().getElementById("usertaskId");
    assertThat(userTask).isNotNull();
    DomElement extensionElements =
        userTask.getChildElementsByNameNs(BPMN, "extensionElements").get(0);
    assertThat(extensionElements).isNotNull();
    DomElement ioMapping = extensionElements.getChildElementsByNameNs(ZEEBE, "ioMapping").get(0);
    assertThat(ioMapping).isNotNull();
    // Verify input parameter has '=' prefix
    DomElement input =
        ioMapping.getChildElementsByNameNs(ZEEBE, "input").stream()
            .filter(e -> e.getAttribute(ZEEBE, "target").equals("inputMappingName"))
            .findFirst()
            .orElseThrow();
    assertThat(input.getAttribute(ZEEBE, "source")).isEqualTo("=\"inputValue\"");
    // Verify output parameter has '=' prefix
    DomElement output =
        ioMapping.getChildElementsByNameNs(ZEEBE, "output").stream()
            .filter(e -> e.getAttribute(ZEEBE, "target").equals("outputMappingName"))
            .findFirst()
            .orElseThrow();
    assertThat(output.getAttribute(ZEEBE, "source")).isEqualTo("=\"outputValue\"");
  }

  @Test
  void testInputOutputWithMethodInvocationShouldPreserveFallbackJuel() {
    BpmnModelInstance modelInstance = loadAndConvert("input-output-with-method-invocation.bpmn");
    DomElement serviceTask =
        modelInstance.getDocument().getElementById("ServiceTaskWithMethodInvocation");
    assertThat(serviceTask).isNotNull();
    DomElement extensionElements =
        serviceTask.getChildElementsByNameNs(BPMN, "extensionElements").get(0);
    assertThat(extensionElements).isNotNull();
    DomElement ioMapping = extensionElements.getChildElementsByNameNs(ZEEBE, "ioMapping").get(0);
    assertThat(ioMapping).isNotNull();

    // Verify convertible expression gets = prefix
    DomElement simpleVarInput =
        ioMapping.getChildElementsByNameNs(ZEEBE, "input").stream()
            .filter(e -> e.getAttribute(ZEEBE, "target").equals("simpleVar"))
            .findFirst()
            .orElseThrow();
    assertThat(simpleVarInput.getAttribute(ZEEBE, "source"))
        .as("Convertible expression should have = prefix")
        .isEqualTo("=myVariable");

    // Verify unconvertible expression with method invocation preserves JUEL wrapper without =
    // prefix
    DomElement methodResultInput =
        ioMapping.getChildElementsByNameNs(ZEEBE, "input").stream()
            .filter(e -> e.getAttribute(ZEEBE, "target").equals("methodResult"))
            .findFirst()
            .orElseThrow();
    assertThat(methodResultInput.getAttribute(ZEEBE, "source"))
        .as("Unconvertible expression with method invocation should preserve JUEL wrapper")
        .isEqualTo("${order.getPriority()}");

    // Verify chained method call after execution.getVariable preserves JUEL wrapper
    DomElement variableSizeInput =
        ioMapping.getChildElementsByNameNs(ZEEBE, "input").stream()
            .filter(e -> e.getAttribute(ZEEBE, "target").equals("variableSize"))
            .findFirst()
            .orElseThrow();
    assertThat(variableSizeInput.getAttribute(ZEEBE, "source"))
        .as(
            "Unconvertible expression with chained method invocation after execution.getVariable should preserve JUEL wrapper")
        .isEqualTo("${execution.getVariable(\"a\").size()}");

    // Verify unconvertible expression with execution reference preserves JUEL wrapper without =
    // prefix
    DomElement processIdInput =
        ioMapping.getChildElementsByNameNs(ZEEBE, "input").stream()
            .filter(e -> e.getAttribute(ZEEBE, "target").equals("processId"))
            .findFirst()
            .orElseThrow();
    assertThat(processIdInput.getAttribute(ZEEBE, "source"))
        .as("Unconvertible expression with execution reference should preserve JUEL wrapper")
        .isEqualTo("${execution.getProcessInstanceId()}");

    // Verify output parameter with method invocation also preserves JUEL wrapper
    DomElement priorityOutput =
        ioMapping.getChildElementsByNameNs(ZEEBE, "output").stream()
            .filter(e -> e.getAttribute(ZEEBE, "target").equals("priority"))
            .findFirst()
            .orElseThrow();
    assertThat(priorityOutput.getAttribute(ZEEBE, "source"))
        .as("Output parameter with method invocation should preserve JUEL wrapper")
        .isEqualTo("${resultSet.getCount()}");

    // Verify a quoted key without a FEEL representation preserves the JUEL wrapper
    DomElement unsupportedKeyInput =
        ioMapping.getChildElementsByNameNs(ZEEBE, "input").stream()
            .filter(e -> e.getAttribute(ZEEBE, "target").equals("unsupportedKey"))
            .findFirst()
            .orElseThrow();
    assertThat(unsupportedKeyInput.getAttribute(ZEEBE, "source"))
        .as("Unconvertible quoted key should preserve JUEL wrapper")
        .isEqualTo("${customer[\"x`y\"]}");

    DomElement quotedKeyInput =
        ioMapping.getChildElementsByNameNs(ZEEBE, "input").stream()
            .filter(e -> e.getAttribute(ZEEBE, "target").equals("quotedKey"))
            .findFirst()
            .orElseThrow();
    assertThat(quotedKeyInput.getAttribute(ZEEBE, "source")).isEqualTo("=customer.`O'Brien`");

    DiagramCheckResult checkResult = loadAndCheck("input-output-with-method-invocation.bpmn");
    assertThat(checkResult.getResult("ServiceTaskWithMethodInvocation").getMessages())
        .filteredOn(
            message -> message.getMessage().contains("cannot be represented in FEEL automatically"))
        .singleElement()
        .extracting(ElementCheckMessage::getSeverity)
        .isEqualTo(Severity.TASK);
  }

  @Test
  void testDefaultResultVariable() {
    BpmnModelInstance modelInstance = loadAndConvert("default-result-variable.bpmn");
    DomElement businessRuleTask = modelInstance.getDocument().getElementById("businessRuleTask");
    assertThat(businessRuleTask).isNotNull();
    assertThat(businessRuleTask.getChildElementsByNameNs(BPMN, "extensionElements")).hasSize(1);
    DomElement extensionElements =
        businessRuleTask.getChildElementsByNameNs(BPMN, "extensionElements").get(0);
    assertThat(extensionElements).isNotNull();
    DomElement calledDecision =
        extensionElements.getChildElementsByNameNs(ZEEBE, "calledDecision").get(0);
    assertThat(calledDecision).isNotNull();
    String resultVariable = calledDecision.getAttribute(ZEEBE, "resultVariable");
    assertThat(resultVariable).isNotNull().isEqualTo("decisionResult");
  }

  @Test
  void testGatewayExecutionListenerShouldBeTransformed() {
    BpmnModelInstance modelInstance = loadAndConvert("gateway-with-el.bpmn");
    DomElement gateway = modelInstance.getDocument().getElementById("GatewayWithEL");
    assertThat(gateway).isNotNull();
    DomElement extensionElements =
        gateway.getChildElementsByNameNs(BPMN, "extensionElements").get(0);
    assertThat(extensionElements).isNotNull();
    DomElement executionListeners =
        extensionElements.getChildElementsByNameNs(ZEEBE, "executionListeners").get(0);
    assertThat(executionListeners).isNotNull();
    DomElement executionListener =
        executionListeners.getChildElementsByNameNs(ZEEBE, "executionListener").get(0);
    assertThat(executionListener).isNotNull();
    assertThat(executionListener.getAttribute("type")).contains("hellYeah");
  }

  @Test
  void testShouldNotAppendElements() {
    DefaultConverterProperties properties = new DefaultConverterProperties();
    properties.setAppendElements(false);
    ConverterProperties converterProperties =
        ConverterPropertiesFactory.getInstance().merge(properties);
    BpmnModelInstance bpmnModelInstance =
        loadAndConvert("history-time-to-live.bpmn", converterProperties);
    DomElement historyTimeToLive =
        bpmnModelInstance.getDocument().getElementById("HistoryTimeToLive");
    assertThat(historyTimeToLive).isNotNull();
    assertThat(historyTimeToLive.getChildElements()).isEmpty();
  }

  @Test
  void shouldRemoveUnusedCamundaNamespaceFromConvertedBpmn() {
    BpmnModelInstance modelInstance = loadAndConvert("history-time-to-live.bpmn");

    StringWriter writer = new StringWriter();
    DiagramConverterFactory.getInstance().get().printXml(modelInstance.getDocument(), true, writer);

    assertThat(writer.toString()).doesNotContain("xmlns:camunda");
  }

  @Test
  void shouldRetainCamundaNamespaceWhenConvertedBpmnStillUsesIt() {
    BpmnModelInstance modelInstance = loadAndConvert("conditional-event-missing-id.bpmn");

    StringWriter writer = new StringWriter();
    DiagramConverterFactory.getInstance().get().printXml(modelInstance.getDocument(), true, writer);

    assertThat(writer.toString()).contains("xmlns:camunda").contains("camunda:diagramRelationId");
  }

  @Test
  void shouldRemoveUnusedCamundaNamespaceFromConvertedDmn() {
    DmnModelInstance modelInstance =
        Dmn.readModelFromStream(getClass().getClassLoader().getResourceAsStream("testing-dmn.dmn"));
    DiagramConverterFactory.getInstance()
        .get()
        .convert(modelInstance, ConverterPropertiesFactory.getInstance().get());

    StringWriter writer = new StringWriter();
    DiagramConverterFactory.getInstance().get().printXml(modelInstance.getDocument(), true, writer);

    assertThat(writer.toString()).doesNotContain("xmlns:camunda");
  }

  @Test
  void testShouldAppendDataMigrationListenerOnlyOnProcessStartEvent() {
    DefaultConverterProperties properties = new DefaultConverterProperties();
    properties.setAddDataMigrationExecutionListener(true);
    ConverterProperties converterProperties =
        ConverterPropertiesFactory.getInstance().merge(properties);
    BpmnModelInstance bpmnModelInstance =
        loadAndConvert("subprocess-with-start-event.bpmn", converterProperties);
    DomElement processStartEvent =
        bpmnModelInstance.getDocument().getElementById("ProcessStartedStartEvent");
    DomElement subprocessStartEvent =
        bpmnModelInstance.getDocument().getElementById("SubprocessStartedStartEvent");
    assertThat(
            processStartEvent
                .getChildElementsByNameNs(BPMN, "extensionElements")
                .get(0)
                .getChildElementsByNameNs(ZEEBE, "executionListeners")
                .get(0)
                .getChildElements()
                .get(0)
                .getAttribute("type"))
        .isEqualTo("migrator");
    assertThat(subprocessStartEvent.getChildElementsByNameNs(BPMN, "extensionElements")).isEmpty();
  }

  @Test
  void shouldTransferModelerTemplateToZeebeNamespace() {
    BpmnModelInstance bpmnModelInstance = loadAndConvert("element-template.bpmn");
    DomElement templatedTask = bpmnModelInstance.getDocument().getElementById("templatedTask");
    assertThat(templatedTask.getAttribute(ZEEBE, "modelerTemplate")).isEqualTo("test");
    assertThat(templatedTask.getAttribute(ZEEBE, "modelerTemplateVersion")).isEqualTo("1");
  }

  @Test
  void shouldGenerateIdForConditionalEventDefinitionWithMissingId() {
    DefaultConverterProperties properties = new DefaultConverterProperties();
    properties.setPlatformVersion("8.9");
    ConverterProperties converterProperties =
        ConverterPropertiesFactory.getInstance().merge(properties);
    BpmnModelInstance bpmnModelInstance =
        loadAndConvert("conditional-event-missing-id.bpmn", converterProperties);

    // Verify the conditionalEventDefinition now has an ID
    DomElement startEvent = bpmnModelInstance.getDocument().getElementById("StartEvent_1");
    DomElement conditionalEventDef =
        startEvent.getChildElementsByNameNs(BPMN, "conditionalEventDefinition").get(0);
    String generatedId = conditionalEventDef.getAttribute("id");

    assertThat(generatedId).isNotNull();
    assertThat(generatedId).startsWith("ConditionalEventDefinition_");
    assertThat(generatedId)
        .hasSize("ConditionalEventDefinition_".length() + BpmnIdGenerator.SUFFIX_LENGTH);
  }

  @Test
  void testJobPriorityOnProcessAndServiceTask() {
    BpmnModelInstance modelInstance = loadAndConvert("job-priority.bpmn", "8.10");

    DomElement process = modelInstance.getDocument().getElementById("JobPriorityProcess");
    assertThat(jobPriority(process)).isEqualTo("70");
    assertThat(process.getAttribute(CAMUNDA, "jobPriority")).isNull();
    assertThat(process.getAttribute(CAMUNDA, "taskPriority")).isNull();

    DomElement literalTask = modelInstance.getDocument().getElementById("ServiceTaskLiteral");
    assertThat(jobPriority(literalTask)).isEqualTo("90");
    assertThat(literalTask.getAttribute(CAMUNDA, "jobPriority")).isNull();

    DomElement feelTask = modelInstance.getDocument().getElementById("ServiceTaskFeel");
    assertThat(jobPriority(feelTask)).isEqualTo("=jobPriority");
    assertThat(feelTask.getAttribute(CAMUNDA, "jobPriority")).isNull();

    DomElement externalOnly = modelInstance.getDocument().getElementById("ServiceTaskExternalOnly");
    assertThat(jobPriority(externalOnly)).isEqualTo("60");
    assertThat(externalOnly.getAttribute(CAMUNDA, "taskPriority")).isNull();

    DiagramCheckResult result = loadAndCheckAgainstVersion("job-priority.bpmn", "8.10");
    assertThat(result.getResult("ServiceTaskFeel").getMessages())
        .extracting(ElementCheckMessage::getMessage)
        .anyMatch(m -> m.contains("${jobPriority}") && m.contains("=jobPriority"));
    assertThat(result.getResult("JobPriorityProcess").getMessages())
        .extracting(ElementCheckMessage::getMessage)
        .anyMatch(m ->
            m.contains("Both 'camunda:jobPriority'")
                && m.contains("'50'")
                && m.contains("'70'")
                && m.contains("used 'taskPriority'"));
    assertThat(result.getResult("ServiceTaskLiteral").getMessages())
        .extracting(ElementCheckMessage::getMessage)
        .anyMatch(m -> m.contains("mapped into a single Camunda 8 priority range"));
  }

  @Test
  void testJobPriorityNotEmittedForPre_8_10TargetPlatform() {
    BpmnModelInstance modelInstance = loadAndConvert("job-priority.bpmn", "8.9");

    DomElement literalTask = modelInstance.getDocument().getElementById("ServiceTaskLiteral");
    assertThat(jobPriorityDefinitionOrNull(literalTask)).isNull();
    // attributeNotSupported is emitted but the framework still removes the attribute by default,
    // matching how VersionTagVisitor and other version-gated attribute visitors behave.
    assertThat(literalTask.getAttribute(CAMUNDA, "jobPriority")).isNull();

    DiagramCheckResult result = loadAndCheckAgainstVersion("job-priority.bpmn", "8.9");
    assertThat(result.getResult("ServiceTaskLiteral").getMessages())
        .extracting(ElementCheckMessage::getMessage)
        .anyMatch(m -> m.contains("'jobPriority'") && m.contains("is not supported"))
        .doesNotContain(MessageFactory.priorityScalesMerged().getMessage());
  }

  @Test
  void testJobPriorityNotMigratedAcrossUnsupportedCarriers() {
    // Element id -> jobPriority value declared on it in the fixture. The message differs for user
    // tasks because their priority requires user-task-specific migration guidance.
    record IneligibleCarrier(
        String id, String priority, String howIntroduced, String priorityMessageFragment) {}
    List<IneligibleCarrier> ineligibleCarriers =
        List.of(
            new IneligibleCarrier("SubProc", "150", "subProcess + asyncBefore", "Priority '150'"),
            new IneligibleCarrier(
                "SubProcStart", "177", "start event in subprocess + asyncAfter", "Priority '177'"),
            new IneligibleCarrier(
                "SubProcEnd", "32", "end event in subprocess + asyncBefore", "Priority '32'"),
            new IneligibleCarrier(
                "FeelTask", "160", "internal FEEL script task + asyncBefore", "Priority '160'"),
            new IneligibleCarrier(
                "ParallelGw", "12", "parallel gateway + asyncBefore", "Priority '12'"),
            new IneligibleCarrier(
                "DmnTask", "15", "DMN-backed business rule task + asyncBefore", "Priority '15'"),
            new IneligibleCarrier(
                "BoundaryEvt", "43", "boundary event + asyncBefore", "Priority '43'"),
            new IneligibleCarrier(
                "Reviewer", "5", "user task + asyncAfter", "Camunda 7 'jobPriority' value '5'"));

    BpmnModelInstance model = loadAndConvert("job-priority-unsupported.bpmn", "8.10");

    for (IneligibleCarrier carrier : ineligibleCarriers) {
      DomElement element = model.getDocument().getElementById(carrier.id());
      assertThat(element)
          .as(
              "element '%s' (%s) should be present after conversion",
              carrier.id(), carrier.howIntroduced())
          .isNotNull();
      assertThat(jobPriorityDefinitionOrNull(element))
          .as("zeebe:jobPriorityDefinition must not be emitted on '%s'", carrier.id())
          .isNull();
      assertThat(element.getAttribute(CAMUNDA, "jobPriority"))
          .as("camunda:jobPriority must be stripped on '%s'", carrier.id())
          .isNull();
    }

    DiagramCheckResult result = loadAndCheckAgainstVersion("job-priority-unsupported.bpmn", "8.10");
    for (IneligibleCarrier carrier : ineligibleCarriers) {
      assertThat(result.getResult(carrier.id()))
          .as("ElementCheckResult expected for element '%s'", carrier.id())
          .isNotNull();
      assertThat(result.getResult(carrier.id()).getMessages())
          .as(
              "priority-not-migrated message expected for element '%s' with priority '%s'",
              carrier.id(), carrier.priority())
          .extracting(ElementCheckMessage::getMessage)
          .anyMatch(m ->
              m.contains("was not migrated")
                  && m.contains("'" + carrier.id() + "'")
                  && m.contains(carrier.priorityMessageFragment()));
    }
  }

  private static String jobPriority(DomElement element) {
    DomElement definition = jobPriorityDefinitionOrNull(element);
    assertThat(definition).isNotNull();
    return definition.getAttribute("priority");
  }

  private static DomElement jobPriorityDefinitionOrNull(DomElement element) {
    List<DomElement> extensionElements =
        element.getChildElementsByNameNs(BPMN, "extensionElements");
    if (extensionElements.isEmpty()) {
      return null;
    }
    List<DomElement> defs =
        extensionElements.get(0).getChildElementsByNameNs(ZEEBE, "jobPriorityDefinition");
    return defs.isEmpty() ? null : defs.get(0);
  }

  @Test
  void shouldGenerateReviewMessageForConditionalEventDefinitionWithGeneratedId() {
    DefaultConverterProperties properties = new DefaultConverterProperties();
    properties.setPlatformVersion("8.9");
    ConverterProperties converterProperties =
        ConverterPropertiesFactory.getInstance().merge(properties);

    DiagramCheckResult result =
        loadAndCheck("conditional-event-missing-id.bpmn", converterProperties);

    ElementCheckResult startEventResult = result.getResult("StartEvent_1");
    assertThat(startEventResult).isNotNull();

    // Find the message about generated ID
    Optional<ElementCheckMessage> generatedIdMessage =
        startEventResult.getMessages().stream()
            .filter(m -> m.getMessage().contains("Generated id"))
            .findFirst();

    assertThat(generatedIdMessage).isPresent();
    assertThat(generatedIdMessage.get().getSeverity()).isEqualTo(Severity.REVIEW);
    assertThat(generatedIdMessage.get().getMessage())
        .contains("ConditionalEventDefinition_")
        .contains("for conditionalEventDefinition on element 'StartEvent_1'");
  }
}
