/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl;

import static io.camunda.migration.data.constants.MigratorConstants.LEGACY_ID_VAR_NAME;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.ACTIVE_JOINING_PARALLEL_GATEWAY_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.EMBEDDED_SUBPROCESS_SCOPE;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.NO_C8_TENANT_DEPLOYMENT_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.ONLY_ACTIVE_JOINING_PARALLEL_GATEWAYS_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.PROCESS_SCOPE;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.TENANT_ID_ERROR;
import static io.camunda.migration.data.impl.util.C7Utils.MULTI_INSTANCE_BODY_SUFFIX;
import static io.camunda.migration.data.impl.util.C7Utils.PARALLEL_GATEWAY_ACTIVITY_TYPE;
import static io.camunda.migration.data.impl.util.C7Utils.SUB_PROCESS_ACTIVITY_TYPE;
import static io.camunda.migration.data.impl.util.C7Utils.getActiveActivityIdsById;
import static io.camunda.migration.data.impl.util.C7Utils.getActiveActivityIdsInScope;
import static io.camunda.migration.data.impl.util.ExceptionUtils.callApi;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.FAILED_TO_PARSE_BPMN_MODEL;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.FLOW_NODE_NOT_EXISTS_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.MULTI_INSTANCE_LOOP_CHARACTERISTICS_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.NO_C8_DEPLOYMENT_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.NO_EXECUTION_LISTENER_OF_TYPE_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.NO_NONE_START_EVENT_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.CALL_ACTIVITY_LEGACY_ID_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.SUBPROCESS_LOCAL_VARIABLE_SCOPE_NOT_ANCESTOR_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.SUBPROCESS_LOCAL_VARIABLES_SCOPE_ENTRY_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.SUBPROCESS_WITH_LOCAL_VARIABLES_NOT_FOUND_ERROR;

import io.camunda.migration.data.impl.logging.RuntimeValidatorLogs;
import static io.camunda.zeebe.model.bpmn.Bpmn.readModelFromStream;

import io.camunda.client.api.search.response.ProcessDefinition;
import io.camunda.migration.data.config.property.MigratorProperties;
import io.camunda.migration.data.impl.clients.C7Client;
import io.camunda.migration.data.impl.clients.C8Client;
import io.camunda.migration.data.impl.model.FlowNode;
import io.camunda.migration.data.impl.util.C7Utils;
import io.camunda.migration.data.impl.util.SkipReasons;
import io.camunda.zeebe.model.bpmn.impl.instance.ProcessImpl;
import io.camunda.zeebe.model.bpmn.impl.instance.zeebe.ZeebeExecutionListenersImpl;
import io.camunda.zeebe.model.bpmn.instance.BoundaryEvent;
import io.camunda.zeebe.model.bpmn.instance.BpmnModelElementInstance;
import io.camunda.zeebe.model.bpmn.instance.CompensateEventDefinition;
import io.camunda.zeebe.model.bpmn.instance.EventDefinition;
import io.camunda.zeebe.model.bpmn.instance.ExclusiveGateway;
import io.camunda.zeebe.model.bpmn.instance.Gateway;
import io.camunda.zeebe.model.bpmn.instance.InclusiveGateway;
import io.camunda.zeebe.model.bpmn.instance.IntermediateCatchEvent;
import io.camunda.zeebe.model.bpmn.instance.IntermediateThrowEvent;
import io.camunda.zeebe.model.bpmn.instance.LinkEventDefinition;
import io.camunda.zeebe.model.bpmn.instance.ParallelGateway;
import io.camunda.zeebe.model.bpmn.instance.SequenceFlow;
import io.camunda.zeebe.model.bpmn.instance.StartEvent;
import io.camunda.zeebe.model.bpmn.instance.SubProcess;
import org.camunda.bpm.model.xml.instance.ModelElementInstance;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.camunda.bpm.engine.runtime.ActivityInstance;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.Activity;
import org.camunda.bpm.model.bpmn.instance.FlowElement;
import org.camunda.bpm.model.bpmn.instance.MultiInstanceLoopCharacteristics;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Dedicated class for all validation logic used in the migration process.
 * Consolidates validation methods that were previously scattered across C7Client, C8Client, and RuntimeMigrator.
 */
