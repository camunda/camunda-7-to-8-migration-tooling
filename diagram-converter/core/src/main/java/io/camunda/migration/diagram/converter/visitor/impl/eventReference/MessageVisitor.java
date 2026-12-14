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
    if (isReferencedByCatchEvent(context.getElement())) {
      context.addMessage(MessageFactory.correlationKeyHint());
    }
  }

  private boolean isReferencedByCatchEvent(DomElement message) {
    String messageId = message.getAttribute("id");
    if (messageId == null) {
      return false;
    }

    return message.getDocument().getElementsByNameNs(BPMN, "messageEventDefinition").stream()
        .filter(definition -> messageId.equals(definition.getAttribute("messageRef")))
        .anyMatch(definition -> {
          DomElement event = definition.getParentElement();
          return event != null && isCatchEvent(event);
        });
  }

  private boolean isCatchEvent(DomElement event) {
    return BPMN.equals(event.getNamespaceURI())
        && switch (event.getLocalName()) {
          case "intermediateCatchEvent", "boundaryEvent" -> true;
          default -> false;
        };
  }

  @Override
  protected SemanticVersion availableFrom(DomElementVisitorContext context) {
    return SemanticVersion._8_0;
  }
}
