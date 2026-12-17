/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.expression;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.camunda.bpm.dmn.engine.DmnEngine;
import org.camunda.bpm.dmn.engine.DmnEngineConfiguration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;

/** Pins the Camunda 7 results of the conditional expression fixture for the Camunda 8 oracle. */
class ConditionalExpressionCamunda7Test {
  private static final String FIXTURE = "/conditional-expressions/conditional-expressions.dmn";

  @ParameterizedTest(name = "{0}, flag={1}, innerFlag={2} -> {3}")
  @CsvFileSource(
      resources = "/conditional-expressions/camunda7-results.txt",
      delimiter = '|',
      ignoreLeadingAndTrailingWhitespace = true)
  void shouldPinCamunda7Result(
      String decisionId, boolean flag, boolean innerFlag, String expected) {
    DmnEngine camunda7 = DmnEngineConfiguration.createDefaultDmnEngineConfiguration().buildEngine();
    var decision = camunda7.parseDecision(decisionId, getClass().getResourceAsStream(FIXTURE));

    Object result =
        camunda7
            .evaluateDecision(decision, Map.of("flag", flag, "innerFlag", innerFlag))
            .getSingleResult()
            .getSingleEntry();

    assertThat(result).isEqualTo(expected);
  }
}