@Component
public class RuntimeValidator {

  @Autowired
  protected MigratorProperties properties;

  @Autowired
  protected C7Client c7Client;

  @Autowired
  protected C8Client c8Client;

  /**
   * Validates C7 flow nodes for multi-instance loop characteristics.
   */
  public void validateC7FlowNodes(String processDefinitionId, String processInstanceId, String activityId) {
    BpmnModelInstance c7BpmnModelInstance = c7Client.getBpmnModelInstance(processDefinitionId);
    FlowElement element = c7BpmnModelInstance.getModelElementById(activityId);

    if (isMultiInstanceActivity(activityId, element)) {
      String activityIdWithoutSuffix = activityId.replace(MULTI_INSTANCE_BODY_SUFFIX, "");
      throw new IllegalStateException(String.format(MULTI_INSTANCE_LOOP_CHARACTERISTICS_ERROR, activityIdWithoutSuffix));
    }

    if (PARALLEL_GATEWAY_ACTIVITY_TYPE.equals(element.getElementType().getTypeName())) {
      throw new IllegalStateException(String.format(ACTIVE_JOINING_PARALLEL_GATEWAY_ERROR, activityId, processInstanceId));
    }
  }

  /**
   * Validates C8 process structure and execution listeners.
   */
  public void validateC8Process(String xmlString, ProcessDefinition procDef) {
    var bpmnModelInstance = parseBpmnModel(xmlString);
    validateC8Process(bpmnModelInstance, procDef);
  }

  protected void validateC8Process(
      io.camunda.zeebe.model.bpmn.BpmnModelInstance bpmnModelInstance,
      ProcessDefinition procDef) {

    var processInstanceStartEvents = bpmnModelInstance.getDefinitions()
        .getModelInstance()
        .getModelElementsByType(StartEvent.class)
        .stream()
        .filter(startEvent -> startEvent.getParentElement() instanceof ProcessImpl)
        .toList();

    boolean hasNoneStartEvent = processInstanceStartEvents.stream()
        .anyMatch(startEvent -> startEvent.getEventDefinitions().isEmpty());
    var errors = new SkipReasons();
    errors.addIf(!hasNoneStartEvent,
        String.format(NO_NONE_START_EVENT_ERROR, procDef.getProcessDefinitionId(), procDef.getVersion()));

    // Skip job type validation if disabled
    if (properties.isJobTypeValidationDisabled()) {
      RuntimeValidatorLogs.jobTypeValidationDisabled();
    } else {
      String validationJobType = properties.getEffectiveValidationJobType();
      processInstanceStartEvents.forEach(startEvent -> {
        var zBExecutionListeners = startEvent.getSingleExtensionElement(ZeebeExecutionListenersImpl.class);
        boolean hasMigratorListener = zBExecutionListeners != null && zBExecutionListeners.getExecutionListeners()
            .stream()
            .anyMatch(listener -> validationJobType.equals(listener.getType()));

        errors.addIf(!hasMigratorListener,
            String.format(NO_EXECUTION_LISTENER_OF_TYPE_ERROR, validationJobType, startEvent.getId(),
                procDef.getProcessDefinitionId(), procDef.getVersion(), validationJobType));
      });
    }

    String skipReason = errors.join();
    if (skipReason != null) {
      throw new IllegalStateException(skipReason);
    }
  }

