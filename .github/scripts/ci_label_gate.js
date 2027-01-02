/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */

// Mirrors the runs of `ci:` labels onto the pull request head as a commit status named like the
// required check. Their own check is called `CI label escalation / CI Summary Gate`, which branch
// protection does not require; a status with the required name is required together with the check.
// Run by ci-label-gate.yml, which serializes the calls per head commit. The state is derived from
// the workflow runs of the commit as they are now, never from an earlier status. When it cannot be
// derived or posted, the status turns to `error`, so that an older green one does not stay.
const CONTEXT = 'CI Summary Gate';
// What the `run-name` of ci-label.yml starts with, before the label.
const RUN_TITLE = 'CI label escalation: ';
const LABEL_RUN_TITLE = `${RUN_TITLE}ci:`;
const PUSH_WORKFLOW = '.github/workflows/ci.yml';
const LABEL_WORKFLOW = '.github/workflows/ci-label.yml';

// A missing run has not been listed yet, so it is pending too.
function stateOf(run) {
  if (run?.status !== 'completed' || run.conclusion === 'action_required') return 'pending';
  return run.conclusion === 'success' ? 'success' : 'failure';
}

// Whether a run of ci-label.yml belongs to a `ci:` label. For another label the whole run is skipped.
// While a run is unfinished only its title tells the two apart. A branch whose ci-label.yml has no
// `run-name` leaves the pull request title there, so its runs count once they have finished.
function isLabelRun({ display_title: title, status, conclusion }) {
  if (conclusion === 'skipped') return false;
  if (title.startsWith(RUN_TITLE)) return title.startsWith(LABEL_RUN_TITLE);
  return status === 'completed';
}

async function mirror({ github, context }, post) {
  const { owner, repo } = context.repo;
  const { id, head_sha: sha } = context.payload.workflow_run;

  // The run that triggered this is read on its own, because the lists below can lag behind it.
  const { data: trigger } = await github.rest.actions.getWorkflowRun({ owner, repo, run_id: id });
  const runsOf = async (path) => {
    const listed = await github.paginate(github.rest.actions.listWorkflowRuns, {
      owner, repo, workflow_id: path.split('/').pop(), head_sha: sha, event: 'pull_request', per_page: 100,
    });
    return [trigger, ...listed.filter((run) => run.id !== trigger.id)].filter((run) => run.path.startsWith(path));
  };

  const labelRuns = (await runsOf(LABEL_WORKFLOW)).filter(isLabelRun);
  // Without a `ci:` label run, the check of the push run is the whole gate. A status that is there
  // all the same, such as the `error` of a failed report, then follows the push run.
  const hasStatus = async () => (await github.paginate(github.rest.repos.listCommitStatusesForRef, {
    owner, repo, ref: sha, per_page: 100,
  })).some((status) => status.context === CONTEXT);
  if (!labelRuns.length && !(await hasStatus())) return;
  // Only the newest push run counts, as for its check. A green status alone would satisfy the
  // required check, so the status is never green unless that run exists and is green.
  const [pushRun] = (await runsOf(PUSH_WORKFLOW)).sort((a, b) => b.id - a.id);

  const runs = [pushRun, ...labelRuns].map((run) => ({ run, state: stateOf(run) }));
  const worst = ['failure', 'pending'].map((state) => runs.find((entry) => entry.state === state)).find(Boolean);
  const state = worst?.state ?? 'success';
  await post(state, `CI run and ci: label runs: ${state}`, (worst?.run ?? pushRun)?.html_url);
}

async function report({ github, context }) {
  const { owner, repo } = context.repo;
  const sha = context.payload.workflow_run.head_sha;
  const post = (state, description, url) => github.rest.repos.createCommitStatus({
    owner, repo, sha, state, context: CONTEXT, description, target_url: url,
  });
  try {
    await mirror({ github, context }, post);
  } catch (error) {
    // A later report, or a re-run of this job, replaces the `error`.
    await post('error', 'The CI runs could not be reported; re-run the linked job',
      `${context.serverUrl}/${owner}/${repo}/actions/runs/${context.runId}`);
    throw error;
  }
}

module.exports = report;
module.exports.LABEL_RUN_TITLE = LABEL_RUN_TITLE;
