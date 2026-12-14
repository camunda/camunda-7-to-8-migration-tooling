/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter;

import static org.assertj.core.api.Assertions.*;

import io.camunda.migration.diagram.converter.DiagramCheckResult.ElementCheckMessage;
import io.camunda.migration.diagram.converter.expression.ExpressionMappings;
import io.camunda.migration.diagram.converter.expression.ExpressionMappings.ExpressionLocation;
import io.camunda.migration.diagram.converter.expression.ExpressionMappings.ExpressionMapping;
import io.camunda.migration.diagram.converter.expression.ExpressionMappings.ExpressionMappingStatus;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.dmn.Dmn;
import org.camunda.bpm.model.dmn.DmnModelInstance;
import org.junit.jupiter.api.Test;

public class ExpressionMappingsTest {
  private static final DiagramConverter CONVERTER = DiagramConverterFactory.getInstance().get();

  private static final String PROCESS =
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
          xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
          xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
          id="definitions" targetNamespace="http://bpmn.io/schema/bpmn">
        <bpmn:process id="process" isExecutable="true">
          <bpmn:startEvent id="start" />
          <bpmn:exclusiveGateway id="gateway" />
          <bpmn:sequenceFlow id="toGateway" sourceRef="start" targetRef="gateway" />
          <bpmn:userTask id="approve" camunda:assignee="${owner}" />
          <bpmn:userTask id="review" camunda:assignee="${owner}" />
          <bpmn:userTask id="audit" camunda:assignee="${auditService.pick(owner)}" />
          <bpmn:userTask id="fixed" camunda:assignee="demo" />
          <bpmn:sequenceFlow id="high" sourceRef="gateway" targetRef="approve">
            <bpmn:conditionExpression xsi:type="bpmn:tFormalExpression">  ${amount &gt; 100} </bpmn:conditionExpression>
          </bpmn:sequenceFlow>
          <bpmn:sequenceFlow id="low" sourceRef="gateway" targetRef="review">
            <bpmn:conditionExpression xsi:type="bpmn:tFormalExpression">${amount &gt; 100}</bpmn:conditionExpression>
          </bpmn:sequenceFlow>
          <bpmn:sequenceFlow id="toAudit" sourceRef="gateway" targetRef="audit" />
          <bpmn:sequenceFlow id="toFixed" sourceRef="gateway" targetRef="fixed" />
        </bpmn:process>
      </bpmn:definitions>
      """;

  @Test
  void shouldExportEachExpressionOnceWithItsLocations() throws IOException {
    DiagramCheckResult result = check(Map.of());

    List<ExpressionMapping> mappings = ExpressionMappings.collect(List.of(result));

    assertThat(mappings)
        .extracting(ExpressionMapping::camunda7Expression)
        .containsExactly("${owner}", "${auditService.pick(owner)}", "${amount > 100}");
    assertThat(mappings.get(0).camunda8Expression()).isEqualTo("=owner");
    assertThat(mappings.get(0).status()).isEqualTo(ExpressionMappingStatus.TRANSFORMED);
    assertThat(mappings.get(0).locations())
        .containsExactly(
            new ExpressionLocation("process.bpmn", "approve", "Assignee"),
            new ExpressionLocation("process.bpmn", "review", "Assignee"));
    assertThat(mappings.get(1).camunda8Expression()).isNull();
    assertThat(mappings.get(1).status())
        .isEqualTo(ExpressionMappingStatus.MANUAL_TRANSLATION_REQUIRED);
    assertThat(mappings.get(2).locations())
        .extracting(ExpressionLocation::elementId)
        .containsExactly("high", "low");
  }

  @Test
  void shouldReplaceMappedExpressionsOnConversion() {
    BpmnModelInstance model = model();
    DiagramCheckResult result =
        CONVERTER.check(
            "process.bpmn",
            model,
            properties(
                Map.of(
                    "${auditService.pick(owner)}", "=auditors[1]",
                    "${amount > 100}", "=amount > 1000")));

    String xml = Bpmn.convertToString(model);
    assertThat(xml)
        .contains("assignee=\"=auditors[1]\"")
        .contains("assignee=\"=owner\"")
        .doesNotContain("assignee=\"${auditService.pick(owner)}\"")
        .contains(">=amount &gt; 1000<")
        .doesNotContain("=amount &gt; 100<");
    assertThat(result.getResult("audit").getMessages())
        .extracting(ElementCheckMessage::getId)
        .contains("expression-mapped")
        .doesNotContain("expression-method-not-possible");
    assertThat(result.getResult("audit").getMessages())
        .filteredOn(message -> message.getId().equals("expression-mapped"))
        .singleElement()
        .satisfies(message ->
            assertThat(message.getMessage())
                .isEqualTo(
                    "Assignee: Expression '${auditService.pick(owner)}' was replaced with"
                        + " '=auditors[1]' from the provided expression mappings."));
    assertThat(ExpressionMappings.collect(List.of(result)))
        .filteredOn(mapping -> mapping.status() == ExpressionMappingStatus.MAPPED)
        .extracting(ExpressionMapping::camunda8Expression)
        .containsExactly("=auditors[1]", "=amount > 1000");
  }

  @Test
  void shouldRoundTripExportedExpressionsAsMappings() throws IOException {
    StringWriter writer = new StringWriter();
    CONVERTER.writeExpressionsFile(List.of(check(Map.of())), writer);

    Map<String, String> mappings = ExpressionMappings.read(new StringReader(writer.toString()));

    // expressions without a Camunda 8 counterpart keep the automatic handling
    assertThat(mappings)
        .containsExactly(
            Map.entry("${owner}", "=owner"), Map.entry("${amount > 100}", "=amount > 100"));
  }

  @Test
  void shouldReadMappingsFromJsonObject() throws IOException {
    Map<String, String> mappings =
        ExpressionMappings.read(
            new StringReader(
                """
                {" ${a} ": "=a", "${b}": "", "${c}": null}
                """));

    assertThat(mappings).containsExactly(Map.entry("${a}", "=a"));
  }

  @Test
  void shouldRejectInvalidMappings() {
    assertThatThrownBy(() -> ExpressionMappings.read(new StringReader("not json")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> ExpressionMappings.read(new StringReader("\"${a}\"")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> ExpressionMappings.read(new StringReader("[{\"camunda8Expression\": \"=a\"}]")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("camunda7Expression");
    assertThatThrownBy(() ->
            ExpressionMappings.read(
                new StringReader(
                    """
                    [{"camunda7Expression": "${a}", "camunda8Expression": "=a"},
                     {"camunda7Expression": "${a} ", "camunda8Expression": "=b"}]
                    """)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Conflicting");
  }

  @Test
  void shouldApplyMappingsToDmnWithoutLeadingEquals() {
    DmnModelInstance dmn =
        Dmn.readModelFromStream(getClass().getClassLoader().getResourceAsStream("first.dmn"));

    CONVERTER.convert(dmn, properties(Map.of("${blablabla}", "=bla.bla > 1")));

    StringWriter writer = new StringWriter();
    CONVERTER.printXml(dmn.getDocument(), true, writer);
    String xml = writer.toString();
    assertThat(xml).contains("<text>bla.bla &gt; 1</text>").doesNotContain("${blablabla}</text>");
  }

  private static DiagramCheckResult check(Map<String, String> mappings) {
    return CONVERTER.check("process.bpmn", model(), properties(mappings));
  }

  private static ConverterProperties properties(Map<String, String> mappings) {
    DefaultConverterProperties properties = new DefaultConverterProperties();
    properties.setExpressionMappings(mappings);
    return ConverterPropertiesFactory.getInstance().merge(properties);
  }

  private static BpmnModelInstance model() {
    return Bpmn.readModelFromStream(
        new ByteArrayInputStream(PROCESS.getBytes(StandardCharsets.UTF_8)));
  }
}
