/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl;

import io.camunda.migration.data.config.property.C8Properties;
import io.camunda.migration.data.config.property.MigratorProperties;
import io.camunda.migration.data.impl.clients.C8Client;
import io.camunda.migration.data.impl.logging.AutoDeployerLogs;
import io.camunda.migration.data.impl.util.ExceptionUtils;
import io.camunda.migration.data.impl.util.MigratorListenerUtils;
import io.camunda.zeebe.model.bpmn.Bpmn;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
public class AutoDeployer {

  @Autowired
  protected C8Client c8Client;

  @Autowired
  protected MigratorProperties migratorProperties;

  public void deploy() {
    Set<Path> deploymentResources = getDeploymentResources();
    AutoDeployerLogs.logAttemptingDeployment(deploymentResources);
    if (isAutoAddMigratorListener()) {
      c8Client.deployResources(readResourcesWithMigratorListener(deploymentResources));
    } else {
      c8Client.deployResources(deploymentResources);
    }
    AutoDeployerLogs.successfullyDeployed();
  }

  protected boolean isAutoAddMigratorListener() {
    C8Properties c8Props = migratorProperties.getC8();
    return c8Props != null && c8Props.isAutoAddMigratorListener();
  }

  /**
   * Reads the given resources and adds the migrator execution listener to the process-level start events
   * of all BPMN files that do not have it yet. Other files and BPMN files that already contain the listener
   * are returned unchanged.
   *
   * @return the resource contents keyed by resource name
   */
  public Map<String, byte[]> readResourcesWithMigratorListener(Set<Path> resources) {
    String jobType = migratorProperties.getMigratorListenerJobType();
    Map<String, byte[]> contents = new LinkedHashMap<>();
    for (Path resource : resources) {
      contents.put(resource.toString(), isBpmnFile(resource) ? addMigratorListener(resource, jobType) : readFile(resource));
    }
    return contents;
  }

  protected byte[] addMigratorListener(Path bpmnFile, String jobType) {
    BpmnModelInstance modelInstance;
    try (InputStream inputStream = Files.newInputStream(bpmnFile)) {
      modelInstance = Bpmn.readModelFromStream(inputStream);
    } catch (Exception e) {
      throw ExceptionUtils.wrapException(AutoDeployerLogs.FAILED_TO_ADD_MIGRATOR_LISTENER + bpmnFile, e);
    }

    List<String> modifiedStartEventIds = MigratorListenerUtils.addMigratorListener(modelInstance, jobType);
    if (modifiedStartEventIds.isEmpty()) {
      // keep the original content so that Camunda 8 does not create a new version of an unchanged model
      return readFile(bpmnFile);
    }

    AutoDeployerLogs.addedMigratorListener(jobType, modifiedStartEventIds, bpmnFile);
    return Bpmn.convertToString(modelInstance).getBytes(StandardCharsets.UTF_8);
  }

  protected static boolean isBpmnFile(Path file) {
    String fileName = file.getFileName().toString().toLowerCase(Locale.ROOT);
    return fileName.endsWith(".bpmn") || fileName.endsWith(".xml");
  }

  protected static byte[] readFile(Path file) {
    try {
      return Files.readAllBytes(file);
    } catch (IOException e) {
      throw ExceptionUtils.wrapException("Error occurred: shutting down Data Migrator gracefully.", e);
    }
  }

  public Set<Path> getDeploymentResources() {
    C8Properties c8Props = migratorProperties.getC8();
    if (c8Props != null) {
      String deploymentDir = c8Props.getDeploymentDir();
      if (StringUtils.hasText(deploymentDir)) {
        Path resourceDir = Paths.get(deploymentDir);

        try (Stream<Path> stream = Files.walk(resourceDir)) {
          return stream
              .filter(file -> !Files.isDirectory(file))
              .filter(file -> !isHidden(file))
              .collect(Collectors.toSet());
        } catch (IOException e) {
          throw ExceptionUtils.wrapException("Error occurred: shutting down Data Migrator gracefully.", e);
        }
      }
    }

    return Collections.emptySet();
  }

  public static boolean isHidden(Path file) {
    try {
      return Files.isHidden(file);
    } catch (IOException e) {
      throw ExceptionUtils.wrapException("Error occurred: shutting down Data Migrator gracefully.", e);
    }
  }
}
