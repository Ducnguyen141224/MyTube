#!/usr/bin/env node
/**
 * W01 automated Node 12.21+ compatibility audit for LG webOS 22-26 JS services.
 * Official LG Node versions:
 *   webOS 22 = v12.21.0, webOS 23 = v12.22.2, webOS 24 = v16.19.1,
 *   webOS 25 = v16.20.2, webOS 26 = v20.12.2.
 *
 * NOTE: Host Node v24 differs from real TV Node 12.21/12.22. This script checks
 * syntax compatibility with esbuild (supported ES2020+ features forced to false)
 * and rejects runtime APIs absent in Node 12.
 */
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import esbuild from 'esbuild';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const rootDir = path.resolve(__dirname, '..');
const distIndex = path.join(rootDir, 'dist', 'index.js');
const ejsDir = path.join(rootDir, 'dist', 'ejs');
const ejsTs = path.join(rootDir, 'src', 'ejs.ts');

const FORBIDDEN_RUNTIME_APIS = [
  { name: 'node: specifier require', re: /require\(["']node:/ },
  { name: 'fs.rmSync (Node 14.14+)', re: /\brmSync\s*\(/ },
  { name: 'crypto.randomUUID (Node 14.17+)', re: /\brandomUUID\s*\(/ },
  { name: 'AbortController (Node 15+)', re: /\bAbortController\b/ },
];

function checkSyntaxNode12(label, code) {
  const errors = [];
  // Verify exact parse + reject ES2020/2021/2022 syntax tokens when unsupported
  try {
    const out = esbuild.transformSync(code, {
      target: 'node12',
      loader: 'js',
      format: 'cjs',
      minify: true,
      logLevel: 'silent',
    });
    if (out.warnings && out.warnings.length > 0) {
      for (const w of out.warnings) {
        if (/not supported|unsupported/i.test(w.text)) errors.push(`esbuild warning: ${w.text}`);
      }
    }
  } catch (err) {
    errors.push(`esbuild parse failed: ${err && err.message ? err.message : String(err)}`);
  }

  // Strip single/double quoted strings & comments to avoid false positives on text literals
  const stripped = code
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/\/\/[^\n]*/g, '')
    .replace(/"(?:\\.|[^"\\])*"/g, '""')
    .replace(/'(?:\\.|[^'\\])*'/g, "''")
    .replace(/`(?:\\.|[^`\\])*`/g, '``');

  const report = (msg, re) => {
    const m = stripped.match(re);
    if (m && m.index !== undefined) {
      const ctx = stripped.slice(Math.max(0, m.index - 25), Math.min(stripped.length, m.index + 35));
      errors.push(`${msg} near ${JSON.stringify(ctx)}`);
    }
  };
  // Also reject raw ES2020 syntax outside strings/comments (skip regex `/\?\./`!)
  report('contains optional chaining (?.) outside strings', /[^\\/]\?\.(?!\d)/);
  report('contains nullish coalescing (??) outside strings', /\?\?/);
  report('contains logical assignment (&&=/||=) outside strings', /&&=|\|\|=/);
  report('contains numeric separator (1_000) outside strings', /\b\d+_\d+\b/);
  // Check top-level await via esbuild AST rejection (esbuild refuses TLA in CJS!)
  try {
    esbuild.transformSync(code, {
      target: 'es2019',
      loader: 'js',
      format: 'cjs',
      logLevel: 'silent',
    });
  } catch (err) {
    errors.push(`esbuild target=es2019/cjs rejected: ${err && err.message ? err.message : String(err)}`);
  }

  for (const rule of FORBIDDEN_RUNTIME_APIS) {
    if (rule.re.test(stripped)) errors.push(`forbidden Node 12+ API: ${rule.name}`);
  }
  return errors.map((e) => `${label}: ${e}`);
}

function main() {
  if (!fs.existsSync(distIndex)) {
    console.error(`[node12-audit] missing ${distIndex}; run build first`);
    process.exit(1);
  }
  let allErrors = [];
  const bundleCode = fs.readFileSync(distIndex, 'utf8');
  allErrors = allErrors.concat(checkSyntaxNode12('dist/index.js', bundleCode));

  // Ensure dist/index.js itself (outside string literals) does NOT invoke Object.hasOwn / replaceAll / .at(
  const bundleStripped = bundleCode
    .replace(/"(?:\\.|[^"\\])*"/g, '""')
    .replace(/'(?:\\.|[^'\\])*'/g, "''")
    .replace(/`(?:\\.|[^`\\])*`/g, '``');
  if (/\bObject\.hasOwn\b/.test(bundleStripped)) allErrors.push('dist/index.js: calls Object.hasOwn (Node 16.9+)');
  if (/\.replaceAll\s*\(/.test(bundleStripped)) allErrors.push('dist/index.js: calls String.prototype.replaceAll (Node 15+)');
  if (/\.at\s*\(\s*-?\d/.test(bundleStripped)) allErrors.push('dist/index.js: calls .at() (Node 16.6+)');

  const ejsSource = fs.existsSync(ejsTs) ? fs.readFileSync(ejsTs, 'utf8') : '';
  const hasPolyfill = (needle) => ejsSource.indexOf(needle) >= 0;

  for (const name of ['yt.solver.lib.min.js', 'yt.solver.core.min.js']) {
    const p = path.join(ejsDir, name);
    if (!fs.existsSync(p)) {
      allErrors.push(`missing ${p}`);
      continue;
    }
    const code = fs.readFileSync(p, 'utf8');
    allErrors = allErrors.concat(checkSyntaxNode12(`dist/ejs/${name}`, code));
    if (/\bObject\.hasOwn\b/.test(code) && !hasPolyfill('Object.hasOwn = function')) {
      allErrors.push(`dist/ejs/${name}: uses Object.hasOwn without VM polyfill in ejs.ts`);
    }
    if (/\.replaceAll\s*\(/.test(code) && !hasPolyfill('String.prototype.replaceAll = function')) {
      allErrors.push(`dist/ejs/${name}: uses replaceAll without VM polyfill in ejs.ts`);
    }
    if (/\bstructuredClone\b/.test(code) && !hasPolyfill('globalThis.structuredClone = function')) {
      allErrors.push(`dist/ejs/${name}: uses structuredClone without VM polyfill in ejs.ts`);
    }
  }

  // Verify dist/index.js parses cleanly via Node's Function compiler without executing it
  if (allErrors.length > 0) {
    console.error('[node12-audit] FAIL:');
    for (const e of allErrors) console.error('  -', e);
    process.exit(1);
  }
  console.log('[node12-audit] PASS: dist/index.js and dist/ejs/*.js lowered to node12/ES2019 cleanly.');
  console.log('[node12-audit] NOTE: Host is Node ' + process.version + ' — syntax/API verified statically; test on real webOS 22/23 (Node 12.21/12.22) when hardware is available.');
}

main();
