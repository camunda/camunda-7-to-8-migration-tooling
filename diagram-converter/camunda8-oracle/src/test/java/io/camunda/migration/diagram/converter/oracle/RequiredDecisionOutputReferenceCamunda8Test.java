/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.oracle;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.migration.diagram.converter.ConverterPropertiesFactory;
import io.camunda.migration.diagram.converter.DiagramCheckResult;
import io.camunda.migration.diagram.converter.DiagramCheckResult.Severity;
import io.camunda.migration.diagram.converter.DiagramConverter;
import io.camunda.migration.diagram.converter.DiagramConverterFactory;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.camunda.bpm.model.dmn.Dmn;
import org.camunda.bpm.model.dmn.DmnModelInstance;
import org.camunda.dmn.DmnEngine;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;

/**
 * Camunda 8 is the oracle for the required-decision output conversion: a converted fixture must
 * return in the Camunda 8 DMN engine what Camunda 7 returns for the original, with the references
 * the converter rewrote itself. The Camunda 7 results are pinned in {@code camunda7-results.txt},
 * which core checks against the Camunda 7 DMN engine. References the converter can't rewrite
 * unambiguously must still be reported as tasks.
 */
class RequiredDecisionOutputReferenceCamunda8Test {
  private static final String LINK =
      "https://docs.camunda.io/docs/components/modeler/dmn/decision-requirements-graph/#required-decisions";
  private static final Map<String, Object> VARIABLES =
      Map.of(
          "customerId",
          "C1",
          "auditId",
          "X",
          "customer",
          Map.of("limit", 3),
          "points",
          4,
          "items",
          List.of(-1, 2),
          "contextItems",
          List.of(Map.of("limit", -1), Map.of("limit", 2)),
          "labeledItems",
          List.of(Map.of("label", "x"), Map.of("label", "y")));

  private static DmnEngine camunda8;

  @BeforeAll
  static void buildEngine() {
    camunda8 = new DmnEngine.Builder().build();
  }

  @ParameterizedTest(name = "{0} {1}")
  @CsvFileSource(
      resources = "/required-decision-outputs/camunda7-results.txt",
      delimiter = '|',
      ignoreLeadingAndTrailingWhitespace = true)
  void shouldReturnCamunda7ResultAfterConversion(
      String fixture, String decisionId, String camunda7Result, String marker) {
    Conversion conversion = convert(fixture);

    if ("ambiguous".equals(marker)) {
      assertThat(conversion.taskFindings())
          .as("the report flags that no single rewrite fits")
          .anyMatch(m -> m.contains("(when evaluating '" + decisionId + "')"));
      assertThat(evaluate(conversion.convertedXml(), decisionId))
          .as("converted, the ambiguous reference is left unresolved for manual fixing")
          .isNotEqualTo(camunda7Result);
      return;
    }
    if (marker != null && marker.startsWith("task:")) {
      String referenceName = marker.substring("task:".length());
      assertThat(conversion.taskFindings())
          .as("the local FEEL reference must be left for manual review")
          .anyMatch(m -> m.contains("references '" + referenceName + "'"));
      assertThat(evaluate(conversion.convertedXml(), decisionId))
          .as("converted, the unchanged expression preserves the Camunda 7 result")
          .isEqualTo(camunda7Result);
      return;
    }
    assertThat(evaluate(conversion.convertedXml(), decisionId))
        .as("converted, with the references the converter rewrote")
        .isEqualTo(camunda7Result);
    if ("unchanged".equals(marker)) {
      assertThat(conversion.findingsOn(decisionId))
          .as("a finding would be a false positive")
          .isEmpty();
    } else if ("rewrite".equals(marker)) {
      assertThat(conversion.findingsOn(decisionId))
          .as("the expression must report its required-decision rewrite")
          .anyMatch(m -> m.contains("the reference was rewritten to 'Base'."));
    } else {
      assertThat(conversion.reviewFindings())
          .as("the conversion must report what it rewrote")
          .isNotEmpty();
    }
  }

  /** The hand-written rewrite of c7-style.dmn must return the same values too. */
  @ParameterizedTest(name = "c8-style.dmn {1}")
  @CsvFileSource(
      resources = "/required-decision-outputs/camunda7-results.txt",
      delimiter = '|',
      ignoreLeadingAndTrailingWhitespace = true)
  void shouldReturnCamunda7ResultForHandWrittenRewrite(
      String fixture, String decisionId, String camunda7Result, String marker) {
    if (!"c7-style.dmn".equals(fixture) || "ambiguous".equals(marker)) {
      return;
    }
    Conversion conversion = convert("c8-style.dmn");

    assertThat(conversion.reviewFindings()).isEmpty();
    assertThat(conversion.taskFindings()).isEmpty();
    assertThat(evaluate(conversion.convertedXml(), decisionId)).isEqualTo(camunda7Result);
  }

  @Test
  void shouldParseConvertedSpinJsonNumericLiteralsWithCamunda8() {
    String feelExpression =
        ExpressionTransformer.transformToFeelDmn(
                "numbers",
                "${S('{\"nested\":[0.0000001,{\"large\":123456789012345678901234567890.123456789}]}')}")
            .result();
    String dmn =
        """
        <definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/" id="test" name="test" namespace="test">
          <decision id="numbers" name="numbers">
            <literalExpression id="numbersExpression"><text>%s</text></literalExpression>
          </decision>
        </definitions>
        """
            .formatted(feelExpression);

    var evaluation =
        camunda8.eval(
            new ByteArrayInputStream(dmn.getBytes(StandardCharsets.UTF_8)), "numbers", Map.of());

    assertThat(evaluation.isLeft())
        .as("Camunda 8 must parse the converted FEEL numeric literals")
        .isFalse();
  }

