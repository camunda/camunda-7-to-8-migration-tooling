/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */

import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';

import { LICENSE_HEADER, addLicenseHeader, hasLicenseHeader, run } from './check-license-headers.mjs';

function createProject(files) {
	const root = fs.mkdtempSync(path.join(os.tmpdir(), 'license-headers-'));
	for (const [file, content] of Object.entries(files)) {
		fs.mkdirSync(path.dirname(path.join(root, file)), { recursive: true });
		fs.writeFileSync(path.join(root, file), content);
	}
	return root;
}

function runIn(cwd, args = []) {
	const output = [];
	const exitCode = run(args, { cwd, log: (line) => output.push(line), error: (line) => output.push(line) });
	return { exitCode, output: output.join('\n') };
}

test('fails and names every source file without the header', () => {
	const root = createProject({
		'src/App.jsx': 'export const App = () => null;\n',
		'src/ok.ts': `${LICENSE_HEADER}export const ok = 1;\n`,
		'scripts/tool.mjs': '/* some other comment */\nconsole.log(1);\n',
		'styles.css': 'body {}\n',
	});

	const { exitCode, output } = runIn(root);

	assert.equal(exitCode, 1);
	assert.ok(output.includes(`${path.join('src', 'App.jsx')}: missing`));
	assert.ok(output.includes(`${path.join('scripts', 'tool.mjs')}: missing`));
	assert.doesNotMatch(output, /ok\.ts|styles\.css/);
	assert.match(output, /2 of 3 file\(s\)/);
});

test('ignores dependency and build output directories', () => {
	const root = createProject({
		'src/index.js': `${LICENSE_HEADER}export {};\n`,
		'node_modules/lib/index.js': 'module.exports = {};\n',
		'dist/bundle.js': 'console.log(1);\n',
		'target/classes/app.js': 'console.log(1);\n',
	});

	assert.equal(runIn(root).exitCode, 0);
});

test('--fix adds the header so a subsequent check passes', () => {
	const root = createProject({ 'src/App.jsx': 'export const App = () => null;\n' });

	assert.equal(runIn(root, ['--fix']).exitCode, 0);

	assert.equal(
		fs.readFileSync(path.join(root, 'src/App.jsx'), 'utf8'),
		`${LICENSE_HEADER}export const App = () => null;\n`,
	);
	assert.equal(runIn(root).exitCode, 0);
});

test('replaces an outdated license comment instead of adding a second one', () => {
	const outdated = '/*\n * Copyright Camunda Services GmbH\n * Licensed under the Camunda License 1.0.\n */\nexport {};\n';

	assert.equal(hasLicenseHeader(outdated), false);
	assert.equal(addLicenseHeader(outdated), `${LICENSE_HEADER}export {};\n`);
});

test('keeps an unrelated leading comment below the header', () => {
	const source = '/** Utility helpers. */\nexport {};\n';

	assert.equal(addLicenseHeader(source), `${LICENSE_HEADER}${source}`);
});

test('keeps non-Camunda license and copyright comments below the header', () => {
	for (const source of [
		'/** License validation helpers. */\nexport {};\n',
		'/*\n * Copyright (c) 2020 Example Corp.\n * Licensed under the MIT License.\n */\nexport {};\n',
	]) {
		assert.equal(addLicenseHeader(source), `${LICENSE_HEADER}${source}`);
	}
});

test('accepts and preserves a shebang and CRLF line endings', () => {
	const fixed = addLicenseHeader('#!/usr/bin/env node\r\nconsole.log(1);\r\n');

	assert.equal(fixed, `#!/usr/bin/env node\n${LICENSE_HEADER}console.log(1);\n`.replaceAll('\n', '\r\n'));
	assert.equal(hasLicenseHeader(fixed), true);
	assert.equal(hasLicenseHeader(`#!/usr/bin/env node\n\n${LICENSE_HEADER}`), true);
});

test('keeps a shebang without a trailing newline on the first line', () => {
	const fixed = addLicenseHeader('#!/usr/bin/env node');

	assert.equal(fixed, `#!/usr/bin/env node\n${LICENSE_HEADER}`);
	assert.equal(hasLicenseHeader(fixed), true);
	assert.equal(
		addLicenseHeader('#!/usr/bin/env node\r\n'),
		`#!/usr/bin/env node\n${LICENSE_HEADER}`.replaceAll('\n', '\r\n'),
	);
});

test('checks dot-prefixed sources but ignores VCS and cache directories', () => {
	const root = createProject({
		'.eslintrc.cjs': 'module.exports = {};\n',
		'.storybook/main.js': 'export default {};\n',
		'.git/hooks/pre-commit.js': 'console.log(1);\n',
		'.cache/chunk.js': 'console.log(1);\n',
	});

	const { exitCode, output } = runIn(root);

	assert.equal(exitCode, 1);
	assert.ok(output.includes('.eslintrc.cjs: missing'));
	assert.ok(output.includes(`${path.join('.storybook', 'main.js')}: missing`));
	assert.doesNotMatch(output, /\.git|\.cache/);
	assert.match(output, /2 of 2 file\(s\)/);
});
