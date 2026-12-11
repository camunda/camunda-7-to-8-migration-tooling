/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.code.recipes.external.cleanup;

import static org.openrewrite.java.Assertions.java;

import io.camunda.migration.code.recipes.external.CleanupExternalWorkerRecipe;
import org.junit.jupiter.api.Test;
import org.openrewrite.test.RewriteTest;

class RemoveExternalWorkerTest implements RewriteTest {

  @Test
  void RemoveExternalWorkerTest() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import io.camunda.client.annotation.JobWorker;
import io.camunda.client.api.response.ActivatedJob;
import org.camunda.bpm.client.spring.annotation.ExternalTaskSubscription;
import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
@ExternalTaskSubscription("retrievePaymentAdapter")
public class RetrievePaymentAdapter implements ExternalTaskHandler {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        int amount = (int) externalTask.getVariable("amount");
        // do something
        Map<String, Object> variableMap = Map.ofEntries(
                Map.entry("transactionId", "TX12345")
        );
        externalTaskService.complete(externalTask.getId(), variableMap, null);
    }

    @JobWorker(type = "retrievePaymentAdapter", autoComplete = true)
    public Map<String, Object> executeJob(ActivatedJob job) throws Exception {
        Map<String, Object> resultMap = new HashMap<>();
        return resultMap;
    }
}
""",
"""
package org.camunda.community.migration.example;

import io.camunda.client.annotation.JobWorker;
import io.camunda.client.api.response.ActivatedJob;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
public class RetrievePaymentAdapter {

    @JobWorker(type = "retrievePaymentAdapter", autoComplete = true)
    public Map<String, Object> executeJob(ActivatedJob job) throws Exception {
        Map<String, Object> resultMap = new HashMap<>();
        return resultMap;
    }
}
"""));
  }

  @Test
  void unrelatedClassWithExternalTaskReferenceKeepsExecuteMethod() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;

class Helper {

    void execute() {
    }

    void referencesExternalTask(ExternalTask externalTask) {
    }
}
"""));
  }

  @Test
  void preservesExecuteOverload() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.client.task.ExternalTask;
            import org.camunda.bpm.client.task.ExternalTaskHandler;
            import org.camunda.bpm.client.task.ExternalTaskService;

            public class RetrievePaymentAdapter implements ExternalTaskHandler {

                @Override
                public void execute(ExternalTask task, ExternalTaskService service) {}

                public void execute(String value) {}
            }
            """,
            """
            package org.camunda.community.migration.example;

            public class RetrievePaymentAdapter {

                public void execute(String value) {}
            }
            """));
  }
}
