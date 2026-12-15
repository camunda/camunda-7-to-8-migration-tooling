/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter;

import static org.assertj.core.api.Assertions.*;

import io.camunda.migration.diagram.converter.expression.ExpressionTransformationResult;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformer;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

public class ExpressionTransformerTest {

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
