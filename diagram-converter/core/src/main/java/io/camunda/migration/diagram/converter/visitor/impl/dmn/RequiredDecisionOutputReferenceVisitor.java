/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.visitor.impl.dmn;

import io.camunda.migration.diagram.converter.DomElementVisitorContext;
import io.camunda.migration.diagram.converter.convertible.AbstractDmnConvertible;
import io.camunda.migration.diagram.converter.convertible.TextConvertible;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformationResult;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformer;
import io.camunda.migration.diagram.converter.message.MessageFactory;
import io.camunda.migration.diagram.converter.visitor.AbstractDmnElementVisitor;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.camunda.bpm.model.xml.instance.DomElement;

/**
 * Detects expressions that reference the output of another decision by its bare output name and
 * rewrites the unambiguous ones.
 *
 * <p>Camunda 7 ({@code DefaultDmnDecisionContext}) evaluates all decisions of the requirement tree
 * of the called decision in one flat variable context: depth first, required decisions in document
 * order, each decision once. After each decision, the outputs of its matched rule are put into the
 * context under their output names, overwriting earlier values. A decision can therefore read the
 * outputs of every decision evaluated before it, including decisions it doesn't require at all.
 *
 * <p>Camunda 8 only exposes the results of direct requirements, each bound to the {@code variable}
 * name of the decision, or its ID if it has none. A decision table with several outputs is bound as
 * a context of its outputs. After conversion, such references evaluate to {@code null}, or to the
 * value of another decision.
 *
 * <p>A reference is rewritten to the Camunda 8 name when the decision Camunda 7 reads it from is
 * unambiguous and every occurrence resolves the same way after the rewrite: the reference becomes
 * {@code decisionId.output}, {@code decisionId} for a single-output table, or the {@code variable}
 * name of a literal expression, and a missing requirement is added to the decision. The rewrite is
 * reported as a review. References that can't be rewritten are still reported as tasks, naming the
 * decision Camunda 7 actually reads: several providers, a provider that doesn't cover every
 * evaluation of the decision, a name bound locally in the expression, a name with spaces occurring
 * unquoted, or a Camunda 8 name that isn't a plain FEEL path. Expressions are checked as {@link
 * TextVisitor} converts them to FEEL; the rewrite applies to the converted expression, so this
 * visitor must run after {@link TextVisitor}.
 */
public class RequiredDecisionOutputReferenceVisitor extends AbstractDmnElementVisitor {
  // possessive, so long literals don't recurse once per character and overflow the stack
  private static final Pattern STRING_LITERAL = Pattern.compile("\"(?:[^\"\\\\]++|\\\\.)*+\"");
  private static final Pattern BACKTICK_NAME = Pattern.compile("`[^`]++`");
  private static final String SIMPLE_NAME_PATTERN = "[A-Za-z_][A-Za-z0-9_]*";
  private static final Pattern SIMPLE_NAME = Pattern.compile(SIMPLE_NAME_PATTERN);
  // FEEL includes whitespace characters that Java's \s does not recognize.
  private static final String FEEL_WHITESPACE_CHARS =
      "\\x{9}-\\x{D}\\x{20}\\x{85}\\x{A0}\\x{1680}\\x{180E}\\x{2000}-\\x{200B}"
          + "\\x{2028}-\\x{2029}\\x{202F}\\x{205F}\\x{3000}\\x{FEFF}";
  private static final String FEEL_WHITESPACE_CLASS = "[" + FEEL_WHITESPACE_CHARS + "]";
  // Java counts some FEEL whitespace (e.g. U+200B, U+FEFF) as identifier-ignorable characters.
  private static final String NAME_PART_CLASS =
      "[\\p{javaJavaIdentifierPart}?&&[^" + FEEL_WHITESPACE_CHARS + "]]";
  private static final String NON_NUMERIC_NAME_PART_CLASS =
      "[\\p{javaJavaIdentifierPart}?&&[^0-9" + FEEL_WHITESPACE_CHARS + "]]";
  private static final String NAME_PART_OR_BACKTICK_CLASS =
      "[\\p{javaJavaIdentifierPart}?`&&[^" + FEEL_WHITESPACE_CHARS + "]]";
  private static final Pattern FEEL_WHITESPACE = Pattern.compile(FEEL_WHITESPACE_CLASS);
  private static final Pattern FEEL_WHITESPACE_ONLY = Pattern.compile(FEEL_WHITESPACE_CLASS + "*");
  // FEEL allows an operator keyword immediately after a numeric literal, e.g. `0in`.
  private static final Pattern COMPACT_NUMBER_OPERATOR =
      Pattern.compile("[0-9]+(?:and|between|else|if|in|not|of|or|return|satisfies|then)");
  private static final String PREDICATE_KEYWORDS =
      "(?:and|or|in|between|instance|of|not|if|then|else|for|some|every|satisfies|return)";
  // A keyword may directly follow a number or unary-test placeholder, e.g. `1in` or `?in`.
  private static final Pattern RANGE_FILTER_PREDICATE_OPERATOR =
      Pattern.compile(
          "(?<!"
              + NAME_PART_CLASS
              + ")(?:[0-9]++(?:\\.[0-9]++)?|\\.[0-9]++|\\?)?"
              + PREDICATE_KEYWORDS
              + "(?!"
              + NON_NUMERIC_NAME_PART_CLASS
              + ")|[=<>]");
  private static final Pattern FILTER_START =
      Pattern.compile(
          "(?:(?<!"
              + NAME_PART_CLASS
              + ")\\p{javaJavaIdentifierStart}(?:(?!"
              + FEEL_WHITESPACE_CLASS
              + ")\\p{javaJavaIdentifierPart})*+|`[^`]+`|\\)|\\]|\\?)"
              + FEEL_WHITESPACE_CLASS
              + "*\\[");

  /** FEEL keywords that introduce an operand, so a following bracket opens a list literal. */
  private static final Pattern FILTER_START_LIST_KEYWORD =
      Pattern.compile(
          "(?:and|between|else|if|in|or|return|satisfies|then)" + FEEL_WHITESPACE_CLASS + "*");

