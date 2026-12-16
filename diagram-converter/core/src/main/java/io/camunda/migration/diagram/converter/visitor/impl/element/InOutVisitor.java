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
import io.camunda.migration.diagram.converter.convertible.CallActivityConvertible;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformationResult;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformationResultMessageFactory;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformer;
import io.camunda.migration.diagram.converter.message.EmptyMessage;
import io.camunda.migration.diagram.converter.message.Message;
import io.camunda.migration.diagram.converter.message.MessageFactory;
import io.camunda.migration.diagram.converter.version.SemanticVersion;
import io.camunda.migration.diagram.converter.visitor.AbstractCamundaElementVisitor;
import java.util.Optional;
import org.camunda.bpm.model.xml.instance.DomElement;

public abstract class InOutVisitor extends AbstractCamundaElementVisitor {
  private static final String IN = "in";
  private static final String OUT = "out";
  private static final String BUSINESS_KEY = "businessKey";
  private static final String C7_PROCESS_BUSINESS_KEY_EXPRESSION =
      "#{execution.processBusinessKey}";
  private static final String C7_PROCESS_BUSINESS_KEY_EXPRESSION_WITH_DOLLAR =
      "${execution.processBusinessKey}";
  private static final String C8_PARENT_BUSINESS_ID_EXPRESSION =
      "=camunda.processInstance.businessId";

  private boolean isSignalThrowEvent(DomElementVisitorContext context) {
    return isOnBpmnElement(context, BPMN, "signalEventDefinition")
        && isOnBpmnElement(context, BPMN, "intermediateThrowEvent");
  }

  private boolean isIn(DomElement element) {
    return element.getLocalName().equals(IN);
  }

  private boolean isOut(DomElement element) {
    return element.getLocalName().equals(OUT);
  }

  private MappingDirection getDirection(DomElement element) {
    if (isIn(element)) {
      return MappingDirection.INPUT;
    } else if (isOut(element)) {
      return MappingDirection.OUTPUT;
    } else {
      throw mustBeInOrOut();
    }
  }

  private IllegalStateException mustBeInOrOut() {
    return new IllegalStateException("Must be in or out");
  }

  @Override
  public boolean canBeTransformed(DomElementVisitorContext context) {
    DomElement element = context.getElement();
    return !isBusinessKey(element) || isBusinessKeySupported(context);
  }

  @Override
  protected SemanticVersion availableFrom(DomElementVisitorContext context) {
    return isProcessBusinessKeyMapping(context)
        ? SemanticVersion._8_10
        : super.availableFrom(context);
  }

  @Override
  protected Message visitCamundaElement(DomElementVisitorContext context) {
    DomElement element = context.getElement();
    boolean local =
        Boolean.getBoolean(
            Optional.ofNullable(element.getAttribute("local")).orElse(Boolean.toString(false)));
    if (local) {
      context.addMessage(MessageFactory.localVariablePropagationNotSupported());
    }
    if (isAll(context.getElement())) {
      if (isIn(context.getElement())) {
        if (isSignalThrowEvent(context)) {
          return MessageFactory.allInSignalEvent();
        } else if (SemanticVersion.parse(context.getProperties().getPlatformVersion()).ordinal()
            < SemanticVersion._8_3.ordinal()) {
          return MessageFactory.oldInAllHint();
        } else {
          context.addConversion(
              CallActivityConvertible.class,
              conversion ->
                  conversion.getZeebeCalledElement().setPropagateAllParentVariables(true));
          return MessageFactory.inAllHint();
        }
      } else if (isOut(context.getElement())) {
        if (isOnBpmnElement(context, BPMN, "callActivity")
            && hasDedicatedOutputMapping(context.getElement())) {
          return MessageFactory.outAllMappingConflict();
        }
        context.addConversion(
            CallActivityConvertible.class,
            conversion -> conversion.getZeebeCalledElement().setPropagateAllChildVariables(true));
        return MessageFactory.outAllHint();
      } else {
        throw mustBeInOrOut();
      }
    } else if (isBusinessKey(context.getElement())) {
      if (isBusinessKeySupported(context)) {
        context.addConversion(
            CallActivityConvertible.class,
            conversion ->
                conversion.getZeebeCalledElement().setBusinessId(C8_PARENT_BUSINESS_ID_EXPRESSION));
        return MessageFactory.inOutBusinessKey(element.getAttribute(BUSINESS_KEY));
      }
      if (isProcessBusinessKeyMapping(context)) {
        return new EmptyMessage();
      }
      return MessageFactory.inOutBusinessKeyNotSupported(context.getElement().getLocalName());
    } else {
      String target = element.getAttribute("target");
      ExpressionTransformationResult transformationResult = createResult(context, target);
      context.addConversion(
          AbstractDataMapperConvertible.class,
          conversion ->
              conversion.addZeebeIoMapping(
                  getDirection(context.getElement()), transformationResult.result(), target));
      return ExpressionTransformationResultMessageFactory.getMessage(
          transformationResult,
          "https://docs.camunda.io/docs/components/modeler/bpmn/call-activities/#variable-mappings");
    }
  }

