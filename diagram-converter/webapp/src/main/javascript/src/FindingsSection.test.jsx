/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import FindingsSection from "./FindingsSection";
import { FINDINGS_TABLE_HEADER } from "./findings";

vi.mock("@camunda/design-system", () => ({
  Input: (props) => <input {...props} />,
  Table: ({ children, ...props }) => <table {...props}>{children}</table>,
  TableBody: ({ children, ...props }) => <tbody {...props}>{children}</tbody>,
  TableCell: ({ children, ...props }) => <td {...props}>{children}</td>,
  TableHead: ({ children, ...props }) => <th {...props}>{children}</th>,
  TableHeader: ({ children, ...props }) => <thead {...props}>{children}</thead>,
  TableRow: ({ children, ...props }) => <tr {...props}>{children}</tr>,
}));

afterEach(cleanup);

function row(id, severity, overrides = {}) {
  return {
    id,
    elementType: "bpmn:ServiceTask",
    elementId: `element_${id}`,
    elementName: `Element ${id}`,
    severity,
    message: `Message ${id}`,
    link: null,
    ...overrides,
  };
}

function severityCellsInOrder() {
  return within(screen.getByRole("table"))
    .getAllByRole("row")
    .slice(1) // skip header row
    .map((tableRow) => within(tableRow).getAllByRole("cell")[3].textContent);
}

describe("FindingsSection empty state", () => {
  it("shows an empty-findings message and no table when there are no rows", () => {
    render(<FindingsSection header={FINDINGS_TABLE_HEADER} rows={[]} />);

    expect(screen.getByText("No findings for this file.")).toBeTruthy();
    expect(screen.queryByRole("table")).toBeNull();
    expect(screen.queryByRole("group", { name: "Filter findings by severity" })).toBeNull();
  });
});

describe("FindingsSection focus", () => {
  it("allows focusing the first matching finding to scroll it into view across severity groups", () => {
    const originalScrollIntoView = HTMLElement.prototype.scrollIntoView;
    const scrollIntoView = vi.fn();
    const focus = vi.spyOn(HTMLElement.prototype, "focus");
    HTMLElement.prototype.scrollIntoView = scrollIntoView;
    const rows = [
      row(1, "WARNING", { elementId: "task_1" }),
      row(2, "INFO", { elementId: "task_1" }),
    ];
    const renderSection = (focusRequest) => (
      <FindingsSection
        header={FINDINGS_TABLE_HEADER}
        rows={rows}
        onSelectElement={() => {}}
        selectedElementId="task_1"
        focusRequest={focusRequest}
      />
    );

    try {
      const view = render(renderSection(0));
      expect(focus).not.toHaveBeenCalled();

      view.rerender(renderSection(1));

      const selectedRows = screen
        .getAllByRole("button", { name: "task_1" })
        .map((button) => button.closest("tr"));
      const firstFindingLink = screen.getAllByRole("button", {
        name: "task_1",
      })[0];

      expect(scrollIntoView).toHaveBeenCalledTimes(4);
      expect(scrollIntoView.mock.contexts).toEqual([...selectedRows, ...selectedRows]);
      expect(focus).toHaveBeenCalledTimes(1);
      expect(focus.mock.contexts[0]).toBe(firstFindingLink);
      expect(focus.mock.calls[0]).toEqual([]);
    } finally {
      focus.mockRestore();
      if (originalScrollIntoView) {
        HTMLElement.prototype.scrollIntoView = originalScrollIntoView;
      } else {
        delete HTMLElement.prototype.scrollIntoView;
      }
    }
  });

  it("does not replay a consumed focus request when reopening the findings section", () => {
    const focus = vi.spyOn(HTMLElement.prototype, "focus");
    const rows = [
      row(1, "WARNING", { elementId: "task_1" }),
      row(2, "INFO", { elementId: "task_2" }),
    ];
    const renderSection = (selectedElementId, focusRequest) => (
      <FindingsSection
        header={FINDINGS_TABLE_HEADER}
        rows={rows}
        onSelectElement={() => {}}
        selectedElementId={selectedElementId}
        focusRequest={focusRequest}
      />
    );

    try {
      const firstPreview = render(renderSection("task_1", 0));
      firstPreview.rerender(renderSection("task_1", 1));
      expect(focus).toHaveBeenCalledTimes(1);
      firstPreview.unmount();

      const reopenedPreview = render(renderSection("task_2", 1));
      expect(focus).toHaveBeenCalledTimes(1);

      reopenedPreview.rerender(renderSection("task_2", 2));
      expect(focus).toHaveBeenCalledTimes(2);
    } finally {
      focus.mockRestore();
    }
  });
});

