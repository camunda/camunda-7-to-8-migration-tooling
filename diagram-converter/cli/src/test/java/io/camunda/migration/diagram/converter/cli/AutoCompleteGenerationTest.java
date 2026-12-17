/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class AutoCompleteGenerationTest {

  private static final String COMPLETION_SCRIPT =
      "camunda-7-to-8-diagram-converter-cli_completion.sh";

  @Test
  void shouldGenerateScriptForCommandHierarchy() throws IOException {
    try (InputStream scriptStream =
        getClass().getClassLoader().getResourceAsStream(COMPLETION_SCRIPT)) {
      assertThat(scriptStream).as("generated completion script").isNotNull();
      String script = new String(scriptStream.readAllBytes(), StandardCharsets.UTF_8);

      assertThat(script)
          .contains("local cmds0=(local)", "local cmds1=(engine)", "'--platform-version'");
    }
  }
}
