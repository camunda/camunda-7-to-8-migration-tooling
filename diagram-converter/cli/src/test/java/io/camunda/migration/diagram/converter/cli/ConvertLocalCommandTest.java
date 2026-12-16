/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.cli;

import static java.nio.file.StandardCopyOption.*;
import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.*;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import picocli.CommandLine;

public class ConvertLocalCommandTest {
  private void setupDir(String filename, File tempDir) {
    try (InputStream in = getClass().getClassLoader().getResourceAsStream(filename)) {
      Files.copy(
          Objects.requireNonNull(in), new File(tempDir, filename).toPath(), REPLACE_EXISTING);
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }

  @Test
  public void shouldConvert(@TempDir File tempDir) {
    setupDir("c7.bpmn", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    Integer call = command.call();
    assertEquals(0, call);
  }

  @Test
  void shouldExportExpressionsAndApplyExpressionMappings(@TempDir File tempDir) throws IOException {
    setupDir("expressions.bpmn", tempDir);
    ConvertLocalCommand exportCommand = new ConvertLocalCommand();
    exportCommand.file = tempDir;
    exportCommand.check = true;
    exportCommand.expressions = true;
    assertThat(exportCommand.call()).isZero();

    File expressionsFile = new File(tempDir, "expressions.json");
    JsonNode exported = new ObjectMapper().readTree(expressionsFile);
    assertThat(exported).hasSize(2);
    assertThat(exported.get(0).get("camunda7Expression").asText()).isEqualTo("${owner}");
    assertThat(exported.get(0).get("camunda8Expression").asText()).isEqualTo("=owner");
    assertThat(exported.get(1).get("camunda7Expression").asText())
        .isEqualTo("${groupService.groupsOf(owner)}");
    assertThat(exported.get(1).get("camunda8Expression").isNull()).isTrue();

    ((ObjectNode) exported.get(1)).put("camunda8Expression", "=groupsByOwner[owner]");
    File mappingsFile = new File(tempDir, "mappings.json");
    new ObjectMapper().writeValue(mappingsFile, exported);

    ConvertLocalCommand convertCommand = new ConvertLocalCommand();
    convertCommand.file = new File(tempDir, "expressions.bpmn");
    convertCommand.expressionMappingsFile = mappingsFile;
    assertThat(convertCommand.call()).isZero();

    String converted =
        Files.readString(new File(tempDir, "converted-c8-expressions.bpmn").toPath());
    assertThat(converted)
        .contains("candidateGroups=\"=groupsByOwner[owner]\"")
        .contains("assignee=\"=owner\"");
  }

  @Test
  void shouldFailOnInvalidExpressionMappings(@TempDir File tempDir) throws IOException {
    setupDir("expressions.bpmn", tempDir);
    File mappingsFile = new File(tempDir, "mappings.json");
    Files.writeString(mappingsFile.toPath(), "[{\"camunda8Expression\": \"=a\"}]");
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = new File(tempDir, "expressions.bpmn");
    command.expressionMappingsFile = mappingsFile;

    assertThat(command.call()).isEqualTo(1);
    assertThat(new File(tempDir, "converted-c8-expressions.bpmn")).doesNotExist();
  }

  @Test
  void shouldNotOverwriteExistingOutputWithoutOverride(@TempDir File tempDir) throws IOException {
    setupDir("c7.bpmn", tempDir);
    File input = new File(tempDir, "c7.bpmn");
    File output = new File(tempDir, "converted-c8-c7.bpmn");

    ConvertLocalCommand firstCommand = new ConvertLocalCommand();
    firstCommand.file = input;
    assertThat(firstCommand.call()).isZero();

    Files.writeString(output.toPath(), "existing output");

    ConvertLocalCommand secondCommand = new ConvertLocalCommand();
    secondCommand.file = input;
    assertThat(secondCommand.call()).isEqualTo(1);
    assertThat(Files.readString(output.toPath())).isEqualTo("existing output");
    assertThat(new File(tempDir, "converted-c8-c7 (1).bpmn")).doesNotExist();

    ConvertLocalCommand overrideCommand = new ConvertLocalCommand();
    overrideCommand.file = input;
    overrideCommand.override = true;
    assertThat(overrideCommand.call()).isZero();
    assertThat(Files.readString(output.toPath())).isNotEqualTo("existing output");
  }

  @Test
  public void shouldConvertDmn(@TempDir File tempDir) {
    setupDir("first.dmn", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    Integer call = command.call();
    assertEquals(0, call);
    assertThat(tempDir.listFiles()).hasSize(2);
    assertThat(tempDir.listFiles())
        .satisfiesExactly(
            f -> f.getName().equals("first.dmn"),
            f -> f.getName().equals("converted-c8-first.dmn"));
  }

  @Test
  public void shouldConvertLegacy(@TempDir File tempDir) {
    setupDir("c7.bpmn20.xml", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    Integer call = command.call();
    assertEquals(0, call);
  }

  @Test
  public void shouldNotConvert(@TempDir File tempDir) {
    setupDir("c8.bpmn", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    Integer call = command.call();
    assertEquals(1, call);
    assertThat(tempDir.listFiles()).extracting(File::getName).containsExactly("c8.bpmn");
  }

  @Test
  void shouldCreateCsv(@TempDir File tempDir) {
    setupDir("c7.bpmn", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.csv = true;
    command.file = tempDir;
    Integer call = command.call();
    assertEquals(0, call);
    assertThat(tempDir.listFiles())
        .hasSize(3)
        .anyMatch(file -> file.getName().equals("c7.bpmn"))
        .anyMatch(file -> file.getName().equals("converted-c8-c7.bpmn"))
        .anyMatch(file -> file.getName().equals("analysis-results.csv"));
  }

  @Test
  void shouldNotCreateCsv(@TempDir File tempDir) {
    setupDir("c7.bpmn", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    Integer call = command.call();
    assertEquals(0, call);
    assertThat(tempDir.listFiles())
        .hasSize(2)
        .anyMatch(file -> file.getName().equals("c7.bpmn"))
        .anyMatch(file -> file.getName().equals("converted-c8-c7.bpmn"));
  }

  @Test
  void shouldCreateJson(@TempDir File tempDir) throws IOException {
    setupDir("c7.bpmn", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.json = true;
    command.file = tempDir;
    Integer call = command.call();
    assertEquals(0, call);
    assertThat(tempDir.listFiles())
        .hasSize(3)
        .anyMatch(file -> file.getName().equals("c7.bpmn"))
        .anyMatch(file -> file.getName().equals("converted-c8-c7.bpmn"))
        .anyMatch(file -> file.getName().equals("analysis-results.json"));
    File jsonFile = new File(tempDir, "analysis-results.json");
    assertThat(new ObjectMapper().readTree(jsonFile).isArray()).isTrue();
  }

  @Test
  void shouldNotCreateJson(@TempDir File tempDir) {
    setupDir("c7.bpmn", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    Integer call = command.call();
    assertEquals(0, call);
    assertThat(tempDir.listFiles())
        .noneMatch(file -> file.getName().equals("analysis-results.json"));
  }

  @Test
  void shouldHandleNullExceptionMessagesInCreateMessage() {
    ConvertLocalCommand command = new ConvertLocalCommand();

    // unchecked exceptions like NPE carry a null message; error handling must not crash on them
    assertThat(command.createMessage(new NullPointerException()))
        .isEqualTo(NullPointerException.class.getName());
    assertThat(
            command.createMessage(
                new RuntimeException("outer", new IllegalArgumentException((String) null))))
        .isEqualTo("outer,\ncaused by: " + IllegalArgumentException.class.getName());
  }

  @Test
  void shouldConvertFormFileInDirectory(@TempDir File tempDir) throws IOException {
    setupDir("simple.form", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    Integer call = command.call();
    assertEquals(0, call);
    assertThat(tempDir.listFiles())
        .hasSize(2)
        .anyMatch(file -> file.getName().equals("simple.form"))
        .anyMatch(file -> file.getName().equals("converted-c8-simple.form"));

    ObjectMapper objectMapper = new ObjectMapper();
    JsonNode source = objectMapper.readTree(new File(tempDir, "simple.form"));
    JsonNode converted = objectMapper.readTree(new File(tempDir, "converted-c8-simple.form"));
    assertThat(converted.get("executionPlatform").asText()).isEqualTo("Camunda Cloud");
    assertThat(converted.get("executionPlatformVersion").asText()).isEqualTo("8.10.0");
    ((ObjectNode) source).remove(List.of("executionPlatform", "executionPlatformVersion"));
    ((ObjectNode) converted).remove(List.of("executionPlatform", "executionPlatformVersion"));
    assertThat(converted)
        .as("Only the platform metadata may change during form conversion")
        .isEqualTo(source);
  }

  @Test
  void shouldConvertSingleFormFile(@TempDir File tempDir) throws IOException {
    setupDir("simple.form", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = new File(tempDir, "simple.form");
    Integer call = command.call();
    assertEquals(0, call);
    assertThat(tempDir.listFiles())
        .hasSize(2)
        .anyMatch(file -> file.getName().equals("simple.form"))
        .anyMatch(file -> file.getName().equals("converted-c8-simple.form"));
    assertThat(Files.readString(new File(tempDir, "converted-c8-simple.form").toPath()))
        .contains("\"Camunda Cloud\"")
        .contains("\"8.10.0\"");
  }

  @ParameterizedTest
  @ValueSource(strings = {"8.8", "8.9", "8.10", "8.11"})
  void shouldAcceptSupportedPlatformVersions(String platformVersion, @TempDir File tempDir)
      throws IOException {
    setupDir("simple.form", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = new File(tempDir, "simple.form");
    command.platformVersion = platformVersion;

    assertThat(command.call()).isZero();

    JsonNode converted = new ObjectMapper().readTree(new File(tempDir, "converted-c8-simple.form"));
    assertThat(converted.get("executionPlatformVersion").asText())
        .isEqualTo(platformVersion + ".0");
  }

  @Test
  void shouldApplyPlatformVersionToBpmnConversion(@TempDir File tempDir) throws IOException {
    String bpmn =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
            xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
            xmlns:zeebe="http://camunda.org/schema/zeebe/1.0"
            targetNamespace="http://camunda.org/schema/1.0/bpmn">
          <bpmn:process id="process" isExecutable="true">
            <bpmn:serviceTask id="priorityTask" camunda:jobPriority="90" />
          </bpmn:process>
        </bpmn:definitions>
        """;
    File olderTargetInput = new File(tempDir, "priority-before-8.10.bpmn");
    File currentTargetInput = new File(tempDir, "priority-from-8.10.bpmn");
    Files.writeString(olderTargetInput.toPath(), bpmn);
    Files.writeString(currentTargetInput.toPath(), bpmn);

    assertThat(
            new CommandLine(new ConvertLocalCommand())
                .execute("--platform-version", "8.9", olderTargetInput.getAbsolutePath()))
        .isZero();
    assertThat(
            new CommandLine(new ConvertLocalCommand())
                .execute("--platform-version", "8.10", currentTargetInput.getAbsolutePath()))
        .isZero();

    String olderTargetOutput =
        Files.readString(new File(tempDir, "converted-c8-priority-before-8.10.bpmn").toPath());
    String currentTargetOutput =
        Files.readString(new File(tempDir, "converted-c8-priority-from-8.10.bpmn").toPath());
    assertThat(olderTargetOutput).doesNotContain("jobPriorityDefinition");
    assertThat(currentTargetOutput).contains("jobPriorityDefinition").contains("priority=\"90\"");
  }

  @Test
  void shouldTransformSafeFormExpressionsAndReportUnsafeOnes(@TempDir File tempDir)
      throws IOException {
    File input = new File(tempDir, "expressions.form");
    Files.writeString(
        input.toPath(),
        """
        {
          "executionPlatform": "Camunda Platform",
          "executionPlatformVersion": "7.23.0",
          "id": "expressionForm",
          "components": [
            {
              "label": "${customerName}",
              "type": "textfield",
              "key": "customerName",
              "defaultValue": "${customerService.lookup()}"
            }
          ],
          "type": "default",
          "schemaVersion": 18
        }
        """);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = input;
    command.json = true;

    assertThat(command.call()).isZero();

    JsonNode converted =
        new ObjectMapper().readTree(new File(tempDir, "converted-c8-expressions.form"));
    assertThat(converted.path("components").path(0).path("label").asText())
        .isEqualTo("= customerName");
    assertThat(converted.path("components").path(0).path("defaultValue").asText())
        .isEqualTo("${customerService.lookup()}");
    assertThat(Files.readString(new File(tempDir, "analysis-results.json").toPath()))
        .contains("\"messageId\":\"expression\"")
        .contains("Please review transformed expression")
        .contains("${customerName}")
        .contains("= customerName")
        .contains("\"messageId\":\"form-juel-expression\"")
        .contains("${customerService.lookup()}");
  }

  @Test
  void shouldConvertMixedFilesIncludingForm(@TempDir File tempDir) {
    setupDir("c7.bpmn", tempDir);
    setupDir("simple.form", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    Integer call = command.call();
    assertEquals(0, call);
    assertThat(tempDir.listFiles())
        .hasSize(4)
        .anyMatch(file -> file.getName().equals("c7.bpmn"))
        .anyMatch(file -> file.getName().equals("converted-c8-c7.bpmn"))
        .anyMatch(file -> file.getName().equals("simple.form"))
        .anyMatch(file -> file.getName().equals("converted-c8-simple.form"));
  }

  @Test
  void shouldConvertMultipleFormFiles(@TempDir File tempDir) throws IOException {
    setupDir("simple.form", tempDir);
    Files.copy(
        new File(tempDir, "simple.form").toPath(),
        new File(tempDir, "another.form").toPath(),
        REPLACE_EXISTING);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    Integer call = command.call();
    assertEquals(0, call);
    assertThat(tempDir.listFiles())
        .hasSize(4)
        .anyMatch(file -> file.getName().equals("converted-c8-simple.form"))
        .anyMatch(file -> file.getName().equals("converted-c8-another.form"));
  }

  @Test
  void shouldSkipFormFileConversionInCheckMode(@TempDir File tempDir) {
    setupDir("simple.form", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    command.check = true;
    Integer call = command.call();
    assertEquals(0, call);
    assertThat(tempDir.listFiles())
        .hasSize(1)
        .anyMatch(file -> file.getName().equals("simple.form"));
  }

  @Test
  void shouldIncludeFormFindingsInCsvReport(@TempDir File tempDir) throws IOException {
    setupDir("simple.form", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    command.check = true;
    command.csv = true;
    Integer call = command.call();
    assertEquals(0, call);
    File csvFile = new File(tempDir, "analysis-results.csv");
    assertThat(csvFile).exists();
    String csv = Files.readString(csvFile.toPath());
    assertThat(csv).contains("simple.form").contains("form-schema-version-outdated");
  }

  @Test
  void shouldIncludeFormFindingsInJsonReportForMultipleForms(@TempDir File tempDir)
      throws IOException {
    setupDir("simple.form", tempDir);
    File nestedDir = new File(tempDir, "nested");
    assertThat(nestedDir.mkdirs()).isTrue();
    Files.copy(
        new File(tempDir, "simple.form").toPath(),
        new File(nestedDir, "nested.form").toPath(),
        REPLACE_EXISTING);

    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    command.check = true;
    command.json = true;
    Integer call = command.call();
    assertEquals(0, call);
    File jsonFile = new File(tempDir, "analysis-results.json");
    assertThat(jsonFile).exists();
    String json = Files.readString(jsonFile.toPath());
    assertThat(json)
        .contains("simple.form")
        .contains("nested.form")
        .contains("form-schema-version-outdated");
  }

  @Test
  void shouldProcessNestedFormFilesByDefault(@TempDir File tempDir) throws IOException {
    setupDir("simple.form", tempDir);
    File nestedDir = new File(tempDir, "nested");
    assertThat(nestedDir.mkdirs()).isTrue();
    Files.copy(
        new File(tempDir, "simple.form").toPath(),
        new File(nestedDir, "nested.form").toPath(),
        REPLACE_EXISTING);

    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;

    Integer call = command.call();

    assertEquals(0, call);
    assertThat(new File(tempDir, "converted-c8-simple.form")).exists();
    assertThat(new File(nestedDir, "converted-c8-nested.form")).exists();
  }

  @Test
  void shouldSkipNestedFormFilesWhenNotRecursive(@TempDir File tempDir) throws IOException {
    setupDir("simple.form", tempDir);
    File nestedDir = new File(tempDir, "nested");
    assertThat(nestedDir.mkdirs()).isTrue();
    Files.copy(
        new File(tempDir, "simple.form").toPath(),
        new File(nestedDir, "nested.form").toPath(),
        REPLACE_EXISTING);

    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    command.notRecursive = true;

    Integer call = command.call();

    assertEquals(0, call);
    assertThat(new File(tempDir, "converted-c8-simple.form")).exists();
    assertThat(new File(nestedDir, "converted-c8-nested.form")).doesNotExist();
  }

  @Test
  void shouldNotOverwriteExistingConvertedFormWithoutOverride(@TempDir File tempDir)
      throws IOException {
    setupDir("simple.form", tempDir);
    File input = new File(tempDir, "simple.form");
    File output = new File(tempDir, "converted-c8-simple.form");

    ConvertLocalCommand firstCommand = new ConvertLocalCommand();
    firstCommand.file = input;
    assertThat(firstCommand.call()).isZero();

    Files.writeString(output.toPath(), "existing output");

    ConvertLocalCommand secondCommand = new ConvertLocalCommand();
    secondCommand.file = input;
    assertThat(secondCommand.call()).isEqualTo(1);
    assertThat(Files.readString(output.toPath())).isEqualTo("existing output");

    ConvertLocalCommand overrideCommand = new ConvertLocalCommand();
    overrideCommand.file = input;
    overrideCommand.override = true;
    assertThat(overrideCommand.call()).isZero();
    assertThat(Files.readString(output.toPath())).isNotEqualTo("existing output");
  }

  @Test
  void shouldReturnErrorCodeForInvalidFormJson(@TempDir File tempDir) throws IOException {
    File invalidForm = new File(tempDir, "invalid.form");
    Files.writeString(invalidForm.toPath(), "this is not json");

    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = invalidForm;

    assertThat(command.call()).isEqualTo(1);
    assertThat(new File(tempDir, "converted-c8-invalid.form")).doesNotExist();
  }

  @Test
  void shouldNotCreateConvertedDiagrams(@TempDir File tempDir) {
    setupDir("c7.bpmn", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    command.check = true;
    Integer call = command.call();
    assertEquals(0, call);
    assertThat(tempDir.listFiles()).hasSize(1).anyMatch(file -> file.getName().equals("c7.bpmn"));
  }

  @Test
  void shouldReturnErrorCodeForAlreadyCamunda8Dmn(@TempDir File tempDir) {
    setupDir("c8.dmn", tempDir);
    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    Integer call = command.call();
    assertEquals(1, call);
    assertThat(tempDir.listFiles()).extracting(File::getName).containsExactly("c8.dmn");
  }

  @Test
  void shouldIncludeFilenameInErrorForAlreadyCamunda8Dmn(@TempDir File tempDir) {
    setupDir("c8.dmn", tempDir);
    String expectedPath = "c8.dmn";
    Logger cliLogger = (Logger) LoggerFactory.getLogger("cli");
    ListAppender<ILoggingEvent> listAppender = new ListAppender<>();
    listAppender.start();
    cliLogger.addAppender(listAppender);
    try {
      ConvertLocalCommand command = new ConvertLocalCommand();
      command.file = tempDir;
      Integer call = command.call();
      assertEquals(1, call);
      assertThat(listAppender.list)
          .anyMatch(event ->
              event.getFormattedMessage().contains(expectedPath)
                  && event.getFormattedMessage().contains("Problem while converting"));
    } finally {
      cliLogger.detachAppender(listAppender);
      listAppender.stop();
    }
  }

  @Test
  void shouldIncludeFilenameInErrorForAlreadyCamunda8Bpmn(@TempDir File tempDir) {
    setupDir("c8.bpmn", tempDir);
    String expectedPath = "c8.bpmn";
    Logger cliLogger = (Logger) LoggerFactory.getLogger("cli");
    ListAppender<ILoggingEvent> listAppender = new ListAppender<>();
    listAppender.start();
    cliLogger.addAppender(listAppender);
    try {
      ConvertLocalCommand command = new ConvertLocalCommand();
      command.file = tempDir;
      Integer call = command.call();
      assertEquals(1, call);
      assertThat(listAppender.list)
          .anyMatch(event ->
              event.getFormattedMessage().contains(expectedPath)
                  && event.getFormattedMessage().contains("Problem while converting"));
    } finally {
      cliLogger.detachAppender(listAppender);
      listAppender.stop();
    }
  }

  @Test
  void shouldSkipNestedDirectoriesWhenNotRecursive(@TempDir File tempDir) throws IOException {
    setupDir("c7.bpmn", tempDir);
    File nestedDir = new File(tempDir, "nested");
    assertThat(nestedDir.mkdirs()).isTrue();
    Path nestedSource = new File(tempDir, "c7.bpmn").toPath();
    Path nestedTarget = new File(nestedDir, "nested.bpmn").toPath();
    Files.copy(nestedSource, nestedTarget, REPLACE_EXISTING);

    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;
    command.notRecursive = true;

    Integer call = command.call();

    assertEquals(0, call);
    assertThat(new File(tempDir, "converted-c8-c7.bpmn")).exists();
    assertThat(new File(nestedDir, "converted-c8-nested.bpmn")).doesNotExist();
  }

  @Test
  void shouldProcessNestedDirectoriesByDefault(@TempDir File tempDir) throws IOException {
    setupDir("c7.bpmn", tempDir);
    File nestedDir = new File(tempDir, "nested");
    assertThat(nestedDir.mkdirs()).isTrue();
    Path nestedSource = new File(tempDir, "c7.bpmn").toPath();
    Path nestedTarget = new File(nestedDir, "nested.bpmn").toPath();
    Files.copy(nestedSource, nestedTarget, REPLACE_EXISTING);

    ConvertLocalCommand command = new ConvertLocalCommand();
    command.file = tempDir;

    Integer call = command.call();

    assertEquals(0, call);
    assertThat(new File(tempDir, "converted-c8-c7.bpmn")).exists();
    assertThat(new File(nestedDir, "converted-c8-nested.bpmn")).exists();
  }
}
