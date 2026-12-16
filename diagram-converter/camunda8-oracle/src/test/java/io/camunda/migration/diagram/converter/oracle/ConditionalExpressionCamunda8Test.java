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
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.camunda.bpm.model.dmn.Dmn;
import org.camunda.bpm.model.dmn.DmnModelInstance;
import org.camunda.dmn.DmnEngine;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;

/** Checks the results of converted conditional expressions against the Camunda 8 DMN engine. */
class ConditionalExpressionCamunda8Test {
  private static final String FIXTURE = "/conditional-expressions/conditional-expressions.dmn";
  private static DmnEngine camunda8;

  @BeforeAll
  static void buildEngine() {
    camunda8 = new DmnEngine.Builder().build();
  }

  @ParameterizedTest(name = "{0}, flag={1}, innerFlag={2} -> {3}")
  @CsvFileSource(
      resources = "/conditional-expressions/camunda8-results.txt",
      delimiter = '|',
      ignoreLeadingAndTrailingWhitespace = true)
  void shouldEvaluateExpectedResult(
      String decisionId, boolean flag, boolean innerFlag, String expected) {
    DmnModelInstance model = Dmn.readModelFromStream(resource());
    var converter = DiagramConverterFactory.getInstance().get();
    converter.check(FIXTURE, model, ConverterPropertiesFactory.getInstance().get());
    StringWriter converted = new StringWriter();
    converter.printXml(model.getDocument(), false, converted);

    var result =
        camunda8.eval(
            new ByteArrayInputStream(converted.toString().getBytes(StandardCharsets.UTF_8)),
            decisionId,
            Map.of(
                "flag",
                flag,
                "innerFlag",
                innerFlag,
                "items",
                List.of("first", "second", "third")));

    assertThat(result.isLeft()).as("Camunda 8 DMN evaluation").isFalse();
    var value = result.toOption().get();
    if (expected == null) {
      assertThat(value).isInstanceOf(DmnEngine.NilResult.class);
      return;
    }
    assertThat(value).isInstanceOf(DmnEngine.Result.class);
    assertThat(((DmnEngine.Result) value).value()).isEqualTo(expected);
  }

  private static InputStream resource() {
    InputStream stream = ConditionalExpressionCamunda8Test.class.getResourceAsStream(FIXTURE);
    if (stream == null) {
      throw new UncheckedIOException(new IOException("missing fixture " + FIXTURE));
    }
    return stream;
  }
}
