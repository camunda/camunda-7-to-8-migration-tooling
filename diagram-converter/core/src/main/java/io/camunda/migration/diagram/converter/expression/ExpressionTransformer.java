/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.expression;

import static io.camunda.migration.diagram.converter.visitor.AbstractDelegateImplementationVisitor.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Set;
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
    String replaced = rewriteUnaryOperator(masked, NOT_EMPTY_OPERATOR, false, "not(", "=null)");
    replaced = rewriteUnaryOperator(replaced, EMPTY_OPERATOR, false, "", "=null");
    // replace all !(x) with not(x), keeping nested groups whole
    replaced = rewriteUnaryOperator(replaced, NOT_GROUP_OPERATOR, true, "not", "");
    // replace all !x with not(x)
    replaced = rewriteUnaryOperator(replaced, NOT_SYMBOL_OPERATOR, false, "not(", ")");
    // replace all not x with not(x)
    replaced = rewriteUnaryOperator(replaced, NOT_WORD_OPERATOR, false, "not(", ")");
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
   * Rewrites every occurrence of a JUEL unary operator with its complete operand into {@code prefix
   * + operand + suffix}, including the occurrences within the operand. The operand ends at the
   * first top-level whitespace, conditional operator or closing bracket, so balanced groups such as
   * {@code empty (a ? b : c)} are kept whole. A group operand is a balanced parenthesized group
   * instead.
   */
  private static String rewriteUnaryOperator(
      String expression, Pattern operator, boolean groupOperand, String prefix, String suffix) {
    // transparent bounds keep the lookarounds of the operator as within the complete expression
    Matcher matcher = operator.matcher(expression).useTransparentBounds(true);
    if (!matcher.find()) {
      return expression;
    }
    UnaryOperands operands = new UnaryOperands(expression);
    StringBuilder result = new StringBuilder(expression.length() + 16);
    // the ends of the operands being rewritten, innermost first; an operator within an operand is
    // rewritten within it, without recursion
    Deque<Integer> operandEnds = new ArrayDeque<>();
    int last = 0;
    while (true) {
      int limit = operandEnds.isEmpty() ? expression.length() : operandEnds.peek();
      matcher.region(last, limit);
      if (last < limit && matcher.find()) {
        int operandStart = matcher.end();
        int end =
            groupOperand
                ? operands.groupEnd(operandStart, limit)
                : operands.unaryEnd(operandStart, limit);
        result.append(expression, last, matcher.start());
        if (end == operandStart) {
          result.append(expression, matcher.start(), operandStart);
        } else {
          result.append(prefix);
          operandEnds.push(end);
        }
        last = operandStart;
      } else {
        result.append(expression, last, limit);
        last = limit;
        if (operandEnds.isEmpty()) {
          return result.toString();
        }
        operandEnds.pop();
        result.append(suffix);
      }
    }
  }

  /**
   * The bracket structure of an expression, computed in one scan so that the end of every unary
   * operand is found without rescanning nested groups or operands.
   */
  private static final class UnaryOperands {
    private final int[] parenthesisCloses;
    // per position, the first top-level operand end from it, or -1 if an unclosed bracket precedes
    private final int[] operandStops;
    // per position, the bracket depth before it
    private final int[] depths;

    private UnaryOperands(String expression) {
      int length = expression.length();
      parenthesisCloses = new int[length];
      int[] bracketCloses = new int[length];
      Arrays.fill(parenthesisCloses, -1);
      Arrays.fill(bracketCloses, -1);
      depths = new int[length + 1];
      int[] openParentheses = new int[8];
      int openParenthesisCount = 0;
      int[] openBrackets = new int[8];
      int openBracketCount = 0;
      for (int i = 0; i < length; i++) {
        char c = expression.charAt(i);
        depths[i + 1] = depths[i];
        if (c == '(' || c == '[') {
          depths[i + 1]++;
          if (openBracketCount == openBrackets.length) {
            openBrackets = Arrays.copyOf(openBrackets, openBracketCount * 2);
          }
          openBrackets[openBracketCount++] = i;
          if (c == '(') {
            if (openParenthesisCount == openParentheses.length) {
              openParentheses = Arrays.copyOf(openParentheses, openParenthesisCount * 2);
            }
            openParentheses[openParenthesisCount++] = i;
          }
        } else if (c == ')' || c == ']') {
          depths[i + 1]--;
          if (openBracketCount > 0) {
            bracketCloses[openBrackets[--openBracketCount]] = i;
          }
          if (c == ')' && openParenthesisCount > 0) {
            parenthesisCloses[openParentheses[--openParenthesisCount]] = i;
          }
        }
      }
      operandStops = new int[length + 1];
      operandStops[length] = length;
      for (int i = length - 1; i >= 0; i--) {
        char c = expression.charAt(i);
        if (c == '(' || c == '[') {
          operandStops[i] = bracketCloses[i] < 0 ? -1 : operandStops[bracketCloses[i] + 1];
        } else if (c == ')'
            || c == ']'
            || Character.isWhitespace(c)
            || c == '?'
            || c == ':'
            || c == ',') {
          operandStops[i] = i;
        } else {
          operandStops[i] = operandStops[i + 1];
        }
      }
    }

    /**
     * Returns the end of the operand starting at {@code start} within {@code [start, limit)}, or
     * {@code start} if it is empty or unbalanced.
     */
    private int unaryEnd(int start, int limit) {
      int stop = operandStops[start];
      if (stop >= 0 && stop <= limit) {
        return stop;
      }
      // no top-level end before the limit: the operand extends to it unless a group is still open
      return depths[limit] == depths[start] ? limit : start;
    }

    /**
     * Returns the end of the balanced group starting at {@code start} within {@code [start,
     * limit)}, or {@code start}.
     */
    private int groupEnd(int start, int limit) {
      if (start >= limit) {
        return start;
      }
      int close = parenthesisCloses[start];
      return close >= 0 && close < limit ? close + 1 : start;
    }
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
    ExpressionGroups groups = new ExpressionGroups(expression);
    StringBuilder result = new StringBuilder(expression.length() + 16);
    // the expression and its groups are expanded through one work stack, so neither nested
    // groups nor nested conditionals recurse or rescan their content
    Deque<Object> pending = new ArrayDeque<>();
    pending.push(new ConditionalGroup(0, expression.length(), false));
    while (!pending.isEmpty()) {
      Object item = pending.pop();
      if (item instanceof ConditionalText text) {
        result.append(text.text());
      } else if (item instanceof ConditionalSlice slice) {
        result.append(expression, slice.start(), slice.end());
      } else if (item instanceof ConditionalGroup group) {
        ConditionalDelimiters delimiters =
            new ConditionalDelimiters(expression, groups, group.start(), group.end());
        pending.push(
            new ConditionalRange(
                group.start(), group.end(), group.indexContext(), false, delimiters));
      } else {
        expandConditionalRange(expression, groups, (ConditionalRange) item, pending);
      }
    }
    return result.toString();
  }

  /**
   * Expands the conditional of a range of a complete expression or group content into the work
   * stack, or its groups if it has none.
   */
  private static void expandConditionalRange(
      String expression, ExpressionGroups groups, ConditionalRange range, Deque<Object> pending) {
    int rangeStart = range.start();
    int rangeEnd = range.end();
    if (range.operand()) {
      // trimmed like String#trim
      while (rangeStart < rangeEnd && expression.charAt(rangeStart) <= ' ') {
        rangeStart++;
      }
      while (rangeEnd > rangeStart && expression.charAt(rangeEnd - 1) <= ' ') {
        rangeEnd--;
      }
    }
    ConditionalDelimiters delimiters = range.delimiters();
    int questionMark = delimiters.firstQuestionMark(rangeStart, rangeEnd);
    if (questionMark < 0) {
      String constantIndex =
          range.operand() && range.indexContext()
              ? constantFeelIndex(expression.substring(rangeStart, rangeEnd))
              : null;
      if (constantIndex != null) {
        pending.push(new ConditionalText(constantIndex));
      } else {
        pushGroups(expression, groups, rangeStart, rangeEnd, range.indexContext(), pending);
      }
      return;
    }
    int colon = delimiters.matchingColon(questionMark);
    if (colon < 0) {
      pending.push(new ConditionalSlice(rangeStart, rangeEnd));
      return;
    }
    // the condition is never an index, the branches are when the conditional is one
    pending.push(new ConditionalRange(colon + 1, rangeEnd, range.indexContext(), true, delimiters));
    pending.push(new ConditionalText(" else "));
    pending.push(
        new ConditionalRange(questionMark + 1, colon, range.indexContext(), true, delimiters));
    pending.push(new ConditionalText(" then "));
    pending.push(new ConditionalRange(rangeStart, questionMark, false, true, delimiters));
    pending.push(new ConditionalText("if "));
  }

  /**
   * Evaluates a branch made only of numeric literals and arithmetic with JUEL semantics and returns
   * the equivalent FEEL index, or {@code null} if the branch is not such a constant. A negative
   * JUEL index is out of range and yields null, so it maps to the FEEL index 0, which also yields
   * null. A branch that is not valid JUEL, such as an integer literal beyond the long range, is not
   * a constant.
   */
  private static String constantFeelIndex(String expression) {
    NumericExpressionParser parser = new NumericExpressionParser(expression);
    Number value = parser.evaluate();
    if (value == null) {
      return null;
    }
    // JUEL coerces a numeric list index with Number#intValue, which wraps longs and saturates
    // doubles
    int index = value.intValue();
    return index < 0 ? "0" : String.valueOf((long) index + 1);
  }

  /**
   * Parses numeric literal arithmetic, evaluating it like JUEL (long with silent overflow, or
   * double for decimals and /).
   */
  private static final class NumericExpressionParser {
    private static final char PLUS_SIGN = 'p';
    private static final char MINUS_SIGN = 'm';
    private final String expression;
    private int index;

    private NumericExpressionParser(String expression) {
      this.expression = expression;
    }

    /**
     * Evaluates the expression with explicit operand and operator stacks, so that deeply nested
     * groups or sign chains do not recurse.
     */
    private Number evaluate() {
      Deque<Number> operands = new ArrayDeque<>();
      Deque<Character> operators = new ArrayDeque<>();
      boolean expectOperand = true;
      while (true) {
        if (expectOperand) {
          if (consume('+')) {
            operators.push(PLUS_SIGN);
          } else if (consume('-')) {
            operators.push(MINUS_SIGN);
          } else if (consume('(')) {
            operators.push('(');
          } else {
            Number number = parseNumber();
            if (number == null) {
              return null;
            }
            operands.push(number);
            expectOperand = false;
          }
        } else if (consume(')')) {
          while (!operators.isEmpty() && operators.peek() != '(') {
            applyOperator(operators.pop(), operands);
          }
          if (operators.isEmpty()) {
            return null;
          }
          operators.pop();
        } else {
          char operator;
          if (consume('+')) {
            operator = '+';
          } else if (consume('-')) {
            operator = '-';
          } else if (consume('*')) {
            operator = '*';
          } else if (consume('/')) {
            operator = '/';
          } else {
            break;
          }
          // the binary operators are left-associative
          while (!operators.isEmpty()
              && operators.peek() != '('
              && precedence(operators.peek()) >= precedence(operator)) {
            applyOperator(operators.pop(), operands);
          }
          operators.push(operator);
          expectOperand = true;
        }
      }
      while (!operators.isEmpty()) {
        char operator = operators.pop();
        if (operator == '(') {
          return null;
        }
        applyOperator(operator, operands);
      }
      return atEnd() ? operands.pop() : null;
    }

    private static int precedence(char operator) {
      return switch (operator) {
        case PLUS_SIGN, MINUS_SIGN -> 3;
        case '*', '/' -> 2;
        default -> 1;
      };
    }

    private static void applyOperator(char operator, Deque<Number> operands) {
      Number right = operands.pop();
      if (operator == PLUS_SIGN) {
        operands.push(right);
      } else if (operator == MINUS_SIGN) {
        operands.push(right instanceof Long l ? (Number) (-l) : (Number) (-right.doubleValue()));
      } else {
        operands.push(apply(operands.pop(), right, operator));
      }
    }

    private static Number apply(Number left, Number right, char operator) {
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
      return switch (operator) {
        case '+' -> l + r;
        case '-' -> l - r;
        default -> l * r;
      };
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
        // JUEL rejects integer literals beyond the long range
        return null;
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

  /**
   * Pushes the top-level text and groups of {@code expression[start, end)} to the work stack, or
   * the range as is if one of its groups is unbalanced.
   */
  private static void pushGroups(
      String expression,
      ExpressionGroups groups,
      int start,
      int end,
      boolean indexContext,
      Deque<Object> pending) {
    int firstCode = start;
    while (firstCode < end && Character.isWhitespace(expression.charAt(firstCode))) {
      firstCode++;
    }
    int lastCode = end - 1;
    while (lastCode > firstCode && Character.isWhitespace(expression.charAt(lastCode))) {
      lastCode--;
    }
    List<Object> items = new ArrayList<>();
    int copied = start;
    for (int i = start; i < end; i++) {
      int close = groups.groupClose(i);
      if (close == ExpressionGroups.NONE) {
        continue;
      }
      if (close < 0 || close >= end) {
        // unbalanced parentheses, leave the expression as is
        pending.push(new ConditionalSlice(start, end));
        return;
      }
      // a subscript is an index context; a group spanning a whole subscript stays one
      boolean groupIndexContext =
          expression.charAt(i) == '[' || (indexContext && i == firstCode && close == lastCode);
      items.add(new ConditionalSlice(copied, i + 1));
      items.add(new ConditionalGroup(i + 1, close, groupIndexContext));
      copied = close;
      i = close;
    }
    items.add(new ConditionalSlice(copied, end));
    for (int i = items.size() - 1; i >= 0; i--) {
      pending.push(items.get(i));
    }
  }

  private record ConditionalRange(
      int start,
      int end,
      boolean indexContext,
      boolean operand,
      ConditionalDelimiters delimiters) {}

  /** The content of a complete expression or group whose conditionals are still to transform. */
  private record ConditionalGroup(int start, int end, boolean indexContext) {}

  private record ConditionalText(String text) {}

  private record ConditionalSlice(int start, int end) {}

  /**
   * The quoting and bracket structure of an expression, computed in one scan so that the ranges of
   * nested groups can be skipped without rescanning them.
   */
  private static final class ExpressionGroups {
    private static final int NONE = -2;
    private static final byte CODE = 0;
    private static final byte QUOTED = 1;
    private static final byte OPENING = 2;
    private static final byte CLOSING = 3;

    private final byte[] kinds;
    // per opening parenthesis or square bracket, its closing one or -1; otherwise NONE
    private final int[] groupCloses;
    // per opening bracket including curly brackets, its closing one or -1; otherwise NONE
    private final int[] nestingCloses;

    private ExpressionGroups(String expression) {
      int length = expression.length();
      kinds = new byte[length];
      groupCloses = new int[length];
      nestingCloses = new int[length];
      Arrays.fill(groupCloses, NONE);
      Arrays.fill(nestingCloses, NONE);
      int[] openGroups = new int[8];
      int openGroupCount = 0;
      int[] openNestings = new int[8];
      int openNestingCount = 0;
      char quote = 0;
      for (int i = 0; i < length; i++) {
        char c = expression.charAt(i);
        if (quote != 0) {
          kinds[i] = QUOTED;
          if (c == '\\') {
            if (i + 1 < length) {
              kinds[i + 1] = QUOTED;
            }
            i++;
          } else if (c == quote) {
            quote = 0;
          }
        } else if (c == '"' || c == '\'' || c == '`') {
          kinds[i] = QUOTED;
          quote = c;
        } else if (c == '(' || c == '[' || c == '{') {
          kinds[i] = OPENING;
          nestingCloses[i] = -1;
          if (openNestingCount == openNestings.length) {
            openNestings = Arrays.copyOf(openNestings, openNestingCount * 2);
          }
          openNestings[openNestingCount++] = i;
          if (c != '{') {
            groupCloses[i] = -1;
            if (openGroupCount == openGroups.length) {
              openGroups = Arrays.copyOf(openGroups, openGroupCount * 2);
            }
            openGroups[openGroupCount++] = i;
          }
        } else if (c == ')' || c == ']' || c == '}') {
          kinds[i] = CLOSING;
          if (openNestingCount > 0) {
            nestingCloses[openNestings[--openNestingCount]] = i;
          }
          if (c != '}' && openGroupCount > 0) {
            groupCloses[openGroups[--openGroupCount]] = i;
          }
        }
      }
    }

    private byte kind(int index) {
      return kinds[index];
    }

    /**
     * Returns the bracket closing the parenthesis or square bracket at {@code index}, -1 if it is
     * not closed, or {@link #NONE} if there is no such opening bracket.
     */
    private int groupClose(int index) {
      return groupCloses[index];
    }

    /** Like {@link #groupClose(int)}, but also for curly brackets. */
    private int nestingClose(int index) {
      return nestingCloses[index];
    }
  }

  /**
   * The top-level conditional delimiters of a range, ignoring those in string literals, FEEL
   * backtick names and groups. Each {@code ?} is paired with the {@code :} that closes it, so a
   * nested conditional in a branch never needs a rescan.
   */
  private static final class ConditionalDelimiters {
    private final int[] questionMarks;
    private final int[] colons;
    private final int count;

    private ConditionalDelimiters(String expression, ExpressionGroups groups, int start, int end) {
      int[] questionMarks = new int[8];
      int[] colons = new int[8];
      int[] open = new int[8];
      int count = 0;
      int openCount = 0;
      int depth = 0;
      scan:
      for (int i = start; i < end; i++) {
        switch (groups.kind(i)) {
          case ExpressionGroups.OPENING -> {
            if (depth != 0) {
              depth++;
              continue;
            }
            // a top-level group holds no top-level delimiter, so it is skipped
            int close = groups.nestingClose(i);
            if (close < 0 || close >= end) {
              // never closed, so no delimiter follows on the top level
              break scan;
            }
            i = close;
          }
          case ExpressionGroups.CLOSING -> depth--;
          case ExpressionGroups.CODE -> {
            char c = expression.charAt(i);
            if (depth == 0 && c == '?') {
              if (count == questionMarks.length) {
                questionMarks = Arrays.copyOf(questionMarks, count * 2);
                colons = Arrays.copyOf(colons, count * 2);
              }
              if (openCount == open.length) {
                open = Arrays.copyOf(open, openCount * 2);
              }
              questionMarks[count] = i;
              colons[count] = -1;
              open[openCount++] = count++;
            } else if (depth == 0 && c == ':' && openCount > 0) {
              colons[open[--openCount]] = i;
            }
          }
          default -> {
            // quoted
          }
        }
      }
      this.questionMarks = questionMarks;
      this.colons = colons;
      this.count = count;
    }

    /** Returns the first top-level {@code ?} in {@code [from, to)}, or -1. */
    private int firstQuestionMark(int from, int to) {
      int index = Arrays.binarySearch(questionMarks, 0, count, from);
      if (index < 0) {
        index = -index - 1;
      }
      return index < count && questionMarks[index] < to ? questionMarks[index] : -1;
    }

    /** Returns the {@code :} closing the given top-level {@code ?}, or -1. */
    private int matchingColon(int questionMark) {
      return colons[Arrays.binarySearch(questionMarks, 0, count, questionMark)];
    }
  }
}