  /**
   * Validates C8 flow nodes exist in the BPMN model.
   */
  public void validateC8FlowNodes(String xmlString, String activityId) {
    var bpmnModelInstance = parseBpmnModel(xmlString);
    var element = bpmnModelInstance.getModelElementById(activityId);
    if (element == null) {
      throw new IllegalStateException(String.format(FLOW_NODE_NOT_EXISTS_ERROR, activityId));
    }

    // Check if it's a CallActivity and validate propagateAllParentVariables
    if (element instanceof io.camunda.zeebe.model.bpmn.instance.CallActivity callActivity) {
      var extensionElements = callActivity.getExtensionElements();
      if (extensionElements != null) {
        var calledElements = extensionElements.getElementsQuery()
            .filterByType(io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeCalledElement.class)
            .list();

        for (var calledElement : calledElements) {
          String propagateAllParentVariables = calledElement.getDomElement().getAttribute("propagateAllParentVariables");
          if ("false".equalsIgnoreCase(propagateAllParentVariables)) {
            // Check if there's an explicit mapping for legacyId
            var ioMappings = extensionElements.getElementsQuery()
                .filterByType(io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeIoMapping.class)
                .list();

            boolean hasLegacyIdMapping = ioMappings.stream()
                .flatMap(mapping -> mapping.getInputs().stream())
                .anyMatch(input -> LEGACY_ID_VAR_NAME.equals(input.getTarget()));

            if (!hasLegacyIdMapping) {
              throw new IllegalStateException(String.format(CALL_ACTIVITY_LEGACY_ID_ERROR, activityId));
            }
          }
        }
      }
    }
  }

  /**
   * Validates that C8 process definition exists for the given process definition ID.
   */
  public void validateC8DefinitionExists(List<ProcessDefinition> c8Definitions,
                                         String c8DefinitionId,
                                         String tenantId,
                                         String c7ProcessInstanceId) {
    if (c8Definitions.isEmpty()) {
      if (hasTenant(tenantId)) {
        throw new IllegalStateException(
            String.format(NO_C8_TENANT_DEPLOYMENT_ERROR, c8DefinitionId, tenantId, c7ProcessInstanceId));
      } else {
        throw new IllegalStateException(String.format(NO_C8_DEPLOYMENT_ERROR, c8DefinitionId, c7ProcessInstanceId));
      }
    }
  }

  /**
   * Parses BPMN model instance from XML string.
   */
  protected io.camunda.zeebe.model.bpmn.BpmnModelInstance parseBpmnModel(String xmlString) {
    return callApi(() -> readModelFromStream(new ByteArrayInputStream(xmlString.getBytes(StandardCharsets.UTF_8))),
        FAILED_TO_PARSE_BPMN_MODEL);
  }

  /**
   * Checks if an activity is a multi-instance activity either by its ID suffix or its characteristics
   */
  protected boolean isMultiInstanceActivity(String activityId, FlowElement element) {
    boolean isMultiInstanceBody = activityId.endsWith(MULTI_INSTANCE_BODY_SUFFIX);
    if (isMultiInstanceBody) {
      return true;
    }
    boolean hasMultiInstanceCharacteristics = element instanceof Activity activity
        && activity.getLoopCharacteristics() instanceof MultiInstanceLoopCharacteristics;
    return hasMultiInstanceCharacteristics;
  }

  /**
   * This method iterates over all the activity instances of the root process instance and its
   * children and validates them. All violations are collected and reported together.
   *
   * @param c7ProcessInstanceId the C7 id of the root process instance.
   * @throws IllegalStateException with all validation errors joined by {@link SkipReasons#DELIMITER}
   */
  public void validateProcessInstanceState(String c7ProcessInstanceId) {
    String skipReason = collectProcessInstanceValidationErrors(c7ProcessInstanceId).join();
    if (skipReason != null) {
      throw new IllegalStateException(skipReason);
    }
  }

