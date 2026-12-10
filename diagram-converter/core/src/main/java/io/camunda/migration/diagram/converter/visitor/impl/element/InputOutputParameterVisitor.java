/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.visitor.impl.element;

import static io.camunda.migration.diagram.converter.NamespaceUri.*;

import io.camunda.migration.diagram.converter.DomElementVisitorContext;
import io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible;
import io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible.MappingDirection;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformationResult;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformationResultMessageFactory;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformer;
import io.camunda.migration.diagram.converter.message.Message;
import io.camunda.migration.diagram.converter.message.MessageFactory;
import io.camunda.migration.diagram.converter.visitor.AbstractCamundaElementVisitor;
import org.camunda.bpm.model.xml.instance.DomElement;

public abstract class InputOutputParameterVisitor extends AbstractCamundaElementVisitor {
  public static final String INPUT_PARAMETER = "inputParameter";
  public static final String OUTPUT_PARAMETER = "outputParameter";

  @Override
  public boolean canBeTransformed(DomElementVisitorContext context) {
    return !isNotStringOrExpression(context.getElement());
  }

  @Override
  protected Message visitCamundaElement(DomElementVisitorContext context) {
    DomElement element = context.getElement();
    String name = element.getAttribute("name");
    MappingDirection direction = findMappingDirection(element);
    if (isScript(element)) {
      // Scripts are handled in ScriptVisitor
      return MessageFactory.inputOutputScript();
    }
    if (isNotStringOrExpression(element)) {
      return MessageFactory.inputOutputParameterIsNoExpression(localName(), name);
    }
    String expression = element.getTextContent();
    ExpressionTransformationResult transformationResult =
        ExpressionTransformer.transformToFeel(
            direction.getName() + " parameter '" + name + "'", expression);
    String source = transformationResult.result();
    boolean staticOutput = direction == MappingDirection.OUTPUT && isStaticValue(expression);
    if (staticOutput) {
      // Zeebe requires output mapping sources to be FEEL expressions; a static value must be
      // wrapped as a string literal to deploy. Camunda 7 trims parameter text and treats blank
      // text as null, so the trimmed value is quoted and blank text becomes =null. Static
      // inputs keep the raw value: Zeebe treats a source without '=' as a static string, which
      // matches Camunda 7 semantics.
      String trimmed = expression.trim();
      source = trimmed.isEmpty() ? "=null" : "=" + toFeelStringLiteral(trimmed);
    }
    String finalSource = source;
    context.addConversion(
        AbstractDataMapperConvertible.class,
        abstractTaskConversion ->
            abstractTaskConversion.addZeebeIoMapping(direction, finalSource, name));
    if (staticOutput) {
      // Static values are not transformed expressions; the transformer result does not reflect
      // the quoting above (e.g. blank text would be reported as '   ' -> '=').
      return MessageFactory.noExpressionTransformation();
    }
    return ExpressionTransformationResultMessageFactory.getMessage(
        transformationResult,
        "https://docs.camunda.io/docs/components/concepts/variables/#inputoutput-variable-mappings");
  }

  private boolean isStaticValue(String expression) {
    return expression != null
        && !expression.isEmpty()
        && !expression.contains("${")
        && !expression.contains("#{");
  }

  private String toFeelStringLiteral(String value) {
    String escaped =
        value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
            .replace("\b", "\\b")
            .replace("\f", "\\f");
    return "\"" + escaped + "\"";
  }

  private boolean isScript(DomElement element) {
    return element.getChildElements().stream()
        .anyMatch(e -> e.getNamespaceURI().equals(CAMUNDA) && e.getLocalName().equals("script"));
  }

  private MappingDirection findMappingDirection(DomElement element) {
    if (isInputParameter(element.getLocalName())) {
      return MappingDirection.INPUT;
    }
    if (isOutputParameter(element.getLocalName())) {
      return MappingDirection.OUTPUT;
    }
    throw new IllegalStateException("Must be input or output!");
  }

  private boolean isNotStringOrExpression(DomElement element) {
    return !element.getChildElements().isEmpty();
  }

  private boolean isInputParameter(String localName) {
    return INPUT_PARAMETER.equals(localName);
  }

  private boolean isOutputParameter(String localName) {
    return OUTPUT_PARAMETER.equals(localName);
  }

  public static class InputParameterVisitor extends InputOutputParameterVisitor {

    @Override
    public String localName() {
      return INPUT_PARAMETER;
    }
  }

  public static class OutputParameterVisitor extends InputOutputParameterVisitor {

    @Override
    public String localName() {
      return OUTPUT_PARAMETER;
    }
  }
}
