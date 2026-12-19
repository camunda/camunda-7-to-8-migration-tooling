/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.visitor.impl.activity;

import static io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible.MappingDirection.INPUT;

import io.camunda.migration.diagram.converter.DomElementVisitorContext;
import io.camunda.migration.diagram.converter.NamespaceUri;
import io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible;
import io.camunda.migration.diagram.converter.convertible.Convertible;
import io.camunda.migration.diagram.converter.convertible.ScriptTaskConvertible;
import io.camunda.migration.diagram.converter.convertible.ServiceTaskConvertible;
import io.camunda.migration.diagram.converter.message.MessageFactory;
import io.camunda.migration.diagram.converter.version.SemanticVersion;
import io.camunda.migration.diagram.converter.visitor.AbstractActivityVisitor;
import io.camunda.migration.diagram.converter.visitor.ExistingZeebeTaskHeaders;
import io.camunda.migration.diagram.converter.visitor.impl.element.InputOutputParameterVisitor;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import org.camunda.bpm.model.xml.instance.DomElement;

public class ScriptTaskVisitor extends AbstractActivityVisitor {
  private static final String SCRIPT_CONNECTOR_ID = "io.camunda.community:script-connector";
  private static final String SCRIPT_CONNECTOR_VERSION = "1";
  private static final String SCRIPT_CONNECTOR_TYPE =
      SCRIPT_CONNECTOR_ID + ":" + SCRIPT_CONNECTOR_VERSION;
  private static final String LEGACY_SCRIPT_JOB_TYPE = "script";
  private static final String CONTEXT_INPUT = "context";

  public static boolean canBeInternalScript(DomElementVisitorContext context) {
    DomElement element = scriptTask(context.getElement());
    String scriptFormat = element.getAttribute(NamespaceUri.BPMN, "scriptFormat");
    return scriptFormat != null
        && !scriptFormat.trim().isEmpty()
        && scriptFormat.equalsIgnoreCase("feel")
        && SemanticVersion._8_2.ordinal()
            <= SemanticVersion.parse(context.getProperties().getPlatformVersion()).ordinal();
  }

  @Override
  public String localName() {
    return "scriptTask";
  }

  @Override
  protected Convertible createConvertible(DomElementVisitorContext context) {
    if (canBeInternalScript(context)) {
      return new ScriptTaskConvertible();
    }
    return new ServiceTaskConvertible();
  }

  @Override
  protected void postCreationVisitor(DomElementVisitorContext context) {
    String scriptFormat = context.getElement().getAttribute(NamespaceUri.BPMN, "scriptFormat");
    if (scriptFormat == null || scriptFormat.isBlank() || canBeInternalScript(context)) {
      return;
    }
    if (usesScriptConnector(context)) {
      convertToScriptConnector(context, scriptFormat);
      return;
    }
    String scriptFormatHeader = context.getProperties().getScriptFormatHeader();
    if (ExistingZeebeTaskHeaders.hasConflictingHeader(
        context.getElement(), scriptFormatHeader, scriptFormat)) {
      context.addMessage(
          MessageFactory.taskHeaderConflict(
              context.getElement().getLocalName(), scriptFormatHeader));
    } else {
      context.addConversion(
          ServiceTaskConvertible.class,
          convertible -> convertible.addZeebeTaskHeader(scriptFormatHeader, scriptFormat));
      context.addMessage(MessageFactory.scriptFormat(scriptFormatHeader, scriptFormat));
    }
    String jobType = legacyScriptJobType(context);
    context.addConversion(
        ServiceTaskConvertible.class,
        convertible -> convertible.getZeebeTaskDefinition().setType(jobType));
    context.addMessage(MessageFactory.scriptJobType(context.getElement().getLocalName(), jobType));
  }

  /**
   * Returns whether the script task of the current element is converted to the community script
   * connector: the connector is the configured script job type and the script is not FEEL, which
   * the connector does not evaluate.
   */
  public static boolean usesScriptConnector(DomElementVisitorContext context) {
    DomElement scriptTask = scriptTask(context.getElement());
    String scriptFormat = scriptTask.getAttribute(NamespaceUri.BPMN, "scriptFormat");
    return SCRIPT_CONNECTOR_TYPE.equals(context.getProperties().getScriptJobType())
        && scriptFormat != null
        && !scriptFormat.isBlank()
        && !scriptFormat.trim().equalsIgnoreCase("feel");
  }

  /** FEEL scripts that cannot run in-engine fall back to the legacy script worker. */
  private static String legacyScriptJobType(DomElementVisitorContext context) {
    String jobType = context.getProperties().getScriptJobType();
    return SCRIPT_CONNECTOR_TYPE.equals(jobType) ? LEGACY_SCRIPT_JOB_TYPE : jobType;
  }

