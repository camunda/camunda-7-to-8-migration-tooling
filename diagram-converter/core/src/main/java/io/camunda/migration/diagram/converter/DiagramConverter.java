/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter;

import static io.camunda.migration.diagram.converter.NamespaceUri.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencsv.CSVWriterBuilder;
import com.opencsv.ICSVWriter;
import com.samskivert.mustache.Mustache;
import com.samskivert.mustache.Template;
import io.camunda.migration.diagram.converter.DiagramCheckResult.ElementCheckMessage;
import io.camunda.migration.diagram.converter.DiagramCheckResult.ElementCheckResult;
import io.camunda.migration.diagram.converter.DiagramConverter.MustacheContext.MustacheResultContext;
import io.camunda.migration.diagram.converter.DiagramConverter.MustacheContext.MustacheResultContext.MustacheElementResultContext;
import io.camunda.migration.diagram.converter.DiagramConverter.MustacheContext.MustacheResultContext.MustacheElementResultContext.MustacheSeverityContext;
import io.camunda.migration.diagram.converter.DiagramConverter.MustacheContext.MustacheResultContext.MustacheElementResultContext.MustacheSeverityContext.MustacheMessageContext;
import io.camunda.migration.diagram.converter.DomElementVisitorContext.DefaultDomElementVisitorContext;
import io.camunda.migration.diagram.converter.conversion.Conversion;
import io.camunda.migration.diagram.converter.conversion.DataMapperConversion;
import io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible;
import io.camunda.migration.diagram.converter.exception.DiagramAlreadyConvertedException;
import io.camunda.migration.diagram.converter.exception.VisitorException;
import io.camunda.migration.diagram.converter.expression.ExpressionMappings;
import io.camunda.migration.diagram.converter.message.MessageFactory;
import io.camunda.migration.diagram.converter.visitor.AbstractDecisionElementVisitor;
import io.camunda.migration.diagram.converter.visitor.AbstractFilteringVisitor;
import io.camunda.migration.diagram.converter.visitor.AbstractProcessElementVisitor;
import io.camunda.migration.diagram.converter.visitor.DomElementVisitor;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import javax.xml.XMLConstants;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import org.camunda.bpm.model.bpmn.impl.BpmnParser;
import org.camunda.bpm.model.dmn.impl.DmnParser;
import org.camunda.bpm.model.xml.ModelInstance;
import org.camunda.bpm.model.xml.impl.parser.AbstractModelParser;
import org.camunda.bpm.model.xml.impl.util.ModelIoException;
import org.camunda.bpm.model.xml.instance.DomDocument;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Attr;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

public class DiagramConverter {
  private static final Logger LOG = LoggerFactory.getLogger(DiagramConverter.class);
  public static final String EXECUTION_PLATFORM_VERSION_HEADER = "executionPlatformVersion";
  private static final Template MARKDOWN_TEMPLATE;
  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
  private static final Set<String> CAMUNDA_NAMESPACES = Set.of(CAMUNDA, CAMUNDA_DMN);

  static {
    try (InputStream in =
        DiagramConverter.class
            .getClassLoader()
            .getResourceAsStream("bpmn-diagram-check-result.mustache")) {
      MARKDOWN_TEMPLATE = Mustache.compiler().compile(new String(in.readAllBytes()));
    } catch (IOException e) {
      throw new RuntimeException("Error while loading result printer template", e);
    }
  }

  private final List<DomElementVisitor> visitors;
  private final List<Conversion> conversions;
  private final NotificationService notificationService;

  public DiagramConverter(
      List<DomElementVisitor> visitors,
      List<Conversion> conversions,
      NotificationService notificationService) {
    this.visitors = visitors;
    this.conversions = conversions;
    this.notificationService = notificationService;
  }

  public void convert(ModelInstance modelInstance, ConverterProperties properties) {
    check(null, modelInstance, properties);
  }

  public DiagramCheckResult check(
      String filename, ModelInstance modelInstance, ConverterProperties converterProperties) {
    return check(filename, modelInstance.getDocument().getRootElement(), converterProperties);
  }

