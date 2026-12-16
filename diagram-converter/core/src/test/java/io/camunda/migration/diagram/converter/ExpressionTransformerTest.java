/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformationResult;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.camunda.feel.api.EvaluationResult;
import org.camunda.feel.api.FeelEngineApi;
import org.camunda.feel.api.FeelEngineBuilder;
import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

public class ExpressionTransformerTest {
  private static final ObjectMapper JSON_MAPPER = new ObjectMapper();
  private static final FeelEngineApi FEEL_ENGINE = FeelEngineBuilder.forJava().build();

  @Test
  void shouldConvertDeeplyNestedConditionalOperators() {
    String source = "1";
    String expected = "1";
    for (int i = 31; i >= 0; i--) {
      source = "condition" + i + " ? " + source + " : 2";
      expected = "if condition" + i + " then " + expected + " else 2";
    }

    assertThat(ExpressionTransformer.transformToFeel("Test", "${" + source + "}").result())
        .isEqualTo("=" + expected);
    assertThat(ExpressionTransformer.transformToFeelDmn("Test", "${" + source + "}").result())
        .isEqualTo(expected);
  }

  @Test
  void shouldConvertLongConditionalChainsInLinearTime() {
    int depth = 20_000;
    String trueBranchChain = "items[" + "a ? ".repeat(depth) + "1" + " : 2".repeat(depth) + "]";
    String elseBranchChain = "a ? 1 : ".repeat(depth) + "2";

    assertTimeoutPreemptively(
        Duration.ofSeconds(10),
        () -> {
          assertThat(
                  ExpressionTransformer.transformToFeelDmn("Test", "${" + trueBranchChain + "}")
                      .result())
              .isEqualTo(
                  "items[" + "if a then ".repeat(depth) + "2" + " else 3".repeat(depth) + "]");
          assertThat(
                  ExpressionTransformer.transformToFeel("Test", "${" + elseBranchChain + "}")
                      .result())
              .isEqualTo("=" + "if a then 1 else ".repeat(depth) + "2");
        });
  }

  @Test
  void shouldConvertGroupedConditionalSubscriptsWithoutQuadraticAllocation() {
    int depth = 20_000;
    String source =
        "items[" + "a ? (".repeat(depth - 1) + "a ? 0" + " : 1)".repeat(depth - 1) + " : 1]";
    String expected =
        "items["
            + "if a then (".repeat(depth - 1)
            + "if a then 1"
            + " else 2)".repeat(depth - 1)
            + " else 2]";

    assertTimeoutPreemptively(
        Duration.ofSeconds(10), () -> assertThat(transformToFeelDmn(source)).isEqualTo(expected));
  }

  @TestFactory
  Stream<DynamicTest> shouldConvertDeeplyNestedGroupsInLinearTime() {
    int depth = 50_000;
    String open = "(".repeat(depth);
    String close = ")".repeat(depth);
    return Stream.of(
            new String[] {"groups", open + "a" + close, open + "a" + close},
            new String[] {
              "conditional in groups",
              open + "a ? b : c" + close,
              open + "if a then b else c" + close
            },
            new String[] {
              "negated groups", "!(".repeat(depth) + "a" + close, "not(".repeat(depth) + "a" + close
            },
            new String[] {"negations", "!".repeat(depth) + "a", "not(".repeat(depth) + "a" + close},
            new String[] {
              "grouped constant index",
              "items[a ? " + open + "1" + close + " : 0]",
              "items[if a then 2 else 1]"
            },
            new String[] {
              "signed constant index",
              "items[a ? " + "-".repeat(depth) + "1 : 0]",
              "items[if a then 2 else 1]"
            })
        .map(testCase ->
            DynamicTest.dynamicTest(
                testCase[0],
                () ->
                    assertTimeoutPreemptively(
                        Duration.ofSeconds(10),
                        () -> assertThat(transformToFeelDmn(testCase[1])).isEqualTo(testCase[2]))));
  }

  private static String transformToFeelDmn(String expression) {
    return ExpressionTransformer.transformToFeelDmn("Test", "${" + expression + "}").result();
  }

  private static ExpressionTestBuilder expressionToFeel(String expression) {
    return new ExpressionTestBuilder(expression, TransformationType.feel);
  }

  private static ExpressionTestBuilder expressionToFeelDmn(String expression) {
    return new ExpressionTestBuilder(expression, TransformationType.feelDmn);
  }

  private static ExpressionTestBuilder expressionToJobType(String expression) {
    return new ExpressionTestBuilder(expression, TransformationType.jobType);
  }

