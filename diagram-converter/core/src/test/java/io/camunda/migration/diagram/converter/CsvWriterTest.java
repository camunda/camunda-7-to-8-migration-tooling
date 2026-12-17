/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter;

import static org.assertj.core.api.Assertions.*;

import com.opencsv.CSVParserBuilder;
import com.opencsv.CSVReader;
import com.opencsv.CSVReaderBuilder;
import com.opencsv.exceptions.CsvException;
import io.camunda.migration.diagram.converter.DiagramCheckResult.ElementCheckMessage;
import io.camunda.migration.diagram.converter.DiagramCheckResult.ElementCheckResult;
import io.camunda.migration.diagram.converter.DiagramCheckResult.Severity;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

public class CsvWriterTest {
  private static final String FILENAME = "mock-process.bpmn";
  private static final String LINK = "https://www.example.com";
  private static final String MESSAGE_ID = "test-message";
  private static final String MESSAGE = "Test message";
  private static final String ELEMENT_ID = "abc.123";
  private static final String ELEMENT_NAME = "Example;Name";
  private static final String ELEMENT_TYPE = "userTask";
  private static final Severity SEVERITY = Severity.TASK;
  private static final DiagramConverter SERVICE = DiagramConverterFactory.getInstance().get();

  @Test
  public void shouldCreateValidCsv() {
    StringWriter writer = new StringWriter();
    List<DiagramCheckResult> results = mockResults();
    SERVICE.writeCsvFile(results, writer);

    List<String[]> lines = readCsv(writer);
    assertThat(lines).hasSize(2);
    assertThat(lines.get(0))
        .containsExactly(
            "filename",
            "elementName",
            "elementId",
            "elementType",
            "severity",
            "messageId",
            "message",
            "plannedTargetVersion",
            "link");
    assertThat(lines.get(1))
        .containsExactly(
            FILENAME,
            ELEMENT_NAME,
            ELEMENT_ID,
            ELEMENT_TYPE,
            SEVERITY.name(),
            MESSAGE_ID,
            MESSAGE,
            "",
            LINK);
  }

  @Test
  public void shouldPreventFormulaInjectionInEveryCsvValue() {
    DiagramCheckResult result = mockDiagramResult();
    result.setFilename("=filename");
    ElementCheckResult element = result.getResults().getFirst();
    element.setElementName(" +elementName");
    element.setElementId("\t-elementId");
    element.setElementType("\u0000@elementType");
    ElementCheckMessage message = element.getMessages().getFirst();
    message.setId("\n=messageId");
    message.setMessage("\n+message");
    message.setPlannedTargetVersion("\t=plannedTargetVersion");
    message.setLink("  =link");

    StringWriter writer = new StringWriter();
    SERVICE.writeCsvFile(List.of(result), writer);

    List<String[]> lines = readCsv(writer);
    assertThat(lines).hasSize(2);
    assertThat(lines.get(1))
        .containsExactly(
            "'=filename",
            "' +elementName",
            "'\t-elementId",
            "'\u0000@elementType",
            SEVERITY.name(),
            "'\n=messageId",
            "'\n+message",
            "'\t=plannedTargetVersion",
            "'  =link");
  }

  private List<String[]> readCsv(StringWriter writer) {
    StringReader reader = new StringReader(writer.toString());
    try (CSVReader csvReader =
        new CSVReaderBuilder(reader)
            .withCSVParser(new CSVParserBuilder().withSeparator(';').build())
            .build()) {
      return csvReader.readAll();
    } catch (IOException | CsvException e) {
      throw new RuntimeException(e);
    }
  }

  private List<DiagramCheckResult> mockResults() {
    List<DiagramCheckResult> results = new ArrayList<>();
    results.add(mockDiagramResult());
    return results;
  }

  private DiagramCheckResult mockDiagramResult() {
    DiagramCheckResult result = new DiagramCheckResult();
    result.setFilename(FILENAME);
    result.getResults().add(mockElementResult());
    return result;
  }

  private ElementCheckResult mockElementResult() {
    ElementCheckResult result = new ElementCheckResult();
    result.setElementId(ELEMENT_ID);
    result.setElementName(ELEMENT_NAME);
    result.setElementType(ELEMENT_TYPE);
    result.getMessages().add(mockMessage());
    return result;
  }

  private ElementCheckMessage mockMessage() {
    ElementCheckMessage message = new ElementCheckMessage();
    message.setSeverity(SEVERITY);
    message.setMessage(MESSAGE);
    message.setLink(LINK);
    message.setId(MESSAGE_ID);
    return message;
  }
}
