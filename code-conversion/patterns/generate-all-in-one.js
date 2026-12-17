/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
const fs = require('fs');
const path = require('path');

const PATTERN_ROOT = './';
const OUTPUT_FILE = 'ALL_IN_ONE.md';
const IGNORED_FOLDERS = new Set(['code-examples']);

function rewriteRelativeLinks(content, sourceFile, patternRoot = PATTERN_ROOT) {
  const patternRootPath = path.resolve(patternRoot);
  const sourceDirectory = path.dirname(path.resolve(sourceFile));
  const rewriteLine = line => {
    const codeSpans = [];
    const text = line.replace(/(`+)(.*?)\1/g, code => {
      const marker = `\u0000${codeSpans.length}\u0000`;
      codeSpans.push(code);
      return marker;
    });
    const rewritten = text.replace(
      /(!?\[[^\]]*\]\()(<[^>]*>|(?:\\.|[^()\s])+)(\s+(?:"[^"]*"|'[^']*'|\([^)]*\)))?(\))/g,
      (match, prefix, destination, title = '', closingParen) => {
        const isAngleBracketed = destination.startsWith('<');
        const href = isAngleBracketed ? destination.slice(1, -1) : destination;

        if (
          href.startsWith('#') ||
          href.startsWith('?') ||
          href.startsWith('/') ||
          /^[a-z][a-z\d+.-]*:/i.test(href)
        ) {
          return match;
        }

        const suffixIndex = href.search(/[?#]/);
        const linkPath = suffixIndex < 0 ? href : href.slice(0, suffixIndex);
        if (!linkPath) return match;

        const suffix = suffixIndex < 0 ? '' : href.slice(suffixIndex);
        const targetPath = path.resolve(sourceDirectory, linkPath);
        const relativeTarget = path.relative(patternRootPath, targetPath).split(path.sep).join('/');
        const rewrittenHref = `${relativeTarget || '.'}${suffix}`;
        const rewrittenDestination = isAngleBracketed ? `<${rewrittenHref}>` : rewrittenHref;

        return `${prefix}${rewrittenDestination}${title}${closingParen}`;
      }
    );

    return rewritten.replace(/\u0000(\d+)\u0000/g, (_, index) => codeSpans[index]);
  };

  let fence = null;
  return content
    .split(/(\r?\n)/)
    .map(part => {
      if (part === '\n' || part === '\r\n') return part;
      const fenceMatch = part.match(/^\s{0,3}(`{3,}|~{3,})/);
      if (fence) {
        if (fenceMatch && fenceMatch[1][0] === fence.character && fenceMatch[1].length >= fence.length) {
          fence = null;
        }
        return part;
      }
      if (fenceMatch) {
        fence = { character: fenceMatch[1][0], length: fenceMatch[1].length };
        return part;
      }
      return rewriteLine(part);
    })
    .join('');
}

function readMarkdown(filePath, patternRoot = PATTERN_ROOT) {
  const content = fs.readFileSync(filePath, 'utf-8');
  return rewriteRelativeLinks(content, filePath, patternRoot);
}

function stripPrefix(name) {
  return name.replace(/^\d+[_-]/, '').replace(/\.md$/, '').replace(/[-_]/g, ' ');
}

function normalizeHeadingLevels(content, levelOffset = 0) {
  return content.replace(/^#{1,6}\s+/gm, match => {
    const newLevel = Math.min(match.length + levelOffset, 6);
    return '#'.repeat(newLevel) + ' ';
  });
}

