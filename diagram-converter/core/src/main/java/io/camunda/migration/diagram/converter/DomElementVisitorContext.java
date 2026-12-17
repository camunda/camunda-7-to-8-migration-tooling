/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter;

import io.camunda.migration.diagram.converter.DiagramCheckResult.ElementCheckMessage;
import io.camunda.migration.diagram.converter.DiagramCheckResult.ElementCheckResult;
import io.camunda.migration.diagram.converter.convertible.Convertible;
import io.camunda.migration.diagram.converter.exception.VisitorException;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformationResult;
import io.camunda.migration.diagram.converter.expression.ExpressionUsage;
import io.camunda.migration.diagram.converter.message.EmptyMessage;
import io.camunda.migration.diagram.converter.message.Message;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.camunda.bpm.model.xml.instance.DomElement;

public interface DomElementVisitorContext {
  /**
   * Returns the currently handled element
   *
   * @return the currently handled element
   */
  DomElement getElement();

  /** Sets the currently handled element to remove */
  void addElementToRemove();

  /**
   * Sets the attribute on the currently handled element to remove
   *
   * @param attributeLocalName the local name of the attribute
   * @param namespaceUri the namespace uri of the attribute
   */
  void addAttributeToRemove(String attributeLocalName, String namespaceUri);

  /**
   * Adds a message to the BPMN process element of the currently handled element
   *
   * @param message the message to display
   */
  void addMessage(Message message);

  /**
   * Sets the currently handled element as BPMN process element. This element can now hold messages
   * and ${@link Convertible} objects in its context
   */
  void setAsDiagramElement(Convertible convertible);

  /**
   * Adds a conversion to the BPMN process element of the currently handled element
   *
   * @param convertibleType type of the convertible (might be abstract)
   * @param operation operation to apply to the type
   * @param <T> type of the convertible (controlled by convertibleType)
   */
  <T extends Convertible> void addConversion(Class<T> convertibleType, Consumer<T> operation);

  /**
   * Notifies external units of something that happened. Visitor exceptions are also recorded in the
   * current check result.
   *
   * @param object the object to notify about
   */
  void notify(Object object);

  /**
   * Returns the converter properties for the current conversion.
   *
   * @return the converter properties for the current conversion
   */
  ConverterProperties getProperties();

  /**
   * Registers a reference from the current context element to another context element
   *
   * @param referencedElementId the referenced id
   */
  void references(String referencedElementId);

  /**
   * Returns a value shared by all visitors during the current diagram check, computing it on first
   * access. Use it to index the diagram once per check instead of once per element. The default
   * implementation does not cache and evaluates the supplier on every call.
   *
   * @param key identity of the value, typically a private constant of the calling visitor
   * @param supplier computes the value if it is not present yet
   * @param <T> type of the value
   * @return the value for this check
   */
  default <T> T computeCheckScopedIfAbsent(Object key, Supplier<? extends T> supplier) {
    return supplier.get();
  }

  /**
   * Registers an expression found on the currently handled element, so it can be exported as part
   * of the expression list.
   *
   * @param transformation the transformation that was applied to the expression
   * @param camunda8Expression the Camunda 8 expression to export, in its BPMN form
   */
  default void addExpression(
      ExpressionTransformationResult transformation, String camunda8Expression) {}

  /** Marks the current expression as requiring manual translation before it can be re-imported. */
  default void markExpressionManualTranslation(String expression) {}

  class DefaultDomElementVisitorContext implements DomElementVisitorContext {
    private final DomElement element;
    private final DiagramCheckContext context;
    private final DiagramCheckResult result;
    private final NotificationService notificationService;
    private final ConverterProperties converterProperties;

    public DefaultDomElementVisitorContext(
        DomElement element,
        DiagramCheckContext context,
        DiagramCheckResult result,
        NotificationService notificationService,
        ConverterProperties converterProperties) {
      this.element = element;
      this.context = context;
      this.result = result;
      this.notificationService = notificationService;
      this.converterProperties = converterProperties;
    }

    @Override
    public DomElement getElement() {
      return element;
    }

    @Override
    public void addElementToRemove() {
      context.getElementsToRemove().add(element);
    }

    @Override
    public void addAttributeToRemove(String attributeLocalName, String namespaceUri) {
      context.addAttributeToRemove(element, namespaceUri, attributeLocalName);
    }

