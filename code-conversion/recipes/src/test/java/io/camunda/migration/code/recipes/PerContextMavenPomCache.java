/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.code.recipes;

import java.net.URI;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.openrewrite.maven.MavenDownloadingException;
import org.openrewrite.maven.cache.MavenPomCache;
import org.openrewrite.maven.tree.GroupArtifactVersion;
import org.openrewrite.maven.tree.MavenMetadata;
import org.openrewrite.maven.tree.MavenRepository;
import org.openrewrite.maven.tree.Pom;
import org.openrewrite.maven.tree.ResolvedGroupArtifactVersion;
import org.openrewrite.maven.tree.ResolvedPom;

final class PerContextMavenPomCache implements MavenPomCache {

  private final MavenPomCache localCache;
  private final MavenPomCache sharedCache;

  PerContextMavenPomCache(MavenPomCache localCache, MavenPomCache sharedCache) {
    this.localCache = localCache;
    this.sharedCache = sharedCache;
  }

  @Override
  public @Nullable ResolvedPom getResolvedDependencyPom(ResolvedGroupArtifactVersion dependency) {
    return firstNonNull(
        localCache.getResolvedDependencyPom(dependency),
        sharedCache.getResolvedDependencyPom(dependency));
  }

  @Override
  public void putResolvedDependencyPom(
      ResolvedGroupArtifactVersion dependency, ResolvedPom resolved) {
    localCache.putResolvedDependencyPom(dependency, resolved);
    sharedCache.putResolvedDependencyPom(dependency, resolved);
  }

  @Override
  public @Nullable Optional<MavenMetadata> getMavenMetadata(URI repo, GroupArtifactVersion gav) {
    return firstNonNull(
        localCache.getMavenMetadata(repo, gav), sharedCache.getMavenMetadata(repo, gav));
  }

  @Override
  public void putMavenMetadata(
      URI repo, GroupArtifactVersion gav, @Nullable MavenMetadata metadata) {
    localCache.putMavenMetadata(repo, gav, metadata);
    if (metadata != null) {
      sharedCache.putMavenMetadata(repo, gav, metadata);
    }
  }

  @Override
  public @Nullable Optional<Pom> getPom(ResolvedGroupArtifactVersion gav)
      throws MavenDownloadingException {
    return firstNonNull(localCache.getPom(gav), sharedCache.getPom(gav));
  }

  @Override
  public void putPom(ResolvedGroupArtifactVersion gav, @Nullable Pom pom) {
    localCache.putPom(gav, pom);
    if (pom != null) {
      sharedCache.putPom(gav, pom);
    }
  }

  @Override
  public @Nullable Optional<byte[]> getPomBytes(ResolvedGroupArtifactVersion gav)
      throws MavenDownloadingException {
    return firstNonNull(localCache.getPomBytes(gav), sharedCache.getPomBytes(gav));
  }

  @Override
  public void putPomBytes(ResolvedGroupArtifactVersion gav, byte @Nullable [] bytes) {
    localCache.putPomBytes(gav, bytes);
    if (bytes != null) {
      sharedCache.putPomBytes(gav, bytes);
    }
  }

  @Override
  public @Nullable Optional<MavenRepository> getNormalizedRepository(MavenRepository repository) {
    return firstNonNull(
        localCache.getNormalizedRepository(repository),
        sharedCache.getNormalizedRepository(repository));
  }

  @Override
  public void putNormalizedRepository(MavenRepository repository, MavenRepository normalized) {
    localCache.putNormalizedRepository(repository, normalized);
    if (normalized != null) {
      sharedCache.putNormalizedRepository(repository, normalized);
    }
  }

  private static <T> T firstNonNull(T localValue, T sharedValue) {
    return localValue != null ? localValue : sharedValue;
  }
}
