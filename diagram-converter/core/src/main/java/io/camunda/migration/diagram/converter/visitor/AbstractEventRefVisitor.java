/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.visitor;

import io.camunda.migration.diagram.converter.DomElementVisitorContext;
import org.camunda.bpm.model.xml.instance.DomElement;

public abstract class AbstractEventRefVisitor extends AbstractBpmnAttributeVisitor {

  @Override
  protected void visitAttribute(DomElementVisitorContext context, String attribute) {
    context.references(referencedId(attribute));
  }

  /**
   * Event definition references ({@code messageRef}, {@code signalRef}, ...) are QNames, but the
   * BPMN model API resolves them by the local part only, ignoring the prefix. Resolve them the same
   * way so prefixed references link to the referenced root element.
   */
  public static String referencedId(String reference) {
    String trimmed = reference.trim();
    return trimmed.substring(trimmed.indexOf(':') + 1);
  }

  protected boolean isEndEvent(DomElement element) {
    return element.getParentElement().getLocalName().equals("endEvent");
  }

  protected boolean isIntermediateThrowEvent(DomElement element) {
    return element.getParentElement().getLocalName().equals("intermediateThrowEvent");
  }
}
