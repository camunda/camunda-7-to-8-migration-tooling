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

  @Test
  void callbackInvokedByDelegatingOverloadIsKeptWithoutOverride() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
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
public class RetrievePaymentAdapter implements ExternalTaskHandler {

    private ExternalTaskService service;

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }

    public void execute(ExternalTask externalTask) {
        execute(externalTask, service);
    }
}
""",
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;
import org.springframework.stereotype.Component;

@Component
public class RetrievePaymentAdapter {

    private ExternalTaskService service;

    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }

    public void execute(ExternalTask externalTask) {
        execute(externalTask, service);
    }
}
"""));
  }

  @Test
  void callbackReferencedByMethodReferenceIsKept() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import java.util.function.BiConsumer;
import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter implements ExternalTaskHandler {

    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }

    public BiConsumer<ExternalTask, ExternalTaskService> callback() {
        return this::execute;
    }
}
""",
"""
package org.camunda.community.migration.example;

import java.util.function.BiConsumer;
import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter {

    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }

    public BiConsumer<ExternalTask, ExternalTaskService> callback() {
        return this::execute;
    }
}
"""));
  }

  @Test
  void callbackInvokedFromAnotherSourceIsKept() {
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
    @SuppressWarnings("unused")
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
""",
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter {

    @SuppressWarnings("unused")
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
"""),
        java(
"""
package org.camunda.community.migration.example;

public class PaymentAdapterCaller {

    void call(RetrievePaymentAdapter adapter) {
        adapter.execute(null, null);
    }
}
"""));
  }

  @Test
  void overrideOfCallbackInvokedThroughSuperclassIsKept() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;

public class BasePaymentAdapter implements ExternalTaskHandler {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
    }
}
""",
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class BasePaymentAdapter {

    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
    }
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter extends BasePaymentAdapter {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
"""),
        java(
"""
package org.camunda.community.migration.example;

public class PaymentAdapterCaller {

    void call(BasePaymentAdapter adapter) {
        adapter.execute(null, null);
    }
}
"""));
  }

  @Test
  void overrideOfCallbackInvokedThroughIndirectSuperclassIsKept() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;

public class BasePaymentAdapter implements ExternalTaskHandler {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
    }
}
""",
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class BasePaymentAdapter {

    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
    }
}
"""),
        java(
"""
package org.camunda.community.migration.example;

public class IntermediatePaymentAdapter extends BasePaymentAdapter {
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter extends IntermediatePaymentAdapter {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
"""),
        java(
"""
package org.camunda.community.migration.example;

public class PaymentAdapterCaller {

    void call(BasePaymentAdapter adapter) {
        adapter.execute(null, null);
    }
}
"""));
  }

  @Test
  void selfRecursiveCallbackIsStillRemoved() {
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
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        if (externalTask.getRetries() > 0) {
            execute(externalTask, externalTaskService);
        }
    }

    public void unrelated() {
    }
}
""",
"""
package org.camunda.community.migration.example;

public class RetrievePaymentAdapter {

    public void unrelated() {
    }
}
"""));
  }

  @Test
  void invokedCallbackKeepsOverrideOfSurvivingSuperclassCallback() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class BasePaymentAdapter {

    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
    }
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter extends BasePaymentAdapter implements ExternalTaskHandler {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }

    public void execute(ExternalTask externalTask) {
        execute(externalTask, null);
    }
}
""",
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter extends BasePaymentAdapter {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }

    public void execute(ExternalTask externalTask) {
        execute(externalTask, null);
    }
}
"""));
  }

  @Test
  void parameterizedInterfaceContractKeepsCallback() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTaskService;

public interface CallbackContract<T> {

