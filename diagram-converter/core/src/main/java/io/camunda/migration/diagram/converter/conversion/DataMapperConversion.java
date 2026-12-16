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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.camunda.bpm.model.xml.instance.DomElement;

public class DataMapperConversion extends AbstractTypedConversion<AbstractDataMapperConvertible> {
  private static final Pattern PLAIN_NAME = Pattern.compile("[A-Za-z_$][\\w$]*");

  @Override
  protected Class<AbstractDataMapperConvertible> type() {
    return AbstractDataMapperConvertible.class;
  }

  @Override
  protected final void convertTyped(DomElement element, AbstractDataMapperConvertible convertible) {
    DomElement extensionElements = BpmnElementFactory.getExtensionElements(element);

    if (convertible.getZeebeIoMappings() != null && !convertible.getZeebeIoMappings().isEmpty()) {
      DomElement ioMapping = getOrCreateZeebeContainer(extensionElements, "ioMapping");
      for (MappingDirection direction : MappingDirection.values()) {
        List<ZeebeIoMapping> converted =
            convertible.getZeebeIoMappings().stream()
                .filter(zeebeIoMapping -> zeebeIoMapping.getDirection() == direction)
                .toList();
        if (!converted.isEmpty()) {
          addIoMappings(ioMapping, direction, converted);
        }
      }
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
   * Zeebe evaluates the mappings of a direction in order and a mapping can read the result of a
   * previous one, so the converted mappings are added after the existing ones of their direction,
   * keeping their relative order. To avoid duplicating mappings on a model that already carries
   * them, the longest block of existing mappings at the end of the direction that is identical to
   * the beginning of the converted mappings is reused, but only if evaluating that block twice
   * yields the same result as evaluating it once. This keeps the outcome identical to evaluating
   * all existing mappings followed by all converted mappings.
   */
  private void addIoMappings(
      DomElement ioMapping, MappingDirection direction, List<ZeebeIoMapping> converted) {
    String localName = direction.name().toLowerCase();
    List<DomElement> existing = ioMapping.getChildElementsByNameNs(NamespaceUri.ZEEBE, localName);
    int reused = reusableOverlap(existing, converted);
    DomElement previous = existing.isEmpty() ? null : existing.get(existing.size() - 1);
    for (ZeebeIoMapping zeebeIoMapping : converted.subList(reused, converted.size())) {
      DomElement mapping = ioMapping.getDocument().createElement(NamespaceUri.ZEEBE, localName);
      mapping.setAttribute("source", zeebeIoMapping.getSource());
      mapping.setAttribute("target", zeebeIoMapping.getTarget());
      if (direction == MappingDirection.INPUT) {
        // the Zeebe schema requires all inputs to precede the outputs
        ioMapping.insertChildElementAfter(mapping, previous);
      } else {
        ioMapping.appendChild(mapping);
      }
      previous = mapping;
    }
  }

  private static int reusableOverlap(List<DomElement> existing, List<ZeebeIoMapping> converted) {
    for (int size = Math.min(existing.size(), converted.size()); size > 0; size--) {
      List<DomElement> suffix = existing.subList(existing.size() - size, existing.size());
      List<ZeebeIoMapping> prefix = converted.subList(0, size);
      if (isIdentical(suffix, prefix) && isIdempotent(prefix)) {
        return size;
      }
    }
    return 0;
  }

  private static boolean isIdentical(List<DomElement> existing, List<ZeebeIoMapping> converted) {
    for (int i = 0; i < existing.size(); i++) {
      if (!Objects.equals(converted.get(i).getSource(), existing.get(i).getAttribute("source"))
          || !Objects.equals(
              converted.get(i).getTarget(), existing.get(i).getAttribute("target"))) {
        return false;
      }
    }
    return true;
  }

  /**
   * A block of mappings can be evaluated twice without changing the result if no mapping reads a
   * variable of the block that has not already been written by a previous mapping of the block.
   * References are detected conservatively: a target that is not a plain name is assumed to be read
   * by every mapping. Only a plain-name target counts as writing its variable: a nested target such
   * as {@code a.b} only merges into {@code a}, so the rest of {@code a} still depends on the state
   * before the block.
   */
  private static boolean isIdempotent(List<ZeebeIoMapping> block) {
    Set<String> targets = new HashSet<>();
    block.forEach(mapping -> targets.add(rootName(mapping.getTarget())));
    Set<String> written = new HashSet<>();
    for (ZeebeIoMapping mapping : block) {
      for (String target : targets) {
        if (!written.contains(target) && reads(mapping.getSource(), target)) {
          return false;
        }
      }
      String target = mapping.getTarget();
      if (target != null && PLAIN_NAME.matcher(target).matches()) {
        written.add(target);
      }
    }
    return true;
  }

  private static String rootName(String target) {
    if (target == null) {
      return "";
    }
    int dot = target.indexOf('.');
    return dot < 0 ? target : target.substring(0, dot);
  }

  private static boolean reads(String source, String name) {
    if (!PLAIN_NAME.matcher(name).matches()) {
      return true;
    }
    return source != null
        && Pattern.compile("(?<![\\w$])" + Pattern.quote(name) + "(?![\\w$])")
            .matcher(source)
            .find();
  }
}
