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
import io.camunda.migration.diagram.converter.convertible.Convertible;
import io.camunda.migration.diagram.converter.convertible.ScriptTaskConvertible;
import io.camunda.migration.diagram.converter.convertible.ServiceTaskConvertible;
import io.camunda.migration.diagram.converter.message.MessageFactory;
import io.camunda.migration.diagram.converter.version.SemanticVersion;
import io.camunda.migration.diagram.converter.visitor.AbstractActivityVisitor;
import io.camunda.migration.diagram.converter.visitor.ExistingZeebeTaskHeaders;
import java.util.Locale;
import java.util.Map;
import org.camunda.bpm.model.xml.instance.DomElement;

public class ScriptTaskVisitor extends AbstractActivityVisitor {
  private static final String SCRIPT_CONNECTOR_ID = "io.camunda.community:script-connector";
  private static final String SCRIPT_CONNECTOR_VERSION = "1";
  private static final String SCRIPT_CONNECTOR_TYPE =
      SCRIPT_CONNECTOR_ID + ":" + SCRIPT_CONNECTOR_VERSION;
  private static final String LEGACY_SCRIPT_JOB_TYPE = "script";
  private static final String TEMPLATE_ID_HEADER = "elementTemplateId";
  private static final String TEMPLATE_VERSION_HEADER = "elementTemplateVersion";

  private static final String SCRIPT_CONNECTOR_JOB_TYPE = "script";

  private static final Map<String, String> RESOURCE_LANGUAGES =
      Map.of(
          "js", "javascript",
          "groovy", "groovy",
          "gvy", "groovy",
          "gy", "groovy",
          "gsh", "groovy",
          "mustache", "mustache",
          "kt", "kotlin");

  private static final Map<String, String> SCRIPT_FORMAT_ALIASES =
      Map.of(
          "js", "javascript",
          "ecmascript", "javascript",
          "graal.js", "javascript",
          "nashorn", "javascript",
          "kt", "kotlin",
          "kts", "kotlin");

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
    boolean internalScript = canBeInternalScript(context);
    if (!internalScript) {
      checkScriptFormatAndResource(context, scriptFormat);
    }
    if (scriptFormat == null || scriptFormat.isBlank() || internalScript) {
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
    DomElement scriptTask = context.getElement();
    while (!scriptTask.getLocalName().equals("scriptTask")
        && !scriptTask.getRootElement().equals(scriptTask)) {
      scriptTask = scriptTask.getParentElement();
    }
    String scriptFormat = scriptTask.getAttribute(NamespaceUri.BPMN, "scriptFormat");
    return SCRIPT_CONNECTOR_TYPE.equals(context.getProperties().getScriptJobType())
        && scriptFormat != null
        && !scriptFormat.isBlank()
        && !scriptFormat.trim().equalsIgnoreCase("feel");
  }

  /**
   * Returns whether the current element is a script task converted to the connector, whose element
   * template replaces any Camunda 7 modeler template on the task.
   */
  public static boolean usesScriptConnectorTemplate(DomElementVisitorContext context) {
    return "scriptTask".equals(context.getElement().getLocalName()) && usesScriptConnector(context);
  }

  /** FEEL scripts that cannot run in-engine fall back to the legacy script worker. */
  private static String legacyScriptJobType(DomElementVisitorContext context) {
    String jobType = context.getProperties().getScriptJobType();
    return SCRIPT_CONNECTOR_TYPE.equals(jobType) ? LEGACY_SCRIPT_JOB_TYPE : jobType;
  }

