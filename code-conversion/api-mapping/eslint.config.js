/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
import js from '@eslint/js'
import globals from 'globals'
import reactHooks from 'eslint-plugin-react-hooks'
import reactRefresh from 'eslint-plugin-react-refresh'

const licenseHeader = `/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
`

const licenseHeaderPlugin = {
  rules: {
    header: {
      meta: {
        type: 'layout',
        docs: {
          description: 'require the repository license header',
        },
        fixable: 'whitespace',
        schema: [],
        messages: {
          missing: 'Missing required Camunda license header.',
        },
      },
      create(context) {
        return {
          Program(node) {
            const source = context.sourceCode.text
            if (!source.startsWith(licenseHeader)) {
              const firstComment = context.sourceCode.getAllComments()[0]
              const commentStartsFile =
                firstComment?.type === 'Block' && firstComment.range[0] === 0
              const endOfFirstLine =
                commentStartsFile
                  ? firstComment.range[1] +
                    (source.slice(firstComment.range[1]).match(/^\r?\n/)?.[0].length ??
                      0)
                  : 0
              const lineEnding = source.includes('\r\n') ? '\r\n' : '\n'

              context.report({
                node,
                messageId: 'missing',
                fix(fixer) {
                  return fixer.replaceTextRange(
                    [0, endOfFirstLine],
                    licenseHeader.replaceAll('\n', lineEnding),
                  )
                },
              })
            }
          },
        }
      },
    },
  },
}

export default [
  { ignores: ['dist'] },
  {
    files: ['**/*.{js,jsx}'],
    languageOptions: {
      ecmaVersion: 2020,
      globals: globals.browser,
      parserOptions: {
        ecmaVersion: 'latest',
        ecmaFeatures: { jsx: true },
        sourceType: 'module',
      },
    },
    plugins: {
      'license-header': licenseHeaderPlugin,
      'react-hooks': reactHooks,
      'react-refresh': reactRefresh,
    },
    rules: {
      ...js.configs.recommended.rules,
      ...reactHooks.configs.recommended.rules,
      'license-header/header': 'error',
      'no-unused-vars': ['error', { varsIgnorePattern: '^[A-Z_]' }],
      'react-refresh/only-export-components': [
        'error',
        { allowConstantExport: true },
      ],
    },
  },
]
