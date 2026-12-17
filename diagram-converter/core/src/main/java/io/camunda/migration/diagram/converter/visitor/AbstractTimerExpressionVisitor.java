/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.visitor;

import static io.camunda.migration.diagram.converter.NamespaceUri.*;

import io.camunda.migration.diagram.converter.DomElementVisitorContext;
import io.camunda.migration.diagram.converter.convertible.AbstractCatchEventConvertible;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformationResult;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformationResultMessageFactory;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformer;
import io.camunda.migration.diagram.converter.message.Message;
import io.camunda.migration.diagram.converter.message.MessageFactory;
import org.camunda.bpm.model.xml.instance.DomElement;

public abstract class AbstractTimerExpressionVisitor extends AbstractBpmnElementVisitor {

  private static final String LINK =
      "https://docs.camunda.io/docs/components/modeler/bpmn/timer-events/";

  @Override
  protected final void visitBpmnElement(DomElementVisitorContext context) {
    if (!isTimeoutListener(context)) {
      ExpressionTransformationResult transformationResult = transformTimer(context);
      context.addConversion(
          AbstractCatchEventConvertible.class,
          con -> setNewExpression(con, transformationResult.result()));
      Message message =
          ExpressionTransformationResultMessageFactory.getMessage(transformationResult, LINK);
      if (!message.getId().isEmpty()) {
        context.addMessage(message);
      }
    }
  }

  private boolean isTimeoutListener(DomElementVisitorContext context) {
    return isOnBpmnElement(context, CAMUNDA, "taskListener");
  }

  private ExpressionTransformationResult transformTimer(DomElementVisitorContext context) {
    return ExpressionTransformer.transformToFeel(
        context, "Timer", context.getElement().getTextContent());
  }

  protected abstract void setNewExpression(
      AbstractCatchEventConvertible convertible, String newExpression);

  protected boolean isStartEvent(DomElement element) {
    return element.getParentElement().getParentElement().getLocalName().equals("startEvent")
        && !isEventSubprocess(element);
  }

  protected boolean isNonInterruptingIntermediate(DomElement element) {
    String cancelActivity =
        element.getParentElement().getParentElement().getAttribute(BPMN, "cancelActivity");
    return Boolean.FALSE.toString().equals(cancelActivity);
  }

  protected boolean isNonInterruptingStart(DomElement element) {
    String isInterrupting =
        element.getParentElement().getParentElement().getAttribute(BPMN, "isInterrupting");
    return Boolean.FALSE.toString().equals(isInterrupting);
  }

  protected boolean isIntermediateEvent(DomElement element) {
    return element
        .getParentElement()
        .getParentElement()
        .getLocalName()
        .equals("intermediateCatchEvent");
  }

  protected boolean isBoundaryEvent(DomElement element) {
    return element.getParentElement().getParentElement().getLocalName().equals("boundaryEvent");
  }

  protected boolean isEventSubprocess(DomElement element) {
    return element.getParentElement().getParentElement().getLocalName().equals("startEvent")
        && Boolean.parseBoolean(
            element
                .getParentElement()
                .getParentElement()
                .getParentElement()
                .getAttribute("triggeredByEvent"));
  }

  @Override
  protected Message cannotBeConvertedMessage(DomElementVisitorContext context) {
    return MessageFactory.timerExpressionNotSupported(
        elementNameForMessage(context.getElement()),
        transformTimer(context).result(),
        elementNameForMessage(context.getElement().getParentElement().getParentElement()),
        context.getProperties().getPlatformVersion());
  }
}
