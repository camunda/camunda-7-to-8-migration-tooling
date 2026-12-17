import json
import unittest
from pathlib import Path
from typing import Any

import nightly_report as nr

FIXTURES = Path(__file__).parent / "fixtures"
REPO = "camunda/example"
BOT = {"login": nr.BOT_LOGIN}


def load(name: str) -> Any:
    return json.loads((FIXTURES / name).read_text(encoding="utf-8"))


def red_run(run_id: int = 49723320986, attempt: int = 1, conclusion: str = "failure") -> dict[str, Any]:
    run = load("nightly_run_49723320986.json")
    run.update(id=run_id, run_attempt=attempt, conclusion=conclusion)
    return run


def jobs(*specs: tuple[str, str, str]) -> list[dict[str, Any]]:
    """(name, conclusion, failed step name) -> job dicts."""
    return [
        {
            "name": name,
            "conclusion": conclusion,
            "html_url": f"https://example.test/job/{index}",
            "steps": [{"name": step, "conclusion": "failure"}] if step else [],
        }
        for index, (name, conclusion, step) in enumerate(specs)
    ]


class FakeGitHub:
    """Records `gh api` calls and serves canned issue and comment data."""

    def __init__(self, issues: list[dict[str, Any]] | None = None, comments: list[dict[str, Any]] | None = None,
                 label_exists: bool = True) -> None:
        self.issues = issues or []
        self.comments = comments or []
        self.label_exists = label_exists
        self.calls: list[tuple[str, str, dict[str, Any]]] = []

    def __call__(self, path: str, method: str = "GET", fields: dict[str, Any] | None = None,
                 paginate: bool = False) -> Any:
        self.calls.append((method, path, fields or {}))
        if path.startswith(f"repos/{REPO}/labels/"):
            if self.label_exists:
                return {"name": nr.LABEL}
            raise RuntimeError("404")
        if path.endswith("/labels"):
            return {}
        if "/comments" in path and method == "GET":
            return [self.comments]
        if path.startswith(f"repos/{REPO}/issues?"):
            return [self.issues]
        if path == f"repos/{REPO}/issues" and method == "POST":
            return {"html_url": "https://example.test/issues/1"}
        return {}

    def writes(self) -> list[tuple[str, str, dict[str, Any]]]:
        return [c for c in self.calls if c[0] != "GET"]


def open_issue(failed: list[str], run_id: int = 1) -> dict[str, Any]:
    body = "x\n" + nr.encode_marker(run_id, 1, failed)
    return {"number": 7, "user": BOT, "body": body}


class RenderTest(unittest.TestCase):
    def test_real_nightly_groups_matrix_cells_by_family(self) -> None:
        all_jobs = load("nightly_jobs_run_49723320986.json")["jobs"]
        title, body = nr.render_issue(red_run(), all_jobs, "@bojtospeter")

        self.assertEqual("Nightly CI red: 2026-12-16", title)
        self.assertIn("### Failed jobs (3)", body)
        self.assertIn("- `it-database-camunda-matrix`: 3 failed", body)
        self.assertEqual(3, body.count("failed step: Run runtime-core tests with"))
        self.assertIn("@bojtospeter", body)
        self.assertNotIn("e2e", body.split("<!--")[0].split("### Failed jobs")[1])
        self.assertLess(len(body), nr.MAX_BODY_CHARS)

    def test_marker_round_trips_and_cannot_close_the_html_comment(self) -> None:
        names = ["a --> <script>", "b & c"]
        marker = nr.encode_marker(5, 2, names)

        self.assertEqual(1, marker.count("-->"))
        self.assertEqual(sorted(names), nr.decode_marker(marker)["failed"])  # type: ignore[index]

    def test_untrusted_names_are_escaped(self) -> None:
        body = nr.render_job_list(jobs(("job `x` @team", "failure", "step @someone [link](http://x)")))

        self.assertNotIn("@someone", body.replace("\\@someone", ""))
        self.assertNotIn("`x`", body)

    def test_long_lists_are_capped_and_body_stays_under_github_limit(self) -> None:
        many = jobs(*[(f"fam{f} (cell{c})", "failure", "step") for f in range(200) for c in range(30)])
        _, body = nr.render_issue(red_run(), many)

        self.assertLessEqual(len(body), nr.MAX_BODY_CHARS)
        self.assertIn("more job families", body)
        self.assertIn("more cells", body)

    def test_oversized_body_is_truncated_but_keeps_its_marker(self) -> None:
        marker = nr.encode_marker(1, 1, ["a"])
        body = nr.truncate("y" * 70000 + "\n" + marker + "\n")

        self.assertLessEqual(len(body), nr.MAX_BODY_CHARS)
        self.assertIn(marker, body)

    def test_cancelled_run_is_labelled_and_listed(self) -> None:
        text = nr.render_summary(red_run(conclusion="cancelled"), jobs(("build", "cancelled", "")))

        self.assertIn("conclusion **cancelled**", text)
        self.assertIn("treated as red", text)
        self.assertIn("### Cancelled jobs (1)", text)

    def test_diff_reports_new_still_and_no_longer_failing(self) -> None:
        text = nr.render_diff(["a", "b"], ["b", "c"])

        self.assertIn("**New since last report (1)**", text)
        self.assertIn("**Still failing (1)**", text)
        self.assertIn("**No longer failing (1)**", text)

    def test_rerun_attempt_links_to_that_attempt(self) -> None:
        self.assertTrue(nr.run_link(red_run(attempt=2)).endswith("/attempts/2"))
        self.assertFalse(nr.run_link(red_run(attempt=1)).endswith("/attempts/1"))