  /**
   * Configures the task like the connector's element template. Embedded scripts are mapped to
   * {@code script.embedded} by the {@code ScriptVisitor}, and resources to {@code script.resource}
   * here, which is why the {@code ResourceVisitor} skips connector script tasks. Existing input
   * mappings of the task take precedence, see {@link #addConnectorInput}.
   */
  private static void convertToScriptConnector(
      DomElementVisitorContext context, String scriptFormat) {
    boolean mappedContext =
        !existingInputSources(
                context.getElement(),
                target -> target.equals(CONTEXT_INPUT) || target.startsWith(CONTEXT_INPUT + "."))
            .isEmpty();
    context.addConversion(
        ServiceTaskConvertible.class,
        convertible -> {
          convertible.getZeebeTaskDefinition().setType(SCRIPT_CONNECTOR_TYPE);
          convertible.setZeebeModelerTemplate(SCRIPT_CONNECTOR_ID);
          convertible.setZeebeModelerTemplateVersion(SCRIPT_CONNECTOR_VERSION);
          convertible.addZeebeTaskHeader("elementTemplateId", SCRIPT_CONNECTOR_ID);
          convertible.addZeebeTaskHeader("elementTemplateVersion", SCRIPT_CONNECTOR_VERSION);
          if (!mappedContext) {
            convertible.addZeebeIoMapping(INPUT, "={}", CONTEXT_INPUT);
          }
        });
    context.addMessage(
        mappedContext
            ? MessageFactory.scriptConnectorMappedContext()
            : MessageFactory.scriptConnector());
    String resource = context.getElement().getAttribute(NamespaceUri.CAMUNDA, "resource");
    if (resource == null) {
      addConnectorInput(context, "script.type", "embedded");
      addConnectorInput(context, "script.language", scriptFormat);
      return;
    }
    addConnectorInput(context, "script.type", "resource");
    String connectorResource = toConnectorResource(resource);
    if (addConnectorInput(
        context, "script.resource", connectorResource == null ? resource : connectorResource)) {
      context.addMessage(
          connectorResource == null
              ? MessageFactory.scriptConnectorResourceManual(resource)
              : MessageFactory.scriptConnectorResource(resource, connectorResource));
    }
  }

  /**
   * Maps connector input {@code target} of the current script task to the static {@code value},
   * unless the task already maps it, e.g. in a partially migrated model. An existing mapping with
   * the same value is reused. A different mapping, or a mapping of an ancestor such as {@code
   * script} that the connector would see overridden by {@code target}, is kept and reported, so the
   * converted task never contains duplicate or overriding targets.
   *
   * <p>A value starting with {@code =} is written as a FEEL string, as Zeebe would otherwise
   * evaluate it as an expression.
   *
   * @return whether the task maps {@code target} to {@code value} after the conversion
   */
  public static boolean addConnectorInput(
      DomElementVisitorContext context, String target, String value) {
    DomElement scriptTask = scriptTask(context.getElement());
    for (int dot = target.indexOf('.'); dot > 0; dot = target.indexOf('.', dot + 1)) {
      String ancestor = target.substring(0, dot);
      if (!existingInputSources(scriptTask, ancestor::equals).isEmpty()) {
        context.addMessage(MessageFactory.scriptConnectorInputShadowed(target, ancestor));
        return false;
      }
    }
    String feelString = "=" + InputOutputParameterVisitor.toFeelStringLiteral(value);
    String source = value.startsWith("=") ? feelString : value;
    List<String> existingSources = existingInputSources(scriptTask, target::equals);
    if (existingSources.stream()
        .anyMatch(existing -> !source.equals(existing) && !feelString.equals(existing))) {
      context.addMessage(MessageFactory.scriptConnectorInputConflict(target));
      return false;
    }
    if (existingSources.isEmpty()) {
      context.addConversion(
          AbstractDataMapperConvertible.class,
          convertible -> convertible.addZeebeIoMapping(INPUT, source, target));
    }
    return true;
  }

  /**
   * Returns the sources of the task's input mappings whose target matches: existing Zeebe inputs as
   * written, and Camunda input parameters that are converted to Zeebe inputs as {@code null}, since
   * their converted source is not known yet. Parameters with a list, map or script are not
   * converted to inputs.
   */
  private static List<String> existingInputSources(
      DomElement scriptTask, Predicate<String> target) {
    List<String> sources = new ArrayList<>();
    for (DomElement extensionElements :
        scriptTask.getChildElementsByNameNs(NamespaceUri.BPMN, "extensionElements")) {
      for (DomElement ioMapping :
          extensionElements.getChildElementsByNameNs(NamespaceUri.ZEEBE, "ioMapping")) {
        for (DomElement input : ioMapping.getChildElementsByNameNs(NamespaceUri.ZEEBE, "input")) {
          String inputTarget = input.getAttribute("target");
          if (inputTarget != null && target.test(inputTarget)) {
            sources.add(input.getAttribute("source"));
          }
        }
      }
      for (DomElement inputOutput :
          extensionElements.getChildElementsByNameNs(NamespaceUri.CAMUNDA, "inputOutput")) {
        for (DomElement parameter :
            inputOutput.getChildElementsByNameNs(
                NamespaceUri.CAMUNDA, InputOutputParameterVisitor.INPUT_PARAMETER)) {
          String name = parameter.getAttribute("name");
          if (name != null && target.test(name) && parameter.getChildElements().isEmpty()) {
            sources.add(null);
          }
        }
      }
    }
    return sources;
  }

  /**
   * Translates a Camunda 7 script resource to the connector's {@code classpath:} form. Camunda 7
   * loads paths without a scheme and {@code classpath://} paths from the classpath.
   *
   * @return the connector resource, or {@code null} for deployment resources, expressions and other
   *     schemes, which the connector cannot load
   */
  static String toConnectorResource(String resource) {
    if (resource.contains("${") || resource.contains("#{")) {
      return null;
    }
    String[] schemeAndPath = resource.split("://", 2);
    if (schemeAndPath.length == 1) {
      return resource.matches("^[a-zA-Z][a-zA-Z0-9+.-]*:.*") ? null : "classpath:" + resource;
    }
    return schemeAndPath[0].equals("classpath") ? "classpath:" + schemeAndPath[1] : null;
  }

  /** Returns the script task enclosing {@code element}, or the root element if there is none. */
  private static DomElement scriptTask(DomElement element) {
    while (!element.getLocalName().equals("scriptTask")
        && !element.getRootElement().equals(element)) {
      element = element.getParentElement();
    }
    return element;
  }

  @Override
  protected SemanticVersion availableFrom(DomElementVisitorContext context) {
    return SemanticVersion._8_0;
  }
}
