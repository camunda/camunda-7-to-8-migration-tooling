/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.visitor.impl.dmn;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.migration.diagram.converter.ConverterPropertiesFactory;
import io.camunda.migration.diagram.converter.DiagramCheckResult;
import io.camunda.migration.diagram.converter.DiagramCheckResult.ElementCheckMessage;
import io.camunda.migration.diagram.converter.DiagramConverterFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.camunda.bpm.model.dmn.Dmn;
import org.camunda.bpm.model.dmn.DmnModelInstance;
import org.junit.jupiter.api.Test;

class DmnConversionTest {
  private static final String DEFINITIONS = "https://www.omg.org/spec/DMN/20191111/MODEL/";

  @Test
  void shouldRemoveNonFeelExpressionLanguageAndReportWarning() {
    Conversion conversion =
        convert(
            """
            <definitions xmlns="%s" id="definitions" name="DRD" namespace="urn:test" expressionLanguage="feel">
              <decision id="decision" name="Decision">
                <literalExpression id="expression" expressionLanguage="javascript"><text>result</text></literalExpression>
              </decision>
            </definitions>
            """
                .formatted(DEFINITIONS));

    assertThat(attribute(conversion.model(), "definitions", "expressionLanguage"))
        .isEqualTo("feel");
    assertThat(attribute(conversion.model(), "expression", "expressionLanguage")).isNull();
    assertThat(messages(conversion.result(), "expression"))
        .singleElement()
        .satisfies(message -> {
          assertThat(message.getSeverity()).isEqualTo(DiagramCheckResult.Severity.WARNING);
          assertThat(message.getMessage())
              .isEqualTo("Only FEEL is supported as expression language.");
        });
  }

  @Test
  void shouldConvertDoubleAndLongTypeRefsToFeelNumber() {
    Conversion conversion =
        convert(
            """
            <definitions xmlns="%s" id="definitions" name="DRD" namespace="urn:test">
              <decision id="decision" name="Decision">
                <variable id="variable" name="result" typeRef="long"/>
                <decisionTable id="table">
                  <input id="input">
                    <inputExpression id="inputExpression" typeRef="double"><text>amount</text></inputExpression>
                  </input>
                  <output id="output" name="result" typeRef="double"/>
                </decisionTable>
              </decision>
            </definitions>
            """
                .formatted(DEFINITIONS));

    assertThat(attribute(conversion.model(), "variable", "typeRef")).isEqualTo("number");
    assertThat(attribute(conversion.model(), "inputExpression", "typeRef")).isEqualTo("number");
    assertThat(attribute(conversion.model(), "output", "typeRef")).isEqualTo("number");
    assertThat(messages(conversion.result(), "variable"))
        .extracting(ElementCheckMessage::getMessage)
        .containsExactly(
            "Only type 'number' is supported on number types. Please review the rules.");
    assertThat(messages(conversion.result(), "inputExpression"))
        .extracting(ElementCheckMessage::getMessage)
        .containsExactly(
            "Only type 'number' is supported on number types. Please review the rules.");
    assertThat(messages(conversion.result(), "output"))
        .extracting(ElementCheckMessage::getMessage)
        .containsExactly(
            "Only type 'number' is supported on number types. Please review the rules.");
  }

  @Test
  void shouldConvertExpressionsInDmnTextToFeel() {
    Conversion conversion =
        convert(
            """
            <definitions xmlns="%s" id="definitions" name="DRD" namespace="urn:test">
              <decision id="decision" name="Decision">
                <literalExpression id="expression"><text>${age gt 18}</text></literalExpression>
              </decision>
            </definitions>
            """
                .formatted(DEFINITIONS));

    assertThat(text(conversion.model(), "expression")).isEqualTo("age > 18");
  }

  private static Conversion convert(String xml) {
    DmnModelInstance model =
        Dmn.readModelFromStream(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    DiagramCheckResult result =
        DiagramConverterFactory.getInstance()
            .get()
            .check("test.dmn", model, ConverterPropertiesFactory.getInstance().get());
    return new Conversion(model, result);
  }

  private static String attribute(DmnModelInstance model, String elementId, String name) {
    return model.getDocument().getElementById(elementId).getAttribute(name);
  }

  private static String text(DmnModelInstance model, String elementId) {
    return model.getDocument().getElementById(elementId).getChildElements().stream()
        .filter(child -> "text".equals(child.getLocalName()))
        .findFirst()
        .orElseThrow()
        .getTextContent();
  }

  private static List<ElementCheckMessage> messages(DiagramCheckResult result, String elementId) {
    return result.getResult(elementId).getMessages();
  }

  private record Conversion(DmnModelInstance model, DiagramCheckResult result) {}
}
