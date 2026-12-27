import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { parseCommentSortTokens } from '../src/innertube';
import { atomicWriteJsonWithOps, redactSecrets, Store } from '../src/store';
import { checkForUpdate, compareSemver, parseSemver, resetUpdateCache } from '../src/updater';
import { WatchReporter } from '../src/watchReporter';
import { store } from '../src/store';
import { buildSolverProgram, runInSandbox } from '../src/ejs';

test('W01: Node 12 VM polyfills handle Object.hasOwn, replaceAll, at(), and structuredClone', () => {
  const core = [
    'var jsc = function() {',
    '  var o = { a: 1 };',
    '  var has = Object.hasOwn(o, "a") && !Object.hasOwn(o, "toString");',
    '  var rep = "a-b-c".replaceAll("-", "_");',
    '  var arrAt = [10, 20, 30].at(-1);',
    '  var strAt = "xyz".at(-1);',
    '  var c = structuredClone({ arr: [1, 2], re: /x/i });',
    '  c.arr[0] = 9;',
    '  return { has: has, rep: rep, arrAt: arrAt, strAt: strAt, orig: c.arr[0] };',
    '};',
  ].join('\n');
  const out = JSON.parse(runInSandbox(buildSolverProgram('var lib = {};', core, {})));
  assert.deepEqual(out, { has: true, rep: 'a_b_c', arrAt: 30, strAt: 'z', orig: 9 });
});

