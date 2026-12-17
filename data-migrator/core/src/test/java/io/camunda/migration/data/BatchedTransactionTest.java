/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.migration.data.impl.BatchedTransaction;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

class BatchedTransactionTest {

  protected final RecordingTransactionManager txManager = new RecordingTransactionManager();

  @Test
  void shouldCommitEveryBatchSizeEntities() {
    // given
    try (BatchedTransaction batch = new BatchedTransaction(txManager, 2)) {
      // when
      for (int i = 0; i < 5; i++) {
        batch.execute(() -> { });
      }
      batch.commit();
    }

    // then
    assertThat(txManager.events).containsExactly("begin", "commit", "begin", "commit", "begin", "commit");
  }

  @Test
  void shouldNotStartTransactionWithoutWork() {
    // when
    try (BatchedTransaction batch = new BatchedTransaction(txManager, 2)) {
      batch.commit();
    }

    // then
    assertThat(txManager.events).isEmpty();
  }

  @Test
  void shouldRollbackOpenBatchAndRethrowOnFailure() {
    // given
    RuntimeException failure = new RuntimeException("failure");

    try (BatchedTransaction batch = new BatchedTransaction(txManager, 3)) {
      batch.execute(() -> { });

      // when / then
      assertThatThrownBy(() -> batch.execute(() -> {
        throw failure;
      })).isSameAs(failure);

      batch.execute(() -> { });
      batch.commit();
    }

    assertThat(txManager.events).containsExactly("begin", "rollback", "begin", "commit");
  }

  @Test
  void shouldReturnResultOfWork() {
    try (BatchedTransaction batch = new BatchedTransaction(txManager, 2)) {
      assertThat(batch.execute(() -> "result")).isEqualTo("result");
    }
  }

  @Test
  void shouldRollbackUncommittedWorkOnClose() {
    // when
    try (BatchedTransaction batch = new BatchedTransaction(txManager, 2)) {
      batch.execute(() -> { });
    }

    // then
    assertThat(txManager.events).containsExactly("begin", "rollback");
  }

  @Test
  void shouldRejectBatchSizeLowerThanOne() {
    assertThatThrownBy(() -> new BatchedTransaction(txManager, 0)).isInstanceOf(IllegalArgumentException.class);
  }

  protected static class RecordingTransactionManager implements PlatformTransactionManager {

    protected final List<String> events = new ArrayList<>();

    @Override
    public TransactionStatus getTransaction(TransactionDefinition definition) {
      events.add("begin");
      return new SimpleTransactionStatus();
    }

    @Override
    public void commit(TransactionStatus status) {
      events.add("commit");
      ((SimpleTransactionStatus) status).setCompleted();
    }

    @Override
    public void rollback(TransactionStatus status) {
      events.add("rollback");
      ((SimpleTransactionStatus) status).setCompleted();
    }
  }
}
