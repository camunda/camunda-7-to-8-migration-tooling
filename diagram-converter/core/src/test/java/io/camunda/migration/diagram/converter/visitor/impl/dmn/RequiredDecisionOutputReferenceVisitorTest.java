/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.visitor.impl.dmn;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.migration.diagram.converter.ConverterPropertiesFactory;
import io.camunda.migration.diagram.converter.DiagramCheckResult;
import io.camunda.migration.diagram.converter.DiagramCheckResult.ElementCheckMessage;
import io.camunda.migration.diagram.converter.DiagramCheckResult.Severity;
import io.camunda.migration.diagram.converter.DiagramConverterFactory;
import java.io.ByteArrayInputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.camunda.bpm.model.dmn.Dmn;
import org.camunda.bpm.model.dmn.DmnModelInstance;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Node;

/**
 * Covers every expression position in a decision (input expression, input entry, output entry,
 * literal expression) and every way a Camunda 7 required-decision output can be provided (multi-
 * and single-output tables, literal expressions, direct and indirect requirements, collisions).
 */
class RequiredDecisionOutputReferenceVisitorTest {
  private static final String LINK =
      "https://docs.camunda.io/docs/components/modeler/dmn/decision-requirements-graph/#required-decisions";

  /** The DRD from issue #3694. */
  private static final String ISSUE_DRD =
      """
      <decision id="Base" name="Base">
        <decisionTable id="t1" hitPolicy="FIRST">
          <input id="i1"><inputExpression id="e1" typeRef="string"><text>code</text></inputExpression></input>
          <output id="o1" name="rate" typeRef="double"/>
          <output id="o2" name="rateId" typeRef="string"/>
          <rule id="r1"><inputEntry id="a"><text>"A"</text></inputEntry><outputEntry id="b"><text>0.5</text></outputEntry><outputEntry id="c"><text>"R1"</text></outputEntry></rule>
        </decisionTable>
      </decision>
      <decision id="Middle" name="Middle">
        <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
        <decisionTable id="t2" hitPolicy="FIRST">
          <input id="i2"><inputExpression id="e2" typeRef="double"><text>rate</text></inputExpression></input>
          <output id="o3" name="factor" typeRef="double"/>
          <rule id="r2"><inputEntry id="d"><text>-</text></inputEntry><outputEntry id="f"><text>rate * 2</text></outputEntry></rule>
        </decisionTable>
      </decision>
      <decision id="Top" name="Top">
        <informationRequirement id="q2"><requiredDecision href="#Middle"/></informationRequirement>
        <decisionTable id="t3" hitPolicy="FIRST">
          <input id="i3"><inputExpression id="e3" typeRef="double"><text>factor</text></inputExpression></input>
          <output id="o4" name="result" typeRef="string"/>
          <rule id="r3"><inputEntry id="g"><text>-</text></inputEntry><outputEntry id="h"><text>rateId + ":" + string(factor)</text></outputEntry></rule>
        </decisionTable>
      </decision>
      """;

  @Test
  void shouldRewriteEveryBareReferenceOfTheIssueDrd() {
    Conversion conversion = convert(ISSUE_DRD);
    Map<String, List<String>> messages = reviewMessages(conversion.result());

    assertThat(messages)
        .containsOnlyKeys("e2", "f", "e3", "h")
        .containsEntry(
            "e2",
            List.of(
                "Expression 'rate' references 'rate', an output of the required decision 'Base'."
                    + " Camunda 8 does not expose the outputs of required decisions by their output"
                    + " name, so the reference was rewritten to 'Base.rate'. Please review the"
                    + " change."))
        .containsEntry(
            "e3",
            List.of(
                "Expression 'factor' references 'factor', an output of the required decision"
                    + " 'Middle'. Camunda 8 does not expose the outputs of required decisions by"
                    + " their output name, so the reference was rewritten to 'Middle'. Please"
                    + " review the change."));
    assertThat(messages.get("f"))
        .singleElement()
        .asString()
        .contains("the reference was rewritten to 'Base.rate'.");
    assertThat(messages.get("h"))
        .containsExactlyInAnyOrder(
            "Expression 'rateId + \":\" + string(factor)' references 'rateId', an output of the"
                + " decision 'Base', which this decision does not require directly. Camunda 7"
                + " evaluates all decisions of a requirement tree in one context, but Camunda 8"
                + " only exposes the results of direct requirements, and not by their output name,"
                + " so a requirement on 'Base' was added and the reference now reads"
                + " 'Base.rateId'. Please review the change.",
            "Expression 'rateId + \":\" + string(factor)' references 'factor', an output of the"
                + " required decision 'Middle'. Camunda 8 does not expose the outputs of required"
                + " decisions by their output name, so the reference was rewritten to 'Middle'."
                + " Please review the change.");
    assertThat(taskMessages(conversion.result())).isEmpty();

    assertThat(textOf(conversion.model(), "e2")).isEqualTo("Base.rate");
    assertThat(textOf(conversion.model(), "f")).isEqualTo("Base.rate * 2");
    assertThat(textOf(conversion.model(), "e3")).isEqualTo("Middle");
    assertThat(textOf(conversion.model(), "h")).isEqualTo("Base.rateId + \":\" + string(Middle)");
    assertThat(requirementsOf(conversion.model(), "Top")).containsExactly("#Middle", "#Base");
  }

  @Test
  void shouldLinkToRequiredDecisionDocs() {
    assertThat(check(ISSUE_DRD).getResults())
        .flatExtracting(DiagramCheckResult.ElementCheckResult::getMessages)
        .filteredOn(m -> LINK.equals(m.getLink()))
        .isNotEmpty()
        .allSatisfy(m -> assertThat(m.getSeverity()).isEqualTo(Severity.REVIEW));
  }

  @Test
  void shouldRewriteReferenceInInputEntryAndLiteralExpression() {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Rule" name="Rule">
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <decisionTable id="t2">
                <input id="i2"><inputExpression id="e2" typeRef="number"><text>amount</text></inputExpression></input>
                <output id="o2" name="ok" typeRef="boolean"/>
                <rule id="r2"><inputEntry id="ie"><text>&lt;= limit</text></inputEntry><outputEntry id="oe"><text>true</text></outputEntry></rule>
              </decisionTable>
            </decision>
            <decision id="Literal" name="Literal">
              <variable id="v1" name="doubled"/>
              <informationRequirement id="q2"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>limit * 2</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);
    Map<String, List<String>> messages = reviewMessages(conversion.result());

