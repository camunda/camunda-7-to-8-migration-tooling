/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.expression;

import static io.camunda.migration.diagram.converter.visitor.AbstractDelegateImplementationVisitor.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ExpressionTransformer {
  private static final char STRING_LITERAL_MARKER = 0;
  private static final Logger LOG = LoggerFactory.getLogger(ExpressionTransformer.class);
  private static final ExpressionTransformer INSTANCE = new ExpressionTransformer();
  private static final Pattern methodInvocationPattern = Pattern.compile("\\.[\\w]*\\(.*\\)");
  private static final Pattern executionPattern = Pattern.compile("execution\\.");
  private static final Pattern executionGetVariablePattern =
      Pattern.compile("execution.getVariable");
  private static final Pattern methodParameters = Pattern.compile("\\(.*\\)");

  private ExpressionTransformer() {}

  public static ExpressionTransformationResult transformToJobType(final String juelExpression) {
    // extract the expression first
    Matcher expressionMatcher = DELEGATE_NAME_EXTRACT.matcher(juelExpression);
    // then, we can remove the path
    String expressionWithoutPath =
        expressionMatcher.find() ? expressionMatcher.group(1) : juelExpression;
    while (expressionWithoutPath.contains(".")) {
      int index = expressionWithoutPath.indexOf(".");
      expressionWithoutPath =
          expressionWithoutPath.substring(0, index)
              + capitalize(expressionWithoutPath.substring(index + 1));
    }
    Matcher methodMatcher = methodParameters.matcher(expressionWithoutPath);
    String expressionWithoutMethod =
        methodMatcher.find() ? methodMatcher.replaceAll("") : expressionWithoutPath;
    boolean hasMethodInvocation = INSTANCE.hasMethodInvocation(juelExpression);
    boolean hasExecutionOnly = INSTANCE.hasExecutionOnly(juelExpression);
    return new ExpressionTransformationResult(
        "job type", juelExpression, expressionWithoutMethod, hasMethodInvocation, hasExecutionOnly);
  }

  public static ExpressionTransformationResult transformToFeel(
      final String context, final String juelExpression) {
    if (juelExpression == null) {
      return null;
    }
    String transform = INSTANCE.doTransform(juelExpression, false);
    boolean hasMethodInvocation = transform != null && INSTANCE.hasMethodInvocation(transform);
    boolean hasExecutionOnly = transform != null && INSTANCE.hasExecutionOnly(transform);
    if (hasMethodInvocation || hasExecutionOnly) {
      transform = juelExpression;
    }
    return new ExpressionTransformationResult(
        context, juelExpression, transform, hasMethodInvocation, hasExecutionOnly);
  }

  public static ExpressionTransformationResult transformToFeelDmn(
      final String context, final String juelExpression) {
    if (juelExpression == null) {
      return null;
    }
    String transform = INSTANCE.doTransform(juelExpression, true);
    boolean hasMethodInvocation = transform != null && INSTANCE.hasMethodInvocation(transform);
    boolean hasExecutionOnly = transform != null && INSTANCE.hasExecutionOnly(transform);
    if (hasMethodInvocation || hasExecutionOnly) {
      transform = juelExpression;
    }
    return new ExpressionTransformationResult(
        context, juelExpression, transform, hasMethodInvocation, hasExecutionOnly);
  }

  private static String capitalize(String name) {
    if (name == null || name.isEmpty()) {
      return name;
    }
    return Character.toUpperCase(name.charAt(0)) + name.substring(1);
  }

  private Boolean hasMethodInvocation(String juelExpression) {
    if (hasExecutionGetVariable(juelExpression)) {
      return false;
    }
    Matcher m = methodInvocationPattern.matcher(juelExpression);
    boolean methodMatch = m.find();
    LOG.debug("{} contains method invocation: {}", juelExpression, methodMatch);
    return methodMatch;
  }

  private Boolean hasExecutionOnly(String juelExpression) {
    if (hasExecutionGetVariable(juelExpression)) {
      return false;
    }
    Matcher m = executionPattern.matcher(juelExpression);
    boolean executionOnlyMatch = m.find();
    LOG.debug("{} contains execution only: {}", juelExpression, executionOnlyMatch);
    return executionOnlyMatch;
  }

  private Boolean hasExecutionGetVariable(String juelExpression) {
    Matcher m = executionGetVariablePattern.matcher(juelExpression);
    boolean executionGetVariableMatch = m.find();
    LOG.debug("{} contains execution.getVariable: {}", juelExpression, executionGetVariableMatch);
    return executionGetVariableMatch;
  }

  private String doTransform(final String juelExpression, boolean dmnMode) {
    if (juelExpression == null) {
      return null;
    }
    if (juelExpression.isEmpty()) {
      return dmnMode ? null : "=null";
    }
    // split into expressions and non-expressions
    List<String> nonExpressions =
        Arrays.stream(juelExpression.split("(#|\\$)\\{.*}"))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .toList();
    if (nonExpressions.size() == 1
        && juelExpression.trim().length() == nonExpressions.get(0).length()) {
      // Static value. Not adding '=' prefix because the value may be a literal reference (e.g.
      // assignee name, error code).
      return juelExpression;
    }
    List<String> expressions =
        Arrays.stream(juelExpression.split("(#|\\$)\\{|}"))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .map(s -> nonExpressions.contains(s) ? "\"" + s + "\"" : handleExpression(s))
            .collect(Collectors.toList());
    if (expressions.size() > 1) {
      // a FEEL if-expression extends as far right as possible, so isolate it when concatenating
      expressions = expressions.stream().map(s -> s.startsWith("if ") ? "(" + s + ")" : s).toList();
    }
    return (dmnMode ? "" : "=") + String.join(" + ", expressions);
  }

  private String handleExpression(String expression) {
    List<String> stringLiterals = new ArrayList<>();
    String replaced =
        replaceQuotedIndexAccessors(
                replaceExecutionVariableAccessors(
                    protectStringLiterals(expression, stringLiterals), stringLiterals),
                stringLiterals)
            .replaceAll("empty ([^\\s?:]*)", "$1=null")
            // replace all !x with not(x)
            .replaceAll("!(?![\\(=])([^\\s?:]*)", "not($1)")
            // replace all not x with not(x)
            .replaceAll("not (?![\\(=])([^\\s?:]*)", "not($1)")
            .replaceAll(" gt ", " > ")
            .replaceAll(" lt ", " < ")
            .replaceAll("==", "=")
            .replaceAll(" eq ", " = ")
            .replaceAll(" ne ", " != ")
            // replace all !(x and y) with not(x and y)
            .replaceAll("!\\(([^\\(\\)]*)\\)", "not($1)")
            .replaceAll(" && ", " and ")
            .replaceAll(" \\|\\| ", " or ");
    // increment all indexes
    Pattern pattern = Pattern.compile("\\[(\\d*)\\]");
    Matcher m = pattern.matcher(replaced);
    while (m.find()) {
      String index = m.group(1);
      if (StringUtils.isNumeric(index)) {
        long indexLong = Long.parseLong(index);
        String oldIndex = "[" + indexLong + "]";
        String newIndex = "[" + (indexLong + 1) + "]";
        replaced = replaced.replace(oldIndex, newIndex);
      }
    }
    String marker = String.valueOf(STRING_LITERAL_MARKER);
    for (int i = 0; i < stringLiterals.size(); i++) {
      replaced = replaced.replace(marker + i + marker, stringLiterals.get(i));
    }
    return transformConditionalOperator(replaced);
  }

  private String replaceExecutionVariableAccessors(
      String expression, List<String> stringLiterals) {
    String marker = Pattern.quote(String.valueOf(STRING_LITERAL_MARKER));
    Pattern pattern =
        Pattern.compile("execution\\.getVariable\\(" + marker + "(\\d+)" + marker + "\\)");
    Matcher matcher = pattern.matcher(expression);
    StringBuffer result = new StringBuffer();
    while (matcher.find()) {
      String literal = stringLiterals.get(Integer.parseInt(matcher.group(1)));
      String value = literal.substring(1, literal.length() - 1);
      matcher.appendReplacement(result, Matcher.quoteReplacement(value));
    }
    matcher.appendTail(result);
    return result.toString();
  }

  private String replaceQuotedIndexAccessors(String expression, List<String> stringLiterals) {
    String marker = Pattern.quote(String.valueOf(STRING_LITERAL_MARKER));
    Pattern pattern =
        Pattern.compile("\\[" + marker + "(\\d+)" + marker + "\\]");
    Matcher matcher = pattern.matcher(expression);
    StringBuffer result = new StringBuffer();
    while (matcher.find()) {
      String literal = stringLiterals.get(Integer.parseInt(matcher.group(1)));
      String value = literal.substring(1, literal.length() - 1);
      if (!value.isEmpty()
          && !Character.isDigit(value.charAt(0))
          && !value.contains("?")
          && !value.contains(":")
          && !value.contains("[")
          && !value.contains("]")) {
        matcher.appendReplacement(result, Matcher.quoteReplacement("." + value));
      }
    }
    matcher.appendTail(result);
    return result.toString();
  }

  private String protectStringLiterals(String expression, List<String> stringLiterals) {
    StringBuilder result = new StringBuilder();
    for (int i = 0; i < expression.length(); ) {
      char quote = expression.charAt(i);
      if (quote != '"' && quote != '\'') {
        result.append(quote);
        i++;
        continue;
      }

      int start = i++;
      while (i < expression.length()) {
        char current = expression.charAt(i++);
        if (current == '\\') {
          i++;
        } else if (current == quote) {
          break;
        }
      }
      String literal = expression.substring(start, Math.min(i, expression.length()));
      if (literal.length() > 1 && literal.charAt(literal.length() - 1) == quote && quote == '\'') {
        literal = "\"" + literal.substring(1, literal.length() - 1) + "\"";
      }
      int literalIndex = stringLiterals.size();
      stringLiterals.add(literal);
      result.append(STRING_LITERAL_MARKER).append(literalIndex).append(STRING_LITERAL_MARKER);
    }
    return result.toString();
  }

  /**
   * Transforms the JUEL conditional operator {@code cond ? a : b} into the FEEL expression {@code
   * if cond then a else b}. Handles nested conditionals in grouped expressions and ignores {@code
   * ?} and {@code :} inside string literals.
   */
  private String transformConditionalOperator(String expression) {
    int questionMark = findTopLevel(expression, 0, '?');
    if (questionMark < 0) {
      return transformConditionalOperatorInGroups(expression);
    }
    int colon = findMatchingColon(expression, questionMark + 1);
    if (colon < 0) {
      return expression;
    }
    return "if "
        + transformConditionalOperator(expression.substring(0, questionMark).trim())
        + " then "
        + transformConditionalOperator(expression.substring(questionMark + 1, colon).trim())
        + " else "
        + transformConditionalOperator(expression.substring(colon + 1).trim());
  }

  private String transformConditionalOperatorInGroups(String expression) {
    StringBuilder result = new StringBuilder();
    int depth = 0;
    int groupStart = -1;
    char quote = 0;
    for (int i = 0; i < expression.length(); i++) {
      char c = expression.charAt(i);
      if (quote != 0) {
        if (depth == 0) {
          result.append(c);
        }
        if (c == '\\') {
          if (depth == 0 && i + 1 < expression.length()) {
            result.append(expression.charAt(i + 1));
          }
          i++;
        } else if (c == quote) {
          quote = 0;
        }
        continue;
      }
      if (c == '"' || c == '\'') {
        quote = c;
      } else if (c == '(' || c == '[') {
        if (depth == 0) {
          groupStart = i + 1;
          result.append(c);
        }
        depth++;
        continue;
      } else if ((c == ')' || c == ']') && depth > 0) {
        depth--;
        if (depth == 0) {
          result.append(transformConditionalOperator(expression.substring(groupStart, i)));
        }
      }
      if (depth == 0) {
        result.append(c);
      }
    }
    if (depth > 0) {
      // unbalanced parentheses, leave the expression as is
      return expression;
    }
    return result.toString();
  }

  private int findMatchingColon(String expression, int from) {
    int nested = 0;
    int index = from;
    while (true) {
      int colon = findTopLevel(expression, index, ':');
      if (colon < 0) {
        return -1;
      }
      int questionMark = findTopLevel(expression, index, '?');
      if (questionMark >= 0 && questionMark < colon) {
        nested++;
        index = questionMark + 1;
      } else if (nested > 0) {
        nested--;
        index = colon + 1;
      } else {
        return colon;
      }
    }
  }

  private int findTopLevel(String expression, int from, char target) {
    int depth = 0;
    char quote = 0;
    for (int i = from; i < expression.length(); i++) {
      char c = expression.charAt(i);
      if (quote != 0) {
        if (c == '\\') {
          i++;
        } else if (c == quote) {
          quote = 0;
        }
      } else if (c == '"' || c == '\'') {
        quote = c;
      } else if (c == '(' || c == '[' || c == '{') {
        depth++;
      } else if (c == ')' || c == ']' || c == '}') {
        depth--;
      } else if (c == target && depth == 0) {
        return i;
      }
    }
    return -1;
  }
}
