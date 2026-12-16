/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.camunda.migration.diagram.converter.exception.VisitorException;
import io.camunda.migration.diagram.converter.expression.ExpressionUsage;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.ref.WeakReference;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;

public class DiagramCheckResult {
  private List<ElementCheckResult> results = new ArrayList<>();
  private List<VisitorErrorGroup> errors = new ArrayList<>();
  private final List<ExpressionUsage> expressions = new ArrayList<>();
  private final Set<ExpressionUsage> expressionUsages = new HashSet<>();
  private final Map<ExpressionUsageKey, List<Integer>> expressionIndexesByKey = new HashMap<>();
  private String filename;
  private String converterVersion;

  /**
   * Index of {@link #results} by element id, so lookups stay O(1) for large models (see issue
   * #3695). Entries appended through {@link #getResults()} are indexed incrementally on the next
   * lookup; any other mutation of the results list (or replacing it through {@link
   * #setResults(List)}) invalidates the index and triggers a full rebuild on the next lookup. So
   * does changing the id of an entry that has been indexed: see {@link
   * ElementCheckResult#setElementId(String)}.
   */
  private transient Map<String, ElementCheckResult> resultsById;

  private transient List<ElementCheckResult> indexedList;
  private transient int indexedCount;
  private transient boolean indexDirty;
  private transient int indexBuilds;

  /** Whether the current lookup index is the one from the given build. */
  private boolean isIndexedIn(int build) {
    return indexedList == results && indexBuilds == build;
  }

  /** How often the lookup index was built from scratch, for tests. */
  int indexBuilds() {
    return indexBuilds;
  }

  public String getConverterVersion() {
    return converterVersion;
  }

  public void setConverterVersion(String converterVersion) {
    this.converterVersion = converterVersion;
  }

  /**
   * Errors raised while visiting the diagram, grouped by the BPMN element, its element tree, and
   * the visitor.
   */
  public List<VisitorErrorGroup> getErrors() {
    return errors;
  }

  public void setErrors(List<VisitorErrorGroup> errors) {
    this.errors = new ArrayList<>(errors);
  }

  /** Expressions found while visiting the diagram, in visiting order. */
  @JsonIgnore
  public List<ExpressionUsage> getExpressions() {
    return Collections.unmodifiableList(expressions);
  }

  void addExpression(ExpressionUsage usage) {
    if (expressionUsages.add(usage)) {
      expressionIndexesByKey
          .computeIfAbsent(
              new ExpressionUsageKey(usage.elementId(), usage.transformation().juelExpression()),
              ignored -> new ArrayList<>())
          .add(expressions.size());
      expressions.add(usage);
    }
  }

  void markExpressionManualTranslation(String elementId, String expression) {
    List<Integer> indexes =
        expressionIndexesByKey.get(new ExpressionUsageKey(elementId, expression));
    if (indexes == null) {
      return;
    }
    for (int i : indexes) {
      ExpressionUsage usage = expressions.get(i);
      if (usage.camunda8Expression() != null) {
        expressionUsages.remove(usage);
        ExpressionUsage manualUsage = new ExpressionUsage(elementId, usage.transformation(), null);
        expressions.set(i, manualUsage);
        expressionUsages.add(manualUsage);
        return;
      }
    }
  }

  private record ExpressionUsageKey(String elementId, String expression) {}

  void addVisitorError(VisitorException visitorException) {
    String bpmnElement = visitorException.getBpmnElement();
    String elementTree = visitorException.getElementTree();
    String visitorName = visitorException.getVisitorName();
    VisitorErrorGroup errorGroup =
        errors.stream()
            .filter(group -> group.matches(bpmnElement, elementTree, visitorName))
            .findFirst()
            .orElseGet(() -> {
              VisitorErrorGroup group =
                  new VisitorErrorGroup(bpmnElement, elementTree, visitorName);
              errors.add(group);
              return group;
            });

    Throwable cause = visitorException.getCause();
    StringWriter stacktrace = new StringWriter();
    try (PrintWriter writer = new PrintWriter(stacktrace)) {
      cause.printStackTrace(writer);
    }
    errorGroup.getDetails().add(new VisitorErrorDetail(cause.getMessage(), stacktrace.toString()));
  }

  /**
   * Returns the mutable list of results. Callers may freely add, replace, or remove entries; any
   * mutation invalidates the lookup index, which is rebuilt lazily on the next {@link
   * #getResult(String)}.
   */
  public List<ElementCheckResult> getResults() {
    return new MutationTrackingList(results);
  }