  @TestFactory
  public Stream<DynamicContainer> shouldResolveExpression() {
    return Stream.of(
            expressionToFeel("").isMappedTo("=null"),
            expressionToFeel("${someVariable}").isMappedTo("=someVariable"),
            expressionToFeel("someStaticValue").isMappedTo("someStaticValue"),
            expressionToFeel("\"inputValue\"").isMappedTo("\"inputValue\""),
            expressionToFeel("\"outputValue\"").isMappedTo("\"outputValue\""),
            expressionToFeel("${var.innerField}").isMappedTo("=var.innerField"),
            expressionToFeel("hello-${World}")
                .isMappedTo("hello-${World}")
                .hasUnsupportedSyntax(true),
            expressionToFeel("#{x}").isMappedTo("=x"),
            expressionToFeel("${x}").isMappedTo("=x"),
            expressionToFeel("#{x>5}").isMappedTo("=x>5"),
            expressionToFeel("#{x gt 5}").isMappedTo("=x > 5"),
            expressionToFeel("#{x < 5}").isMappedTo("=x < 5"),
            expressionToFeel("#{x lt 5}").isMappedTo("=x < 5"),
            expressionToFeel("#{x==5}").isMappedTo("=x=5"),
            expressionToFeel("#{x!=5}").isMappedTo("=x!=5"),
            expressionToFeel("#{x eq 5}").isMappedTo("=x = 5"),
            expressionToFeel("#{x ne 5}").isMappedTo("=x != 5"),
            expressionToFeel("#{x == \"test\"}").isMappedTo("=x = \"test\""),
            expressionToFeel("#{true}").isMappedTo("=true"),
            expressionToFeel("${false}").isMappedTo("=false"),
            expressionToFeel("#{!x}").isMappedTo("=not(x)"),
            expressionToFeel("${!x and y}").isMappedTo("=not(x) and y"),
            expressionToFeel("${!(x and y)}").isMappedTo("=not(x and y)"),
            expressionToFeel("#{!true}").isMappedTo("=not(true)"),
            expressionToFeel("#{not(x>5)}").isMappedTo("=not(x>5)"),
            expressionToFeel("${not x}").isMappedTo("=not(x)"),
            expressionToFeel("#{x && y}").isMappedTo("=x and y"),
            expressionToFeel("#{x and y}").isMappedTo("=x and y"),
            expressionToFeel("#{x || y}").isMappedTo("=x or y"),
            expressionToFeel("#{x or y}").isMappedTo("=x or y"),
            expressionToFeel("#{customer.name}").isMappedTo("=customer.name"),
            expressionToFeel("#{customer.address[\"street\"]}")
                .isMappedTo("=customer.address.street"),
            expressionToFeel("#{customer.address['street']}")
                .isMappedTo("=customer.address.street"),
            expressionToFeel("#{customer.orders[1]}").isMappedTo("=customer.orders[2]"),
            expressionToFeel("${trackingItem.prop(\"trackingItemId\").stringValue()}")
                .isMappedTo("=trackingItem.trackingItemId")
                .hasMethodInvocation(false),
            expressionToFeel("${order.then.prop('x').stringValue()}")
                .isMappedTo("${order.then.prop('x').stringValue()}")
                .hasMethodInvocation(true),
            expressionToFeel("${in.prop('x')}")
                .isMappedTo("${in.prop('x')}")
                .hasMethodInvocation(true),
            expressionToFeel(
                    "${S('[{ \"partnerDocType\": \"some Value\", \"internalDocType\": \"123\" }]')}")
                .isMappedTo("=[{\"partnerDocType\":\"some Value\",\"internalDocType\":\"123\"}]")
                .hasMethodInvocation(false),
            expressionToFeel("${S(json)}").isMappedTo("${S(json)}").hasMethodInvocation(true),
            expressionToFeel("${S('not json')}")
                .isMappedTo("${S('not json')}")
                .hasMethodInvocation(true),
            expressionToFeel("${S('{\"value\":\"\\n\"}')}")
                .isMappedTo("${S('{\"value\":\"\\n\"}')}")
                .hasMethodInvocation(true),
            expressionToFeel("${'S()'}").isMappedTo("=\"S()\"").hasMethodInvocation(false),
            expressionToFeel("${'obj.call()'}")
                .isMappedTo("=\"obj.call()\"")
                .hasMethodInvocation(false),
            expressionToFeel("${\"O'Brien\"}")
                .isMappedTo("=\"O'Brien\"")
                .hasMethodInvocation(false),
            expressionToFeel("${'a}b'}").isMappedTo("=\"a}b\""),
            expressionToFeel("#{\"a}b\"}").isMappedTo("=\"a}b\""),
            expressionToFeel("${'a\\'}b'}").isMappedTo("=\"a'}b\""),
            expressionToFeel("${'O\"Brien'}")
                .isMappedTo("=\"O\\\"Brien\"")
                .hasMethodInvocation(false),
            expressionToFeel("prefix ${S('{\"n\":1}')}")
                .isMappedTo("prefix ${S('{\"n\":1}')}")
                .hasMethodInvocation(true),
            expressionToFeel("prefix\" ${'value'}")
                .isMappedTo("=\"prefix\\\" \" + \"value\"")
                .hasMethodInvocation(false),
            expressionToFeel("${a} - ${b} ").isMappedTo("${a} - ${b} ").hasUnsupportedSyntax(true),
            expressionToFeel("count: ${trackingItem.prop('count')}")
                .isMappedTo("count: ${trackingItem.prop('count')}")
                .hasUnsupportedSyntax(true),
            expressionToFeel("${a}${trackingItem.prop(\"count\")}")
                .isMappedTo("${a}${trackingItem.prop(\"count\")}")
                .hasUnsupportedSyntax(true),
            expressionToFeel("id: ${trackingItem.prop('id').stringValue()}")
                .isMappedTo("=\"id: \" + trackingItem.id")
                .hasUnsupportedSyntax(false),
            expressionToFeel("prefix\" ${S('{\"n\":1}')}")
                .isMappedTo("prefix\" ${S('{\"n\":1}')}")
                .hasUnsupportedSyntax(true),
            expressionToFeel("${a}${S('[1]')}")
                .isMappedTo("${a}${S('[1]')}")
                .hasMethodInvocation(true)
                .hasUnsupportedSyntax(true),
            expressionToFeel("${customer[\"empty\"] gt 1}").isMappedTo("=customer.empty > 1"),
            expressionToFeel("${!customer['not'] && customer['x'] eq 1}")
                .isMappedTo("=not(customer.not) and customer.x = 1"),
            expressionToFeel("${customer['and'] ne 1}").isMappedTo("=customer.`and` != 1"),
            expressionToFeel("${execution.getVariable(\"a b\") gt 1}").isMappedTo("=`a b` > 1"),
            expressionToFeel("${execution.getVariable('x`y')}")
                .isMappedTo("${execution.getVariable('x`y')}")
                .hasUnsupportedSyntax(true),
            expressionToFeel("${'a\\\\\nb'}")
                .isMappedTo("${'a\\\\\nb'}")
                .hasUnsupportedSyntax(true),
            expressionToFeel("${'a\\\\\"b'}")
                .isMappedTo("${'a\\\\\"b'}")
                .hasUnsupportedSyntax(true),
            expressionToFeel("a\\\tb ${x}").isMappedTo("a\\\tb ${x}").hasUnsupportedSyntax(true),
            expressionToFeel(spinJuelExpression("{\"value\":\"a\\\\\\nb\"}"))
                .isMappedTo(spinJuelExpression("{\"value\":\"a\\\\\\nb\"}"))
                .hasMethodInvocation(true),
            expressionToFeel(spinJuelExpression("{\"a\\\"b\":1}"))
                .isMappedTo(spinJuelExpression("{\"a\\\"b\":1}"))
                .hasMethodInvocation(true),
            expressionToFeel(spinJuelExpression("{\"outer\":[{\"a\\\\b\":1}]}"))
                .isMappedTo(spinJuelExpression("{\"outer\":[{\"a\\\\b\":1}]}"))
                .hasMethodInvocation(true),
            expressionToFeel("\n    ${a}\n  ").isMappedTo("=a"),
            expressionToFeel("\n  #{a} ${b}\n")
                .isMappedTo("\n  #{a} ${b}\n")
                .hasUnsupportedSyntax(true),
            expressionToFeel("${customer[\"O'Brien\"] + order.getPriority()}")
                .isMappedTo("${customer[\"O'Brien\"] + order.getPriority()}")
                .hasMethodInvocation(true),
            expressionToFeel("${customer[\"O'Brien\"]}")
                .isMappedTo("=customer.`O'Brien`")
                .hasMethodInvocation(false)
                .hasUnsupportedSyntax(false),
            expressionToFeel("${!customer['is active'] && customer['a gt b'] == 'x'}")
                .isMappedTo("=not(customer.`is active`) and customer.`a gt b` = \"x\""),
            expressionToFeel("${customer['1st']}").isMappedTo("=customer.`1st`"),
            expressionToFeel("${customer['a\\\\'] + customer['execution.id']}")
                .isMappedTo("=customer.`a\\` + customer.`execution.id`")
                .hasMethodInvocation(false)
                .hasUsedExecution(false),
            expressionToFeel("${customer['a\\\\'].getName()}")
                .isMappedTo("${customer['a\\\\'].getName()}")
                .hasMethodInvocation(true),
            expressionToFeel("${customer['x`y']}")
                .isMappedTo("${customer['x`y']}")
                .hasMethodInvocation(false)
                .hasUnsupportedSyntax(true),
            expressionToFeel("${customer['']}")
                .isMappedTo("${customer['']}")
                .hasUnsupportedSyntax(true),
            expressionToFeel("${customer['a\\x']}")
                .isMappedTo("${customer['a\\x']}")
                .hasUnsupportedSyntax(true),
            expressionToFeel("${'a\u0001b'}")
                .isMappedTo("${'a\u0001b'}")
                .hasUnsupportedSyntax(true),
            expressionToFeel("a\u0001b ${x}")
                .isMappedTo("a\u0001b ${x}")
                .hasUnsupportedSyntax(true),
            expressionToFeel("${'a\tb'}").isMappedTo("=\"a\\tb\"").hasUnsupportedSyntax(false),
            expressionToFeel("prefix ${x")
                .isMappedTo("prefix ${x")
                .hasMethodInvocation(false)
                .hasUnsupportedSyntax(true),
            expressionToFeel("${S('{\"value\":\"\\\\u0000\"}')}")
                .isMappedTo("${S('{\"value\":\"\\\\u0000\"}')}")
                .hasMethodInvocation(true),
            expressionToFeel("${S('{\"\\\\u0000\":\"value\"}')}")
                .isMappedTo("${S('{\"\\\\u0000\":\"value\"}')}")
                .hasMethodInvocation(true),
            expressionToFeel("${\"O'Brien\" + order.getPriority()}")
                .isMappedTo("${\"O'Brien\" + order.getPriority()}")
                .hasMethodInvocation(true),
            expressionToFeel("${'execution.id'}")
                .isMappedTo("=\"execution.id\"")
                .hasUsedExecution(false),
            expressionToFeel("${'execution.getVariable' + order.getPriority()}")
                .isMappedTo("${'execution.getVariable' + order.getPriority()}")
                .hasMethodInvocation(true)
                .hasUsedExecution(false),
            expressionToFeel(
                    spinJuelExpression(
                        "{\"value\":\"obj.call() and execution.id and \\\"quoted\\\" and C:\\\\tmp\"}"))
                .isMappedTo(
                    "={\"value\":\"obj.call() and execution.id and \\\"quoted\\\" and C:\\\\tmp\"}")
                .hasMethodInvocation(false)
                .hasUsedExecution(false),
            expressionToFeel(
                    "${S('{\"nested\":[0.0000001,{\"large\":123456789012345678901234567890.123456789}]}')}")
                .isMappedTo(
                    "={\"nested\":[0.0000001,{\"large\":123456789012345678901234567890.123456789}]}"),
            expressionToFeel("${S('{\"nested\":{\"large\":1e1001}}')}")
                .isMappedTo("${S('{\"nested\":{\"large\":1e1001}}')}")
                .hasMethodInvocation(true),
            expressionToFeel("${S('{\"nested\":{\"small\":1e-1001}}')}")
                .isMappedTo("${S('{\"nested\":{\"small\":1e-1001}}')}")
                .hasMethodInvocation(true),
            expressionToFeel("${not empty x}").isMappedTo("=not(x=null)"),
            expressionToFeel("${empty donut}").isMappedTo("=donut=null"),
            expressionToFeel("${empty x?'a':'b'}").isMappedTo("=if x=null then \"a\" else \"b\""),
            expressionToFeel("${!empty donut}").isMappedTo("=not(donut=null)"),
            expressionToFeel("${flag?'a':'b'}").isMappedTo("=if flag then \"a\" else \"b\""),
            expressionToFeel("${!flag?'a':'b'}").isMappedTo("=if not(flag) then \"a\" else \"b\""),
            expressionToFeel("${not flag?'a':'b'}")
                .isMappedTo("=if not(flag) then \"a\" else \"b\""),
            expressionToFeel("${empty donut || coffee}").isMappedTo("=donut=null or coffee"),
            expressionToFeel("${not empty donut || coffee}")
                .isMappedTo("=not(donut=null) or coffee"),
            expressionToFeel("${not(empty donut || coffee)}")
                .isMappedTo("=not(donut=null or coffee)"),
            expressionToFeel("${execution.getVariable(\"a\")}").isMappedTo("=a"),
            expressionToFeel("${execution.getVariable('a')}").isMappedTo("=a"),
            expressionToFeel("${execution.getVariable(\"a\") + execution.getVariable(\"b\")}")
                .isMappedTo("=a + b"),
            expressionToFeel("${execution.getVariable(\"a\").equals(execution.getVariable(\"b\"))}")
                .isMappedTo("${execution.getVariable(\"a\").equals(execution.getVariable(\"b\"))}")
                .hasMethodInvocation(true),
            expressionToFeel("${execution.getVariable(\"a\") == \"x\"}").isMappedTo("=a = \"x\""),
            expressionToFeel("${execution[\"getVariable\"](\"a\")}").isMappedTo("=a"),
            expressionToFeel("${execution['getVariable']('my-var')}").isMappedTo("=`my-var`"),
            expressionToFeel("${execution[\"getVariable\"](\"a\").size()}")
                .isMappedTo("${execution[\"getVariable\"](\"a\").size()}")
                .hasMethodInvocation(true),
            expressionToFeel("${execution[\"hasVariable\"](\"a\")}")
                .isMappedTo("${execution[\"hasVariable\"](\"a\")}")
                .hasUsedExecution(true)
                .hasMethodInvocation(true),
            expressionToFeel("Say \"${name}\"")
                .isMappedTo("Say \"${name}\"")
                .hasUnsupportedSyntax(true),
            expressionToFeel("C:\\dir\\${name}")
                .isMappedTo("C:\\dir\\${name}")
                .hasUnsupportedSyntax(true),
            expressionToFeel("Say \"${bean.getX()}\"")
                .isMappedTo("Say \"${bean.getX()}\"")
                .hasMethodInvocation(true),
            expressionToFeel("Path \\${bean.getX()}")
                .isMappedTo("Path \\${bean.getX()}")
                .hasMethodInvocation(true),
            expressionToFeel("${execution.getVariable(\"my-var\")}").isMappedTo("=`my-var`"),
            expressionToFeel("${execution.getVariable(\"not\")}").isMappedTo("=`not`"),
            expressionToFeel("${execution.getVariable(\"a\\\"b\")}")
                .isMappedTo("${execution.getVariable(\"a\\\"b\")}")
                .hasMethodInvocation(true),
            expressionToFeel("${execution.getVariable(\"\")}")
                .isMappedTo("${execution.getVariable(\"\")}")
                .hasMethodInvocation(true),
            expressionToFeel("${execution.getVariable(variableName)}")
                .isMappedTo("${execution.getVariable(variableName)}")
                .hasMethodInvocation(true),
            expressionToFeel("${execution.getVariable(\"a\") + execution.getVariable(b)}")
                .isMappedTo("${execution.getVariable(\"a\") + execution.getVariable(b)}")
                .hasMethodInvocation(true),
            expressionToFeel("${myexecution.getVariable(\"a\")}")
                .isMappedTo("${myexecution.getVariable(\"a\")}")
                .hasMethodInvocation(true),
            expressionToFeel("${ctx.execution.getVariable(\"a\")}")
                .isMappedTo("${ctx.execution.getVariable(\"a\")}")
                .hasMethodInvocation(true),
            expressionToFeel("${execution.getVariable(\"a\").size()}")
                .isMappedTo("${execution.getVariable(\"a\").size()}")
                .hasUsedExecution(false)
                .hasMethodInvocation(true),
            expressionToFeel("#{execution.getVariable(\"a\").size()}")
                .isMappedTo("#{execution.getVariable(\"a\").size()}")
                .hasUsedExecution(false)
                .hasMethodInvocation(true),
            expressionToFeel("size: ${execution.getVariable(\"a\").size()}")
                .isMappedTo("size: ${execution.getVariable(\"a\").size()}")
                .hasMethodInvocation(true),
            expressionToFeel("${execution.getVariable('x`y').foo()}")
                .isMappedTo("${execution.getVariable('x`y').foo()}")
                .hasUsedExecution(false)
                .hasMethodInvocation(true),
            expressionToFeel("${a` + b.foo() + `c}")
                .isMappedTo("${a` + b.foo() + `c}")
                .hasUnsupportedSyntax(true)
                .hasMethodInvocation(true),
            expressionToFeel("${a` + execution.id + `c}")
                .isMappedTo("${a` + execution.id + `c}")
                .hasUnsupportedSyntax(true)
                .hasUsedExecution(true),
            expressionToFeel("${`a b`}").isMappedTo("${`a b`}").hasUnsupportedSyntax(true),
            expressionToFeel("${a` + 'x' + `b}")
                .isMappedTo("${a` + 'x' + `b}")
                .hasUnsupportedSyntax(true),
            expressionToFeel("${custom.execution.getVariable('x')}")
                .isMappedTo("${custom.execution.getVariable('x')}")
                .hasUsedExecution(true)
                .hasMethodInvocation(true),
            expressionToFeel("${execution.getVariable( 'a' ) gt 1}").isMappedTo("=a > 1"),
            expressionToFeel("${customer[\"a'b\"] + execution.id}")
                .isMappedTo("${customer[\"a'b\"] + execution.id}")
                .hasUsedExecution(true),
            expressionToFeel("${custom.execution.getVariable('x').foo()}")
                .isMappedTo("${custom.execution.getVariable('x').foo()}")
                .hasMethodInvocation(true),
            expressionToFeel("p ${execution.getVariable(\"a\")} ${execution.id}")
                .isMappedTo("p ${execution.getVariable(\"a\")} ${execution.id}")
                .hasUsedExecution(true)
                .hasMethodInvocation(false),
            expressionToFeel("${execution.getProcessInstanceId()}")
                .isMappedTo("${execution.getProcessInstanceId()}")
                .hasUsedExecution(true)
                .hasMethodInvocation(true),
            expressionToFeel("${execution.hasVariable('whatever')}")
                .isMappedTo("${execution.hasVariable('whatever')}")
                .hasUsedExecution(true),
            expressionToFeel("#{execution.hasVariable('whatever')}")
                .isMappedTo("#{execution.hasVariable('whatever')}")
                .hasUsedExecution(true),
            expressionToFeel("${myexecutionContext.isSpecial()}")
                .isMappedTo("${myexecutionContext.isSpecial()}")
                .hasUsedExecution(false)
                .hasMethodInvocation(true),
            expressionToFeel("#{order.getPriority()}")
                .isMappedTo("#{order.getPriority()}")
                .hasMethodInvocation(true),
            expressionToFeel("Priority: ${order.getPriority()}")
                .isMappedTo("Priority: ${order.getPriority()}")
                .hasMethodInvocation(true),
            expressionToFeel("${var.getSomething()}")
                .isMappedTo("${var.getSomething()}")
                .hasMethodInvocation(true),
            expressionToFeel("${!dauerbuchungVoat21Ids.isEmpty()}")
                .isMappedTo("${!dauerbuchungVoat21Ids.isEmpty()}")
                .hasMethodInvocation(true),
            expressionToFeel("${!dauerbuchungVoat21Ids.contains(\"someText\")}")
                .isMappedTo("${!dauerbuchungVoat21Ids.contains(\"someText\")}")
                .hasMethodInvocation(true),
            expressionToFeel("${input > 5.5}").hasMethodInvocation(false),
            expressionToFeel("${input != ''}").isMappedTo("=input != \"\""),
            expressionToFeel("${input != 'what the F***'}")
                .isMappedTo("=input != \"what the F***\""),
            expressionToFeel("${array[index]}").isMappedTo("=array[index]"),
            expressionToFeel(
                    "${validation ? \"service_and_location_onboarding_dry_run\" : \"service_and_location_onboarding\"}")
                .isMappedTo(
                    "=if validation then \"service_and_location_onboarding_dry_run\" else \"service_and_location_onboarding\""),
            expressionToFeel("${x > 5 && y ? 'a' : 'b'}")
                .isMappedTo("=if x > 5 and y then \"a\" else \"b\""),
            expressionToFeel("${a ? b ? 1 : 2 : c ? 3 : 4}")
                .isMappedTo("=if a then if b then 1 else 2 else if c then 3 else 4"),
            expressionToFeel("${(x ? 1 : 2) + 3}").isMappedTo("=(if x then 1 else 2) + 3"),
            expressionToFeel("${x ? \"a?b\" : \"c:d\"}")
                .isMappedTo("=if x then \"a?b\" else \"c:d\""),
            expressionToFeel("${empty 'a:b'}").isMappedTo("=\"a:b\"=null"),
            expressionToFeel("${empty 'a?b'}").isMappedTo("=\"a?b\"=null"),
            expressionToFeel("${enabled ? values[flag ? i : j] : 0}")
                .isMappedTo("=if enabled then values[if flag then i else j] else 0"),
            expressionToFeel("${x ? list[0] : map[\"key\"]}")
                .isMappedTo("=if x then list[1] else map.key"),
            expressionToFeel("Mode: ${dryRun ? 'test' : 'live'}")
                .isMappedTo("=\"Mode: \" + (if dryRun then \"test\" else \"live\")"),
            expressionToFeel("Mode: ${dryRun ? ('a?b') : (other ? 'c:d' : 'live')}!")
                .isMappedTo(
                    "=\"Mode: \" + (if dryRun then (\"a?b\") else (if other then \"c:d\" else \"live\")) + \"!\""),
            expressionToFeel("${flag ? map['then'] : execution.getVariable('order id')}")
                .isMappedTo("=if flag then map.`then` else `order id`"),
            expressionToFeel("${x ? a.getB() : c}")
                .isMappedTo("${x ? a.getB() : c}")
                .hasMethodInvocation(true),
            expressionToFeel("${empty (x ? a : b)}").isMappedTo("=(if x then a else b)=null"),
            expressionToFeel("${empty (x ? a : b) ? 1 : 2}")
                .isMappedTo("=if (if x then a else b)=null then 1 else 2"),
            expressionToFeel("${!empty (flag ? true : false)}")
                .isMappedTo("=not((if flag then true else false)=null)"),
            expressionToFeel("${not empty (flag ? true : false)}")
                .isMappedTo("=not((if flag then true else false)=null)"),
            expressionToFeel("${! empty (a)}").isMappedTo("=not((a)=null)"),
            expressionToFeel("${!empty (a) && b}").isMappedTo("=not((a)=null) and b"),
            expressionToFeel("${items[flag ? 0 : 1]}").isMappedTo("=items[if flag then 1 else 2]"),
            expressionToFeel("${items[flag ? (0) : (1)]}")
                .isMappedTo("=items[if flag then 1 else 2]"),
            expressionToFeel("${items[flag ? 1 + 1 : 0]}")
                .isMappedTo("=items[if flag then 3 else 1]"),
            expressionToFeel("${items[flag ? (2 * 3) : (4 - 1)]}")
                .isMappedTo("=items[if flag then 7 else 4]"),
            expressionToFeel("${items[flag ? (1 - 3) : 0]}")
                .isMappedTo("=items[if flag then 0 else 1]"),
            expressionToFeel("${items[flag ? -2 : (-1)]}")
                .isMappedTo("=items[if flag then 0 else 0]"),
            expressionToFeel("${items[flag ? 3 / 2 : -1 + 0.5]}")
                .isMappedTo("=items[if flag then 2 else 1]"),
            expressionToFeel("${items[flag ? 9223372036854775807 + 1 : 0]}")
                .isMappedTo("=items[if flag then 1 else 1]"),
            expressionToFeel("${items[flag ? 9223372036854775807 + 2 : 0]}")
                .isMappedTo("=items[if flag then 2 else 1]"),
            expressionToFeel("${items[flag ? 4294967298 : (4294967296)]}")
                .isMappedTo("=items[if flag then 3 else 1]"),
            expressionToFeel("${items[flag ? 2147483648 : 4294967296.5]}")
                .isMappedTo("=items[if flag then 0 else 2147483648]"),
            expressionToFeel("${items[flag ? 0.0 / 0 : 1e400]}")
                .isMappedTo("=items[if flag then 1 else 2147483648]"),
            expressionToFeel("${!(flag ? (true) : false)}")
                .isMappedTo("=not(if flag then (true) else false)"),
            expressionToFeel("${!((a) and b)}").isMappedTo("=not((a) and b)"),
            expressionToFeel("${! (x)}").isMappedTo("=not(x)"),
            expressionToFeel("${!(a) && !(b)}").isMappedTo("=not(a) and not(b)"),
            expressionToFeel("${!(a ? (b) : c) ? 1 : 2}")
                .isMappedTo("=if not(if a then (b) else c) then 1 else 2"),
            expressionToFeel("${x != (y)}").isMappedTo("=x != (y)"),
            expressionToFeel("${items[a ? (b ? 0 : 1) : 2]}")
                .isMappedTo("=items[if a then (if b then 1 else 2) else 3]"),
            expressionToFeel("${items[(flag ? 0 : i)]}")
                .isMappedTo("=items[(if flag then 1 else i)]"),
            expressionToFeel("${items[list[0] ? 0 : 1]}")
                .isMappedTo("=items[if list[1] then 1 else 2]"),
            expressionToFeel("${items[ (flag ? 0 : 1) ]}")
                .isMappedTo("=items[ (if flag then 1 else 2) ]"),
            expressionToFeel("${items[flag ? 99999999999999999999 : 1]}")
                .isMappedTo("=items[if flag then 99999999999999999999 else 2]"),
            expressionToFeel("${items[(flag ? 0 : 1) + 1]}")
                .isMappedTo("=items[(if flag then 0 else 1) + 1]"),
            expressionToFeel("${map[flag ? 'a' : 'b']}")
                .isMappedTo("=map[if flag then \"a\" else \"b\"]"),
            expressionToFeel("${!values[flag ? i : j]}")
                .isMappedTo("=not(values[if flag then i else j])"),
            expressionToFeel("${not values[flag ? i : j] ? 1 : 2}")
                .isMappedTo("=if not(values[if flag then i else j]) then 1 else 2"),
            expressionToFeel("${x[\"a?b\"] ? 1 : 2}").isMappedTo("=if x.`a?b` then 1 else 2"),
            expressionToFeel("${x[\"a\\\\\"] ? 1 : 2}")
                .isMappedTo("=if x.`a\\` then 1 else 2"),
            expressionToFeel("${x ? y[\"c:d\"] : 2}").isMappedTo("=if x then y.`c:d` else 2"),
            expressionToFeel("${ \"result is not ok\" }").isMappedTo("=\"result is not ok\""),
            expressionToFeel("${ 'result is not ok' }").isMappedTo("=\"result is not ok\""),
            expressionToFeel("${x == \"not ok\" && !y}").isMappedTo("=x = \"not ok\" and not(y)"),
            expressionToFeel("${\"wow!\"}").isMappedTo("=\"wow!\""),
            expressionToFeel("${\"!(a and b)\"}").isMappedTo("=\"!(a and b)\""),
            expressionToFeel("${\"a gt b lt c eq d ne e\"}")
                .isMappedTo("=\"a gt b lt c eq d ne e\""),
            expressionToFeel("${\"a && b || c == d\"}").isMappedTo("=\"a && b || c == d\""),
            expressionToFeel("${\"empty box\"}").isMappedTo("=\"empty box\""),
            expressionToFeel("${\"item[0]\"}").isMappedTo("=\"item[0]\""),
            expressionToFeel("${\"it's\"}").isMappedTo("=\"it's\""),
            expressionToFeel("${'say \"hi\"'}").isMappedTo("=\"say \\\"hi\\\"\""),
            expressionToFeel("${'it\\'s'}").isMappedTo("=\"it's\""),
            expressionToFeel("${\"say \\\"not now\\\"\"}").isMappedTo("=\"say \\\"not now\\\"\""),
            expressionToFeel("${x[\"field\"]}").isMappedTo("=x.field"),
            expressionToFeel("${x[\"1st\"]}").isMappedTo("=x.`1st`"),
            expressionToFeel("${x[\"true\"]}").isMappedTo("=x.`true`"),
            expressionToFeel("${x[\"a eq b == c ne d gt e lt f && g || h\"]}")
                .isMappedTo("=x.`a eq b == c ne d gt e lt f && g || h`"),
            expressionToFeel("${x[\"\uE00042\uE001\"]}").isMappedTo("=x.`\uE00042\uE001`"),
            expressionToFeel("${x[\"a`b\"]}")
                .isMappedTo("${x[\"a`b\"]}")
                .hasUnsupportedSyntax(true),
            expressionToFeel("${x[\"O'Reilly\"]}")
                .isMappedTo("=x.`O'Reilly`")
                .hasMethodInvocation(false),
            expressionToFeel("${x[\"O'Reilly\"].equals(\"O'Reilly\")}")
                .isMappedTo("${x[\"O'Reilly\"].equals(\"O'Reilly\")}")
                .hasMethodInvocation(true),
            expressionToFeel("${x[\"a.b(c)\"]}")
                .isMappedTo("=x.`a.b(c)`")
                .hasMethodInvocation(false),
            expressionToFeel("${x[\"see execution.foo\"]}")
                .isMappedTo("=x.`see execution.foo`")
                .hasUsedExecution(false),
            expressionToFeel("${\"see execution.getFoo()\"}")
                .isMappedTo("=\"see execution.getFoo()\"")
                .hasMethodInvocation(false)
                .hasUsedExecution(false),
            expressionToJobType("${myDelegate}").isMappedTo("myDelegate"),
            expressionToJobType("${myDelegate.doSomething()}")
                .isMappedTo("myDelegateDoSomething")
                .hasMethodInvocation(true),
            expressionToJobType("${a` + b.foo() + `c}").hasMethodInvocation(true),
            expressionToJobType("${myDelegate.doSomething.else}")
                .isMappedTo("myDelegateDoSomethingElse"))
        .map(data ->
            DynamicContainer.dynamicContainer(
                "Expression to "
                    + data.getTransformationType()
                    + ": "
                    + data.getResult().juelExpression(),
                data.getTests()));
  }