  /** FEEL keywords: a decision whose Camunda 8 name is one of them can't be referenced. */
  private static final Set<String> FEEL_RESERVED_WORDS =
      Set.of(
          "and",
          "or",
          "not",
          "true",
          "false",
          "null",
          "if",
          "then",
          "else",
          "for",
          "in",
          "return",
          "some",
          "every",
          "satisfies",
          "function",
          "between",
          "instance",
          "of");

  /**
   * A simple or backtick-quoted name that isn't part of a longer name, a function call or a context
   * key. Path segments are excluded separately: see {@link #isPathSegment(String, int)}. The
   * lookarounds exclude backticks, so a bare name never matches inside a quoted one.
   */
  private static final Pattern NAME_REFERENCE =
      Pattern.compile(
          "(?<!"
              + NAME_PART_OR_BACKTICK_CLASS
              + ")(`[^`]+`|"
              + SIMPLE_NAME_PATTERN
              + ")(?!"
              + NAME_PART_OR_BACKTICK_CLASS
              + ")(?!"
              + FEEL_WHITESPACE_CLASS
              + "*[(:])");

  /**
   * The resolution of the {@code definitions} element visited last on this thread. Elements are
   * visited depth first, so {@code definitions} is always visited before its expressions. Neither
   * the key nor the resolution references the document, so it isn't retained after the check.
   */
  private static final ThreadLocal<CachedResolution> CACHE = new ThreadLocal<>();

  private record CachedResolution(int definitionsHash, Resolution resolution) {}

  /** Number of (decision, name, provider, top-level decision) entries the resolution keeps. */
  static int resolutionSize(DomElement definitions) {
    return Resolution.of(definitions).visibleOutputs.values().stream()
        .flatMap(names -> names.values().stream())
        .flatMap(providers -> providers.values().stream())
        .mapToInt(Set::size)
        .sum();
  }

  @Override
  public String localName() {
    return "text";
  }

  @Override
  protected boolean canVisit(DomElementVisitorContext context) {
    DomElement element = context.getElement();
    return namespaceUri().contains(element.getNamespaceURI())
        && ("text".equals(element.getLocalName()) || "definitions".equals(element.getLocalName()));
  }

  @Override
  protected void visitDmnElement(DomElementVisitorContext context) {
    DomElement element = context.getElement();
    if ("definitions".equals(element.getLocalName())) {
      CACHE.set(new CachedResolution(element.hashCode(), Resolution.of(element)));
      return;
    }
    DomElement decision = findEnclosingDecision(element);
    if (decision == null) {
      return;
    }
    // A user-provided expression mapping replaces the whole expression; its references are taken
    // as written
    if (ExpressionTransformer.mappedExpression(context, element.getTextContent()) != null) {
      return;
    }
    Resolution resolution = resolution(decision.getParentElement());
    String decisionId = decision.getAttribute("id");
    Map<String, Map<String, Set<String>>> visible = resolution.visibleOutputs(decisionId);
    if (visible.isEmpty()) {
      return;
    }
    Map<String, String> expressionMappings = context.getProperties().getExpressionMappings();
    String expression = toFeel(element.getTextContent());
    if (expression == null || expression.isBlank()) {
      return;
    }
    Set<String> mentionedNames =
        resolution.effectiveMentionedNames(decisionId, decision, expressionMappings);
    List<String> directRequirements = requiredDecisionIds(decision);
    String code = blankCommentsAndStringLiterals(expression);
    String bareCode = blankMatches(BACKTICK_NAME, code);
    // Look up only the names the expression uses, so the cost doesn't grow with the number of
    // visible outputs.
    Set<String> referencedNames = referencedNamesIn(code, bareCode, decisionId, resolution);
    Map<String, String> rewrites = new LinkedHashMap<>();
    Set<String> requirementsToAdd = new LinkedHashSet<>();
    String trimmedExpression = expression.trim();
    for (String name : referencedNames) {
      Map<String, Set<String>> providers = visible.get(name);
      if (providers == null) {
        continue;
      }
      if (providers.size() > 1) {
        context.markExpressionManualTranslation(element.getTextContent());
        context.addMessage(
            MessageFactory.ambiguousRequiredDecisionOutputReference(
                trimmedExpression, name, describeProviders(providers)));
        continue;
      }
      String providerId = providers.keySet().iterator().next();
      String providerBinding = resolution.bindingOf(providerId);
      String replacement = resolution.camunda8Reference(providerId, name);
      boolean indirect = !directRequirements.contains(providerId);
      if (!indirect && name.equals(replacement)) {
        // Camunda 8 binds this name to the same value
        continue;
      }
      // An added requirement binds the provider under its Camunda 8 name; if the decision uses
      // that name for something else (an input variable), the binding would shadow it. The same
      // happens when another requirement is already bound under that name: Camunda 8 merges
      // required results by binding name, so the reference would read the other decision.
      String binding = rootSegment(replacement);
      boolean shadows =
          (indirect && !binding.equals(name) && mentionedNames.contains(binding))
              || (indirect
                  && !resolution
                      .plannedIndirectRequirements(decisionId, decision, expressionMappings)
                      .contains(providerId))
              || collides(resolution, directRequirements, requirementsToAdd, providerId, binding);
      if (shadows
          || !isRewritable(
              bareCode,
              code,
              expression,
              name,
              replacement,
              providerBinding,
              providers,
              resolution.evaluatedIn(decisionId))) {
        context.markExpressionManualTranslation(element.getTextContent());
        context.addMessage(
            MessageFactory.requiredDecisionOutputReference(
                trimmedExpression, name, providerId, replacement, indirect));
        continue;
      }
      if (!name.equals(replacement)) {
        rewrites.put(name, replacement);
      }
      if (indirect) {
        requirementsToAdd.add(providerId);
      }
      context.addMessage(
          MessageFactory.requiredDecisionOutputReferenceFixed(
              trimmedExpression, name, providerId, replacement, indirect));
    }
    String original = element.getTextContent();
    if (!rewrites.isEmpty() || !requirementsToAdd.isEmpty()) {
      context.markExpressionManualTranslation(original);
    }
    if (!rewrites.isEmpty()) {
      context.addConversion(
          TextConvertible.class,
          c -> {
            String content = c.getContent() != null ? c.getContent() : toFeel(original);
            c.setContent(rewriteReferences(content, rewrites));
          });
    }
    if (!requirementsToAdd.isEmpty()) {
      context.addConversion(
          AbstractDmnConvertible.class, c -> requirementsToAdd.forEach(c::addRequirementToAdd));
    }
  }

