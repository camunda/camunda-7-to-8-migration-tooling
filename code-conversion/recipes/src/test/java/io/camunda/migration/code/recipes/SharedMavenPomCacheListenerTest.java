/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.code.recipes;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.maven.MavenExecutionContextView;
import org.openrewrite.maven.cache.MavenPomCache;
import org.openrewrite.maven.tree.GroupArtifactVersion;
import org.openrewrite.maven.tree.MavenRepository;
import org.openrewrite.test.RewriteTest;

class SharedMavenPomCacheListenerTest {

  @Test
  void negativeCacheEntriesDoNotPoisonOtherExecutionContexts() throws Exception {
    assertThat(RewriteTest.defaultExecutionContextCustomizers)
        .containsKey(SharedMavenPomCacheListener.class);
    URI repositoryUri = URI.create("https://repo.example.test/maven");
    GroupArtifactVersion groupArtifactVersion =
        new GroupArtifactVersion("org.example", "artifact", "1.0");
    var gav = groupArtifactVersion.asResolved();
    MavenRepository repository =
        new MavenRepository(
            "temporary", "http://repo.example.test/maven", null, null, false, null, null, null, null);

    MavenPomCache failedContextCache = newExecutionContextPomCache();
    failedContextCache.putMavenMetadata(repositoryUri, groupArtifactVersion, null);
    failedContextCache.putPom(gav, null);
    failedContextCache.putPomBytes(gav, null);
    failedContextCache.putNormalizedRepository(repository, null);
    assertThat(failedContextCache.getMavenMetadata(repositoryUri, groupArtifactVersion)).isEmpty();
    assertThat(failedContextCache.getPom(gav)).isEmpty();
    assertThat(failedContextCache.getPomBytes(gav)).isEmpty();
    assertThat(failedContextCache.getNormalizedRepository(repository)).isEmpty();

    MavenPomCache recoveredContextCache = newExecutionContextPomCache();
    assertThat(recoveredContextCache.getMavenMetadata(repositoryUri, groupArtifactVersion)).isNull();
    assertThat(recoveredContextCache.getPom(gav)).isNull();
    assertThat(recoveredContextCache.getPomBytes(gav)).isNull();
    assertThat(recoveredContextCache.getNormalizedRepository(repository)).isNull();

    MavenRepository normalized = repository.withUri("https://repo.example.test/maven");
    recoveredContextCache.putNormalizedRepository(repository, normalized);

    assertThat(newExecutionContextPomCache().getNormalizedRepository(repository))
        .contains(normalized);
  }

  private static MavenPomCache newExecutionContextPomCache() {
    var context = new InMemoryExecutionContext();
    RewriteTest.defaultExecutionContextCustomizers
        .get(SharedMavenPomCacheListener.class)
        .accept(context);
    return MavenExecutionContextView.view(context).getPomCache();
  }
}
