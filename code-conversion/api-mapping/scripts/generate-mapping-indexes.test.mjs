/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
import assert from "node:assert/strict";
import {
	copyFileSync,
	mkdtempSync,
	mkdirSync,
	readFileSync,
	rmSync,
	writeFileSync,
} from "node:fs";
import { spawnSync } from "node:child_process";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { test } from "node:test";

const generatorPath = fileURLToPath(
	new URL("./generate-mapping-indexes.mjs", import.meta.url),
);

test("version-specific mapping overrides a shared module", (t) => {
	const projectDir = mkdtempSync(join(tmpdir(), "api-mapping-indexes-"));
	t.after(() => rmSync(projectDir, { recursive: true, force: true }));

	const scriptDir = join(projectDir, "scripts");
	const mappingsDir = join(projectDir, "src", "mappings");
	const sharedDir = join(mappingsDir, "mapping_details_shared");
	const sharedVersionDir = join(mappingsDir, "mapping_details_7_23_to_8_8");
	const specificVersionDir = join(
		mappingsDir,
		"mapping_details_7_23_to_8_10",
	);
	mkdirSync(scriptDir, { recursive: true });
	mkdirSync(sharedDir, { recursive: true });
	mkdirSync(sharedVersionDir, { recursive: true });
	mkdirSync(specificVersionDir, { recursive: true });
	copyFileSync(generatorPath, join(scriptDir, "generate-mapping-indexes.mjs"));

	writeFileSync(
		join(mappingsDir, "mapping-structure.json"),
		JSON.stringify({
			versions: ["7_23_to_8_8", "7_23_to_8_10"],
			mappings: [{ name: "batch", file: "batch" }],
		}),
	);
	writeFileSync(join(sharedDir, "batch.jsx"), "export const batch = [];\n");
	writeFileSync(
		join(specificVersionDir, "batch.jsx"),
		'export const batch = ["version-specific"];\n',
	);

	const result = spawnSync(
		process.execPath,
		[join(scriptDir, "generate-mapping-indexes.mjs")],
		{ encoding: "utf8" },
	);
	assert.equal(result.status, 0, `${result.error ?? ""}${result.stderr}`);

	const sharedIndex = readFileSync(join(sharedVersionDir, "index.js"), "utf8");
	assert.ok(sharedIndex.includes('from "../mapping_details_shared/batch";'));
	const specificIndex = readFileSync(
		join(specificVersionDir, "index.js"),
		"utf8",
	);
	assert.ok(specificIndex.includes('from "./batch";'));
	assert.ok(!specificIndex.includes("mapping_details_shared"));
});
