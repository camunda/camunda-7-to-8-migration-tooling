/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.visitor.impl.element;

import io.camunda.migration.diagram.converter.DomElementVisitorContext;
import io.camunda.migration.diagram.converter.NamespaceUri;
import io.camunda.migration.diagram.converter.convertible.UserTaskConvertible.ZeebeTaskListener.EventType;
import io.camunda.migration.diagram.converter.message.EmptyMessage;
import io.camunda.migration.diagram.converter.message.Message;
import io.camunda.migration.diagram.converter.message.MessageFactory;
import io.camunda.migration.diagram.converter.version.SemanticVersion;
import io.camunda.migration.diagram.converter.visitor.AbstractCamundaElementVisitor;
import java.util.List;
import org.camunda.bpm.model.xml.instance.DomElement;

public abstract class FieldContentVisitor extends AbstractCamundaElementVisitor {

  @Override
  protected Message visitCamundaElement(DomElementVisitorContext context) {
    if (isStaticListenerField(context)) {
      return new EmptyMessage();
    }
    DomElement field = findField(context.getElement());
    if (field != null && hasConflictingTaskListenerValue(field)) {
      return field == context.getElement()
          ? MessageFactory.taskListenerFieldConflict(
              field.getLocalName(), field.getAttribute("name"))
          : new EmptyMessage();
    }
    if (field != null && hasConflictingTaskHeader(field)) {
      return field == context.getElement()
          ? MessageFactory.taskListenerFieldHeaderConflict(
              field.getLocalName(), field.getAttribute("name"))
          : new EmptyMessage();
    }
    return MessageFactory.fieldContent(context.getElement().getLocalName());
  }

  @Override
  protected SemanticVersion availableFrom(DomElementVisitorContext context) {
    if ("field".equals(context.getElement().getLocalName())
        && isStaticListenerField(context.getElement())) {
      return staticListenerFieldAvailableFrom(context.getElement());
    }
    return super.availableFrom(context);
  }

  @Override
  public boolean canBeTransformed(DomElementVisitorContext context) {
    DomElement field = findField(context.getElement());
    if (field == null || !isStaticListenerField(field)) {
      return false;
    }
    return SemanticVersion.parse(context.getProperties().getPlatformVersion()).ordinal()
        >= staticListenerFieldAvailableFrom(field).ordinal();
  }

  private boolean isStaticListenerField(DomElementVisitorContext context) {
    DomElement field = findField(context.getElement());
    return field != null && isStaticListenerField(field);
  }

  static boolean isStaticListenerField(DomElement field) {
    return staticListenerFieldAvailableFrom(field) != null
        && hasStaticValue(field)
        && !hasConflictingTaskListenerValue(field)
        && !hasConflictingTaskHeader(field);
  }

  /**
   * A field of a mapped task listener cannot be mapped if the user task already defines a task
   * header with the same key but a different value.
   */
  static boolean hasConflictingTaskHeader(DomElement field) {
    DomElement listener = field.getParentElement();
    if (!isMappedTaskListener(listener) || !hasStaticValue(field)) {
      return false;
    }
    DomElement extensionElements = listener.getParentElement();
    if (extensionElements == null) {
      return false;
    }
    String name = field.getAttribute("name");
    String value = getStaticListenerFieldValue(field);
    for (DomElement taskHeaders :
        extensionElements.getChildElementsByNameNs(NamespaceUri.ZEEBE, "taskHeaders")) {
      for (DomElement header : taskHeaders.getChildElementsByNameNs(NamespaceUri.ZEEBE, "header")) {
        if (name.equals(header.getAttribute("key"))
            && !value.equals(header.getAttribute("value"))) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Camunda 8 passes the user task headers to all task listeners of the user task, so a field name
   * can only be mapped if all mapped task listeners of the user task agree on its value.
   */
  static boolean hasConflictingTaskListenerValue(DomElement field) {
    DomElement listener = field.getParentElement();
    if (!isMappedTaskListener(listener) || !hasStaticValue(field)) {
      return false;
    }
    DomElement extensionElements = listener.getParentElement();
    if (extensionElements == null) {
      return false;
    }
    String name = field.getAttribute("name");
    String value = getStaticListenerFieldValue(field);
    for (DomElement sibling :
        extensionElements.getChildElementsByNameNs(NamespaceUri.CAMUNDA, "taskListener")) {
      if (!isMappedTaskListener(sibling)) {
        continue;
      }
      for (DomElement other : sibling.getChildElementsByNameNs(NamespaceUri.CAMUNDA, "field")) {
        if (name.equals(other.getAttribute("name"))
            && (!hasStaticValue(other) || !value.equals(getStaticListenerFieldValue(other)))) {
          return true;
        }
      }
    }
    return false;
  }

  private static boolean hasStaticValue(DomElement field) {
    String name = field.getAttribute("name");
    return name != null
        && !name.isBlank()
        && (field.hasAttribute("stringValue")
            ? !isNullOrEmpty(field.getAttribute("stringValue"))
            : hasNestedStringValue(field));
  }

  private static boolean isNullOrEmpty(String value) {
    return value == null || value.isEmpty();
  }

  static String getStaticListenerFieldValue(DomElement field) {
    if (field.hasAttribute("stringValue")) {
      return field.getAttribute("stringValue");
    }
    return field.getChildElements().get(0).getTextContent();
  }

  private static boolean hasNestedStringValue(DomElement field) {
    List<DomElement> children = field.getChildElements();
    return children.size() == 1
        && "string".equals(children.get(0).getLocalName())
        && NamespaceUri.CAMUNDA.equals(children.get(0).getNamespaceURI())
        && !isNullOrEmpty(children.get(0).getTextContent());
  }

  private static DomElement findField(DomElement element) {
    if ("field".equals(element.getLocalName())) {
      return element;
    }
    DomElement parent = element.getParentElement();
    return parent != null && "field".equals(parent.getLocalName()) ? parent : null;
  }

  private static SemanticVersion staticListenerFieldAvailableFrom(DomElement field) {
    DomElement listener = field.getParentElement();
    if (listener == null || !NamespaceUri.CAMUNDA.equals(listener.getNamespaceURI())) {
      return null;
    }
    if ("executionListener".equals(listener.getLocalName())
        && ("start".equals(listener.getAttribute("event"))
            || "end".equals(listener.getAttribute("event")))) {
      return SemanticVersion._8_10;
    }
    if (isMappedTaskListener(listener)) {
      return SemanticVersion._8_8;
    }
    return null;
  }

  private static boolean isMappedTaskListener(DomElement listener) {
    return listener != null
        && NamespaceUri.CAMUNDA.equals(listener.getNamespaceURI())
        && "taskListener".equals(listener.getLocalName())
        && EventType.fromName(listener.getAttribute("event"))
            .filter(EventType::isMapped)
            .isPresent();
  }

  public static class FieldVisitor extends FieldContentVisitor {
    @Override
    public String localName() {
      return "field";
    }
  }

  public static class ExpressionVisitor extends FieldContentVisitor {
    @Override
    public String localName() {
      return "expression";
    }
  }

  public static class StringVisitor extends FieldContentVisitor {
    @Override
    public String localName() {
      return "string";
    }
  }
}
