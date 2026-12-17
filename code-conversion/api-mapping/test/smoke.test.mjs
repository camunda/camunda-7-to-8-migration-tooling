/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */

// Smoke tests for the API mapping web app: the production build succeeds and
// its output is usable when served the way GitHub Pages serves it.
//
// The browser rendering test needs Chrome/Chromium. It is located via the
// CHROME_BIN environment variable or well-known install locations. Locally it
// is skipped when no browser is found; on CI (CI=true) a missing browser fails.

import assert from "node:assert/strict";
import { execFile } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { after, before, describe, test } from "node:test";
import { fileURLToPath, pathToFileURL } from "node:url";
import { promisify } from "node:util";
import { build, preview } from "vite";

const execFileAsync = promisify(execFile);
const projectRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const packageJson = JSON.parse(fs.readFileSync(path.join(projectRoot, "package.json"), "utf8"));

const mappingDetailsNames = fs
	.readdirSync(path.join(projectRoot, "src", "mappings"), { withFileTypes: true })
	.filter((entry) => entry.isDirectory() && /^mapping_details_\d+_\d+_to_\d+_\d+$/.test(entry.name))
	.map((entry) => entry.name);

const openApiSpecNames = ["camunda7", "camunda8"].flatMap((dir) =>
	fs
		.readdirSync(path.join(projectRoot, "src", "openapi", dir))
		.filter((file) => file.endsWith(".js"))
		.map((file) => path.basename(file, ".js")),
);

const outDir = fs.mkdtempSync(path.join(os.tmpdir(), "api-mapping-smoke-"));
let base;
let buildSucceeded = false;

function assetFiles() {
	return fs.readdirSync(path.join(outDir, "assets"));
}

function findAsset(name) {
	const matches = assetFiles().filter(
		(file) => file.startsWith(`${name}-`) && file.endsWith(".js"),
	);
	assert.equal(matches.length, 1, `expected exactly one built asset for "${name}", found: ${matches}`);
	return matches[0];
}

after(() => {
	fs.rmSync(outDir, { recursive: true, force: true });
});

test("production build succeeds", async () => {
	await build({
		root: projectRoot,
		build: { outDir, emptyOutDir: true },
		plugins: [{ name: "smoke-test-capture-base", configResolved: (config) => (base = config.base) }],
	});

	assert.ok(fs.existsSync(path.join(outDir, "index.html")), "index.html missing");
	assert.ok(fs.existsSync(path.join(outDir, "black-C.png")), "public assets not copied");
	for (const name of [...mappingDetailsNames, ...openApiSpecNames]) {
		findAsset(name);
	}
	buildSucceeded = true;
});

