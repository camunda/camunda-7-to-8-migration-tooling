/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.qa;

import static io.camunda.migration.diagram.converter.qa.MultipartDeployment.copyResource;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.migration.diagram.converter.qa.CliJar.Result;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Smoke tests that invoke the packaged CLI JAR via {@code java -jar}. */
class CliJarSmokeIT {

  @Test
  void shouldDeclareMainClassAndVersionInManifest() throws Exception {
    try (JarFile jar = new JarFile(CliJar.path().toFile())) {
      Attributes attributes = jar.getManifest().getMainAttributes();
      assertThat(attributes.getValue(Attributes.Name.MAIN_CLASS))
          .isEqualTo("io.camunda.migration.diagram.converter.cli.ConvertCommand");
      assertThat(attributes.getValue(Attributes.Name.IMPLEMENTATION_VERSION))
          .isEqualTo(CliJar.requiredProperty("cli.version"));
    }
  }

  @Test
  void shouldPrintVersion(@TempDir Path workDir) throws Exception {
    Result result = CliJar.run(workDir, "--version");

    assertThat(result.exitCode()).as(result.output()).isZero();
    assertThat(result.output().strip()).isEqualTo(CliJar.requiredProperty("cli.version"));
  }

  @Test
  void shouldListSubcommandsInHelp(@TempDir Path workDir) throws Exception {
    Result result = CliJar.run(workDir, "--help");

    assertThat(result.exitCode()).as(result.output()).isZero();
    assertThat(result.output()).contains("local", "engine");
  }

  @Test
  void shouldConvertLocalFileForGivenPlatformVersion(@TempDir Path workDir) throws Exception {
    Path bpmn = copyResource("service-task-process.bpmn", workDir);

    Result result =
        CliJar.run(workDir, "local", bpmn.toString(), "--platform-version", "8.9.0", "--json");

    assertThat(result.exitCode()).as(result.output()).isZero();
    String converted =
        Files.readString(
            workDir.resolve("converted-c8-service-task-process.bpmn"), StandardCharsets.UTF_8);
    assertThat(converted)
        .contains("modeler:executionPlatform=\"Camunda Cloud\"")
        .contains("modeler:executionPlatformVersion=\"8.9.0\"")
        .contains("<zeebe:taskDefinition type=\"chargeCard\"")
        .contains(">=amount &gt; 100<")
        .doesNotContain("camunda:delegateExpression");
    assertThat(workDir.resolve("analysis-results.json"))
        .content(StandardCharsets.UTF_8)
        .contains("\"elementId\":\"chargeCard\"");
  }

  @Test
  void shouldFailForInvalidPlatformVersion(@TempDir Path workDir) throws Exception {
    Path bpmn = copyResource("service-task-process.bpmn", workDir);

    Result result =
        CliJar.run(workDir, "local", bpmn.toString(), "--platform-version", "not-a-version");

    assertThat(result.exitCode()).as(result.output()).isEqualTo(1);
    assertThat(result.output()).contains("Not a valid Platform version: not-a-version");
    assertThat(workDir.resolve("converted-c8-service-task-process.bpmn")).doesNotExist();
  }

  @Test
  void shouldRejectUnknownOption(@TempDir Path workDir) throws Exception {
    Result result = CliJar.run(workDir, "local", "--unknown-option", "diagram.bpmn");

    assertThat(result.exitCode()).as(result.output()).isEqualTo(2);
    assertThat(result.output()).contains("Unknown option: '--unknown-option'");
  }
}