  /**
   * Runs all validations for the given C7 process instance and its active descendants and collects every
   * violation instead of stopping at the first one. Validations that depend on a C8 process definition are
   * only performed when such a definition is deployed.
   *
   * @return the collected validation errors; empty if the process instance can be migrated
   */
  public SkipReasons collectProcessInstanceValidationErrors(String c7ProcessInstanceId) {
    RuntimeValidatorLogs.validateC7ProcessInstance(c7ProcessInstanceId);
    SkipReasons errors = new SkipReasons();
    c7Client.fetchAndHandleProcessInstances(processInstance -> {
      String processInstanceId = processInstance.getId();
      String c7DefinitionId = processInstance.getProcessDefinitionId();
      String c8DefinitionId = processInstance.getProcessDefinitionKey();
      String tenantId = processInstance.getTenantId();

      boolean tenantSupported = collect(errors, () -> validateMultiTenancy(tenantId));

      List<ProcessDefinition> c8Definitions = List.of();
      // the C8 deployment can only be looked up for a tenant that the migrator is configured for
      if (tenantSupported) {
        c8Definitions = c8Client.searchProcessDefinitions(c8DefinitionId, tenantId).items();
        List<ProcessDefinition> definitions = c8Definitions;
        collect(errors, () -> validateC8DefinitionExists(definitions, c8DefinitionId, tenantId, processInstanceId));
      }

      var activityInstanceTree = c7Client.getActivityInstance(processInstanceId);

      String c8XmlString = null;
      io.camunda.zeebe.model.bpmn.BpmnModelInstance c8BpmnModelInstance = null;
      if (!c8Definitions.isEmpty()) {
        ProcessDefinition c8ProcessDefinition = c8Definitions.getFirst();
        String xmlString = c8Client.getProcessDefinitionXml(c8ProcessDefinition.getProcessDefinitionKey());
        c8XmlString = xmlString;
        try {
          var bpmnModelInstance = parseBpmnModel(xmlString);
          c8BpmnModelInstance = bpmnModelInstance;
          collect(errors, () -> validateC8Process(bpmnModelInstance, c8ProcessDefinition));
        } catch (IllegalStateException e) {
          errors.add(e.getMessage());
        }
      }

      RuntimeValidatorLogs.collectingActiveDescendantActivitiesValidation(processInstanceId);
      Map<String, FlowNode> activityInstanceMap =
          getActiveActivityIdsById(activityInstanceTree, new LinkedHashMap<>());
      RuntimeValidatorLogs.foundActiveActivitiesToValidate(activityInstanceMap.size());
      Set<String> activatedFlowNodeIds = activityInstanceMap.values()
          .stream()
          .filter(flowNode -> !isNotActivatedInC8(flowNode))
          .map(FlowNode::activityId)
          .collect(Collectors.toSet());

      if (c8BpmnModelInstance != null) {
        var bpmnModelInstance = c8BpmnModelInstance;
        collect(errors, () -> validateSubprocessScopeVariables(
            activityInstanceTree, processInstanceId, bpmnModelInstance, activityInstanceMap));
        collect(errors, () -> validateActiveJoiningParallelGatewaysInSubprocesses(
            activityInstanceTree, processInstanceId, bpmnModelInstance, activatedFlowNodeIds));
        collect(errors, () -> validateActiveJoiningParallelGateways(activityInstanceTree, PROCESS_SCOPE,
            processInstanceId, bpmnModelInstance, c8DefinitionId, activatedFlowNodeIds));
      }

      for (FlowNode flowNode : activityInstanceMap.values()) {
        if (isNotActivatedInC8(flowNode)) {
          continue;
        }
        collect(errors, () -> validateC7FlowNodes(c7DefinitionId, c7ProcessInstanceId, flowNode.activityId()));
        if (c8XmlString != null) {
          String xmlString = c8XmlString;
          // a multi-instance body is represented by the activity itself in C8
          String c8ActivityId = flowNode.activityId().replace(MULTI_INSTANCE_BODY_SUFFIX, "");
          collect(errors, () -> validateC8FlowNodes(xmlString, c8ActivityId));
        }
      }
    }, c7ProcessInstanceId);
    return errors;
  }