  /**
   * Plan indirect requirements for the whole decision before rewriting any one text expression. Two
   * providers with the same Camunda 8 binding cannot both be added safely.
   */
  private static Set<String> planIndirectRequirements(
      String decisionId,
      DomElement decision,
      Resolution resolution,
      Map<String, String> expressionMappings) {
    List<String> directRequirements = requiredDecisionIds(decision);
    Set<String> mentionedNames =
        resolution.effectiveMentionedNames(decisionId, decision, expressionMappings);
    Map<String, Set<String>> candidatesByBinding = new LinkedHashMap<>();
    for (DomElement expressionElement : decisionExpressionElements(decision)) {
      String rawExpression = expressionElement.getTextContent();
      if (ExpressionTransformer.mappedExpression(
              expressionElement, expressionMappings, rawExpression)
          != null) {
        continue;
      }
      String expression = toFeel(rawExpression);
      if (expression == null || expression.isBlank()) {
        continue;
      }
      String code = blankCommentsAndStringLiterals(expression);
      String bareCode = blankMatches(BACKTICK_NAME, code);
      for (String name : referencedNamesIn(code, bareCode, decisionId, resolution)) {
        Map<String, Set<String>> providers = resolution.visibleOutputs(decisionId).get(name);
        if (providers == null || providers.size() != 1) {
          continue;
        }
        String providerId = providers.keySet().iterator().next();
        if (directRequirements.contains(providerId)) {
          continue;
        }
        String providerBinding = resolution.bindingOf(providerId);
        String replacement = resolution.camunda8Reference(providerId, name);
        String binding = rootSegment(replacement);
        boolean shadows = !binding.equals(name) && mentionedNames.contains(binding);
        if (shadows
            || collides(resolution, directRequirements, Set.of(), providerId, providerBinding)
            || !isRewritable(
                bareCode,
                code,
                expression,
                name,
                replacement,
                providerBinding,
                providers,
                resolution.evaluatedIn(decisionId))) {
          continue;
        }
        candidatesByBinding
            .computeIfAbsent(providerBinding, ignored -> new LinkedHashSet<>())
            .add(providerId);
      }
    }
    Set<String> planned = new LinkedHashSet<>();
    candidatesByBinding.values().stream()
        .filter(candidates -> candidates.size() == 1)
        .forEach(planned::addAll);
    return Set.copyOf(planned);
  }

  /**
   * Whether every occurrence of the name can be replaced without changing what it resolves to:
   *
   * <ul>
   *   <li>the Camunda 8 reference must be a plain path; a FEEL keyword (a decision can be called
   *       {@code true}) can't be referenced
   *   <li>the name must occur as an identifier: a name with spaces or a FEEL keyword (an output can
   *       be called {@code true}) is only a reference when backtick-quoted
   *   <li>neither the name nor the Camunda 8 reference may be bound locally in the expression: an
   *       iteration variable, an implicit filter item, a field of the current list element in a
   *       filter, a function parameter, or a context key resolves to the local value
   *   <li>the provider must cover every top-level decision whose evaluation reaches this decision;
   *       where Camunda 7 didn't see the output, it read a variable with that name, which a rewrite
   *       would change
   * </ul>
   */
  private static boolean isRewritable(
      String bareCode,
      String code,
      String expression,
      String name,
      String replacement,
      String providerBinding,
      Map<String, Set<String>> providers,
      Set<String> evaluatedIn) {
    String binding = rootSegment(replacement);
    if (!isUsableName(providerBinding) || !isUsableName(binding)) {
      // a FEEL keyword (a decision can be called 'true') can't be referenced
      return false;
    }
    if (!replacement.equals(binding) && !isUsableName(name)) {
      // the output name becomes a path segment; a name with a dot or spaces would read a nested
      // field instead of the output
      return false;
    }
    // a FEEL keyword (an output can be called 'true') is only a reference when backtick-quoted
    boolean bareIdentifier =
        SIMPLE_NAME.matcher(name).matches() && !FEEL_RESERVED_WORDS.contains(name);
    if (!bareIdentifier && isReferenced(bareCode, name)) {
      return false;
    }
    if (isLocallyBound(code, expression, name, SIMPLE_NAME.matcher(name).matches())
        || isLocallyBound(code, expression, binding, true)) {
      return false;
    }
    return providers.values().stream()
        .flatMap(Set::stream)
        .collect(Collectors.toSet())
        .containsAll(evaluatedIn);
  }

  /** Whether the name can be referenced as a bare FEEL identifier. */
  private static boolean isUsableName(String name) {
    return SIMPLE_NAME.matcher(name).matches() && !FEEL_RESERVED_WORDS.contains(name);
  }

  /**
   * Whether another requirement of the decision is bound under the same Camunda 8 name as the
   * provider: Camunda 8 merges required results by binding name, so the reference would read the
   * other decision's result.
   */
  private static boolean collides(
      Resolution resolution,
      List<String> directRequirements,
      Set<String> requirementsToAdd,
      String providerId,
      String binding) {
    return java.util.stream.Stream.concat(directRequirements.stream(), requirementsToAdd.stream())
        .filter(requiredId -> !requiredId.equals(providerId))
        .map(resolution::bindingOf)
        .anyMatch(binding::equals);
  }

