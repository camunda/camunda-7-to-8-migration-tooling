/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.visitor.impl.dmn;

import io.camunda.migration.diagram.converter.DomElementVisitorContext;
import io.camunda.migration.diagram.converter.convertible.TextConvertible;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformationResult;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformationResultMessageFactory;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformer;
import io.camunda.migration.diagram.converter.visitor.AbstractDmnElementVisitor;

public class TextVisitor extends AbstractDmnElementVisitor {

  @Override
  public String localName() {
    return "text";
  }

  @Override
  protected void visitDmnElement(DomElementVisitorContext context) {
    // ignore text annotations
    if (hasTextAnnotationParent(context)) {
      return;
    }
    String content = context.getElement().getTextContent();
    ExpressionTransformationResult transform =
        ExpressionTransformer.transformToFeelDmn(context, "Text field", content);
    context.addConversion(TextConvertible.class, c -> c.setContent(transform.result()));
    context.addMessage(ExpressionTransformationResultMessageFactory.getMessage(transform, null));
  }

  private boolean hasTextAnnotationParent(DomElementVisitorContext context) {
    return context.getElement().getParentElement().getLocalName().equals("textAnnotation");
  }
}
