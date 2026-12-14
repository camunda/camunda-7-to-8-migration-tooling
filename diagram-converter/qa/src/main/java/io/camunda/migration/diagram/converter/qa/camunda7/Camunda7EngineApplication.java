/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.qa.camunda7;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Minimal Camunda 7 engine with the REST API. The integration tests package it as an executable JAR
 * and start it inside a container, because public Camunda 7 Docker images are no longer available.
 */
@SpringBootApplication
public class Camunda7EngineApplication {
  public static void main(String[] args) {
    SpringApplication.run(Camunda7EngineApplication.class, args);
  }
}
