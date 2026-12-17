/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.conversion;

import io.camunda.migration.diagram.converter.BpmnElementFactory;
import io.camunda.migration.diagram.converter.NamespaceUri;
import io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible;
import io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible.ZeebeIoMapping;
import io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible.ZeebeTaskHeader;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.camunda.bpm.model.xml.instance.DomDocument;
import org.camunda.bpm.model.xml.instance.DomElement;

public class DataMapperConversion extends AbstractTypedConversion<AbstractDataMapperConvertible> {

  @Override
  protected Class<AbstractDataMapperConvertible> type() {
    return AbstractDataMapperConvertible.class;
  }

  @Override
  protected final void convertTyped(DomElement element, AbstractDataMapperConvertible convertible) {
    DomElement extensionElements = BpmnElementFactory.getExtensionElements(element);

    if (convertible.getZeebeIoMappings() != null && !convertible.getZeebeIoMappings().isEmpty()) {
      DomElement mappings = getOrCreateZeebeContainer(extensionElements, "ioMapping");
      convertible
          .getZeebeIoMappings()
          .forEach(zeebeIoMapping ->
              mappings.appendChild(createIoMapping(zeebeIoMapping, element.getDocument())));
    }
    if (convertible.getZeebeTaskHeaders() != null && !convertible.getZeebeTaskHeaders().isEmpty()) {
      addTaskHeaders(
          getOrCreateZeebeContainer(extensionElements, "taskHeaders"),
          convertible.getZeebeTaskHeaders());
    }
  }

  /**
   * Zeebe reads only one container of each kind per element, so headers and mappings are merged
   * into a container that already exists, e.g. in a partially migrated model.
   */
  private DomElement getOrCreateZeebeContainer(DomElement extensionElements, String localName) {
    List<DomElement> existing =
        extensionElements.getChildElementsByNameNs(NamespaceUri.ZEEBE, localName);
    if (!existing.isEmpty()) {
      return existing.get(0);
    }
    DomElement container =
        extensionElements.getDocument().createElement(NamespaceUri.ZEEBE, localName);
    extensionElements.appendChild(container);
    return container;
  }

  private void addTaskHeaders(DomElement taskHeaders, Set<ZeebeTaskHeader> zeebeTaskHeaders) {
    Set<String> keys = new HashSet<>();
    taskHeaders
        .getChildElementsByNameNs(NamespaceUri.ZEEBE, "header")
        .forEach(header -> keys.add(header.getAttribute("key")));
    zeebeTaskHeaders.stream()
        .filter(zeebeTaskHeader -> keys.add(zeebeTaskHeader.getKey()))
        .forEach(zeebeTaskHeader ->
            taskHeaders.appendChild(createTaskHeader(zeebeTaskHeader, taskHeaders.getDocument())));
  }

  private DomElement createTaskHeader(ZeebeTaskHeader zeebeTaskHeader, DomDocument document) {
    DomElement taskHeader = document.createElement(NamespaceUri.ZEEBE, "header");
    taskHeader.setAttribute("key", zeebeTaskHeader.getKey());
    taskHeader.setAttribute("value", zeebeTaskHeader.getValue());
    return taskHeader;
  }

  private DomElement createIoMapping(ZeebeIoMapping zeebeIoMapping, DomDocument document) {
    DomElement mapping =
        document.createElement(
            NamespaceUri.ZEEBE, zeebeIoMapping.getDirection().name().toLowerCase());
    mapping.setAttribute("source", zeebeIoMapping.getSource());
    mapping.setAttribute("target", zeebeIoMapping.getTarget());
    return mapping;
  }
}