test('W08: WatchReporter saves local history via cached metadata or fallback when video arg omitted', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'mytube-w08-'));
  const prevDir = process.env.MYTUBE_DATA_DIR;
  try {
    store.reconfigure(tmpDir);
    store.setIncognito(false);
    store.updateSettings({ historyEnabled: true, reportWatchHistory: false });
    const reporter = new WatchReporter();
    reporter.rememberVideo({
      id: 'w08Vid00001',
      title: 'Cached Title',
      channelName: 'Cached Channel',
      thumbnail: 'https://i.ytimg.com/vi/w08Vid00001/hqdefault.jpg',
      isLive: false,
      isShort: false,
      isUpcoming: false,
      isMembersOnly: false,
    });
    const res1 = await reporter.report('start', 'w08Vid00001', 15, 120);
    assert.equal(res1.savedLocal, true);
    const h1 = store.getHistory('', 10).find((e) => e.video.id === 'w08Vid00001');
    assert.ok(h1);
    assert.equal(h1.video.title, 'Cached Title');
    assert.equal(h1.progress, 15);

    // Even completely unseen videoId saves a local history stub on start/tick
    const res2 = await reporter.report('tick', 'w08Vid00002', 30, 90);
    assert.equal(res2.savedLocal, true);
    assert.ok(store.getHistory('', 10).some((e) => e.video.id === 'w08Vid00002'));

    // Incognito still strictly blocks local history writes
    store.setIncognito(true);
    const res3 = await reporter.report('start', 'w08Vid00003', 5, 60);
    assert.equal(res3.savedLocal, false);
    assert.ok(!store.getHistory('', 10).some((e) => e.video.id === 'w08Vid00003'));
    store.setIncognito(false);
  } finally {
    if (prevDir) process.env.MYTUBE_DATA_DIR = prevDir;
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test('W11: parseCommentSortTokens maps Top, Timed, and Newest tokens across EN and VI labels', () => {
  const en = parseCommentSortTokens([
    { title: 'Top comments', serviceEndpoint: { continuationCommand: { token: 'TOK_TOP' } } },
    { title: 'Timed', serviceEndpoint: { continuationCommand: { token: 'TOK_TIMED' } } },
    { title: 'Newest first', serviceEndpoint: { continuationCommand: { token: 'TOK_NEW' } } },
  ]);
  assert.deepEqual(en, { top: 'TOK_TOP', timed: 'TOK_TIMED', newest: 'TOK_NEW' });

  const viReordered = parseCommentSortTokens([
    { title: { simpleText: 'Mới nhất' }, serviceEndpoint: { continuationCommand: { token: 'VI_NEW' } } },
    { title: { simpleText: 'Hàng đầu' }, serviceEndpoint: { continuationCommand: { token: 'VI_TOP' } } },
    { title: { simpleText: 'Theo thời gian' }, serviceEndpoint: { continuationCommand: { token: 'VI_TIME' } } },
  ]);
  assert.deepEqual(viReordered, { top: 'VI_TOP', timed: 'VI_TIME', newest: 'VI_NEW' });
});

test('W16: atomicWriteJsonWithOps retries transient EBUSY and preserves original file on fatal rename failure', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'mytube-w16-'));
  const target = path.join(dir, 'state.json');
  try {
    fs.writeFileSync(target, JSON.stringify({ intact: 'old-data' }), 'utf8');

    // Case 1: Fatal rename failure MUST keep old file untouched and clean up temp files
    assert.throws(
      () =>
        atomicWriteJsonWithOps(target, { intact: 'new-data' }, {
          renameSync: () => {
            const e = new Error('simulated EPERM') as NodeJS.ErrnoException;
            e.code = 'EPERM';
            throw e;
          },
        }),
      /simulated EPERM/,
    );
    assert.deepEqual(JSON.parse(fs.readFileSync(target, 'utf8')), { intact: 'old-data' });
    assert.deepEqual(fs.readdirSync(dir), ['state.json']); // no leftover .tmp

    // Case 2: Transient EBUSY once, then succeeds on retry
    let calls = 0;
    atomicWriteJsonWithOps(target, { intact: 'updated-data' }, {
      renameSync: (oldP, newP) => {
        calls++;
        if (calls === 1) {
          const e = new Error('busy') as NodeJS.ErrnoException;
          e.code = 'EBUSY';
          throw e;
        }
        fs.renameSync(oldP, newP);
      },
    });
    assert.equal(calls, 2);
    assert.deepEqual(JSON.parse(fs.readFileSync(target, 'utf8')), { intact: 'updated-data' });

    // Case 3: Corrupt state.json is preserved to state.json.corrupt.* on reload
    fs.writeFileSync(target, '{broken-json', 'utf8');
    new Store(dir);
    assert.ok(fs.readdirSync(dir).some((f) => f.startsWith('state.json.corrupt.')));
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('W19: backup redacts oauthClientSecret and auth tokens; redactSecrets scrubs logs/errors', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'mytube-w19-'));
  try {
    const s = new Store(dir);
    s.updateSettings({ oauthClientId: 'custom-id', oauthClientSecret: 'SUPER_SECRET_VALUE' });
    s.setAuth({ accessToken: 'ACC_TOK_123', refreshToken: 'REF_TOK_456', expiresAt: 9999999999 });
    const backup = s.exportBackup();
    const json = JSON.stringify(backup);
    assert.equal(backup.settings.oauthClientSecret, '');
    assert.equal(json.includes('SUPER_SECRET_VALUE'), false);
    assert.equal(json.includes('ACC_TOK_123'), false);
    assert.equal(json.includes('REF_TOK_456'), false);

    const scrubbed = redactSecrets('Authorization: Bearer ya29.abc123 {"refresh_token":"1//secret"} client_secret=xyz999');
    assert.equal(scrubbed.includes('ya29.abc123'), false);
    assert.equal(scrubbed.includes('1//secret'), false);
    assert.equal(scrubbed.includes('xyz999'), false);
    assert.ok(scrubbed.includes('[REDACTED]'));
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('U01-webOS: updateCheck handles unconfigured, invalid repo, semver, downgrade, prerelease, throttle, and self-install flag', async () => {
  resetUpdateCache();
  assert.ok(compareSemver(parseSemver('1.2.0')!, parseSemver('1.1.9')!) > 0);
  assert.ok(compareSemver(parseSemver('1.2.0-beta.1')!, parseSemver('1.2.0')!) < 0);

  // Unconfigured repo (no fake placeholder!)
  const uncfg = await checkForUpdate({ currentVersion: '1.0.0', repo: '' });
  assert.equal(uncfg.configured, false);
  assert.equal(uncfg.hasUpdate, false);
  assert.equal(uncfg.canSelfInstall, false);
  assert.equal(uncfg.installMode, 'store_or_devmode');
  assert.equal(uncfg.reason, 'not_configured');

  // Invalid repo
  const bad = await checkForUpdate({ currentVersion: '1.0.0', repo: 'https://evil.com/x' });
  assert.equal(bad.configured, false);
  assert.equal(bad.reason, 'invalid_repo');

  // Stable skips prerelease & rejects downgrade & honors throttle
  let fetches = 0;
  const mockReleases = [
    { tag_name: 'v2.0.0-beta.1', prerelease: true, html_url: 'https://github.com/org/app/releases/tag/v2.0.0-beta.1' },
    { tag_name: 'v1.5.0', prerelease: false, body: 'Fix playback', html_url: 'https://github.com/org/app/releases/tag/v1.5.0', published_at: '2026-12-01T00:00:00Z' },
    { tag_name: 'v9.9.9', prerelease: false, html_url: 'https://evil.example/releases/tag/v9.9.9' }, // rejected wrong host!
  ];
  const fetcher = async () => {
    fetches++;
    return mockReleases;
  };
  const upd = await checkForUpdate({ currentVersion: '1.0.0', repo: 'org/app', includePrerelease: false, fetchReleases: fetcher, nowMs: 1000 });
  assert.equal(upd.configured, true);
  assert.equal(upd.hasUpdate, true);
  assert.equal(upd.latestVersion, '1.5.0');
  assert.equal(upd.canSelfInstall, false);
  assert.equal(upd.installMode, 'store_or_devmode');
  assert.equal(fetches, 1);

  // Within 6h auto-check throttle -> cached result
  const throttled = await checkForUpdate({ currentVersion: '1.0.0', repo: 'org/app', includePrerelease: false, fetchReleases: fetcher, nowMs: 5000 });
  assert.equal(throttled.throttled, true);
  assert.equal(fetches, 1);

  // Downgrade blocked when installed version is newer
  const down = await checkForUpdate({ currentVersion: '2.0.0', repo: 'org/app', force: true, fetchReleases: fetcher, nowMs: 6000 });
  assert.equal(down.hasUpdate, false);
  assert.equal(down.reason, 'downgrade_skipped');

  // Include prerelease picks 2.0.0-beta.1
  const pre = await checkForUpdate({ currentVersion: '1.5.0', repo: 'org/app', includePrerelease: true, force: true, fetchReleases: fetcher, nowMs: 7000 });
  assert.equal(pre.hasUpdate, true);
  assert.equal(pre.latestVersion, '2.0.0-beta.1');
});
