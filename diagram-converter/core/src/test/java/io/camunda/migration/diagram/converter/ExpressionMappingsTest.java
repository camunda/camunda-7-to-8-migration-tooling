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
import io.camunda.migration.diagram.converter.DiagramCheckResult.ElementCheckResult;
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

  private static final String OWNER_DRD =
      """
      <decision id="Owner" name="Owner">
        <decisionTable id="table" hitPolicy="FIRST">
          <input id="input"><inputExpression id="expression" typeRef="string"><text>${owner}</text></inputExpression></input>
          <output id="output" name="approved" typeRef="boolean"/>
          <rule id="rule"><inputEntry id="entry"><text>-</text></inputEntry><outputEntry id="out"><text>true</text></outputEntry></rule>
        </decisionTable>
      </decision>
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
  void shouldRequireManualTranslationForExpressionsWithUnsupportedSyntax() {
    String process = PROCESS.replace("${owner}", "${a} - ${b}");
    BpmnModelInstance model =
        Bpmn.readModelFromStream(
            new ByteArrayInputStream(process.getBytes(StandardCharsets.UTF_8)));
    DiagramCheckResult result = CONVERTER.check("process.bpmn", model, properties(Map.of()));

    assertThat(ExpressionMappings.collect(List.of(result)))
        .filteredOn(mapping -> mapping.camunda7Expression().equals("${a} - ${b}"))
        .singleElement()
        .satisfies(mapping -> {
          assertThat(mapping.camunda8Expression()).isNull();
          assertThat(mapping.status())
              .isEqualTo(ExpressionMappingStatus.MANUAL_TRANSLATION_REQUIRED);
        });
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

  @Test
  void shouldExportBpmnFormForExpressionsSharedWithDmnInAnyOrder() {
    for (Map<String, String> mappings :
        List.of(Map.<String, String>of(), Map.of("${owner}", "=x"))) {
      DiagramCheckResult bpmn = check(mappings);
      DiagramCheckResult dmn = checkDmn(OWNER_DRD, mappings);
      String expected = mappings.isEmpty() ? "=owner" : "=x";

      for (List<DiagramCheckResult> results : List.of(List.of(dmn, bpmn), List.of(bpmn, dmn))) {
        assertThat(ExpressionMappings.collect(results))
            .filteredOn(mapping -> mapping.camunda7Expression().equals("${owner}"))
            .singleElement()
            .satisfies(mapping -> {
              assertThat(mapping.camunda8Expression()).isEqualTo(expected);
              assertThat(mapping.locations())
                  .extracting(ExpressionLocation::filename)
                  .containsOnly("process.bpmn", "owner.dmn");
            });
      }
    }
  }

  @Test
  void shouldKeepBpmnVariableReferenceWhenFeedingBackExportStartedWithDmn() throws IOException {
    StringWriter writer = new StringWriter();
    CONVERTER.writeExpressionsFile(List.of(checkDmn(OWNER_DRD, Map.of()), check(Map.of())), writer);
    Map<String, String> mappings = ExpressionMappings.read(new StringReader(writer.toString()));

    BpmnModelInstance model = model();
    CONVERTER.check("process.bpmn", model, properties(mappings));
    DmnModelInstance dmn = dmnModel(OWNER_DRD);
    CONVERTER.check("owner.dmn", dmn, properties(mappings));

    assertThat(Bpmn.convertToString(model))
        .contains("assignee=\"=owner\"")
        .doesNotContain("assignee=\"owner\"");
    assertThat(dmnXml(dmn)).contains("<text>owner</text>");
  }

  @Test
  void shouldExportAndMapDmnExpressionsWithoutWrapper() {
    DmnModelInstance dmn =
        Dmn.readModelFromStream(getClass().getClassLoader().getResourceAsStream("first.dmn"));

    assertThat(
            ExpressionMappings.collect(
                List.of(CONVERTER.check("first.dmn", dmn, properties(Map.of())))))
        .filteredOn(mapping -> mapping.camunda7Expression().equals("xyz"))
        .singleElement()
        .satisfies(mapping -> {
          assertThat(mapping.camunda8Expression()).isEqualTo("=xyz");
          assertThat(mapping.locations())
              .extracting(ExpressionLocation::elementId)
              .containsExactly("InputExpression_1");
        });

    DmnModelInstance mapped =
        Dmn.readModelFromStream(getClass().getClassLoader().getResourceAsStream("first.dmn"));
    CONVERTER.convert(mapped, properties(Map.of("xyz", "=upper case(xyz)")));
    assertThat(dmnXml(mapped)).contains("<text>upper case(xyz)</text>");
  }

  @Test
  void shouldNotRewriteRequiredDecisionReferencesInMappedDmnExpressions() {
    String drd =
        """
        <decision id="Base" name="Base">
          <decisionTable id="t1" hitPolicy="FIRST">
            <input id="i1"><inputExpression id="e1" typeRef="string"><text>code</text></inputExpression></input>
            <output id="o1" name="limit" typeRef="double"/>
            <output id="o2" name="limitId" typeRef="string"/>
            <rule id="r1"><inputEntry id="a"><text>"A"</text></inputEntry><outputEntry id="b"><text>0.5</text></outputEntry><outputEntry id="c"><text>"L1"</text></outputEntry></rule>
          </decisionTable>
        </decision>
        <decision id="Top" name="Top">
          <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
          <decisionTable id="t2" hitPolicy="FIRST">
            <input id="i2"><inputExpression id="e2" typeRef="double"><text>${limit}</text></inputExpression></input>
            <input id="i3"><inputExpression id="e3" typeRef="double"><text>limit</text></inputExpression></input>
            <output id="o3" name="result" typeRef="double"/>
            <rule id="r2"><inputEntry id="d"><text>-</text></inputEntry><inputEntry id="f"><text>-</text></inputEntry><outputEntry id="g"><text>1</text></outputEntry></rule>
          </decisionTable>
        </decision>
        """;
    DmnModelInstance dmn = dmnModel(drd);

    DiagramCheckResult result =
        CONVERTER.check(
            "limits.dmn", dmn, properties(Map.of("${limit}", "=for limit in [1, 2] return limit")));

    String xml = dmnXml(dmn);
    assertThat(xml)
        .contains("<text>for limit in [1, 2] return limit</text>")
        .doesNotContain("Base.limit in")
        // an expression without a mapping is still rewritten
        .contains("<text>Base.limit</text>");
    assertThat(result.getResults())
        .flatExtracting(ElementCheckResult::getMessages)
        .extracting(ElementCheckMessage::getMessage)
        .noneMatch(message -> message.startsWith("Expression '${limit}'"));
  }

  @Test
  void shouldPreserveAutomaticRequiredDecisionRewriteWhenFeedingBackExport() throws IOException {
    String drd =
        """
        <decision id="Base" name="Base">
          <decisionTable id="t1" hitPolicy="FIRST">
            <input id="i1"><inputExpression id="e1" typeRef="string"><text>code</text></inputExpression></input>
            <output id="o1" name="limit" typeRef="double"/>
            <output id="o2" name="limitId" typeRef="string"/>
            <rule id="r1"><inputEntry id="a"><text>"A"</text></inputEntry><outputEntry id="b"><text>0.5</text></outputEntry><outputEntry id="c"><text>"L1"</text></outputEntry></rule>
          </decisionTable>
        </decision>
        <decision id="Top" name="Top">
          <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
          <decisionTable id="t2" hitPolicy="FIRST">
            <input id="i2"><inputExpression id="e2" typeRef="double"><text>${limit}</text></inputExpression></input>
            <output id="o3" name="result" typeRef="double"/>
            <rule id="r2"><inputEntry id="d"><text>-</text></inputEntry><outputEntry id="g"><text>1</text></outputEntry></rule>
          </decisionTable>
        </decision>
        """;
    StringWriter writer = new StringWriter();
    CONVERTER.writeExpressionsFile(
        List.of(CONVERTER.check("limits.dmn", dmnModel(drd), properties(Map.of()))), writer);
    Map<String, String> mappings = ExpressionMappings.read(new StringReader(writer.toString()));

    assertThat(mappings).doesNotContainKey("${limit}");
    assertThat(
            ExpressionMappings.collect(
                List.of(CONVERTER.check("limits.dmn", dmnModel(drd), properties(Map.of())))))
        .filteredOn(mapping -> mapping.camunda7Expression().equals("${limit}"))
        .singleElement()
        .satisfies(mapping -> {
          assertThat(mapping.camunda8Expression()).isNull();
          assertThat(mapping.status())
              .isEqualTo(ExpressionMappingStatus.MANUAL_TRANSLATION_REQUIRED);
        });

    DmnModelInstance roundTripped = dmnModel(drd);
    CONVERTER.check("limits.dmn", roundTripped, properties(mappings));

    assertThat(dmnXml(roundTripped)).contains("<text>Base.limit</text>");
  }

  @Test
  void shouldExcludeMappedExpressionsFromIndirectRequirementPlanning() {
    String drd =
        """
        <decision id="A" name="A">
          <variable id="va" name="shared"/>
          <decisionTable id="ta"><input id="ia"><inputExpression id="ea"><text>in</text></inputExpression></input><output id="oa" name="first" typeRef="string"/></decisionTable>
        </decision>
        <decision id="B" name="B">
          <variable id="vb" name="shared"/>
          <decisionTable id="tb"><input id="ib"><inputExpression id="eb"><text>in</text></inputExpression></input><output id="ob" name="second" typeRef="string"/></decisionTable>
        </decision>
        <decision id="Sub" name="Sub">
          <informationRequirement id="qa"><requiredDecision href="#A"/></informationRequirement>
          <informationRequirement id="qb"><requiredDecision href="#B"/></informationRequirement>
          <literalExpression id="subText"><text>0</text></literalExpression>
        </decision>
        <decision id="Top" name="Top">
          <informationRequirement id="qs"><requiredDecision href="#Sub"/></informationRequirement>
          <decisionTable id="tt">
            <input id="it1"><inputExpression id="et1"><text>${first}</text></inputExpression></input>
            <input id="it2"><inputExpression id="et2"><text>${second}</text></inputExpression></input>
            <output id="ot" name="result" typeRef="string"/>
          </decisionTable>
        </decision>
        """;
    DmnModelInstance dmn = dmnModel(drd);

    CONVERTER.check("shared.dmn", dmn, properties(Map.of("${first}", "=0")));

    String xml = dmnXml(dmn);
    assertThat(xml).contains("<text>0</text>").contains("<text>shared</text>");
    assertThat(xml).contains("<requiredDecision href=\"#B\"");

    DmnModelInstance mappedReference = dmnModel(drd);
    CONVERTER.check("shared.dmn", mappedReference, properties(Map.of("${first}", "=shared")));

    String mappedXml = dmnXml(mappedReference);
    assertThat(mappedXml).contains("<text>shared</text>").contains("<text>second</text>");
    assertThat(mappedXml.substring(mappedXml.indexOf("<decision id=\"Top\"")))
        .doesNotContain("<requiredDecision href=\"#B\"");
  }

  @Test
  void shouldPlanRequirementsForUnmappedDmnOutputEntries() {
    String drd =
        """
        <decision id="A" name="A">
          <variable id="va" name="shared"/>
          <decisionTable id="ta"><input id="ia"><inputExpression id="ea"><text>in</text></inputExpression></input><output id="oa" name="first" typeRef="string"/></decisionTable>
        </decision>
        <decision id="B" name="B">
          <variable id="vb" name="shared"/>
          <decisionTable id="tb"><input id="ib"><inputExpression id="eb"><text>in</text></inputExpression></input><output id="ob" name="second" typeRef="string"/></decisionTable>
        </decision>
        <decision id="Sub" name="Sub">
          <informationRequirement id="qa"><requiredDecision href="#A"/></informationRequirement>
          <informationRequirement id="qb"><requiredDecision href="#B"/></informationRequirement>
          <literalExpression id="subText"><text>0</text></literalExpression>
        </decision>
        <decision id="Top" name="Top">
          <informationRequirement id="qs"><requiredDecision href="#Sub"/></informationRequirement>
          <decisionTable id="tt">
            <input id="it"><inputExpression id="eit"><text>in</text></inputExpression></input>
            <output id="ot" name="result" typeRef="string"/>
            <rule id="rt"><inputEntry id="entry"><text>-</text></inputEntry><outputEntry id="output"><text>second</text></outputEntry></rule>
          </decisionTable>
        </decision>
        """;
    DmnModelInstance dmn = dmnModel(drd);

    CONVERTER.check("shared.dmn", dmn, properties(Map.of("second", "=0")));

    String xml = dmnXml(dmn);
    assertThat(xml).contains("<text>shared</text>").contains("<requiredDecision href=\"#B\"");
  }

  @Test
  void shouldMarkAmbiguousRequiredDecisionReferencesForManualTranslation() {
    String drd =
        """
        <decision id="A" name="A">
          <decisionTable id="ta"><input id="ia"><inputExpression id="ea"><text>in</text></inputExpression></input><output id="oa" name="score" typeRef="string"/></decisionTable>
        </decision>
        <decision id="B" name="B">
          <decisionTable id="tb"><input id="ib"><inputExpression id="eb"><text>in</text></inputExpression></input><output id="ob" name="score" typeRef="string"/></decisionTable>
        </decision>
        <decision id="Top" name="Top">
          <informationRequirement id="qa"><requiredDecision href="#A"/></informationRequirement>
          <informationRequirement id="qb"><requiredDecision href="#B"/></informationRequirement>
          <literalExpression id="topText"><text>score</text></literalExpression>
        </decision>
        """;
    DiagramCheckResult result =
        CONVERTER.check("ambiguous.dmn", dmnModel(drd), properties(Map.of()));

    assertThat(ExpressionMappings.collect(List.of(result)))
        .filteredOn(mapping -> mapping.camunda7Expression().equals("score"))
        .singleElement()
        .satisfies(mapping -> {
          assertThat(mapping.camunda8Expression()).isNull();
          assertThat(mapping.status())
              .isEqualTo(ExpressionMappingStatus.MANUAL_TRANSLATION_REQUIRED);
        });
  }

  @Test
  void shouldApplyInputOutputMappingsVerbatim() {
    String bpmn =
        """
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
            xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
            id="definitions" targetNamespace="http://bpmn.io/schema/bpmn">
          <bpmn:process id="process" isExecutable="true">
            <bpmn:serviceTask id="task">
              <bpmn:extensionElements>
                <camunda:inputOutput>
                  <camunda:inputParameter name="owner">${owner}</camunda:inputParameter>
                </camunda:inputOutput>
              </bpmn:extensionElements>
            </bpmn:serviceTask>
          </bpmn:process>
        </bpmn:definitions>
        """;
    BpmnModelInstance model =
        Bpmn.readModelFromStream(new ByteArrayInputStream(bpmn.getBytes(StandardCharsets.UTF_8)));

    CONVERTER.convert(model, properties(Map.of("${owner}", "demo")));

    assertThat(Bpmn.convertToString(model))
        .contains("source=\"demo\"")
        .doesNotContain("source=\"=demo\"");
  }

  @Test
  void shouldExportAndMapCallActivityInOutSourceExpressions() {
    String bpmn =
        """
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
            xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
            id="definitions" targetNamespace="http://bpmn.io/schema/bpmn">
          <bpmn:process id="process" isExecutable="true">
            <bpmn:callActivity id="call" calledElement="child">
              <bpmn:extensionElements>
                <camunda:in source="#{execution.processInstanceId}" target="parentId"/>
                <camunda:out source="${childService.result()}" target="result"/>
                <camunda:in sourceExpression="${ownerService.pick()}" target="owner"/>
              </bpmn:extensionElements>
            </bpmn:callActivity>
          </bpmn:process>
        </bpmn:definitions>
        """;
    BpmnModelInstance model =
        Bpmn.readModelFromStream(new ByteArrayInputStream(bpmn.getBytes(StandardCharsets.UTF_8)));

    DiagramCheckResult result =
        CONVERTER.check(
            "call.bpmn",
            model,
            properties(
                Map.of(
                    "#{execution.processInstanceId}", "=parentKey",
                    "${childService.result()}", "=childResult",
                    "${ownerService.pick()}", "=owner")));

    assertThat(ExpressionMappings.collect(List.of(result)))
        .extracting(ExpressionMapping::camunda7Expression, ExpressionMapping::status)
        .containsExactlyInAnyOrder(
            tuple("#{execution.processInstanceId}", ExpressionMappingStatus.MAPPED),
            tuple("${childService.result()}", ExpressionMappingStatus.MAPPED),
            tuple("${ownerService.pick()}", ExpressionMappingStatus.MAPPED));
    assertThat(Bpmn.convertToString(model))
        .contains("source=\"=parentKey\"")
        .contains("source=\"=childResult\"")
        .contains("source=\"=owner\"")
        .doesNotContain("source=\"#{execution.processInstanceId}\"")
        .doesNotContain("source=\"${childService.result()}\"")
        .doesNotContain("source=\"${ownerService.pick()}\"");
  }

  @Test
  void shouldReportMappedEventReferenceCodes() {
    String bpmn =
        """
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
            id="definitions" targetNamespace="http://bpmn.io/schema/bpmn">
          <bpmn:error id="error" errorCode="${code}"/>
          <bpmn:escalation id="escalation" escalationCode="${code}"/>
          <bpmn:process id="process" isExecutable="true"/>
        </bpmn:definitions>
        """;
    BpmnModelInstance model =
        Bpmn.readModelFromStream(new ByteArrayInputStream(bpmn.getBytes(StandardCharsets.UTF_8)));

    DiagramCheckResult result =
        CONVERTER.check("event-codes.bpmn", model, properties(Map.of("${code}", "MY_ERROR")));

    assertThat(Bpmn.convertToString(model))
        .contains("errorCode=\"MY_ERROR\"")
        .contains("escalationCode=\"MY_ERROR\"");
    assertThat(result.getResult("error").getMessages())
        .extracting(ElementCheckMessage::getId)
        .contains("expression-mapped", "error-code-no-expression");
    assertThat(result.getResult("escalation").getMessages())
        .extracting(ElementCheckMessage::getId)
        .contains("expression-mapped", "escalation-code-no-expression");
  }

  @Test
  void shouldNormalizeProgrammaticMappingKeys() {
    BpmnModelInstance model = model();
    CONVERTER.check("process.bpmn", model, properties(Map.of(" ${owner} ", "=approver")));

    assertThat(Bpmn.convertToString(model)).contains("assignee=\"=approver\"");
    assertThatThrownBy(() ->
            new DefaultConverterProperties()
                .setExpressionMappings(Map.of("${owner}", "=a", " ${owner}", "=b")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Conflicting");
  }

  @Test
  void shouldRejectDuplicateKeysInJsonObject() {
    assertThatThrownBy(() ->
            ExpressionMappings.read(
                new StringReader(
                    """
                    {"${owner}": "=first", "${owner}": "=second"}
                    """)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Duplicate field");
  }

  private static DiagramCheckResult checkDmn(String decisions, Map<String, String> mappings) {
    return CONVERTER.check("owner.dmn", dmnModel(decisions), properties(mappings));
  }

  private static DmnModelInstance dmnModel(String decisions) {
    String xml =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/" id="drd" name="DRD" namespace="http://camunda.org/schema/1.0/dmn">
        %s
        </definitions>
        """
            .formatted(decisions);
    return Dmn.readModelFromStream(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
  }

  private static String dmnXml(DmnModelInstance dmn) {
    StringWriter writer = new StringWriter();
    CONVERTER.printXml(dmn.getDocument(), true, writer);
    return writer.toString();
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
