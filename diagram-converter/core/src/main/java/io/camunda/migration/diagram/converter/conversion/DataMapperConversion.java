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
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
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
      List<DomElement> preExisting = new ArrayList<>(ioMapping.getChildElements());
      Map<MappingDirection, DomElement> lastPlaced = new EnumMap<>(MappingDirection.class);
      convertible
          .getZeebeIoMappings()
          .forEach(
              zeebeIoMapping -> addIoMapping(ioMapping, zeebeIoMapping, preExisting, lastPlaced));
    }
    if (convertible.getZeebeTaskHeaders() != null && !convertible.getZeebeTaskHeaders().isEmpty()) {
      DomElement taskHeaders = getOrCreateZeebeContainer(extensionElements, "taskHeaders");
      addTaskHeaders(taskHeaders, convertible.getZeebeTaskHeaders());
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

  private void addTaskHeaders(DomElement taskHeaders, Set<ZeebeTaskHeader> zeebeTaskHeaders) {
    mergeTaskHeaders(
        existingTaskHeaders(taskHeaders),
        zeebeTaskHeaders,
        zeebeTaskHeader -> {
          DomElement taskHeader =
              taskHeaders.getDocument().createElement(NamespaceUri.ZEEBE, "header");
          taskHeader.setAttribute("key", zeebeTaskHeader.getKey());
          taskHeader.setAttribute("value", zeebeTaskHeader.getValue());
          taskHeaders.appendChild(taskHeader);
        });
  }

  /**
   * Returns the converted task headers that cannot be applied because a header with the same key
   * but a different value is already present. Zeebe rejects duplicate header keys, so the value
   * that is already present takes precedence and the converted value is dropped. Among converted
   * headers sharing a key, the first one added during conversion wins, which keeps the result
   * deterministic.
   */
  public static List<TaskHeaderConflict> findTaskHeaderConflicts(
      DomElement element, AbstractDataMapperConvertible convertible) {
    if (convertible.getZeebeTaskHeaders() == null || convertible.getZeebeTaskHeaders().isEmpty()) {
      return List.of();
    }
    Map<String, String> present = new LinkedHashMap<>();
    element.getChildElementsByNameNs(element.getNamespaceURI(), "extensionElements").stream()
        .findFirst()
        .flatMap(extensionElements ->
            extensionElements.getChildElementsByNameNs(NamespaceUri.ZEEBE, "taskHeaders").stream()
                .findFirst())
        .ifPresent(taskHeaders -> present.putAll(existingTaskHeaders(taskHeaders)));
    return mergeTaskHeaders(present, convertible.getZeebeTaskHeaders(), header -> {});
  }

  private static Map<String, String> existingTaskHeaders(DomElement taskHeaders) {
    Map<String, String> present = new LinkedHashMap<>();
    taskHeaders
        .getChildElementsByNameNs(NamespaceUri.ZEEBE, "header")
        .forEach(header ->
            present.putIfAbsent(header.getAttribute("key"), header.getAttribute("value")));
    return present;
  }

  private static List<TaskHeaderConflict> mergeTaskHeaders(
      Map<String, String> present,
      Set<ZeebeTaskHeader> zeebeTaskHeaders,
      Consumer<ZeebeTaskHeader> onAdd) {
    List<TaskHeaderConflict> conflicts = new ArrayList<>();
    for (ZeebeTaskHeader zeebeTaskHeader : zeebeTaskHeaders) {
      String key = zeebeTaskHeader.getKey();
      if (present.containsKey(key)) {
        if (!Objects.equals(present.get(key), zeebeTaskHeader.getValue())) {
          conflicts.add(new TaskHeaderConflict(key, present.get(key), zeebeTaskHeader.getValue()));
        }
        continue;
      }
      present.put(key, zeebeTaskHeader.getValue());
      onAdd.accept(zeebeTaskHeader);
    }
    return conflicts;
  }

  public record TaskHeaderConflict(String key, String keptValue, String droppedValue) {}

  /**
   * Zeebe evaluates mappings in order and a mapping can read the result of a previous one, so
   * repeated converted mappings are all kept and their relative order is preserved. A converted
   * mapping is only skipped if it is identical to a mapping that was present before the conversion
   * and that comes after the last mapping reused or inserted for the same direction; each of those
   * absorbs one converted mapping. Otherwise, the converted mapping is inserted after all mappings
   * of its direction.
   */
  private void addIoMapping(
      DomElement ioMapping,
      ZeebeIoMapping zeebeIoMapping,
      List<DomElement> preExisting,
      Map<MappingDirection, DomElement> lastPlaced) {
    MappingDirection direction = zeebeIoMapping.getDirection();
    String localName = direction.name().toLowerCase();
    List<DomElement> sameDirection =
        ioMapping.getChildElementsByNameNs(NamespaceUri.ZEEBE, localName);
    int lastPlacedIndex = sameDirection.indexOf(lastPlaced.get(direction));
    Optional<DomElement> reusable =
        sameDirection.stream()
            .skip(lastPlacedIndex + 1L)
            .filter(preExisting::contains)
            .filter(mapping ->
                Objects.equals(zeebeIoMapping.getSource(), mapping.getAttribute("source"))
                    && Objects.equals(zeebeIoMapping.getTarget(), mapping.getAttribute("target")))
            .findFirst();
    if (reusable.isPresent()) {
      preExisting.remove(reusable.get());
      lastPlaced.put(direction, reusable.get());
      return;
    }
    DomElement mapping = ioMapping.getDocument().createElement(NamespaceUri.ZEEBE, localName);
    mapping.setAttribute("source", zeebeIoMapping.getSource());
    mapping.setAttribute("target", zeebeIoMapping.getTarget());
    if (direction == MappingDirection.INPUT) {
      // the Zeebe schema requires all inputs to precede the outputs
      DomElement lastInput =
          sameDirection.isEmpty() ? null : sameDirection.get(sameDirection.size() - 1);
      ioMapping.insertChildElementAfter(mapping, lastInput);
    } else {
      ioMapping.appendChild(mapping);
    }
    lastPlaced.put(direction, mapping);
  }
}