    assertThat(messages).containsOnlyKeys("ie", "le");
    assertThat(messages.get("ie"))
        .singleElement()
        .asString()
        .contains("the reference was rewritten to 'Base'.");
    assertThat(messages.get("le"))
        .singleElement()
        .asString()
        .contains("the reference was rewritten to 'Base'.");
    assertThat(textOf(conversion.model(), "ie")).isEqualTo("<= Base");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("Base * 2");
  }

  @Test
  void shouldAddRequirementForLiteralExpressionProviderWithoutRewriting() {
    String drd =
        """
        <decision id="Base" name="Base">
          <variable id="v1" name="baseRate"/>
          <literalExpression id="le1"><text>0.5</text></literalExpression>
        </decision>
        <decision id="Middle" name="Middle">
          <variable id="v2" name="middle"/>
          <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
          <literalExpression id="le2"><text>baseRate * 2</text></literalExpression>
        </decision>
        <decision id="Top" name="Top">
          <variable id="v3" name="top"/>
          <informationRequirement id="q2"><requiredDecision href="#Middle"/></informationRequirement>
          <literalExpression id="le3"><text>baseRate + middle</text></literalExpression>
        </decision>
        """;

    Conversion conversion = convert(drd);
    Map<String, List<String>> messages = reviewMessages(conversion.result());

    // baseRate in Middle and middle in Top are visible in Camunda 8 under the variable name
    assertThat(messages).containsOnlyKeys("le3");
    assertThat(messages.get("le3"))
        .singleElement()
        .asString()
        .contains("does not require directly")
        .contains("a requirement on 'Base' was added and the reference now reads 'baseRate'.");
    // Camunda 8 binds the literal expression to its variable name: adding the requirement is enough
    assertThat(textOf(conversion.model(), "le3")).isEqualTo("baseRate + middle");
    assertThat(requirementsOf(conversion.model(), "Top")).containsExactly("#Middle", "#Base");
  }

  /**
   * Same output name from several required decisions: Camunda 7 evaluates requirements in document
   * order and the later output overwrites the earlier one.
   */
  @Test
  void shouldRewriteToLastEvaluatedOfSeveralProviders() {
    String drd =
        provider("A", "score")
            + provider("B", "score")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#A"/></informationRequirement>
              <informationRequirement id="q2"><requiredDecision href="#B"/></informationRequirement>
              <literalExpression id="le"><text>score</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result()).get("le"))
        .singleElement()
        .asString()
        .contains("an output of the required decision 'B'")
        .contains("the reference was rewritten to 'B'.");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("B");
  }

  /**
   * Camunda 7 evaluates every decision of the top-level decision's requirement tree in one context,
   * so a decision also sees outputs of decisions evaluated before it that it doesn't require at all
   * (siblings in the tree).
   */
  @Test
  void shouldRewriteReferenceToOutputOfSiblingDecision() {
    String drd =
        provider("A", "x")
            + """
            <decision id="B" name="B">
              <variable id="vb" name="B"/>
              <literalExpression id="le"><text>x + 1</text></literalExpression>
            </decision>
            <decision id="Top" name="Top">
              <variable id="vt" name="Top"/>
              <informationRequirement id="q1"><requiredDecision href="#A"/></informationRequirement>
              <informationRequirement id="q2"><requiredDecision href="#B"/></informationRequirement>
              <literalExpression id="lt"><text>B</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result()).get("le"))
        .singleElement()
        .asString()
        .contains("references 'x', an output of the decision 'A'")
        .contains("a requirement on 'A' was added and the reference now reads 'A'.");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("A + 1");
    assertThat(requirementsOf(conversion.model(), "B")).containsExactly("#A");
  }

  /** A sibling listed later is evaluated later, so its outputs aren't visible yet. */
  @Test
  void shouldNotReportReferenceToSiblingEvaluatedLater() {
    String drd =
        provider("A", "x")
            + """
            <decision id="B" name="B">
              <variable id="vb" name="B"/>
              <literalExpression id="le"><text>x + 1</text></literalExpression>
            </decision>
            <decision id="Top" name="Top">
              <variable id="vt" name="Top"/>
              <informationRequirement id="q1"><requiredDecision href="#B"/></informationRequirement>
              <informationRequirement id="q2"><requiredDecision href="#A"/></informationRequirement>
              <literalExpression id="lt"><text>B</text></literalExpression>
            </decision>
            """;

    assertThat(findings(drd)).doesNotContainKey("le");
  }

  /**
   * The decision Camunda 7 evaluated last wins, even when it isn't among the referencing decision's
   * own requirements. Here 'Final' and 'Base' both output 'uid', and 'Sub' requires only 'Base'.
   */
  @ParameterizedTest
  @CsvSource({"Final,Sub,Final", "Sub,Final,Base"})
  void shouldRewriteToDecisionThatCamunda7EvaluatedLast(
      String firstSibling, String secondSibling, String expectedProvider) {
    String drd =
        provider("Base", "uid")
            + """
            <decision id="Final" name="Final">
              <informationRequirement id="qf"><requiredDecision href="#Base"/></informationRequirement>
              <decisionTable id="tf">
                <input id="if"><inputExpression id="ef"><text>in</text></inputExpression></input>
                <output id="of" name="uid" typeRef="string"/>
              </decisionTable>
            </decision>
            <decision id="Sub" name="Sub">
              <variable id="vs" name="Sub"/>
              <informationRequirement id="qs"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>uid</text></literalExpression>
            </decision>
            <decision id="Top" name="Top">
              <variable id="vt" name="Top"/>
              <informationRequirement id="q1"><requiredDecision href="#%s"/></informationRequirement>
              <informationRequirement id="q2"><requiredDecision href="#%s"/></informationRequirement>
              <literalExpression id="lt"><text>Sub</text></literalExpression>
            </decision>
            """
                .formatted(firstSibling, secondSibling);

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result()).get("le"))
        .singleElement()
        .asString()
        .contains("decision '" + expectedProvider + "'")
        .containsPattern(
            "now reads '" + expectedProvider + "'|rewritten to '" + expectedProvider + "'");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expectedProvider);
  }

  /** A decision shared by two top-level decisions can see different providers in each tree. */
  @Test
  void shouldReportAmbiguityAcrossTopLevelDecisions() {
    String drd =
        provider("A", "score")
            + provider("B", "score")
            + """
            <decision id="Shared" name="Shared">
              <variable id="vs" name="Shared"/>
              <literalExpression id="le"><text>score</text></literalExpression>
            </decision>
            <decision id="Top1" name="Top1">
              <variable id="v1" name="Top1"/>
              <informationRequirement id="q1"><requiredDecision href="#A"/></informationRequirement>
              <informationRequirement id="q2"><requiredDecision href="#Shared"/></informationRequirement>
              <literalExpression id="l1"><text>Shared</text></literalExpression>
            </decision>
            <decision id="Top2" name="Top2">
              <variable id="v2" name="Top2"/>
              <informationRequirement id="q3"><requiredDecision href="#B"/></informationRequirement>
              <informationRequirement id="q4"><requiredDecision href="#Shared"/></informationRequirement>
              <literalExpression id="l2"><text>Shared</text></literalExpression>
            </decision>
            """;

    assertThat(taskMessages(drd).get("le"))
        .singleElement()
        .asString()
        .contains("'A' (when evaluating 'Top1')")
        .contains("'B' (when evaluating 'Top2')");
  }

  /** An ambiguous reference has no single rewrite: the expression and the requirements stay. */
  @Test
  void shouldNotRewriteAmbiguousReference() {
    String drd =
        provider("A", "score")
            + provider("B", "score")
            + """
            <decision id="Shared" name="Shared">
              <variable id="vs" name="Shared"/>
              <literalExpression id="le"><text>score</text></literalExpression>
            </decision>
            <decision id="Top1" name="Top1">
              <variable id="v1" name="Top1"/>
              <informationRequirement id="q1"><requiredDecision href="#A"/></informationRequirement>
              <informationRequirement id="q2"><requiredDecision href="#Shared"/></informationRequirement>
              <literalExpression id="l1"><text>Shared</text></literalExpression>
            </decision>
            <decision id="Top2" name="Top2">
              <variable id="v2" name="Top2"/>
              <informationRequirement id="q3"><requiredDecision href="#B"/></informationRequirement>
              <informationRequirement id="q4"><requiredDecision href="#Shared"/></informationRequirement>
              <literalExpression id="l2"><text>Shared</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("score");
    assertThat(requirementsOf(conversion.model(), "Shared")).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "Base",
        "Base + 1",
        "Base.limit",
        "\"limit\"",
        "\"say \\\"limit\\\"\"",
        "limitValue",
        "x.limit",
        "x . limit",
        "x .\n limit",
        "x\n.limit",
        "limit(1)",
        "{limit: 1}.limit",
        // JUEL string literal, converted to the FEEL string "limit"
        "${'limit'}"
      })
  void shouldNotReportReferencesThatResolveOrAreNotVariables(String expression) {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression.replace("\"", "&quot;"));

    assertThat(findings(drd)).doesNotContainKey("le");
  }

  @ParameterizedTest
  @ValueSource(
      ints = {
        0x0009, 0x000A, 0x000D, 0x0020, 0x0085, 0x00A0, 0x1680, 0x180E, 0x2000, 0x2001,
        0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200A, 0x200B,
        0x2028, 0x2029, 0x202F, 0x205F, 0x3000, 0xFEFF
      })
  void shouldNotReportPathSegmentSeparatedByFeelWhitespace(int codePoint) {
    String whitespace = new String(Character.toChars(codePoint));
    String xmlWhitespace = codePoint == 0x000D ? "&#xD;" : whitespace;
    String expression = "x" + whitespace + "." + whitespace + "limit";
    String xmlExpression = "x" + xmlWhitespace + "." + xmlWhitespace + "limit";
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(xmlExpression);

    assertThat(findings(drd)).doesNotContainKey("le");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "[0..limit]",
        "[limit..10]",
        "[0 .. limit]",
        "x + limit",
        // JUEL variable access, converted to the bare FEEL name limit
        "${execution.getVariable(\"limit\")}"
      })
  void shouldReportReferenceAfterConversionToFeel(String expression) {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression.replace("\"", "&quot;"));

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result()).get("le"))
        .singleElement()
        .asString()
        .contains("references 'limit'")
        .contains("the reference was rewritten to 'Base'.");
    assertThat(textOf(conversion.model(), "le")).doesNotContain("limit").contains("Base");
  }

  /** A backtick-quoted simple name is the same variable in FEEL; the rewrite drops the quotes. */
  @Test
  void shouldRewriteBacktickQuotedNameWithoutQuotes() {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>`limit` + 1</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result()).get("le"))
        .singleElement()
        .asString()
        .contains("references 'limit'");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("Base + 1");
  }

  /** A name with spaces is only referenceable backtick-quoted; that occurrence is rewritten. */
  @Test
  void shouldRewriteSpaceyNameOccurringOnlyQuoted() {
    String drd =
        provider("Base", "my rate")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>`my rate` + 1</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result()).get("le"))
        .singleElement()
        .asString()
        .contains("references 'my rate'")
        .contains("the reference was rewritten to 'Base'.");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("Base + 1");
  }

  /** An unquoted name with spaces parses on neither engine and can't be rewritten: stays a task. */
  @Test
  void shouldKeepTaskForSpaceyNameOccurringUnquoted() {
    String drd =
        provider("Base", "my rate")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>my rate + 1</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result()).get("le"))
        .singleElement()
        .asString()
        .contains("references 'my rate'")
        .contains("update the reference manually if needed.");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("my rate + 1");
  }

  /** Camunda 8 binds a decision table's result to its variable name, if it has one. */
  @ParameterizedTest
  @CsvSource({"rate, baseResult", "'rate,rateId', baseResult.rate"})
  void shouldRewriteToVariableNameOfDecisionTable(String outputs, String expectedReference) {
    Conversion conversion = convert(tableAndTop("baseResult", outputs, "rate"));

    assertThat(reviewMessages(conversion.result()).get("le"))
        .singleElement()
        .asString()
        .contains("the reference was rewritten to '" + expectedReference + "'.");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expectedReference);
  }

  /**
   * A name that Camunda 8 binds is only correct if it binds the value Camunda 7 read: a
   * single-output table named like its output is fine, a multi-output table isn't (Camunda 8 binds
   * the whole result context).
   */
  @ParameterizedTest
  @CsvSource({"Base, ''", "'Base,other', Base.Base"})
  void shouldRewriteNameBoundToDifferentValueInCamunda8(String outputs, String expectedReference) {
    Conversion conversion = convert(tableAndTop(null, outputs, "Base + 1"));

    if (expectedReference.isEmpty()) {
      assertThat(findings(conversion.result())).doesNotContainKey("le");
    } else {
      assertThat(reviewMessages(conversion.result()).get("le"))
          .singleElement()
          .asString()
          .contains("the reference was rewritten to '" + expectedReference + "'.");
      assertThat(textOf(conversion.model(), "le")).isEqualTo(expectedReference + " + 1");
    }
  }

  /** In Camunda 8, 'score' is the result of 'Other'; Camunda 7 read the output of 'Base'. */
  @Test
  void shouldRewriteNameBoundToAnotherDecisionInCamunda8() {
    String drd =
        provider("Base", "score")
            + """
            <decision id="Other" name="Other">
              <variable id="vo" name="score"/>
              <decisionTable id="t_o">
                <input id="i_o"><inputExpression id="e_o"><text>in</text></inputExpression></input>
                <output id="o_o" name="x" typeRef="string"/>
              </decisionTable>
            </decision>
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <informationRequirement id="q2"><requiredDecision href="#Other"/></informationRequirement>
              <literalExpression id="le"><text>score</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result()).get("le"))
        .singleElement()
        .asString()
        .contains("an output of the required decision 'Base'")
        .contains("the reference was rewritten to 'Base'.");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("Base");
  }

  /** The check must not keep the checked document reachable, e.g. from a thread-local cache. */
  @Test
  void shouldNotRetainCheckedModel() throws InterruptedException {
    WeakReference<Node> document = checkAndForget(ISSUE_DRD);

    for (int i = 0; i < 50 && document.get() != null; i++) {
      System.gc();
      Thread.sleep(20);
    }
    assertThat(document.get()).isNull();
  }

  private static WeakReference<Node> checkAndForget(String decisions) {
    DmnModelInstance model = model(decisions);
    DiagramConverterFactory.getInstance()
        .get()
        .check("test.dmn", model, ConverterPropertiesFactory.getInstance().get());
    return new WeakReference<>(model.getDocument().getDomSource().getNode());
  }

  private static String tableAndTop(String variable, String outputs, String expression) {
    StringBuilder outputElements = new StringBuilder();
    for (String output : outputs.split(",")) {
      outputElements.append(
          "<output id=\"o_%1$s\" name=\"%1$s\" typeRef=\"string\"/>".formatted(output));
    }
    return """
    <decision id="Base" name="Base">
      %s
      <decisionTable id="t_b">
        <input id="i_b"><inputExpression id="e_b"><text>in</text></inputExpression></input>
        %s
      </decisionTable>
    </decision>
    <decision id="Top" name="Top">
      <variable id="v1" name="top"/>
      <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
      <literalExpression id="le"><text>%s</text></literalExpression>
    </decision>
    """
        .formatted(
            variable == null ? "" : "<variable id=\"v_b\" name=\"%s\"/>".formatted(variable),
            outputElements,
            expression);
  }

  @Test
  void shouldNotReportDecisionWithoutRequirements() {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Other" name="Other">
              <variable id="v1" name="other"/>
              <literalExpression id="le"><text>limit</text></literalExpression>
            </decision>
            """;

    assertThat(findings(drd)).doesNotContainKey("le");
  }

  /**
   * Camunda 7 rejects cyclic requirements, so there is no evaluation order to reproduce. The cycle
   * is broken at the first decision in document order: B is evaluated before A, so A sees 'b' but B
   * doesn't see 'a'. The dangling requirement is ignored.
   */
  @Test
  void shouldTolerateCyclicAndDanglingRequirements() {
    String drd =
        """
        <decision id="A" name="A">
          <informationRequirement id="q1"><requiredDecision href="#B"/></informationRequirement>
          <informationRequirement id="q2"><requiredDecision href="#Missing"/></informationRequirement>
          <decisionTable id="t1">
            <input id="i1"><inputExpression id="e1"><text>b</text></inputExpression></input>
            <output id="o1" name="a"/>
          </decisionTable>
        </decision>
        <decision id="B" name="B">
          <informationRequirement id="q3"><requiredDecision href="#A"/></informationRequirement>
          <decisionTable id="t2">
            <input id="i2"><inputExpression id="e2"><text>a</text></inputExpression></input>
            <output id="o2" name="b"/>
          </decisionTable>
        </decision>
        """;

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).containsOnlyKeys("e1");
    assertThat(textOf(conversion.model(), "e1")).isEqualTo("B");
  }

  /**
   * A decision shared by two top-level decisions, of which only one evaluates the provider: under
   * the other, Camunda 7 reads a variable with that name. A rewrite would change that evaluation,
   * so the reference stays a task.
   */
  @Test
  void shouldKeepTaskWhenProviderDoesNotCoverEveryEvaluation() {
    String drd =
        provider("A", "score")
            + """
            <decision id="Shared" name="Shared">
              <variable id="vs" name="Shared"/>
              <literalExpression id="le"><text>score</text></literalExpression>
            </decision>
            <decision id="Top1" name="Top1">
              <variable id="v1" name="Top1"/>
              <informationRequirement id="q1"><requiredDecision href="#A"/></informationRequirement>
              <informationRequirement id="q2"><requiredDecision href="#Shared"/></informationRequirement>
              <literalExpression id="l1"><text>Shared</text></literalExpression>
            </decision>
            <decision id="Top2" name="Top2">
              <variable id="v2" name="Top2"/>
              <informationRequirement id="q3"><requiredDecision href="#Shared"/></informationRequirement>
              <literalExpression id="l2"><text>Shared</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("score");
    assertThat(requirementsOf(conversion.model(), "Shared")).isEmpty();
  }

  /**
   * A name bound locally — an iteration variable, a function parameter or a context key — resolves
   * to the local value, not the decision output: rewriting it would corrupt the expression.
   */
  @ParameterizedTest
  @ValueSource(
      strings = {
        "for limit in [1, 2] return limit",
        "some limit in [1, 2] satisfies limit > 0",
        "every limit in [1, 2] satisfies limit > 0",
        "function(limit) limit * 2",
        "{limit: 1, total: limit + 1}.total"
      })
  void shouldKeepTaskWhenNameIsBoundLocally(String expression) {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression);

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression);
  }

  @Test
  void shouldKeepTaskWhenFilterUsesImplicitItem() {
    String drd =
        provider("Base", "item")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>items[item > 0]</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("items[item > 0]");
  }

  @Test
  void shouldKeepTaskWhenFilterUsesImplicitItemAfterUnicodeListName() {
    String drd =
        provider("Base", "item")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>数据[item > 0]</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("数据[item > 0]");
  }

  @ParameterizedTest
  @ValueSource(strings = {"数据limit", "limit数据"})
  void shouldNotRewriteRequiredOutputSubstringOfUnicodeIdentifier(String expression) {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression);

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).isEmpty();
    assertThat(taskMessages(conversion.result())).isEmpty();
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression);
  }

  @Test
  void shouldNotTreatUnicodeIteratorNameAsOutputShadow() {
    String expression = "for 数据limit in [1] return limit";
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression);

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result()).get("le"))
        .singleElement()
        .asString()
        .contains("the reference was rewritten to 'Base'.");
    assertThat(taskMessages(conversion.result())).isEmpty();
    assertThat(textOf(conversion.model(), "le")).isEqualTo("for 数据limit in [1] return Base");
  }

  // Vertical tab and form feed are FEEL whitespace, but cannot appear in XML 1.0 text.
  @ParameterizedTest
  @ValueSource(
      ints = {
        0x0009, 0x000A, 0x000D, 0x0020, 0x0085, 0x00A0, 0x1680, 0x180E, 0x2000, 0x2001,
        0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200A, 0x200B,
        0x2028, 0x2029, 0x202F, 0x205F, 0x3000, 0xFEFF
      })
  void shouldKeepTaskWhenFilterUsesFeelWhitespaceBetweenListAndBracket(int codePoint) {
    String whitespace = new String(Character.toChars(codePoint));
    String xmlWhitespace = codePoint == 0x000D ? "&#xD;" : whitespace;
    String expression = "items" + whitespace + "[item > 0]";
    String drd =
        provider("Base", "item")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>items%s[item > 0]</text></literalExpression>
            </decision>
            """
                .formatted(xmlWhitespace);

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression);
  }

  @ParameterizedTest
  @ValueSource(
      ints = {
        0x0009, 0x000A, 0x000D, 0x0020, 0x0085, 0x00A0, 0x1680, 0x180E, 0x2000, 0x2001,
        0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200A, 0x200B,
        0x2028, 0x2029, 0x202F, 0x205F, 0x3000, 0xFEFF
      })
  void shouldKeepTaskWhenOpenLeftRangeUsesFeelWhitespaceBeforeDelimiter(int codePoint) {
    String whitespace = new String(Character.toChars(codePoint));
    String xmlWhitespace = codePoint == 0x000D ? "&#xD;" : whitespace;
    String expression = "count(contextItems[0 in" + whitespace + "]limit..10[])";
    String xmlExpression = "count(contextItems[0 in" + xmlWhitespace + "]limit..10[])";
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(xmlExpression);

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "count(contextItems[0in]limit..10[])",
        "count(contextItems[0.5in]limit..10[])",
        "count(contextItems[-1in]limit..10[])",
        "count(contextItems[0in0..1and0in]limit..10[])",
        "count(contextItems[0in0..1or0in]limit..10[])",
        "count(contextItems[0in[0..1]and0in]limit..10[])",
        "count(contextItems[0in[1][1]and0in]limit..10[])"
      })
  void shouldKeepTaskWhenOpenLeftRangeUsesCompactNumberKeyword(String expression) {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression);

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).isEmpty();
    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "item|count(items[1in item..10])",
        "item|count(items[0in 0..item])",
        "item|count(items[1.5in item..10])",
        "limit|count(contextItems[1in limit..10])",
        "limit|count(contextItems[-1in limit..10])"
      })
  void shouldKeepTaskWhenFilterPredicateUsesCompactNumberKeyword(String output, String expression) {
    String drd =
        provider("Base", output)
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression);

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).isEmpty();
    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression);
  }

  @Test
  void shouldKeepTaskWhenFilterPredicateUsesCompactUnaryTestPlaceholder() {
    String expression = "count(contextItems[?in limit..10]) > 0";
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top" typeRef="boolean"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <decisionTable id="table" hitPolicy="FIRST">
                <input id="in"><inputExpression id="inExpr" typeRef="integer"><text>0</text></inputExpression></input>
                <output id="out" name="top" typeRef="boolean"/>
                <rule><inputEntry id="ie"><text>count(contextItems[?in limit..10]) &gt; 0</text></inputEntry><outputEntry id="oe"><text>true</text></outputEntry></rule>
              </decisionTable>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).isEmpty();
    assertThat(taskMessages(conversion.result())).containsOnlyKeys("ie");
    assertThat(textOf(conversion.model(), "ie")).isEqualTo(expression);
  }

  @Test
  void shouldKeepTaskWhenFilterPredicateHasCompactNumericInOperator() {
    String expression = "count(contextItems[0in0..limit])";
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression);

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).isEmpty();
    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression);
  }

  @Test
  void shouldKeepTaskWhenBacktickQuotedListImmediatelyFollowsKeyword() {
    String expression = "if true then`items`[limit > 0] else null";
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>if true then`items`[limit &gt; 0] else null</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).isEmpty();
    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "for `Base`in [3] return limit",
        "for`Base` in [3] return limit",
        "for`Base`in [3] return limit",
        "for`Base`initems return limit",
        "for Base initems return limit",
        "for x in [1],`Base`in [3] return limit",
        "for x in [1],`Base`initems return limit",
        "for x in [1],Base initems return limit",
        "some`Base`in [1] satisfies limit > 0",
        "some`Base`initems satisfies limit > 0",
        "some Base initems satisfies limit > 0",
        "every `Base`in [1] satisfies limit > 0",
        "every`Base`initems satisfies limit > 0",
        "every Base initems satisfies limit > 0"
      })
  void shouldKeepTaskWhenBacktickedIteratorHasNoSurroundingWhitespace(String expression) {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression);

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).isEmpty();
    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " ", "\t", "\u00A0", "\u200B", "\uFEFF"})
  void shouldKeepTaskWhenFilterStartsWithIntervalOpener(String whitespace) {
    String entry = "count(contextItems[" + whitespace + "]0..10[ and limit > 0]) = 1";
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <decisionTable id="table" hitPolicy="FIRST">
                <input id="i"><inputExpression id="ie"><text>items</text></inputExpression></input>
                <output id="o" name="top" typeRef="boolean"/>
                <rule id="r">
                  <inputEntry id="entry"><text>%s</text></inputEntry>
                  <outputEntry id="oe"><text>true</text></outputEntry>
                </rule>
              </decisionTable>
            </decision>
            """
                .formatted(entry);

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).isEmpty();
    assertThat(taskMessages(conversion.result())).containsOnlyKeys("entry");
    assertThat(textOf(conversion.model(), "entry")).isEqualTo(entry);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "count(contextItems[[]0..10]][1] and limit > 0]) = 1",
        "count(contextItems[1 in [[]0..10]][1] and limit > 0]) = 1",
        "count(contextItems[1 in [ ]0..10] ][1] and limit > 0]) = 1",
        "count(contextItems[1 in [{a: 1}, ]0..10]][2] and limit > 0]) = 1",
        "count(contextItems[1 in [([]0..10])][1] and limit > 0]) = 1"
      })
  void shouldKeepTaskWhenNestedListStartsWithIntervalOpener(String entry) {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <decisionTable id="table" hitPolicy="FIRST">
                <input id="i"><inputExpression id="ie"><text>items</text></inputExpression></input>
                <output id="o" name="top" typeRef="boolean"/>
                <rule id="r">
                  <inputEntry id="entry"><text>%s</text></inputEntry>
                  <outputEntry id="oe"><text>true</text></outputEntry>
                </rule>
              </decisionTable>
            </decision>
            """
                .formatted(entry);

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).isEmpty();
    assertThat(taskMessages(conversion.result())).containsOnlyKeys("entry");
    assertThat(textOf(conversion.model(), "entry")).isEqualTo(entry);
  }

  @Test
  void shouldKeepTaskWhenInputFilterUsesImplicitItem() {
    String drd =
        provider("Base", "item")
            + """
            <decision id="Top" name="Top">
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <decisionTable id="table" hitPolicy="FIRST">
                <input id="i"><inputExpression id="ie"><text>items</text></inputExpression></input>
                <output id="o" name="top" typeRef="boolean"/>
                <rule id="r">
                  <inputEntry id="entry"><text>?[item > 0]</text></inputEntry>
                  <outputEntry id="oe"><text>true</text></outputEntry>
                </rule>
              </decisionTable>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("entry");
    assertThat(textOf(conversion.model(), "entry")).isEqualTo("?[item > 0]");
  }

  @Test
  void shouldKeepTaskWhenFilterReferenceMayResolveToItemContextField() {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>items[limit > 0]</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("items[limit > 0]");
  }

  @Test
  void shouldKeepTaskWhenFilterPredicateContainsRangeAndItemField() {
    String expression = "items[item in 0..10 and limit > 0]";
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression);

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "items /* note */ [item > 0]",
        "items[item > 0 /* .. */]",
        "items[item > 0 and \"/* .. */\" = \"/* .. */\"]"
      })
  void shouldKeepTaskWhenCommentsOrLiteralsContainFilterSyntax(String expression) {
    String drd =
        provider("Base", "item")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression);

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression);
  }

  @ParameterizedTest
  @ValueSource(strings = {"items // note\n [item > 0]", "items[item > 0 // ..\n]"})
  void shouldKeepTaskWhenLineCommentsObscureFilterSyntax(String expression) {
    String drd =
        provider("Base", "item")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression);

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression);
  }

  @Test
  void shouldNotRewriteReferenceInsideBlockComment() {
    String expression = "1 /* item */";
    String drd =
        provider("Base", "item")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression);

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).isEmpty();
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression);
  }

  @Test
  void shouldRewriteReferenceAfterLineComment() {
    String expression = "1 // /*\n + limit";
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression);

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression.replace("limit", "Base"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "\"/*\" + item + \"*/\"",
        "`region/*` + item + `code*/`",
        "\"//\" + item + \"//\"",
        "`region//` + item + `code//`"
      })
  void shouldRewriteReferenceWhenCommentMarkersAreQuoted(String expression) {
    String drd =
        provider("Base", "item")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression);

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression.replace("item", "Base"));
  }

  @Test
  void shouldKeepTaskWhenFilterBoundaryIsAmbiguousForHalfOpenRange() {
    String drd =
        provider("Base", "item")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>items[item in [0..10)]</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("items[item in [0..10)]");
  }

  @Test
  void shouldKeepTaskWhenFilterItemShadowsProviderBindingWithoutExplicitUse() {
    String drd =
        providerWithVariable("Base", "limit", "item")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>items[limit > 0]</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("items[limit > 0]");
  }

  @Test
  void shouldKeepTaskWhenBacktickContextKeyContainsRangeOperator() {
    String drd =
        provider("Base", "item")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>items[`region..code` = "x" and item > 0]</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le"))
        .isEqualTo("items[`region..code` = \"x\" and item > 0]");
  }

  @Test
  void shouldKeepTaskWhenBacktickContextKeyContainsFilterDelimiter() {
    String drd =
        provider("Base", "item")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>items[`region]..code` = "x" and item > 0]</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le"))
        .isEqualTo("items[`region]..code` = \"x\" and item > 0]");
  }

  @Test
  void shouldRewriteItemUsedAsRangeBound() {
    String drd =
        provider("Base", "item")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>items[0..item]</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("items[0..Base]");
  }

  @Test
  void shouldRewriteReferenceWhenFilterContainsEmptyLists() {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>count(items[[] = []]) + limit</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("count(items[[] = []]) + Base");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "for x in [limit] return x",
        "if true then [limit] else []",
        "if true then [] else [limit]",
        "for x in [] return [limit]",
        "some x in [1] satisfies [limit] = [x]",
        "if [limit] = [] then 1 else 2",
        "[] = [] and [limit] = [] or [limit] = []",
        "1 between [limit][1] and [limit][1]",
        "count(items[label = \"x\"]) + limit"
      })
  void shouldRewriteReferenceWhenListLiteralOrStringOperandPrecedesReference(String expression) {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression);

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(taskMessages(conversion.result())).isEmpty();
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression.replace("limit", "Base"));
  }

  /** A decision called like a FEEL keyword, such as 'true', can't be referenced by that name. */
  @Test
  void shouldKeepTaskWhenProviderNameIsFeelKeyword() {
    String drd =
        provider("true", "score")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#true"/></informationRequirement>
              <literalExpression id="le"><text>score</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("score");
  }

  /** A bare name inside a longer backtick-quoted name is not a reference and stays untouched. */
  @Test
  void shouldOnlyRewriteOutsideQuotedNames() {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>`my limit name` + limit</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("`my limit name` + Base");
  }

  /** A bare FEEL keyword is a literal, not a reference, so it can't be rewritten. */
  @Test
  void shouldKeepTaskWhenNameIsFeelKeyword() {
    String drd =
        provider("Base", "true")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>if true then 1 else 0</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("if true then 1 else 0");
  }

  /** The Camunda 8 name must not be captured by a local binding either. */
  @ParameterizedTest
  @ValueSource(
      strings = {
        "for Base in [1, 2] return limit",
        // further iterators of the same expression bind too
        "for x in [1, 2], Base in [3] return limit",
        "for x in [1],Base in [3] return limit"
      })
  void shouldKeepTaskWhenReplacementIsBoundLocally(String expression) {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(expression);

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression);
  }

  // Vertical tab and form feed are FEEL whitespace, but cannot appear in XML 1.0 text.
  private static final int[] XML_FEEL_WHITESPACE = {
    0x0009, 0x000A, 0x000D, 0x0020, 0x0085, 0x00A0, 0x1680, 0x180E, 0x2000, 0x2001, 0x2002, 0x2003,
    0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200A, 0x200B, 0x2028, 0x2029, 0x202F, 0x205F,
    0x3000, 0xFEFF
  };

  /** Each template binds the output locally; {@code %s} stands for a FEEL whitespace character. */
  static Stream<Arguments> localBindingsSeparatedByFeelWhitespace() {
    return Stream.of(
            new String[] {"limit", "for x in [1],Base%sin [3] return limit"},
            new String[] {"limit", "for%sBase in [1, 2] return limit"},
            new String[] {"limit", "for limit%sin [1, 2] return limit"},
            new String[] {"limit", "some limit%sin [1, 2] satisfies limit > 0"},
            new String[] {"limit", "function%s(limit) limit * 2"},
            new String[] {"limit", "{limit%s: 1, total: limit + 1}.total"},
            new String[] {"item", "count(%sitems[item > 0])"},
            new String[] {"item", "items[item%sin%s0..10]"})
        .flatMap(binding ->
            IntStream.of(XML_FEEL_WHITESPACE)
                .mapToObj(codePoint -> Arguments.of(binding[0], binding[1], codePoint)));
  }

  @ParameterizedTest
  @MethodSource("localBindingsSeparatedByFeelWhitespace")
  void shouldKeepTaskWhenLocalBindingUsesFeelWhitespace(
      String output, String template, int codePoint) {
    String whitespace = new String(Character.toChars(codePoint));
    String xmlWhitespace = codePoint == 0x000D ? "&#xD;" : whitespace;
    String expression = template.replace("%s", whitespace);
    String drd =
        provider("Base", output)
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>%s</text></literalExpression>
            </decision>
            """
                .formatted(template.replace("%s", xmlWhitespace));

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo(expression);
  }

  @Test
  void shouldKeepTaskWhenProviderBindingContainsDot() {
    String drd =
        """
        <decision id="Base" name="Base">
          <variable id="vBase" name="result.value"/>
          <decisionTable id="tBase">
            <input id="iBase"><inputExpression id="eBase"><text>in</text></inputExpression></input>
            <output id="oBase" name="limit" typeRef="number"/>
          </decisionTable>
        </decision>
        <decision id="Top" name="Top">
          <variable id="vTop" name="top"/>
          <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
          <literalExpression id="le"><text>limit + 1</text></literalExpression>
        </decision>
        """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("limit + 1");
  }

  /**
   * An output name with a dot would become a nested path access instead of the output key, so the
   * reference stays a task.
   */
  @Test
  void shouldKeepTaskWhenOutputNameContainsDot() {
    String drd =
        """
        <decision id="Base" name="Base">
          <decisionTable id="t_Base">
            <input id="i_Base"><inputExpression id="e_Base"><text>in</text></inputExpression></input>
            <output id="o_1" name="rate.value" typeRef="number"/>
            <output id="o_2" name="other" typeRef="string"/>
          </decisionTable>
        </decision>
        <decision id="Top" name="Top">
          <variable id="v1" name="top"/>
          <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
          <literalExpression id="le"><text>`rate.value` + 1</text></literalExpression>
        </decision>
        """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("`rate.value` + 1");
  }

  /**
   * Camunda 8 merges the results of required decisions by binding name. Another requirement whose
   * variable name equals the provider's binding makes the rewritten reference read that decision
   * instead, so the reference stays a task.
   */
  @Test
  void shouldKeepTaskWhenRequirementBindingCollides() {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Other" name="Other">
              <variable id="vo" name="Base"/>
              <decisionTable id="t_o">
                <input id="i_o"><inputExpression id="e_o"><text>in</text></inputExpression></input>
                <output id="o_o" name="other" typeRef="string"/>
              </decisionTable>
            </decision>
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <informationRequirement id="q2"><requiredDecision href="#Other"/></informationRequirement>
              <literalExpression id="le"><text>limit</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("limit");
  }

  @Test
  void shouldKeepTasksForIndirectRequirementsWithCollidingBindingsAcrossExpressions() {
    String drd =
        providerWithVariable("A", "first", "shared")
            + providerWithVariable("B", "second", "shared")
            + """
            <decision id="Middle" name="Middle">
              <variable id="vMiddle" name="middle"/>
              <informationRequirement id="qA"><requiredDecision href="#A"/></informationRequirement>
              <informationRequirement id="qB"><requiredDecision href="#B"/></informationRequirement>
              <literalExpression id="leMiddle"><text>0</text></literalExpression>
            </decision>
            <decision id="Top" name="Top">
              <variable id="vTop" name="top"/>
              <informationRequirement id="qMiddle"><requiredDecision href="#Middle"/></informationRequirement>
              <decisionTable id="tTop">
                <input id="iTop"><inputExpression id="eTop"><text>customerId</text></inputExpression></input>
                <output id="oFirst" name="firstResult" typeRef="string"/>
                <output id="oSecond" name="secondResult" typeRef="string"/>
                <rule id="rTop">
                  <inputEntry id="ieTop"><text>-</text></inputEntry>
                  <outputEntry id="oeFirst"><text>first</text></outputEntry>
                  <outputEntry id="oeSecond"><text>second</text></outputEntry>
                </rule>
              </decisionTable>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("oeFirst", "oeSecond");
    assertThat(taskMessages(conversion.result()).get("oeFirst"))
        .singleElement()
        .asString()
        .contains("make any needed requirement or reference changes manually.");
    assertThat(textOf(conversion.model(), "oeFirst")).isEqualTo("first");
    assertThat(textOf(conversion.model(), "oeSecond")).isEqualTo("second");
    assertThat(requirementsOf(conversion.model(), "Top")).containsExactly("#Middle");
  }

  /** A context key can be a string literal; it binds the name locally just the same. */
  @Test
  void shouldKeepTaskWhenNameIsStringLiteralContextKey() {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <variable id="v1" name="top"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>{&quot;limit&quot;: 1, total: limit + 1}.total</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le"))
        .isEqualTo("{\"limit\": 1, total: limit + 1}.total");
  }

  /**
   * Adding a requirement binds the provider under its Camunda 8 name. If the decision reads an
   * input variable with that name, the new binding would shadow it, so the reference stays a task.
   */
  @Test
  void shouldKeepTaskWhenAddedRequirementShadowsInputVariable() {
    String drd =
        provider("Base", "rate")
            + """
            <decision id="Middle" name="Middle">
              <variable id="vm" name="Middle"/>
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="lm"><text>rate</text></literalExpression>
            </decision>
            <decision id="Top" name="Top">
              <variable id="vt" name="Top"/>
              <informationRequirement id="q2"><requiredDecision href="#Middle"/></informationRequirement>
              <literalExpression id="le"><text>Base + rate</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    // 'Base' reads an input variable; adding Top -> Base would turn it into the decision's result
    assertThat(taskMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le")).isEqualTo("Base + rate");
    assertThat(requirementsOf(conversion.model(), "Top")).containsExactly("#Middle");
    // the direct reference in Middle is still rewritten
    assertThat(textOf(conversion.model(), "lm")).isEqualTo("Base");
  }

  /** A reference in input values is rewritten too; the requirement must not fail the conversion. */
  @Test
  void shouldRewriteReferenceInInputValues() {
    String drd =
        provider("A", "x")
            + """
            <decision id="B" name="B">
              <variable id="vb" name="B"/>
              <decisionTable id="tb">
                <input id="ib"><inputExpression id="eb"><text>in</text></inputExpression><inputValues id="iv"><text>x</text></inputValues></input>
                <output id="ob" name="b"/>
              </decisionTable>
            </decision>
            <decision id="Top" name="Top">
              <variable id="vt" name="Top"/>
              <informationRequirement id="q1"><requiredDecision href="#A"/></informationRequirement>
              <informationRequirement id="q2"><requiredDecision href="#B"/></informationRequirement>
              <literalExpression id="lt"><text>B</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).containsOnlyKeys("iv");
    assertThat(textOf(conversion.model(), "iv")).isEqualTo("A");
    assertThat(requirementsOf(conversion.model(), "B")).containsExactly("#A");
  }

  /** New information requirements follow extension elements in the schema. */
  @Test
  void shouldInsertRequirementAfterExtensionElements() {
    String drd =
        provider("A", "x")
            + """
            <decision id="B" name="B">
              <description>doc</description>
              <extensionElements><custom xmlns="http://example.com"/></extensionElements>
              <variable id="vb" name="B"/>
              <literalExpression id="le"><text>x + 1</text></literalExpression>
            </decision>
            <decision id="Top" name="Top">
              <variable id="vt" name="Top"/>
              <informationRequirement id="q1"><requiredDecision href="#A"/></informationRequirement>
              <informationRequirement id="q2"><requiredDecision href="#B"/></informationRequirement>
              <literalExpression id="lt"><text>B</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(childNamesOf(conversion.model(), "B"))
        .containsExactly(
            "description",
            "extensionElements",
            "variable",
            "informationRequirement",
            "literalExpression");
  }

  /** New information requirements precede knowledge and authority requirements in the schema. */
  @Test
  void shouldInsertRequirementBeforeKnowledgeAndAuthorityRequirements() {
    String drd =
        provider("A", "x")
            + """
            <decision id="B" name="B">
              <variable id="vb" name="B"/>
              <knowledgeRequirement id="kr"><requiredKnowledge href="#K"/></knowledgeRequirement>
              <authorityRequirement id="ar"><requiredAuthority href="#Auth"/></authorityRequirement>
              <literalExpression id="le"><text>x + 1</text></literalExpression>
            </decision>
            <decision id="Top" name="Top">
              <variable id="vt" name="Top"/>
              <informationRequirement id="q1"><requiredDecision href="#A"/></informationRequirement>
              <informationRequirement id="q2"><requiredDecision href="#B"/></informationRequirement>
              <literalExpression id="lt"><text>B</text></literalExpression>
            </decision>
            """;

    Conversion conversion = convert(drd);

    assertThat(childNamesOf(conversion.model(), "B"))
        .containsExactly(
            "variable",
            "informationRequirement",
            "knowledgeRequirement",
            "authorityRequirement",
            "literalExpression");
  }

  /**
   * A long string literal must not overflow the stack while literals are skipped: a {@code
   * StackOverflowError} isn't caught and would abort the whole conversion.
   */
  @Test
  void shouldReportReferenceNextToLongStringLiteral() {
    String drd =
        provider("Base", "limit")
            + """
            <decision id="Top" name="Top">
              <informationRequirement id="q1"><requiredDecision href="#Base"/></informationRequirement>
              <literalExpression id="le"><text>limit + "%s"</text></literalExpression>
            </decision>
            """
                .formatted("x".repeat(100_000));

    Conversion conversion = convert(drd);

    assertThat(reviewMessages(conversion.result())).containsOnlyKeys("le");
    assertThat(textOf(conversion.model(), "le"))
        .isEqualTo("Base + \"%s\"".formatted("x".repeat(100_000)));
  }

  private static String provider(String id, String outputName) {
    return """
    <decision id="%1$s" name="%1$s">
      <decisionTable id="t_%1$s">
        <input id="i_%1$s"><inputExpression id="e_%1$s"><text>in</text></inputExpression></input>
        <output id="o_%1$s" name="%2$s" typeRef="string"/>
      </decisionTable>
    </decision>
    """
        .formatted(id, outputName);
  }

  private static String providerWithVariable(String id, String outputName, String variableName) {
    return """
    <decision id="%1$s" name="%1$s">
      <variable id="v_%1$s" name="%3$s"/>
      <decisionTable id="t_%1$s">
        <input id="i_%1$s"><inputExpression id="e_%1$s"><text>in</text></inputExpression></input>
        <output id="o_%1$s" name="%2$s" typeRef="string"/>
      </decisionTable>
    </decision>
    """
        .formatted(id, outputName, variableName);
  }

  private static DiagramCheckResult check(String decisions) {
    return convert(decisions).result();
  }

  /** The converted model. Printing it validates the result against the DMN schema. */
  private static Conversion convert(String decisions) {
    DmnModelInstance model = model(decisions);
    io.camunda.migration.diagram.converter.DiagramConverter converter =
        DiagramConverterFactory.getInstance().get();
    DiagramCheckResult result =
        converter.check("test.dmn", model, ConverterPropertiesFactory.getInstance().get());
    converter.printXml(model.getDocument(), false, new java.io.StringWriter());
    return new Conversion(result, model);
  }

  private record Conversion(DiagramCheckResult result, DmnModelInstance model) {}

  private static DmnModelInstance model(String decisions) {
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

  /** The content of the {@code text} child of the element with the given id. */
  private static String textOf(DmnModelInstance model, String elementId) {
    return byId(model, elementId).getChildElements().stream()
        .filter(c -> "text".equals(c.getLocalName()))
        .findFirst()
        .orElseThrow()
        .getTextContent();
  }

  /** The hrefs of the decision's requirements, in document order. */
  private static List<String> requirementsOf(DmnModelInstance model, String decisionId) {
    return byId(model, decisionId).getChildElements().stream()
        .filter(c -> "informationRequirement".equals(c.getLocalName()))
        .flatMap(r -> r.getChildElements().stream())
        .filter(c -> "requiredDecision".equals(c.getLocalName()))
        .map(c -> c.getAttribute("href"))
        .toList();
  }

  /** The local names of the element's children, in document order. */
  private static List<String> childNamesOf(DmnModelInstance model, String elementId) {
    return byId(model, elementId).getChildElements().stream()
        .map(org.camunda.bpm.model.xml.instance.DomElement::getLocalName)
        .toList();
  }

  private static org.camunda.bpm.model.xml.instance.DomElement byId(
      DmnModelInstance model, String id) {
    org.camunda.bpm.model.xml.instance.DomElement element = model.getDocument().getElementById(id);
    assertThat(element).as("element '%s'", id).isNotNull();
    return element;
  }

  /** Required-decision findings of any severity, grouped by the element they are reported on. */
  private static Map<String, List<String>> findings(String decisions) {
    return findings(check(decisions));
  }

  private static Map<String, List<String>> findings(DiagramCheckResult result) {
    return messagesByElement(result, m -> LINK.equals(m.getLink()));
  }

  /** Findings the conversion already fixed. */
  private static Map<String, List<String>> reviewMessages(DiagramCheckResult result) {
    return messagesByElement(
        result, m -> LINK.equals(m.getLink()) && m.getSeverity() == Severity.REVIEW);
  }

  private static Map<String, List<String>> taskMessages(String decisions) {
    return taskMessages(check(decisions));
  }

  /** Findings that still need manual work. */
  private static Map<String, List<String>> taskMessages(DiagramCheckResult result) {
    return messagesByElement(
        result, m -> LINK.equals(m.getLink()) && m.getSeverity() == Severity.TASK);
  }

  private static Map<String, List<String>> messagesByElement(
      DiagramCheckResult result, java.util.function.Predicate<ElementCheckMessage> filter) {
    return result.getResults().stream()
        .filter(r -> r.getMessages().stream().anyMatch(filter))
        .collect(
            Collectors.toMap(
                DiagramCheckResult.ElementCheckResult::getElementId,
                r ->
                    r.getMessages().stream()
                        .filter(filter)
                        .map(ElementCheckMessage::getMessage)
                        .toList()));
  }
}
