#!/usr/bin/env python3
"""Tests that no job of ci.yml can be red while `CI Summary Gate` is green. Needs `node`."""
import json
import re
import subprocess
import textwrap
import unittest
from pathlib import Path

CI = Path(__file__).resolve().parents[1] / "workflows" / "ci.yml"
CI_LABEL = CI.with_name("ci-label.yml")

# Jobs that run no tests: the gate itself, and the job that retries runs after infrastructure errors.
NOT_GATED = {"ci-summary", "rerun-failed-jobs"}
# The API calls of the gate that only feed the timing metrics.
METRICS_CALLS = ("listWorkflowRuns", "getWorkflowRun", "listJobsForWorkflowRun")
# Jobs that run for every event, so the gate always expects them to succeed.
ALWAYS_RUN = {"read-versions", "detect-changes", "dependency-check"}

# Runs the gate's github-script body with the GitHub API stubbed, and prints its failure and warnings.
HARNESS = """
const summary = new Proxy({}, { get: (_, name) => name === 'write' ? async () => {} : () => summary });
let failure, warnings, apiError;
const core = {
  summary,
  setFailed: (message) => { failure = message; },
  warning: (message) => { warnings.push(message); },
};
const api = (name, response) => async () => {
  if (name === apiError) throw new Error('502 Bad Gateway');
  return response;
};
const github = {
  paginate: api('listJobsForWorkflowRun', []),
  rest: { actions: {
    listWorkflowRuns: api('listWorkflowRuns', { data: { workflow_runs: [] } }),
    getWorkflowRun: api('getWorkflowRun', { data: {} }),
    listJobsForWorkflowRun: {},
  } },
};
const context = { repo: {}, runId: 1 };
const AsyncFunction = (async () => {}).constructor;
const { script, scenarios } = JSON.parse(require('fs').readFileSync(0, 'utf8'));
(async () => {
  const results = [];
  for (const { needs, env, brokenCall } of scenarios) {
    failure = null;
    warnings = [];
    apiError = brokenCall;
    process.env = env;
    const body = script.replace('${{ toJSON(needs) }}', () => JSON.stringify(needs));
    try {
      await new AsyncFunction('core', 'github', 'context', body)(core, github, context);
    } catch (error) {
      if (!brokenCall) throw error;
      // actions/github-script fails the step on an unhandled error.
      failure = `unhandled error: ${error.message}`;
    }
    results.push({ failure, warnings });
  }
  console.log(JSON.stringify(results));
})();
"""


class CiGateTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        workflow = CI.read_text(encoding="utf-8")
        jobs_block = workflow.split("\njobs:\n", 1)[1]
        cls.jobs = set(re.findall(r"^  ([\w-]+):\s*$", jobs_block, re.M))
        gate = re.search(r"^  ci-summary:\n(.*?)(?=^  [\w-]+:\s*$)", jobs_block, re.M | re.S).group(1)
        needs = re.search(r"^    needs:\n((?:      - [\w-]+\n)+)", gate, re.M).group(1)
        cls.needs = re.findall(r"- ([\w-]+)", needs)
        cls.expect = re.findall(r"^      (EXPECT_\w+):", gate, re.M)
        # The script is the block of lines indented below .
        script = re.search(r"^          script: \|\n((?:(?: {12}.*)?\n)+)", gate, re.M).group(1)
        cls.script = textwrap.dedent(script)

    def run_gate(self, scenarios):
        """scenarios: (results by job, value of every EXPECT_* flag[, API call that throws])"""
        payload = {
            "script": self.script,
            "scenarios": [
                {
                    "needs": {job: {"result": result, "outputs": {}} for job, result in results.items()},
                    "env": {name: expected for name in self.expect},
                    "brokenCall": broken_call[0] if broken_call else None,
                }
                for results, expected, *broken_call in scenarios
            ],
        }
        output = subprocess.run(
            ["node", "-e", HARNESS], input=json.dumps(payload), capture_output=True, text=True, check=True
        )
        return json.loads(output.stdout)

    def gate_fails(self, scenarios):
        return [outcome["failure"] is not None for outcome in self.run_gate(scenarios)]

    def test_gate_needs_every_job(self):
        self.assertEqual(set(), self.jobs - NOT_GATED - set(self.needs), "add these jobs to ci-summary")

    def test_label_runs_are_recognizable_by_the_merge_gate(self):
        # ci-label-gate.yml on the default branch mirrors the runs with this title as a required status.
        self.assertIn(
            '\nrun-name: "CI label escalation: ${{ github.event.label.name }}"\n',
            CI_LABEL.read_text(encoding="utf-8"),
        )

    def test_all_success_passes(self):
        everything = {job: "success" for job in self.needs}
        self.assertEqual([False], self.gate_fails([(everything, "true")]))

    def test_unselected_jobs_may_be_skipped(self):
        results = {job: "success" if job in ALWAYS_RUN else "skipped" for job in self.needs}
        self.assertEqual([False], self.gate_fails([(results, "false")]))

    def test_every_red_job_fails_the_gate(self):
        for expected in ("true", "false"):
            for result in ("failure", "cancelled"):
                others = "success" if expected == "true" else "skipped"
                scenarios = [
                    ({name: "success" if name in ALWAYS_RUN else others for name in self.needs} | {job: result}, expected)
                    for job in self.needs
                ]
                for job, failed in zip(self.needs, self.gate_fails(scenarios)):
                    with self.subTest(job=job, result=result, expected=expected):
                        self.assertTrue(failed)

    def test_every_selected_job_that_is_skipped_fails_the_gate(self):
        scenarios = [({name: "success" for name in self.needs} | {job: "skipped"}, "true") for job in self.needs]
        for job, failed in zip(self.needs, self.gate_fails(scenarios)):
            with self.subTest(job=job):
                self.assertTrue(failed)

    def test_metrics_api_error_is_only_a_warning(self):
        everything = {job: "success" for job in self.needs}
        outcomes = self.run_gate([(everything, "true", call) for call in METRICS_CALLS])
        for call, outcome in zip(METRICS_CALLS, outcomes):
            with self.subTest(call=call):
                self.assertIsNone(outcome["failure"])
                self.assertEqual(1, len(outcome["warnings"]))
                self.assertIn("502 Bad Gateway", outcome["warnings"][0])

    def test_metrics_api_error_does_not_hide_a_red_job(self):
        red = {job: "success" for job in self.needs} | {"distro": "failure"}
        outcomes = self.run_gate([(red, "true", call) for call in METRICS_CALLS])
        for call, outcome in zip(METRICS_CALLS, outcomes):
            with self.subTest(call=call):
                self.assertIn("distro finished with 'failure'", outcome["failure"])


if __name__ == "__main__":
    unittest.main()
