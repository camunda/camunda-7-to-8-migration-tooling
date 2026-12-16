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
import org.camunda.bpm.model.xml.instance.DomDocument;
import org.camunda.bpm.model.xml.instance.DomElement;

public class MessageVisitor extends AbstractEventReferenceVisitor {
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
    if (messageId == null) {
      return false;
    }

    DomDocument document = message.getDocument();
    boolean referencedByEventReceiver =
        document.getElementsByNameNs(BPMN, "messageEventDefinition").stream()
            .filter(definition -> messageId.equals(definition.getAttribute("messageRef")))
            .map(DomElement::getParentElement)
            .anyMatch(event -> event != null && isCorrelatingEvent(event));
    boolean referencedByReceiveTask =
        document.getElementsByNameNs(BPMN, "receiveTask").stream()
            .anyMatch(task -> messageId.equals(task.getAttribute("messageRef")));
    return referencedByEventReceiver || referencedByReceiveTask;
  }

  private boolean isCorrelatingEvent(DomElement event) {
    if (!BPMN.equals(event.getNamespaceURI())) {
      return false;
    }
    return switch (event.getLocalName()) {
      case "intermediateCatchEvent", "boundaryEvent" -> true;
      case "startEvent" -> isEventSubProcess(event.getParentElement());
      default -> false;
    };
  }

  private boolean isEventSubProcess(DomElement scope) {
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