  /** The first segment of a Camunda 8 reference: the name the providing decision is bound to. */
  private static String rootSegment(String reference) {
    int dot = reference.indexOf('.');
    return dot < 0 ? reference : reference.substring(0, dot);
  }

  /**
   * Whether the expression binds the name locally, so occurrences resolve to that value: an
   * iteration variable, the implicit filter item or a field of the current list element in a
   * filter, a function parameter or a context key, which can be a bare, backticked or
   * string-literal name.
   */
  private static boolean isLocallyBound(
      String code, String expression, String name, boolean simple) {
    if (isFilterLocallyBound(expression, name)) {
      return true;
    }
    List<String> forms = new ArrayList<>();
    if (simple) {
      forms.add(Pattern.quote(name));
    }
    forms.add("`" + Pattern.quote(name) + "`");
    for (String form : forms) {
      String token =
          "(?<!"
              + NAME_PART_OR_BACKTICK_CLASS
              + ")"
              + form
              + "(?!"
              + NAME_PART_OR_BACKTICK_CLASS
              + ")";
      // Backticks delimit a name, so FEEL needs no whitespace between it and a keyword.
      boolean backticked = form.startsWith("`");
      String iteratorToken = backticked ? form : token;
      String keywordSeparator =
          backticked ? FEEL_WHITESPACE_CLASS + "*" : FEEL_WHITESPACE_CLASS + "+";
      if ( // for x in ..., some x in ... satisfies ..., every x in ... satisfies ...,
      // including further iterators: for a in ..., x in ...; FEEL allows no space after the comma
      Pattern.compile(
                  "(?:(?<!"
                      + NAME_PART_CLASS
                      + ")(?:for|some|every)"
                      + keywordSeparator
                      + "|,)"
                      + FEEL_WHITESPACE_CLASS
                      + "*"
                      + iteratorToken
                      + keywordSeparator
                      + "in")
              .matcher(code)
              .find()
          // function(..., x, ...)
          || Pattern.compile("function" + FEEL_WHITESPACE_CLASS + "*\\([^)]*" + token)
              .matcher(code)
              .find()
          // a context key: {x: 1} or {`x`: 1}
          || Pattern.compile(token + FEEL_WHITESPACE_CLASS + "*:").matcher(code).find()) {
        return true;
      }
    }
    // a context key can be a string literal: {"x": 1}; literals are blank in code
    return Pattern.compile(Pattern.quote("\"" + name + "\"") + FEEL_WHITESPACE_CLASS + "*:")
        .matcher(blankComments(expression))
        .find();
  }

  /**
   * FEEL filters bind the implicit variable {@code item} and the current list element's fields
   * inside a list-filter expression.
   */
  private static boolean isFilterLocallyBound(String expression, String name) {
    String code = blankCommentsAndStringLiterals(expression);
    String delimiterCode = delimiterCode(expression);
    boolean[] intervalOpeners = possibleIntervalOpeners(delimiterCode);
    Matcher matcher = FILTER_START.matcher(code);
    while (matcher.find()) {
      int openBracket = matcher.end() - 1;
      if (FILTER_START_LIST_KEYWORD
          .matcher(code.substring(matcher.start(), openBracket))
          .matches()) {
        continue;
      }
      int closeBracket = matchingCloseBracket(delimiterCode, intervalOpeners, openBracket);
      if (closeBracket < 0) {
        // A range delimiter or mismatched delimiter can obscure the filter boundary.
        return true;
      }
      String filter = code.substring(openBracket + 1, closeBracket);
      boolean rangeSelection =
          containsTopLevelRange(filter)
              && !RANGE_FILTER_PREDICATE_OPERATOR
                  .matcher(blankMatches(BACKTICK_NAME, filter))
                  .find();
      if (!rangeSelection && ("item".equals(name) || containsNameReference(filter, name))) {
        return true;
      }
    }
    return false;
  }

  private static boolean containsNameReference(String expression, String name) {
    String bareCode = blankMatches(BACKTICK_NAME, expression);
    if (SIMPLE_NAME.matcher(name).matches()
        && Pattern.compile(
                "(?<!"
                    + NAME_PART_CLASS
                    + ")"
                    + Pattern.quote(name)
                    + "(?!"
                    + NAME_PART_CLASS
                    + ")")
            .matcher(bareCode)
            .find()) {
      return true;
    }
    return Pattern.compile(
            "(?<!"
                + NAME_PART_OR_BACKTICK_CLASS
                + ")`"
                + Pattern.quote(name)
                + "`(?!"
                + NAME_PART_OR_BACKTICK_CLASS
                + ")")
        .matcher(expression)
        .find();
  }

  /**
   * Expects {@code code} prepared once per expression by {@link #delimiterCode(String)} and {@code
   * intervalOpeners} by {@link #possibleIntervalOpeners(String)}.
   */
  private static int matchingCloseBracket(String code, boolean[] intervalOpeners, int openBracket) {
    List<Character> closingDelimiters = new ArrayList<>();
    closingDelimiters.add(']');
    for (int i = openBracket + 1; i < code.length(); i++) {
      char current = code.charAt(i);
      if (current == '[') {
        closingDelimiters.add(']');
      } else if (current == '(') {
        closingDelimiters.add(')');
      } else if (current == '{') {
        closingDelimiters.add('}');
      } else if (current == ']' || current == ')' || current == '}') {
        if (current == ']'
            && (intervalOpeners[i]
                || expectsOperandBefore(code, i)
                // a filter can't be empty, so its leading `]` opens an interval
                || (closingDelimiters.size() == 1
                    && FEEL_WHITESPACE_ONLY
                        .matcher(code.substring(openBracket + 1, i))
                        .matches()))) {
          // `]` can open a FEEL interval; it cannot close a filter where an operand is expected.
          return -1;
        }
        int last = closingDelimiters.size() - 1;
        if (last < 0 || closingDelimiters.remove(last) != current) {
          return -1;
        }
        if (closingDelimiters.isEmpty()) {
          return i;
        }
      }
    }
    return -1;
  }

