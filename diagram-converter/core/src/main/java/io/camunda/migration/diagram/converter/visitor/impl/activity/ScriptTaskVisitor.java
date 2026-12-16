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
import io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible;
import io.camunda.migration.diagram.converter.convertible.AbstractDataMapperConvertible.MappingDirection;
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
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import org.camunda.bpm.model.xml.instance.DomElement;

public class ScriptTaskVisitor extends AbstractActivityVisitor {
  private static final String SCRIPT_CONNECTOR_ID = "io.camunda.community:script-connector";
  private static final String SCRIPT_CONNECTOR_VERSION = "1";
  private static final String SCRIPT_CONNECTOR_TYPE =
      SCRIPT_CONNECTOR_ID + ":" + SCRIPT_CONNECTOR_VERSION;
  private static final String LEGACY_SCRIPT_JOB_TYPE = "script";
  private static final String CLASSPATH_RESOURCE_PREFIX = "classpath:";
  private static final String CONTEXT_INPUT = "context";
  private static final String TEMPLATE_ID_HEADER = "elementTemplateId";
  private static final String TEMPLATE_VERSION_HEADER = "elementTemplateVersion";
  public static final String SCRIPT_TYPE_INPUT = "script.type";
  public static final String SCRIPT_LANGUAGE_INPUT = "script.language";
  public static final String SCRIPT_RESOURCE_INPUT = "script.resource";
  public static final String SCRIPT_EMBEDDED_INPUT = "script.embedded";

