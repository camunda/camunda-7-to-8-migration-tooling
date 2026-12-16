/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.expression;

import static io.camunda.migration.diagram.converter.visitor.AbstractDelegateImplementationVisitor.*;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.ToIntBiFunction;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ExpressionTransformer {
  private static final Logger LOG = LoggerFactory.getLogger(ExpressionTransformer.class);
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
  private static final Pattern NOT_EMPTY_OPERATOR =
      Pattern.compile("(?:(?<![\\w$.])not\\s+|!\\s*)empty ");
  private static final Pattern EMPTY_OPERATOR = Pattern.compile("(?<![\\w$.])empty ");
  private static final Pattern INTEGER_LITERAL = Pattern.compile("\\d+");
  private static final Pattern NOT_GROUP_OPERATOR = Pattern.compile("!\\s*(?=\\()");
  private static final Pattern NOT_SYMBOL_OPERATOR = Pattern.compile("!(?![\\(=])");
  private static final Pattern NOT_WORD_OPERATOR = Pattern.compile("(?<![\\w$.])not (?![\\(=])");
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
    if (expressions.size() > 1) {
      // a FEEL if-expression extends as far right as possible, so isolate it when concatenating
      expressions = expressions.stream().map(s -> s.startsWith("if ") ? "(" + s + ")" : s).toList();
    }
    return (dmnMode ? "" : "=") + String.join(" + ", expressions);
  }

  private String handleExpression(String expression) {
    // mask string literals so that operator replacements do not alter their content
    List<String> literals = new ArrayList<>();
    String masked = maskStringLiterals(expression, literals);
    // replace unary operators, keeping a conditional operator inside the operand within it;
    // a negated empty check must negate the complete null comparison
    String replaced =
        rewriteUnaryOperator(masked, NOT_EMPTY_OPERATOR, operand -> "not(" + operand + "=null)");
    replaced = rewriteUnaryOperator(replaced, EMPTY_OPERATOR, operand -> operand + "=null");
    // replace all !(x) with not(x), keeping nested groups whole
    replaced =
        rewriteUnaryOperator(
            replaced,
            NOT_GROUP_OPERATOR,
            ExpressionTransformer::groupOperandEnd,
            operand -> "not" + operand);
    // replace all !x with not(x)
    replaced =
        rewriteUnaryOperator(replaced, NOT_SYMBOL_OPERATOR, operand -> "not(" + operand + ")");
    // replace all not x with not(x)
    replaced = rewriteUnaryOperator(replaced, NOT_WORD_OPERATOR, operand -> "not(" + operand + ")");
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
    return transformConditionalOperator(restoreStringLiterals(replaced, literals));
  }

  /**
   * Rewrites every occurrence of a JUEL unary operator with its complete operand. The operand ends
   * at the first top-level whitespace, conditional operator or closing bracket, so balanced groups
   * such as {@code empty (a ? b : c)} are kept whole.
   */
  private static String rewriteUnaryOperator(
      String expression, Pattern operator, UnaryOperator<String> rewrite) {
    return rewriteUnaryOperator(
        expression, operator, ExpressionTransformer::unaryOperandEnd, rewrite);
  }

  private static String rewriteUnaryOperator(
      String expression,
      Pattern operator,
      ToIntBiFunction<String, Integer> operandEnd,
      UnaryOperator<String> rewrite) {
    Matcher matcher = operator.matcher(expression);
    StringBuilder result = new StringBuilder();
    int last = 0;
    while (last < expression.length() && matcher.find(last)) {
      int operandStart = matcher.end();
      int end = operandEnd.applyAsInt(expression, operandStart);
      result.append(expression, last, matcher.start());
      if (end == operandStart) {
        result.append(matcher.group());
      } else {
        String operand = expression.substring(operandStart, end);
        result.append(rewrite.apply(rewriteUnaryOperator(operand, operator, operandEnd, rewrite)));
      }
      last = end;
    }
    result.append(expression, Math.min(last, expression.length()), expression.length());
    return result.toString();
  }

  /** Returns the end of the balanced group starting at {@code start}, or {@code start}. */
  private static int groupOperandEnd(String expression, int start) {
    int depth = 0;
    for (int i = start; i < expression.length(); i++) {
      char c = expression.charAt(i);
      if (c == '(') {
        depth++;
      } else if (c == ')' && --depth == 0) {
        return i + 1;
      }
    }
    return start;
  }

  /** Returns the end of a unary operand, or {@code start} if it is empty or unbalanced. */
  private static int unaryOperandEnd(String expression, int start) {
    int depth = 0;
    for (int i = start; i < expression.length(); i++) {
      char c = expression.charAt(i);
      if (c == '(' || c == '[') {
        depth++;
      } else if (c == ')' || c == ']') {
        if (depth == 0) {
          return i;
        }
        depth--;
      } else if (depth == 0 && (Character.isWhitespace(c) || c == '?' || c == ':' || c == ',')) {
        return i;
      }
    }
    return depth == 0 ? expression.length() : start;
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

  /**
   * Transforms the JUEL conditional operator {@code cond ? a : b} into the FEEL expression {@code
   * if cond then a else b}. Handles nested conditionals in grouped expressions and ignores {@code
   * ?} and {@code :} inside string literals and FEEL backtick names.
   */
  private String transformConditionalOperator(String expression) {
    return transformConditionalOperator(expression, false);
  }

  /**
   * @param indexContext whether the expression is a complete subscript, so that integer literal
   *     branches must be shifted from JUEL's zero-based to FEEL's one-based indexing
   */
  private String transformConditionalOperator(String expression, boolean indexContext) {
    int questionMark = findTopLevel(expression, 0, '?');
    if (questionMark < 0) {
      return transformConditionalOperatorInGroups(expression, indexContext);
    }
    int colon = findMatchingColon(expression, questionMark + 1);
    if (colon < 0) {
      return expression;
    }
    return "if "
        + transformConditionalOperator(expression.substring(0, questionMark).trim(), false)
        + " then "
        + transformBranch(expression.substring(questionMark + 1, colon).trim(), indexContext)
        + " else "
        + transformBranch(expression.substring(colon + 1).trim(), indexContext);
  }

  private String transformBranch(String branch, boolean indexContext) {
    if (indexContext) {
      String integerLiteral = unwrapParenthesizedInteger(branch);
      if (integerLiteral != null) {
        return new BigInteger(integerLiteral).add(BigInteger.ONE).toString();
      }
      String constantIndex = constantFeelIndex(branch);
      if (constantIndex != null) {
        return constantIndex;
      }
    }
    return transformConditionalOperator(branch, indexContext);
  }

  private static String unwrapParenthesizedInteger(String expression) {
    String unwrapped = expression;
    while (unwrapped.startsWith("(")
        && unwrapped.endsWith(")")
        && enclosesWholeExpression(unwrapped)) {
      unwrapped = unwrapped.substring(1, unwrapped.length() - 1).trim();
    }
    return INTEGER_LITERAL.matcher(unwrapped).matches() ? unwrapped : null;
  }

  private static boolean enclosesWholeExpression(String expression) {
    int depth = 0;
    for (int i = 0; i < expression.length(); i++) {
      if (expression.charAt(i) == '(') {
        depth++;
      } else if (expression.charAt(i) == ')' && --depth == 0) {
        return i == expression.length() - 1;
      }
    }
    return false;
  }

  /**
   * Evaluates a branch made only of numeric literals and arithmetic with JUEL semantics and returns
   * the equivalent FEEL index, or {@code null} if the branch is not such a constant. A negative
   * JUEL index is out of range and yields null, so it maps to the FEEL index 0, which also yields
   * null.
   */
  private static String constantFeelIndex(String expression) {
    NumericExpressionParser parser = new NumericExpressionParser(expression);
    Number value = parser.evaluate();
    if (value == null) {
      return null;
    }
    if (parser.overflow || value instanceof Double d && (d.isNaN() || d.isInfinite())) {
      // not representable as a constant index, so shift the expression itself
      return "(" + expression + ") + 1";
    }
    // JUEL coerces a numeric list index with Number#intValue
    int index = value.intValue();
    return index < 0 ? "0" : String.valueOf((long) index + 1);
  }

  /**
   * Parses numeric literal arithmetic, evaluating it like JUEL (long, or double for decimals and
   * /).
   */
  private static final class NumericExpressionParser {
    private final String expression;
    private int index;
    private boolean overflow;

    private NumericExpressionParser(String expression) {
      this.expression = expression;
    }

    private Number evaluate() {
      Number value = parseAdditive();
      return value != null && atEnd() ? value : null;
    }

    private Number parseAdditive() {
      Number value = parseMultiplicative();
      while (value != null) {
        if (consume('+')) {
          value = apply(value, parseMultiplicative(), '+');
        } else if (consume('-')) {
          value = apply(value, parseMultiplicative(), '-');
        } else {
          break;
        }
      }
      return value;
    }

    private Number parseMultiplicative() {
      Number value = parseUnary();
      while (value != null) {
        if (consume('*')) {
          value = apply(value, parseUnary(), '*');
        } else if (consume('/')) {
          value = apply(value, parseUnary(), '/');
        } else {
          break;
        }
      }
      return value;
    }

    private Number apply(Number left, Number right, char operator) {
      if (right == null) {
        return null;
      }
      if (operator == '/' || left instanceof Double || right instanceof Double) {
        double l = left.doubleValue();
        double r = right.doubleValue();
        return switch (operator) {
          case '+' -> l + r;
          case '-' -> l - r;
          case '*' -> l * r;
          default -> l / r;
        };
      }
      long l = left.longValue();
      long r = right.longValue();
      try {
        return switch (operator) {
          case '+' -> Math.addExact(l, r);
          case '-' -> Math.subtractExact(l, r);
          default -> Math.multiplyExact(l, r);
        };
      } catch (ArithmeticException e) {
        overflow = true;
        return 0L;
      }
    }

    private Number parseUnary() {
      if (consume('+')) {
        return parseUnary();
      }
      if (consume('-')) {
        Number value = parseUnary();
        if (value instanceof Long l) {
          return -l;
        }
        return value == null ? null : -value.doubleValue();
      }
      return parsePrimary();
    }

    private Number parsePrimary() {
      if (consume('(')) {
        Number value = parseAdditive();
        return value != null && consume(')') ? value : null;
      }
      return parseNumber();
    }

    private Number parseNumber() {
      skipWhitespace();
      int numberStart = index;
      boolean hasDigits = consumeDigits();
      boolean decimal = false;
      if (index < expression.length() && expression.charAt(index) == '.') {
        index++;
        decimal = true;
        hasDigits |= consumeDigits();
      }
      if (!hasDigits) {
        return null;
      }
      if (index < expression.length()
          && (expression.charAt(index) == 'e' || expression.charAt(index) == 'E')) {
        decimal = true;
        index++;
        if (index < expression.length()
            && (expression.charAt(index) == '+' || expression.charAt(index) == '-')) {
          index++;
        }
        if (!consumeDigits()) {
          return null;
        }
      }
      String literal = expression.substring(numberStart, index);
      if (decimal) {
        return Double.parseDouble(literal);
      }
      try {
        return Long.parseLong(literal);
      } catch (NumberFormatException e) {
        overflow = true;
        return 0L;
      }
    }

    private boolean consumeDigits() {
      int start = index;
      while (index < expression.length() && Character.isDigit(expression.charAt(index))) {
        index++;
      }
      return index > start;
    }

    private boolean consume(char expected) {
      skipWhitespace();
      if (index < expression.length() && expression.charAt(index) == expected) {
        index++;
        return true;
      }
      return false;
    }

    private void skipWhitespace() {
      while (index < expression.length() && Character.isWhitespace(expression.charAt(index))) {
        index++;
      }
    }

    private boolean atEnd() {
      skipWhitespace();
      return index == expression.length();
    }
  }

  private String transformConditionalOperatorInGroups(String expression, boolean indexContext) {
    StringBuilder result = new StringBuilder();
    int depth = 0;
    int groupStart = -1;
    char groupOpening = 0;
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
      if (c == '"' || c == '\'' || c == '`') {
        quote = c;
      } else if (c == '(' || c == '[') {
        if (depth == 0) {
          groupStart = i + 1;
          groupOpening = c;
          result.append(c);
        }
        depth++;
        continue;
      } else if ((c == ')' || c == ']') && depth > 0) {
        depth--;
        if (depth == 0) {
          // a subscript is an index context; a group spanning a whole subscript stays one
          boolean groupIndexContext =
              groupOpening == '['
                  || (indexContext
                      && expression.substring(0, groupStart - 1).isBlank()
                      && expression.substring(i + 1).isBlank());
          result.append(
              transformConditionalOperator(expression.substring(groupStart, i), groupIndexContext));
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
      } else if (c == '"' || c == '\'' || c == '`') {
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
