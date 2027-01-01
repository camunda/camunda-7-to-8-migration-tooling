/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.code.recipes;

import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;
import org.openrewrite.maven.MavenExecutionContextView;
import org.openrewrite.maven.cache.InMemoryMavenPomCache;
import org.openrewrite.maven.cache.MavenPomCache;
import org.openrewrite.test.RewriteTest;

/**
 * Shares one Maven POM cache across every {@link RewriteTest} in the test JVM.
 *
 * <p>{@code rewrite-test} creates a new execution context, and with it a new empty POM cache, for
 * each {@code rewriteRun}. Every {@code pomXml}/{@code buildGradle} test would otherwise download
 * the full Camunda and Spring Boot dependency trees again, which made the recipes suite exceed the
 * CI timeout (#4444). Registered through {@code META-INF/services}.
 */
public class SharedMavenPomCacheListener implements LauncherSessionListener {

  private static final MavenPomCache SHARED_POM_CACHE = new InMemoryMavenPomCache();

  @Override
  public void launcherSessionOpened(LauncherSession session) {
    RewriteTest.defaultExecutionContextCustomizers.putIfAbsent(
        SharedMavenPomCacheListener.class,
        ctx ->
            MavenExecutionContextView.view(ctx)
                .setPomCache(
                    new PerContextMavenPomCache(
                        new InMemoryMavenPomCache(), SHARED_POM_CACHE)));
  }
}
