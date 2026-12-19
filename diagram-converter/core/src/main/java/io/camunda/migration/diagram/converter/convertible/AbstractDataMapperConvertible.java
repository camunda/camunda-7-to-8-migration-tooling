/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.convertible;

import java.util.LinkedHashSet;
import java.util.Set;

public abstract class AbstractDataMapperConvertible extends AbstractExecutionListenerConvertible {
  private Set<ZeebeIoMapping> zeebeIoMappings;
  private Set<ZeebeTaskHeader> zeebeTaskHeaders;

  public Set<ZeebeIoMapping> getZeebeIoMappings() {
    return zeebeIoMappings;
  }

  public void setZeebeIoMappings(Set<ZeebeIoMapping> zeebeIoMappings) {
    this.zeebeIoMappings = zeebeIoMappings;
  }

  public Set<ZeebeTaskHeader> getZeebeTaskHeaders() {
    return zeebeTaskHeaders;
  }

  public void setZeebeTaskHeaders(Set<ZeebeTaskHeader> zeebeTaskHeaders) {
    this.zeebeTaskHeaders = zeebeTaskHeaders;
  }

  public void addZeebeIoMapping(MappingDirection direction, String source, String target) {
    ZeebeIoMapping mapping = new ZeebeIoMapping();
    mapping.setDirection(direction);
    mapping.setSource(source);
    mapping.setTarget(target);
    if (zeebeIoMappings == null) {
      zeebeIoMappings = new LinkedHashSet<>();
    }
    zeebeIoMappings.add(mapping);
  }

  public void addZeebeTaskHeader(String key, String value) {
    ZeebeTaskHeader header = new ZeebeTaskHeader();
    header.setKey(key);
    header.setValue(value);
    if (zeebeTaskHeaders == null) {
      zeebeTaskHeaders = new LinkedHashSet<>();
    }
    zeebeTaskHeaders.add(header);
  }

  public enum MappingDirection {
    INPUT("Input"),
    OUTPUT("Output");

    private final String name;

    MappingDirection(String name) {
      this.name = name;
    }

    public String getName() {
      return name;
    }
  }

  public static class ZeebeIoMapping {
    private MappingDirection direction;
    private String source;
    private String target;

    public MappingDirection getDirection() {
      return direction;
    }

    public void setDirection(MappingDirection direction) {
      this.direction = direction;
    }

    public String getSource() {
      return source;
    }

    public void setSource(String source) {
      this.source = source;
    }

    public String getTarget() {
      return target;
    }

    public void setTarget(String target) {
      this.target = target;
    }
  }

  public static class ZeebeTaskHeader {
    private String key;
    private String value;

    public String getKey() {
      return key;
    }

    public void setKey(String key) {
      this.key = key;
    }

    public String getValue() {
      return value;
    }

    public void setValue(String value) {
      this.value = value;
    }
  }
}
