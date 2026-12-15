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
  void customSubinterfaceKeepsRequiredCallback() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTaskHandler;

public interface PaymentHandler extends ExternalTaskHandler {
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import io.camunda.client.annotation.JobWorker;
import io.camunda.client.api.response.ActivatedJob;
import org.camunda.bpm.client.spring.annotation.ExternalTaskSubscription;
import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
@ExternalTaskSubscription("retrievePaymentAdapter")
public class RetrievePaymentAdapter implements PaymentHandler {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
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
import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
public class RetrievePaymentAdapter implements PaymentHandler {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }

    @JobWorker(type = "retrievePaymentAdapter", autoComplete = true)
    public Map<String, Object> executeJob(ActivatedJob job) throws Exception {
        Map<String, Object> resultMap = new HashMap<>();
        return resultMap;
    }
}
"""));
  }

  @Test
  void unrelatedExecuteOverloadsArePreserved() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import io.camunda.client.annotation.JobWorker;
import io.camunda.client.api.response.ActivatedJob;
import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;

import java.util.HashMap;
import java.util.Map;

public class RetrievePaymentAdapter implements ExternalTaskHandler {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }

    public String execute(String paymentId) {
        return paymentId;
    }

    public void execute(ExternalTask externalTask, String reason) {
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
import org.camunda.bpm.client.task.ExternalTask;

import java.util.HashMap;
import java.util.Map;

public class RetrievePaymentAdapter {

    public String execute(String paymentId) {
        return paymentId;
    }

    public void execute(ExternalTask externalTask, String reason) {
    }

    @JobWorker(type = "retrievePaymentAdapter", autoComplete = true)
    public Map<String, Object> executeJob(ActivatedJob job) throws Exception {
        Map<String, Object> resultMap = new HashMap<>();
        return resultMap;
    }
}
"""));
  }

  @Test
  void independentInterfaceWithCallbackSignatureKeepsCallback() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public interface CallbackContract {
    void execute(ExternalTask externalTask, ExternalTaskService externalTaskService);
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.spring.annotation.ExternalTaskSubscription;
import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;
import org.springframework.stereotype.Component;

@Component
@ExternalTaskSubscription("retrievePaymentAdapter")
public class RetrievePaymentAdapter implements ExternalTaskHandler, CallbackContract {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
""",
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;
import org.springframework.stereotype.Component;

@Component
public class RetrievePaymentAdapter implements CallbackContract {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
"""));
  }

  @Test
  void abstractSuperclassWithCustomSubinterfaceKeepsCallback() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTaskHandler;

public interface PaymentHandler extends ExternalTaskHandler {
}
"""),
        java(
"""
package org.camunda.community.migration.example;

public abstract class BasePaymentAdapter implements PaymentHandler {
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.spring.annotation.ExternalTaskSubscription;
import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;
import org.springframework.stereotype.Component;

@Component
@ExternalTaskSubscription("retrievePaymentAdapter")
public class RetrievePaymentAdapter extends BasePaymentAdapter {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
""",
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;
import org.springframework.stereotype.Component;

@Component
public class RetrievePaymentAdapter extends BasePaymentAdapter {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
"""));
  }

  @Test
  void superclassImplementingHandlerDirectlyDoesNotKeepCallback() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;

public abstract class BasePaymentAdapter implements ExternalTaskHandler {

    protected String describe(ExternalTask externalTask) {
        return externalTask.getId();
    }
}
""",
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;

public abstract class BasePaymentAdapter {

    protected String describe(ExternalTask externalTask) {
        return externalTask.getId();
    }
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.spring.annotation.ExternalTaskSubscription;
import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;
import org.springframework.stereotype.Component;

@Component
@ExternalTaskSubscription("retrievePaymentAdapter")
public class RetrievePaymentAdapter extends BasePaymentAdapter {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
""",
"""
package org.camunda.community.migration.example;

import org.springframework.stereotype.Component;

@Component
public class RetrievePaymentAdapter extends BasePaymentAdapter {
}
"""));
  }

  @Test
  void unmodifiedSuperclassInheritingHandlerCallbackKeepsCallback() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTaskHandler;

public abstract class BasePaymentAdapter implements ExternalTaskHandler {
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.spring.annotation.ExternalTaskSubscription;
import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;
import org.springframework.stereotype.Component;

@Component
@ExternalTaskSubscription("retrievePaymentAdapter")
public class RetrievePaymentAdapter extends BasePaymentAdapter {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
""",
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;
import org.springframework.stereotype.Component;

@Component
public class RetrievePaymentAdapter extends BasePaymentAdapter {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
"""));
  }

  @Test
  void nestedHandlerBaseInExternalTaskSourceKeepsCallback() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;

public class PaymentAdapters {

    protected ExternalTask lastTask;

    public abstract static class Base implements ExternalTaskHandler {
    }
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.spring.annotation.ExternalTaskSubscription;
import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;
import org.springframework.stereotype.Component;

@Component
@ExternalTaskSubscription("retrievePaymentAdapter")
public class RetrievePaymentAdapter extends PaymentAdapters.Base {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
""",
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;
import org.springframework.stereotype.Component;

@Component
public class RetrievePaymentAdapter extends PaymentAdapters.Base {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
"""));
  }
}