  /**
   * Marks every {@code ]} that a {@code ..} follows on the same nesting level before a {@code ,} or
   * an unbalanced closing delimiter: only such a {@code ]} can open a FEEL interval such as {@code
   * ]0..10]}, whatever precedes it. A single backwards pass keeps this linear in the expression.
   */
  private static boolean[] possibleIntervalOpeners(String code) {
    boolean[] result = new boolean[code.length()];
    List<Boolean> enclosingRangeAhead = new ArrayList<>();
    boolean rangeAhead = false;
    for (int i = code.length() - 1; i >= 0; i--) {
      char current = code.charAt(i);
      if (current == ']' || current == ')' || current == '}') {
        result[i] = current == ']' && rangeAhead;
        enclosingRangeAhead.add(rangeAhead);
        rangeAhead = false;
      } else if (current == '[' || current == '(' || current == '{') {
        rangeAhead =
            !enclosingRangeAhead.isEmpty()
                && enclosingRangeAhead.remove(enclosingRangeAhead.size() - 1);
      } else if (current == ',') {
        rangeAhead = false;
      } else if (current == '.' && i + 1 < code.length() && code.charAt(i + 1) == '.') {
        rangeAhead = true;
      }
    }
    return result;
  }

  private static String delimiterCode(String expression) {
    return blankMatchesAsOperand(
        BACKTICK_NAME, blankMatchesAsOperand(STRING_LITERAL, blankComments(expression)));
  }

  private static String blankMatchesAsOperand(Pattern pattern, String expression) {
    char[] result = expression.toCharArray();
    Matcher matcher = pattern.matcher(expression);
    while (matcher.find()) {
      for (int i = matcher.start(); i < matcher.end(); i++) {
        result[i] = i == matcher.start() ? 'x' : ' ';
      }
    }
    return new String(result);
  }

  private static boolean expectsOperandBefore(String expression, int position) {
    int end = position;
    while (end > 0 && isFeelWhitespace(expression.charAt(end - 1))) {
      end--;
    }
    if (end == 0) {
      return false;
    }
    char previous = expression.charAt(end - 1);
    if ("=<>+-*/^,:".indexOf(previous) >= 0) {
      return true;
    }
    int start = end;
    while (start > 0
        && Character.isJavaIdentifierPart(expression.charAt(start - 1))
        && !isFeelWhitespace(expression.charAt(start - 1))) {
      start--;
    }
    String token = expression.substring(start, end);
    return switch (token) {
      case "and", "between", "else", "if", "in", "not", "of", "or", "return", "satisfies", "then" ->
          true;
      default -> COMPACT_NUMBER_OPERATOR.matcher(token).matches();
    };
  }

  private static boolean isFeelWhitespace(char character) {
    return FEEL_WHITESPACE.matcher(Character.toString(character)).matches();
  }

  private static boolean containsTopLevelRange(String expression) {
    String code = blankMatches(BACKTICK_NAME, blankCommentsAndStringLiterals(expression));
    int square = 0;
    int round = 0;
    int curly = 0;
    for (int i = 0; i + 1 < code.length(); i++) {
      char current = code.charAt(i);
      if (current == '.' && code.charAt(i + 1) == '.' && square == 0 && round == 0 && curly == 0) {
        return true;
      }
      switch (current) {
        case '[' -> square++;
        case ']' -> square--;
        case '(' -> round++;
        case ')' -> round--;
        case '{' -> curly++;
        case '}' -> curly--;
        default -> {
          // Other characters do not affect expression nesting.
        }
      }
    }
    return false;
  }

  /**
   * Replaces every reference to the given names: bare occurrences and backtick-quoted ones, which
   * lose their quotes. Occurrences in comments, string literals, path segments, function calls and
   * context keys stay untouched, as do the replacements themselves.
   */
  static String rewriteReferences(String expression, Map<String, String> rewrites) {
    String code = blankCommentsAndStringLiterals(expression);
    String bareCode = blankMatches(BACKTICK_NAME, code);
    List<String> longestFirst =
        rewrites.keySet().stream().sorted((a, b) -> b.length() - a.length()).toList();
    // bare occurrences can't be found inside a quoted name, so they are searched with quoted
    // names blanked; quoted occurrences are searched separately
    List<Edit> edits = new ArrayList<>();
    collectRewrites(
        bareCode,
        longestFirst.stream()
            .filter(name -> SIMPLE_NAME.matcher(name).matches())
            .map(Pattern::quote)
            .collect(Collectors.joining("|")),
        false,
        edits,
        rewrites);
    collectRewrites(
        code,
        longestFirst.stream()
            .map(name -> "`" + Pattern.quote(name) + "`")
            .collect(Collectors.joining("|")),
        true,
        edits,
        rewrites);
    edits.sort(Comparator.comparingInt(Edit::start));
    StringBuilder result = new StringBuilder();
    int position = 0;
    for (Edit edit : edits) {
      // positions in the blanked expressions match the original
      result.append(expression, position, edit.start());
      result.append(edit.replacement());
      position = edit.end();
    }
    return result.append(expression, position, expression.length()).toString();
  }

  private record Edit(int start, int end, String replacement) {}

  private static void collectRewrites(
      String code,
      String alternatives,
      boolean quoted,
      List<Edit> edits,
      Map<String, String> rewrites) {
    if (alternatives.isEmpty()) {
      return;
    }
    Matcher matcher =
        Pattern.compile(
                "(?<!"
                    + NAME_PART_OR_BACKTICK_CLASS
                    + ")("
                    + alternatives
                    + ")(?!"
                    + NAME_PART_OR_BACKTICK_CLASS
                    + ")(?!"
                    + FEEL_WHITESPACE_CLASS
                    + "*[(:])")
            .matcher(code);
    while (matcher.find()) {
      if (isPathSegment(code, matcher.start())) {
        continue;
      }
      String name = matcher.group(1);
      if (quoted) {
        name = name.substring(1, name.length() - 1);
      }
      edits.add(new Edit(matcher.start(), matcher.end(), rewrites.get(name)));
    }
  }

