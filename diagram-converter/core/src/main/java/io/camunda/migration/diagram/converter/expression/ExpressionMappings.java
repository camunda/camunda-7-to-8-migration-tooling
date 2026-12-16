/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.expression;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.camunda.migration.diagram.converter.DiagramCheckResult;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;

/**
 * Exports the Camunda 7 expressions found in diagrams and reads user-provided mappings from Camunda
 * 7 expressions to Camunda 8 expressions.
 *
 * <p>The exported file is a JSON array of {@link ExpressionMapping}s and can be fed back as mapping
 * file after the {@code camunda8Expression} values have been reviewed or rewritten. As a shorthand,
 * a mapping file may also be a JSON object that maps each Camunda 7 expression to its Camunda 8
 * expression.
 */
public final class ExpressionMappings {
  private static final ObjectMapper OBJECT_MAPPER =
      new ObjectMapper()
          .enable(SerializationFeature.INDENT_OUTPUT)
          .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

  private ExpressionMappings() {}

  /** Whether the given value contains a Camunda 7 expression ({@code ${...}} or {@code #{...}}). */
  public static boolean isExpression(String value) {
    return value != null && (value.contains("${") || value.contains("#{"));
  }

  /** The key under which an expression is exported and looked up in the mappings. */
  public static String normalize(String expression) {
    return expression.strip();
  }

  /**
   * Normalizes the keys of the given mappings like {@link #read(Reader)} does.
   *
   * @throws IllegalArgumentException if two keys normalize to the same expression but map to
   *     different Camunda 8 expressions
   */
  public static Map<String, String> normalizeKeys(Map<String, String> mappings) {
    Map<String, String> normalized = new LinkedHashMap<>();
    if (mappings != null) {
      mappings.forEach((key, value) -> putNormalized(normalized, key, value));
    }
    return normalized;
  }

  /**
   * Collects the expressions of all given results, removing duplicates. Expressions are ordered by
   * their first occurrence.
   */
  public static List<ExpressionMapping> collect(List<DiagramCheckResult> results) {
    Map<String, ExpressionMapping> mappings = new LinkedHashMap<>();
    Map<String, LinkedHashSet<ExpressionLocation>> locations = new LinkedHashMap<>();
    for (DiagramCheckResult result : results) {
      for (ExpressionUsage usage : result.getExpressions()) {
        ExpressionTransformationResult transformation = usage.transformation();
        String expression = normalize(transformation.juelExpression());
        ExpressionMapping mapping =
            mappings.computeIfAbsent(
                expression,
                key ->
                    new ExpressionMapping(
                        key, usage.camunda8Expression(), status(usage), List.of()));
        if (usage.camunda8Expression() == null && mapping.camunda8Expression() != null) {
          mappings.put(
              expression,
              new ExpressionMapping(
                  expression,
                  null,
                  ExpressionMappingStatus.MANUAL_TRANSLATION_REQUIRED,
                  List.of()));
        }
        ExpressionLocation location =
            new ExpressionLocation(
                result.getFilename(), usage.elementId(), transformation.context());
        locations.computeIfAbsent(expression, ignored -> new LinkedHashSet<>()).add(location);
      }
    }
    List<ExpressionMapping> result = new ArrayList<>(mappings.size());
    mappings.forEach((expression, mapping) ->
        result.add(
            new ExpressionMapping(
                mapping.camunda7Expression(),
                mapping.camunda8Expression(),
                mapping.status(),
                new ArrayList<>(locations.get(expression)))));
    return result;
  }

  public static void write(List<ExpressionMapping> mappings, Writer writer) throws IOException {
    OBJECT_MAPPER.writeValue(writer, mappings);
  }

  /**
   * Reads expression mappings. Entries without a Camunda 8 expression are skipped, so the automatic
   * transformation applies to them.
   *
   * @throws IllegalArgumentException if the content is no valid mapping file
   */
  public static Map<String, String> read(Reader reader) throws IOException {
    JsonNode root;
    try {
      root = OBJECT_MAPPER.readTree(reader);
    } catch (IOException e) {
      throw new IllegalArgumentException(
          "Expression mappings are not valid JSON: " + e.getMessage(), e);
    }
    Map<String, String> mappings = new LinkedHashMap<>();
    if (root != null && root.isArray()) {
      for (JsonNode entry : root) {
        if (!entry.isObject()) {
          throw new IllegalArgumentException(
              "Each expression mapping must be an object with 'camunda7Expression' and"
                  + " 'camunda8Expression'");
        }
        put(mappings, entry.get("camunda7Expression"), entry.get("camunda8Expression"));
      }
    } else if (root != null && root.isObject()) {
      Iterator<Entry<String, JsonNode>> fields = root.fields();
      while (fields.hasNext()) {
        Entry<String, JsonNode> field = fields.next();
        put(mappings, OBJECT_MAPPER.getNodeFactory().textNode(field.getKey()), field.getValue());
      }
    } else {
      throw new IllegalArgumentException(
          "Expression mappings must be a JSON array of mappings or a JSON object");
    }
    return mappings;
  }

