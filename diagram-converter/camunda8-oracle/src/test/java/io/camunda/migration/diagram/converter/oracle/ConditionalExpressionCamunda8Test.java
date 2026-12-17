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
import io.camunda.migration.diagram.converter.DiagramConverterFactory;
import java.io.ByteArrayInputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.camunda.bpm.model.dmn.Dmn;
import org.camunda.bpm.model.dmn.DmnModelInstance;
import org.camunda.dmn.DmnEngine;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;

/**
 * Camunda 8 is the oracle for the conditional operator conversion: a converted fixture must return
 * in the Camunda 8 DMN engine what Camunda 7 returns for the original. The Camunda 7 results are
 * pinned in {@code camunda7-results.txt}, which core checks against the Camunda 7 DMN engine.
 */
class ConditionalExpressionCamunda8Test {
  private static final String FIXTURE = "/conditional-expressions/conditional-expressions.dmn";

  @ParameterizedTest(name = "{0}, flag={1}, innerFlag={2} -> {3}")
  @CsvFileSource(
      resources = "/conditional-expressions/camunda7-results.txt",
      delimiter = '|',
      ignoreLeadingAndTrailingWhitespace = true)
  void shouldReturnCamunda7ResultAfterConversion(
      String decisionId, boolean flag, boolean innerFlag, String camunda7Result) {
    DmnModelInstance model = Dmn.readModelFromStream(getClass().getResourceAsStream(FIXTURE));
    var converter = DiagramConverterFactory.getInstance().get();
    converter.check(FIXTURE, model, ConverterPropertiesFactory.getInstance().get());
    StringWriter converted = new StringWriter();
    converter.printXml(model.getDocument(), false, converted);

    DmnEngine camunda8 = new DmnEngine.Builder().build();
    var parsed =
        camunda8.parse(
            new ByteArrayInputStream(converted.toString().getBytes(StandardCharsets.UTF_8)));
    assertThat(parsed.isRight()).as("Camunda 8 DMN parsing: %s", parsed).isTrue();
    var result =
        camunda8.eval(
            parsed.toOption().get(), decisionId, Map.of("flag", flag, "innerFlag", innerFlag));

    assertThat(result.isRight()).as("Camunda 8 DMN evaluation: %s", result).isTrue();
    assertThat(result.toOption().get()).isInstanceOf(DmnEngine.Result.class);
    assertThat(((DmnEngine.Result) result.toOption().get()).value()).isEqualTo(camunda7Result);
  }
}
