/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.bpmn;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.migration.diagram.converter.ConverterProperties;
import io.camunda.migration.diagram.converter.ConverterPropertiesFactory;
import io.camunda.migration.diagram.converter.DefaultConverterProperties;
import io.camunda.migration.diagram.converter.DiagramCheckResult;
import io.camunda.migration.diagram.converter.DiagramCheckResult.ElementCheckMessage;
import io.camunda.migration.diagram.converter.DiagramCheckResult.Severity;
import io.camunda.migration.diagram.converter.DiagramConverterFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;
import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class MessageCorrelationKeyHintTest {

  private static final String MESSAGE_ID = "ReleaseMessage";
  private static final String OTHER_MESSAGE_ID = "OtherMessage";
  private static final String BPMN_NAMESPACE = "http://www.omg.org/spec/BPMN/20100524/MODEL";

  @ParameterizedTest(name = "{0}")
  @MethodSource("messageUsages")
  void onlyAddsCorrelationKeyHintForCorrelatingReceivers(
      String scenario, String processElements, boolean expectedHint) {
    assertCorrelationKeyHint(check(processElements), MESSAGE_ID, expectedHint);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("receiversOfOtherMessage")
  void onlyAddsCorrelationKeyHintToMessageReferencedByReceiver(
      String scenario, String otherMessageReceiver) {
    DiagramCheckResult result = check(event("startEvent", "Start") + otherMessageReceiver);

    assertCorrelationKeyHint(result, MESSAGE_ID, false);
    assertCorrelationKeyHint(result, OTHER_MESSAGE_ID, true);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("prefixedEventDefinitionReferences")
  void linksPrefixedEventDefinitionReferenceToReferencedElement(
      String scenario, String rootElement, String eventDefinition) {
    DiagramCheckResult result =
        check(
            "<bpmn:intermediateCatchEvent id=\"Catch\">"
                + eventDefinition
                + "</bpmn:intermediateCatchEvent>",
            rootElement);

    assertThat(result.getResult("Referenced").getReferencedBy()).containsExactly("Catch");
    assertThat(result.getResult("Catch").getReferences()).containsExactly("Referenced");
  }

  private static Stream<Arguments> prefixedEventDefinitionReferences() {
    return Stream.of(
        Arguments.of(
            "message",
            "<bpmn:message id=\"Referenced\" name=\"Referenced\"/>",
            "<bpmn:messageEventDefinition messageRef=\"tns:Referenced\"/>"),
        Arguments.of(
            "signal",
            "<bpmn:signal id=\"Referenced\" name=\"Referenced\"/>",
            "<bpmn:signalEventDefinition signalRef=\"tns:Referenced\"/>"));
  }

  private static Stream<Arguments> receiversOfOtherMessage() {
    return Stream.of(
        Arguments.of(
            "intermediate catch event",
            event("intermediateCatchEvent", "Catch", "", OTHER_MESSAGE_ID)),
        Arguments.of(
            "receive task",
            "<bpmn:receiveTask id=\"Receive\" messageRef=\"%s\"/>".formatted(OTHER_MESSAGE_ID)));
  }

  private static void assertCorrelationKeyHint(
      DiagramCheckResult result, String messageId, boolean expectedHint) {
    assertThat(result.getResult(messageId)).isNotNull();
    var correlationKeyHints =
        result.getResult(messageId).getMessages().stream()
            .filter(message -> "correlation-key-hint".equals(message.getId()))
            .toList();
    if (expectedHint) {
      assertThat(result.getResult(messageId).getReferencedBy()).isNotEmpty();
      assertThat(correlationKeyHints)
          .singleElement()
          .extracting(ElementCheckMessage::getSeverity)
          .isEqualTo(Severity.TASK);
    } else {
      assertThat(correlationKeyHints).isEmpty();
    }
  }

  private static Stream<Arguments> messageUsages() {
    return Stream.of(
        Arguments.of("message start event only", event("startEvent", "Start"), false),
        Arguments.of("intermediate catch event", event("intermediateCatchEvent", "Catch"), true),
        Arguments.of(
            "boundary catch event",
            "<bpmn:task id=\"Activity\"/>"
                + event("boundaryEvent", "Boundary", "attachedToRef=\"Activity\""),
            true),
        Arguments.of(
            "message used by both start and catch events",
            event("startEvent", "Start") + event("intermediateCatchEvent", "Catch"),
            true),
        Arguments.of(
            "receive task only",
            "<bpmn:receiveTask id=\"Receive\" messageRef=\"%s\"/>".formatted(MESSAGE_ID),
            true),
        Arguments.of("interrupting event subprocess start event", eventSubProcess(""), true),
        Arguments.of(
            "non-interrupting event subprocess start event",
            eventSubProcess("isInterrupting=\"false\""),
            true),
        Arguments.of("intermediate throw event", event("intermediateThrowEvent", "Throw"), false),
        Arguments.of("end event", event("endEvent", "End"), false),
        Arguments.of("unused message", "<bpmn:startEvent id=\"Start\"/>", false),
        Arguments.of(
            "prefixed reference from intermediate catch event",
            event("intermediateCatchEvent", "Catch", "", "tns:" + MESSAGE_ID),
            true),
        Arguments.of(
            "prefixed reference from receive task",
            "<bpmn:receiveTask id=\"Receive\" messageRef=\"tns:%s\"/>".formatted(MESSAGE_ID),
            true),
        Arguments.of(
            "prefixed reference from event subprocess start event",
            "<bpmn:subProcess id=\"EventSubProcess\" triggeredByEvent=\"true\">"
                + event("startEvent", "EventSubProcessStart", "", "tns:" + MESSAGE_ID)
                + "</bpmn:subProcess>",
            true),
        Arguments.of(
            "prefix bound to a foreign namespace",
            event("intermediateCatchEvent", "Catch", "", "other:" + MESSAGE_ID),
            true),
        Arguments.of(
            "prefix rebound to a foreign namespace by a nested declaration",
            "<bpmn:intermediateCatchEvent id=\"Catch\" xmlns:tns=\"http://example.com/other\">"
                + "<bpmn:messageEventDefinition messageRef=\"tns:%s\"/>".formatted(MESSAGE_ID)
                + "</bpmn:intermediateCatchEvent>",
            true),
        Arguments.of(
            "prefix rebound to a foreign namespace on a receive task",
            ("<bpmn:receiveTask id=\"Receive\" xmlns:tns=\"http://example.com/other\""
                    + " messageRef=\"tns:%s\"/>")
                .formatted(MESSAGE_ID),
            true));
  }

  private static String eventSubProcess(String startEventAttributes) {
    return "<bpmn:subProcess id=\"EventSubProcess\" triggeredByEvent=\"true\">"
        + event("startEvent", "EventSubProcessStart", startEventAttributes)
        + "</bpmn:subProcess>";
  }

  private static String event(String elementName, String id) {
    return event(elementName, id, "");
  }

  private static String event(String elementName, String id, String attributes) {
    return event(elementName, id, attributes, MESSAGE_ID);
  }

  private static String event(String elementName, String id, String attributes, String messageRef) {
    String attributeText = attributes.isBlank() ? "" : " " + attributes;
    return """
    <bpmn:%s id="%s"%s>
      <bpmn:messageEventDefinition messageRef="%s"/>
    </bpmn:%s>
    """
        .formatted(elementName, id, attributeText, messageRef, elementName);
  }

  private static DiagramCheckResult check(String processElements) {
    return check(processElements, "");
  }

  private static DiagramCheckResult check(String processElements, String extraRootElements) {
    String bpmn =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <bpmn:definitions xmlns:bpmn="%s" xmlns:tns="http://camunda.org/examples" xmlns:other="http://example.com/other" id="Definitions" targetNamespace="http://camunda.org/examples">
          <bpmn:process id="Process" isExecutable="true">
            %s
          </bpmn:process>
          <bpmn:message id="%s" name="ReleaseOrder"/>
          <bpmn:message id="%s" name="OtherOrder"/>
          %s
        </bpmn:definitions>
        """
            .formatted(
                BPMN_NAMESPACE, processElements, MESSAGE_ID, OTHER_MESSAGE_ID, extraRootElements);
    BpmnModelInstance modelInstance =
        Bpmn.readModelFromStream(new ByteArrayInputStream(bpmn.getBytes(StandardCharsets.UTF_8)));
    DefaultConverterProperties defaultProperties = new DefaultConverterProperties();
    defaultProperties.setPlatformVersion("8.9");
    ConverterProperties properties =
        ConverterPropertiesFactory.getInstance().merge(defaultProperties);
    return DiagramConverterFactory.getInstance()
        .get()
        .check("message-correlation-key-hint.bpmn", modelInstance, properties);
  }
}
