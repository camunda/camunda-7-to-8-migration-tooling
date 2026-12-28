/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */

// Mirrors the result of a `ci:` label run onto the pull request head as a commit status named like
// the required check. The label run's own check is called `CI label escalation / CI Summary Gate`,
// which branch protection does not require; a status with the required name is required with it.
const CONTEXT = 'CI Summary Gate';
const DESCRIPTION = /^label run (\d+): (pending|success|failure)$/;

// Worst state over the latest result of each label run on the commit. `statuses` is newest first.
// A failed label run therefore keeps blocking until that run is re-run successfully.
function aggregate(statuses, runId, own) {
  const byRun = new Map([[String(runId), own]]);
  for (const status of statuses) {
    const match = status.context === CONTEXT && DESCRIPTION.exec(status.description ?? '');
    if (match && !byRun.has(match[1])) byRun.set(match[1], match[2]);
  }
  const states = [...byRun.values()];
  return ['failure', 'pending'].find((state) => states.includes(state)) ?? 'success';
}

const sleepOneMinute = () => new Promise((resolve) => setTimeout(resolve, 60_000));

async function report({ github, context, own, sleep = sleepOneMinute }) {
  const { owner, repo } = context.repo;
  const sha = context.payload.pull_request.head.sha;

  // Until the push run has created its `CI Summary Gate` check, a green status alone would satisfy
  // the required check, so wait for that run to finish before reporting success.
  while (own === 'success') {
    const { data } = await github.rest.actions.listWorkflowRuns({
      owner, repo, workflow_id: 'ci.yml', head_sha: sha, event: 'pull_request', per_page: 100,
    });
    if (data.workflow_runs.every((run) => run.status === 'completed')) break;
    await sleep();
  }

  const current = async () => aggregate(
    await github.paginate(github.rest.repos.listCommitStatusesForRef, { owner, repo, ref: sha, per_page: 100 }),
    context.runId,
    own,
  );
  // Read again after writing, so that a label run reporting at the same time is not overwritten.
  let posted;
  for (let state = await current(); state !== posted; state = await current()) {
    await github.rest.repos.createCommitStatus({
      owner,
      repo,
      sha,
      state,
      context: CONTEXT,
      description: `label run ${context.runId}: ${own}`,
      target_url: `${context.serverUrl}/${owner}/${repo}/actions/runs/${context.runId}`,
    });
    posted = state;
  }
}

module.exports = report;
