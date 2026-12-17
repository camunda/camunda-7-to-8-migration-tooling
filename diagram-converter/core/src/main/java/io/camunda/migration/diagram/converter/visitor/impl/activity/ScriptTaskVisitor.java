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
import io.camunda.migration.diagram.converter.convertible.Convertible;
import io.camunda.migration.diagram.converter.convertible.ScriptTaskConvertible;
import io.camunda.migration.diagram.converter.convertible.ServiceTaskConvertible;
import io.camunda.migration.diagram.converter.message.MessageFactory;
import io.camunda.migration.diagram.converter.version.SemanticVersion;
import io.camunda.migration.diagram.converter.visitor.AbstractActivityVisitor;
import io.camunda.migration.diagram.converter.visitor.ExistingZeebeTaskHeaders;
import org.camunda.bpm.model.xml.instance.DomElement;

public class ScriptTaskVisitor extends AbstractActivityVisitor {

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
    if (scriptFormat != null && !scriptFormat.trim().isEmpty()) {
      if (!canBeInternalScript(context)) {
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
            convertible ->
                convertible
                    .getZeebeTaskDefinition()
                    .setType(context.getProperties().getScriptJobType()));
        context.addMessage(
            MessageFactory.scriptJobType(
                context.getElement().getLocalName(), context.getProperties().getScriptJobType()));
      }
    }
  }

  @Override
  protected SemanticVersion availableFrom(DomElementVisitorContext context) {
    return SemanticVersion._8_0;
  }
}
