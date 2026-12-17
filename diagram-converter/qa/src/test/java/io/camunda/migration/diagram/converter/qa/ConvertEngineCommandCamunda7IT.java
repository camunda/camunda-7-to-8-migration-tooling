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
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Runs the CLI {@code engine} command ({@code ConvertEngineCommand}) against a Camunda 7 engine
 * running in a container and verifies the exported, converted models.
 */
@Testcontainers(disabledWithoutDocker = true)
class ConvertEngineCommandCamunda7IT {

  private static final String ENGINE_JAR = "/camunda7-engine.jar";

  @Container
  static final GenericContainer<?> CAMUNDA_7 =
      new GenericContainer<>(DockerImageName.parse(CliJar.requiredProperty("java.docker.image")))
          .withCopyFileToContainer(
              MountableFile.forHostPath(CliJar.requiredProperty("camunda7.engine.jar")), ENGINE_JAR)
          .withCommand("java", "-jar", ENGINE_JAR)
          .withExposedPorts(8080)
          .waitingFor(
              Wait.forHttp("/engine-rest/engine")
                  .forStatusCode(200)
                  .withStartupTimeout(Duration.ofMinutes(3)));

  @Test
  void shouldConvertProcessAndDecisionDeployedToCamunda7(@TempDir Path workDir) throws Exception {
    HttpResponse<String> deployment =
        new MultipartDeployment()
            .field("deployment-name", "diagram-converter-qa")
            .file("process", copyResource("service-task-process.bpmn", workDir))
            .file("decision", copyResource("decision.dmn", workDir))
            .post(URI.create(engineRestUrl() + "/deployment/create"));
    assertThat(deployment.statusCode()).as(deployment.body()).isEqualTo(200);
    Path targetDirectory = workDir.resolve("converted");

    Result result =
        CliJar.run(
            workDir, "engine", engineRestUrl(), "--target-directory", targetDirectory.toString());

    assertThat(result.exitCode()).as(result.output()).isZero();
    assertThat(targetDirectory.toFile().list())
        .containsExactlyInAnyOrder(
            "converted-c8-service-task-process.bpmn", "converted-c8-decision.dmn");
    assertThat(targetDirectory.resolve("converted-c8-service-task-process.bpmn"))
        .content(StandardCharsets.UTF_8)
        .contains("modeler:executionPlatform=\"Camunda Cloud\"")
        .contains("<zeebe:taskDefinition type=\"chargeCard\"")
        .contains(">=amount &gt; 100<")
        .doesNotContain("camunda:delegateExpression", "camunda:historyTimeToLive");
    assertThat(targetDirectory.resolve("converted-c8-decision.dmn"))
        .content(StandardCharsets.UTF_8)
        .contains("modeler:executionPlatform=\"Camunda Cloud\"")
        .contains("<decision id=\"riskDecision\"")
        .doesNotContain("camunda:historyTimeToLive");
  }

  private static String engineRestUrl() {
    return "http://" + CAMUNDA_7.getHost() + ":" + CAMUNDA_7.getMappedPort(8080) + "/engine-rest";
  }
}
