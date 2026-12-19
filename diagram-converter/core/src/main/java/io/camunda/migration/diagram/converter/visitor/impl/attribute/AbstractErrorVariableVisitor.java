/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.visitor.impl.attribute;

import io.camunda.migration.diagram.converter.DomElementVisitorContext;
import io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible;
import io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible.MappingDirection;
import io.camunda.migration.diagram.converter.message.Message;
import io.camunda.migration.diagram.converter.message.MessageFactory;
import io.camunda.migration.diagram.converter.visitor.AbstractSupportedAttributeVisitor;
import java.util.Set;

/**
 * Camunda 8 does not expose the code or message of a caught error to the process. The Camunda 7
 * error variables are therefore mapped to output mappings on the catch event that read a variable
 * the job worker passes along when throwing the error.
 */
public abstract class AbstractErrorVariableVisitor extends AbstractSupportedAttributeVisitor {
  private static final Set<String> CATCH_EVENTS = Set.of("boundaryEvent", "startEvent");

  /**
   * @return the name of the variable the job worker passes with the thrown error
   */
  protected abstract String sourceVariableName();

  @Override
  protected Message visitSupportedAttribute(DomElementVisitorContext context, String attribute) {
    String elementLocalName = context.getElement().getLocalName();
    if (!isOnCatchEvent(context)) {
      return MessageFactory.attributeNotSupported(
          attributeLocalName(), elementLocalName, attribute);
    }
    context.addConversion(
        AbstractDataMapperConvertible.class,
        convertible ->
            convertible.addZeebeIoMapping(
                MappingDirection.OUTPUT, "=" + sourceVariableName(), attribute));
    return MessageFactory.errorVariable(
        attributeLocalName(), elementLocalName, attribute, sourceVariableName());
  }

  private boolean isOnCatchEvent(DomElementVisitorContext context) {
    return context.getElement().getParentElement() != null
        && CATCH_EVENTS.contains(context.getElement().getParentElement().getLocalName());
  }
}