  @TestFactory
  public Stream<DynamicContainer> shouldResolveExpressionForDmnMode() {
    return Stream.of(
            expressionToFeelDmn("").isMappedTo(null),
            expressionToFeelDmn("${someVariable}").isMappedTo("someVariable"),
            expressionToFeelDmn("${execution.getVariable(\"a\")}").isMappedTo("a"),
            expressionToFeelDmn("${x ? 1 : 2}").isMappedTo("if x then 1 else 2"),
            expressionToFeelDmn("${x[\"a\\\\\"] ? 1 : 2}")
                .isMappedTo("if x.`a\\` then 1 else 2"),
            expressionToFeelDmn("${empty x?'a':'b'}").isMappedTo("if x=null then \"a\" else \"b\""),
            expressionToFeelDmn("${!flag?'a':'b'}")
                .isMappedTo("if not(flag) then \"a\" else \"b\""),
            expressionToFeelDmn("${not flag?'a':'b'}")
                .isMappedTo("if not(flag) then \"a\" else \"b\""),
            expressionToFeelDmn("${empty 'a:b'}").isMappedTo("\"a:b\"=null"),
            expressionToFeelDmn("${enabled ? values[flag ? i : j] : 0}")
                .isMappedTo("if enabled then values[if flag then i else j] else 0"),
            expressionToFeelDmn("${empty (x ? a : b)}").isMappedTo("(if x then a else b)=null"),
            expressionToFeelDmn("${!empty (flag ? true : false)}")
                .isMappedTo("not((if flag then true else false)=null)"),
            expressionToFeelDmn("${not empty (flag ? true : false)}")
                .isMappedTo("not((if flag then true else false)=null)"),
            expressionToFeelDmn("${items[flag ? 0 : 1]}")
                .isMappedTo("items[if flag then 1 else 2]"),
            expressionToFeelDmn("${items[flag ? (0) : (1)]}")
                .isMappedTo("items[if flag then 1 else 2]"),
            expressionToFeelDmn("${items[flag ? 1 + 1 : 0]}")
                .isMappedTo("items[if flag then 3 else 1]"),
            expressionToFeelDmn("${items[flag ? (2 * 3) : (4 - 1)]}")
                .isMappedTo("items[if flag then 7 else 4]"),
            expressionToFeelDmn("${items[flag ? (1 - 3) : 0]}")
                .isMappedTo("items[if flag then 0 else 1]"),
            expressionToFeelDmn("${items[flag ? -2 : (-1)]}")
                .isMappedTo("items[if flag then 0 else 0]"),
            expressionToFeelDmn("${items[flag ? 3 / 2 : -1 + 0.5]}")
                .isMappedTo("items[if flag then 2 else 1]"),
            expressionToFeelDmn("${items[flag ? 9223372036854775807 + 1 : 0]}")
                .isMappedTo("items[if flag then 1 else 1]"),
            expressionToFeelDmn("${items[flag ? 9223372036854775807 + 2 : 0]}")
                .isMappedTo("items[if flag then 2 else 1]"),
            expressionToFeelDmn("${items[flag ? 4294967298 : (4294967296)]}")
                .isMappedTo("items[if flag then 3 else 1]"),
            expressionToFeelDmn("${items[flag ? 2147483648 : 4294967296.5]}")
                .isMappedTo("items[if flag then 0 else 2147483648]"),
            expressionToFeelDmn("${items[flag ? 0.0 / 0 : 1e400]}")
                .isMappedTo("items[if flag then 1 else 2147483648]"),
            expressionToFeelDmn("${!(flag ? (true) : false)}")
                .isMappedTo("not(if flag then (true) else false)"),
            expressionToFeelDmn("${!((a) and b)}").isMappedTo("not((a) and b)"),
            expressionToFeelDmn("${! (x)}").isMappedTo("not(x)"),
            expressionToFeelDmn("${!(a) && !(b)}").isMappedTo("not(a) and not(b)"),
            expressionToFeelDmn("${!(a ? (b) : c) ? 1 : 2}")
                .isMappedTo("if not(if a then (b) else c) then 1 else 2"),
            expressionToFeelDmn("${x != (y)}").isMappedTo("x != (y)"),
            expressionToFeelDmn("${items[a ? (b ? 0 : 1) : 2]}")
                .isMappedTo("items[if a then (if b then 1 else 2) else 3]"),
            expressionToFeelDmn("${execution.getVariable(\"my var\")}").isMappedTo("`my var`"),
            expressionToFeelDmn("${execution.getVariable(\"a`b\")}")
                .isMappedTo("${execution.getVariable(\"a`b\")}")
                .hasMethodInvocation(true),
            expressionToFeelDmn("${execution.getVariable(variableName)}")
                .isMappedTo("${execution.getVariable(variableName)}")
                .hasMethodInvocation(true),
            expressionToFeelDmn("${myexecution.getVariable(\"a\")}")
                .isMappedTo("${myexecution.getVariable(\"a\")}")
                .hasMethodInvocation(true),
            expressionToFeelDmn("${execution.getVariable(\"a\").size()}")
                .isMappedTo("${execution.getVariable(\"a\").size()}")
                .hasMethodInvocation(true),
            expressionToFeelDmn("#{execution.getVariable(\"a\").size()}")
                .isMappedTo("#{execution.getVariable(\"a\").size()}")
                .hasMethodInvocation(true),
            expressionToFeelDmn("${execution.getProcessInstanceId()}")
                .isMappedTo("${execution.getProcessInstanceId()}")
                .hasUsedExecution(true),
            expressionToFeelDmn("${'a}b'}").isMappedTo("\"a}b\""),
            expressionToFeelDmn("prefix ${S('{\"n\":1}')}")
                .isMappedTo("prefix ${S('{\"n\":1}')}")
                .hasMethodInvocation(true),
            expressionToFeelDmn("prefix\" ${'value'}").isMappedTo("\"prefix\\\" \" + \"value\""),
            expressionToFeelDmn("${customer[\"O'Brien\"]}").isMappedTo("customer.`O'Brien`"),
            expressionToFeelDmn("${customer['x`y']}")
                .isMappedTo("${customer['x`y']}")
                .hasUnsupportedSyntax(true),
            expressionToFeelDmn("${a` + b.foo() + `c}")
                .isMappedTo("${a` + b.foo() + `c}")
                .hasUnsupportedSyntax(true)
                .hasMethodInvocation(true),
            expressionToFeelDmn("${a` + execution.id + `c}")
                .isMappedTo("${a` + execution.id + `c}")
                .hasUnsupportedSyntax(true)
                .hasUsedExecution(true),
            expressionToFeelDmn("${\"O'Brien\" + order.getPriority()}")
                .isMappedTo("${\"O'Brien\" + order.getPriority()}")
                .hasMethodInvocation(true),
            expressionToFeelDmn("#{order.getPriority()}")
                .isMappedTo("#{order.getPriority()}")
                .hasMethodInvocation(true),
            expressionToFeelDmn("${x[\"O'Reilly\"].equals(\"O'Reilly\")}")
                .isMappedTo("${x[\"O'Reilly\"].equals(\"O'Reilly\")}")
                .hasMethodInvocation(true))
        .map(data ->
            DynamicContainer.dynamicContainer(
                "Expression to "
                    + data.getTransformationType()
                    + ": "
                    + data.getResult().juelExpression(),
                data.getTests()));
  }