  protected void validateSubprocessScopeVariables(
      ActivityInstance activityInstance,
      String processInstanceId,
      io.camunda.zeebe.model.bpmn.BpmnModelInstance c8BpmnModelInstance,
      Map<String, FlowNode> activityInstanceMap) {
    for (ActivityInstance child : activityInstance.getChildActivityInstances()) {
      if (SUB_PROCESS_ACTIVITY_TYPE.equals(child.getActivityType())) {
        BpmnModelElementInstance c8Element = c8BpmnModelInstance.getModelElementById(child.getActivityId());
        if (!c7Client.getLocalVariables(child.getId()).isEmpty()) {
          if (!(c8Element instanceof SubProcess)) {
            throw new IllegalStateException(String.format(
                SUBPROCESS_WITH_LOCAL_VARIABLES_NOT_FOUND_ERROR, child.getActivityId(), processInstanceId));
          }

          String activationId = C7Utils.findActivatableDescendantActivityInstanceId(
              child,
              activityInstanceMap,
              flowNode -> !isNotActivatedInC8(flowNode)
                  && !isStrictDescendantOf(
                      c8BpmnModelInstance.getModelElementById(
                          flowNode.activityId().replace(MULTI_INSTANCE_BODY_SUFFIX, "")),
                      c8Element));
          if (activationId != null) {
            throw new IllegalStateException(String.format(
                SUBPROCESS_LOCAL_VARIABLE_SCOPE_NOT_ANCESTOR_ERROR,
                child.getActivityId(),
                activityInstanceMap.get(activationId).activityId(),
                processInstanceId));
          }

          // Reject regardless of activation order: C7 does not guarantee the order of sibling activity instances.
          String outsideActivation = C7Utils.findActivatableActivityInstanceIdOutside(
              child,
              activityInstanceMap,
              flowNode -> !isNotActivatedInC8(flowNode)
                  && isStrictDescendantOf(c8BpmnModelInstance.getModelElementById(
                      flowNode.activityId().replace(MULTI_INSTANCE_BODY_SUFFIX, "")), c8Element));
          if (outsideActivation != null) {
            throw new IllegalStateException(String.format(
                SUBPROCESS_LOCAL_VARIABLES_SCOPE_ENTRY_ERROR,
                child.getActivityId(),
                activityInstanceMap.get(outsideActivation).activityId(),
                processInstanceId));
          }
        }
      }
      validateSubprocessScopeVariables(child, processInstanceId, c8BpmnModelInstance, activityInstanceMap);
    }
  }

  protected boolean isStrictDescendantOf(ModelElementInstance element, ModelElementInstance possibleAncestor) {
    if (element == null || possibleAncestor == null) {
      return false;
    }
    ModelElementInstance parent = element.getParentElement();
    while (parent != null) {
      if (possibleAncestor.equals(parent)) {
        return true;
      }
      parent = parent.getParentElement();
    }
    return false;
  }

  /**
   * @return {@code true} if the validation passed
   */
  protected boolean collect(SkipReasons errors, Runnable validation) {
    try {
      validation.run();
      return true;
    } catch (IllegalStateException e) {
      errors.add(e.getMessage());
      return false;
    }
  }

  /**
   * Returns whether the flow node is an active joining parallel gateway that is not activated in C8 because of the
   * configured {@link io.camunda.migration.data.config.property.JoiningParallelGatewayStrategy}.
   */
  public boolean isNotActivatedInC8(FlowNode flowNode) {
    return flowNode.isJoiningParallelGateway() && properties.isMigrateWithoutJoiningParallelGateway();
  }

