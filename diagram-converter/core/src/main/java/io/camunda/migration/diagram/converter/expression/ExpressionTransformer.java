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

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamWriteFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.migration.diagram.converter.DomElementVisitorContext;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.lang3.StringUtils;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ExpressionTransformer {
  private static final Logger LOG = LoggerFactory.getLogger(ExpressionTransformer.class);
  private static final Set<String> DMN_EXPRESSION_ELEMENTS =
      Set.of("inputExpression", "literalExpression");
  private static final ExpressionTransformer INSTANCE = new ExpressionTransformer();
  private static final ObjectMapper JSON_MAPPER =
      new ObjectMapper(
              JsonFactory.builder().enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN).build())
          .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
  // Keep exponent expansion bounded; larger literals stay on the manual-review path.
  private static final int MAX_PLAIN_DECIMAL_LENGTH = 1_000;
  private static final Pattern methodInvocationPattern = Pattern.compile("\\.[\\w]*\\(.*\\)");
  private static final Pattern SPIN_METHOD_INVOCATION_PATTERN = Pattern.compile("\\bS\\s*\\(");
  private static final Pattern SPIN_JSON_CONSTRUCTOR_PATTERN =
      Pattern.compile("^S\\s*\\(\\s*'((?:[^'\\\\]|\\\\.)*+)'\\s*\\)$");
  private static final Pattern SPIN_JUEL_EXPRESSION_PATTERN =
      Pattern.compile("^[#$]\\{(S\\s*\\(\\s*'(?:[^'\\\\]|\\\\.)*+'\\s*\\))\\}$");
  private static final Pattern SPIN_PROPERTY_ACCESS_PATTERN =
      Pattern.compile(
          "^([A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)*)\\.prop\\(\\s*([\"'])([A-Za-z_][A-Za-z0-9_]*)\\2\\s*\\)(\\.stringValue\\(\\))?$");
  private static final Pattern JUEL_STRING_LITERAL_PATTERN =
      Pattern.compile("^(?:'(?:[^'\\\\]|\\\\.)*+'|\"(?:[^\"\\\\]|\\\\.)*+\")$");
  private static final Pattern executionPattern = Pattern.compile("execution\\.");
  private static final Pattern methodParameters = Pattern.compile("\\(.*\\)");
  private static final Pattern NOT_EMPTY_OPERATOR =
      Pattern.compile("(?:(?<![\\w$.])not\\s+|!\\s*)empty ");
  private static final Pattern EMPTY_OPERATOR = Pattern.compile("(?<![\\w$.])empty ");
  private static final Pattern NOT_GROUP_OPERATOR = Pattern.compile("!\\s*(?=\\()");
  private static final Pattern NOT_SYMBOL_OPERATOR = Pattern.compile("!(?![\\(=])");
  private static final Pattern NOT_WORD_OPERATOR = Pattern.compile("(?<![\\w$.])not (?![\\(=])");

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
    boolean hasMethodInvocation = INSTANCE.hasMethodInvocation(juelExpression, false);
    boolean hasExecutionOnly = INSTANCE.hasExecutionOnly(juelExpression, false);
    return new ExpressionTransformationResult(
        "job type", juelExpression, expressionWithoutMethod, hasMethodInvocation, hasExecutionOnly);
  }

  public static ExpressionTransformationResult transformToFeel(
      final String context, final String juelExpression) {
    return INSTANCE.transform(context, juelExpression, false);
  }

  public static ExpressionTransformationResult transformToFeelDmn(
      final String context, final String juelExpression) {
    return INSTANCE.transform(context, juelExpression, true);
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
            false,
            true);
    visitorContext.addExpression(result, mapping);
    return result;
  }

  private ExpressionTransformationResult transform(
      String context, String juelExpression, boolean dmnMode) {
    if (juelExpression == null) {
      return null;
    }
    String transform;
    try {
      transform = doTransform(juelExpression, dmnMode);
    } catch (UnconvertibleExpressionException exception) {
      LOG.debug("Unable to convert JUEL expression to FEEL: {}", exception.getMessage());
      return new ExpressionTransformationResult(
          context,
          juelExpression,
          juelExpression,
          hasMethodInvocation(juelExpression, false),
          hasExecutionOnly(juelExpression, false),
          true);
    }
    boolean hasMethodInvocation = transform != null && hasMethodInvocation(transform, true);
    boolean hasExecutionOnly = transform != null && hasExecutionOnly(transform, true);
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

  private Boolean hasMethodInvocation(String expression, boolean feelOutput) {
    // An execution.getVariable call whose key has no FEEL name stays a method invocation.
    String expressionWithoutStringLiterals = withoutStringLiterals(expression, feelOutput, true);
    if (hasSpinInvocation(expressionWithoutStringLiterals)) {
      return true;
    }
    Matcher m = methodInvocationPattern.matcher(expressionWithoutStringLiterals);
    boolean methodMatch = m.find();
    LOG.debug("{} contains method invocation: {}", expression, methodMatch);
    return methodMatch;
  }

  private Boolean hasExecutionOnly(String expression, boolean feelOutput) {
    String expressionWithoutStringLiterals = withoutStringLiterals(expression, feelOutput, false);
    Matcher m = executionPattern.matcher(expressionWithoutStringLiterals);
    boolean executionOnlyMatch = m.find();
    LOG.debug("{} contains execution only: {}", expression, executionOnlyMatch);
    return executionOnlyMatch;
  }

  /**
   * Generated FEEL is scanned as is: every convertible variable lookup was already rewritten, so a
   * remaining one must be flagged, and its strings must not be lexed with JUEL quoting rules.
   */
  private String withoutStringLiterals(
      String expression, boolean feelOutput, boolean keepUnconvertibleVariableCalls) {
    if (feelOutput) {
      return removeStringLiterals(expression, true);
    }
    List<ExpressionSegment> segments = splitInterpolatedExpression(expression);
    if (segments == null || segments.stream().noneMatch(ExpressionSegment::expression)) {
      return removeStringLiterals(
          removeExecutionGetVariableCalls(expression, keepUnconvertibleVariableCalls), false);
    }
    StringBuilder expressionWithoutStringLiterals = new StringBuilder(expression.length());
    boolean firstSegment = true;
    for (ExpressionSegment segment : segments) {
      if (!firstSegment) {
        expressionWithoutStringLiterals.append(' ');
      }
      expressionWithoutStringLiterals.append(
          segment.expression()
              ? removeStringLiterals(
                  removeExecutionGetVariableCalls(segment.value(), keepUnconvertibleVariableCalls),
                  false)
              : " ".repeat(segment.value().length()));
      firstSegment = false;
    }
    return expressionWithoutStringLiterals.toString();
  }

  private String doTransform(final String juelExpression, boolean dmnMode) {
    if (juelExpression == null) {
      return null;
    }
    if (juelExpression.isEmpty()) {
      return dmnMode ? null : "=null";
    }
    Matcher spinJuelExpression = SPIN_JUEL_EXPRESSION_PATTERN.matcher(juelExpression.trim());
    if (spinJuelExpression.matches()) {
      String spinTransformation = transformSpinExpression(spinJuelExpression.group(1));
      if (spinTransformation != null) {
        return (dmnMode ? "" : "=") + spinTransformation;
      }
    }
    // Outer whitespace is markup indentation (Camunda 7 trims it); inner static text is kept.
    List<ExpressionSegment> segments = splitInterpolatedExpression(juelExpression.strip());
    if (segments == null) {
      throw new UnconvertibleExpressionException("unclosed expression boundary");
    }
    if (segments.size() > 1
        && segments.stream()
            .anyMatch(segment ->
                segment.expression() && !isKnownStringExpression(segment.value().trim()))) {
      // JUEL stringifies composite parts, but FEEL string concatenation requires strings.
      throw new UnconvertibleExpressionException("unproven string value in composite expression");
    }
    if (segments.size() == 1
        && !segments.get(0).expression()
        && !segments.get(0).value().trim().isEmpty()) {
      // Static value. Not adding '=' prefix because the value may be a literal reference (e.g.
      // assignee name, error code).
      return juelExpression;
    }
    List<String> expressions = new ArrayList<>();
    for (ExpressionSegment segment : segments) {
      if (!segment.expression()) {
        // Static text is emitted verbatim; its surrounding whitespace is part of the value.
        expressions.add(quoteFeelString(segment.value()));
        continue;
      }
      String value = segment.value().trim();
      if (!value.isEmpty()) {
        String converted = handleExpression(value);
        expressions.add(
            segments.size() > 1 && converted.startsWith("if ") ? "(" + converted + ")" : converted);
      }
    }
    return (dmnMode ? "" : "=") + String.join(" + ", expressions);
  }

  private boolean isKnownStringExpression(String expression) {
    ExpressionGroups groups = new ExpressionGroups(expression);
    Deque<ConditionalRange> pending = new ArrayDeque<>();
    pending.push(
        new ConditionalRange(
            0,
            expression.length(),
            false,
            false,
            new ConditionalDelimiters(expression, groups, 0, expression.length())));
    while (!pending.isEmpty()) {
      ConditionalRange range = pending.pop();
      int start = range.start();
      int end = range.end();
      while (start < end && Character.isWhitespace(expression.charAt(start))) {
        start++;
      }
      while (end > start && Character.isWhitespace(expression.charAt(end - 1))) {
        end--;
      }
      if (start == end) {
        return false;
      }
      if (expression.charAt(start) == '(' && groups.groupClose(start) == end - 1) {
        pending.push(
            new ConditionalRange(
                start + 1,
                end - 1,
                false,
                false,
                new ConditionalDelimiters(expression, groups, start + 1, end - 1)));
        continue;
      }
      int question = range.delimiters().firstQuestionMark(start, end);
      if (question >= 0) {
        int colon = range.delimiters().matchingColon(question);
        if (question == start || colon < 0 || colon >= end) {
          return false;
        }
        pending.push(new ConditionalRange(question + 1, colon, false, false, range.delimiters()));
        pending.push(new ConditionalRange(colon + 1, end, false, false, range.delimiters()));
      } else if (!isKnownStringValue(expression.substring(start, end))) {
        return false;
      }
    }
    return true;
  }

  private boolean isKnownStringValue(String expression) {
    Matcher propertyAccess = SPIN_PROPERTY_ACCESS_PATTERN.matcher(expression);
    if (propertyAccess.matches()) {
      return propertyAccess.group(4) != null;
    }

    if (expression.length() < 2) {
      return false;
    }
    char quote = expression.charAt(0);
    return JUEL_STRING_LITERAL_PATTERN.matcher(expression).matches()
        && decodeJuelStringLiteral(expression.substring(1, expression.length() - 1), quote) != null;
  }

  private List<ExpressionSegment> splitInterpolatedExpression(String expression) {
    List<ExpressionSegment> segments = new ArrayList<>();
    int textStart = 0;
    int index = 0;
    while (index < expression.length()) {
      char character = expression.charAt(index);
      if ((character != '$' && character != '#')
          || index + 1 == expression.length()
          || expression.charAt(index + 1) != '{') {
        index++;
        continue;
      }

      int expressionEnd = findExpressionEnd(expression, index + 2);
      if (expressionEnd < 0) {
        return null;
      }
      if (textStart < index) {
        segments.add(new ExpressionSegment(expression.substring(textStart, index), false));
      }
      segments.add(new ExpressionSegment(expression.substring(index + 2, expressionEnd), true));
      index = expressionEnd + 1;
      textStart = index;
    }
    if (textStart < expression.length()) {
      segments.add(new ExpressionSegment(expression.substring(textStart), false));
    }
    return segments;
  }

  private int findExpressionEnd(String expression, int start) {
    char quote = 0;
    boolean escaped = false;
    for (int index = start; index < expression.length(); index++) {
      char character = expression.charAt(index);
      if (quote != 0) {
        if (escaped) {
          escaped = false;
        } else if (character == '\\') {
          escaped = true;
        } else if (character == quote) {
          quote = 0;
        }
      } else if (character == '\'' || character == '"') {
        quote = character;
      } else if (character == '}') {
        return index;
      }
    }
    return -1;
  }

  private String handleExpression(String expression) {
    String spinTransformation = transformSpinExpression(expression);
    if (spinTransformation != null) {
      return spinTransformation;
    }
    List<JuelStringLiteral> stringLiterals = new ArrayList<>();
    String protectedExpression = maskStringLiterals(expression, stringLiterals);
    if (protectedExpression.indexOf('`') >= 0) {
      // Not JUEL syntax; backticks in the output must only delimit names generated here.
      throw new UnconvertibleExpressionException("backtick outside string literal");
    }
    protectedExpression = replaceExecutionBracketMethodCalls(protectedExpression, stringLiterals);
    protectedExpression = replaceQuotedPropertyAccesses(protectedExpression, stringLiterals);
    String replaced =
        rewriteUnaryOperator(protectedExpression, NOT_EMPTY_OPERATOR, false, "not(", "=null)");
    replaced = rewriteUnaryOperator(replaced, EMPTY_OPERATOR, false, "", "=null");
    replaced = rewriteUnaryOperator(replaced, NOT_GROUP_OPERATOR, true, "not", "");
    replaced = rewriteUnaryOperator(replaced, NOT_SYMBOL_OPERATOR, false, "not(", ")");
    replaced = rewriteUnaryOperator(replaced, NOT_WORD_OPERATOR, false, "not(", ")");
    replaced =
        replaced
            .replaceAll(" gt ", " > ")
            .replaceAll(" lt ", " < ")
            .replaceAll("==", "=")
            .replaceAll(" eq ", " = ")
            .replaceAll(" ne ", " != ")
            .replaceAll(" && ", " and ")
            .replaceAll(" \\|\\| ", " or ");
    replaced = replaceExecutionGetVariableCalls(replaced, stringLiterals);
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
    return transformConditionalOperator(restoreStringLiterals(replaced, stringLiterals));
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

  private String transformSpinExpression(String expression) {
    Matcher propertyAccess = SPIN_PROPERTY_ACCESS_PATTERN.matcher(expression);
    if (propertyAccess.matches()) {
      if (hasReservedFeelPathSegment(propertyAccess.group(1))) {
        return null;
      }
      String property = propertyAccess.group(3);
      if (!FeelReservedWords.isReservedWord(property)) {
        return propertyAccess.group(1) + "." + property;
      }
    }

    Matcher jsonConstructor = SPIN_JSON_CONSTRUCTOR_PATTERN.matcher(expression);
    if (!jsonConstructor.matches()) {
      return null;
    }

    String json = decodeJuelStringLiteral(jsonConstructor.group(1), '\'');
    if (json == null) {
      LOG.debug("Unable to convert Spin JSON expression to FEEL: invalid JUEL string escape");
      return null;
    }

    try {
      JsonNode jsonValue =
          JSON_MAPPER
              .readerFor(JsonNode.class)
              .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
              .readValue(json);
      if (jsonValue != null && containsOversizedDecimal(jsonValue)) {
        LOG.debug(
            "Unable to convert Spin JSON expression to FEEL: decimal exceeds {} characters",
            MAX_PLAIN_DECIMAL_LENGTH);
        return null;
      }
      if (jsonValue != null && containsNonFeelRepresentableText(jsonValue)) {
        LOG.debug(
            "Unable to convert Spin JSON expression to FEEL: JSON text has no FEEL literal form");
        return null;
      }
      // JSON literals are also valid FEEL literals for primitives, contexts, and lists.
      return jsonValue == null ? null : JSON_MAPPER.writeValueAsString(jsonValue);
    } catch (JsonProcessingException exception) {
      LOG.debug("Unable to convert Spin JSON expression to FEEL: {}", expression, exception);
      return null;
    }
  }

  private String maskStringLiterals(String expression, List<JuelStringLiteral> stringLiterals) {
    StringBuilder protectedExpression = new StringBuilder(expression.length());
    int index = 0;
    while (index < expression.length()) {
      char quote = expression.charAt(index);
      if (quote != '\'' && quote != '"') {
        protectedExpression.append(quote);
        index++;
        continue;
      }

      int literalStart = index;
      int contentStart = ++index;
      boolean closed = false;
      while (index < expression.length()) {
        char character = expression.charAt(index);
        if (character == '\\') {
          index += index + 1 < expression.length() ? 2 : 1;
        } else if (character == quote) {
          closed = true;
          break;
        } else {
          index++;
        }
      }
      int contentEnd = index;
      if (closed) {
        index++;
      }

      String literal = expression.substring(literalStart, index);
      String rawValue = expression.substring(contentStart, contentEnd);
      String value = closed ? decodeJuelStringLiteral(rawValue, quote) : null;
      String feelValue = value == null ? literal : null;
      String placeholder = stringLiteralPlaceholder(stringLiterals.size());
      stringLiterals.add(new JuelStringLiteral(placeholder, quote, rawValue, feelValue, value));
      protectedExpression.append(placeholder);
    }
    return protectedExpression.toString();
  }

  private String replaceQuotedPropertyAccesses(
      String expression, List<JuelStringLiteral> stringLiterals) {
    for (int index = 0; index < stringLiterals.size(); index++) {
      JuelStringLiteral stringLiteral = stringLiterals.get(index);
      String access = "[" + stringLiteral.placeholder() + "]";
      if (!expression.contains(access)) {
        continue;
      }
      String feelName = toFeelName(stringLiteral.value());
      // Keep the placeholder until the end so operator rewrites cannot touch the key text.
      expression = expression.replace(access, "." + stringLiteral.placeholder());
      stringLiterals.set(index, stringLiteral.withFeelValue(feelName));
    }
    return expression;
  }

  private String toFeelName(String name) {
    if (name != null && isFeelDotAccessKey(name)) {
      return name;
    }
    if (name != null && isFeelBacktickName(name)) {
      return "`" + name + "`";
    }
    throw new UnconvertibleExpressionException("unsupported quoted name");
  }

  private String toFeelVariableName(String name) {
    if (name != null
        && isFeelDotAccessKey(name)
        && !FeelReservedWords.isReservedVariableName(name)) {
      return name;
    }
    if (name != null
        && !name.isEmpty()
        && name.indexOf('`') < 0
        && name.indexOf('\\') < 0
        && name.indexOf('"') < 0
        && name.chars().noneMatch(character -> character < 0x20)) {
      return "`" + name + "`";
    }
    throw new UnconvertibleExpressionException("unsupported variable name");
  }

  private boolean isFeelDotAccessKey(String key) {
    return key.matches("[A-Za-z_][A-Za-z0-9_]*") && !FeelReservedWords.isReservedWord(key);
  }

  private boolean hasReservedFeelPathSegment(String path) {
    for (String segment : path.split("\\.")) {
      if (FeelReservedWords.isReservedWord(segment)) {
        return true;
      }
    }
    return false;
  }

  private boolean isFeelBacktickName(String key) {
    return !key.isEmpty()
        && key.indexOf('`') < 0
        && key.chars().noneMatch(character -> character < 0x20);
  }

  private String replaceExecutionGetVariableCalls(
      String expression, List<JuelStringLiteral> stringLiterals) {
    for (int index = 0; index < stringLiterals.size(); index++) {
      JuelStringLiteral stringLiteral = stringLiterals.get(index);
      Matcher call = executionGetVariableCall(stringLiteral.placeholder()).matcher(expression);
      if (!call.find()) {
        continue;
      }
      expression = call.replaceAll(Matcher.quoteReplacement(stringLiteral.placeholder()));
      stringLiterals.set(
          index, stringLiteral.withFeelValue(toFeelVariableName(stringLiteral.value())));
    }
    return expression;
  }

  private String replaceExecutionBracketMethodCalls(
      String expression, List<JuelStringLiteral> stringLiterals) {
    for (JuelStringLiteral stringLiteral : stringLiterals) {
      if (!"getVariable".equals(stringLiteral.value())) {
        continue;
      }
      Pattern bracketCall =
          Pattern.compile(
              "(?<![\\w$.])execution\\["
                  + Pattern.quote(stringLiteral.placeholder())
                  + "\\]\\s*\\(");
      expression =
          bracketCall
              .matcher(expression)
              .replaceAll(Matcher.quoteReplacement("execution.getVariable("));
    }
    return expression;
  }

  private String removeExecutionGetVariableCalls(
      String expression, boolean keepUnconvertibleCalls) {
    List<JuelStringLiteral> stringLiterals = new ArrayList<>();
    String protectedExpression = maskStringLiterals(expression, stringLiterals);
    protectedExpression = replaceExecutionBracketMethodCalls(protectedExpression, stringLiterals);
    for (JuelStringLiteral stringLiteral : stringLiterals) {
      if (keepUnconvertibleCalls && !isConvertibleVariableName(stringLiteral.value())) {
        continue;
      }
      protectedExpression =
          executionGetVariableCall(stringLiteral.placeholder())
              .matcher(protectedExpression)
              .replaceAll("");
    }
    return protectedExpression;
  }

  private boolean isConvertibleVariableName(String name) {
    try {
      toFeelVariableName(name);
      return true;
    } catch (UnconvertibleExpressionException exception) {
      return false;
    }
  }

  private Pattern executionGetVariableCall(String placeholder) {
    return Pattern.compile(
        "(?<![\\w$.])execution\\.getVariable\\s*\\(\\s*" + Pattern.quote(placeholder) + "\\s*\\)");
  }

  private String restoreStringLiterals(String expression, List<JuelStringLiteral> stringLiterals) {
    for (JuelStringLiteral stringLiteral : stringLiterals) {
      if (!expression.contains(stringLiteral.placeholder())) {
        continue;
      }
      String feelValue =
          stringLiteral.feelValue() != null
              ? stringLiteral.feelValue()
              : quoteFeelString(stringLiteral.value());
      expression = expression.replace(stringLiteral.placeholder(), feelValue);
    }
    return expression;
  }

  private String decodeJuelStringLiteral(String juelString, char quote) {
    StringBuilder decoded = new StringBuilder(juelString.length());
    for (int index = 0; index < juelString.length(); index++) {
      char character = juelString.charAt(index);
      if (character != '\\') {
        decoded.append(character);
        continue;
      }
      if (index + 1 == juelString.length()) {
        return null;
      }
      char escaped = juelString.charAt(++index);
      if (escaped != '\\' && escaped != quote) {
        return null;
      }
      decoded.append(escaped);
    }
    return decoded.toString();
  }

  private String quoteFeelString(String value) {
    if (!isFeelRepresentable(value)) {
      throw new UnconvertibleExpressionException("string has no FEEL literal form");
    }
    try {
      return JSON_MAPPER.writeValueAsString(value);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException(
          "Unable to serialize JUEL string literal for FEEL", exception);
    }
  }

  private String stringLiteralPlaceholder(int index) {
    return "\u0000" + index + "\u0000";
  }

  private boolean containsOversizedDecimal(JsonNode jsonValue) {
    if (jsonValue.isFloatingPointNumber()
        && plainDecimalLength(jsonValue.decimalValue()) > MAX_PLAIN_DECIMAL_LENGTH) {
      return true;
    }
    for (JsonNode child : jsonValue) {
      if (containsOversizedDecimal(child)) {
        return true;
      }
    }
    return false;
  }

  // FEEL decodes the short escapes for backspace, tab, newline, form feed and carriage return,
  // but not the unicode escapes the JSON serializer emits for other control characters. Its
  // decoder also skips a short escape preceded by a backslash, so an escaped backslash followed by
  // an escaped quote or control character decodes wrongly.
  private boolean isFeelRepresentable(String value) {
    for (int index = 0; index < value.length(); index++) {
      char character = value.charAt(index);
      if (character < 0x20 && "\b\t\n\f\r".indexOf(character) < 0) {
        return false;
      }
      if (character == '\\'
          && index + 1 < value.length()
          && "\"\b\t\n\f\r".indexOf(value.charAt(index + 1)) >= 0) {
        return false;
      }
    }
    return true;
  }

  // FEEL keeps context keys verbatim, so keys must not need any JSON escape.
  private boolean isFeelContextKey(String key) {
    return key.chars()
        .noneMatch(character -> character < 0x20 || character == '"' || character == '\\');
  }

  private boolean containsNonFeelRepresentableText(JsonNode jsonValue) {
    if (jsonValue.isTextual() && !isFeelRepresentable(jsonValue.textValue())) {
      return true;
    }
    if (jsonValue.isObject()) {
      var fields = jsonValue.fields();
      while (fields.hasNext()) {
        var field = fields.next();
        if (!isFeelContextKey(field.getKey())
            || containsNonFeelRepresentableText(field.getValue())) {
          return true;
        }
      }
    } else {
      for (JsonNode child : jsonValue) {
        if (containsNonFeelRepresentableText(child)) {
          return true;
        }
      }
    }
    return false;
  }

  private long plainDecimalLength(BigDecimal value) {
    long signLength = value.signum() < 0 ? 1 : 0;
    long precision = value.precision();
    long scale = value.scale();
    if (scale <= 0) {
      return signLength + precision - scale;
    }
    if (precision > scale) {
      return signLength + precision + 1;
    }
    return signLength + scale + 2;
  }

  private boolean hasSpinInvocation(String expressionWithoutStringLiterals) {
    return SPIN_METHOD_INVOCATION_PATTERN.matcher(expressionWithoutStringLiterals).find();
  }

  /**
   * Blanks string literals. Backtick-delimited names are only blanked in generated FEEL ({@code
   * feelNames}); in JUEL a backtick has no meaning and must not hide the code around it.
   */
  private String removeStringLiterals(String expression, boolean feelNames) {
    StringBuilder expressionWithoutStringLiterals = new StringBuilder(expression);
    char quote = 0;
    boolean escaped = false;
    for (int i = 0; i < expression.length(); i++) {
      char character = expression.charAt(i);
      if (quote != 0) {
        expressionWithoutStringLiterals.setCharAt(i, ' ');
        if (escaped) {
          escaped = false;
        } else if (character == '\\' && quote != '`') {
          escaped = true;
        } else if (character == quote) {
          quote = 0;
        }
      } else if (character == '\'' || character == '"' || (feelNames && character == '`')) {
        // Backticks delimit FEEL names produced for quoted property keys; they have no escapes.
        quote = character;
        expressionWithoutStringLiterals.setCharAt(i, ' ');
      }
    }
    return expressionWithoutStringLiterals.toString();
  }

  private record ExpressionSegment(String value, boolean expression) {}

  private record JuelStringLiteral(
      String placeholder, char quote, String rawValue, String feelValue, String value) {
    private JuelStringLiteral withFeelValue(String newFeelValue) {
      return new JuelStringLiteral(placeholder, quote, rawValue, newFeelValue, value);
    }
  }

  /** Signals that the expression has no safe FEEL equivalent and must be reviewed manually. */
  private static final class UnconvertibleExpressionException extends RuntimeException {
    private UnconvertibleExpressionException(String reason) {
      super(reason, null, false, false);
    }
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
          range.operand()
                  && range.indexContext()
                  && !groups.hasConditionalMarker(rangeStart, rangeEnd)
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
    private final int[] conditionalMarkers;
    // per opening parenthesis or square bracket, its closing one or -1; otherwise NONE
    private final int[] groupCloses;
    // per opening bracket including curly brackets, its closing one or -1; otherwise NONE
    private final int[] nestingCloses;

    private ExpressionGroups(String expression) {
      int length = expression.length();
      kinds = new byte[length];
      groupCloses = new int[length];
      nestingCloses = new int[length];
      int[] conditionalMarkers = new int[8];
      int conditionalMarkerCount = 0;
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
          if (c == '\\' && quote != '`') {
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
        } else if (c == '?') {
          if (conditionalMarkerCount == conditionalMarkers.length) {
            conditionalMarkers = Arrays.copyOf(conditionalMarkers, conditionalMarkerCount * 2);
          }
          conditionalMarkers[conditionalMarkerCount++] = i;
        }
      }
      this.conditionalMarkers = Arrays.copyOf(conditionalMarkers, conditionalMarkerCount);
    }

    private byte kind(int index) {
      return kinds[index];
    }

    private boolean hasConditionalMarker(int start, int end) {
      int index = Arrays.binarySearch(conditionalMarkers, start);
      if (index < 0) {
        index = -index - 1;
      }
      return index < conditionalMarkers.length && conditionalMarkers[index] < end;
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