describe("build output is usable", () => {
	let server;
	let origin;

	before(async () => {
		assert.ok(buildSucceeded, "production build did not succeed");
		server = await preview({
			root: projectRoot,
			logLevel: "silent",
			build: { outDir },
			preview: { host: "127.0.0.1", port: 0, open: false },
		});
		const { port } = server.httpServer.address();
		origin = `http://127.0.0.1:${port}`;
	});

	after(async () => {
		await server?.close();
	});

	test("base path matches the GitHub Pages homepage", () => {
		assert.equal(base, new URL(packageJson.homepage).pathname);
	});

	test("index page and every referenced asset are served", async () => {
		const indexResponse = await fetch(`${origin}${base}`);
		assert.equal(indexResponse.status, 200);
		const html = await indexResponse.text();
		assert.match(html, /<div id="root"><\/div>/);
		assert.match(html, /<title>Camunda API Mappings<\/title>/);

		const pending = [...html.matchAll(/(?:src|href)="([^"]+)"/g)].map(
			([, ref]) => new URL(ref, `${origin}${base}`).href,
		);
		assert.ok(pending.length > 0, "index.html references no assets");

		const visited = new Set();
		while (pending.length > 0) {
			const url = pending.pop();
			if (visited.has(url)) {
				continue;
			}
			visited.add(url);
			assert.ok(
				new URL(url).pathname.startsWith(base),
				`asset ${url} is outside the base path ${base}`,
			);

			const response = await fetch(url);
			assert.equal(response.status, 200, `GET ${url}`);
			const body = await response.text();
			assert.ok(body.length > 0, `GET ${url} returned an empty body`);

			if (url.endsWith(".js")) {
				assert.match(response.headers.get("content-type"), /javascript/, `content type of ${url}`);
				for (const [, ref] of body.matchAll(/["'`](\.\/[\w.-]+\.(?:js|css))["'`]/g)) {
					pending.push(new URL(ref, url).href);
				}
				const absoluteRefs = new RegExp(`["'\`](${base}assets/[\\w.-]+)["'\`]`, "g");
				for (const [, ref] of body.matchAll(absoluteRefs)) {
					pending.push(new URL(ref, origin).href);
				}
			}
		}

		const servedAssets = [...visited]
			.map((url) => new URL(url).pathname)
			.filter((pathname) => pathname.startsWith(`${base}assets/`))
			.map((pathname) => pathname.slice(`${base}assets/`.length));
		assert.deepEqual(
			servedAssets.sort(),
			assetFiles().sort(),
			"every built asset must be reachable from index.html",
		);
	});

	test("bundled OpenAPI specifications are loadable modules", async () => {
		for (const name of openApiSpecNames) {
			const specModule = await import(pathToFileURL(path.join(outDir, "assets", findAsset(name))).href);
			const specification = specModule[name];
			assert.ok(specification, `${name} asset does not export "${name}"`);
			assert.match(specification.openapi, /^3\./, `${name} is not an OpenAPI 3 document`);
			assert.ok(Object.keys(specification.paths).length > 0, `${name} has no paths`);
		}
	});

	test("app renders the default mapping in a browser", async (t) => {
		const chrome = findChrome();
		if (!chrome) {
			if (process.env.CI) {
				assert.fail("No Chrome/Chromium found. Set CHROME_BIN to a browser executable.");
			}
			t.skip("no Chrome/Chromium found; set CHROME_BIN to run this test");
			return;
		}

		const userDataDir = fs.mkdtempSync(path.join(os.tmpdir(), "api-mapping-chrome-"));
		try {
			const { stdout } = await execFileAsync(
				chrome,
				[
					"--headless",
					"--no-sandbox",
					"--disable-gpu",
					"--no-first-run",
					`--user-data-dir=${userDataDir}`,
					"--virtual-time-budget=20000",
					"--dump-dom",
					`${origin}${base}`,
				],
				{ timeout: 120_000, maxBuffer: 64 * 1024 * 1024 },
			);

			assert.match(stdout, /<h1>Mappings<\/h1>/);
			assert.doesNotMatch(stdout, /Unable to load the selected API mapping/);
			assert.doesNotMatch(stdout, /Loading API mapping/);
			for (const name of mappingDetailsNames) {
				const [, c7Major, c7Minor, c8Major, c8Minor] = name.match(/(\d+)_(\d+)_to_(\d+)_(\d+)$/);
				assert.ok(
					stdout.includes(`${c7Major}.${c7Minor} to ${c8Major}.${c8Minor}`),
					`mapping tab for ${name} not rendered`,
				);
			}
			// Count only MappingTable output: the mapping introductions contain their own
			// example tables, and section headings render even when a table is empty.
			const endpointTables = stdout.match(/<th[^>]*>C7 Endpoint Information<\/th>/gi) ?? [];
			const endpointRows = stdout.match(/<td rowspan="3"[^>]*>/gi) ?? [];
			assert.ok(endpointTables.length > 1, `expected endpoint mapping tables, found ${endpointTables.length}`);
			assert.ok(
				endpointRows.length >= endpointTables.length,
				`expected endpoint rows in every mapping table, found ${endpointRows.length} for ${endpointTables.length} tables`,
			);
		} finally {
			fs.rmSync(userDataDir, { recursive: true, force: true });
		}
	});
});

function findChrome() {
	if (process.env.CHROME_BIN) {
		return process.env.CHROME_BIN;
	}
	const candidates = {
		linux: ["google-chrome", "google-chrome-stable", "chromium", "chromium-browser", "chrome-headless-shell"],
		darwin: [
			"/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
			"/Applications/Chromium.app/Contents/MacOS/Chromium",
		],
		win32: [
			path.join(process.env.PROGRAMFILES ?? "C:\\Program Files", "Google", "Chrome", "Application", "chrome.exe"),
			path.join(process.env["PROGRAMFILES(X86)"] ?? "C:\\Program Files (x86)", "Google", "Chrome", "Application", "chrome.exe"),
		],
	}[process.platform] ?? [];

	for (const candidate of candidates) {
		if (path.isAbsolute(candidate)) {
			if (fs.existsSync(candidate)) {
				return candidate;
			}
			continue;
		}
		for (const dir of (process.env.PATH ?? "").split(path.delimiter)) {
			const executable = path.join(dir, candidate);
			if (dir && fs.existsSync(executable)) {
				return executable;
			}
		}
	}
	return undefined;
}