  /**
   * Configures the task like the connector's element template. Embedded scripts are mapped to
   * {@code script.embedded} by the {@code ScriptVisitor}, and resources to {@code script.resource}
   * here, which is why the {@code ResourceVisitor} skips connector script tasks.
   */
  private static void convertToScriptConnector(
      DomElementVisitorContext context, String scriptFormat) {
    String resource = context.getElement().getAttribute(NamespaceUri.CAMUNDA, "resource");
    String connectorResource = resource == null ? null : toConnectorResource(resource);
    context.addConversion(
        ServiceTaskConvertible.class,
        convertible -> {
          convertible.getZeebeTaskDefinition().setType(SCRIPT_CONNECTOR_TYPE);
          convertible.setZeebeModelerTemplate(SCRIPT_CONNECTOR_ID);
          convertible.setZeebeModelerTemplateVersion(SCRIPT_CONNECTOR_VERSION);
          convertible.addZeebeTaskHeader(TEMPLATE_ID_HEADER, SCRIPT_CONNECTOR_ID);
          convertible.addZeebeTaskHeader(TEMPLATE_VERSION_HEADER, SCRIPT_CONNECTOR_VERSION);
          convertible.addZeebeIoMapping(INPUT, "={}", "context");
          if (resource == null) {
            convertible.addZeebeIoMapping(INPUT, "embedded", "script.type");
            convertible.addZeebeIoMapping(INPUT, scriptFormat, "script.language");
          } else {
            convertible.addZeebeIoMapping(INPUT, "resource", "script.type");
            convertible.addZeebeIoMapping(
                INPUT, connectorResource == null ? resource : connectorResource, "script.resource");
          }
        });
    reportTemplateHeaderConflict(context, TEMPLATE_ID_HEADER, SCRIPT_CONNECTOR_ID);
    reportTemplateHeaderConflict(context, TEMPLATE_VERSION_HEADER, SCRIPT_CONNECTOR_VERSION);
    context.addMessage(MessageFactory.scriptConnector());
    if (resource != null) {
      context.addMessage(
          connectorResource == null
              ? MessageFactory.scriptConnectorResourceManual(resource)
              : MessageFactory.scriptConnectorResource(resource, connectorResource));
    }
  }

  /** Existing task headers are kept on merge, so a conflicting template header is reported. */
  private static void reportTemplateHeaderConflict(
      DomElementVisitorContext context, String header, String value) {
    if (ExistingZeebeTaskHeaders.hasConflictingHeader(context.getElement(), header, value)) {
      context.addMessage(
          MessageFactory.taskHeaderConflict(context.getElement().getLocalName(), header));
    }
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

  private void checkScriptFormatAndResource(DomElementVisitorContext context, String scriptFormat) {
    String resource = context.getElement().getAttribute(NamespaceUri.CAMUNDA, "resource");
    boolean hasFormat = scriptFormat != null && !scriptFormat.isBlank();
    boolean hasResource = resource != null && !resource.isBlank();
    // Suffix rules belong to the script connector; custom workers may resolve resources freely.
    boolean connectorResource =
        hasResource && SCRIPT_CONNECTOR_JOB_TYPE.equals(context.getProperties().getScriptJobType());

    if (!hasFormat) {
      context.addMessage(
          connectorResource
              ? MessageFactory.scriptResourceMissingFormat(resource)
              : MessageFactory.scriptTaskMissingFormat());
    }
    if (!connectorResource) {
      return;
    }

    String resourceLanguage = resourceLanguage(resource);
    if (resourceLanguage == null) {
      context.addMessage(MessageFactory.scriptResourceUnsupportedSuffix(resource));
    } else if (hasFormat && !resourceLanguage.equals(normalizeScriptFormat(scriptFormat))) {
      context.addMessage(
          MessageFactory.scriptResourceLanguageMismatch(resource, scriptFormat, resourceLanguage));
    }
  }

  private static String resourceLanguage(String resource) {
    String suffix = resource.substring(resource.lastIndexOf('.') + 1);
    return RESOURCE_LANGUAGES.get(suffix);
  }

  private static String normalizeScriptFormat(String scriptFormat) {
    String format = scriptFormat.trim().toLowerCase(Locale.ROOT);
    return SCRIPT_FORMAT_ALIASES.getOrDefault(format, format);
  }

  @Override
  protected SemanticVersion availableFrom(DomElementVisitorContext context) {
    return SemanticVersion._8_0;
  }
}
