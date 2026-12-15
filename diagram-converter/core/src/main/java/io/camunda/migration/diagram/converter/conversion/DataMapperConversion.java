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
import io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible.MappingDirection;
import io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible.ZeebeIoMapping;
import io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible.ZeebeTaskHeader;
import java.util.List;
import java.util.Objects;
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
      DomElement ioMapping = getOrCreateZeebeContainer(extensionElements, "ioMapping");
      convertible
          .getZeebeIoMappings()
          .forEach(zeebeIoMapping -> addIoMapping(ioMapping, zeebeIoMapping));
    }
    if (convertible.getZeebeTaskHeaders() != null && !convertible.getZeebeTaskHeaders().isEmpty()) {
      DomElement taskHeaders = getOrCreateZeebeContainer(extensionElements, "taskHeaders");
      convertible
          .getZeebeTaskHeaders()
          .forEach(zeebeTaskHeader -> addTaskHeader(taskHeaders, zeebeTaskHeader));
    }
  }

  /**
   * Zeebe accepts only a single container per element, so mappings and headers are merged into a
   * container that is already present (e.g. on a model that already carries Zeebe extensions).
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

  private void addTaskHeader(DomElement taskHeaders, ZeebeTaskHeader zeebeTaskHeader) {
    boolean alreadyPresent =
        taskHeaders.getChildElementsByNameNs(NamespaceUri.ZEEBE, "header").stream()
            .anyMatch(header ->
                Objects.equals(zeebeTaskHeader.getKey(), header.getAttribute("key"))
                    && Objects.equals(zeebeTaskHeader.getValue(), header.getAttribute("value")));
    if (alreadyPresent) {
      return;
    }
    DomElement taskHeader = taskHeaders.getDocument().createElement(NamespaceUri.ZEEBE, "header");
    taskHeader.setAttribute("key", zeebeTaskHeader.getKey());
    taskHeader.setAttribute("value", zeebeTaskHeader.getValue());
    taskHeaders.appendChild(taskHeader);
  }

  private void addIoMapping(DomElement ioMapping, ZeebeIoMapping zeebeIoMapping) {
    String localName = zeebeIoMapping.getDirection().name().toLowerCase();
    List<DomElement> sameDirection =
        ioMapping.getChildElementsByNameNs(NamespaceUri.ZEEBE, localName);
    boolean alreadyPresent =
        sameDirection.stream()
            .anyMatch(mapping ->
                Objects.equals(zeebeIoMapping.getSource(), mapping.getAttribute("source"))
                    && Objects.equals(zeebeIoMapping.getTarget(), mapping.getAttribute("target")));
    if (alreadyPresent) {
      return;
    }
    DomElement mapping = ioMapping.getDocument().createElement(NamespaceUri.ZEEBE, localName);
    mapping.setAttribute("source", zeebeIoMapping.getSource());
    mapping.setAttribute("target", zeebeIoMapping.getTarget());
    if (zeebeIoMapping.getDirection() == MappingDirection.INPUT) {
      // the Zeebe schema requires all inputs to precede the outputs
      DomElement lastInput =
          sameDirection.isEmpty() ? null : sameDirection.get(sameDirection.size() - 1);
      ioMapping.insertChildElementAfter(mapping, lastInput);
    } else {
      ioMapping.appendChild(mapping);
    }
  }
}
