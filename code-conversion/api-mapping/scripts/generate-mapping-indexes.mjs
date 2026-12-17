/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const scriptDir = dirname(fileURLToPath(import.meta.url));
const projectDir = dirname(scriptDir);
const mappingsDir = join(projectDir, "src", "mappings");
const structure = JSON.parse(
	readFileSync(join(mappingsDir, "mapping-structure.json"), "utf8"),
);
const checkOnly = process.argv.includes("--check");
if (
	new Set(structure.versions).size !== structure.versions.length ||
	new Set(structure.mappings.map(({ name }) => name)).size !==
		structure.mappings.length
) {
	throw new Error("Mapping versions and names must be unique");
}
const header = `/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
`;

let stale = false;

function writeOrCheck(outputPath, generated) {
	if (checkOnly) {
		if (!existsSync(outputPath) || readFileSync(outputPath, "utf8") !== generated) {
			console.error(`Generated mapping index is stale: ${outputPath}`);
			stale = true;
		}
	} else {
		writeFileSync(outputPath, generated);
	}
}

for (const version of structure.versions) {
	const versionDir = join(mappingsDir, `mapping_details_${version}`);
	const imports = structure.mappings.map(({ name, file }) => {
		const sharedModule = join(
			mappingsDir,
			"mapping_details_shared",
			`${file}.jsx`,
		);
		const versionImport = join(versionDir, `${file}.jsx`);
		const isShared = existsSync(sharedModule);
		const isVersionSpecific = existsSync(versionImport);

		const importPath = isVersionSpecific
			? `./${file}`
			: isShared
				? `../mapping_details_shared/${file}`
				: null;

		if (!importPath) {
			throw new Error(`Missing mapping module for ${name} in ${version}`);
		}

		return `import { ${name} as ${name} } from "${importPath}";`;
	});
	const exports = structure.mappings.map(({ name }) => `\t${name},`);
	const generated = `${header}${imports.join("\n")}\n\nexport {\n${exports.join(
		"\n",
	)}\n};\n`;
	const outputPath = join(versionDir, "index.js");
	writeOrCheck(outputPath, generated);
}

const versionImports = structure.versions.map(
	(version) =>
		`import { mapping_${version} } from "./mapping_${version}.jsx";`,
);
const versionExports = structure.versions.map((version) => `\tmapping_${version},`);
writeOrCheck(
	join(mappingsDir, "mappingIndex.jsx"),
	`${header}${versionImports.join("\n")}\n\nexport const mappingIndex = [\n${versionExports.join(
		"\n",
	)}\n];\n`,
);

if (stale) {
	process.exitCode = 1;
}