  /**
   * Ensures every omitted joining gateway is still a joining parallel gateway in C8 that the remaining activations
   * reach but cannot complete: it must be reachable from an active flow node within the same scope along a path that the
   * token cannot leave, and at least one of its incoming sequence flows must be unreachable from every active flow node
   * in that scope, because C8 completes the join once every incoming sequence flow has been taken.
   * <p>
   * The C8 scope is only resolved when the scope contains an omitted gateway, so scopes without one, e.g., a subprocess
   * whose ID differs in C8, are not validated against the C8 model here.
   */
  protected void validateActiveJoiningParallelGateways(
      ActivityInstance scopeInstance,
      String scope,
      String processInstanceId,
      io.camunda.zeebe.model.bpmn.BpmnModelInstance bpmnModelInstance,
      String scopeId,
      Set<String> activatedFlowNodeIds) {
    Set<String> omittedGatewayIds = getActiveActivityIdsInScope(scopeInstance).values()
        .stream()
        .filter(this::isNotActivatedInC8)
        .map(FlowNode::activityId)
        .collect(Collectors.toSet());
    if (omittedGatewayIds.isEmpty()) {
      return;
    }

    BpmnModelElementInstance scopeElement = getBpmnScope(bpmnModelInstance, scopeId);
    Set<io.camunda.zeebe.model.bpmn.instance.FlowNode> activeFlowNodes =
        getActiveFlowNodesInScope(bpmnModelInstance, scopeElement, activatedFlowNodeIds);
    Set<String> activeFlowNodeIds = activeFlowNodes.stream()
        .map(io.camunda.zeebe.model.bpmn.instance.FlowNode::getId)
        .collect(Collectors.toSet());

    List<String> unreachableGatewayIds = omittedGatewayIds.stream()
        .filter(gatewayId -> {
          var element = bpmnModelInstance.getModelElementById(gatewayId);
          return !(element instanceof ParallelGateway gateway)
              || gateway.getIncoming().size() < 2
              || gateway.getScope() != scopeElement
              || !isReachableFromActiveFlowNode(gateway, scopeElement, activeFlowNodeIds, omittedGatewayIds)
              || canActiveFlowNodesTakeAllIncomingFlows(gateway, scopeElement, activeFlowNodes);
        })
        .sorted()
        .toList();

    if (!unreachableGatewayIds.isEmpty()) {
      throw new IllegalStateException(
          String.format(ONLY_ACTIVE_JOINING_PARALLEL_GATEWAYS_ERROR, unreachableGatewayIds, scope, processInstanceId));
    }
  }

  /**
   * Maps every flow node activated in C8 to the flow node that C8 creates for it in the given scope: the flow node
   * itself or its enclosing subprocess in that scope. The mapping follows the C8 model so that activations moved to
   * another scope do not count, even though they belonged to that scope in C7.
   */
  protected Set<io.camunda.zeebe.model.bpmn.instance.FlowNode> getActiveFlowNodesInScope(
      io.camunda.zeebe.model.bpmn.BpmnModelInstance bpmnModelInstance,
      BpmnModelElementInstance scopeElement,
      Set<String> activatedFlowNodeIds) {
    Set<io.camunda.zeebe.model.bpmn.instance.FlowNode> activeFlowNodes = new HashSet<>();
    for (String activatedFlowNodeId : activatedFlowNodeIds) {
      BpmnModelElementInstance element = bpmnModelInstance.getModelElementById(activatedFlowNodeId);
      while (element instanceof io.camunda.zeebe.model.bpmn.instance.FlowNode flowNode) {
        BpmnModelElementInstance parentScope = flowNode.getScope();
        if (parentScope == scopeElement) {
          activeFlowNodes.add(flowNode);
          break;
        }
        element = parentScope;
      }
    }
    return activeFlowNodes;
  }

