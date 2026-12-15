/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
const assert = require('node:assert/strict');
const path = require('node:path');
const test = require('node:test');

const { collectAllContent, rewriteRelativeLinks } = require('./generate-all-in-one');

const patternRoot = __dirname;

test('rewrites source-relative links for the combined document location', () => {
  const sourceFile = path.join(
    patternRoot,
    '30-glue-code',
    '10-java-spring-delegate',
    'handling-process-variables.md'
  );
  const markdown = [
    '[scope](../../10-general/process-variables.md#local-variables)',
    '[README](./README.md "read more")',
    '![diagram](../../assets/scope.png)',
    '[recipes](../../../recipes/README.md)',
    '[angle](<../../10-general/process-variables.md>)',
  ].join(' ');

  assert.equal(
    rewriteRelativeLinks(markdown, sourceFile, patternRoot),
    [
      '[scope](10-general/process-variables.md#local-variables)',
      '[README](30-glue-code/10-java-spring-delegate/README.md "read more")',
      '![diagram](assets/scope.png)',
      '[recipes](../recipes/README.md)',
      '[angle](<10-general/process-variables.md>)',
    ].join(' ')
  );
});

test('preserves external links, fragments, inline code, and fenced code', () => {
  const sourceFile = path.join(patternRoot, '10-general', 'process-variables.md');
  const markdown = [
    '[docs](https://docs.example.com/guide.md)',
    '[root](/guide.md)',
    '[section](#local-variables)',
    '[email](mailto:help@example.com)',
    '[query](?view=full)',
    '`[inline](../README.md)`',
    '```markdown',
    '[example](../README.md)',
    '```',
  ].join('\n');

  assert.equal(rewriteRelativeLinks(markdown, sourceFile, patternRoot), markdown);
});

test('rewrites links in pattern files and nested READMEs', () => {
  const content = collectAllContent(patternRoot, 1, patternRoot);

  assert.match(content, /\[local variables\]\(10-general\/process-variables\.md#local-variables\)/);
  assert.match(content, /\[Learn how to apply recipes\]\(\.\.\/recipes\/README\.md\)/);
  assert.match(content, /Check the \[README\]\(30-glue-code\/10-java-spring-delegate\/README\.md\)/);
});
