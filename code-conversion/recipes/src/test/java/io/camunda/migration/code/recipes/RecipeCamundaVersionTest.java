/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.code.recipes;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Guards against hardcoded Camunda 8 versions in the recipe descriptors (#515).
 *
 * <p>The descriptors are Maven-filtered, so every Camunda 8 dependency version must be the {@code
 * ${version.camunda-8}} placeholder in source. A literal version silently drifts from the version
 * the project is built against and makes migrated projects depend on the wrong release.
 */
class RecipeCamundaVersionTest {

  private static final Path SOURCE_DIR = Path.of("src/main/resources/META-INF/rewrite");
  private static final String PLACEHOLDER = "${version.camunda-8}";
  private static final String CAMUNDA_GROUP = "io.camunda";

  @Test
  void sourceDescriptorsTakeCamundaVersionFromThePom() throws IOException {
    int checked = 0;
    for (Path descriptor : sourceDescriptors()) {
      for (Map<?, ?> dependency : camundaDependencies(Files.readString(descriptor))) {
        for (String key : List.of("version", "newVersion")) {
          if (!dependency.containsKey(key)) {
            continue;
          }
          assertThat(String.valueOf(dependency.get(key)))
              .as(
                  "%s of io.camunda dependency %s in %s must not be hardcoded",
                  key, dependency, descriptor.getFileName())
              .isEqualTo(PLACEHOLDER);
          checked++;
        }
      }
    }
    assertThat(checked).as("descriptors must declare Camunda 8 dependency versions").isPositive();
  }

  @Test
  void inlineCommentsDoNotHideOrBreakCamundaDependencies() {
    String yaml =
        """
        recipeList:
          - org.openrewrite.java.dependencies.ChangeDependency:
              oldGroupId: io.camunda
              newGroupId: io.camunda # target group
              newVersion: 8.8.0-alpha4.1
          - org.openrewrite.java.dependencies.AddDependency:
              groupId: "io.camunda"
              version: ${version.camunda-8} # resolved from the POM
          - org.openrewrite.java.dependencies.AddDependency:
              groupId: org.springframework.boot # not Camunda
              version: "4.x"
        """;

    assertThat(camundaDependencies(yaml))
        .extracting(
            dependency ->
                dependency.containsKey("newVersion")
                    ? dependency.get("newVersion")
                    : dependency.get("version"))
        .containsExactly("8.8.0-alpha4.1", PLACEHOLDER);
  }

  @Test
  void packagedDescriptorsResolveTheCamundaVersion() throws IOException {
    for (Path descriptor : sourceDescriptors()) {
      String resource = "/META-INF/rewrite/" + descriptor.getFileName();
      try (InputStream in = RecipeCamundaVersionTest.class.getResourceAsStream(resource)) {
        assertThat(in).as("recipe descriptor %s must be on the classpath", resource).isNotNull();
        assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8))
            .as("%s must be filtered with the Camunda 8 version", resource)
            .doesNotContain(PLACEHOLDER);
      }
    }
  }

  private static List<Path> sourceDescriptors() throws IOException {
    try (Stream<Path> files = Files.list(SOURCE_DIR)) {
      List<Path> descriptors =
          files.filter(file -> file.toString().endsWith(".yml")).sorted().toList();
      assertThat(descriptors).as("recipe descriptors in %s", SOURCE_DIR).isNotEmpty();
      return descriptors;
    }
  }

  /**
   * Parses every YAML document the way OpenRewrite does and returns each mapping whose {@code
   * groupId} or {@code newGroupId} is {@code io.camunda}, at any nesting depth.
   */
  private static List<Map<?, ?>> camundaDependencies(String yaml) {
    List<Map<?, ?>> dependencies = new ArrayList<>();
    new Yaml().loadAll(yaml).forEach(document -> collect(document, dependencies));
    return dependencies;
  }

  private static void collect(Object node, List<Map<?, ?>> dependencies) {
    if (node instanceof Map<?, ?> map) {
      if (CAMUNDA_GROUP.equals(map.get("groupId")) || CAMUNDA_GROUP.equals(map.get("newGroupId"))) {
        dependencies.add(map);
      }
      map.values().forEach(value -> collect(value, dependencies));
    } else if (node instanceof Iterable<?> list) {
      list.forEach(value -> collect(value, dependencies));
    }
  }
}
