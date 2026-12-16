/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.expression;

import static io.camunda.migration.diagram.converter.NamespaceUri.DMN;
import static io.camunda.migration.diagram.converter.visitor.AbstractDelegateImplementationVisitor.*;

import io.camunda.migration.diagram.converter.DomElementVisitorContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ExpressionTransformer {
  private static final Logger LOG = LoggerFactory.getLogger(ExpressionTransformer.class);
  private static final Set<String> DMN_EXPRESSION_ELEMENTS =
      Set.of("inputExpression", "literalExpression");
  private static final ExpressionTransformer INSTANCE = new ExpressionTransformer();
  private static final Pattern methodInvocationPattern = Pattern.compile("\\.[\\w]*\\(.*\\)");
  private static final Pattern executionPattern = Pattern.compile("execution\\.");
  // receiver boundary: "execution" must not be the suffix of another identifier or a property
  private static final String EXECUTION_RECEIVER = "(?<![\\w$.])execution\\.getVariable\\(";
  // a rewritable call on detector input, where string literal content is already blanked
  private static final Pattern REWRITABLE_GET_VARIABLE_CALL =
      Pattern.compile(EXECUTION_RECEIVER + "(\"\"|'')\\)");
  private static final Pattern methodParameters = Pattern.compile("\\(.*\\)");
  private static final char LITERAL_PLACEHOLDER_START = '\uE000';
  private static final char LITERAL_PLACEHOLDER_END = '\uE001';
  private static final Pattern LITERAL_PLACEHOLDER =
      Pattern.compile(LITERAL_PLACEHOLDER_START + "(\\d+)" + LITERAL_PLACEHOLDER_END);
  private static final Pattern BRACKET_PROPERTY_ACCESS =
      Pattern.compile("\\[\"(" + LITERAL_PLACEHOLDER.pattern() + ")\"]");
  // execution["getVariable"](...) is the bracket form of execution.getVariable(...)
  private static final Pattern EXECUTION_BRACKET_METHOD_CALL =
      Pattern.compile("(?<![\\w$.])execution\\[\"(" + LITERAL_PLACEHOLDER.pattern() + ")\"]\\(");
  private static final Pattern EXECUTION_GET_VARIABLE_CALL =
      Pattern.compile(EXECUTION_RECEIVER + "\"(" + LITERAL_PLACEHOLDER.pattern() + ")\"\\)");
  private static final Pattern SIMPLE_FEEL_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
  private static final Set<String> FEEL_RESERVED_WORDS =
      Set.of(
          "and",
          "between",
          "else",
          "every",
          "false",
          "for",
          "function",
          "if",
          "in",
          "instance",
          "not",
          "null",
          "of",
          "or",
          "return",
          "satisfies",
          "some",
          "then",
          "true");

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
    String detectorInput = jobTypeDetectorInput(juelExpression);
    boolean hasMethodInvocation = INSTANCE.hasMethodInvocation(detectorInput);
    boolean hasExecutionOnly = INSTANCE.hasExecutionOnly(detectorInput);
    return new ExpressionTransformationResult(
        "job type", juelExpression, expressionWithoutMethod, hasMethodInvocation, hasExecutionOnly);
  }

  public static ExpressionTransformationResult transformToFeel(
      final String context, final String juelExpression) {
    if (juelExpression == null) {
      return null;
    }
    String transform = INSTANCE.doTransform(juelExpression, false);
    // every rewritable call is gone from the output, so any remaining call must be flagged
    String detectorInput = transform == null ? null : withoutStringLiteralContent(transform);
    boolean hasMethodInvocation =
        detectorInput != null && INSTANCE.hasMethodInvocation(detectorInput);
    boolean hasExecutionOnly = detectorInput != null && INSTANCE.hasExecutionOnly(detectorInput);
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
    // every rewritable call is gone from the output, so any remaining call must be flagged
    String detectorInput = transform == null ? null : withoutStringLiteralContent(transform);
    boolean hasMethodInvocation =
        detectorInput != null && INSTANCE.hasMethodInvocation(detectorInput);
    boolean hasExecutionOnly = detectorInput != null && INSTANCE.hasExecutionOnly(detectorInput);
    if (hasMethodInvocation || hasExecutionOnly) {
      transform = juelExpression;
    }
    return new ExpressionTransformationResult(
        context, juelExpression, transform, hasMethodInvocation, hasExecutionOnly);
  }

  /**
   * Transforms the expression to FEEL like {@link #transformToFeel(String, String)}, but prefers a
   * matching user-provided expression mapping and registers the expression in the check result.
   */
  public static ExpressionTransformationResult transformToFeel(
      final DomElementVisitorContext visitorContext,
      final String context,
      final String juelExpression) {
    return applyMapping(visitorContext, transformToFeel(context, juelExpression), false);
  }

  /**
   * Transforms the expression to FEEL like {@link #transformToFeelDmn(String, String)}, but prefers
   * a matching user-provided expression mapping and registers the expression in the check result.
   */
  public static ExpressionTransformationResult transformToFeelDmn(
      final DomElementVisitorContext visitorContext,
      final String context,
      final String juelExpression) {
    return applyMapping(visitorContext, transformToFeelDmn(context, juelExpression), true);
  }

  /**
   * The Camunda 8 expression that a user-provided expression mapping defines for the expression on
   * the currently visited element, or {@code null} if no mapping applies.
   */
  public static String mappedExpression(
      final DomElementVisitorContext visitorContext, final String juelExpression) {
    return mappedExpression(
        visitorContext.getElement(),
        visitorContext.getProperties().getExpressionMappings(),
        juelExpression);
  }

  /** The mapped value for an expression on the given element, if that mapping applies. */
  public static String mappedExpression(
      final DomElement element, final Map<String, String> mappings, final String juelExpression) {
    if (!isMappable(element, juelExpression)) {
      return null;
    }
    return mappings.get(ExpressionMappings.normalize(juelExpression));
  }

  /**
   * BPMN expressions are recognized by their {@code ${...}} or {@code #{...}} wrapper. DMN input
   * expressions and literal expressions are expressions without a wrapper, so they are recognized
   * by their element.
   */
  private static boolean isMappable(DomElementVisitorContext visitorContext, String expression) {
    return isMappable(visitorContext.getElement(), expression);
  }

  private static boolean isMappable(DomElement element, String expression) {
    if (expression == null || expression.isBlank()) {
      return false;
    }
    if (ExpressionMappings.isExpression(expression)) {
      return true;
    }
    DomElement parent = element == null ? null : element.getParentElement();
    return parent != null
        && Arrays.asList(DMN).contains(parent.getNamespaceURI())
        && DMN_EXPRESSION_ELEMENTS.contains(parent.getLocalName());
  }

  private static ExpressionTransformationResult applyMapping(
      DomElementVisitorContext visitorContext,
      ExpressionTransformationResult transformation,
      boolean dmn) {
    if (transformation == null || !isMappable(visitorContext, transformation.juelExpression())) {
      return transformation;
    }
    String mapping = mappedExpression(visitorContext, transformation.juelExpression());
    if (mapping == null) {
      visitorContext.addExpression(
          transformation, ExpressionMappings.camunda8Expression(transformation, dmn));
      return transformation;
    }
    // DMN FEEL has no leading '=', so an expression shared with BPMN can use the same mapping
    String mappedExpression = dmn && mapping.startsWith("=") ? mapping.substring(1) : mapping;
    ExpressionTransformationResult result =
        new ExpressionTransformationResult(
            transformation.context(),
            transformation.juelExpression(),
            mappedExpression,
            false,
            false,
            true);
    visitorContext.addExpression(result, mapping);
    return result;
  }

  private static String capitalize(String name) {
    if (name == null || name.isEmpty()) {
      return name;
    }
    return Character.toUpperCase(name.charAt(0)) + name.substring(1);
  }

  private Boolean hasMethodInvocation(String detectorInput) {
    Matcher m = methodInvocationPattern.matcher(detectorInput);
    boolean methodMatch = m.find();
    LOG.debug("{} contains method invocation: {}", detectorInput, methodMatch);
    return methodMatch;
  }

  private Boolean hasExecutionOnly(String detectorInput) {
    Matcher m = executionPattern.matcher(detectorInput);
    boolean executionOnlyMatch = m.find();
    LOG.debug("{} contains execution only: {}", detectorInput, executionOnlyMatch);
    return executionOnlyMatch;
  }

  /**
   * Blanks string literal content and neutralises execution.getVariable calls with a single string
   * literal argument, so any other call is still detected.
   */
  private static String jobTypeDetectorInput(String juelExpression) {
    return REWRITABLE_GET_VARIABLE_CALL
        .matcher(withoutStringLiteralContent(juelExpression))
        .replaceAll("v");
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
            .map(s ->
                nonExpressions.contains(s)
                    ? "\"" + toFeelStringContent(s) + "\""
                    : handleExpression(s))
            .collect(Collectors.toList());
    return (dmnMode ? "" : "=") + String.join(" + ", expressions);
  }

  private String handleExpression(String expression) {
    // mask string literals so that operator replacements do not alter their content
    List<String> literals = new ArrayList<>();
    String masked = maskStringLiterals(expression, literals);
    // replace operators globally
    String replaced =
        masked
            .replaceAll("empty (\\S*)", "$1=null")
            // replace all !x with not(x)
            .replaceAll("!(?![\\(=])([\\S-^]*)", "not($1)")
            // replace all not x with not(x)
            .replaceAll("not (?![\\(=])([\\S-^]*)", "not($1)");
    replaced =
        EXECUTION_BRACKET_METHOD_CALL
            .matcher(replaced)
            .replaceAll(match ->
                "getVariable".equals(stringLiteralValue(match.group(1), literals))
                    ? "execution.getVariable("
                    : Matcher.quoteReplacement(match.group()));
    // convert quoted property access to FEEL path access
    replaced =
        BRACKET_PROPERTY_ACCESS
            .matcher(replaced)
            .replaceAll(match -> {
              String placeholder = match.group(1);
              String key = stringLiteralValue(placeholder, literals);
              return Matcher.quoteReplacement(
                  toFeelPropertyAccess(placeholder, key, match.group()));
            });
    replaced =
        replaced
            .replaceAll(" gt ", " > ")
            .replaceAll(" lt ", " < ")
            .replaceAll("==", "=")
            .replaceAll(" eq ", " = ")
            .replaceAll(" ne ", " != ")
            // replace all !(x and y) with not(x and y)
            .replaceAll("!\\(([^\\(\\)]*)\\)", "not($1)")
            .replaceAll(" && ", " and ")
            .replaceAll(" \\|\\| ", " or ")
            .replaceAll("'", "\"");
    // each argument is a single masked literal, so this cannot span chained calls
    replaced =
        EXECUTION_GET_VARIABLE_CALL
            .matcher(replaced)
            .replaceAll(match -> {
              String placeholder = match.group(1);
              String name = stringLiteralValue(placeholder, literals);
              return Matcher.quoteReplacement(toFeelVariableName(placeholder, name, match.group()));
            });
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
    return restoreStringLiterals(replaced, literals);
  }

  private static String stringLiteralValue(String placeholder, List<String> literals) {
    Matcher matcher = LITERAL_PLACEHOLDER.matcher(placeholder);
    if (!matcher.matches()) {
      throw new IllegalArgumentException("Invalid string literal placeholder: " + placeholder);
    }
    return literals.get(Integer.parseInt(matcher.group(1)));
  }

  /** Returns the FEEL name for a variable, or the original call when no FEEL name is safe. */
  private static String toFeelVariableName(String placeholder, String name, String originalCall) {
    if (SIMPLE_FEEL_NAME.matcher(name).matches() && !FEEL_RESERVED_WORDS.contains(name)) {
      return placeholder;
    }
    if (!name.isEmpty() && !name.contains("`") && !name.contains("\\")) {
      return "`" + placeholder + "`";
    }
    return originalCall;
  }

  /** Escapes static text so that it stays a single FEEL string literal. */
  private static String toFeelStringContent(String text) {
    return text.replace("\\", "\\\\").replace("\"", "\\\"");
  }

  private static String toFeelPropertyAccess(
      String placeholder, String key, String originalAccess) {
    if (SIMPLE_FEEL_NAME.matcher(key).matches() && !FEEL_RESERVED_WORDS.contains(key)) {
      return "." + placeholder;
    }
    if (!key.isEmpty() && !key.contains("`") && !key.contains("\\")) {
      return ".`" + placeholder + "`";
    }
    return originalAccess;
  }

  /**
   * Replaces the content of every JUEL string literal with a placeholder and collects the content
   * (converted to a FEEL double-quoted string body) in the given list. Single-quoted literals are
   * turned into double-quoted ones.
   */
  private static String maskStringLiterals(String expression, List<String> literals) {
    StringBuilder masked = new StringBuilder();
    int i = 0;
    while (i < expression.length()) {
      char c = expression.charAt(i);
      if (c != '"' && c != '\'') {
        masked.append(c);
        i++;
        continue;
      }
      int end = findClosingQuote(expression, i);
      if (end < 0) {
        masked.append(expression, i, expression.length());
        break;
      }
      String content = expression.substring(i + 1, end);
      literals.add(c == '\'' ? toDoubleQuotedContent(content) : content);
      masked
          .append('"')
          .append(LITERAL_PLACEHOLDER_START)
          .append(literals.size() - 1)
          .append(LITERAL_PLACEHOLDER_END)
          .append('"');
      i = end + 1;
    }
    return masked.toString();
  }

  private static int findClosingQuote(String expression, int openingQuoteIndex) {
    char quote = expression.charAt(openingQuoteIndex);
    for (int j = openingQuoteIndex + 1; j < expression.length(); j++) {
      char c = expression.charAt(j);
      if (c == '\\') {
        j++;
      } else if (c == quote) {
        return j;
      }
    }
    return -1;
  }

  private static String toDoubleQuotedContent(String singleQuotedContent) {
    StringBuilder content = new StringBuilder();
    for (int j = 0; j < singleQuotedContent.length(); j++) {
      char c = singleQuotedContent.charAt(j);
      if (c == '\\' && j + 1 < singleQuotedContent.length()) {
        char next = singleQuotedContent.charAt(++j);
        if (next == '\'') {
          content.append('\'');
        } else {
          content.append(c).append(next);
        }
      } else if (c == '"') {
        content.append("\\\"");
      } else {
        content.append(c);
      }
    }
    return content.toString();
  }

  private static String restoreStringLiterals(String masked, List<String> literals) {
    return LITERAL_PLACEHOLDER
        .matcher(masked)
        .replaceAll(
            match -> Matcher.quoteReplacement(literals.get(Integer.parseInt(match.group(1)))));
  }

  /**
   * Blanks the content of string literals and FEEL backtick names so that detectors only see code.
   * Quotes inside a backtick name (e.g. {@code x.`O'Reilly`}) must not open a literal.
   */
  private static String withoutStringLiteralContent(String expression) {
    StringBuilder stripped = new StringBuilder();
    int i = 0;
    while (i < expression.length()) {
      char c = expression.charAt(i);
      int end;
      if (c == '"' || c == '\'') {
        end = findClosingQuote(expression, i);
      } else if (c == '`') {
        end = expression.indexOf('`', i + 1);
      } else {
        stripped.append(c);
        i++;
        continue;
      }
      if (end < 0) {
        stripped.append(expression, i, expression.length());
        break;
      }
      stripped.append(c).append(c);
      i = end + 1;
    }
    return stripped.toString();
  }
}