  @Test
  void shouldDecodeJuelEscapesInSpinJsonBeforeParsing() throws JsonProcessingException {
    String expression =
        "${S('{\"newline\":\"\\\\n\",\"slash\":\"\\\\\\\\\",\"quote\":\"it\\'s\"}')}";
    String expectedJson = "{\"newline\":\"\\n\",\"slash\":\"\\\\\",\"quote\":\"it's\"}";

    String feelExpression = ExpressionTransformer.transformToFeelDmn("Test", expression).result();

    assertThat(JSON_MAPPER.readTree(feelExpression)).isEqualTo(JSON_MAPPER.readTree(expectedJson));
  }

  @Test
  void shouldConvertMultiKilobyteTopLevelSpinJsonLiteral() {
    String json = largeSpinJsonLiteral();
    String expression = "${S('" + json + "')}";

    assertThat(ExpressionTransformer.transformToFeel("Test", expression).result())
        .isEqualTo("=" + json);
  }

  @Test
  void shouldLeaveMultiKilobyteEmbeddedSpinJsonLiteralUnchanged() {
    String expression = "prefix ${S('" + largeSpinJsonLiteral() + "')}";
    ExpressionTransformationResult result =
        ExpressionTransformer.transformToFeel("Test", expression);

    assertThat(result.result()).isEqualTo(expression);
    assertThat(result.hasMethodInvocation()).isTrue();
  }