describe("FindingsSection informational-only state", () => {
  it("keeps the severity filter available when only one severity is present", () => {
    render(
      <FindingsSection
        header={FINDINGS_TABLE_HEADER}
        rows={[row(1, "INFO"), row(2, "INFO")]}
      />
    );

    const filterGroup = screen.getByRole("group", {
      name: "Filter findings by severity",
    });
    const severityFilter = within(filterGroup).getByRole("button", {
      name: /No action needed INFO \(2\)/,
    });
    expect(severityFilter.getAttribute("aria-pressed")).toBe("true");
    expect(severityCellsInOrder()).toEqual([
      "No action needed (INFO)",
      "No action needed (INFO)",
    ]);

    fireEvent.click(severityFilter);

    expect(screen.getByText("No findings match the current filters.")).toBeTruthy();
    expect(screen.getByText(/Showing 0 of 2 findings/)).toBeTruthy();
  });
});

describe("FindingsSection labels and legend", () => {
  it("shows a planned target version when the analyzer provides one", () => {
    render(
      <FindingsSection
        header={FINDINGS_TABLE_HEADER}
        rows={[row(1, "WARNING", { plannedTargetVersion: "8.11.0" })]}
      />
    );

    expect(screen.getByText("8.11.0")).toBeTruthy();
  });

  it("translates every raw severity code to a plain-language label in the table", () => {
    render(
      <FindingsSection
        header={FINDINGS_TABLE_HEADER}
        rows={[row(1, "WARNING"), row(2, "TASK"), row(3, "REVIEW"), row(4, "INFO")]}
      />
    );

    expect(severityCellsInOrder()).toEqual([
      "No direct mapping (WARNING)",
      "Manual action required (TASK)",
      "Verify after conversion (REVIEW)",
      "No action needed (INFO)",
    ]);
  });

  it("keeps unknown severity codes in the table, filter and legend", () => {
    render(
      <FindingsSection
        header={FINDINGS_TABLE_HEADER}
        rows={[row(1, "FUTURE"), row(2, "INFO")]}
      />
    );

    expect(severityCellsInOrder()).toEqual([
      "No action needed (INFO)",
      "FUTURE (FUTURE)",
    ]);
    expect(screen.getByRole("button", { name: /FUTURE FUTURE \(1\)/ })).toBeTruthy();

    fireEvent.click(screen.getByText("What do these severities mean?"));

    expect(screen.getAllByRole("term").map((term) => term.textContent)).toContain("FUTURE FUTURE");
  });

  it("normalizes missing severity values for display and filtering", () => {
    render(
      <FindingsSection
        header={FINDINGS_TABLE_HEADER}
        rows={[row(1, null), row(2, undefined), row(3, "INFO")]}
      />
    );

    expect(severityCellsInOrder()).toEqual([
      "No action needed (INFO)",
      "Unknown (Unknown)",
      "Unknown (Unknown)",
    ]);

    const unknownChip = screen.getByRole("button", { name: /Unknown Unknown \(2\)/ });
    fireEvent.click(unknownChip);

    expect(severityCellsInOrder()).toEqual(["No action needed (INFO)"]);
  });

  it("only lists severities present in the current result set in the legend", () => {
    render(
      <FindingsSection header={FINDINGS_TABLE_HEADER} rows={[row(1, "TASK"), row(2, "INFO")]} />
    );

    fireEvent.click(screen.getByText("What do these severities mean?"));

    expect(screen.getByText("Manual changes are required to make this element work in Camunda 8.")).toBeTruthy();
    expect(screen.getByText("This was converted automatically and needs no follow-up.")).toBeTruthy();
    expect(screen.queryByText("A Camunda 7 concept can't be directly mapped to a Camunda 8 equivalent. Review the Camunda 8 roadmap or explore a workaround.")).toBeNull();
    expect(screen.queryByText("The conversion changed an expression or attribute. Verify that the intended behavior is unchanged.")).toBeNull();
  });
});

