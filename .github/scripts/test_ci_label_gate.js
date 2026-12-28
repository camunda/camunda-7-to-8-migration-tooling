/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */

// Tests for ci_label_gate.js. Run with `node --test`.
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const report = require('./ci_label_gate.js');

const run = (workflow, id, conclusion, title) => ({
  id,
  path: `.github/workflows/${workflow}.yml`,
  display_title: title,
  status: ['queued', 'in_progress'].includes(conclusion) ? conclusion : 'completed',
  conclusion: ['queued', 'in_progress'].includes(conclusion) ? null : conclusion,
  html_url: `runs/${id}`,
});
const push = (id, conclusion) => run('ci', id, conclusion, 'fix: something');
const label = (id, conclusion, name = 'ci:e2e') => run('ci-label', id, conclusion, `CI label escalation: ${name}`);

// Reports for `trigger`, with `listed` as the runs that the API lists for the head commit.
async function reportFor(trigger, listed) {
  const posted = [];
  const github = {
    paginate: async (_, { workflow_id: file, head_sha: sha }) => {
      assert.equal(sha, 'abc');
      return listed.filter((entry) => entry.path.endsWith(`/${file}`));
    },
    rest: {
      actions: { getWorkflowRun: async () => ({ data: trigger }), listWorkflowRuns: {} },
      repos: { createCommitStatus: async (status) => posted.push(status) },
    },
  };
  const context = { repo: {}, payload: { workflow_run: { id: trigger.id, head_sha: 'abc' } } };
  await report({ github, context });
  return posted.map(({ context: name, sha, state, target_url }) => ({ name, sha, state, target_url }));
}

async function stateFor(trigger, listed) {
  const posted = await reportFor(trigger, listed);
  return posted[0]?.state;
}

test('posts the required check name on the head commit', async () => {
  assert.deepEqual(await reportFor(label(2, 'failure'), [push(1, 'success'), label(2, 'failure')]), [
    { name: 'CI Summary Gate', sha: 'abc', state: 'failure', target_url: 'runs/2' },
  ]);
});

test('is green only when the push run and every label run are green', async () => {
  assert.equal(await stateFor(label(2, 'success'), [push(1, 'success'), label(2, 'success')]), 'success');
  assert.equal(await stateFor(label(2, 'in_progress'), [push(1, 'success'), label(2, 'in_progress')]), 'pending');
  assert.equal(await stateFor(label(2, 'success'), [push(1, 'in_progress'), label(2, 'success')]), 'pending');
  assert.equal(await stateFor(label(2, 'success'), [push(1, 'failure'), label(2, 'success')]), 'failure');
});

test('is not green while the push run is not listed', async () => {
  assert.equal(await stateFor(label(2, 'success'), []), 'pending');
});

test('a failed or cancelled label run is not hidden by another one that succeeds', async () => {
  for (const conclusion of ['failure', 'cancelled', 'timed_out']) {
    const runs = [push(1, 'success'), label(2, conclusion), label(3, 'success', 'ci:windows')];
    assert.equal(await stateFor(label(3, 'success', 'ci:windows'), runs), 'failure', conclusion);
  }
});

test('a label run that awaits approval is pending', async () => {
  assert.equal(await stateFor(label(2, 'action_required'), [push(1, 'success')]), 'pending');
});

test('only the newest push run counts', async () => {
  const runs = [push(1, 'cancelled'), push(3, 'success'), label(2, 'success')];
  assert.equal(await stateFor(label(2, 'success'), runs), 'success');
});

test('the triggering run is read on its own, not from the list that may lag behind', async () => {
  const lagging = [push(1, 'success'), label(2, 'success')];
  assert.equal(await stateFor(label(2, 'in_progress'), lagging), 'pending');
  assert.equal(await stateFor(label(4, 'failure'), lagging), 'failure');
  assert.equal(await stateFor(push(1, 'failure'), lagging), 'failure');
});

test('posts nothing for a commit without a ci: label run', async () => {
  assert.equal(await stateFor(push(1, 'success'), [push(1, 'success'), label(2, 'skipped', 'backport')]), undefined);
});

test('a label run of a branch without the run-name counts once it has finished', async () => {
  const untitled = (conclusion) => run('ci-label', 2, conclusion, 'fix: something');
  assert.equal(await stateFor(untitled('failure'), [push(1, 'success')]), 'failure');
  assert.equal(await stateFor(untitled('success'), [push(1, 'success')]), 'success');
  assert.equal(await stateFor(untitled('skipped'), [push(1, 'success')]), undefined);
  assert.equal(await stateFor(untitled('in_progress'), [push(1, 'success')]), undefined);
});

test('a cancelled run of another label does not count', async () => {
  assert.equal(await stateFor(label(2, 'cancelled', 'backport'), [push(1, 'success')]), undefined);
});

test('the workflows agree on the names that the gate relies on', () => {
  const workflow = (file) => fs.readFileSync(path.join(__dirname, '..', 'workflows', file), 'utf8');
  const name = (file) => /^name: (.*)$/m.exec(workflow(file))[1];
  assert.ok(workflow('ci-label.yml').includes(`run-name: "${report.LABEL_RUN_TITLE.replace(/ci:$/, '')}`));
  assert.ok(workflow('ci-label-gate.yml').includes(`workflows: [${name('ci.yml')}, ${name('ci-label.yml')}]`));
});