  private ExpressionTransformationResult createResult(
      DomElementVisitorContext visitorContext, String target) {
    DomElement element = visitorContext.getElement();
    String context = localName() + ", Parameter: '" + target + "'";
    String source = element.getAttribute("source");
    String sourceExpression = element.getAttribute("sourceExpression");
    if (source != null) {
      if (source.contains("${") || source.contains("#{")) {
        return ExpressionTransformer.transformToFeel(visitorContext, context, source);
      }
      return new ExpressionTransformationResult(context, source, "=" + source, false, false);
    } else if (sourceExpression != null) {
      return ExpressionTransformer.transformToFeel(visitorContext, context, sourceExpression);
    } else {
      throw new IllegalStateException("Must have one of: 'source', 'sourceExpression'");
    }
  }

  private boolean isAll(DomElement element) {
    return "all".equals(element.getAttribute("variables"));
  }

  private boolean hasDedicatedOutputMapping(DomElement allMapping) {
    DomElement parent = allMapping.getParentElement();
    return parent != null
        && parent.getChildElements().stream()
            .anyMatch(element ->
                CAMUNDA.equals(element.getNamespaceURI())
                    && isOut(element)
                    && !isAll(element)
                    && element.getAttribute("target") != null
                    && (element.getAttribute("source") != null
                        || element.getAttribute("sourceExpression") != null));
  }

  private boolean isBusinessKey(DomElement element) {
    return element.getAttribute(BUSINESS_KEY) != null;
  }

  private boolean isBusinessKeySupported(DomElementVisitorContext context) {
    SemanticVersion targetVersion =
        SemanticVersion.parse(context.getProperties().getPlatformVersion());
    return targetVersion.ordinal() >= SemanticVersion._8_10.ordinal()
        && isProcessBusinessKeyMapping(context);
  }

  private boolean isProcessBusinessKeyMapping(DomElementVisitorContext context) {
    if (!isIn(context.getElement()) || !isOnBpmnElement(context, BPMN, "callActivity")) {
      return false;
    }
    return isProcessBusinessKeyMapping(context.getElement());
  }

  private boolean isProcessBusinessKeyMapping(DomElement element) {
    String businessKey = element.getAttribute(BUSINESS_KEY);
    if (businessKey == null) {
      return false;
    }
    return C7_PROCESS_BUSINESS_KEY_EXPRESSION.equals(businessKey.trim())
        || C7_PROCESS_BUSINESS_KEY_EXPRESSION_WITH_DOLLAR.equals(businessKey.trim());
  }

  public static class InVisitor extends InOutVisitor {

    @Override
    public String localName() {
      return IN;
    }
  }

  public static class OutVisitor extends InOutVisitor {
    @Override
    public String localName() {
      return OUT;
    }
  }
}
