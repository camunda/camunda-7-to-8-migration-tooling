/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.exception;

import io.camunda.migration.diagram.converter.visitor.DomElementVisitor;
import org.camunda.bpm.model.xml.instance.DomElement;

public class VisitorException extends RuntimeException {
  private final Class<? extends DomElementVisitor> exceptionCausingVisitor;
  private final DomElement element;

  public VisitorException(
      Class<? extends DomElementVisitor> exceptionCausingVisitor,
      DomElement element,
      Throwable cause) {
    super(cause);
    this.exceptionCausingVisitor = exceptionCausingVisitor;
    this.element = element;
  }

  public String getBpmnElement() {
    return describeElement(element);
  }

  public String getElementTree() {
    return buildPath(element);
  }

  public String getVisitorName() {
    return exceptionCausingVisitor.getName();
  }

  @Override
  public String getMessage() {
    return "Exception in visitor "
        + getVisitorName()
        + " while visiting element "
        + getElementTree()
        + " in namespace "
        + element.getNamespaceURI()
        + " caused by: "
        + getCause().getMessage();
  }

  private String buildPath(DomElement element) {
    if (element == null) {
      return "";
    }
    String thisElement = describeElement(element);
    String parentPath = buildPath(element.getParentElement());
    return parentPath.isEmpty() ? thisElement : parentPath + " -> " + thisElement;
  }

  private String describeElement(DomElement element) {
    String prefix = element.getPrefix();
    String thisElement =
        prefix == null || prefix.isBlank()
            ? element.getLocalName()
            : prefix + ":" + element.getLocalName();
    if (element.getAttribute("id") != null) {
      thisElement += " (" + element.getAttribute("id") + ")";
    }
    return thisElement;
  }
}