  /**
   * Replaces the results with a copy of the given list. The copy is owned by this instance, so
   * later mutations of the supplied list cannot bypass the tracking view returned by {@link
   * #getResults()} and leave the lookup index stale.
   */
  public void setResults(List<ElementCheckResult> results) {
    this.results = new ArrayList<>(results);
    indexedList = null;
  }

  /**
   * Returns the first result with the given element id, or {@code null} if there is none.
   *
   * <p>Entries appended through {@link #getResults()} are indexed incrementally; any other mutation
   * of the results list (or replacing it through {@link #setResults(List)}) triggers a full
   * re-index on the next lookup.
   */
  public ElementCheckResult getResult(String elementId) {
    if (elementId == null) {
      return null;
    }
    if (indexedList != results || indexDirty || indexedCount > results.size()) {
      resultsById = new HashMap<>();
      indexBuilds++;
      indexedList = results;
      indexedCount = 0;
      indexDirty = false;
    }
    for (; indexedCount < results.size(); indexedCount++) {
      ElementCheckResult result = results.get(indexedCount);
      result.indexedBy(this);
      if (result.getElementId() != null) {
        resultsById.putIfAbsent(result.getElementId(), result);
      }
    }
    return resultsById.get(elementId);
  }

  /**
   * Live view of the results list that keeps the lookup index of {@link #getResult(String)}
   * consistent: appends are picked up incrementally, while removals, in-place replacements, and
   * {@code clear()} mark the index dirty so it is rebuilt on the next lookup.
   */
  private class MutationTrackingList extends AbstractList<ElementCheckResult> {

    private final List<ElementCheckResult> delegate;

    private MutationTrackingList(List<ElementCheckResult> delegate) {
      this.delegate = delegate;
    }

    @Override
    public ElementCheckResult get(int index) {
      return delegate.get(index);
    }

    @Override
    public int size() {
      return delegate.size();
    }

    @Override
    public ElementCheckResult set(int index, ElementCheckResult element) {
      indexDirty = true;
      return delegate.set(index, element);
    }

    @Override
    public void add(int index, ElementCheckResult element) {
      if (index != delegate.size()) {
        // an insertion anywhere but the tail shifts existing entries, so the incremental index
        // can no longer catch up from indexedCount
        indexDirty = true;
      }
      delegate.add(index, element);
    }

    @Override
    public ElementCheckResult remove(int index) {
      indexDirty = true;
      return delegate.remove(index);
    }

    @Override
    public void clear() {
      indexDirty = true;
      delegate.clear();
    }
  }

  public String getFilename() {
    return filename;
  }

  public void setFilename(String filename) {
    this.filename = filename;
  }

  @Override
  public String toString() {
    return "DiagramCheckResult{"
        + "results="
        + results
        + ", errors="
        + errors
        + ", filename='"
        + filename
        + '\''
        + '}';
  }

  public enum Severity {
    WARNING,
    TASK,
    REVIEW,
    INFO,
  }

  public static class ElementCheckResult {
    /**
     * The check results whose lookup index contains this result, each with the index build it was
     * added in, so an id change invalidates exactly those indexes. A registration from an earlier
     * build is obsolete: the result was removed or the list replaced, and results still present
     * register again on every build. Check results are held weakly, so a result doesn't keep them
     * alive. Nearly every result belongs to one check result, so the map is only created for a
     * second one. Results get their id before they are added, so during a conversion no index is
     * invalidated this way.
     */
    private transient WeakReference<DiagramCheckResult> indexedBy;

    private transient int indexedInBuild;

    private transient WeakHashMap<DiagramCheckResult, Integer> alsoIndexedBy;

    private void indexedBy(DiagramCheckResult checkResult) {
      DiagramCheckResult first = indexedBy == null ? null : indexedBy.get();
      if (first == null || first == checkResult || !first.isIndexedIn(indexedInBuild)) {
        indexedBy = new WeakReference<>(checkResult);
        indexedInBuild = checkResult.indexBuilds;
      } else {
        if (alsoIndexedBy == null) {
          alsoIndexedBy = new WeakHashMap<>();
        }
        alsoIndexedBy.put(checkResult, checkResult.indexBuilds);
      }
    }

    private List<ElementCheckMessage> messages = new ArrayList<>();
    private List<String> references = new ArrayList<>();
    private List<String> referencedBy = new ArrayList<>();
    private String elementId;
    private String elementName;
    private String elementType;

    public List<ElementCheckMessage> getMessages() {
      return messages;
    }

    public void setMessages(List<ElementCheckMessage> messages) {
      this.messages = messages;
    }

    public String getElementId() {
      return elementId;
    }