  private DiagramCheckResult check(
      String filename, DomElement rootElement, ConverterProperties properties) {
    LOG.info("Start checking " + filename);
    String executionPlatformVersion =
        rootElement.getAttribute(MODELER, EXECUTION_PLATFORM_VERSION_HEADER);
    if (executionPlatformVersion != null && executionPlatformVersion.startsWith("8")) {
      throw new DiagramAlreadyConvertedException(executionPlatformVersion);
    }
    DiagramCheckResult result = new DiagramCheckResult();
    result.setFilename(filename);
    result.setConverterVersion(getClass().getPackage().getImplementationVersion());
    DiagramCheckContext context = new DiagramCheckContext();
    traverse(rootElement, result, context, properties);
    addTaskHeaderConflictMessages(result, context, properties);
    LOG.info("Done check");
    LOG.info("Start remove of old elements");
    context
        .getElementsToRemove()
        .forEach(element -> element.getParentElement().removeChild(element));
    context
        .getAttributesToRemove()
        .forEach((element, stringSetMap) ->
            stringSetMap.forEach((namespaceUri, attributes) ->
                attributes.forEach(attribute -> element.removeAttribute(namespaceUri, attribute))));
    LOG.info("Done remove of old elements");
    LOG.info("Start conversion");
    ConversionElementAppender conversionElementAppender = new ConversionElementAppender();
    context
        .getConvertibles()
        .forEach((element, convertible) -> {
          List<ElementCheckMessage> messages = getMessages(element, result);
          List<String> references = getReferences(element, result);
          List<String> referencedBys = getReferencedBys(element, result);
          if (properties.getAppendElements()) {
            conversionElementAppender.appendMessages(element, messages);
            conversionElementAppender.appendReferences(element, references);
            conversionElementAppender.appendReferencedBy(element, referencedBys);
          }
          if ((Boolean.TRUE.equals(properties.getAppendDocumentation())
                  || Boolean.TRUE.equals(properties.getAppendDocumentationOnlyTaskAndWarning()))
              && isBpmn(rootElement.getDocument())) {
            conversionElementAppender.appendDocumentation(
                element,
                collectMessages(result, messages, references),
                Boolean.TRUE.equals(properties.getAppendDocumentationOnlyTaskAndWarning()));
          }
          conversions.forEach(conversion -> conversion.convert(element, convertible, messages));
        });
    if (isBpmn(rootElement.getDocument())) {
      removeEmptyDocumentationElements(rootElement);
    }
    removeUnusedCamundaNamespaceDeclarations(rootElement.getDocument());
    LOG.info("Done with conversion");
    return result;
  }

  /**
   * Reports converted task headers that conflict with headers already present on the element. This
   * runs before the conversion so that the messages are part of the result and the converted model.
   */
  private void addTaskHeaderConflictMessages(
      DiagramCheckResult result, DiagramCheckContext context, ConverterProperties properties) {
    context
        .getConvertibles()
        .forEach((element, convertible) -> {
          if (convertible instanceof AbstractDataMapperConvertible dataMapperConvertible) {
            DefaultDomElementVisitorContext elementContext =
                new DefaultDomElementVisitorContext(
                    element, context, result, notificationService, properties);
            DataMapperConversion.findTaskHeaderConflicts(element, dataMapperConvertible)
                .forEach(conflict ->
                    elementContext.addMessage(
                        MessageFactory.convertedTaskHeaderConflict(
                            conflict.key(), conflict.keptValue(), conflict.droppedValue())));
          }
        });
  }

  private void removeEmptyDocumentationElements(DomElement element) {
    List<DomElement> emptyDocumentationElements =
        element.getChildElements().stream()
            .filter(child -> BPMN.equals(child.getNamespaceURI()))
            .filter(child -> "documentation".equals(child.getLocalName()))
            .filter(child -> child.getChildElements().isEmpty())
            .filter(child -> child.getTextContent().isBlank())
            .toList();
    emptyDocumentationElements.forEach(element::removeChild);
    element.getChildElements().forEach(this::removeEmptyDocumentationElements);
  }

  private void removeUnusedCamundaNamespaceDeclarations(DomDocument document) {
    Node documentNode = document.getDomSource().getNode();
    Set<String> usedNamespaces = collectCamundaNamespaces(documentNode);
    removeUnusedCamundaNamespaceDeclarations(documentNode, usedNamespaces);
  }

  private Set<String> collectCamundaNamespaces(Node node) {
    Set<String> usedNamespaces = new HashSet<>();
    collectCamundaNamespaces(node, usedNamespaces);
    return usedNamespaces;
  }

