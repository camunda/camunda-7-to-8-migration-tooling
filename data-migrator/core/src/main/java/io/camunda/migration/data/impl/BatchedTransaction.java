/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl;

import io.camunda.migration.data.impl.logging.BatchedTransactionLogs;
import java.util.function.Supplier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

/**
 * Groups the work of multiple entities into a single transaction to reduce the number of commits.
 *
 * <p>A transaction is started lazily for the first unit of work and committed once {@code batchSize}
 * units of work have been executed, or when {@link #commit()} is called. Keeping the batch size bounded
 * keeps each transaction short and avoids transaction timeouts.
 *
 * <p>When a unit of work fails, the whole batch is rolled back and the exception is rethrown. Side
 * effects outside the transaction can be compensated by registering a
 * {@link org.springframework.transaction.support.TransactionSynchronization} for the current
 * transaction.
 *
 * <p>Instances are not thread-safe and must be closed, e.g., using try-with-resources, so that an
 * uncommitted batch is rolled back when the processing is aborted.
 */
public class BatchedTransaction implements AutoCloseable {

  protected final PlatformTransactionManager transactionManager;
  protected final int batchSize;

  protected TransactionStatus status;
  protected int count;

  public BatchedTransaction(PlatformTransactionManager transactionManager, int batchSize) {
    if (batchSize < 1) {
      throw new IllegalArgumentException("Batch size must be at least 1 but was " + batchSize);
    }
    this.transactionManager = transactionManager;
    this.batchSize = batchSize;
  }

  /**
   * Executes the given unit of work in the current batch transaction and commits the batch once it is full.
   */
  public <T> T execute(Supplier<T> work) {
    if (status == null) {
      status = transactionManager.getTransaction(new DefaultTransactionDefinition());
    }

    T result;
    try {
      result = work.get();
    } catch (RuntimeException | Error e) {
      rollback();
      throw e;
    }

    count++;
    if (count >= batchSize) {
      commit();
    }
    return result;
  }

  /**
   * Executes the given unit of work in the current batch transaction and commits the batch once it is full.
   */
  public void execute(Runnable work) {
    execute(() -> {
      work.run();
      return null;
    });
  }

  /**
   * Commits all pending work. Does nothing if there is no pending work.
   */
  public void commit() {
    if (status == null) {
      return;
    }

    TransactionStatus current = status;
    int committed = count;
    reset();
    transactionManager.commit(current);
    BatchedTransactionLogs.committedBatch(committed);
  }

  /**
   * Rolls back all pending work. Does nothing if there is no pending work.
   */
  public void rollback() {
    if (status == null) {
      return;
    }

    TransactionStatus current = status;
    int rolledBack = count;
    reset();
    if (!current.isCompleted()) {
      transactionManager.rollback(current);
    }
    BatchedTransactionLogs.rolledBackBatch(rolledBack);
  }

  /**
   * Rolls back pending work that has not been committed explicitly.
   */
  @Override
  public void close() {
    rollback();
  }

  protected void reset() {
    status = null;
    count = 0;
  }
}
