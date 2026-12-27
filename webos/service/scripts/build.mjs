#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import esbuild from 'esbuild';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const rootDir = path.resolve(__dirname, '..');
const distDir = path.join(rootDir, 'dist');
const ejsSrcDir = path.resolve(rootDir, '..', '..', 'shared', 'ejs');
const ejsDstDir = path.join(distDir, 'ejs');
const appInfoPath = path.resolve(rootDir, '..', 'packaging', 'appinfo.json');
const pkgPath = path.join(rootDir, 'package.json');
const buildTests = process.argv.includes('--test');

function readServiceVersion() {
  try {
    if (fs.existsSync(appInfoPath)) {
      const info = JSON.parse(fs.readFileSync(appInfoPath, 'utf8'));
      if (info && typeof info.version === 'string' && info.version.trim()) {
        return info.version.trim();
      }
    }
  } catch {
    // fallback to package.json
  }
  try {
    const pkg = JSON.parse(fs.readFileSync(pkgPath, 'utf8'));
    if (pkg && typeof pkg.version === 'string' && pkg.version.trim()) {
      return pkg.version.trim();
    }
  } catch {
    // fallback
  }
  return '0.0.0';
}

async function main() {
  fs.mkdirSync(distDir, { recursive: true });
  const serviceVersion = readServiceVersion();

  const result = await esbuild.build({
    entryPoints: [path.join(rootDir, 'src', 'index.ts')],
    bundle: true,
    platform: 'node',
    target: 'node12',
    format: 'cjs',
    outfile: path.join(distDir, 'index.js'),
    external: ['webos-service'],
    define: {
      __SERVICE_VERSION__: JSON.stringify(serviceVersion),
    },
    minify: true,
    sourcemap: false,
    metafile: true,
    logLevel: 'info',
  });

  // Copy & transpile yt-dlp/ejs solver scripts to Node 12 syntax (leaving shared/ejs/ verbatim!)
  fs.mkdirSync(ejsDstDir, { recursive: true });
  for (const name of ['yt.solver.lib.min.js', 'yt.solver.core.min.js']) {
    const src = path.join(ejsSrcDir, name);
    const dst = path.join(ejsDstDir, name);
    if (fs.existsSync(src)) {
      const raw = fs.readFileSync(src, 'utf8');
      const lowered = esbuild.transformSync(raw, {
        target: 'node12',
        loader: 'js',
        minify: true,
        logLevel: 'warning',
      });
      fs.writeFileSync(dst, lowered.code, 'utf8');
    } else if (!fs.existsSync(dst)) {
      console.warn(`[build] warning: missing ${src}`);
    }
  }

  const outBytes = fs.statSync(path.join(distDir, 'index.js')).size;
  const inputCount = Object.keys(result.metafile.inputs).length;
  console.log(`[build] dist/index.js: ${(outBytes / 1024).toFixed(1)} KB from ${inputCount} modules`);

  if (buildTests) {
    const testDir = path.join(rootDir, 'test');
    const outTestDir = path.join(rootDir, 'dist-test');
    fs.rmSync(outTestDir, { recursive: true, force: true });
    fs.mkdirSync(outTestDir, { recursive: true });
    const entries = fs
      .readdirSync(testDir)
      .filter((f) => f.endsWith('.test.ts'))
      .map((f) => path.join(testDir, f));
    if (entries.length > 0) {
      await esbuild.build({
        entryPoints: entries,
        bundle: true,
        platform: 'node',
        target: 'node18',
        format: 'cjs',
        outdir: outTestDir,
        external: ['node:test', 'node:assert', 'node:assert/strict', 'webos-service'],
        sourcemap: 'inline',
        logLevel: 'info',
      });
    }
  }
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