  /**
   * Returns whether the tokens of the active flow nodes could take every incoming sequence flow of the gateway without
   * passing the gateway itself. The traversal over-approximates the paths: it follows every outgoing sequence flow,
   * boundary event, and link event within the scope regardless of conditions.
   */
  protected boolean canActiveFlowNodesTakeAllIncomingFlows(
      ParallelGateway gateway,
      BpmnModelElementInstance scopeElement,
      Set<io.camunda.zeebe.model.bpmn.instance.FlowNode> activeFlowNodes) {
    List<io.camunda.zeebe.model.bpmn.instance.FlowNode> pending = new ArrayList<>(activeFlowNodes);
    Set<String> visited = activeFlowNodes.stream()
        .map(io.camunda.zeebe.model.bpmn.instance.FlowNode::getId)
        .collect(Collectors.toCollection(HashSet::new));
    Set<SequenceFlow> reachableFlows = new HashSet<>();

    for (int index = 0; index < pending.size(); index++) {
      var current = pending.get(index);
      if (current == gateway) {
        continue;
      }
      List<io.camunda.zeebe.model.bpmn.instance.FlowNode> successors = new ArrayList<>();
      for (SequenceFlow sequenceFlow : current.getOutgoing()) {
        reachableFlows.add(sequenceFlow);
        successors.add(sequenceFlow.getTarget());
      }
      if (current instanceof io.camunda.zeebe.model.bpmn.instance.Activity activity) {
        successors.addAll(activity.getBoundaryEvents().list());
      }
      if (current instanceof IntermediateThrowEvent throwEvent
          && hasLinkEventDefinition(throwEvent.getEventDefinitions())) {
        scopeElement.getModelInstance()
            .getModelElementsByType(IntermediateCatchEvent.class)
            .stream()
            .filter(catchEvent -> catchEvent.getScope() == scopeElement
                && hasLinkEventDefinition(catchEvent.getEventDefinitions()))
            .forEach(successors::add);
      }
      for (var successor : successors) {
        if (successor.getScope() == scopeElement && visited.add(successor.getId())) {
          pending.add(successor);
        }
      }
    }
    return reachableFlows.containsAll(gateway.getIncoming());
  }

  protected boolean hasLinkEventDefinition(Collection<EventDefinition> eventDefinitions) {
    return eventDefinitions.stream().anyMatch(LinkEventDefinition.class::isInstance);
  }

  protected boolean isReachableFromActiveFlowNode(
      io.camunda.zeebe.model.bpmn.instance.FlowNode gateway,
      BpmnModelElementInstance scopeElement,
      Set<String> activeFlowNodeIds,
      Set<String> omittedGatewayIds) {
    List<io.camunda.zeebe.model.bpmn.instance.FlowNode> pending = new ArrayList<>();
    Set<String> visited = new HashSet<>();
    pending.add(gateway);
    visited.add(gateway.getId());

    for (int index = 0; index < pending.size(); index++) {
      var current = pending.get(index);
      for (IntermediateThrowEvent linkThrowEvent : getLinkThrowEvents(current, scopeElement)) {
        if (activeFlowNodeIds.contains(linkThrowEvent.getId())) {
          return true;
        }
        if (visited.add(linkThrowEvent.getId())) {
          pending.add(linkThrowEvent);
        }
      }
      for (SequenceFlow sequenceFlow : current.getIncoming()) {
        if (sequenceFlow.getScope() != scopeElement) {
          continue;
        }
        var source = sequenceFlow.getSource();
        if (source.getScope() != scopeElement
            || omittedGatewayIds.contains(source.getId())
            || !isAlwaysTaken(sequenceFlow, source)
            || canLeavePathBeforeCompletion(source)) {
          continue;
        }
        if (activeFlowNodeIds.contains(source.getId())) {
          return true;
        }
        if (visited.add(source.getId())) {
          pending.add(source);
        }
      }
    }
    return false;
  }

  /**
   * Returns the link throw events in the scope that pass their token to the given link catch event, i.e., whose link
   * has the same name. Returns an empty list if the flow node is not a link catch event.
   */
  protected List<IntermediateThrowEvent> getLinkThrowEvents(
      io.camunda.zeebe.model.bpmn.instance.FlowNode flowNode,
      BpmnModelElementInstance scopeElement) {
    if (!(flowNode instanceof IntermediateCatchEvent catchEvent)) {
      return List.of();
    }
    String linkName = getLinkName(catchEvent.getEventDefinitions());
    if (linkName == null) {
      return List.of();
    }
    return scopeElement.getModelInstance()
        .getModelElementsByType(IntermediateThrowEvent.class)
        .stream()
        .filter(throwEvent -> throwEvent.getScope() == scopeElement
            && linkName.equals(getLinkName(throwEvent.getEventDefinitions())))
        .toList();
  }

