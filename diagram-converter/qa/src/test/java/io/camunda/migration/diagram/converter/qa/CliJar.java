/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.qa;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Invokes the packaged CLI JAR in a separate JVM via {@code java -jar}. */
final class CliJar {
  private static final long TIMEOUT_MINUTES = 3;

  private CliJar() {}

  static Path path() {
    Path jar = Path.of(requiredProperty("cli.jar"));
    if (!Files.isRegularFile(jar)) {
      throw new IllegalStateException("CLI JAR not found at " + jar + ", run 'mvn verify'");
    }
    return jar;
  }

  static Result run(Path workingDirectory, String... args)
      throws IOException, InterruptedException {
    List<String> command = new ArrayList<>();
    command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
    command.add("-Dfile.encoding=UTF-8");
    command.add("-jar");
    command.add(path().toString());
    command.addAll(List.of(args));
    Path output = Files.createTempFile("cli-output", ".log");
    try {
      Process process =
          new ProcessBuilder(command)
              .directory(workingDirectory.toFile())
              .redirectErrorStream(true)
              .redirectOutput(output.toFile())
              .start();
      if (!process.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
        process.destroyForcibly();
        throw new IllegalStateException("CLI did not finish within " + TIMEOUT_MINUTES + " min");
      }
      return new Result(process.exitValue(), Files.readString(output, StandardCharsets.UTF_8));
    } finally {
      Files.deleteIfExists(output);
    }
  }

  static String requiredProperty(String name) {
    String value = System.getProperty(name);
    if (value == null || value.isBlank()) {
      throw new IllegalStateException(
          "System property '" + name + "' is not set, run the tests with 'mvn verify'");
    }
    return value;
  }

  record Result(int exitCode, String output) {}
}
