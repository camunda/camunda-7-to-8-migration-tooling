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
import java.util.ArrayList;
import java.util.Arrays;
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
  // Bounds the recursion of the conditional conversion; deeper nesting stays on manual review.
  private static final int MAX_CONDITIONAL_NESTING = 100;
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
        expressions.add(handleExpression(value));
      }
    }
    return (dmnMode ? "" : "=") + String.join(" + ", expressions);
  }

  private boolean isKnownStringExpression(String expression) {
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
    protectedExpression = replaceExecutionGetVariableCalls(protectedExpression, stringLiterals);
    String replaced =
        protectedExpression.indexOf('?') < 0
            ? replaceOperators(protectedExpression, stringLiterals)
            : replaceConditionals(protectedExpression, stringLiterals);
    return restoreStringLiterals(replaced, stringLiterals);
  }

  /**
   * Rewrites the JUEL conditional operator {@code a ? b : c} as the FEEL expression {@code if a
   * then b else c}. The operator has the lowest precedence and is right-associative, so the
   * expression is split at its top-level {@code ?} and {@code :} and each operand is converted on
   * its own. A conditional inside parentheses or brackets is left for manual review.
   */
  private String replaceConditionals(String expression, List<JuelStringLiteral> stringLiterals) {
    int[] position = {0};
    String converted = replaceConditional(expression, position, stringLiterals, 0);
    if (position[0] < expression.length()) {
      throw new UnconvertibleExpressionException("':' without matching '?'");
    }
    return converted;
  }

  private String replaceConditional(
      String expression, int[] position, List<JuelStringLiteral> stringLiterals, int nesting) {
    if (nesting > MAX_CONDITIONAL_NESTING) {
      throw new UnconvertibleExpressionException("conditional nested too deeply");
    }
    int start = position[0];
    int groupDepth = 0;
    for (; position[0] < expression.length(); position[0]++) {
      char character = expression.charAt(position[0]);
      if (character == '(' || character == '[') {
        groupDepth++;
      } else if (character == ')' || character == ']') {
        groupDepth--;
      } else if (character == '?' && groupDepth != 0) {
        throw new UnconvertibleExpressionException("conditional inside a group");
      } else if ((character == '?' || character == ':') && groupDepth == 0) {
        break;
      }
    }
    String operand = expression.substring(start, position[0]).strip();
    if (operand.isEmpty()) {
      throw new UnconvertibleExpressionException("missing conditional operand");
    }
    if (position[0] == expression.length() || expression.charAt(position[0]) == ':') {
      return replaceOperators(operand, stringLiterals);
    }
    // JUEL coerces a string condition to Boolean ('true' is true); FEEL takes the else branch.
    // A literal with a FEEL value is an execution.getVariable key, so it is a variable.
    if (stringLiterals.stream()
        .anyMatch(
            literal -> literal.placeholder().equals(operand) && literal.feelValue() == null)) {
      throw new UnconvertibleExpressionException("string literal as condition");
    }
    String condition = replaceOperators(operand, stringLiterals);
    position[0]++;
    String whenTrue = replaceConditional(expression, position, stringLiterals, nesting + 1);
    if (position[0] == expression.length()) {
      throw new UnconvertibleExpressionException("'?' without matching ':'");
    }
    position[0]++;
    String whenFalse = replaceConditional(expression, position, stringLiterals, nesting + 1);
    return "if " + condition + " then " + whenTrue + " else " + whenFalse;
  }

  private String replaceOperators(String expression, List<JuelStringLiteral> stringLiterals) {
    String replaced =
        expression
            .replaceAll("empty (\\S*)", "$1=null")
            // replace all !x with not(x)
            .replaceAll("!(?![\\(=])([\\S-^]*)", "not($1)")
            // replace all not x with not(x)
            .replaceAll("not (?![\\(=])([\\S-^]*)", "not($1)")
            // replace all x["y"] with x.y
            .replaceAll("\\[\\\"(\\D[^\\]\\[]*)\\\"]", ".$1")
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
    return replaced;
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
}
