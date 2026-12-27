import test from 'node:test';
import assert from 'node:assert/strict';
import {
  clearEjsCache,
  ejsCacheSize,
  loadBundledScripts,
  parsePlayerId,
  parseSignatureTimestamp,
  runInSandbox,
  buildSolverProgram,
  solveWithScripts,
} from '../src/ejs';
import { isStyledVtt, renderWebVtt } from '../src/captions';

test('ejs parses player_id and signatureTimestamp', () => {
  const api = "var scriptUrl = 'https:\\/\\/www.youtube.com\\/s\\/player\\/b485e332\\/www-widgetapi.vflset\\/www-widgetapi.js';";
  assert.equal(parsePlayerId(api), 'b485e332');
  assert.equal(parsePlayerId('https://www.youtube.com/s/player/0123abcd/base.js'), '0123abcd');
  assert.equal(parsePlayerId('no player'), undefined);
  assert.equal(parseSignatureTimestamp('a={signatureTimestamp:20779,b:1}'), 20779);
  assert.equal(parseSignatureTimestamp('signatureTimestamp=20780&x=1'), 20780);
});

test('ejs sandbox solves n and sig with module shim and LRU cache', () => {
  clearEjsCache();
  const lib = 'var lib = { lib: { meriyah: { parse: function(v) { return "M:" + v; } }, astring: {} } };';
  const core = [
    'var jsc = (function() {',
    '  var parser = require("meriyah");',
    '  return { default: function(data) {',
    '    var responses = data.requests.map(function(req) {',
    '      var out = {};',
    '      req.challenges.forEach(function(c) { out[c] = req.type + ":" + parser.parse(c) + ":" + data.player; });',
    '      return { type: "result", data: out };',
    '    });',
    '    return { type: "result", responses: responses };',
    '  } };',
    '})();',
  ].join('\n');

  const res = solveWithScripts({ id: 'deadbeef', js: 'PL' }, ['abc'], ['xyz'], { lib, core });
  assert.equal(res.n.abc, 'n:M:abc:PL');
  assert.equal(res.sig.xyz, 'sig:M:xyz:PL');
  assert.equal(ejsCacheSize(), 2);

  // Second call hits cache even with broken scripts
  const cached = solveWithScripts({ id: 'deadbeef', js: 'PL' }, ['abc'], ['xyz'], { lib: '', core: 'throw new Error("should not run");' });
  assert.equal(cached.n.abc, 'n:M:abc:PL');
  assert.equal(cached.sig.xyz, 'sig:M:xyz:PL');
});

test('ejs structuredClone polyfill works and bundled yt-dlp/ejs scripts load in VM', () => {
  const core =
    'var jsc = function() { var a = { x: [1, 2], r: /ab/gi }; a.self = a; var b = structuredClone(a); b.x[0] = 9; return [b.self === b, a.x[0], b.r.flags]; };';
  const out = runInSandbox(buildSolverProgram('var lib = {};', core, {}));
  assert.equal(out, '[true,1,"gi"]');

  const scripts = loadBundledScripts();
  assert.ok(scripts.lib.length > 50000, 'yt.solver.lib.min.js should be bundled');
  assert.ok(scripts.core.length > 1000, 'yt.solver.core.min.js should be bundled');
  const loaded = runInSandbox(
    scripts.lib +
      '\nif (typeof lib !== "undefined" && lib) Object.assign(globalThis, lib);\n' +
      'var require = function(n) { return (globalThis.lib && globalThis.lib[n]) || globalThis[n]; };\n' +
      scripts.core +
      '\n__output = typeof (typeof jsc === "function" ? jsc : (jsc && jsc.default));\n',
  );
  assert.equal(loaded, 'function');
});

test('captions apply SmartTube repeated-line rolling dedup only to auto tracks', () => {
  const rolling = 'WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nOh\n\n00:00:01.000 --> 00:00:02.000\nOh, oh\n\n';
  assert.equal(
    renderWebVtt(rolling, false),
    'WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nOh\n\n00:00:01.000 --> 00:00:02.000\n, oh\n\n'.replace(', oh', 'Oh, oh'),
  );
  assert.equal(
    renderWebVtt(rolling, true),
    'WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nOh\n\n00:00:01.000 --> 00:00:02.000\n, oh\n\n',
  );

  const styled =
    'WEBVTT\nKind: captions\nStyle:\n::cue(c.color847BAF) { color: rgb(132,123,175); }\n##\n\n' +
    '00:00:07.124 --> 00:00:07.391 line:64%\n<c.color847BAF>\u200b Hey, </c><c.color000000>listen\u200b</c>\n\n' +
    '00:00:07.391 --> 00:00:07.858 line:64%\n<c.color847BAF>\u200b Hey, </c><c.colorC7BE3D>listen\u200b</c>\n\n' +
    '00:00:08.000 --> 00:00:09.000 position:50%\n<i>kiete shimaitai</i>\n<i>Mix&amp;Mastering</i>\n\n';
  assert.equal(isStyledVtt(styled), true);
  assert.equal(
    renderWebVtt(styled, false),
    'WEBVTT\n\n00:00:07.124 --> 00:00:07.858\nHey, listen\n\n00:00:08.000 --> 00:00:09.000\nkiete shimaitai\nMix&amp;Mastering\n\n',
  );
});