function extractTitleFromFile(content, fallbackFilename) {
  const match = content.match(/^#\s+(.+)/m);
  if (match) return match[1].trim();
  return fallbackFilename.replace(/\.md$/, '').replace(/[-_]/g, ' ');
}

function getFolderReadme(folderPath) {
  const readmePath = path.join(folderPath, 'README.md');
  if (fs.existsSync(readmePath)) {
    const content = fs.readFileSync(readmePath, 'utf-8');
    const titleMatch = content.match(/^#\s+(.+)/m);
    return {
      title: titleMatch ? titleMatch[1].trim() : null
    };
  }
  return { title: null };
}

function collectAllContent(dir, depth = 1, patternRoot = PATTERN_ROOT) {
  let content = '';
  const entries = fs.readdirSync(dir, { withFileTypes: true });

  const folders = entries.filter(e => e.isDirectory() && !IGNORED_FOLDERS.has(e.name));
  const isTopLevel = path.resolve(dir) === path.resolve(patternRoot);

  // Separate out README.md explicitly
  const readmeEntry = entries.find(e => e.isFile() && e.name.toLowerCase() === 'readme.md');
  const readmePath = readmeEntry ? path.join(dir, readmeEntry.name) : null;

  const files = entries.filter(e =>
    e.isFile() &&
    e.name.endsWith('.md') &&
    e.name !== OUTPUT_FILE &&
    e.name.toLowerCase() !== 'readme.md'
  );

  // Section title from README.md or fallback to folder name
  let readmeTitle = null;
  let readmeBody = null;

  if (readmePath && fs.existsSync(readmePath)) {
    const raw = readMarkdown(readmePath, patternRoot);
    const match = raw.match(/^#\s+(.*)/m);
    readmeTitle = match ? match[1].trim() : null;
    readmeBody = raw.replace(/^#\s+.*\n?/, '').trim();
  }

  const sectionTitle = readmeTitle || stripPrefix(path.basename(dir));

  if (!isTopLevel) {
    content += `\n${'#'.repeat(depth)} ${sectionTitle}\n\n`;
    if (readmeBody) {
      content += normalizeHeadingLevels(readmeBody, depth).trim() + '\n\n';
    }
  }

  // Pattern files
  for (const file of files) {
    const filePath = path.join(dir, file.name);
    const raw = readMarkdown(filePath, patternRoot);
    const filename = stripPrefix(file.name);

    const match = raw.match(/^#\s+(.*)/m);
    const title = match ? match[1].trim() : filename;

    const cleanedContent = raw.replace(/^#\s+.*\n?/, '').trim();

    content += `\n${'#'.repeat(depth + 1)} ${title}\n\n`;
    content += normalizeHeadingLevels(cleanedContent, depth + 1).trim() + '\n\n---\n';
  }

  // Recurse into subfolders
  for (const folder of folders) {
    content += collectAllContent(path.join(dir, folder.name), depth + 1, patternRoot);
  }

  return content;
}


function generateTOC(markdown) {
  const lines = markdown.split('\n');
  const tocLines = [];

  for (const line of lines) {
    const match = /^(#{2,4})\s+(.*)/.exec(line); // Only H2–H4
    if (match) {
      const level = match[1].length;
      const title = match[2].trim();
      const anchor = title
        .toLowerCase()
        .replace(/[^\w\s-]/g, '')
        .replace(/\s+/g, '-');
      tocLines.push(`${'  '.repeat(level - 2)}- [${title}](#${anchor})`);
    }
  }

  return tocLines.join('\n');
}

function main() {
  const patternsContent = collectAllContent(PATTERN_ROOT).trim();
  const toc = generateTOC(patternsContent);

  const full = `# Camunda 7 to 8 Code Conversion Patterns 
  
Automatically generated file containing all patterns from all sub folders in one document.
It is intended for quick reference and overview of all available patterns.
Do not edit this file manually, it is overwritten by a Github Action on every commit.

Patterns:

${toc}

${patternsContent}
`;

  fs.writeFileSync(path.join(PATTERN_ROOT, OUTPUT_FILE), full);
  console.log(`✅ ${OUTPUT_FILE} generated.`);
}

module.exports = { collectAllContent, rewriteRelativeLinks };

if (require.main === module) {
  main();
}
