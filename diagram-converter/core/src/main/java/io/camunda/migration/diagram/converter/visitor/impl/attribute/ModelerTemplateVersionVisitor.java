/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.visitor.impl.attribute;

import io.camunda.migration.diagram.converter.DomElementVisitorContext;
import io.camunda.migration.diagram.converter.convertible.AbstractActivityConvertible;
import io.camunda.migration.diagram.converter.message.Message;
import io.camunda.migration.diagram.converter.message.MessageFactory;
import io.camunda.migration.diagram.converter.visitor.AbstractSupportedAttributeVisitor;
import io.camunda.migration.diagram.converter.visitor.impl.activity.ScriptTaskVisitor;

public class ModelerTemplateVersionVisitor extends AbstractSupportedAttributeVisitor {
  @Override
  protected Message visitSupportedAttribute(DomElementVisitorContext context, String attribute) {
    if (ScriptTaskVisitor.usesScriptConnectorTemplate(context)) {
      return MessageFactory.scriptConnectorModelerTemplate(attributeLocalName(), attribute);
    }
    context.addConversion(
        AbstractActivityConvertible.class, c -> c.setZeebeModelerTemplateVersion(attribute));
    return MessageFactory.modelerTemplateVersion();
  }

  @Override
  public String attributeLocalName() {
    return "modelerTemplateVersion";
  }
}
