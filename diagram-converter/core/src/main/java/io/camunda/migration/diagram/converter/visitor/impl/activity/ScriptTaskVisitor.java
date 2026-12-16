/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.visitor.impl.activity;

import io.camunda.migration.diagram.converter.DomElementVisitorContext;
import io.camunda.migration.diagram.converter.NamespaceUri;
import io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible.MappingDirection;
import io.camunda.migration.diagram.converter.convertible.Convertible;
import io.camunda.migration.diagram.converter.convertible.ScriptTaskConvertible;
import io.camunda.migration.diagram.converter.convertible.ServiceTaskConvertible;
import io.camunda.migration.diagram.converter.message.MessageFactory;
import io.camunda.migration.diagram.converter.version.SemanticVersion;
import io.camunda.migration.diagram.converter.visitor.AbstractActivityVisitor;
import io.camunda.migration.diagram.converter.visitor.ExistingZeebeTaskHeaders;
import io.camunda.migration.diagram.converter.visitor.impl.element.InputOutputParameterVisitor;
import java.util.Objects;
import org.camunda.bpm.model.xml.instance.DomElement;

public class ScriptTaskVisitor extends AbstractActivityVisitor {
  private static final String SCRIPT_CONNECTOR_ID = "io.camunda.community:script-connector";
  private static final String SCRIPT_CONNECTOR_VERSION = "1";
  private static final String SCRIPT_CONNECTOR_TYPE =
      SCRIPT_CONNECTOR_ID + ":" + SCRIPT_CONNECTOR_VERSION;
  private static final String LEGACY_SCRIPT_JOB_TYPE = "script";
  private static final String CLASSPATH_RESOURCE_PREFIX = "classpath:";

  /** Fixed task header the script connector reads its result variable name from. */
  public static final String SCRIPT_CONNECTOR_RESULT_VARIABLE_HEADER = "resultVariable";

  public static boolean canBeInternalScript(DomElementVisitorContext context) {
    DomElement element = context.getElement();
    while (!element.getLocalName().equals("scriptTask")
        && !element.getRootElement().equals(element)) {
      element = element.getParentElement();
    }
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
    boolean hasScriptFormat = scriptFormat != null && !scriptFormat.trim().isEmpty();
    boolean resourceScript = isResourceScript(context.getElement());
    if (!canBeInternalScript(context) && (hasScriptFormat || resourceScript)) {
      if (usesScriptConnector(context)) {
        addScriptConnectorConversion(context, scriptFormat, resourceScript);
        context.addMessage(MessageFactory.scriptConnector());
        if (resourceScript) {
          String resource = scriptResource(context.getElement());
          String connectorResource = toConnectorResource(resource);
          context.addMessage(
              connectorResource == null
                  ? MessageFactory.scriptConnectorResourceManual(resource)
                  : MessageFactory.scriptConnectorResource(resource, connectorResource));
        }
        if (hasScriptFormat && !resourceScript) {
          context.addMessage(MessageFactory.scriptConnectorFormat(scriptFormat));
        }
      } else if (hasScriptFormat) {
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
        context.addConversion(
            ServiceTaskConvertible.class,
            convertible -> convertible.getZeebeTaskDefinition().setType(scriptJobType(context)));
        context.addMessage(
            MessageFactory.scriptJobType(
                context.getElement().getLocalName(), scriptJobType(context)));
      }
    }
  }

  /** Returns whether the current non-FEEL script task uses the community connector. */
  public static boolean usesScriptConnector(DomElementVisitorContext context) {
    if (!SCRIPT_CONNECTOR_TYPE.equals(context.getProperties().getScriptJobType())
        || canBeInternalScript(context)) {
      return false;
    }
    DomElement scriptTask = context.getElement();
    while (!scriptTask.getLocalName().equals("scriptTask")
        && !scriptTask.getRootElement().equals(scriptTask)) {
      scriptTask = scriptTask.getParentElement();
    }
    String scriptFormat = scriptTask.getAttribute(NamespaceUri.BPMN, "scriptFormat");
    boolean hasScriptFormat = scriptFormat != null && !scriptFormat.trim().isEmpty();
    if (!hasScriptFormat && !isResourceScript(scriptTask)) {
      return false;
    }
    return !("feel".equalsIgnoreCase(scriptFormat)
        && SemanticVersion.parse(context.getProperties().getPlatformVersion()).ordinal()
            < SemanticVersion._8_2.ordinal());
  }

