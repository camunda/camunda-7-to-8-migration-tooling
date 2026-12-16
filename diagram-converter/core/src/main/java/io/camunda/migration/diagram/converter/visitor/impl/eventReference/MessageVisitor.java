/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.visitor.impl.eventReference;

import static io.camunda.migration.diagram.converter.NamespaceUri.BPMN;

import io.camunda.migration.diagram.converter.DomElementVisitorContext;
import io.camunda.migration.diagram.converter.convertible.Convertible;
import io.camunda.migration.diagram.converter.convertible.MessageConvertible;
import io.camunda.migration.diagram.converter.message.MessageFactory;
import io.camunda.migration.diagram.converter.version.SemanticVersion;
import io.camunda.migration.diagram.converter.visitor.AbstractEventReferenceVisitor;
import java.util.HashSet;
import java.util.Set;
import org.camunda.bpm.model.xml.instance.DomDocument;
import org.camunda.bpm.model.xml.instance.DomElement;

public class MessageVisitor extends AbstractEventReferenceVisitor {
  private static final Object CORRELATING_RECEIVER_MESSAGE_IDS = new Object();

  @Override
  public String localName() {
    return "message";
  }

  @Override
  protected Convertible createConvertible(DomElementVisitorContext context) {
    return new MessageConvertible();
  }

  @Override
  protected void postCreationVisitor(DomElementVisitorContext context) {
    if (isReferencedByCorrelatingReceiver(context)) {
      context.addMessage(MessageFactory.correlationKeyHint());
    }
  }

  /**
   * The message IDs referenced by correlating receivers are collected once per diagram check, so
   * checking N messages against N receivers stays linear.
   */
  private boolean isReferencedByCorrelatingReceiver(DomElementVisitorContext context) {
    DomElement message = context.getElement();
    String messageId = message.getAttribute("id");
    if (messageId == null) {
      return false;
    }
    Set<String> messageIds =
        context.computeCheckScopedIfAbsent(
            CORRELATING_RECEIVER_MESSAGE_IDS,
            () -> collectCorrelatingReceiverMessageIds(message.getDocument()));
    return messageIds.contains(messageId);
  }

  private static Set<String> collectCorrelatingReceiverMessageIds(DomDocument document) {
    Set<String> messageIds = new HashSet<>();
    document.getElementsByNameNs(BPMN, "messageEventDefinition").stream()
        .filter(definition -> {
          DomElement event = definition.getParentElement();
          return event != null && isCorrelatingEvent(event);
        })
        .forEach(definition -> addReferencedMessageId(definition, messageIds));
    document
        .getElementsByNameNs(BPMN, "receiveTask")
        .forEach(task -> addReferencedMessageId(task, messageIds));
    return Set.copyOf(messageIds);
  }

  /**
   * {@code messageRef} is a QName, but the BPMN model API resolves it by the local part only,
   * ignoring the prefix. Match that lookup so every reference kept in the converted diagram gets
   * the hint.
   */
  private static void addReferencedMessageId(DomElement reference, Set<String> messageIds) {
    String messageRef = reference.getAttribute("messageRef");
    if (messageRef == null) {
      return;
    }
    messageRef = messageRef.trim();
    messageIds.add(messageRef.substring(messageRef.indexOf(':') + 1));
  }

  private static boolean isCorrelatingEvent(DomElement event) {
    if (!BPMN.equals(event.getNamespaceURI())) {
      return false;
    }
    return switch (event.getLocalName()) {
      case "intermediateCatchEvent", "boundaryEvent" -> true;
      case "startEvent" -> isEventSubProcess(event.getParentElement());
      default -> false;
    };
  }

  private static boolean isEventSubProcess(DomElement scope) {
    return scope != null
        && BPMN.equals(scope.getNamespaceURI())
        && "subProcess".equals(scope.getLocalName())
        && Boolean.parseBoolean(scope.getAttribute(BPMN, "triggeredByEvent"));
  }

  @Override
  protected SemanticVersion availableFrom(DomElementVisitorContext context) {
    return SemanticVersion._8_0;
  }
}
