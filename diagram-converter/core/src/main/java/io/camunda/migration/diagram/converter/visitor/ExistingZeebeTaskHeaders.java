/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.visitor;

import io.camunda.migration.diagram.converter.NamespaceUri;
import java.util.Objects;
import org.camunda.bpm.model.xml.instance.DomElement;

/**
 * Converted task headers are merged into the existing zeebe:taskHeaders of an element, e.g. in a
 * partially migrated model. An existing header with the same key is kept, so a converted value is
 * only mapped if it does not conflict with the existing header.
 */
public final class ExistingZeebeTaskHeaders {

  private ExistingZeebeTaskHeaders() {}

  public static boolean hasConflictingHeader(DomElement element, String key, String value) {
    DomElement owner = headerOwner(element);
    if (owner == null || key == null) {
      return false;
    }
    for (DomElement extensionElements :
        owner.getChildElementsByNameNs(NamespaceUri.BPMN, "extensionElements")) {
      for (DomElement taskHeaders :
          extensionElements.getChildElementsByNameNs(NamespaceUri.ZEEBE, "taskHeaders")) {
        for (DomElement header :
            taskHeaders.getChildElementsByNameNs(NamespaceUri.ZEEBE, "header")) {
          if (key.equals(header.getAttribute("key"))
              && !Objects.equals(value, header.getAttribute("value"))) {
            return true;
          }
        }
      }
    }
    return false;
  }

  /**
   * Headers converted from a script body or an event definition are added to the enclosing flow
   * node.
   */
  private static DomElement headerOwner(DomElement element) {
    if (element != null
        && NamespaceUri.BPMN.equals(element.getNamespaceURI())
        && ("script".equals(element.getLocalName())
            || element.getLocalName().endsWith("EventDefinition"))) {
      return element.getParentElement();
    }
    return element;
  }
}