  protected String getLinkName(Collection<EventDefinition> eventDefinitions) {
    return eventDefinitions.stream()
        .filter(LinkEventDefinition.class::isInstance)
        .map(eventDefinition -> ((LinkEventDefinition) eventDefinition).getName())
        .filter(StringUtils::isNotEmpty)
        .findFirst()
        .orElse(null);
  }

  /**
   * Returns whether the token always takes the sequence flow when it leaves the source: the flow is unconditional,
   * is not a default flow, and does not leave a gateway that chooses between its outgoing flows. A merging exclusive or
   * inclusive gateway with a single outgoing sequence flow does not choose, so the token always takes that flow.
   */
  protected boolean isAlwaysTaken(SequenceFlow sequenceFlow, io.camunda.zeebe.model.bpmn.instance.FlowNode source) {
    if (sequenceFlow.getConditionExpression() != null) {
      return false;
    }
    if (source instanceof Gateway) {
      return source instanceof ParallelGateway
          || ((source instanceof ExclusiveGateway || source instanceof InclusiveGateway)
              && source.getOutgoing().size() == 1);
    }
    return !(source instanceof io.camunda.zeebe.model.bpmn.instance.Activity activity)
        || activity.getDefault() != sequenceFlow;
  }

  /**
   * Returns whether an interrupting boundary event can cancel the flow node, letting the token escape the path to the
   * omitted joining gateway.
   */
  protected boolean canLeavePathBeforeCompletion(io.camunda.zeebe.model.bpmn.instance.FlowNode flowNode) {
    return flowNode instanceof io.camunda.zeebe.model.bpmn.instance.Activity activity
        && activity.getBoundaryEvents().stream()
            .filter(BoundaryEvent::cancelActivity)
            .anyMatch(boundaryEvent -> boundaryEvent.getEventDefinitions().stream()
                .noneMatch(CompensateEventDefinition.class::isInstance));
  }

  protected BpmnModelElementInstance getBpmnScope(
      io.camunda.zeebe.model.bpmn.BpmnModelInstance bpmnModelInstance,
      String scopeId) {
    BpmnModelElementInstance scopeElement = bpmnModelInstance.getModelElementById(scopeId);
    if (scopeElement == null) {
      throw new IllegalStateException(String.format(FLOW_NODE_NOT_EXISTS_ERROR, scopeId));
    }
    return scopeElement;
  }

  protected void validateActiveJoiningParallelGatewaysInSubprocesses(
      ActivityInstance activityInstance,
      String processInstanceId,
      io.camunda.zeebe.model.bpmn.BpmnModelInstance bpmnModelInstance,
      Set<String> activatedFlowNodeIds) {
    for (ActivityInstance child : activityInstance.getChildActivityInstances()) {
      if (SUB_PROCESS_ACTIVITY_TYPE.equals(child.getActivityType())) {
        // Validate nested scopes first so the error names the innermost offending subprocess.
        validateActiveJoiningParallelGatewaysInSubprocesses(child, processInstanceId, bpmnModelInstance,
            activatedFlowNodeIds);
        validateActiveJoiningParallelGateways(child,
            String.format(EMBEDDED_SUBPROCESS_SCOPE, child.getActivityId()), processInstanceId,
            bpmnModelInstance, child.getActivityId(), activatedFlowNodeIds);
      }
    }
  }

  protected void validateMultiTenancy(String tenantId) {
    if (hasTenant(tenantId)) {
      if (properties.getTenantIds() == null || !properties.getTenantIds().contains(tenantId)) {
        throw new IllegalStateException(String.format(TENANT_ID_ERROR, tenantId));
      }
    }
  }

  /**
   * Checks if a tenant ID is present and not empty.
   */
  protected boolean hasTenant(String tenantId) {
    return !StringUtils.isEmpty(tenantId);
  }
}
