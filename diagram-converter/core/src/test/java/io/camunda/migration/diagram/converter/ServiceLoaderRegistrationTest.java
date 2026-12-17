/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.migration.diagram.converter.conversion.Conversion;
import io.camunda.migration.diagram.converter.visitor.DomElementVisitor;
import java.io.IOException;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class ServiceLoaderRegistrationTest {
  @Test
  void registersEveryConcreteVisitorImplementation() throws Exception {
    assertAllImplementationsAreRegistered(DomElementVisitor.class);
  }

  @Test
  void registersEveryConcreteConversionImplementation() throws Exception {
    assertAllImplementationsAreRegistered(Conversion.class);
  }

  private static <T> void assertAllImplementationsAreRegistered(Class<T> serviceType)
      throws Exception {
    Path classesRoot =
        Path.of(serviceType.getProtectionDomain().getCodeSource().getLocation().toURI());
    Path packageRoot = classesRoot.resolve(serviceType.getPackageName().replace('.', '/'));
    Set<String> implementations = findImplementations(serviceType, classesRoot, packageRoot);
    Set<String> registrations =
        ServiceLoader.load(serviceType).stream()
            .map(provider -> provider.type().getName())
            .collect(Collectors.toSet());

    assertThat(registrations).containsExactlyInAnyOrderElementsOf(implementations);
  }

  private static <T> Set<String> findImplementations(
      Class<T> serviceType, Path classesRoot, Path packageRoot) throws IOException {
    try (var classFiles = Files.walk(packageRoot)) {
      return classFiles
          .filter(Files::isRegularFile)
          .filter(path -> path.toString().endsWith(".class"))
          .map(path -> className(classesRoot, path))
          .filter(name -> isImplementation(serviceType, name))
          .collect(Collectors.toSet());
    }
  }

  private static String className(Path classesRoot, Path classFile) {
    String relativeName = classesRoot.relativize(classFile).toString();
    return relativeName
        .replace(classesRoot.getFileSystem().getSeparator(), ".")
        .replaceAll("\\.class$", "");
  }

  private static <T> boolean isImplementation(Class<T> serviceType, String fullName) {
    try {
      Class<?> candidate = Class.forName(fullName, false, serviceType.getClassLoader());
      return serviceType.isAssignableFrom(candidate)
          && !candidate.isInterface()
          && !Modifier.isAbstract(candidate.getModifiers());
    } catch (ClassNotFoundException exception) {
      throw new AssertionError(
          "Could not load class discovered on test classpath: " + fullName, exception);
    }
  }
}