  private static void put(
      Map<String, String> mappings, JsonNode camunda7Expression, JsonNode camunda8Expression) {
    if (camunda7Expression == null
        || !camunda7Expression.isTextual()
        || camunda7Expression.asText().isBlank()) {
      throw new IllegalArgumentException(
          "Each expression mapping requires a non-blank 'camunda7Expression'");
    }
    if (camunda8Expression == null || camunda8Expression.isNull()) {
      return;
    }
    if (!camunda8Expression.isTextual()) {
      throw new IllegalArgumentException(
          "'camunda8Expression' of '" + camunda7Expression.asText() + "' must be a string");
    }
    if (camunda8Expression.asText().isBlank()) {
      return;
    }
    putNormalized(mappings, camunda7Expression.asText(), camunda8Expression.asText());
  }

  private static void putNormalized(
      Map<String, String> mappings, String camunda7Expression, String camunda8Expression) {
    if (camunda7Expression == null || camunda7Expression.isBlank()) {
      throw new IllegalArgumentException(
          "Each expression mapping requires a non-blank 'camunda7Expression'");
    }
    if (camunda8Expression == null || camunda8Expression.isBlank()) {
      return;
    }
    String key = normalize(camunda7Expression);
    String previous = mappings.putIfAbsent(key, camunda8Expression);
    if (previous != null && !previous.equals(camunda8Expression)) {
      throw new IllegalArgumentException(
          "Conflicting expression mappings for '"
              + key
              + "': '"
              + previous
              + "' and '"
              + camunda8Expression
              + "'");
    }
  }

  /**
   * The value to export for an expression usage. Exported values use the BPMN form with a leading
   * {@code =}; when the value is applied to DMN, the leading {@code =} is removed again.
   */
  static String camunda8Expression(ExpressionTransformationResult transformation, boolean dmn) {
    if (status(transformation) == ExpressionMappingStatus.MANUAL_TRANSLATION_REQUIRED
        || transformation.result() == null) {
      return null;
    }
    return dmn ? "=" + transformation.result() : transformation.result();
  }

  private static ExpressionMappingStatus status(ExpressionTransformationResult transformation) {
    if (transformation.mapped()) {
      return ExpressionMappingStatus.MAPPED;
    }
    if (Boolean.TRUE.equals(transformation.hasMethodInvocation())
        || Boolean.TRUE.equals(transformation.hasExecutionOnly())) {
      return ExpressionMappingStatus.MANUAL_TRANSLATION_REQUIRED;
    }
    return ExpressionMappingStatus.TRANSFORMED;
  }

  private static ExpressionMappingStatus status(ExpressionUsage usage) {
    return usage.camunda8Expression() == null
        ? ExpressionMappingStatus.MANUAL_TRANSLATION_REQUIRED
        : status(usage.transformation());
  }

  public enum ExpressionMappingStatus {
    /** The Camunda 8 expression is the automatic transformation and should be reviewed. */
    TRANSFORMED,
    /** The expression cannot be transformed automatically and must be translated manually. */
    MANUAL_TRANSLATION_REQUIRED,
    /** The Camunda 8 expression was taken from the provided expression mappings. */
    MAPPED
  }

  /**
   * A Camunda 7 expression with its Camunda 8 counterpart.
   *
   * @param camunda8Expression the Camunda 8 expression; {@code null} if it must be provided
   *     manually
   * @param locations where the expression is used
   */
  @JsonInclude(Include.ALWAYS)
  public record ExpressionMapping(
      String camunda7Expression,
      String camunda8Expression,
      ExpressionMappingStatus status,
      List<ExpressionLocation> locations) {
    public ExpressionMapping {
      Objects.requireNonNull(camunda7Expression);
    }
  }

  public record ExpressionLocation(String filename, String elementId, String context) {}
}