describe("FindingsSection sorting", () => {
  it("sorts rows by severity so the most urgent findings appear first regardless of input order", () => {
    render(
      <FindingsSection
        header={FINDINGS_TABLE_HEADER}
        rows={[row(1, "INFO"), row(2, "REVIEW"), row(3, "WARNING"), row(4, "TASK")]}
      />
    );

    expect(severityCellsInOrder()).toEqual([
      "No direct mapping (WARNING)",
      "Manual action required (TASK)",
      "Verify after conversion (REVIEW)",
      "No action needed (INFO)",
    ]);
  });

  it("sorts by other columns and exposes the active direction accessibly", () => {
    render(
      <FindingsSection
        header={FINDINGS_TABLE_HEADER}
        rows={[
          row(1, "INFO", { elementName: "Zebra" }),
          row(2, "WARNING", { elementName: "Alpha" }),
        ]}
      />
    );

    fireEvent.click(screen.getByRole("button", { name: "Sort by Element name" }));

    const table = screen.getByRole("table");
    expect(
      within(table)
        .getAllByRole("row")
        .slice(1)
        .map((tableRow) => within(tableRow).getAllByRole("cell")[2].textContent)
    ).toEqual(["Alpha", "Zebra"]);
    expect(
      screen.getByRole("button", { name: "Sort by Element name" }).closest("th").getAttribute("aria-sort")
    ).toBe("ascending");

    fireEvent.click(screen.getByRole("button", { name: "Sort by Severity" }));
    expect(severityCellsInOrder()).toEqual([
      "No direct mapping (WARNING)",
      "No action needed (INFO)",
    ]);
  });

  it("reverses the severity order when the active severity sort is toggled", () => {
    render(
      <FindingsSection
        header={FINDINGS_TABLE_HEADER}
        rows={[row(1, "WARNING"), row(2, "INFO"), row(3, "TASK")]}
      />
    );

    fireEvent.click(screen.getByRole("button", { name: "Sort by Severity" }));

    expect(severityCellsInOrder()).toEqual([
      "No action needed (INFO)",
      "Manual action required (TASK)",
      "No direct mapping (WARNING)",
    ]);
  });
});

