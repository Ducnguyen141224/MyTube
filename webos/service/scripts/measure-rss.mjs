#!/usr/bin/env node
// Starts the compiled production bundle dist/index.js in dev mode and measures real baseline RSS,
// heap usage, and net overhead above an empty Node process on the host runtime.
import { execFileSync, spawn } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const entry = path.resolve(__dirname, '..', 'dist', 'index.js');
const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'mytube-rss-'));
const port = 17991;

function getJson(url) {
  return new Promise((resolve, reject) => {
    http
      .get(url, (res) => {
        let data = '';
        res.on('data', (c) => (data += c));
        res.on('end', () => {
          try {
            resolve(JSON.parse(data));
          } catch (e) {
            reject(e);
          }
        });
      })
      .on('error', reject);
  });
}

async function waitForHealth(url, tries = 40) {
  for (let i = 0; i < tries; i++) {
    try {
      return await getJson(url);
    } catch {
      await new Promise((r) => setTimeout(r, 100));
    }
  }
  throw new Error('Service did not become healthy in time');
}

function measureEmptyNodeRssMb() {
  const out = execFileSync(process.execPath, ['-e', 'process.stdout.write(String(process.memoryUsage().rss))'], {
    encoding: 'utf8',
  });
  return Number(out) / (1024 * 1024);
}

async function main() {
  const emptyNodeMb = measureEmptyNodeRssMb();
  const child = spawn(process.execPath, [entry, '--dev', `--port=${port}`], {
    env: { ...process.env, MYTUBE_DATA_DIR: tmpDir },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let stderr = '';
  child.stderr.on('data', (c) => (stderr += c.toString()));
  try {
    await waitForHealth(`http://127.0.0.1:${port}/health`);
    await new Promise((r) => setTimeout(r, 300));
    const after = await getJson(`http://127.0.0.1:${port}/health`);
    const overheadMb = after.rssMb - emptyNodeMb;
    const bundleKb = fs.statSync(entry).size / 1024;
    console.log(
      `[rss-check] Node ${process.version} (${process.platform}):\n` +
        `  bundle dist/index.js : ${bundleKb.toFixed(1)} KB\n` +
        `  empty Node baseline  : ${emptyNodeMb.toFixed(2)} MB RSS\n` +
        `  service total RSS    : ${after.rssMb.toFixed(2)} MB RSS (net overhead: +${overheadMb.toFixed(2)} MB)\n` +
        `  JS heapUsed/heapTotal: ${after.heapUsedMb.toFixed(2)} MB / ${after.heapTotalMb.toFixed(2)} MB | external: ${after.externalMb.toFixed(2)} MB\n` +
        `  estimated webOS RSS  : ~${(20 + overheadMb).toFixed(1)} MB (on webOS Node 14/16 Linux ~20 MB base)\n` +
        `  proxy                : ${after.proxyBase}`,
    );
    // Gate on net service overhead (< 18 MB above empty Node) and JS heapUsed (< 15 MB)
    if (overheadMb > 18 || after.heapUsedMb > 15) {
      throw new Error(`Service memory overhead too high: +${overheadMb.toFixed(2)} MB RSS, heapUsed ${after.heapUsedMb.toFixed(2)} MB`);
    }
  } finally {
    child.kill('SIGTERM');
    fs.rmSync(tmpDir, { recursive: true, force: true });
    if (stderr.trim()) console.error(stderr.trim());
  }
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
