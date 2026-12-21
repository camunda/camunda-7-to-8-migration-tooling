/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.interceptor;

import static io.camunda.migration.data.impl.logging.VariableServiceLogs.XML_TO_JSON_CONVERSION_ERROR;
import static io.camunda.migration.data.impl.logging.VariableServiceLogs.logEndExecution;
import static io.camunda.migration.data.impl.logging.VariableServiceLogs.logStartExecution;
import static org.camunda.bpm.engine.variable.Variables.SerializationDataFormats.XML;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.migration.data.exception.VariableInterceptorException;
import io.camunda.migration.data.interceptor.VariableContext;
import io.camunda.migration.data.interceptor.VariableInterceptor;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.camunda.bpm.engine.variable.value.ObjectValue;
import org.camunda.bpm.engine.variable.value.SerializableValue;
import org.camunda.bpm.engine.variable.value.TypedValue;
import org.camunda.spin.plugin.variable.type.SpinValueType;
import org.camunda.spin.plugin.variable.value.SpinValue;
import org.springframework.core.annotation.Order;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Opt-in transformer that converts XML variables to JSON during migration from Camunda 7 to Camunda 8.
 * <p>
 * Handles Object variables serialized as {@code application/xml} and Spin XML variables. By default,
 * the built-in {@link ObjectXmlVariableTransformer} and {@link SpinXmlVariableTransformer} migrate XML
 * variables as strings. Register this transformer via the {@code camunda.migrator.interceptors}
 * configuration to migrate them as JSON objects instead, so they can be accessed with FEEL in Camunda 8.
 * <p>
 * Conversion rules:
 * <ul>
 *   <li>Element names become keys; namespace prefixes are dropped (local names are used).</li>
 *   <li>Attributes become keys prefixed with {@code attributePrefix} (default {@code @});
 *       namespace declarations are dropped.</li>
 *   <li>Repeated sibling elements with the same name become a JSON array.</li>
 *   <li>Elements without attributes and child elements become their trimmed text content.</li>
 *   <li>Text content of elements with attributes or child elements is stored under {@code textKey}
 *       (default {@code #text}).</li>
 *   <li>All values are strings; XML carries no type information.</li>
 *   <li>The root element is kept as the single top-level key unless {@code includeRootElement} is
 *       {@code false}.</li>
 *   <li>Conversions that map distinct XML values to the same JSON key are rejected.</li>
 * </ul>
 */
@Order(17)  // Runs after the built-in XML transformers so that the JSON value takes precedence
public class XmlToJsonVariableTransformer implements VariableInterceptor {

  protected static final String XMLNS = "xmlns";

  protected boolean includeRootElement = true;
  protected String attributePrefix = "@";
  protected String textKey = "#text";

  protected ObjectMapper objectMapper = new ObjectMapper();

  @Override
  public Set<Class<?>> getTypes() {
    return Set.of(ObjectValue.class, SpinValue.class);
  }

  @Override
  public void execute(VariableContext context) {
    TypedValue typedValue = context.getC7TypedValue();
    if (!isXml(typedValue)) {
      return;
    }

    String xml = getXml((SerializableValue) typedValue);
    if (xml == null) {
      return;
    }

    logStartExecution(this.getClass(), context.getName());
    Object json = convertXmlToJson(xml);
    if (context.isHistory()) {
      context.setC8Value(writeJsonString(json));
    } else {
      context.setC8Value(json);
    }
    logEndExecution(this.getClass(), context.getName());
  }

  protected boolean isXml(TypedValue typedValue) {
    if (typedValue instanceof ObjectValue objectValue) {
      return XML.getName().equals(objectValue.getSerializationDataFormat());
    }
    return SpinValueType.XML.equals(typedValue.getType());
  }

  protected String getXml(SerializableValue value) {
    String xml = value.getValueSerialized();
    if (xml == null && value instanceof SpinValue && value.isDeserialized() && value.getValue() != null) {
      return value.getValue().toString();
    }
    return xml;
  }

  /**
   * Converts an XML document into a JSON compatible structure of {@link Map}, {@link List} and {@link String}.
   *
   * @param xml the XML document
   * @return the JSON compatible representation
   * @throws VariableInterceptorException if the XML cannot be parsed
   */
  protected Object convertXmlToJson(String xml) {
    Element root = parse(xml).getDocumentElement();
    Object content = convertElement(root);
    if (!includeRootElement) {
      return content;
    }
    Map<String, Object> result = new LinkedHashMap<>();
    result.put(getName(root), content);
    return result;
  }

  protected Document parse(String xml) {
    try {
      DocumentBuilder builder = createDocumentBuilderFactory().newDocumentBuilder();
      builder.setErrorHandler(new DefaultHandler());
      return builder.parse(new InputSource(new StringReader(xml)));
    } catch (ParserConfigurationException | SAXException | IOException e) {
      throw new VariableInterceptorException(XML_TO_JSON_CONVERSION_ERROR, e);
    }
  }

  protected DocumentBuilderFactory createDocumentBuilderFactory() throws ParserConfigurationException {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);
    factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
    factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
    factory.setXIncludeAware(false);
    factory.setExpandEntityReferences(false);
    return factory;
  }

  protected Object convertElement(Element element) {
    Map<String, Object> result = new LinkedHashMap<>();

    NamedNodeMap attributes = element.getAttributes();
    for (int i = 0; i < attributes.getLength(); i++) {
      Attr attribute = (Attr) attributes.item(i);
      if (!isNamespaceDeclaration(attribute)) {
        addUniqueValue(result, attributePrefix + getName(attribute), attribute.getValue());
      }
    }

    Map<String, Object> childElements = new LinkedHashMap<>();
    StringBuilder text = new StringBuilder();
    NodeList children = element.getChildNodes();
    for (int i = 0; i < children.getLength(); i++) {
      Node child = children.item(i);
      switch (child.getNodeType()) {
      case Node.ELEMENT_NODE -> addChild(childElements, getName(child), convertElement((Element) child));
      case Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> text.append(child.getNodeValue());
      default -> {
        // comments and processing instructions carry no data
      }
      }
    }

    for (Map.Entry<String, Object> childElement : childElements.entrySet()) {
      addUniqueValue(result, childElement.getKey(), childElement.getValue());
    }

    String textContent = text.toString().trim();
    if (result.isEmpty()) {
      return textContent;
    }
    if (!textContent.isEmpty()) {
      addUniqueValue(result, textKey, textContent);
    }
    return result;
  }

  protected void addUniqueValue(Map<String, Object> target, String name, Object value) {
    if (target.containsKey(name)) {
      throw new VariableInterceptorException(
          XML_TO_JSON_CONVERSION_ERROR,
          new IllegalArgumentException("Multiple XML values map to the JSON key '" + name + "'."));
    }
    target.put(name, value);
  }

  @SuppressWarnings("unchecked")
  protected void addChild(Map<String, Object> parent, String name, Object value) {
    Object existing = parent.get(name);
    if (existing == null) {
      parent.put(name, value);
    } else if (existing instanceof List) {
      // element values are never lists, so a list can only hold repeated sibling elements
      ((List<Object>) existing).add(value);
    } else {
      List<Object> values = new ArrayList<>();
      values.add(existing);
      values.add(value);
      parent.put(name, values);
    }
  }

  protected boolean isNamespaceDeclaration(Attr attribute) {
    return XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(attribute.getNamespaceURI())
        || XMLNS.equals(attribute.getName())
        || attribute.getName().startsWith(XMLNS + ":");
  }

  protected String getName(Node node) {
    return node.getLocalName() != null ? node.getLocalName() : node.getNodeName();
  }

  protected String writeJsonString(Object json) {
    try {
      return objectMapper.writeValueAsString(json);
    } catch (JsonProcessingException e) {
      throw new VariableInterceptorException(XML_TO_JSON_CONVERSION_ERROR, e);
    }
  }

  public boolean isIncludeRootElement() {
    return includeRootElement;
  }

  public void setIncludeRootElement(boolean includeRootElement) {
    this.includeRootElement = includeRootElement;
  }

  public String getAttributePrefix() {
    return attributePrefix;
  }

  public void setAttributePrefix(String attributePrefix) {
    this.attributePrefix = attributePrefix;
  }

  public String getTextKey() {
    return textKey;
  }

  public void setTextKey(String textKey) {
    this.textKey = textKey;
  }
}