  /** The expression as {@link TextVisitor} converts it. */
  private static String toFeel(String expression) {
    ExpressionTransformationResult transformation =
        ExpressionTransformer.transformToFeelDmn("Text field", expression);
    if (transformation == null || transformation.result() == null) {
      return expression;
    }
    return transformation.result();
  }

  private static Resolution resolution(DomElement definitions) {
    CachedResolution cached = CACHE.get();
    if (cached != null
        && definitions != null
        && cached.definitionsHash() == definitions.hashCode()) {
      return cached.resolution();
    }
    return Resolution.of(definitions);
  }

  private static String describeProviders(Map<String, Set<String>> providers) {
    return providers.entrySet().stream()
        .map(e ->
            "'"
                + e.getKey()
                + "' (when evaluating "
                + e.getValue().stream().map(t -> "'" + t + "'").collect(Collectors.joining(", "))
                + ")")
        .collect(Collectors.joining(", "));
  }

  /**
   * Which outputs each decision sees in Camunda 7, simulated once per {@code definitions} element.
   */
  private static final class Resolution {
    private final Map<String, Decision> decisions = new LinkedHashMap<>();

    /** decision id -> output name -> providing decision id -> top-level decisions */
    private final Map<String, Map<String, Map<String, Set<String>>>> visibleOutputs =
        new HashMap<>();

    private final Map<String, List<String>> nonSimpleNames = new HashMap<>();

    /** decision id -> top-level decisions whose evaluation reaches it */
    private final Map<String, Set<String>> evaluatedIn = new HashMap<>();

    /** decision id -> what was derived from its expressions under one mapping configuration */
    private final Map<String, MappingState> mappingStateByDecision = new HashMap<>();

    static Resolution of(DomElement definitions) {
      Resolution resolution = new Resolution();
      if (definitions != null) {
        resolution.resolve(definitions);
      }
      return resolution;
    }

    Map<String, Map<String, Set<String>>> visibleOutputs(String decisionId) {
      return visibleOutputs.getOrDefault(decisionId, Map.of());
    }

    /** The top-level decisions whose evaluation evaluates the given decision. */
    Set<String> evaluatedIn(String decisionId) {
      return evaluatedIn.getOrDefault(decisionId, Set.of());
    }

    /** Every simple name the decision's expressions mention, also inside string literals. */
    Set<String> mentionedNames(String decisionId) {
      Decision decision = decisions.get(decisionId);
      return decision == null ? Set.of() : decision.mentionedNames();
    }

    /** The name Camunda 8 binds the decision's result to: its variable name, or its ID. */
    String bindingOf(String decisionId) {
      Decision decision = decisions.get(decisionId);
      if (decision == null || decision.variableName() == null) {
        return decisionId;
      }
      return decision.variableName();
    }

    /**
     * Every simple name the decision's expressions mention after applying the expression mappings.
     * Computed once per decision and mapping configuration, as each of the decision's texts needs
     * it.
     */
    Set<String> effectiveMentionedNames(
        String decisionId, DomElement decision, Map<String, String> expressionMappings) {
      return mappingState(decisionId, expressionMappings)
          .mentionedNames(() ->
              RequiredDecisionOutputReferenceVisitor.mentionedNames(decision, expressionMappings));
    }

    Set<String> plannedIndirectRequirements(
        String decisionId, DomElement decision, Map<String, String> expressionMappings) {
      return mappingState(decisionId, expressionMappings)
          .plannedIndirectRequirements(
              () -> planIndirectRequirements(decisionId, decision, this, expressionMappings));
    }

    private MappingState mappingState(String decisionId, Map<String, String> expressionMappings) {
      MappingState state = mappingStateByDecision.get(decisionId);
      if (state == null || state.expressionMappings() != expressionMappings) {
        state = new MappingState(expressionMappings);
        mappingStateByDecision.put(decisionId, state);
      }
      return state;
    }

    /** Visible names that aren't simple identifiers, such as names with spaces. */
    List<String> nonSimpleNames(String decisionId) {
      return nonSimpleNames.computeIfAbsent(
          decisionId,
          id ->
              visibleOutputs(id).keySet().stream()
                  .filter(name -> !SIMPLE_NAME.matcher(name).matches())
                  .toList());
    }

    /**
     * How Camunda 8 references the output of the given decision: the variable name of the decision
     * (or its ID), followed by the output name if a decision table has several outputs.
     */
    String camunda8Reference(String decisionId, String outputName) {
      Decision decision = decisions.get(decisionId);
      String binding = decision.variableName() != null ? decision.variableName() : decisionId;
      return decision.table() && decision.outputNames().size() > 1
          ? binding + "." + outputName
          : binding;
    }

    private void resolve(DomElement definitions) {
      for (DomElement child : definitions.getChildElements()) {
        String id = child.getAttribute("id");
        if ("decision".equals(child.getLocalName()) && id != null && !decisions.containsKey(id)) {
          decisions.put(
              id,
              new Decision(
                  variableName(child),
                  child(child, "decisionTable") != null,
                  outputNamesOf(child),
                  requiredDecisionIds(child),
                  expressionText(child)));
        }
      }
      Map<String, List<String>> requirements = new HashMap<>();
      Set<String> requiredBySomeDecision = new HashSet<>();
      decisions.forEach((id, decision) -> {
        requirements.put(id, decision.requiredDecisionIds());
        requiredBySomeDecision.addAll(decision.requiredDecisionIds());
      });
      // Every decision that no other decision requires can be called. Decisions that are only
      // reachable through a requirement cycle are treated as callable too.
      List<String> roots = new ArrayList<>();
      decisions.keySet().stream()
          .filter(id -> !requiredBySomeDecision.contains(id))
          .forEach(roots::add);
      Set<String> reached = new HashSet<>();
      for (String root : roots) {
        simulate(root, requirements, reached);
      }
      for (String id : decisions.keySet()) {
        if (!reached.contains(id)) {
          simulate(id, requirements, reached);
        }
      }
    }

