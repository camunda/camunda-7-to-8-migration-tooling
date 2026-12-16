/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.logging;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AutoDeployerLogs {

  protected static final Logger LOGGER = LoggerFactory.getLogger(AutoDeployerLogs.class);

  public static final String ATTEMPTING_DEPLOYMENT = "Attempting deployment of files [{}]";
  public static final String SUCCESSFULLY_DEPLOYED = "Successfully deployed all files";
  public static final String ADDED_MIGRATOR_LISTENER =
      "Added migrator execution listener of type [{}] to start events {} of file [{}]";
  public static final String FAILED_TO_ADD_MIGRATOR_LISTENER =
      "Failed to add migrator execution listener to BPMN file: ";

  public static void logAttemptingDeployment(Set<Path> files) {
    LOGGER.debug(ATTEMPTING_DEPLOYMENT, files);
  }

  public static void successfullyDeployed() {
    LOGGER.debug(SUCCESSFULLY_DEPLOYED);
  }

  public static void addedMigratorListener(String jobType, List<String> startEventIds, Path file) {
    LOGGER.info(ADDED_MIGRATOR_LISTENER, jobType, startEventIds, file);
  }

}
