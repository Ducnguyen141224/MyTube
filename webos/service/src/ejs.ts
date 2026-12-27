/**
 * Runs yt-dlp/ejs (Unlicense) + meriyah (ISC) + astring (MIT) directly inside
 * Node's built-in V8 `vm` sandbox — zero external binaries (no Deno/QuickJS/Python).
 *
 * Ported from Stream-Tube-Desktop `src/api/jsc.rs` (MIT).
 */
import { spawn } from 'child_process';
import fs from 'fs';
import path from 'path';
import vm from 'vm';
import * as http from './http';
import { LruCache } from './lru';
import { resolveDataDir } from './store';

export interface PlayerScript {
  id: string;
  js: string;
  sts?: number;
  filePath?: string;
}

export interface SolvedChallenges {
  n: Record<string, string>;
  sig: Record<string, string>;
}

const PLAYER_TTL_MS = 3600 * 1000;
const SOLVE_TIMEOUT_MS = 15000;

let cachedPlayerMeta: { id: string; sts?: number; filePath: string; at: number } | null = null;
const solvedCache = new LruCache<string, string>(512);

const STRUCTURED_CLONE_POLYFILL = `
if (typeof Object.hasOwn !== 'function') {
  Object.hasOwn = function(obj, key) { return Object.prototype.hasOwnProperty.call(obj, key); };
}
if (typeof String.prototype.replaceAll !== 'function') {
  String.prototype.replaceAll = function(search, replacement) {
    if (search instanceof RegExp) {
      if (!search.global) throw new TypeError('replaceAll must be called with a global RegExp');
      return this.replace(search, replacement);
    }
    return this.split(String(search)).join(String(replacement));
  };
}
if (typeof Array.prototype.at !== 'function') {
  Array.prototype.at = function(idx) {
    var n = Math.trunc(Number(idx)) || 0;
    if (n < 0) n += this.length;
    return n < 0 || n >= this.length ? undefined : this[n];
  };
}
if (typeof String.prototype.at !== 'function') {
  String.prototype.at = function(idx) {
    var n = Math.trunc(Number(idx)) || 0;
    if (n < 0) n += this.length;
    return n < 0 || n >= this.length ? undefined : this.charAt(n);
  };
}
if (typeof structuredClone === 'undefined') {
  globalThis.structuredClone = function(root) {
    var seen = new Map();
    function copy(v) {
      if (typeof v === 'function' || typeof v === 'symbol') throw new TypeError('value could not be cloned');
      if (v === null || typeof v !== 'object') return v;
      if (seen.has(v)) return seen.get(v);
      if (v instanceof RegExp) return new RegExp(v.source, v.flags);
      if (v instanceof Date) return new Date(v.getTime());
      var out;
      if (v instanceof Map) { out = new Map(); seen.set(v, out); v.forEach(function(x, k) { out.set(copy(k), copy(x)); }); return out; }
      if (v instanceof Set) { out = new Set(); seen.set(v, out); v.forEach(function(x) { out.add(copy(x)); }); return out; }
      out = Array.isArray(v) ? new Array(v.length) : {};
      seen.set(v, out);
      var keys = Object.keys(v);
      for (var i = 0; i < keys.length; i++) out[keys[i]] = copy(v[keys[i]]);
      return out;
    }
    return copy(root);
  };
}
`;

export function parsePlayerId(apiScript: string): string | undefined {
  let idx = apiScript.indexOf('player\\/');
  if (idx >= 0) idx += 8;
  else {
    idx = apiScript.indexOf('player/');
    if (idx < 0) return undefined;
    idx += 7;
  }
  const id = apiScript.slice(idx).match(/^[0-9a-fA-F]{8}/);
  return id ? id[0] : undefined;
}

export function parseSignatureTimestamp(js: string): number | undefined {
  const m = js.match(/signatureTimestamp[:=](\d+)/);
  return m ? Number(m[1]) : undefined;
}