  @Test
  void shouldLeaveMultiKilobyteSpinLiteralWithUnsupportedCallsUnchanged() {
    String expression = "${S('" + largeSpinJsonLiteral() + "') + order.getPriority()}";
    ExpressionTransformationResult result =
        ExpressionTransformer.transformToFeel("Test", expression);

    assertThat(result.result()).isEqualTo(expression);
    assertThat(result.hasMethodInvocation()).isTrue();
  }

  @Test
  void shouldConvertLongCompositeJuelStringLiteralsWithEitherQuoteStyle() {
    String value = "x".repeat(4_096);

    for (char quote : new char[] {'\'', '"'}) {
      String expression = "prefix ${" + quote + value + quote + "}";

      assertThat(ExpressionTransformer.transformToFeel("Test", expression).result())
          .isEqualTo("=\"prefix \" + " + JSON_MAPPER.valueToTree(value));
    }
  }

  @Test
  void shouldLeaveCompositeExpressionsWithUnprovenStringValuesUnchanged() {
    EvaluationResult numericConcatenation =
        FEEL_ENGINE.evaluateExpression("\"count: \" + count", Map.of("count", 7));
    assertThat(numericConcatenation.isSuccess()).isTrue();
    assertThat(numericConcatenation.result()).isNull();

    for (String expression :
        List.of(
            "count: ${count}",
            "count: ${execution.getVariable('count')}",
            "count: ${count + 1}",
            "active: ${enabled}",
            "ready: ${true}",
            "mode: ${flag ? 'test' : count}",
            "mode: ${flag ? (other ? 'test' : count) : 'live'}",
            "match: ${'x' eq 'y'}")) {
      ExpressionTransformationResult result =
          ExpressionTransformer.transformToFeel("Test", expression);
      assertThat(result.result()).isEqualTo(expression);
      assertThat(result.requiresManualReview()).isTrue();
    }
  }