    void execute(T task, ExternalTaskService service);
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter implements ExternalTaskHandler, CallbackContract<ExternalTask> {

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

public class RetrievePaymentAdapter implements CallbackContract<ExternalTask> {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
"""));
  }

  @Test
  void parameterizedInterfaceChainContractKeepsCallback() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTaskService;

public class Contracts {

    public interface CallbackContract<T> {

        void execute(T task, ExternalTaskService service);
    }

    public interface TaskContract<U> extends CallbackContract<U> {
    }
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter implements ExternalTaskHandler, Contracts.TaskContract<ExternalTask> {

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

public class RetrievePaymentAdapter implements Contracts.TaskContract<ExternalTask> {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
"""));
  }

  @Test
  void rawBoundedInterfaceContractKeepsCallback() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public interface CallbackContract<T extends ExternalTask> {

    void execute(T task, ExternalTaskService service);
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;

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

public class RetrievePaymentAdapter implements CallbackContract {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
"""));
  }

  @Test
  void parameterizedAbstractSuperclassContractKeepsCallback() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTaskService;

public abstract class BasePaymentAdapter<T> {

    public abstract void execute(T task, ExternalTaskService service);
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter extends BasePaymentAdapter<ExternalTask> implements ExternalTaskHandler {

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

public class RetrievePaymentAdapter extends BasePaymentAdapter<ExternalTask> {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
"""));
  }

  @Test
  void invokedCallbackDropsOverrideWhenInheritedHandlerContractIsRemoved() {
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

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter extends BasePaymentAdapter {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }

    public void execute(ExternalTask externalTask) {
        execute(externalTask, null);
    }
}
""",
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter extends BasePaymentAdapter {

    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }

    public void execute(ExternalTask externalTask) {
        execute(externalTask, null);
    }
}
"""));
  }

  @Test
  void privateSuperclassCallbackDoesNotKeepOverride() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class AuditingAdapter {

    private void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
    }

    public void audit(ExternalTask externalTask) {
        execute(externalTask, null);
    }
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter extends AuditingAdapter implements ExternalTaskHandler {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }

    public void execute(ExternalTask externalTask) {
        execute(externalTask, null);
    }
}
""",
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter extends AuditingAdapter {

    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }

    public void execute(ExternalTask externalTask) {
        execute(externalTask, null);
    }
}
"""));
  }

  @Test
  void invocationOfPrivateSuperclassCallbackDoesNotKeepCallback() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class AuditingAdapter {

    private void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
    }

    public void audit(ExternalTask externalTask) {
        execute(externalTask, null);
    }
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter extends AuditingAdapter implements ExternalTaskHandler {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
""",
"""
package org.camunda.community.migration.example;

public class RetrievePaymentAdapter extends AuditingAdapter {
}
"""));
  }

  @Test
  void packagePrivateSuperclassCallbackFromOtherPackageDoesNotKeepOverride() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example.base;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class AuditingAdapter {

    void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
    }

    public void audit(ExternalTask externalTask) {
        execute(externalTask, null);
    }
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.community.migration.example.base.AuditingAdapter;
import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter extends AuditingAdapter implements ExternalTaskHandler {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }

    public void execute(ExternalTask externalTask) {
        execute(externalTask, null);
    }
}
""",
"""
package org.camunda.community.migration.example;

import org.camunda.community.migration.example.base.AuditingAdapter;
import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter extends AuditingAdapter {

    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }

    public void execute(ExternalTask externalTask) {
        execute(externalTask, null);
    }
}
"""));
  }

  @Test
  void invocationOfPackagePrivateSuperclassCallbackFromOtherPackageDoesNotKeepCallback() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example.base;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public class AuditingAdapter {

    void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
    }

    public void audit(ExternalTask externalTask) {
        execute(externalTask, null);
    }
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.community.migration.example.base.AuditingAdapter;
import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter extends AuditingAdapter implements ExternalTaskHandler {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
""",
"""
package org.camunda.community.migration.example;

import org.camunda.community.migration.example.base.AuditingAdapter;

public class RetrievePaymentAdapter extends AuditingAdapter {
}
"""));
  }

  @Test
  void privateInterfaceMethodDoesNotRequireCallback() {
    rewriteRun(
        spec -> spec.recipe(new CleanupExternalWorkerRecipe()),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskService;

public interface Auditing {

    private void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
    }

    default void audit(ExternalTask externalTask) {
        execute(externalTask, null);
    }
}
"""),
        java(
"""
package org.camunda.community.migration.example;

import org.camunda.bpm.client.task.ExternalTask;
import org.camunda.bpm.client.task.ExternalTaskHandler;
import org.camunda.bpm.client.task.ExternalTaskService;

public class RetrievePaymentAdapter implements ExternalTaskHandler, Auditing {

    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        externalTaskService.complete(externalTask);
    }
}
""",
"""
package org.camunda.community.migration.example;

public class RetrievePaymentAdapter implements Auditing {
}
"""));
  }
}
