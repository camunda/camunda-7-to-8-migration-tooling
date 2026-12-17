#!/usr/bin/env python3
"""Open, update or close the `nightly-red` GitHub issue for a scheduled CI run.

Used by .github/workflows/nightly-report.yml. All inputs come from environment
variables; all GitHub access goes through `gh api` (REST only) with the
workflow's GITHUB_TOKEN. The rendering functions are pure so they can be tested
without network access (see test_nightly_report.py).

Environment:
  GH_REPO            owner/name of the repository
  GH_TOKEN           token used by `gh`
  RUN_ID             id of the completed CI run to report on
  DEFAULT_BRANCH     the repository's default branch
  DRY_RUN            "true" renders to stdout and writes nothing to GitHub
  MENTIONS           handles to mention when the issue is opened (optional)
  WORKFLOW_NAME      expected workflow name, default "CI"
"""

from __future__ import annotations

import json
import os
import re
import subprocess
import sys
from collections import OrderedDict
from typing import Any, Callable

LABEL = "nightly-red"
LABEL_COLOR = "D93F0B"
LABEL_DESCRIPTION = "The nightly CI run on the default branch is red"
BOT_LOGIN = "github-actions[bot]"

RED_RUN_CONCLUSIONS = {"failure", "timed_out", "cancelled"}
RED_JOB_CONCLUSIONS = {"failure", "timed_out"}
CANCELLED_JOB_CONCLUSION = "cancelled"

# GitHub rejects issue and comment bodies above 65536 characters.
MAX_BODY_CHARS = 60000
MAX_CELLS_PER_FAMILY = 12
MAX_FAMILIES = 40
# The hidden marker used for the night-over-night diff is capped too.
MAX_MARKER_NAMES = 150
# Closed nightly-red issues searched for already processed runs before opening a new one.
MAX_CLOSED_ISSUES = 10

MARKER_RE = re.compile(r"<!-- nightly-report (\{.*?\}) -->", re.DOTALL)


# --------------------------------------------------------------------------
# Pure helpers
# --------------------------------------------------------------------------


def job_family(name: str) -> str:
    """`it-database-camunda-matrix (oracle, 8.10.2, runtime-core)` -> `it-database-camunda-matrix`."""
    return name.split(" (", 1)[0].strip()


def job_cell(name: str) -> str:
    """The matrix cell of a job name, or an empty string for a plain job."""
    if " (" in name and name.endswith(")"):
        return name.split(" (", 1)[1][:-1]
    return ""


def failed_step(job: dict[str, Any]) -> str:
    for step in job.get("steps") or []:
        if step.get("conclusion") in RED_JOB_CONCLUSIONS:
            return str(step.get("name", ""))
    return ""


def escape_md(text: str) -> str:
    """Keep untrusted names from breaking Markdown or pinging people."""
    text = text.replace("\r", " ").replace("\n", " ")
    for char in ("\\", "`", "|", "<", ">", "@", "[", "]"):
        text = text.replace(char, "\\" + char)
    return text


def select_jobs(jobs: list[dict[str, Any]], conclusions: set[str]) -> list[dict[str, Any]]:
    return [j for j in jobs if j.get("conclusion") in conclusions]


def group_by_family(jobs: list[dict[str, Any]]) -> "OrderedDict[str, list[dict[str, Any]]]":
    groups: "OrderedDict[str, list[dict[str, Any]]]" = OrderedDict()
    for job in sorted(jobs, key=lambda j: str(j.get("name", ""))):
        groups.setdefault(job_family(str(job.get("name", ""))), []).append(job)
    return groups


def render_job_list(jobs: list[dict[str, Any]]) -> str:
    """One bullet per job family; matrix cells nested below, capped for size."""
    if not jobs:
        return "_none_\n"
    lines: list[str] = []
    groups = group_by_family(jobs)
    for family_count, (family, cells) in enumerate(groups.items()):
        if family_count >= MAX_FAMILIES:
            lines.append(f"- ... and {len(groups) - MAX_FAMILIES} more job families")
            break
        only_plain = len(cells) == 1 and not job_cell(str(cells[0].get("name", "")))
        if only_plain:
            lines.append(f"- {render_job(cells[0], with_name=True)}")
            continue
        lines.append(f"- `{escape_code(family)}`: {len(cells)} failed")
        for cell in cells[:MAX_CELLS_PER_FAMILY]:
            lines.append(f"  - {render_job(cell, with_name=False)}")
        if len(cells) > MAX_CELLS_PER_FAMILY:
            lines.append(f"  - ... and {len(cells) - MAX_CELLS_PER_FAMILY} more cells")
    return "\n".join(lines) + "\n"