  @TestFactory
  Stream<DynamicTest> shouldKeepJuelStringValueWhenEvaluatedByFeel() {
    return Stream.of(
            "plain",
            "a\\nb",
            "C:\\tmp",
            "a\\\\",
            "a\\",
            "it's \\'quoted\\'",
            "a\tb\nc",
            "a\n\\b",
            "say \"hi\"",
            "a\\\nb",
            "a\\\"b",
            "a\\\\\rb")
        .map(value ->
            DynamicTest.dynamicTest(
                JSON_MAPPER.valueToTree(value).toString(),
                () -> {
                  String literal = "${'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'}";
                  assertConvertedOrKept(literal, value);
                  assertConvertedOrKept(value + " ${x}", value + " x");
                  assertConvertedOrKept(
                      spinJuelExpression(JSON_MAPPER.writeValueAsString(List.of(value))),
                      List.of(value));
                  assertConvertedOrKept(
                      spinJuelExpression(JSON_MAPPER.writeValueAsString(Map.of(value, 1))),
                      Map.of(value, 1));
                }));
  }

  private static void assertConvertedOrKept(String expression, Object expected) {
    ExpressionTransformationResult result =
        ExpressionTransformer.transformToFeel("Test", expression);
    if (result.requiresManualReview()) {
      assertThat(result.result()).isEqualTo(expression);
      return;
    }
    assertThat(result.result()).startsWith("=");
    EvaluationResult evaluation =
        FEEL_ENGINE.evaluateExpression(result.result().substring(1), Map.of("x", "x"));
    assertThat(evaluation.isSuccess()).as("FEEL evaluation of %s", result.result()).isTrue();
    Object actual = evaluation.result();
    if (actual instanceof Map<?, ?> map) {
      assertThat(Set.copyOf(map.keySet())).isEqualTo(((Map<?, ?>) expected).keySet());
    } else {
      assertThat(actual).isEqualTo(expected);
    }
  }

