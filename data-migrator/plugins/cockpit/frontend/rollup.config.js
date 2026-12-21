/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */

import { cpSync } from "node:fs";
import { transformAsync } from "@babel/core";
import transformRuntime from "@babel/plugin-transform-runtime";
import presetEnv from "@babel/preset-env";
import presetReact from "@babel/preset-react";
import resolve from "@rollup/plugin-node-resolve";
import commonjs from "@rollup/plugin-commonjs";
import replace from "@rollup/plugin-replace";
import * as sass from "sass";

const babel = () => ({
  name: "babel",
  async transform(code, id) {
    if (id.includes("node_modules") || !/\.[cm]?[jt]sx?$/.test(id)) {
      return null;
    }

    const result = await transformAsync(code, {
      babelrc: false,
      compact: true,
      configFile: false,
      filename: id,
      plugins: [transformRuntime],
      presets: [presetEnv, presetReact],
      sourceMaps: true
    });

    return {
      code: result.code,
      map: result.map
    };
  }
});

const scss = ({ fileName }) => {
  const styles = new Map();

  return {
    name: "scss",
    buildStart() {
      styles.clear();
    },
    async transform(_, id) {
      if (!id.endsWith(".scss")) {
        return null;
      }

      const { css } = await sass.compileAsync(id);
      styles.set(id, css);
      return "";
    },
    generateBundle() {
      if (styles.size === 0) {
        return;
      }

      this.emitFile({
        type: "asset",
        fileName,
        source: [...styles.values()].join("\n")
      });
    }
  };
};

export default {
  input: "src/plugin.js",
  output: {
    file: "dist/plugin.js"
  },
  plugins: [
    resolve(),
    babel(),
    commonjs({
      include: "node_modules/**"
    }),
    replace({
      "process.env.NODE_ENV": JSON.stringify(process.env.NODE_ENV || "development"),
      preventAssignment: true
    }),
    scss({
      failOnError: true,
      fileName: 'plugin.css',
    }),
    {
      name: "copy-to-plugin-webapp",
      writeBundle() {
        cpSync("dist", "../target/classes/plugin-webapp/migrator-plugin/app", {
          recursive: true
        });
      }
    }
  ]
};