    @Override
    public void addMessage(Message message) {
      addMessage(element, message);
    }

    @Override
    public void setAsDiagramElement(Convertible convertible) {
      createElementCheckResult(element, convertible);
    }

    @Override
    public <T extends Convertible> void addConversion(
        Class<T> convertibleType, Consumer<T> operation) {
      addConversion(element, convertibleType, operation);
    }

    @Override
    public void notify(Object object) {
      if (object instanceof VisitorException visitorException) {
        result.addVisitorError(visitorException);
      }
      notificationService.notify(object);
    }

    @Override
    public ConverterProperties getProperties() {
      return converterProperties;
    }

    @Override
    public void references(String referencedElementId) {
      references(element, referencedElementId);
    }

    @Override
    public <T> T computeCheckScopedIfAbsent(Object key, Supplier<? extends T> supplier) {
      return context.computeIfAbsent(key, supplier);
    }

    @Override
    public void addExpression(
        ExpressionTransformationResult transformation, String camunda8Expression) {
      result.addExpression(
          new ExpressionUsage(
              findBpmnElementCheckResult(element).getElementId(),
              transformation,
              camunda8Expression));
    }

    @Override
    public void markExpressionManualTranslation(String expression) {
      result.markExpressionManualTranslation(
          findBpmnElementCheckResult(element).getElementId(), expression);
    }

    private void references(DomElement element, String referencedElementId) {
      ElementCheckResult currentElementCheckResult = findBpmnElementCheckResult(element);
      ElementCheckResult referencedResult = result.getResult(referencedElementId);
      if (referencedResult != null) {
        createReference(currentElementCheckResult, referencedResult);
      } else {
        context
            .getReferencesToCreate()
            .computeIfAbsent(referencedElementId, s -> new ArrayList<>())
            .add(currentElementCheckResult);
      }
    }

    private void createReference(ElementCheckResult references, ElementCheckResult referencedBy) {
      references.getReferences().add(referencedBy.getElementId());
      referencedBy.getReferencedBy().add(references.getElementId());
    }

    private void addMessage(DomElement element, Message message) {
      if (!(message instanceof EmptyMessage)) {
        findElementMessages(element).add(createMessage(message));
      }
    }

    private ElementCheckMessage createMessage(Message message) {
      ElementCheckMessage m = new ElementCheckMessage();
      m.setMessage(message.getMessage());
      m.setSeverity(message.getSeverity());
      m.setLink(message.getLink());
      m.setId(message.getId());
      m.setPlannedTargetVersion(message.getPlannedTargetVersion());
      return m;
    }

    private List<ElementCheckMessage> findElementMessages(DomElement element) {
      return findBpmnElementCheckResult(element).getMessages();
    }

    private <T extends Convertible> void addConversion(
        DomElement element, Class<T> type, Consumer<T> modifier) {
      T conversion = findConvertible(element, type);
      modifier.accept(conversion);
    }

    private <T extends Convertible> T findConvertible(DomElement element, Class<T> type) {
      if (context.getConvertibles().containsKey(element)) {
        return type.cast(context.getConvertibles().get(element));
      } else {
        return findConvertible(element.getParentElement(), type);
      }
    }

    private ElementCheckResult findBpmnElementCheckResult(DomElement element) {
      ElementCheckResult elementCheckResult = result.getResult(extractId(element));
      return elementCheckResult != null
          ? elementCheckResult
          : findBpmnElementCheckResult(element.getParentElement());
    }

    private String extractId(DomElement element) {
      return element.getAttribute("id");
    }

    private void createElementCheckResult(DomElement element, Convertible convertible) {
      String id = extractId(element);
      Objects.requireNonNull(id);
      if (containsId(id)) {
        throw new IllegalStateException(
            "Element with id '" + id + "' is already contained in list of results");
      }
      ElementCheckResult result = new ElementCheckResult();
      context.addConvertible(element, convertible);
      result.setElementId(id);
      result.setElementName(element.getAttribute("name"));
      result.setElementType(element.getLocalName());
      List<ElementCheckResult> elementCheckResults =
          context.getReferencesToCreate().getOrDefault(id, new ArrayList<>());
      elementCheckResults.forEach(other -> createReference(other, result));
      this.result.getResults().add(result);
    }

    private boolean containsId(String id) {
      return result.getResult(id) != null;
    }
  }
}