  private static String largeSpinJsonLiteral() {
    return "\"" + "x".repeat(4_096) + "\"";
  }

  private static String spinJuelExpression(String json) {
    return "${S('" + json.replace("\\", "\\\\").replace("'", "\\'") + "')}";
  }

  private enum TransformationType {
    feel,
    feelDmn,
    jobType
  }

  private static class ExpressionTestBuilder {
    private final TransformationType transformationType;
    private final ExpressionTransformationResult result;
    private final List<DynamicTest> tests = new ArrayList<>();

    public ExpressionTestBuilder(String expression, TransformationType type) {
      this.transformationType = type;
      this.result =
          switch (type) {
            case feel -> ExpressionTransformer.transformToFeel("Test", expression);
            case feelDmn -> ExpressionTransformer.transformToFeelDmn("Test", expression);
            case jobType -> ExpressionTransformer.transformToJobType(expression);
          };
    }

    public TransformationType getTransformationType() {
      return transformationType;
    }

    public ExpressionTransformationResult getResult() {
      return result;
    }

    public List<DynamicTest> getTests() {
      return tests;
    }

    public ExpressionTestBuilder isMappedTo(String expectedResult) {
      tests.add(
          DynamicTest.dynamicTest(
              "Expect Result: '" + expectedResult + "'",
              () -> assertThat(result.result()).isEqualTo(expectedResult)));
      return this;
    }

    public ExpressionTestBuilder hasMethodInvocation(boolean expected) {
      tests.add(
          DynamicTest.dynamicTest(
              String.format("Expect %s method invocation", expected ? "a" : "no"),
              () -> assertThat(result.hasMethodInvocation()).isEqualTo(expected)));
      return this;
    }

    public ExpressionTestBuilder hasUnsupportedSyntax(boolean expected) {
      tests.add(
          DynamicTest.dynamicTest(
              String.format("Expect %s unsupported syntax", expected ? "" : "no"),
              () -> assertThat(result.hasUnsupportedSyntax()).isEqualTo(expected)));
      return this;
    }

    public ExpressionTestBuilder hasUsedExecution(boolean expected) {
      tests.add(
          DynamicTest.dynamicTest(
              String.format("Expect %s execution used", expected ? "a" : "no"),
              () -> assertThat(result.hasExecutionOnly()).isEqualTo(expected)));
      return this;
    }
  }
}