  private void collectCamundaNamespaces(Node node, Set<String> usedNamespaces) {
    addIfCamundaNamespace(node.getNamespaceURI(), usedNamespaces);
    if (node instanceof Element element) {
      NamedNodeMap attributes = element.getAttributes();
      for (int i = 0; i < attributes.getLength(); i++) {
        Node attribute = attributes.item(i);
        if (isNamespaceDeclaration(attribute)) {
          continue;
        }
        addIfCamundaNamespace(attribute.getNamespaceURI(), usedNamespaces);
        collectQNameNamespace(element, attribute, usedNamespaces);
      }
    }

    Node child = node.getFirstChild();
    while (child != null) {
      collectCamundaNamespaces(child, usedNamespaces);
      child = child.getNextSibling();
    }
  }

  private void collectQNameNamespace(Element element, Node attribute, Set<String> usedNamespaces) {
    String value = attribute.getNodeValue();
    if (value == null) {
      return;
    }
    for (String token : value.trim().split("\\s+")) {
      int separator = token.indexOf(':');
      if (separator > 0 && separator < token.length() - 1) {
        addIfCamundaNamespace(
            element.lookupNamespaceURI(token.substring(0, separator)), usedNamespaces);
      }
    }
  }

  private void addIfCamundaNamespace(String namespaceUri, Set<String> usedNamespaces) {
    if (isCamundaNamespace(namespaceUri)) {
      usedNamespaces.add(namespaceUri);
    }
  }

  private boolean isCamundaNamespace(String namespaceUri) {
    return namespaceUri != null && CAMUNDA_NAMESPACES.contains(namespaceUri);
  }

  private void removeUnusedCamundaNamespaceDeclarations(Node node, Set<String> usedNamespaces) {
    if (node instanceof Element element) {
      NamedNodeMap attributes = element.getAttributes();
      for (int i = attributes.getLength() - 1; i >= 0; i--) {
        Node attribute = attributes.item(i);
        if (isNamespaceDeclaration(attribute)
            && isCamundaNamespace(attribute.getNodeValue())
            && !usedNamespaces.contains(attribute.getNodeValue())) {
          element.removeAttributeNode((Attr) attribute);
        }
      }
    }

    Node child = node.getFirstChild();
    while (child != null) {
      removeUnusedCamundaNamespaceDeclarations(child, usedNamespaces);
      child = child.getNextSibling();
    }
  }

  private boolean isNamespaceDeclaration(Node node) {
    return XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(node.getNamespaceURI());
  }

  private List<ElementCheckMessage> collectMessages(
      DiagramCheckResult result, List<ElementCheckMessage> messages, List<String> references) {
    List<ElementCheckMessage> collectedMessages = new ArrayList<>();
    collectedMessages.addAll(messages);
    collectedMessages.addAll(
        references.stream()
            .flatMap(reference -> getMessages(reference, result).stream())
            .collect(Collectors.toList()));
    return collectedMessages;
  }

  private List<ElementCheckMessage> getMessages(DomElement element, DiagramCheckResult result) {
    return getMessages(element.getAttribute("id"), result);
  }

  private List<ElementCheckMessage> getMessages(String elementId, DiagramCheckResult result) {
    ElementCheckResult elementCheckResult = result.getResult(elementId);
    return elementCheckResult == null ? new ArrayList<>() : elementCheckResult.getMessages();
  }

  private List<String> getReferences(DomElement element, DiagramCheckResult result) {
    ElementCheckResult elementCheckResult = result.getResult(element.getAttribute("id"));
    return elementCheckResult == null ? new ArrayList<>() : elementCheckResult.getReferences();
  }

  private List<String> getReferencedBys(DomElement element, DiagramCheckResult result) {
    ElementCheckResult elementCheckResult = result.getResult(element.getAttribute("id"));
    return elementCheckResult == null ? new ArrayList<>() : elementCheckResult.getReferencedBy();
  }

  private boolean isBpmn(DomDocument document) {
    return determineDiagramType(document) == DiagramType.BPMN;
  }

  private DiagramType determineDiagramType(DomDocument document) {
    if (document.getRootElement().getNamespaceURI().equals(BPMN)) {
      return DiagramType.BPMN;
    }
    if (Arrays.asList(DMN).contains(document.getRootElement().getNamespaceURI())) {
      return DiagramType.DMN;
    }
    throw new IllegalArgumentException(
        "Unknown document namespace: " + document.getRootElement().getNamespaceURI());
  }