function writePlayerToDisk(id: string, js: string): string {
  const dir = path.join(resolveDataDir(), 'ejs-cache');
  fs.mkdirSync(dir, { recursive: true });
  // Prune old player files so disk stays tiny (< 4 MB)
  try {
    const files = fs.readdirSync(dir);
    for (let i = 0; i < files.length; i++) {
      if (files[i] !== `player-${id}.js` && files[i].startsWith('player-')) {
        fs.unlinkSync(path.join(dir, files[i]));
      }
    }
  } catch {
    // ignore cleanup error
  }
  const filePath = path.join(dir, `player-${id}.js`);
  const tmpPath = `${filePath}.${process.pid}.tmp`;
  fs.writeFileSync(tmpPath, js, 'utf8');
  try {
    fs.renameSync(tmpPath, filePath);
  } catch {
    if (fs.existsSync(filePath)) fs.unlinkSync(filePath);
    fs.renameSync(tmpPath, filePath);
  }
  return filePath;
}

export async function getPlayer(forceRefresh = false): Promise<PlayerScript> {
  if (
    !forceRefresh &&
    cachedPlayerMeta &&
    Date.now() - cachedPlayerMeta.at < PLAYER_TTL_MS &&
    fs.existsSync(cachedPlayerMeta.filePath)
  ) {
    return {
      id: cachedPlayerMeta.id,
      js: '',
      sts: cachedPlayerMeta.sts,
      filePath: cachedPlayerMeta.filePath,
    };
  }
  const api = await http.getText('https://www.youtube.com/iframe_api');
  const id = parsePlayerId(api);
  if (!id) throw new Error('No player id in iframe_api');

  if (
    !forceRefresh &&
    cachedPlayerMeta &&
    cachedPlayerMeta.id === id &&
    fs.existsSync(cachedPlayerMeta.filePath)
  ) {
    cachedPlayerMeta.at = Date.now();
    return {
      id: cachedPlayerMeta.id,
      js: '',
      sts: cachedPlayerMeta.sts,
      filePath: cachedPlayerMeta.filePath,
    };
  }

  const diskPath = path.join(resolveDataDir(), 'ejs-cache', `player-${id}.js`);
  let js: string;
  let filePath: string;
  if (!forceRefresh && fs.existsSync(diskPath)) {
    js = fs.readFileSync(diskPath, 'utf8');
    filePath = diskPath;
  } else {
    js = await http.getText(`https://www.youtube.com/s/player/${id}/tv-player-ias.vflset/tv-player-ias.js`);
    filePath = writePlayerToDisk(id, js);
  }
  const sts = parseSignatureTimestamp(js);
  cachedPlayerMeta = { id, sts, filePath, at: Date.now() };
  // Do NOT keep the ~2.5 MB player JS string pinned in RAM inside the daemon!
  return { id, js: '', sts, filePath };
}

function findEjsDir(): string {
  const candidates = [
    path.join(__dirname, 'ejs'),
    path.resolve(__dirname, '..', 'dist', 'ejs'),
    path.resolve(__dirname, '..', '..', '..', 'shared', 'ejs'),
  ];
  for (let i = 0; i < candidates.length; i++) {
    const dir = candidates[i];
    if (
      fs.existsSync(path.join(dir, 'yt.solver.lib.min.js')) &&
      fs.existsSync(path.join(dir, 'yt.solver.core.min.js'))
    ) {
      return dir;
    }
  }
  throw new Error('Missing yt-dlp/ejs solver scripts (yt.solver.lib.min.js / yt.solver.core.min.js)');
}

export function loadBundledScripts(): { lib: string; core: string } {
  const dir = findEjsDir();
  return {
    lib: fs.readFileSync(path.join(dir, 'yt.solver.lib.min.js'), 'utf8'),
    core: fs.readFileSync(path.join(dir, 'yt.solver.core.min.js'), 'utf8'),
  };
}

export function buildSolverProgram(lib: string, core: string, data: unknown): string {
  return (
    STRUCTURED_CLONE_POLYFILL +
    '\n' +
    lib +
    '\nif (typeof lib !== "undefined" && lib) { Object.assign(globalThis, lib); }\n' +
    'var require = function(name) { return (globalThis.lib && globalThis.lib[name]) || globalThis[name]; };\n' +
    core +
    '\nvar __jsc = typeof jsc === "function" ? jsc : (jsc && jsc.default);\n' +
    'if (typeof __jsc !== "function") throw new Error("jsc export missing");\n' +
    '__output = JSON.stringify(__jsc(' +
    JSON.stringify(data) +
    '));\n'
  );
}

