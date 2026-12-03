/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.cli;

import java.util.Collections;
import java.util.List;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.support.BasicAuthenticationInterceptor;
import org.springframework.lang.Nullable;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.DefaultUriBuilderFactory;

public class ProcessEngineClient {
  private static final String LATEST_PROCESS_DEFINITIONS = "/process-definition?latestVersion=true";
  private static final String LATEST_DECISION_DEFINITIONS =
      "/decision-definition?latestVersion=true";

  private static final String PROCESS_DEFINITION_XML = "/process-definition/{id}/xml";
  private static final String DECISION_DEFINITION_XML = "/decision-definition/{id}/xml";
  private final RestClient restClient;

  private ProcessEngineClient(String url, @Nullable String username, @Nullable String password) {
    RestClient.Builder builder =
        RestClient.builder().uriBuilderFactory(new DefaultUriBuilderFactory(url));
    if (username != null && password != null) {
      builder.requestInterceptor(new BasicAuthenticationInterceptor(username, password));
    }
    this.restClient = builder.build();
  }

  public static ProcessEngineClient withEngine(
      String url, @Nullable String username, @Nullable String password) {
    return new ProcessEngineClient(url, username, password);
  }

  public List<ProcessDefinitionDto> getAllLatestProcessDefinitions() {
    return restClient
        .get()
        .uri(LATEST_PROCESS_DEFINITIONS)
        .retrieve()
        .body(new ParameterizedTypeReference<List<ProcessDefinitionDto>>() {});
  }

  public ProcessDefinitionDiagramDto getBpmnXml(String processDefinitionId) {
    return restClient
        .get()
        .uri(PROCESS_DEFINITION_XML, Collections.singletonMap("id", processDefinitionId))
        .retrieve()
        .body(ProcessDefinitionDiagramDto.class);
  }

  public List<DecisionDefinitionDto> getAllLatestDecisionDefinitions() {
    return restClient
        .get()
        .uri(LATEST_DECISION_DEFINITIONS)
        .retrieve()
        .body(new ParameterizedTypeReference<List<DecisionDefinitionDto>>() {});
  }

  public DecisionDefinitionDiagramDto getDmnXml(String decisionDefinitionId) {
    return restClient
        .get()
        .uri(DECISION_DEFINITION_XML, Collections.singletonMap("id", decisionDefinitionId))
        .retrieve()
        .body(DecisionDefinitionDiagramDto.class);
  }
}