  @Test
  void shouldPreserveJuelEscapedStringValuesWithCamunda8() {
    String spinExpression =
        "${S('{\"newline\":\"\\\\n\",\"slash\":\"\\\\\\\\\",\"quote\":\"it\\'s\"}')}";
    String feelContext = ExpressionTransformer.transformToFeelDmn("value", spinExpression).result();

    assertThat(evaluateFeelExpression("get value(" + feelContext + ", \"newline\")"))
        .isEqualTo("\n");
    assertThat(evaluateFeelExpression("get value(" + feelContext + ", \"slash\")")).isEqualTo("\\");
    assertThat(evaluateFeelExpression("get value(" + feelContext + ", \"quote\")"))
        .isEqualTo("it's");

    String feelString = ExpressionTransformer.transformToFeelDmn("value", "${'O\"Brien'}").result();
    assertThat(evaluateFeelExpression(feelString)).isEqualTo("O\"Brien");
  }

  @Test
  void shouldPreserveStaticInterpolationTextWithCamunda8() {
    String feelExpression =
        ExpressionTransformer.transformToFeelDmn("text", "prefix\" ${'value'}").result();

    assertThat(evaluateFeelExpression(feelExpression)).isEqualTo("prefix\" value");
  }

  @Test
  void shouldReadQuotedKeysConvertedToBacktickNamesWithCamunda8() {
    String feelExpression =
        ExpressionTransformer.transformToFeelDmn(
                "text", "${customer[\"O'Brien\"] + customer['a gt b'] + customer['a.b']}")
            .result();

    assertThat(
            evaluateFeelExpression(
                "{customer: {\"O'Brien\": \"1\", \"a gt b\": \"2\", \"a.b\": \"3\"}, result: "
                    + feelExpression
                    + "}.result"))
        .isEqualTo("123");
  }

  private record Conversion(
      String convertedXml,
      Map<String, List<String>> findingsByElement,
      List<String> reviewFindings,
      List<String> taskFindings) {

    /** Findings reported on the decision's own elements; their ids start with the decision id. */
    List<String> findingsOn(String decisionId) {
      return findingsByElement.entrySet().stream()
          .filter(e -> e.getKey().startsWith(decisionId))
          .flatMap(e -> e.getValue().stream())
          .toList();
    }
  }

  private static Conversion convert(String fixture) {
    DiagramConverter converter = DiagramConverterFactory.getInstance().get();
    DmnModelInstance model = Dmn.readModelFromStream(resource(fixture));
    DiagramCheckResult result =
        converter.check(fixture, model, ConverterPropertiesFactory.getInstance().get());
    StringWriter converted = new StringWriter();
    converter.printXml(model.getDocument(), false, converted);

    Map<String, List<String>> findingsByElement = new LinkedHashMap<>();
    List<String> reviewFindings = new ArrayList<>();
    List<String> taskFindings = new ArrayList<>();
    result
        .getResults()
        .forEach(r ->
            r.getMessages().stream()
                .filter(m -> LINK.equals(m.getLink()))
                .forEach(m -> {
                  findingsByElement
                      .computeIfAbsent(r.getElementId(), k -> new ArrayList<>())
                      .add(m.getMessage());
                  (m.getSeverity() == Severity.TASK ? taskFindings : reviewFindings)
                      .add(m.getMessage());
                }));
    return new Conversion(converted.toString(), findingsByElement, reviewFindings, taskFindings);
  }

  private static Object evaluateFeelExpression(String expression) {
    String dmn =
        """
        <definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/" id="test" name="test" namespace="test">
          <decision id="testDecision" name="testDecision">
            <literalExpression id="testDecisionExpression"><text>%s</text></literalExpression>
          </decision>
        </definitions>
        """
            .formatted(expression);
    var evaluation =
        camunda8.eval(
            new ByteArrayInputStream(dmn.getBytes(StandardCharsets.UTF_8)),
            "testDecision",
            Map.of());

    assertThat(evaluation.isLeft())
        .as("Camunda 8 must parse the converted FEEL expression")
        .isFalse();
    DmnEngine.EvalResult result = evaluation.toOption().get();
    assertThat(result).isInstanceOf(DmnEngine.Result.class);
    return ((DmnEngine.Result) result).value();
  }

  private static String evaluate(String xml, String decisionId) {
    var result =
        camunda8.eval(
            new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), decisionId, VARIABLES);
    if (result.isLeft()) {
      return "failure: " + result.left().get();
    }
    DmnEngine.EvalResult value = result.toOption().get();
    return value instanceof DmnEngine.Result r ? String.valueOf(r.value()) : "null";
  }

  private static InputStream resource(String fixture) {
    InputStream stream =
        RequiredDecisionOutputReferenceCamunda8Test.class.getResourceAsStream(
            "/required-decision-outputs/" + fixture);
    if (stream == null) {
      throw new UncheckedIOException(new IOException("missing fixture " + fixture));
    }
    return stream;
  }
}