/**
 * Executes a solver program in an isolated V8 vm context (no filesystem, network, or process access).
 */
export function runInSandbox(program: string, timeoutMs = SOLVE_TIMEOUT_MS): string {
  const sandbox: Record<string, unknown> = {
    __output: '',
    console: {
      log: () => {},
      warn: () => {},
      error: () => {},
    },
  };
  sandbox.globalThis = sandbox;
  const context = vm.createContext(sandbox, {
    codeGeneration: { strings: true, wasm: false },
  });
  vm.runInContext(program, context, { timeout: timeoutMs, filename: 'yt-ejs-solver.js' });
  return typeof sandbox.__output === 'string' ? sandbox.__output : '';
}

const CHILD_WORKER_SOURCE = `
var fs = require('fs');
var path = require('path');
var vm = require('vm');
var raw = '';
process.stdin.setEncoding('utf8');
process.stdin.on('data', function(c) { raw += c; });
process.stdin.on('end', function() {
  try {
    var job = JSON.parse(raw);
    var lib = fs.readFileSync(path.join(job.ejsDir, 'yt.solver.lib.min.js'), 'utf8');
    var core = fs.readFileSync(path.join(job.ejsDir, 'yt.solver.core.min.js'), 'utf8');
    var playerJs = job.playerFile ? fs.readFileSync(job.playerFile, 'utf8') : job.playerJs;
    var polyfill = job.polyfill;
    var data = { type: 'player', player: playerJs, requests: job.requests, output_preprocessed: false };
    var program = polyfill + '\\n' + lib +
      '\\nif (typeof lib !== "undefined" && lib) { Object.assign(globalThis, lib); }\\n' +
      'var require = function(name) { return (globalThis.lib && globalThis.lib[name]) || globalThis[name]; };\\n' +
      core +
      '\\nvar __jsc = typeof jsc === "function" ? jsc : (jsc && jsc.default);\\n' +
      'if (typeof __jsc !== "function") throw new Error("jsc export missing");\\n' +
      '__output = JSON.stringify(__jsc(' + JSON.stringify(data) + '));\\n';
    var sandbox = { __output: '', console: { log: function(){}, warn: function(){}, error: function(){} } };
    sandbox.globalThis = sandbox;
    var ctx = vm.createContext(sandbox, { codeGeneration: { strings: true, wasm: false } });
    vm.runInContext(program, ctx, { timeout: job.timeoutMs || 15000, filename: 'yt-ejs-solver.js' });
    process.stdout.write(typeof sandbox.__output === 'string' ? sandbox.__output : '');
  } catch (e) {
    process.stdout.write(JSON.stringify({ type: 'error', error: e && e.message ? e.message : String(e) }));
  }
});
`;

function runInChildProcess(
  ejsDir: string,
  player: PlayerScript,
  requests: Array<{ type: 'n' | 'sig'; challenges: string[] }>,
  timeoutMs = SOLVE_TIMEOUT_MS,
): Promise<string> {
  return new Promise((resolve, reject) => {
    const child = spawn(process.execPath, ['-e', CHILD_WORKER_SOURCE], {
      stdio: ['pipe', 'pipe', 'pipe'],
    });
    let stdout = '';
    let stderr = '';
    let done = false;
    const timer = setTimeout(() => {
      if (done) return;
      done = true;
      child.kill('SIGKILL');
      reject(new Error('ejs worker timeout'));
    }, timeoutMs + 5000);
    child.stdout.on('data', (c: Buffer) => { stdout += c.toString('utf8'); });
    child.stderr.on('data', (c: Buffer) => { stderr += c.toString('utf8'); });
    child.on('error', (err) => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      reject(err);
    });
    child.on('close', (code) => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      if (stdout.trim()) resolve(stdout);
      else reject(new Error(`ejs worker exited (${code}): ${stderr.slice(0, 200)}`));
    });
    const job = JSON.stringify({
      ejsDir,
      playerFile: player.filePath,
      playerJs: player.filePath ? undefined : player.js,
      requests,
      polyfill: STRUCTURED_CLONE_POLYFILL,
      timeoutMs,
    });
    child.stdin.on('error', () => {
      // Ignore EPIPE if worker exits early
    });
    child.stdin.write(job);
    child.stdin.end();
  });
}

