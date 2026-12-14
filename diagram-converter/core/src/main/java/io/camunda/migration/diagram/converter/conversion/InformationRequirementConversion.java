/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.conversion;

import io.camunda.migration.diagram.converter.convertible.AbstractDmnConvertible;
import java.util.List;
import org.camunda.bpm.model.xml.instance.DomDocument;
import org.camunda.bpm.model.xml.instance.DomElement;

/**
 * Adds the information requirements collected in the convertible to the enclosing decision. Camunda
 * 8 only exposes the results of direct requirements, so a rewritten reference to the output of a
 * decision that isn't required yet needs the requirement added. The requirement isn't added to the
 * diagram interchange: the Modeler shows it once the diagram is laid out again.
 */
public class InformationRequirementConversion
    extends AbstractTypedConversion<AbstractDmnConvertible> {

  /**
   * Elements of a decision that its information requirements follow, in schema order. Knowledge and
   * authority requirements come after information requirements, so they aren't anchors.
   */
  private static final List<String> BEFORE_REQUIREMENTS =
      List.of(
          "description",
          "extensionElements",
          "question",
          "allowedAnswers",
          "variable",
          "informationRequirement");

  @Override
  protected Class<AbstractDmnConvertible> type() {
    return AbstractDmnConvertible.class;
  }

  @Override
  protected void convertTyped(DomElement element, AbstractDmnConvertible convertible) {
    if (convertible.getRequirementsToAdd().isEmpty()) {
      return;
    }
    DomElement decision = enclosingDecision(element);
    if (decision == null) {
      return;
    }
    convertible.getRequirementsToAdd().stream()
        .filter(requiredId -> !requires(decision, requiredId))
        .forEach(requiredId -> addRequirement(decision, requiredId));
  }

  private static void addRequirement(DomElement decision, String requiredId) {
    DomDocument document = decision.getDocument();
    String namespace = decision.getNamespaceURI();
    DomElement requirement = document.createElement(namespace, "informationRequirement");
    requirement.setAttribute("id", uniqueId(document, decision.getAttribute("id"), requiredId));
    DomElement required = document.createElement(namespace, "requiredDecision");
    required.setAttribute("href", "#" + requiredId);
    requirement.appendChild(required);
    DomElement anchor = null;
    for (DomElement child : decision.getChildElements()) {
      if (BEFORE_REQUIREMENTS.contains(child.getLocalName())) {
        anchor = child;
      }
    }
    decision.insertChildElementAfter(requirement, anchor);
  }

  private static boolean requires(DomElement decision, String requiredId) {
    for (DomElement requirement : decision.getChildElements()) {
      if (!"informationRequirement".equals(requirement.getLocalName())) {
        continue;
      }
      for (DomElement required : requirement.getChildElements()) {
        if ("requiredDecision".equals(required.getLocalName())
            && ("#" + requiredId).equals(required.getAttribute("href"))) {
          return true;
        }
      }
    }
    return false;
  }

  private static String uniqueId(DomDocument document, String decisionId, String requiredId) {
    String base = "requiredDecision_" + decisionId + "_" + requiredId;
    String id = base;
    for (int i = 2; document.getElementById(id) != null; i++) {
      id = base + "_" + i;
    }
    return id;
  }

  private static DomElement enclosingDecision(DomElement element) {
    DomElement current = element;
    while (current != null && !"decision".equals(current.getLocalName())) {
      current = current.getParentElement();
    }
    return current;
  }
}
