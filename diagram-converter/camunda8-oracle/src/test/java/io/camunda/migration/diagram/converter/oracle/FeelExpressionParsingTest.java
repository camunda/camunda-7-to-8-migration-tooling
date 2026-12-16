/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.oracle;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.migration.diagram.converter.ConverterProperties;
import io.camunda.migration.diagram.converter.ConverterPropertiesFactory;
import io.camunda.migration.diagram.converter.DefaultConverterProperties;
import io.camunda.migration.diagram.converter.DiagramConverter;
import io.camunda.migration.diagram.converter.DiagramConverterFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;
import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.dmn.Dmn;
import org.camunda.bpm.model.dmn.DmnModelInstance;
import org.camunda.feel.api.FeelEngineApi;
import org.camunda.feel.api.FeelEngineBuilder;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.TypeDescription;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.Constructor;

class FeelExpressionParsingTest {
  private static final String FEEL_EXPRESSION_PREFIX = "=";
  private static final List<String> DMN_FIXTURES =
      List.of(
          "first.dmn",
          "testing-dmn.dmn",
          "required-decision-outputs/c7-bindings.dmn",
          "required-decision-outputs/c7-style.dmn",
          "required-decision-outputs/c8-style.dmn");
  private static final Set<String> DMN_EXPRESSION_CONTAINERS =
      Set.of(
          "inputExpression",
          "literalExpression",
          "outputEntry",
          "defaultOutputEntry",
          "inputEntry",
          "inputValues",
          "outputValues");
  private static final Set<String> DMN_UNARY_TEST_CONTAINERS =
      Set.of("inputEntry", "inputValues", "outputValues");
  private static final FeelEngineApi FEEL_ENGINE = FeelEngineBuilder.forJava().build();

  @Test
  void shouldParseEveryGeneratedBpmnFeelExpression() throws Exception {
    List<String> invalidExpressions = new ArrayList<>();

    for (BpmnConversionCase testCase : loadBpmnConversionCases()) {
      BpmnModelInstance model = wrapSnippetInProcess(testCase.givenBpmn);
      DefaultConverterProperties localProperties = new DefaultConverterProperties();
      localProperties.setAppendDocumentation(false);
      applyProperties(localProperties, testCase.properties);
      ConverterProperties properties =
          ConverterPropertiesFactory.getInstance().merge(localProperties);

      DiagramConverter converter = DiagramConverterFactory.getInstance().get();
      converter.convert(model, properties);

      Document document = parseXml(Bpmn.convertToString(model));
      collectBpmnFeelExpressions(document.getDocumentElement(), testCase.name, invalidExpressions);
    }

    assertThat(invalidExpressions)
        .as("Every generated FEEL expression in BPMN conversion fixtures must parse")
        .isEmpty();
  }

  @Test
  void shouldParseEveryConvertedDmnFeelExpression() throws Exception {
    List<String> invalidExpressions = new ArrayList<>();

    for (String fixture : DMN_FIXTURES) {
      DmnModelInstance model;
      try (InputStream input = resource(fixture)) {
        model = Dmn.readModelFromStream(input);
      }
      Document document = (Document) model.getDocument().getDomSource().getNode();
      Set<Element> nonFeelExpressions = findNonFeelExpressions(document.getDocumentElement());
      DiagramConverter converter = DiagramConverterFactory.getInstance().get();
      converter.check(fixture, model, ConverterPropertiesFactory.getInstance().get());

      collectDmnFeelExpressions(
          document.getDocumentElement(), fixture, nonFeelExpressions, invalidExpressions);
    }

    assertThat(invalidExpressions).as("Every converted DMN FEEL expression must parse").isEmpty();
  }

  @Test
  void shouldSkipUnsupportedLanguagesButParseFeelAndJuelExpressions() throws Exception {
    Document document =
        parseXml(
            """
            <definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/" expressionLanguage="javascript">
              <literalExpression>
                <text>var x = 1;</text>
              </literalExpression>
              <literalExpression id="javascriptOverride" expressionLanguage="javascript">
                <text>var x = 1;</text>
              </literalExpression>
              <literalExpression expressionLanguage="feel"><text>if then</text></literalExpression>
              <literalExpression id="juel" expressionLanguage="juel"><text>if then</text></literalExpression>
            </definitions>
            """);
    Set<Element> nonFeelExpressions = findNonFeelExpressions(document.getDocumentElement());
    List<String> invalidExpressions = new ArrayList<>();

    collectDmnFeelExpressions(
        document.getDocumentElement(),
        "no-id-expressions.dmn",
        nonFeelExpressions,
        invalidExpressions);

    assertThat(invalidExpressions)
        .containsExactly(
            "no-id-expressions.dmn <literalExpression>: if then",
            "no-id-expressions.dmn <literalExpression#juel>: if then");
  }