    /** Camunda 7's evaluation of the given top-level decision. */
    private void simulate(String top, Map<String, List<String>> requirements, Set<String> reached) {
      List<String> order = new ArrayList<>();
      evaluationOrder(top, requirements, new HashSet<>(), order);
      reached.addAll(order);
      for (String id : order) {
        evaluatedIn.computeIfAbsent(id, k -> new LinkedHashSet<>()).add(top);
      }
      Map<String, String> context = new HashMap<>();
      Map<String, String> nonSimpleContext = new LinkedHashMap<>();
      for (String id : order) {
        Decision decision = decisions.get(id);
        Map<String, Map<String, Set<String>>> visible =
            visibleOutputs.computeIfAbsent(id, k -> new LinkedHashMap<>());
        // Keep only the names the decision mentions, so the resolution doesn't grow with the
        // square of the number of decisions.
        for (String name : decision.mentionedNames()) {
          String provider = context.get(name);
          if (provider != null) {
            see(visible, name, provider, top);
          }
        }
        nonSimpleContext.forEach((name, provider) -> {
          if (decision.expressionText().contains(name)) {
            see(visible, name, provider, top);
          }
        });
        for (String name : decision.outputNames()) {
          context.put(name, id);
          if (!SIMPLE_NAME.matcher(name).matches()) {
            nonSimpleContext.put(name, id);
          }
        }
      }
    }

    private static void see(
        Map<String, Map<String, Set<String>>> visible, String name, String provider, String top) {
      visible
          .computeIfAbsent(name, k -> new LinkedHashMap<>())
          .computeIfAbsent(provider, k -> new LinkedHashSet<>())
          .add(top);
    }

    /** Depth first, required decisions in document order, each decision once. */
    private void evaluationOrder(
        String id,
        Map<String, List<String>> requirements,
        Set<String> started,
        List<String> order) {
      if (!decisions.containsKey(id) || !started.add(id)) {
        return;
      }
      for (String required : requirements.get(id)) {
        evaluationOrder(required, requirements, started, order);
      }
      order.add(id);
    }
  }

  /** Lazily computed, decision-wide results that depend on the expression mappings. */
  private static final class MappingState {
    private final Map<String, String> expressionMappings;
    private Set<String> mentionedNames;
    private Set<String> plannedIndirectRequirements;

    MappingState(Map<String, String> expressionMappings) {
      this.expressionMappings = expressionMappings;
    }

    Map<String, String> expressionMappings() {
      return expressionMappings;
    }

    Set<String> mentionedNames(Supplier<Set<String>> compute) {
      if (mentionedNames == null) {
        mentionedNames = compute.get();
      }
      return mentionedNames;
    }

    Set<String> plannedIndirectRequirements(Supplier<Set<String>> compute) {
      if (plannedIndirectRequirements == null) {
        plannedIndirectRequirements = compute.get();
      }
      return plannedIndirectRequirements;
    }
  }

  /** What the resolution needs to know about a decision, without references to the document. */
  private record Decision(
      String variableName,
      boolean table,
      List<String> outputNames,
      List<String> requiredDecisionIds,
      String expressionText,
      Set<String> mentionedNames) {

    Decision(
        String variableName,
        boolean table,
        List<String> outputNames,
        List<String> requiredDecisionIds,
        String expressionText) {
      this(
          variableName,
          table,
          outputNames,
          requiredDecisionIds,
          expressionText,
          simpleNames(expressionText));
    }
  }

  /**
   * The text of all expressions of the decision, before conversion to FEEL. The conversion only
   * rewrites names that occur in the original text, also inside string literals, as in {@code
   * execution.getVariable("name")}, so the names in this text include every name the converted
   * expressions can reference.
   */
  private static String expressionText(DomElement decision) {
    StringBuilder text = new StringBuilder();
    appendExpressionText(decision, text);
    return text.toString();
  }

  private static Set<String> mentionedNames(
      DomElement decision, Map<String, String> expressionMappings) {
    Set<String> names = new HashSet<>();
    for (DomElement expressionElement : decisionExpressionElements(decision)) {
      String expression = expressionElement.getTextContent();
      String mappedExpression =
          ExpressionTransformer.mappedExpression(expressionElement, expressionMappings, expression);
      names.addAll(simpleNames(mappedExpression == null ? expression : mappedExpression));
    }
    return names;
  }

  private static List<DomElement> decisionExpressionElements(DomElement decision) {
    List<DomElement> expressions = new ArrayList<>();
    appendDecisionExpressions(decision, expressions);
    return expressions;
  }

  private static void appendDecisionExpressions(DomElement element, List<DomElement> expressions) {
    for (DomElement child : element.getChildElements()) {
      if ("textAnnotation".equals(child.getLocalName())) {
        continue;
      }
      if ("text".equals(child.getLocalName())) {
        expressions.add(child);
      } else {
        appendDecisionExpressions(child, expressions);
      }
    }
  }

  private static void appendExpressionText(DomElement element, StringBuilder text) {
    for (DomElement child : element.getChildElements()) {
      if ("text".equals(child.getLocalName())) {
        text.append(child.getTextContent()).append('\n');
      } else {
        appendExpressionText(child, text);
      }
    }
  }

  private static Set<String> simpleNames(String text) {
    Set<String> names = new HashSet<>();
    Matcher matcher = SIMPLE_NAME.matcher(text);
    while (matcher.find()) {
      names.add(matcher.group());
    }
    return names;
  }

  private static DomElement findEnclosingDecision(DomElement element) {
    DomElement current = element.getParentElement();
    while (current != null) {
      String localName = current.getLocalName();
      if ("textAnnotation".equals(localName)) {
        return null;
      }
      if ("decision".equals(localName)) {
        return current;
      }
      current = current.getParentElement();
    }
    return null;
  }