def escape_code(text: str) -> str:
    return text.replace("`", "'").replace("\r", " ").replace("\n", " ")


def render_job(job: dict[str, Any], with_name: bool) -> str:
    name = str(job.get("name", ""))
    label = name if with_name else (job_cell(name) or name)
    url = job.get("html_url", "")
    step = failed_step(job)
    text = f"[`{escape_code(label)}`]({url})" if url else f"`{escape_code(label)}`"
    conclusion = job.get("conclusion", "")
    if conclusion and conclusion != "failure":
        text += f" ({conclusion})"
    if step:
        text += f", failed step: {escape_md(step)}"
    return text


def render_names(names: list[str]) -> str:
    """Compact list of job names (used for the night-over-night diff)."""
    fake = [{"name": n} for n in names]
    return render_job_list(fake).replace("failed\n", "\n")


def encode_marker(run_id: int, attempt: int, failed: list[str], result: str = "red") -> str:
    payload = json.dumps(
        {"run": run_id, "attempt": attempt, "result": result, "failed": sorted(failed)[:MAX_MARKER_NAMES]},
        separators=(",", ":"),
    )
    # Keep the payload from closing the HTML comment early.
    for char, escaped in (("-", "\\u002d"), ("<", "\\u003c"), (">", "\\u003e"), ("&", "\\u0026")):
        payload = payload.replace(char, escaped)
    return f"<!-- nightly-report {payload} -->"


def decode_marker(text: str) -> dict[str, Any] | None:
    match = MARKER_RE.search(text or "")
    if not match:
        return None
    try:
        data = json.loads(match.group(1))
    except ValueError:
        return None
    if not isinstance(data, dict) or not isinstance(data.get("failed"), list):
        return None
    return data


def run_date(run: dict[str, Any]) -> str:
    return str(run.get("run_started_at") or run.get("created_at") or "")[:10]


def run_link(run: dict[str, Any]) -> str:
    url = str(run.get("html_url", ""))
    attempt = int(run.get("run_attempt") or 1)
    return f"{url}/attempts/{attempt}" if attempt > 1 else url


def truncate(body: str) -> str:
    if len(body) <= MAX_BODY_CHARS:
        return body
    note = "\n\n_Output truncated; see the run for the full list._\n"
    marker_match = MARKER_RE.search(body)
    marker = ("\n" + marker_match.group(0) + "\n") if marker_match else ""
    return body[: MAX_BODY_CHARS - len(note) - len(marker)] + note + marker


def render_summary(run: dict[str, Any], jobs: list[dict[str, Any]]) -> str:
    conclusion = run.get("conclusion", "")
    failed = select_jobs(jobs, RED_JOB_CONCLUSIONS)
    cancelled = select_jobs(jobs, {CANCELLED_JOB_CONCLUSION})
    head = (
        f"Nightly run [{run.get('id')}]({run_link(run)}) on `{escape_code(str(run.get('head_branch', '')))}` "
        f"finished with conclusion **{conclusion}** on {run_date(run)} "
        f"(commit `{str(run.get('head_sha', ''))[:10]}`)."
    )
    parts = [head, ""]
    if conclusion == "cancelled":
        parts.append(
            "The run was cancelled before it produced a verdict. It is treated as red so "
            "that a night without a result does not go unnoticed."
        )
        parts.append("")
    parts.append(f"### Failed jobs ({len(failed)})")
    parts.append("")
    parts.append(render_job_list(failed))
    if cancelled and conclusion != "cancelled":
        parts.append(f"{len(cancelled)} job(s) were cancelled and are not listed above.")
        parts.append("")
    elif cancelled:
        parts.append(f"### Cancelled jobs ({len(cancelled)})")
        parts.append("")
        parts.append(render_job_list(cancelled))
    if not failed and not cancelled:
        parts.append(
            "No failed job was found in the latest attempt; open the run for details."
        )
        parts.append("")
    return "\n".join(parts)