  private static void collectBpmnFeelExpressions(
      Element element, String testCaseName, List<String> invalidExpressions) {
    String elementId = element.getAttribute("id");
    String elementName = element.getTagName() + (elementId.isBlank() ? "" : "#" + elementId);
    NamedNodeMap attributes = element.getAttributes();
    for (int i = 0; i < attributes.getLength(); i++) {
      Node attribute = attributes.item(i);
      String value = attribute.getNodeValue().trim();
      if (value.startsWith(FEEL_EXPRESSION_PREFIX)) {
        addInvalidExpression(
            value,
            testCaseName + " " + elementName + "@" + attribute.getNodeName(),
            FEEL_ENGINE.parseExpression(stripFeelExpressionPrefix(value)),
            invalidExpressions);
      }
    }

    for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
      if (child instanceof Element childElement) {
        collectBpmnFeelExpressions(childElement, testCaseName, invalidExpressions);
      } else {
        addBpmnTextExpression(child, testCaseName + " " + elementName, invalidExpressions);
      }
    }
  }

  private static void addBpmnTextExpression(
      Node node, String location, List<String> invalidExpressions) {
    if (node.getNodeType() != Node.TEXT_NODE && node.getNodeType() != Node.CDATA_SECTION_NODE) {
      return;
    }
    String value = node.getNodeValue().trim();
    if (!value.startsWith(FEEL_EXPRESSION_PREFIX)) {
      return;
    }
    addInvalidExpression(
        value,
        location,
        FEEL_ENGINE.parseExpression(stripFeelExpressionPrefix(value)),
        invalidExpressions);
  }

  private static void collectDmnFeelExpressions(
      Element element,
      String fixture,
      Set<Element> nonFeelExpressions,
      List<String> invalidExpressions) {
    if ("text".equals(element.getLocalName())) {
      Node parent = element.getParentNode();
      if (parent instanceof Element parentElement) {
        String expressionContainer = parentElement.getLocalName();
        if (DMN_EXPRESSION_CONTAINERS.contains(expressionContainer)
            && !nonFeelExpressions.contains(parentElement)) {
          String expression = element.getTextContent().trim();
          if (!expression.isBlank() && !containsJuel(expression)) {
            var result =
                DMN_UNARY_TEST_CONTAINERS.contains(expressionContainer)
                    ? FEEL_ENGINE.parseUnaryTests(expression)
                    : FEEL_ENGINE.parseExpression(expression);
            String id = parentElement.getAttribute("id");
            addInvalidExpression(
                expression,
                fixture + " <" + expressionContainer + (id.isBlank() ? "" : "#" + id) + ">",
                result,
                invalidExpressions);
          }
        }
      }
    }

    for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
      if (child instanceof Element childElement) {
        collectDmnFeelExpressions(childElement, fixture, nonFeelExpressions, invalidExpressions);
      }
    }
  }

  private static Set<Element> findNonFeelExpressions(Element element) {
    Set<Element> expressions = Collections.newSetFromMap(new IdentityHashMap<>());
    collectNonFeelExpressions(element, "", expressions);
    return expressions;
  }

  private static void collectNonFeelExpressions(
      Element element, String inheritedExpressionLanguage, Set<Element> expressions) {
    String expressionLanguage = element.getAttribute("expressionLanguage");
    if (expressionLanguage.isBlank()) {
      expressionLanguage = inheritedExpressionLanguage;
    }
    if (DMN_EXPRESSION_CONTAINERS.contains(element.getLocalName())
        && !expressionLanguage.isBlank()
        && !"juel".equalsIgnoreCase(expressionLanguage)
        && !expressionLanguage.toLowerCase(Locale.ROOT).contains("feel")) {
      expressions.add(element);
    }

    for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
      if (child instanceof Element childElement) {
        collectNonFeelExpressions(childElement, expressionLanguage, expressions);
      }
    }
  }

  private static void addInvalidExpression(
      String expression,
      String location,
      org.camunda.feel.api.ParseResult parseResult,
      List<String> invalidExpressions) {
    if (parseResult.isFailure()) {
      invalidExpressions.add(location + ": " + expression.trim());
    }
  }

  private static String stripFeelExpressionPrefix(String expression) {
    String trimmed = expression.trim();
    return trimmed.startsWith(FEEL_EXPRESSION_PREFIX)
        ? trimmed.substring(FEEL_EXPRESSION_PREFIX.length())
        : trimmed;
  }

  private static boolean containsJuel(String expression) {
    boolean inFeelString = false;
    boolean escaped = false;
    for (int i = 0; i < expression.length(); i++) {
      char current = expression.charAt(i);
      if (inFeelString) {
        if (escaped) {
          escaped = false;
        } else if (current == '\\') {
          escaped = true;
        } else if (current == '"') {
          inFeelString = false;
        }
      } else if (current == '"') {
        inFeelString = true;
      } else if ((current == '$' || current == '#')
          && i + 1 < expression.length()
          && expression.charAt(i + 1) == '{') {
        return true;
      }
    }
    return false;
  }

  private static BpmnModelInstance wrapSnippetInProcess(String snippetXml) {
    String fullXml =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                     xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                     xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                     xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
                     xmlns:modeler="http://camunda.org/schema/modeler/1.0"
                     targetNamespace="http://camunda.org/examples"
                     modeler:executionPlatform="Camunda Platform" modeler:executionPlatformVersion="7.23.0">
          <bpmn:process id="process" isExecutable="true">
            %s
          </bpmn:process>
        </definitions>
        """
            .formatted(snippetXml);
    return Bpmn.readModelFromStream(
        new ByteArrayInputStream(fullXml.getBytes(StandardCharsets.UTF_8)));
  }

  private static Document parseXml(String xml) throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);
    return factory
        .newDocumentBuilder()
        .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
  }

  private static void applyProperties(
      DefaultConverterProperties target, Map<String, String> properties) {
    properties.forEach((key, value) -> {
      String setterName = "set" + Character.toUpperCase(key.charAt(0)) + key.substring(1);
      Method setter =
          Arrays.stream(DefaultConverterProperties.class.getMethods())
              .filter(method -> method.getName().equals(setterName))
              .filter(method -> method.getParameterCount() == 1)
              .findFirst()
              .orElseThrow(
                  () -> new IllegalArgumentException("Unknown conversion test property: " + key));
      try {
        setter.invoke(target, convertProperty(key, value, setter.getParameterTypes()[0]));
      } catch (ReflectiveOperationException e) {
        throw new IllegalStateException("Failed to set conversion test property: " + key, e);
      }
    });
  }

  private static Object convertProperty(String key, String value, Class<?> type) {
    if (type == String.class) {
      return value;
    }
    if (type == Boolean.class || type == boolean.class) {
      return Boolean.valueOf(value);
    }
    if (type == Integer.class || type == int.class) {
      return Integer.valueOf(value);
    }
    throw new IllegalArgumentException(
        "Unsupported type " + type.getName() + " for conversion test property: " + key);
  }

  private static List<BpmnConversionCase> loadBpmnConversionCases() throws IOException {
    try (InputStream input = resource("BPMN_CONVERSION.yaml")) {
      LoaderOptions options = new LoaderOptions();
      Constructor constructor = new Constructor(BpmnConversionCaseListWrapper.class, options);
      TypeDescription wrapperDescription = new TypeDescription(BpmnConversionCaseListWrapper.class);
      wrapperDescription.addPropertyParameters("categories", BpmnConversionCategory.class);
      constructor.addTypeDescription(wrapperDescription);
      TypeDescription categoryDescription = new TypeDescription(BpmnConversionCategory.class);
      categoryDescription.addPropertyParameters("cases", BpmnConversionCase.class);
      constructor.addTypeDescription(categoryDescription);

      BpmnConversionCaseListWrapper wrapper = new Yaml(constructor).load(input);
      return wrapper.categories.stream().flatMap(category -> category.cases.stream()).toList();
    }
  }

  private static InputStream resource(String path) {
    InputStream stream = FeelExpressionParsingTest.class.getResourceAsStream("/" + path);
    if (stream == null) {
      throw new UncheckedIOException(new IOException("missing fixture " + path));
    }
    return stream;
  }

  public static class BpmnConversionCaseListWrapper {
    public List<BpmnConversionCategory> categories;

    public BpmnConversionCaseListWrapper() {}
  }

  public static class BpmnConversionCategory {
    public String category;
    public List<BpmnConversionCase> cases;

    public BpmnConversionCategory() {}
  }

  public static class BpmnConversionCase {
    public String name;
    public String description;
    public String givenBpmn;
    public String expectedBpmn;
    public String expectedMessages;
    public Map<String, String> properties = new HashMap<>();

    public BpmnConversionCase() {}
  }
}
