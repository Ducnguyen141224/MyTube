#!/usr/bin/env node
// Packages webos/app/dist + webos/service/dist + webos/packaging/{appinfo.json,assets/*}
// into a lean LG webOS .ipk using @webos-tools/cli (`ares-package`).
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { execSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const rootDir = path.resolve(__dirname, '..');
const appDist = path.join(rootDir, 'app', 'dist');
const serviceDir = path.join(rootDir, 'service');
const serviceDist = path.join(serviceDir, 'dist');
const assetsDir = path.join(__dirname, 'assets');
const outDir = path.join(__dirname, 'dist');

function assertExists(target, hint) {
  if (!fs.existsSync(target)) {
    throw new Error(`Missing required artifact: ${target}\n${hint}`);
  }
}

function copyDir(src, dst) {
  fs.mkdirSync(dst, { recursive: true });
  for (const entry of fs.readdirSync(src, { withFileTypes: true })) {
    const from = path.join(src, entry.name);
    const to = path.join(dst, entry.name);
    if (entry.isDirectory()) copyDir(from, to);
    else fs.copyFileSync(from, to);
  }
}

function dirSize(dir) {
  let total = 0;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, entry.name);
    total += entry.isDirectory() ? dirSize(p) : fs.statSync(p).size;
  }
  return total;
}

function main() {
  assertExists(path.join(appDist, 'index.html'), 'Build webos/app first: cd webos/app && npm run build');
  assertExists(path.join(serviceDist, 'index.js'), 'Build webos/service first: cd webos/service && npm run build');

  if (!fs.existsSync(path.join(assetsDir, 'icon.png'))) {
    console.log('Generating PNG assets...');
    execSync(`node "${path.join(__dirname, 'generate-assets.mjs')}"`, { stdio: 'inherit' });
  }

  const stage = fs.mkdtempSync(path.join(os.tmpdir(), 'mytube-ipk-'));
  const stageApp = path.join(stage, 'app');
  const stageSvc = path.join(stage, 'service');
  try {
    copyDir(appDist, stageApp);
    fs.copyFileSync(path.join(__dirname, 'appinfo.json'), path.join(stageApp, 'appinfo.json'));
    for (const png of ['icon.png', 'largeIcon.png', 'bgImage.png', 'splashBackground.png']) {
      fs.copyFileSync(path.join(assetsDir, png), path.join(stageApp, png));
    }

    // R05: Bundle GPLv3+ LICENSE, THIRD_PARTY_NOTICES.md, and source-offer notice inside IPK
    const repoRoot = path.resolve(rootDir, '..');
    const licenseSrc = path.join(repoRoot, 'LICENSE');
    const noticesSrc = path.join(repoRoot, 'docs', 'THIRD_PARTY_NOTICES.md');
    const sourceNotice = [
      'MyTube — GPLv3+ License & Source Notice',
      '======================================',
      'This application and its bundled webOS Luna service are licensed under GNU GPL v3.0 or later.',
      'See LICENSE and THIRD_PARTY_NOTICES.md in this package for full license terms and third-party notices.',
      'Note: dist/ejs/yt.solver.{lib,core}.min.js are transpiled with esbuild (target=node12)',
      'from verbatim shared/ejs/yt.solver.{lib,core}.min.js (yt-dlp/ejs Unlicense, meriyah ISC, astring MIT).',
      'Corresponding source code is provided with the MyTube repository/distribution archive.',
      '',
    ].join('\n');
    if (fs.existsSync(licenseSrc)) {
      fs.copyFileSync(licenseSrc, path.join(stageApp, 'LICENSE'));
    } else {
      throw new Error(`Missing required LICENSE file at ${licenseSrc}`);
    }
    if (fs.existsSync(noticesSrc)) {
      fs.copyFileSync(noticesSrc, path.join(stageApp, 'THIRD_PARTY_NOTICES.md'));
    } else {
      throw new Error(`Missing required THIRD_PARTY_NOTICES.md at ${noticesSrc}`);
    }
    fs.writeFileSync(path.join(stageApp, 'SOURCE.txt'), sourceNotice, 'utf8');

    fs.mkdirSync(stageSvc, { recursive: true });
    copyDir(serviceDist, path.join(stageSvc, 'dist'));
    fs.copyFileSync(path.join(serviceDir, 'services.json'), path.join(stageSvc, 'services.json'));
    fs.copyFileSync(licenseSrc, path.join(stageSvc, 'LICENSE'));
    fs.writeFileSync(path.join(stageSvc, 'SOURCE.txt'), sourceNotice, 'utf8');
    // Minimal runtime package.json with zero devDependencies
    const svcPkg = JSON.parse(fs.readFileSync(path.join(serviceDir, 'package.json'), 'utf8'));
    fs.writeFileSync(
      path.join(stageSvc, 'package.json'),
      JSON.stringify({ name: svcPkg.name, version: svcPkg.version, main: 'dist/index.js', private: true }, null, 2) + '\n',
      'utf8',
    );

    const appBytes = dirSize(stageApp);
    const svcBytes = dirSize(stageSvc);
    console.log(`Staging app: ${(appBytes / 1024).toFixed(1)} KB | service: ${(svcBytes / 1024).toFixed(1)} KB`);

    fs.mkdirSync(outDir, { recursive: true });
    execSync(`ares-package --no-minify "${stageApp}" "${stageSvc}" -o "${outDir}"`, { stdio: 'inherit' });

    const ipks = fs.readdirSync(outDir).filter((f) => f.endsWith('.ipk')).sort();
    for (const ipk of ipks) {
      const size = fs.statSync(path.join(outDir, ipk)).size;
      console.log(`Packaged: ${path.join(outDir, ipk)} (${(size / (1024 * 1024)).toFixed(2)} MB)`);
    }
  } finally {
    fs.rmSync(stage, { recursive: true, force: true });
  }
}

main();
