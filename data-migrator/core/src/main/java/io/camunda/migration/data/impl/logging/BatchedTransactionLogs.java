/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.logging;

import io.camunda.migration.data.impl.BatchedTransaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Logs messages for batched transaction operations.
 */
public class BatchedTransactionLogs {

  protected static final Logger LOGGER = LoggerFactory.getLogger(BatchedTransaction.class);

  public static final String COMMITTED_BATCH = "Committed batch transaction with {} entities";
  public static final String ROLLED_BACK_BATCH = "Rolled back batch transaction with {} previously processed entities";

  public static void committedBatch(int count) {
    LOGGER.debug(COMMITTED_BATCH, count);
  }

  public static void rolledBackBatch(int count) {
    LOGGER.warn(ROLLED_BACK_BATCH, count);
  }
}