def render_diff(previous: list[str] | None, current: list[str]) -> str:
    if previous is None:
        return ""
    prev, cur = set(previous), set(current)
    new = sorted(cur - prev)
    still = sorted(cur & prev)
    fixed = sorted(prev - cur)
    parts = ["### Compared with the previous report", ""]
    for title, names in (
        ("New since last report", new),
        ("Still failing", still),
        ("No longer failing", fixed),
    ):
        parts.append(f"**{title} ({len(names)})**")
        parts.append("")
        parts.append(render_names(names) if names else "_none_\n")
    return "\n".join(parts)


def failed_names(jobs: list[dict[str, Any]]) -> list[str]:
    return sorted(str(j.get("name", "")) for j in select_jobs(jobs, RED_JOB_CONCLUSIONS))


def render_issue(
    run: dict[str, Any], jobs: list[dict[str, Any]], mentions: str = ""
) -> tuple[str, str]:
    title = f"Nightly CI red: {run_date(run)}"
    parts = [render_summary(run, jobs)]
    parts.append(
        "This issue is opened by `.github/workflows/nightly-report.yml` when the scheduled "
        "`CI` run is red. Later red nights are added as comments; the issue is closed "
        "automatically by the first green night."
    )
    parts.append("")
    if mentions:
        parts.append(mentions)
        parts.append("")
    parts.append(encode_marker(int(run["id"]), int(run.get("run_attempt") or 1), failed_names(jobs)))
    return title, truncate("\n".join(parts) + "\n")


def render_red_comment(
    run: dict[str, Any], jobs: list[dict[str, Any]], previous: list[str] | None
) -> str:
    current = failed_names(jobs)
    parts = [f"## Red again: {run_date(run)}", "", render_summary(run, jobs)]
    diff = render_diff(previous, current)
    if diff:
        parts.append(diff)
    parts.append(encode_marker(int(run["id"]), int(run.get("run_attempt") or 1), current))
    return truncate("\n".join(parts) + "\n")


def render_green_comment(run: dict[str, Any]) -> str:
    return (
        f"Green on {run_date(run)}: run [{run.get('id')}]({run_link(run)}) finished with "
        f"conclusion **success**. Closing.\n\n"
        + encode_marker(int(run["id"]), int(run.get("run_attempt") or 1), [], "green")
        + "\n"
    )


# --------------------------------------------------------------------------
# GitHub access
# --------------------------------------------------------------------------

Gh = Callable[..., Any]


def gh_api(path: str, method: str = "GET", fields: dict[str, Any] | None = None, paginate: bool = False) -> Any:
    cmd = ["gh", "api", "-X", method, path]
    if paginate:
        cmd += ["--paginate", "--slurp"]
    for key, value in (fields or {}).items():
        if isinstance(value, bool):
            cmd += ["-F", f"{key}={'true' if value else 'false'}"]
        else:
            cmd += ["-f", f"{key}={value}"]
    result = subprocess.run(cmd, capture_output=True, text=True, check=False)
    if result.returncode != 0:
        raise RuntimeError(f"gh api {method} {path} failed: {result.stderr.strip() or result.stdout.strip()}")
    if not result.stdout.strip():
        return None
    data = json.loads(result.stdout)
    if paginate:
        return data  # list of pages
    return data


def flatten_pages(pages: Any, key: str | None = None) -> list[Any]:
    out: list[Any] = []
    for page in pages or []:
        items = page.get(key, []) if key and isinstance(page, dict) else page
        out.extend(items)
    return out


def fetch_jobs(repo: str, run_id: int, gh: Gh = gh_api) -> list[dict[str, Any]]:
    pages = gh(f"repos/{repo}/actions/runs/{run_id}/jobs?per_page=100&filter=latest", paginate=True)
    return flatten_pages(pages, "jobs")


def ensure_label(repo: str, gh: Gh = gh_api) -> None:
    try:
        gh(f"repos/{repo}/labels/{LABEL}")
    except RuntimeError:
        try:
            gh(
                f"repos/{repo}/labels",
                method="POST",
                fields={"name": LABEL, "color": LABEL_COLOR, "description": LABEL_DESCRIPTION},
            )
        except RuntimeError as err:
            if "already_exists" not in str(err):
                raise


