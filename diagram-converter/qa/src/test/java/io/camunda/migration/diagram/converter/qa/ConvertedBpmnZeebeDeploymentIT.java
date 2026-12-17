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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** Deploys a model converted by the CLI JAR to a Camunda 8 engine running in a container. */
@Testcontainers(disabledWithoutDocker = true)
class ConvertedBpmnZeebeDeploymentIT {

  private static final int REST_PORT = 8080;
  private static final int MANAGEMENT_PORT = 9600;
  private static final DockerImageName CAMUNDA_8_IMAGE =
      DockerImageName.parse(CliJar.requiredProperty("camunda8.docker.image"));

  @Container
  static final GenericContainer<?> CAMUNDA_8 =
      new GenericContainer<>(CAMUNDA_8_IMAGE)
          .withEnv("CAMUNDA_DATA_SECONDARYSTORAGE_TYPE", "rdbms")
          .withEnv(
              "CAMUNDA_DATA_SECONDARYSTORAGE_RDBMS_URL",
              "jdbc:h2:mem:camunda;DB_CLOSE_DELAY=-1;MODE=PostgreSQL")
          .withEnv("CAMUNDA_DATA_SECONDARYSTORAGE_RDBMS_USERNAME", "sa")
          .withEnv("CAMUNDA_DATA_SECONDARYSTORAGE_RDBMS_PASSWORD", "")
          .withEnv("CAMUNDA_SECURITY_AUTHENTICATION_UNPROTECTEDAPI", "true")
          .withEnv("CAMUNDA_SECURITY_AUTHORIZATIONS_ENABLED", "false")
          .withExposedPorts(REST_PORT, MANAGEMENT_PORT)
          .waitingFor(
              Wait.forHttp("/actuator/health/readiness")
                  .forPort(MANAGEMENT_PORT)
                  .forStatusCode(200)
                  .withStartupTimeout(Duration.ofMinutes(3)));

  @Test
  void shouldRejectUnconvertedCamunda7Model(@TempDir Path workDir) throws Exception {
    Path camunda7Bpmn = copyResource("service-task-process.bpmn", workDir);

    HttpResponse<String> deployment = deploy(camunda7Bpmn);

    assertThat(deployment.statusCode()).as(deployment.body()).isEqualTo(400);
    assertThat(deployment.body()).contains("zeebe:taskDefinition");
  }

  @Test
  void shouldDeployModelConvertedForDefaultPlatformVersion(@TempDir Path workDir) throws Exception {
    Path camunda7Bpmn = copyResource("service-task-process.bpmn", workDir);
    Result result = CliJar.run(workDir, "local", camunda7Bpmn.toString());
    assertThat(result.exitCode()).as(result.output()).isZero();
    Path convertedBpmn = workDir.resolve("converted-c8-service-task-process.bpmn");
    assertDefaultPlatformVersionMatchesImage(
        Files.readString(convertedBpmn, StandardCharsets.UTF_8));

    HttpResponse<String> deployment = deploy(convertedBpmn);

    assertThat(deployment.statusCode()).as(deployment.body()).isEqualTo(200);
    assertThat(deployment.body()).contains("\"processDefinitionId\":\"serviceTaskProcess\"");
  }

  private static void assertDefaultPlatformVersionMatchesImage(String convertedBpmn) {
    Matcher imageVersion =
        Pattern.compile("^(\\d+\\.\\d+)\\.").matcher(CAMUNDA_8_IMAGE.getVersionPart());
    if (!imageVersion.find()) {
      // e.g. a SNAPSHOT image selected via -Dcamunda8.docker.image
      return;
    }
    assertThat(convertedBpmn)
        .as(
            "The converter's default target version should match the Camunda 8 image %s;"
                + " update camunda8.docker.image in qa/pom.xml when the default changes",
            CAMUNDA_8_IMAGE)
        .contains("modeler:executionPlatformVersion=\"" + imageVersion.group(1) + ".");
  }

  private static HttpResponse<String> deploy(Path resource) throws Exception {
    return new MultipartDeployment()
        .file("resources", resource)
        .post(
            URI.create(
                "http://"
                    + CAMUNDA_8.getHost()
                    + ":"
                    + CAMUNDA_8.getMappedPort(REST_PORT)
                    + "/v2/deployments"));
  }
}