function storeSolvedResponses(
  playerId: string,
  requests: Array<{ type: 'n' | 'sig'; challenges: string[] }>,
  raw: string,
  out: SolvedChallenges,
): SolvedChallenges {
  const parsed = JSON.parse(raw) as {
    type?: string;
    error?: string;
    responses?: Array<{ type?: string; error?: string; data?: Record<string, string> }>;
  };

  if (parsed.type === 'error') {
    throw new Error(`ejs solver: ${parsed.error || 'unknown error'}`);
  }
  if (!Array.isArray(parsed.responses)) {
    throw new Error('ejs solver: missing responses');
  }

  const responses = parsed.responses;
  for (let i = 0; i < requests.length && i < responses.length; i++) {
    const req = requests[i];
    const resp = responses[i];
    if (!resp || resp.type === 'error' || !resp.data) continue;
    const dataMap = resp.data;
    const keys = Object.keys(dataMap);
    for (let j = 0; j < keys.length; j++) {
      const challenge = keys[j];
      const solved = dataMap[challenge];
      if (typeof solved !== 'string') continue;
      const prefix = req.type === 'sig' ? 's' : 'n';
      solvedCache.set(`${playerId}|${prefix}|${challenge}`, solved);
      if (req.type === 'sig') out.sig[challenge] = solved;
      else out.n[challenge] = solved;
    }
  }
  return out;
}

function collectPending(playerId: string, nList: string[], sigList: string[]) {
  const out: SolvedChallenges = { n: {}, sig: {} };
  const todoNSet = new Set<string>();
  const todoSigSet = new Set<string>();

  for (let i = 0; i < nList.length; i++) {
    const c = nList[i];
    const cached = solvedCache.get(`${playerId}|n|${c}`);
    if (cached !== undefined) out.n[c] = cached;
    else todoNSet.add(c);
  }
  for (let i = 0; i < sigList.length; i++) {
    const c = sigList[i];
    const cached = solvedCache.get(`${playerId}|s|${c}`);
    if (cached !== undefined) out.sig[c] = cached;
    else todoSigSet.add(c);
  }

  const todoN = Array.from(todoNSet);
  const todoSig = Array.from(todoSigSet);
  const requests: Array<{ type: 'n' | 'sig'; challenges: string[] }> = [];
  if (todoN.length > 0) requests.push({ type: 'n', challenges: todoN });
  if (todoSig.length > 0) requests.push({ type: 'sig', challenges: todoSig });
  return { out, requests };
}

/**
 * Solves `n` and signature challenges in a short-lived Node subprocess so the
 * OS reclaims 100% of V8 AST/compiler memory immediately (keeps service RSS < 35 MB!).
 * Falls back to in-process V8 `vm` only if child process spawn fails.
 */
export async function solve(
  player: PlayerScript,
  nList: string[],
  sigList: string[],
): Promise<SolvedChallenges> {
  const { out, requests } = collectPending(player.id, nList, sigList);
  if (requests.length === 0) return out;
  const ejsDir = findEjsDir();
  try {
    const raw = await runInChildProcess(ejsDir, player, requests);
    return storeSolvedResponses(player.id, requests, raw, out);
  } catch {
    const js = player.js || (player.filePath ? fs.readFileSync(player.filePath, 'utf8') : '');
    return solveWithScripts({ ...player, js }, nList, sigList);
  }
}

export function solveWithScripts(
  player: PlayerScript,
  nList: string[],
  sigList: string[],
  scripts?: { lib: string; core: string },
): SolvedChallenges {
  const { out, requests } = collectPending(player.id, nList, sigList);
  if (requests.length === 0) return out;

  const { lib, core } = scripts || loadBundledScripts();
  const data = {
    type: 'player',
    player: player.js || (player.filePath ? fs.readFileSync(player.filePath, 'utf8') : ''),
    requests,
    output_preprocessed: false,
  };
  const program = buildSolverProgram(lib, core, data);
  const raw = runInSandbox(program);
  return storeSolvedResponses(player.id, requests, raw, out);
}

export function clearEjsCache(): void {
  solvedCache.clear();
  cachedPlayerMeta = null;
}

export function ejsCacheSize(): number {
  return solvedCache.size;
}