def find_open_issue(repo: str, gh: Gh = gh_api) -> dict[str, Any] | None:
    pages = gh(
        f"repos/{repo}/issues?labels={LABEL}&state=open&sort=created&direction=asc&per_page=100",
        paginate=True,
    )
    for issue in flatten_pages(pages):
        if "pull_request" not in issue:
            return issue
    return None


def bot_comments(repo: str, number: int, gh: Gh = gh_api) -> list[dict[str, Any]]:
    pages = gh(f"repos/{repo}/issues/{number}/comments?per_page=100", paginate=True)
    return [c for c in flatten_pages(pages) if (c.get("user") or {}).get("login") == BOT_LOGIN]


def previous_failed(issue: dict[str, Any], comments: list[dict[str, Any]]) -> list[str] | None:
    """Failed job names of the most recent report (comment, else the issue body)."""
    for source in [c.get("body") for c in reversed(comments)] + [
        issue.get("body") if (issue.get("user") or {}).get("login") == BOT_LOGIN else None
    ]:
        data = decode_marker(source or "")
        if data is not None:
            return [str(n) for n in data["failed"]]
    return None


def recorded_markers(issue: dict[str, Any], comments: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Markers written by this workflow on an issue (bot-authored body and comments only)."""
    bodies = [c.get("body") or "" for c in comments]
    if (issue.get("user") or {}).get("login") == BOT_LOGIN:
        bodies.append(issue.get("body") or "")
    markers = [decode_marker(b) for b in bodies]
    return [m for m in markers if m is not None and isinstance(m.get("run"), int)]


def newest_recorded(markers: list[dict[str, Any]]) -> tuple[int, int] | None:
    """Newest (run id, attempt) among the markers. Run ids grow with time."""
    keys = [(m["run"], int(m.get("attempt") or 1)) for m in markers]
    return max(keys) if keys else None


def find_recent_closed_issues(repo: str, gh: Gh = gh_api) -> list[dict[str, Any]]:
    """The most recently updated closed `nightly-red` issues (bounded), without pull requests."""
    issues = gh(
        f"repos/{repo}/issues?labels={LABEL}&state=closed&sort=updated&direction=desc&per_page={MAX_CLOSED_ISSUES}"
    )
    # Not paginated on purpose: only the most recent few issues matter for replay protection.
    return [i for i in (issues or []) if "pull_request" not in i][:MAX_CLOSED_ISSUES]


def validate_run(run: dict[str, Any], default_branch: str, workflow_name: str) -> str | None:
    """Return a reason to skip, or None when the run is a finished nightly."""
    if run.get("name") != workflow_name:
        return f"workflow is {run.get('name')!r}, not {workflow_name!r}"
    if run.get("event") != "schedule":
        return f"event is {run.get('event')!r}, not 'schedule'"
    if run.get("head_branch") != default_branch:
        return f"branch is {run.get('head_branch')!r}, not {default_branch!r}"
    if run.get("status") != "completed":
        return f"run status is {run.get('status')!r}, not 'completed'"
    return None


def process(
    repo: str,
    run: dict[str, Any],
    jobs: list[dict[str, Any]],
    mentions: str,
    dry_run: bool,
    gh: Gh = gh_api,
    out: Callable[[str], None] = print,
) -> str:
    """Apply the report for one run. Returns a short description of the action taken."""
    run_id = int(run["id"])
    attempt = int(run.get("run_attempt") or 1)
    conclusion = run.get("conclusion")

    key = (run_id, attempt)

    if conclusion in RED_RUN_CONCLUSIONS:
        if dry_run:
            title, body = render_issue(run, jobs, mentions)
            out(f"DRY RUN: would open or update the `{LABEL}` issue.\n\n# {title}\n\n{body}")
            return "dry-run red"
        ensure_label(repo, gh)
        issue = find_open_issue(repo, gh)
        if issue is None:
            # A replay of a run that was already processed must not open another issue, even
            # when a later green night has closed the issue that reported it.
            for closed in find_recent_closed_issues(repo, gh):
                closed_comments = bot_comments(repo, int(closed["number"]), gh)
                newest = newest_recorded(recorded_markers(closed, closed_comments))
                if newest is not None and key <= newest:
                    return (
                        f"skipped: run {run_id} attempt {attempt} is not newer than {newest[0]} "
                        f"attempt {newest[1]} already reported on closed #{closed['number']}"
                    )
            title, body = render_issue(run, jobs, mentions)
            created = gh(
                f"repos/{repo}/issues",
                method="POST",
                fields={"title": title, "body": body, "labels[]": LABEL},
            )
            return f"opened {created.get('html_url')}"
        comments = bot_comments(repo, int(issue["number"]), gh)
        newest = newest_recorded(recorded_markers(issue, comments))
        if newest is not None and key <= newest:
            return (
                f"skipped: run {run_id} attempt {attempt} is not newer than the newest report "
                f"({newest[0]} attempt {newest[1]}) on #{issue['number']}"
            )
        body = render_red_comment(run, jobs, previous_failed(issue, comments))
        gh(f"repos/{repo}/issues/{issue['number']}/comments", method="POST", fields={"body": body})
        return f"commented on #{issue['number']}"

    if conclusion == "success":
        if dry_run:
            out(f"DRY RUN: would comment and close the open `{LABEL}` issue, if any.\n\n{render_green_comment(run)}")
            return "dry-run green"
        issue = find_open_issue(repo, gh)
        if issue is None:
            return "skipped: green and no open nightly-red issue"
        comments = bot_comments(repo, int(issue["number"]), gh)
        markers = recorded_markers(issue, comments)
        newest = newest_recorded(markers)
        if newest is not None and key < newest:
            return (
                f"skipped: green run {run_id} attempt {attempt} is older than the newest report "
                f"({newest[0]} attempt {newest[1]}) on #{issue['number']}"
            )
        # The marker only suppresses a duplicate comment; a failed close is always retried.
        green_comment_exists = any(
            m.get("result") == "green" and (m["run"], int(m.get("attempt") or 1)) == key for m in markers
        )
        if not green_comment_exists:
            gh(
                f"repos/{repo}/issues/{issue['number']}/comments",
                method="POST",
                fields={"body": render_green_comment(run)},
            )
        gh(
            f"repos/{repo}/issues/{issue['number']}",
            method="PATCH",
            fields={"state": "closed", "state_reason": "completed"},
        )
        if green_comment_exists:
            return f"closed #{issue['number']} (green comment already posted)"
        return f"commented and closed #{issue['number']}"

    return f"skipped: conclusion {conclusion!r} is neither red nor green"


def main() -> int:
    repo = os.environ["GH_REPO"]
    run_id_text = os.environ.get("RUN_ID", "")
    if not run_id_text.isdigit():
        print(f"RUN_ID must be numeric, got {run_id_text!r}", file=sys.stderr)
        return 2
    default_branch = os.environ["DEFAULT_BRANCH"]
    workflow_name = os.environ.get("WORKFLOW_NAME", "CI")
    dry_run = os.environ.get("DRY_RUN", "false").lower() == "true"
    mentions = os.environ.get("MENTIONS", "").strip()

    run = gh_api(f"repos/{repo}/actions/runs/{run_id_text}")
    reason = validate_run(run, default_branch, workflow_name)
    if reason:
        print(f"Skipping: {reason}")
        return 0
    jobs = fetch_jobs(repo, int(run_id_text))
    print(process(repo, run, jobs, mentions, dry_run))
    return 0


def render_local(run_file: str, jobs_file: str) -> int:
    """Print the issue body for saved API responses (local testing, no network).

    jobs_file may hold the output of `gh api --paginate --slurp .../jobs` or a
    single page of the jobs API.
    """
    with open(run_file, encoding="utf-8") as handle:
        run = json.load(handle)
    with open(jobs_file, encoding="utf-8") as handle:
        data = json.load(handle)
    jobs = flatten_pages(data, "jobs") if isinstance(data, list) else data["jobs"]
    title, body = render_issue(run, jobs, os.environ.get("MENTIONS", "").strip())
    print(f"# {title}\n\n{body}")
    return 0


if __name__ == "__main__":
    if len(sys.argv) == 4 and sys.argv[1] == "render":
        sys.exit(render_local(sys.argv[2], sys.argv[3]))
    sys.exit(main())
