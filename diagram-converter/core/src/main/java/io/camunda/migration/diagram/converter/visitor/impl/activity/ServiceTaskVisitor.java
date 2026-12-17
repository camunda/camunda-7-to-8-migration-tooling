/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.visitor.impl.activity;

import io.camunda.migration.diagram.converter.DomElementVisitorContext;
import io.camunda.migration.diagram.converter.NamespaceUri;
import io.camunda.migration.diagram.converter.convertible.Convertible;
import io.camunda.migration.diagram.converter.convertible.ServiceTaskConvertible;
import io.camunda.migration.diagram.converter.message.MessageFactory;
import io.camunda.migration.diagram.converter.version.SemanticVersion;
import io.camunda.migration.diagram.converter.visitor.AbstractActivityVisitor;
import org.camunda.bpm.model.xml.instance.DomElement;

public class ServiceTaskVisitor extends AbstractActivityVisitor {

  @Override
  protected Convertible createConvertible(DomElementVisitorContext context) {
    return new ServiceTaskConvertible();
  }

  @Override
  protected SemanticVersion availableFrom(DomElementVisitorContext context) {
    return SemanticVersion._8_0;
  }

  @Override
  protected void postCreationVisitor(DomElementVisitorContext context) {
    DomElement element = context.getElement();
    if (hasCamundaAttribute(element, "class")
        || hasCamundaAttribute(element, "delegateExpression")
        || hasCamundaAttribute(element, "expression")
        || hasCamundaConnector(element)) {
      context.addMessage(MessageFactory.synchronousServiceTask());
    }
  }

  private boolean hasCamundaAttribute(DomElement element, String attributeName) {
    return element.hasAttribute(NamespaceUri.CAMUNDA, attributeName);
  }

  private boolean hasCamundaConnector(DomElement element) {
    return element.getChildElementsByNameNs(NamespaceUri.BPMN, "extensionElements").stream()
        .anyMatch(extensionElements ->
            !extensionElements
                .getChildElementsByNameNs(NamespaceUri.CAMUNDA, "connector")
                .isEmpty());
  }

  @Override
  public String localName() {
    return "serviceTask";
  }
}