describe("FindingsSection filtering (mixed-severity state)", () => {
  it("shows severity chips with counts and hides a severity's rows when its chip is toggled off", () => {
    render(
      <FindingsSection
        header={FINDINGS_TABLE_HEADER}
        rows={[row(1, "WARNING"), row(2, "WARNING"), row(3, "INFO")]}
      />
    );

    const warningChip = screen.getByRole("button", { name: /No direct mapping WARNING \(2\)/ });
    const infoChip = screen.getByRole("button", { name: /No action needed INFO \(1\)/ });
    expect(warningChip.getAttribute("aria-pressed")).toBe("true");
    expect(infoChip.getAttribute("aria-pressed")).toBe("true");

    fireEvent.click(infoChip);

    expect(infoChip.getAttribute("aria-pressed")).toBe("false");
    expect(severityCellsInOrder()).toEqual([
      "No direct mapping (WARNING)",
      "No direct mapping (WARNING)",
    ]);
    expect(screen.getByText(/Showing 2 of 3 findings/)).toBeTruthy();
  });

  it("combines search and severity filters and clears both without changing the result set", () => {
    render(
      <FindingsSection
        header={FINDINGS_TABLE_HEADER}
        rows={[
          row(1, "WARNING", { elementName: "Order", message: "Review order task" }),
          row(2, "INFO", { elementName: "Order", message: "Converted order" }),
          row(3, "WARNING", { elementName: "Invoice", message: "Review invoice task" }),
        ]}
      />
    );

    const search = screen.getByRole("searchbox", { name: "Search findings" });
    fireEvent.change(search, { target: { value: "ORDER" } });
    fireEvent.click(
      screen.getByRole("button", { name: /No direct mapping WARNING \(2\)/ })
    );

    expect(severityCellsInOrder()).toHaveLength(1);
    expect(screen.getByText(/Showing 1 of 3 findings/)).toBeTruthy();
    expect(screen.getByText(/Search "ORDER"/)).toBeTruthy();
    expect(screen.getByText(/Excluded severities: No direct mapping \(WARNING\)/)).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Clear filters" }));

    expect(search.value).toBe("");
    expect(screen.getByText(/Showing 3 of 3 findings/)).toBeTruthy();
    expect(screen.queryByText(/Active filters:/)).toBeNull();
    expect(severityCellsInOrder()).toHaveLength(3);
  });

  it("keeps the selected finding visible when search and severity filters exclude it", () => {
    render(
      <FindingsSection
        header={FINDINGS_TABLE_HEADER}
        rows={[
          row(1, "INFO", { elementId: "task_1" }),
          row(2, "WARNING", { elementId: "task_2" }),
        ]}
        onSelectElement={() => {}}
        selectedElementId="task_1"
      />
    );

    fireEvent.change(screen.getByRole("searchbox", { name: "Search findings" }), {
      target: { value: "no matching finding" },
    });
    fireEvent.click(screen.getByRole("button", { name: /No action needed INFO \(1\)/ }));

    const selectedRow = screen.getByRole("button", { name: "task_1" }).closest("tr");
    expect(selectedRow.getAttribute("aria-selected")).toBe("true");
    expect(screen.queryByRole("button", { name: "task_2" })).toBeNull();
    expect(
      screen.getByText("Selected element findings remain visible while filters are active.")
    ).toBeTruthy();
    expect(screen.getByText(/Showing 1 of 2 findings/)).toBeTruthy();
  });

  it("resets filters when a new result set is loaded", () => {
    const firstRows = [row(1, "WARNING"), row(2, "INFO")];
    const nextRows = [row(3, "WARNING"), row(4, "INFO")];
    const view = render(<FindingsSection header={FINDINGS_TABLE_HEADER} rows={firstRows} />);

    fireEvent.click(screen.getByRole("button", { name: /No action needed INFO \(1\)/ }));
    expect(severityCellsInOrder()).toHaveLength(1);

    view.rerender(<FindingsSection header={FINDINGS_TABLE_HEADER} rows={nextRows} />);

    expect(severityCellsInOrder()).toHaveLength(2);
    expect(screen.getByText(/Showing 2 of 2 findings/)).toBeTruthy();
  });

  it("shows an empty state and clear action when filters match no findings", () => {
    render(
      <FindingsSection
        header={FINDINGS_TABLE_HEADER}
        rows={[row(1, "WARNING"), row(2, "INFO")]}
      />
    );

    fireEvent.click(screen.getByRole("button", { name: /No direct mapping WARNING \(1\)/ }));
    fireEvent.click(screen.getByRole("button", { name: /No action needed INFO \(1\)/ }));

    expect(screen.getByText("No findings match the current filters.")).toBeTruthy();
    expect(screen.queryByRole("table")).toBeNull();
    expect(screen.getByText(/Showing 0 of 2 findings/)).toBeTruthy();
    expect(screen.getByRole("button", { name: "Clear filters" })).toBeTruthy();
  });

  it("searches findings by severity regardless of the user's locale", () => {
    const severities = [
      ["WARNING", "No direct mapping"],
      ["TASK", "Manual action required"],
      ["REVIEW", "Verify after conversion"],
      ["INFO", "No action needed"],
    ];
    const originalToLocaleLowerCase = String.prototype.toLocaleLowerCase;
    const localeSpy = vi
      .spyOn(String.prototype, "toLocaleLowerCase")
      .mockImplementation(function (locales) {
        return originalToLocaleLowerCase.call(this, locales ?? "tr");
      });

    try {
      render(
        <FindingsSection
          header={FINDINGS_TABLE_HEADER}
          rows={severities.map(([severity], index) =>
            row(index, severity, { elementType: "bpmn:StartEvent" })
          )}
        />
      );

      const search = screen.getByRole("searchbox", { name: "Search findings" });
      for (const [severity, label] of severities) {
        for (const query of [label.toLowerCase(), severity.toLowerCase()]) {
          fireEvent.change(search, { target: { value: query } });
          expect(severityCellsInOrder()).toEqual([`${label} (${severity})`]);
        }
      }
    } finally {
      localeSpy.mockRestore();
    }
  });

  it("searches finding fields case-insensitively and reports no matching results", () => {
    render(
      <FindingsSection
        header={FINDINGS_TABLE_HEADER}
        rows={[row(1, "WARNING", { message: "Review the service task" })]}
      />
    );

    const search = screen.getByRole("searchbox", { name: "Search findings" });
    fireEvent.change(search, { target: { value: "SERVICE TASK" } });

    expect(severityCellsInOrder()).toHaveLength(1);
    fireEvent.change(search, { target: { value: "not present" } });

    expect(screen.getByText("No findings match the current filters.")).toBeTruthy();
    expect(screen.getByText(/Showing 0 of 1 finding/)).toBeTruthy();
  });
});

describe("FindingsSection large result sets", () => {
  it("renders every finding and keeps filtering actionable for a long list", () => {
    const rows = Array.from({ length: 40 }, (_, i) =>
      row(i, i % 4 === 0 ? "WARNING" : i % 4 === 1 ? "TASK" : i % 4 === 2 ? "REVIEW" : "INFO")
    );

    render(<FindingsSection header={FINDINGS_TABLE_HEADER} rows={rows} />);

    expect(severityCellsInOrder()).toHaveLength(40);

    fireEvent.click(screen.getByRole("button", { name: /No action needed INFO \(10\)/ }));

    expect(severityCellsInOrder()).toHaveLength(30);
    expect(screen.getByText(/Showing 30 of 40 findings/)).toBeTruthy();
  });
});
