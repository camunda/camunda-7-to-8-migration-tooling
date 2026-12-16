/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
import { Alert } from "@camunda/design-system";

function shortVisitorName(visitorName) {
  if (!visitorName) return "Unknown visitor";
  const segments = String(visitorName).split(".");
  return segments[segments.length - 1];
}

function uniqueMessages(details) {
  return [
    ...new Set(
      details.map((detail) => detail?.message || "No error message provided.")
    ),
  ];
}

export default function AnalysisErrors({ errors }) {
  if (!Array.isArray(errors) || errors.length === 0) return null;

  const count = errors.length;
  return (
    <section className="analysis-errors" aria-label="Analysis errors">
      <Alert
        variant="warning"
        title={`Analysis incomplete: ${count} error${count === 1 ? "" : "s"} occurred`}
        description="The converter failed while analyzing the elements listed below, so the findings for them may be incomplete. Review these elements manually."
      />
      <ul className="analysis-errors-list">
        {errors.map((group, index) => {
          const details = Array.isArray(group?.details) ? group.details : [];
          const stacktrace = details.find((detail) => detail?.stacktrace)
            ?.stacktrace;
          return (
            <li key={index} className="analysis-error">
              <span className="analysis-error-element">
                {group?.elementTree || group?.bpmnElement || "Unknown element"}
              </span>
              <ul className="analysis-error-messages">
                {uniqueMessages(details).map((message) => (
                  <li key={message}>{message}</li>
                ))}
              </ul>
              <details className="analysis-error-details">
                <summary tabIndex={0}>Technical details</summary>
                <p>
                  Visitor:{" "}
                  <code title={group?.visitorName}>
                    {shortVisitorName(group?.visitorName)}
                  </code>
                </p>
                {stacktrace && (
                  <pre className="analysis-error-stacktrace">{stacktrace}</pre>
                )}
              </details>
            </li>
          );
        })}
      </ul>
    </section>
  );
}
