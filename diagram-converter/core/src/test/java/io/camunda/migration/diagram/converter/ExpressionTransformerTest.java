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

import io.camunda.migration.diagram.converter.expression.ExpressionTransformationResult;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

public class ExpressionTransformerTest {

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
            expressionToFeel("hello-${World}").isMappedTo("=\"hello-\" + World"),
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
            expressionToFeel("#{customer.orders[1]}").isMappedTo("=customer.orders[2]"),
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
            expressionToFeel("Say \"${name}\"").isMappedTo("=\"Say \\\"\" + name + \"\\\"\""),
            expressionToFeel("C:\\dir\\${name}").isMappedTo("=\"C:\\\\dir\\\\\" + name"),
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
                .hasMethodInvocation(true),
            expressionToFeel("#{execution.getVariable(\"a\").size()}")
                .isMappedTo("#{execution.getVariable(\"a\").size()}")
                .hasMethodInvocation(true),
            expressionToFeel("size: ${execution.getVariable(\"a\").size()}")
                .isMappedTo("size: ${execution.getVariable(\"a\").size()}")
                .hasMethodInvocation(true),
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
                .isMappedTo("=\"Mode:\" + (if dryRun then \"test\" else \"live\")"),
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
            expressionToFeel("${x[\"a`b\"]}").isMappedTo("=x[\"a`b\"]"),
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

    public ExpressionTestBuilder hasUsedExecution(boolean expected) {
      tests.add(
          DynamicTest.dynamicTest(
              String.format("Expect %s execution used", expected ? "a" : "no"),
              () -> assertThat(result.hasExecutionOnly()).isEqualTo(expected)));
      return this;
    }
  }
}
