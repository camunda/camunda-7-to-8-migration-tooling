/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.config.property;

/**
 * Defines how the runtime migrator handles C7 process instances with an active joining parallel gateway, i.e., a
 * gateway where some but not all incoming branches have already arrived.
 * <p>
 * Camunda 8 cannot recreate a token that waits at a joining parallel gateway: activating the gateway makes it
 * complete immediately and continue the flow before the remaining branches have arrived.
 */
public enum JoiningParallelGatewayStrategy {

  /**
   * Skip process instances with an active joining parallel gateway (default).
   */
  SKIP,

  /**
   * Migrate process instances with an active joining parallel gateway, but don't activate the gateway in Camunda 8.
   * All other active elements are migrated. Once the remaining branches reach the gateway, the process instance waits
   * there indefinitely and must be resolved manually, e.g., via process instance modification in Operate.
   */
  MIGRATE_WITHOUT_GATEWAY
}