  private static String scriptJobType(DomElementVisitorContext context) {
    if (SCRIPT_CONNECTOR_TYPE.equals(context.getProperties().getScriptJobType())
        && !usesScriptConnector(context)) {
      return LEGACY_SCRIPT_JOB_TYPE;
    }
    return context.getProperties().getScriptJobType();
  }

  /** Returns whether the script task points to an external script resource. */
  public static boolean isResourceScript(DomElement scriptTask) {
    return scriptResource(scriptTask) != null;
  }

  private void addScriptConnectorConversion(
      DomElementVisitorContext context, String scriptFormat, boolean resourceScript) {
    String resource = scriptResource(context.getElement());
    String type = resourceScript ? "resource" : "embedded";
    context.addConversion(
        ServiceTaskConvertible.class,
        convertible -> {
          convertible.getZeebeTaskDefinition().setType(SCRIPT_CONNECTOR_TYPE);
          convertible.setZeebeModelerTemplate(SCRIPT_CONNECTOR_ID);
          convertible.setZeebeModelerTemplateVersion(SCRIPT_CONNECTOR_VERSION);
          convertible.addZeebeTaskHeader("elementTemplateId", SCRIPT_CONNECTOR_ID);
          convertible.addZeebeTaskHeader("elementTemplateVersion", SCRIPT_CONNECTOR_VERSION);
          convertible.addZeebeIoMapping(MappingDirection.INPUT, "= {}", "context");
          convertible.addZeebeIoMapping(
              MappingDirection.INPUT,
              InputOutputParameterVisitor.toFeelStringExpression(type),
              "script.type");
          if (!resourceScript) {
            convertible.addZeebeIoMapping(
                MappingDirection.INPUT,
                InputOutputParameterVisitor.toFeelStringExpression(scriptFormat),
                "script.language");
          } else {
            convertible.addZeebeIoMapping(
                MappingDirection.INPUT,
                InputOutputParameterVisitor.toFeelStringExpression(
                    Objects.requireNonNullElse(toConnectorResource(resource), resource)),
                "script.resource");
          }
        });
  }

  /**
   * Translates a Camunda 7 script resource path to the form the script connector loads. Camunda 7
   * resolves paths without a scheme and {@code classpath://} paths from the classpath, while the
   * connector treats anything without a {@code classpath:} or {@code file:} prefix as a URL.
   *
   * @return the connector resource, or {@code null} if the resource needs manual migration
   *     (deployment resources, expressions, other schemes or ambiguous paths)
   */
  static String toConnectorResource(String resource) {
    if (resource == null
        || resource.isBlank()
        || resource.contains("${")
        || resource.contains("#{")) {
      return null;
    }
    String[] schemeAndPath = resource.split("://", 2);
    if (schemeAndPath.length == 1) {
      return resource.contains(":") ? null : CLASSPATH_RESOURCE_PREFIX + resource;
    }
    if ("classpath".equals(schemeAndPath[0])
        && !schemeAndPath[1].isBlank()
        && !schemeAndPath[1].contains(":")) {
      return CLASSPATH_RESOURCE_PREFIX + schemeAndPath[1];
    }
    return null;
  }

  private static String scriptResource(DomElement scriptTask) {
    return scriptTask.getAttribute(NamespaceUri.CAMUNDA, "resource");
  }

  @Override
  protected SemanticVersion availableFrom(DomElementVisitorContext context) {
    return SemanticVersion._8_0;
  }
}