  private AbstractModelParser getParser(DomDocument document) {
    return switch (determineDiagramType(document)) {
      case DMN -> new DmnParser();
      case BPMN -> new BpmnParser();
    };
  }

  public void printXml(DomDocument document, boolean prettyPrint, Writer writer) {
    getParser(document).validateModel(document);
    StreamResult result = new StreamResult(writer);
    TransformerFactory transformerFactory = TransformerFactory.newInstance();
    try (InputStream in = getClass().getClassLoader().getResourceAsStream("prettyprint.xsl")) {
      Transformer transformer =
          transformerFactory.newTransformer(new StreamSource(new InputStreamReader(in)));
      transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
      if (prettyPrint) {
        transformer.setOutputProperty(OutputKeys.INDENT, "yes");
        transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
      }
      synchronized (document) {
        transformer.transform(document.getDomSource(), result);
      }
    } catch (TransformerConfigurationException e) {
      throw new ModelIoException("Unable to create a transformer for the model", e);
    } catch (TransformerException e) {
      throw new ModelIoException("Unable to transform model to xml", e);
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }

  private void traverse(
      DomElement element,
      DiagramCheckResult result,
      DiagramCheckContext context,
      ConverterProperties properties) {
    DomElementVisitorContext elementContext =
        new DefaultDomElementVisitorContext(
            element, context, result, notificationService, properties);
    visitors.stream()
        .sorted(Comparator.comparingInt(this::sortVisitor))
        .forEach(visitor -> visit(visitor, element, elementContext));
    element.getChildElements().forEach(child -> traverse(child, result, context, properties));
  }

  private void visit(
      DomElementVisitor visitor, DomElement element, DomElementVisitorContext context) {
    if (visitor instanceof AbstractFilteringVisitor) {
      visitor.visit(context);
      return;
    }

    try {
      visitor.visit(context);
    } catch (Exception e) {
      VisitorException visitorException = new VisitorException(visitor.getClass(), element, e);
      context.notify(visitorException);
      LOG.error("Exception while visiting an element", visitorException);
    }
  }

  private int sortVisitor(DomElementVisitor visitor) {
    if (visitor instanceof AbstractProcessElementVisitor) {
      // apply process element visitors first
      return 2;
    }
    if (visitor instanceof AbstractDecisionElementVisitor) {
      // apply dmn element visitors first
      return 2;
    }
    if (visitor
        .getClass()
        .getPackageName()
        .startsWith(DomElementVisitor.class.getPackage().getName())) {
      // then, apply native implementations
      return 3;
    }
    // everything else is applied last
    return 4;
  }

  public void writeCsvFile(List<DiagramCheckResult> results, Writer writer) {
    try (ICSVWriter csvWriter = new CSVWriterBuilder(writer).withSeparator(';').build()) {
      csvWriter.writeNext(createHeaders());
      csvWriter.writeAll(createLines(results));
    } catch (IOException e) {
      throw new RuntimeException("Error while writing csv file", e);
    }
  }

  public void writeJsonFile(List<DiagramCheckResult> results, Writer writer) {
    try {
      OBJECT_MAPPER.writeValue(writer, createLineItemDTOList(results));
    } catch (IOException e) {
      throw new RuntimeException("Error while writing json file", e);
    }
  }

  /**
   * Writes all Camunda 7 expressions of the given results, without duplicates, together with their
   * Camunda 8 counterparts. The file can be edited and passed back as expression mappings.
   */
  public void writeExpressionsFile(List<DiagramCheckResult> results, Writer writer) {
    try {
      ExpressionMappings.write(ExpressionMappings.collect(results), writer);
    } catch (IOException e) {
      throw new RuntimeException("Error while writing expressions file", e);
    }
  }

  public void writeMarkdownFile(List<DiagramCheckResult> results, Writer writer) {
    MARKDOWN_TEMPLATE.execute(createContext(results), writer);
  }

  private MustacheContext createContext(List<DiagramCheckResult> results) {
    List<MustacheResultContext> contexts = new ArrayList<>();
    results.forEach(bpmnDiagramCheckResult -> {
      List<MustacheElementResultContext> resultList = new ArrayList<>();
      bpmnDiagramCheckResult
          .getResults()
          .forEach(bpmnElementCheckResult -> {
            List<MustacheSeverityContext> severities = new ArrayList<>();
            bpmnElementCheckResult
                .getMessages()
                .forEach(bpmnElementCheckMessage -> {
                  // create severity if absent
                  MustacheSeverityContext mustacheSeverityContext =
                      severities.stream()
                          .filter(severity ->
                              severity
                                  .severity()
                                  .equals(bpmnElementCheckMessage.getSeverity().name()))
                          .findFirst()
                          .orElseGet(() -> {
                            List<MustacheMessageContext> messages = new ArrayList<>();
                            MustacheSeverityContext newMustacheSeverityContext =
                                new MustacheSeverityContext(
                                    bpmnElementCheckMessage.getSeverity().name(),
                                    messages,
                                    (frag, out) -> out.write(String.valueOf(messages.size())));
                            severities.add(newMustacheSeverityContext);
                            return newMustacheSeverityContext;
                          });
                  mustacheSeverityContext
                      .messages()
                      .add(
                          new MustacheMessageContext(
                              bpmnElementCheckMessage.getMessage(),
                              bpmnElementCheckMessage.getLink()));
                });
            resultList.add(
                new MustacheElementResultContext(
                    bpmnElementCheckResult.getElementName(),
                    bpmnElementCheckResult.getElementId(),
                    bpmnElementCheckResult.getElementType(),
                    severities));
          });
      contexts.add(new MustacheResultContext(bpmnDiagramCheckResult.getFilename(), resultList));
    });
    return new MustacheContext(contexts);
  }

  private String[] createHeaders() {
    return new String[] {
      "filename",
      "elementName",
      "elementId",
      "elementType",
      "severity",
      "messageId",
      "message",
      "plannedTargetVersion",
      "link"
    };
  }

  private List<String[]> createLines(List<DiagramCheckResult> results) {
    return results.stream()
        .flatMap(diagramCheckResult ->
            diagramCheckResult.getResults().stream()
                .flatMap(elementCheckResult ->
                    elementCheckResult.getMessages().stream()
                        .map(message ->
                            sanitizeCsvCells(
                                new String[] {
                                  diagramCheckResult.getFilename(),
                                  elementCheckResult.getElementName(),
                                  elementCheckResult.getElementId(),
                                  elementCheckResult.getElementType(),
                                  message.getSeverity().name(),
                                  message.getId(),
                                  message.getMessage(),
                                  message.getPlannedTargetVersion(),
                                  message.getLink()
                                }))))
        .collect(Collectors.toList());
  }

  private String[] sanitizeCsvCells(String[] cells) {
    return Arrays.stream(cells).map(this::sanitizeCsvCell).toArray(String[]::new);
  }

  private String sanitizeCsvCell(String value) {
    if (value == null || value.isEmpty()) {
      return value;
    }

    int index = 0;
    while (index < value.length()
        && (Character.isWhitespace(value.charAt(index))
            || Character.isISOControl(value.charAt(index)))) {
      index++;
    }
    if (index < value.length() && "=+-@".indexOf(value.charAt(index)) >= 0) {
      return "'" + value;
    }
    return value;
  }

  public List<DiagramConverterResultDTO> createLineItemDTOList(List<DiagramCheckResult> results) {
    return results.stream()
        .flatMap(diagramCheckResult ->
            diagramCheckResult.getResults().stream()
                .flatMap(elementCheckResult ->
                    elementCheckResult.getMessages().stream()
                        .map(message ->
                            new DiagramConverterResultDTO(
                                diagramCheckResult.getFilename(),
                                elementCheckResult.getElementName(),
                                elementCheckResult.getElementId(),
                                elementCheckResult.getElementType(),
                                message.getSeverity().name(),
                                message.getId(),
                                message.getMessage(),
                                message.getPlannedTargetVersion(),
                                message.getLink()))))
        .collect(Collectors.toList());
  }

  record MustacheContext(List<MustacheResultContext> contexts) {
    record MustacheResultContext(String filename, List<MustacheElementResultContext> results) {
      record MustacheElementResultContext(
          String elementName,
          String elementId,
          String elementType,
          List<MustacheSeverityContext> severities) {
        record MustacheSeverityContext(
            String severity, List<MustacheMessageContext> messages, Mustache.Lambda count) {
          record MustacheMessageContext(String message, String link) {}
        }
      }
    }
  }
}