  /**
   * File suffixes the script connector derives a resource's language from, mirroring its {@code
   * script-resource-extensions.properties}. The lookup is case-sensitive.
   */
  private static final Map<String, String> CONNECTOR_RESOURCE_LANGUAGES =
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
          "kt", "kotlin",
          "kts", "kotlin");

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
        int contextInputs = countContextInputs(context.getElement());
        boolean mappedContext = contextInputs > 0 || hasContextFieldInputs(context.getElement());
        addScriptConnectorConversion(context, !mappedContext);
        context.addMessage(
            mappedContext
                ? MessageFactory.scriptConnectorMappedContext()
                : MessageFactory.scriptConnector());
        if (contextInputs > 1) {
          context.addMessage(MessageFactory.scriptConnectorContextConflict());
        }
        addConnectorInput(
            context,
            context.getElement(),
            SCRIPT_TYPE_INPUT,
            resourceScript ? "resource" : "embedded",
            false);
        String resource = scriptResource(context.getElement());
        String connectorResource = toConnectorResource(resource);
        if (resourceScript
            && addConnectorInput(
                context,
                context.getElement(),
                SCRIPT_RESOURCE_INPUT,
                Objects.requireNonNullElse(connectorResource, resource),
                true)) {
          context.addMessage(
              connectorResource == null
                  ? MessageFactory.scriptConnectorResourceManual(resource)
                  : MessageFactory.scriptConnectorResource(resource, connectorResource));
          if (connectorResource != null) {
            String resourceLanguage = connectorResourceLanguage(connectorResource);
            if (resourceLanguage == null) {
              context.addMessage(
                  hasScriptFormat
                      ? MessageFactory.scriptConnectorResourceUnknownLanguage(
                          resource, scriptFormat)
                      : MessageFactory.scriptConnectorResourceUnsupportedLanguage(resource));
            } else if (hasScriptFormat
                && !resourceLanguage.equals(normalizeScriptFormat(scriptFormat))) {
              context.addMessage(
                  MessageFactory.scriptConnectorResourceLanguageMismatch(
                      resource, scriptFormat, resourceLanguage));
            }
          }
        }
        if (hasScriptFormat
            && !resourceScript
            && addConnectorInput(
                context, context.getElement(), SCRIPT_LANGUAGE_INPUT, scriptFormat, true)) {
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

  /** Returns whether the current element is a script task converted to the connector. */
  public static boolean usesScriptConnectorTemplate(DomElementVisitorContext context) {
    return "scriptTask".equals(context.getElement().getLocalName()) && usesScriptConnector(context);
  }

  private void addScriptConnectorConversion(
      DomElementVisitorContext context, boolean defaultContext) {
    boolean templateIdConflict =
        ExistingZeebeTaskHeaders.hasConflictingHeader(
            context.getElement(), TEMPLATE_ID_HEADER, SCRIPT_CONNECTOR_ID);
    boolean templateVersionConflict =
        ExistingZeebeTaskHeaders.hasConflictingHeader(
            context.getElement(), TEMPLATE_VERSION_HEADER, SCRIPT_CONNECTOR_VERSION);
    String elementLocalName = context.getElement().getLocalName();
    if (templateIdConflict) {
      context.addMessage(MessageFactory.taskHeaderConflict(elementLocalName, TEMPLATE_ID_HEADER));
    }
    if (templateVersionConflict) {
      context.addMessage(
          MessageFactory.taskHeaderConflict(elementLocalName, TEMPLATE_VERSION_HEADER));
    }
    context.addConversion(
        ServiceTaskConvertible.class,
        convertible -> {
          convertible.getZeebeTaskDefinition().setType(SCRIPT_CONNECTOR_TYPE);
          convertible.setZeebeModelerTemplate(SCRIPT_CONNECTOR_ID);
          convertible.setZeebeModelerTemplateVersion(SCRIPT_CONNECTOR_VERSION);
          if (!templateIdConflict) {
            convertible.addZeebeTaskHeader(TEMPLATE_ID_HEADER, SCRIPT_CONNECTOR_ID);
          }
          if (!templateVersionConflict) {
            convertible.addZeebeTaskHeader(TEMPLATE_VERSION_HEADER, SCRIPT_CONNECTOR_VERSION);
          }
          if (defaultContext) {
            convertible.addZeebeIoMapping(MappingDirection.INPUT, "= {}", CONTEXT_INPUT);
          }
        });
  }

  /**
   * Adds the connector input {@code target} with {@code value}, unless the script task already maps
   * that target or one of its ancestors. An existing mapping of the same target with the same value
   * is reused; a different one, or an ancestor mapping, is kept and reported, so the converted task
   * never contains duplicate or overriding targets. For a static input, only the static form of
   * {@code value} is reused, since the template's dropdowns do not recognize an equivalent FEEL
   * expression.
   *
   * @param feel whether to write {@code value} as a FEEL string expression instead of a static
   *     value (the template's dropdowns only recognize static values)
   * @return {@code false} if an existing mapping conflicts with {@code value} or maps an ancestor
   *     of {@code target}
   */
  public static boolean addConnectorInput(
      DomElementVisitorContext context,
      DomElement scriptTask,
      String target,
      String value,
      boolean feel) {
    String mappedAncestor = mappedAncestorTarget(scriptTask, target);
    if (mappedAncestor != null) {
      context.addMessage(MessageFactory.scriptConnectorInputShadowed(target, mappedAncestor));
      return false;
    }
    String feelValue = InputOutputParameterVisitor.toFeelStringExpression(value);
    List<String> existing = existingInputSources(scriptTask, target::equals);
    if (existing.stream()
        .anyMatch(source -> !value.equals(source) && !(feel && feelValue.equals(source)))) {
      context.addMessage(MessageFactory.scriptConnectorInputConflict(target));
      return false;
    }
    if (existing.isEmpty()) {
      String source = feel ? feelValue : value;
      context.addConversion(
          AbstractDataMapperConvertible.class,
          convertible -> convertible.addZeebeIoMapping(MappingDirection.INPUT, source, target));
    }
    return true;
  }

  /**
   * Returns the outermost ancestor of {@code target} (such as {@code script} for {@code
   * script.type}) that the script task already maps, or {@code null}. Adding {@code target} next to
   * such a mapping would silently override the configuration the ancestor mapping provides.
   */
  private static String mappedAncestorTarget(DomElement scriptTask, String target) {
    for (int dot = target.indexOf('.'); dot > 0; dot = target.indexOf('.', dot + 1)) {
      String ancestor = target.substring(0, dot);
      if (!existingInputSources(scriptTask, ancestor::equals).isEmpty()) {
        return ancestor;
      }
    }
    return null;
  }

  /**
   * Returns the sources of the input mappings whose target matches {@code target}: pre-existing
   * Zeebe inputs as written, and converted Camunda input parameters as {@code null}, since their
   * converted source is only known after conversion and is treated as conflicting.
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
          if (name != null && target.test(name) && isConvertedCamundaInput(parameter)) {
            sources.add(null);
          }
        }
      }
    }
    return sources;
  }

  /**
   * Returns whether a Camunda input parameter is converted to a Zeebe input: plain values and
   * expressions, and embedded FEEL scripts (see {@link
   * io.camunda.migration.diagram.converter.visitor.impl.element.ScriptVisitor}); other scripts,
   * lists and maps are not converted.
   */
  private static boolean isConvertedCamundaInput(DomElement parameter) {
    List<DomElement> children = parameter.getChildElements();
    if (children.isEmpty()) {
      return true;
    }
    if (children.size() != 1) {
      return false;
    }
    DomElement child = children.get(0);
    return NamespaceUri.CAMUNDA.equals(child.getNamespaceURI())
        && "script".equals(child.getLocalName())
        && "feel".equalsIgnoreCase(child.getAttribute("scriptFormat"))
        && !child.hasAttribute("resource");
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

  /**
   * Counts the input mappings that will target the connector's {@code context}: pre-existing Zeebe
   * inputs and Camunda input parameters that are converted to Zeebe inputs (see {@link
   * #isConvertedCamundaInput}).
   */
  private static int countContextInputs(DomElement scriptTask) {
    return existingInputSources(scriptTask, CONTEXT_INPUT::equals).size();
  }

  /**
   * Returns whether an input mapping targets a field of the connector's {@code context} (such as
   * {@code context.order}), which builds the context without a mapping for {@code context} itself.
   */
  private static boolean hasContextFieldInputs(DomElement scriptTask) {
    return !existingInputSources(scriptTask, target -> target.startsWith(CONTEXT_INPUT + "."))
        .isEmpty();
  }

  /**
   * Returns the language the script connector derives from a resource, using its rule: the text
   * after the last {@code .} looked up case-sensitively, or {@code null} if it is not supported.
   */
  static String connectorResourceLanguage(String connectorResource) {
    return CONNECTOR_RESOURCE_LANGUAGES.get(
        connectorResource.substring(connectorResource.lastIndexOf('.') + 1));
  }

  private static String normalizeScriptFormat(String scriptFormat) {
    String format = scriptFormat.trim().toLowerCase(Locale.ROOT);
    return SCRIPT_FORMAT_ALIASES.getOrDefault(format, format);
  }

  private static String scriptResource(DomElement scriptTask) {
    return scriptTask.getAttribute(NamespaceUri.CAMUNDA, "resource");
  }

  @Override
  protected SemanticVersion availableFrom(DomElementVisitorContext context) {
    return SemanticVersion._8_0;
  }
}
