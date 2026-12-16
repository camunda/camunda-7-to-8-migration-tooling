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
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import org.camunda.bpm.model.xml.instance.DomDocument;
import org.camunda.bpm.model.xml.instance.DomElement;

public class MessageVisitor extends AbstractEventReferenceVisitor {
  private static final String XMLNS_NAMESPACE = "http://www.w3.org/2000/xmlns/";
  private static final Map<DomDocument, Set<String>> CORRELATING_RECEIVER_MESSAGE_IDS =
      new WeakHashMap<>();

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
    if (isReferencedByCorrelatingReceiver(context.getElement())) {
      context.addMessage(MessageFactory.correlationKeyHint());
    }
  }

  private boolean isReferencedByCorrelatingReceiver(DomElement message) {
    String messageId = message.getAttribute("id");
    return messageId != null
        && correlatingReceiverMessageIds(message.getDocument()).contains(messageId);
  }

  /**
   * Collects the message IDs referenced by correlating receivers once per diagram, so checking N
   * messages against N receivers stays linear.
   */
  private static synchronized Set<String> correlatingReceiverMessageIds(DomDocument document) {
    return CORRELATING_RECEIVER_MESSAGE_IDS.computeIfAbsent(
        document, MessageVisitor::collectCorrelatingReceiverMessageIds);
  }

  private static Set<String> collectCorrelatingReceiverMessageIds(DomDocument document) {
    String targetNamespace = document.getRootElement().getAttribute("targetNamespace");
    Set<String> messageIds = new HashSet<>();
    document.getElementsByNameNs(BPMN, "messageEventDefinition").stream()
        .filter(definition -> {
          DomElement event = definition.getParentElement();
          return event != null && isCorrelatingEvent(event);
        })
        .forEach(definition -> addReferencedMessageId(definition, targetNamespace, messageIds));
    document
        .getElementsByNameNs(BPMN, "receiveTask")
        .forEach(task -> addReferencedMessageId(task, targetNamespace, messageIds));
    return Set.copyOf(messageIds);
  }

  /**
   * {@code messageRef} is a QName: a prefix must resolve to the namespace the message is defined
   * in. Unprefixed or unresolvable prefixes fall back to the local part, as the Camunda 7 engine
   * resolves message references by local name.
   */
  private static void addReferencedMessageId(
      DomElement reference, String targetNamespace, Set<String> messageIds) {
    String messageRef = reference.getAttribute("messageRef");
    if (messageRef == null) {
      return;
    }
    messageRef = messageRef.trim();
    int separator = messageRef.indexOf(':');
    if (separator < 0) {
      messageIds.add(messageRef);
      return;
    }
    String namespace = resolveNamespace(reference, messageRef.substring(0, separator));
    if (namespace == null || namespace.equals(targetNamespace)) {
      messageIds.add(messageRef.substring(separator + 1));
    }
  }

  private static String resolveNamespace(DomElement element, String prefix) {
    for (DomElement scope = element; scope != null; scope = scope.getParentElement()) {
      String namespace = scope.getAttribute(XMLNS_NAMESPACE, prefix);
      if (namespace != null) {
        return namespace;
      }
    }
    return null;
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