    public void setElementId(String elementId) {
      this.elementId = elementId;
      DiagramCheckResult first = indexedBy == null ? null : indexedBy.get();
      if (first != null && first.isIndexedIn(indexedInBuild)) {
        first.indexDirty = true;
      }
      if (alsoIndexedBy != null) {
        alsoIndexedBy
            .entrySet()
            .removeIf(registration -> !registration.getKey().isIndexedIn(registration.getValue()));
        alsoIndexedBy.keySet().forEach(checkResult -> checkResult.indexDirty = true);
      }
    }

    public String getElementName() {
      return elementName;
    }

    public void setElementName(String elementName) {
      this.elementName = elementName;
    }

    public String getElementType() {
      return elementType;
    }

    public void setElementType(String elementType) {
      this.elementType = elementType;
    }

    public List<String> getReferences() {
      return references;
    }

    public void setReferences(List<String> references) {
      this.references = references;
    }

    public List<String> getReferencedBy() {
      return referencedBy;
    }

    public void setReferencedBy(List<String> referencedBy) {
      this.referencedBy = referencedBy;
    }

    @Override
    public String toString() {
      return "ElementCheckResult{"
          + "messages="
          + messages
          + ", references="
          + references
          + ", referencedBy="
          + referencedBy
          + ", elementId='"
          + elementId
          + '\''
          + ", elementName='"
          + elementName
          + '\''
          + ", elementType='"
          + elementType
          + '\''
          + '}';
    }
  }

  public static class ElementCheckMessage {
    private Severity severity;
    private String message;
    private String link;
    private String id;
    private String plannedTargetVersion;

    public Severity getSeverity() {
      return severity;
    }

    public void setSeverity(Severity severity) {
      this.severity = severity;
    }

    public String getMessage() {
      return message;
    }

    public void setMessage(String message) {
      this.message = message;
    }

    public String getLink() {
      return link;
    }

    public void setLink(String link) {
      this.link = link;
    }

    public String getId() {
      return id;
    }

    public void setId(String id) {
      this.id = id;
    }

    /** Returns the first supported target version for the feature, or {@code null} when unknown. */
    public String getPlannedTargetVersion() {
      return plannedTargetVersion;
    }

    public void setPlannedTargetVersion(String plannedTargetVersion) {
      this.plannedTargetVersion = plannedTargetVersion;
    }

    @Override
    public String toString() {
      return "ElementCheckMessage{"
          + "severity="
          + severity
          + ", message='"
          + message
          + '\''
          + ", link='"
          + link
          + '\''
          + ", id='"
          + id
          + '\''
          + ", plannedTargetVersion='"
          + plannedTargetVersion
          + '\''
          + '}';
    }
  }

  /** Errors grouped by the BPMN element, element tree, and visitor that reported them. */
  public static class VisitorErrorGroup {
    private String bpmnElement;
    private String elementTree;
    private String visitorName;
    private List<VisitorErrorDetail> details = new ArrayList<>();

    public VisitorErrorGroup() {}

    private VisitorErrorGroup(String bpmnElement, String elementTree, String visitorName) {
      this.bpmnElement = bpmnElement;
      this.elementTree = elementTree;
      this.visitorName = visitorName;
    }

    private boolean matches(String bpmnElement, String elementTree, String visitorName) {
      return Objects.equals(this.bpmnElement, bpmnElement)
          && Objects.equals(this.elementTree, elementTree)
          && Objects.equals(this.visitorName, visitorName);
    }

    public String getBpmnElement() {
      return bpmnElement;
    }

    public void setBpmnElement(String bpmnElement) {
      this.bpmnElement = bpmnElement;
    }

    public String getElementTree() {
      return elementTree;
    }

    public void setElementTree(String elementTree) {
      this.elementTree = elementTree;
    }

    public String getVisitorName() {
      return visitorName;
    }

    public void setVisitorName(String visitorName) {
      this.visitorName = visitorName;
    }

    public List<VisitorErrorDetail> getDetails() {
      return details;
    }

    public void setDetails(List<VisitorErrorDetail> details) {
      this.details = new ArrayList<>(details);
    }
  }

  /** Atomic message and stack trace for one visitor failure. */
  public static class VisitorErrorDetail {
    private String message;
    private String stacktrace;

    public VisitorErrorDetail() {}

    private VisitorErrorDetail(String message, String stacktrace) {
      this.message = message;
      this.stacktrace = stacktrace;
    }

    public String getMessage() {
      return message;
    }

    public void setMessage(String message) {
      this.message = message;
    }

    public String getStacktrace() {
      return stacktrace;
    }

    public void setStacktrace(String stacktrace) {
      this.stacktrace = stacktrace;
    }
  }
}
