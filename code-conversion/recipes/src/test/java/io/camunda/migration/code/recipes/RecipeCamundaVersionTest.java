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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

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
  private static final Pattern LIST_ITEM = Pattern.compile("^(\\s*)- (.*)$");
  private static final Pattern PROPERTY = Pattern.compile("^\\s*([\\w-]+):\\s*(.*?)\\s*$");

  @Test
  void sourceDescriptorsTakeCamundaVersionFromThePom() throws IOException {
    int checked = 0;
    for (Path descriptor : sourceDescriptors()) {
      for (Map<String, String> properties : listItems(Files.readAllLines(descriptor))) {
        if (!"io.camunda".equals(properties.get("groupId"))
            && !"io.camunda".equals(properties.get("newGroupId"))) {
          continue;
        }
        for (String key : List.of("version", "newVersion")) {
          String value = properties.get(key);
          if (value == null) {
            continue;
          }
          assertThat(value)
              .as(
                  "%s of io.camunda dependency %s in %s must not be hardcoded",
                  key, properties, descriptor.getFileName())
              .isEqualTo(PLACEHOLDER);
          checked++;
        }
      }
    }
    assertThat(checked).as("descriptors must declare Camunda 8 dependency versions").isPositive();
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

  /** Collects the properties of every YAML list item, e.g. one entry of a {@code recipeList}. */
  private static List<Map<String, String>> listItems(List<String> lines) {
    List<Map<String, String>> items = new ArrayList<>();
    Map<String, String> current = null;
    int itemIndent = -1;
    for (String line : lines) {
      if (line.isBlank() || line.strip().startsWith("#")) {
        continue;
      }
      Matcher item = LIST_ITEM.matcher(line);
      if (item.matches()) {
        current = new HashMap<>();
        items.add(current);
        itemIndent = item.group(1).length();
        continue;
      }
      if (current == null || indentOf(line) <= itemIndent) {
        current = null;
        continue;
      }
      Matcher property = PROPERTY.matcher(line);
      if (property.matches()) {
        current.put(property.group(1), unquote(property.group(2)));
      }
    }
    return items;
  }

  private static int indentOf(String line) {
    int indent = 0;
    while (indent < line.length() && line.charAt(indent) == ' ') {
      indent++;
    }
    return indent;
  }

  private static String unquote(String value) {
    if (value.length() >= 2
        && (value.startsWith("\"") && value.endsWith("\"")
            || value.startsWith("'") && value.endsWith("'"))) {
      return value.substring(1, value.length() - 1);
    }
    return value;
  }
}
