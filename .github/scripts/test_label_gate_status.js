/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */

// Tests for label_gate_status.js. Run with `node --test`.
const test = require('node:test');
const assert = require('node:assert');
const report = require('./label_gate_status.js');

// A fake of one commit: its statuses (newest first) and the state of its push run.
function fakeCommit({ pushRunStates = ['completed'] } = {}) {
  const statuses = [];
  const github = {
    paginate: async () => [...statuses],
    rest: {
      actions: {
        listWorkflowRuns: async () => ({
          data: { workflow_runs: [{ status: pushRunStates.length > 1 ? pushRunStates.shift() : pushRunStates[0] }] },
        }),
      },
      repos: {
        listCommitStatusesForRef: {},
        createCommitStatus: async (status) => statuses.unshift(status),
      },
    },
  };
  const run = (runId, own, sleep = async () => {}) => report({
    github,
    own,
    sleep,
    context: { runId, serverUrl: '', repo: {}, payload: { pull_request: { head: { sha: 'abc' } } } },
  });
  return { run, state: () => statuses[0]?.state, statuses };
}

test('a running label run blocks, and clears when it succeeds', async () => {
  const commit = fakeCommit();
  await commit.run(1, 'pending');
  assert.equal(commit.state(), 'pending');
  await commit.run(1, 'success');
  assert.equal(commit.state(), 'success');
});

test('a failed label run is not hidden by another label run that succeeds', async () => {
  const commit = fakeCommit();
  await commit.run(1, 'pending');
  await commit.run(2, 'pending');
  await commit.run(1, 'failure');
  await commit.run(2, 'success');
  assert.equal(commit.state(), 'failure');
});

test('re-running the failed label run successfully clears it', async () => {
  const commit = fakeCommit();
  await commit.run(1, 'failure');
  await commit.run(1, 'success');
  assert.equal(commit.state(), 'success');
});

test('one label run finishing leaves another one pending', async () => {
  const commit = fakeCommit();
  await commit.run(1, 'pending');
  await commit.run(2, 'pending');
  await commit.run(1, 'success');
  assert.equal(commit.state(), 'pending');
});

test('success is reported only after the push run has finished', async () => {
  const commit = fakeCommit({ pushRunStates: ['in_progress', 'in_progress', 'completed'] });
  let waits = 0;
  await commit.run(1, 'success', async () => {
    waits += 1;
    assert.equal(commit.statuses.length, 0);
  });
  assert.equal(waits, 2);
  assert.equal(commit.state(), 'success');
});
