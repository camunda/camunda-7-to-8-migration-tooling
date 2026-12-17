/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */

// Checks that front-end source files start with the Camunda license header.
// Usage: node check-license-headers.mjs [--fix] [path ...]   (defaults to the current directory)

import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HEADER_TEMPLATE = fileURLToPath(new URL('../license/header.txt', import.meta.url));

export const LICENSE_HEADER = [
	'/*',
	...fs.readFileSync(HEADER_TEMPLATE, 'utf8').trimEnd().split(/\r?\n/).map((line) => ` * ${line}`.trimEnd()),
	' */',
	'',
].join('\n');

const SOURCE_EXTENSIONS = new Set(['.js', '.jsx', '.mjs', '.cjs', '.ts', '.tsx', '.mts', '.cts']);
const IGNORED_DIRECTORIES = new Set([
	'node_modules',
	'node',
	'dist',
	'build',
	'target',
	'coverage',
	'test-results',
	'playwright-report',
	'blob-report',
	'.git',
	'.hg',
	'.svn',
	'.cache',
	'.parcel-cache',
	'.turbo',
	'.vite',
	'.next',
	'.nuxt',
	'.svelte-kit',
	'.yarn',
	'.pnpm-store',
]);

function splitShebang(source) {
	const match = source.match(/^#![^\n]*(?:\n[^\S\n]*)*(?:\n|$)/);
	return match ? [match[0], source.slice(match[0].length)] : ['', source];
}

export function hasLicenseHeader(source) {
	const [, body] = splitShebang(source.replaceAll('\r\n', '\n'));
	return body.startsWith(LICENSE_HEADER);
}

export function addLicenseHeader(source) {
	const lineEnding = source.includes('\r\n') ? '\r\n' : '\n';
	let [shebang, rest] = splitShebang(source.replaceAll('\r\n', '\n'));
	// A shebang-only file may lack a final newline; the header must still start on its own line.
	if (shebang && !shebang.endsWith('\n')) {
		shebang += '\n';
	}
	let body = rest.replace(/^\s+/, '');
	// Replace an outdated Camunda license comment instead of stacking a second header;
	// any other leading comment (including third-party notices) stays below the new header.
	const leadingComment = body.match(/^\/\*[\s\S]*?\*\/[^\S\n]*\n?/);
	if (leadingComment && /Camunda Services GmbH|Camunda License/.test(leadingComment[0])) {
		body = body.slice(leadingComment[0].length);
	}
	return (shebang + LICENSE_HEADER + body).replaceAll('\n', lineEnding);
}

export function collectSourceFiles(target) {
	const stat = fs.statSync(target);
	if (stat.isFile()) {
		return SOURCE_EXTENSIONS.has(path.extname(target)) ? [target] : [];
	}
	const files = [];
	for (const entry of fs.readdirSync(target, { withFileTypes: true })) {
		const entryPath = path.join(target, entry.name);
		if (entry.isDirectory()) {
			if (!IGNORED_DIRECTORIES.has(entry.name)) {
				files.push(...collectSourceFiles(entryPath));
			}
		} else if (entry.isFile() && SOURCE_EXTENSIONS.has(path.extname(entry.name))) {
			files.push(entryPath);
		}
	}
	return files.sort();
}

export function run(args, { cwd = process.cwd(), log = console.log, error = console.error } = {}) {
	const fix = args.includes('--fix');
	const targets = args.filter((arg) => arg !== '--fix');
	const files = (targets.length > 0 ? targets : ['.'])
		.flatMap((target) => collectSourceFiles(path.resolve(cwd, target)));

	const missing = files.filter((file) => !hasLicenseHeader(fs.readFileSync(file, 'utf8')));
	const relative = (file) => path.relative(cwd, file) || file;

	if (fix) {
		for (const file of missing) {
			fs.writeFileSync(file, addLicenseHeader(fs.readFileSync(file, 'utf8')));
			log(`Added license header: ${relative(file)}`);
		}
		log(`License header check: fixed ${missing.length} of ${files.length} file(s).`);
		return 0;
	}

	if (missing.length > 0) {
		for (const file of missing) {
			error(`${relative(file)}: missing or outdated Camunda license header`);
		}
		error(
			`\nLicense header check failed: ${missing.length} of ${files.length} file(s) do not start with the required header.\n` +
				'Run "npm run check:license -- --fix" to add it automatically.',
		);
		return 1;
	}

	log(`License header check passed for ${files.length} file(s).`);
	return 0;
}

function isEntryPoint() {
	if (!process.argv[1]) {
		return false;
	}
	const normalize = (file) => {
		const resolved = fs.realpathSync(path.resolve(file));
		return process.platform === 'win32' ? resolved.toLowerCase() : resolved;
	};
	try {
		return normalize(process.argv[1]) === normalize(fileURLToPath(import.meta.url));
	} catch {
		return false;
	}
}

if (isEntryPoint()) {
	process.exitCode = run(process.argv.slice(2));
}