class ValidateRunTest(unittest.TestCase):
    def test_only_completed_scheduled_ci_runs_on_the_default_branch_pass(self) -> None:
        run = red_run()
        self.assertIsNone(nr.validate_run(run, "main", "CI"))
        for key, value in (("event", "pull_request"), ("head_branch", "feature"), ("name", "Other"),
                           ("status", "in_progress")):
            with self.subTest(key=key):
                self.assertIsNotNone(nr.validate_run({**run, key: value}, "main", "CI"))


class ProcessTest(unittest.TestCase):
    def run_process(self, gh: FakeGitHub, run: dict[str, Any], job_list: list[dict[str, Any]],
                    dry_run: bool = False) -> str:
        return nr.process(REPO, run, job_list, "@bojtospeter", dry_run, gh=gh, out=lambda _t: None)

    def test_red_without_open_issue_creates_labelled_issue(self) -> None:
        gh = FakeGitHub()
        result = self.run_process(gh, red_run(), jobs(("build", "failure", "Compile")))

        self.assertTrue(result.startswith("opened"))
        method, path, fields = gh.writes()[0]
        self.assertEqual(("POST", f"repos/{REPO}/issues"), (method, path))
        self.assertEqual(nr.LABEL, fields["labels[]"])
        self.assertEqual("Nightly CI red: 2026-12-16", fields["title"])

    def test_missing_label_is_created_with_the_agreed_colour(self) -> None:
        gh = FakeGitHub(label_exists=False)
        self.run_process(gh, red_run(), jobs(("build", "failure", "")))

        label_posts = [c for c in gh.writes() if c[1].endswith("/labels")]
        self.assertEqual("D93F0B", label_posts[0][2]["color"])

    def test_red_with_open_issue_comments_with_diff(self) -> None:
        gh = FakeGitHub(issues=[open_issue(["old"])])
        result = self.run_process(gh, red_run(run_id=2), jobs(("new", "failure", "")))

        self.assertEqual("commented on #7", result)
        body = gh.writes()[-1][2]["body"]
        self.assertIn("New since last report (1)", body)
        self.assertIn("No longer failing (1)", body)

    def test_same_run_and_attempt_is_not_reported_twice(self) -> None:
        gh = FakeGitHub(issues=[open_issue(["a"], run_id=2)])
        result = self.run_process(gh, red_run(run_id=2), jobs(("a", "failure", "")))

        self.assertTrue(result.startswith("skipped"))
        self.assertEqual([], gh.writes())

    def test_forged_marker_from_another_user_is_ignored(self) -> None:
        forged = {"user": {"login": "someone"}, "body": nr.encode_marker(2, 1, ["a"])}
        gh = FakeGitHub(issues=[open_issue(["a"], run_id=1)], comments=[forged])
        result = self.run_process(gh, red_run(run_id=2), jobs(("a", "failure", "")))

        self.assertEqual("commented on #7", result)

    def test_pull_requests_with_the_label_are_not_treated_as_the_issue(self) -> None:
        gh = FakeGitHub(issues=[{"number": 3, "pull_request": {}, "user": BOT, "body": ""}])
        self.assertTrue(self.run_process(gh, red_run(), jobs(("a", "failure", ""))).startswith("opened"))

    def test_green_with_open_issue_comments_and_closes_as_completed(self) -> None:
        gh = FakeGitHub(issues=[open_issue(["a"])])
        result = self.run_process(gh, red_run(run_id=3, conclusion="success"), [])

        self.assertEqual("commented and closed #7", result)
        comment, close = gh.writes()
        self.assertIn("Green on 2026-12-16", comment[2]["body"])
        self.assertEqual(("PATCH", f"repos/{REPO}/issues/7"), (close[0], close[1]))
        self.assertEqual({"state": "closed", "state_reason": "completed"}, close[2])

    def test_green_rerun_of_a_reported_red_run_still_closes(self) -> None:
        gh = FakeGitHub(issues=[open_issue(["a"], run_id=3)])
        result = self.run_process(gh, red_run(run_id=3, attempt=2, conclusion="success"), [])

        self.assertEqual("commented and closed #7", result)

    def test_green_without_open_issue_does_nothing(self) -> None:
        gh = FakeGitHub()
        self.run_process(gh, red_run(conclusion="success"), [])
        self.assertEqual([], gh.writes())

    def test_dry_run_writes_nothing(self) -> None:
        for conclusion in ("failure", "success"):
            with self.subTest(conclusion=conclusion):
                gh = FakeGitHub(issues=[open_issue(["a"])])
                self.run_process(gh, red_run(conclusion=conclusion), jobs(("a", "failure", "")), dry_run=True)
                self.assertEqual([], gh.calls)

    def test_timed_out_and_cancelled_runs_are_red(self) -> None:
        for conclusion in ("timed_out", "cancelled"):
            with self.subTest(conclusion=conclusion):
                gh = FakeGitHub()
                self.assertTrue(
                    self.run_process(gh, red_run(conclusion=conclusion), jobs(("a", "timed_out", ""))).startswith("opened")
                )

    def test_other_conclusions_are_skipped(self) -> None:
        gh = FakeGitHub()
        self.assertTrue(self.run_process(gh, red_run(conclusion="skipped"), []).startswith("skipped"))
        self.assertEqual([], gh.writes())


if __name__ == "__main__":
    unittest.main()