  private static List<String> requiredDecisionIds(DomElement decision) {
    List<String> ids = new ArrayList<>();
    for (DomElement requirement : decision.getChildElements()) {
      if (!"informationRequirement".equals(requirement.getLocalName())) {
        continue;
      }
      for (DomElement required : requirement.getChildElements()) {
        if ("requiredDecision".equals(required.getLocalName())) {
          String href = required.getAttribute("href");
          if (href != null && href.startsWith("#") && href.length() > 1) {
            ids.add(href.substring(1));
          }
        }
      }
    }
    return ids;
  }

  private static List<String> outputNamesOf(DomElement decision) {
    List<String> names = new ArrayList<>();
    DomElement table = child(decision, "decisionTable");
    if (table != null) {
      for (DomElement output : table.getChildElements()) {
        if ("output".equals(output.getLocalName())) {
          String name = output.getAttribute("name");
          if (name != null && !name.isBlank()) {
            names.add(name);
          }
        }
      }
      return names;
    }
    String variableName = variableName(decision);
    if (child(decision, "literalExpression") != null && variableName != null) {
      names.add(variableName);
    }
    return names;
  }

  private static String variableName(DomElement decision) {
    DomElement variable = child(decision, "variable");
    if (variable == null) {
      return null;
    }
    String name = variable.getAttribute("name");
    return name == null || name.isBlank() ? null : name;
  }

  private static DomElement child(DomElement element, String localName) {
    if (element == null) {
      return null;
    }
    return element.getChildElements().stream()
        .filter(e -> localName.equals(e.getLocalName()))
        .findFirst()
        .orElse(null);
  }

  /**
   * Blanks every match of the pattern with spaces, keeping length and positions, so positions in
   * the result still match the original expression.
   */
  private static String blankMatches(Pattern pattern, String expression) {
    Matcher matcher = pattern.matcher(expression);
    StringBuilder result = new StringBuilder();
    while (matcher.find()) {
      matcher.appendReplacement(result, " ".repeat(matcher.group().length()));
    }
    matcher.appendTail(result);
    return result.toString();
  }

  private static String blankCommentsAndStringLiterals(String expression) {
    return blankMatches(STRING_LITERAL, blankComments(expression));
  }

  /** Blanks FEEL comments without treating comment markers inside strings or names as comments. */
  private static String blankComments(String expression) {
    char[] result = expression.toCharArray();
    boolean inString = false;
    boolean inBacktickName = false;
    for (int i = 0; i < expression.length(); i++) {
      char current = expression.charAt(i);
      if (inString) {
        if (current == '\\') {
          i++;
        } else if (current == '"') {
          inString = false;
        }
      } else if (inBacktickName) {
        if (current == '`') {
          inBacktickName = false;
        }
      } else if (current == '"') {
        inString = true;
      } else if (current == '`') {
        inBacktickName = true;
      } else if (current == '/' && i + 1 < expression.length() && expression.charAt(i + 1) == '/') {
        int end = expression.indexOf('\n', i + 2);
        end = end < 0 ? expression.length() : end;
        for (int commentIndex = i; commentIndex < end; commentIndex++) {
          result[commentIndex] = ' ';
        }
        i = end - 1;
      } else if (current == '/' && i + 1 < expression.length() && expression.charAt(i + 1) == '*') {
        int commentEnd = expression.indexOf("*/", i + 2);
        int end = commentEnd < 0 ? expression.length() : commentEnd + 2;
        for (int commentIndex = i; commentIndex < end; commentIndex++) {
          result[commentIndex] = ' ';
        }
        i = end - 1;
      }
    }
    return new String(result);
  }

  /**
   * All names the expression references as variables, bare or backtick-quoted, found in one pass
   * over the expression with comments and string literals already blanked.
   */
  private static Set<String> referencesIn(String code) {
    Set<String> names = new LinkedHashSet<>();
    Matcher matcher = NAME_REFERENCE.matcher(code);
    while (matcher.find()) {
      if (!isPathSegment(code, matcher.start())) {
        String name = matcher.group(1);
        names.add(name.startsWith("`") ? name.substring(1, name.length() - 1) : name);
      }
    }
    return names;
  }

  private static Set<String> referencedNamesIn(
      String code, String bareCode, String decisionId, Resolution resolution) {
    Set<String> referencedNames = referencesIn(code);
    // A name with spaces can also occur unquoted; neither engine parses that, but it can't be
    // rewritten, so it is reported as a task. Such names are rare and matched one by one.
    for (String name : resolution.nonSimpleNames(decisionId)) {
      if (!referencedNames.contains(name) && isReferenced(bareCode, name)) {
        referencedNames.add(name);
      }
    }
    return referencedNames;
  }

  /**
   * Whether the expression references the name as a variable: not as part of a longer name, not as
   * a path segment ({@code x.name}), not as a function call and not as a context key.
   */
  private static boolean isReferenced(String expression, String name) {
    Pattern reference =
        Pattern.compile(
            "(?<!"
                + NAME_PART_CLASS
                + ")"
                + Pattern.quote(name)
                + "(?!"
                + NAME_PART_CLASS
                + ")(?!"
                + FEEL_WHITESPACE_CLASS
                + "*[(:])");
    Matcher matcher = reference.matcher(expression);
    while (matcher.find()) {
      if (!isPathSegment(expression, matcher.start())) {
        return true;
      }
    }
    return false;
  }

  /**
   * Whether the name starting at the given index follows a path dot ({@code x.name}, {@code x .
   * name}). FEEL allows whitespace around the dot. A range ({@code 0..name}) isn't a path.
   */
  private static boolean isPathSegment(String expression, int start) {
    int i = start - 1;
    while (i >= 0 && isFeelWhitespace(expression.charAt(i))) {
      i--;
    }
    return i >= 0 && expression.charAt(i) == '.' && (i == 0 || expression.charAt(i - 1) != '.');
  }
}
