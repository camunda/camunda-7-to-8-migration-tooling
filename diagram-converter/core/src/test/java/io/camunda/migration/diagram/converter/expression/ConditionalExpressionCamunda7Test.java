/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.expression;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import org.camunda.bpm.dmn.engine.DmnDecision;
import org.camunda.bpm.dmn.engine.DmnEngine;
import org.camunda.bpm.dmn.engine.DmnEngineConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;

/** Pins the JUEL results for conditional expression cases using the Camunda 7 DMN engine. */
class ConditionalExpressionCamunda7Test {
  private static final String FIXTURE = "/conditional-expressions/conditional-expressions.dmn";
  private static DmnEngine camunda7;

  @BeforeAll
  static void buildEngine() {
    camunda7 = DmnEngineConfiguration.createDefaultDmnEngineConfiguration().buildEngine();
  }

  @ParameterizedTest(name = "{0}, flag={1}, innerFlag={2} -> {3}")
  @CsvFileSource(
      resources = "/conditional-expressions/camunda7-results.txt",
      delimiter = '|',
      ignoreLeadingAndTrailingWhitespace = true)
  void shouldPinCamunda7Result(
      String decisionId, boolean flag, boolean innerFlag, String expected) {
    DmnDecision decision = camunda7.parseDecision(decisionId, resource());
    Map<String, Object> variables =
        Map.of(
            "flag",
            flag,
            "innerFlag",
            innerFlag,
            "items",
            List.of("first", "second", "third"));

    assertThat(
            (Object)
                camunda7
                    .evaluateDecision(decision, variables)
                    .getSingleResult()
                    .getSingleEntry())
        .isEqualTo(expected);
  }

  private static InputStream resource() {
    InputStream stream = ConditionalExpressionCamunda7Test.class.getResourceAsStream(FIXTURE);
    if (stream == null) {
      throw new UncheckedIOException(new IOException("missing fixture " + FIXTURE));
    }
    return stream;
  }
}
