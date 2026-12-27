/**
 * WebVTT caption normalizer with SmartTube repeated-line rolling dedup.
 *
 * Attributions:
 * - Repeated-line rolling fix adapted from SmartTube (MIT License):
 *   com.liskovsoft.smartyoutubetv2.common.exoplayer.other.SubtitleManager
 * - WebVTT percentage & trim semantics adapted from ExoPlayer (Apache-2.0 License):
 *   com.google.android.exoplayer2.text.webvtt.WebvttParserUtil
 * - Timeline algorithm ported from Stream-Tube-Desktop `src/player/captions.rs` (MIT License).
 */

const MAX_CUE_MS = 10000;
const MAX_INPUT_BYTES = 4 * 1024 * 1024;
const MAX_CUE_BYTES = 64 * 1024;
const MAX_OUTPUT_BYTES = 8 * 1024 * 1024;
const MAX_ACTIVE = 256;
const MAX_LINE_LEN = 42;

interface Cue {
  start: number;
  end: number;
  text: string;
  positioned: boolean;
}

class Normalizer {
  buffer: string | null = null;

  apply(cues: string[]): string[] {
    const out: string[] = [];
    for (let i = 0; i < cues.length; i++) {
      const text = cues[i];
      if (text.endsWith('\n') || text.endsWith(' ')) {
        this.buffer = text;
      } else if (text.indexOf('\n') >= 0) {
        const value =
          this.buffer !== null && text.indexOf(this.buffer) >= 0
            ? text.split(this.buffer).join('').split('\n').join('')
            : text;
        out.push(value);
        const parts = text.split('\n');
        this.buffer = parts.length === 2 ? parts[1] : text;
      } else {
        const value = this.buffer !== null ? text.split(this.buffer).join('') : text;
        this.buffer = value;
        out.push(value);
      }
    }
    return out;
  }
}

interface CueEvent {
  starts: number[];
  ends: number[];
}

interface Frame {
  ms: number;
  decoded: string[];
  normalized: string[];
}

function javaTrim(s: string): string {
  let start = 0;
  let end = s.length;
  while (start < end && s.charCodeAt(start) <= 0x20) start++;
  while (end > start && s.charCodeAt(end - 1) <= 0x20) end--;
  return s.slice(start, end);
}

function parseTimestamp(s: string): number | undefined {
  const dot = s.indexOf('.');
  if (dot < 0) return undefined;
  const secondsPart = s.slice(0, dot);
  const frac = s.slice(dot + 1);
  if (frac.length !== 3 || !/^\d{3}$/.test(frac)) return undefined;
  const parts = secondsPart.split(':');
  if (parts.length < 2 || parts.length > 3) return undefined;
  let total = 0;
  for (let i = 0; i < parts.length; i++) {
    if (!/^\d+$/.test(parts[i])) return undefined;
    total = total * 60 + Number(parts[i]);
  }
  return total * 1000 + Number(frac);
}

function formatTimestamp(ms: number): string {
  const pad2 = (n: number) => (n < 10 ? `0${n}` : String(n));
  const pad3 = (n: number) => (n < 10 ? `00${n}` : n < 100 ? `0${n}` : String(n));
  const h = Math.floor(ms / 3600000);
  const m = Math.floor((ms % 3600000) / 60000);
  const s = Math.floor((ms % 60000) / 1000);
  const rem = ms % 1000;
  return `${pad2(h)}:${pad2(m)}:${pad2(s)}.${pad3(rem)}`;
}

function isPositioned(settings: string): boolean {
  const tokens = settings.trim().split(/\s+/);
  for (let i = 0; i < tokens.length; i++) {
    const tok = tokens[i];
    const colon = tok.indexOf(':');
    if (colon < 0) continue;
    const name = tok.slice(0, colon);
    const val = tok.slice(colon + 1).split(',')[0];
    if (name === 'line') {
      if (val.endsWith('%')) {
        const n = Number(val.slice(0, -1));
        if (Number.isFinite(n) && n !== 0) return true;
      } else if (/^-?\d+$/.test(val)) {
        return true;
      }
    } else if (name === 'position' && val.endsWith('%')) {
      const n = Number(val.slice(0, -1));
      if (Number.isFinite(n) && n !== 0) return true;
    }
  }
  return false;
}

const NAMED_ENTITIES: Record<string, string> = {
  amp: '&',
  lt: '<',
  gt: '>',
  quot: '"',
  apos: "'",
  nbsp: '\u00a0',
  lrm: '\u200e',
  rlm: '\u200f',
  ndash: '\u2013',
  mdash: '\u2014',
  hellip: '\u2026',
  lsquo: '\u2018',
  rsquo: '\u2019',
  ldquo: '\u201c',
  rdquo: '\u201d',
  copy: '\u00a9',
  reg: '\u00ae',
};

function decodeEntity(entity: string): string | undefined {
  if (Object.prototype.hasOwnProperty.call(NAMED_ENTITIES, entity)) {
    return NAMED_ENTITIES[entity];
  }
  if (entity.startsWith('#')) {
    const body = entity.slice(1);
    const code = body.startsWith('x') || body.startsWith('X')
      ? parseInt(body.slice(1), 16)
      : parseInt(body, 10);
    if (!Number.isFinite(code) || code <= 0 || code > 0x10ffff) return undefined;
    try {
      return String.fromCodePoint(code);
    } catch {
      return undefined;
    }
  }
  return undefined;
}

const ALLOWED_TAGS = new Set(['b', 'i', 'u', 'c', 'v', 'lang', 'span', 'font', 'strong', 'em']);

function htmlPlain(markup: string, keepNewlines: boolean): string | null {
  let out = '';
  let i = 0;
  while (i < markup.length) {
    const ch = markup[i];
    if (ch === '<') {
      const end = markup.indexOf('>', i + 1);
      if (end < 0) return null;
      const tag = markup.slice(i + 1, end).trim();
      const name = tag.replace(/^\//, '').split(/[\s.\t/]/)[0].toLowerCase();
      if (name === 'br') {
        out += '\n';
      } else if (!ALLOWED_TAGS.has(name) && parseTimestamp(tag) === undefined) {
        return null;
      }
      i = end + 1;
      continue;
    }
    let decoded = ch;
    let step = 1;
    if (ch === '&') {
      const semi = markup.indexOf(';', i + 1);
      if (semi > i && semi - i <= 32) {
        const inner = markup.slice(i + 1, semi);
        if (!/[ \n<&]/.test(inner)) {
          const ent = decodeEntity(inner);
          if (ent === undefined) return null;
          decoded = ent;
          step = semi - i + 1;
        }
      }
    }
    if (decoded === '\n' && keepNewlines) {
      out += '\n';
    } else if (decoded === ' ' || decoded === '\n') {
      if (out.length > 0 && !out.endsWith(' ') && !out.endsWith('\n')) {
        out += ' ';
      }
    } else {
      out += decoded;
    }
    i += step;
  }
  return out;
}

function parseAutoPayload(markup: string): string | null {
  const html = htmlPlain(markup, false);
  if (html === null) return null;
  let out = '';
  let i = 0;
  while (i < html.length) {
    const c = html[i];
    if (c === '<') {
      if (i + 1 >= html.length) break;
      const end = html.indexOf('>', i + 1);
      if (end < 0) break;
      i = end + 1;
    } else if (c === '&') {
      const rest = html.slice(i + 1);
      const semi = rest.indexOf(';');
      const sp = rest.indexOf(' ');
      let end = -1;
      if (semi >= 0 && sp >= 0) end = Math.min(semi, sp);
      else end = Math.max(semi, sp);
      if (end >= 0) {
        const name = rest.slice(0, end);
        if (name === 'lt') out += '<';
        else if (name === 'gt') out += '>';
        else if (name === 'nbsp') out += ' ';
        else if (name === 'amp') out += '&';
        if (rest[end] === ' ') out += ' ';
        i += end + 2;
      } else {
        out += c;
        i++;
      }
    } else {
      out += c;
      i++;
    }
  }
  return out;
}

function parseVtt(raw: string, auto: boolean): Cue[] | null {
  if (Buffer.byteLength(raw, 'utf8') > MAX_INPUT_BYTES) return null;
  const lines = raw.replace(/\r\n/g, '\n').replace(/\r/g, '\n').split('\n');
  if (lines.length > 0 && lines[lines.length - 1] === '') lines.pop();
  const stripBom = (l: string) => (l.startsWith('\ufeff') ? l.slice(1) : l);
  let idx = 0;
  if (idx >= lines.length || !stripBom(lines[idx]).startsWith('WEBVTT')) return null;
  idx++;
  while (idx < lines.length) {
    const l = stripBom(lines[idx++]);
    if (l.startsWith('X-TIMESTAMP-MAP')) return null;
    if (l === '') break;
  }

  const cues: Cue[] = [];
  let skipped = false;
  while (idx < lines.length) {
    const first = stripBom(lines[idx++]);
    if (first === '') continue;
    if (first.startsWith('NOTE') || first === 'STYLE' || first === 'REGION') {
      if (first === 'STYLE' && cues.length > 0) return null;
      while (idx < lines.length && stripBom(lines[idx++]) !== '') {
        // skip block
      }
      continue;
    }
    let header = first;
    if (header.indexOf('-->') < 0) {
      if (idx >= lines.length) return null;
      header = stripBom(lines[idx++]);
    }
    const arrow = header.indexOf('-->');
    if (arrow < 0) return null;
    const startStr = javaTrim(header.slice(0, arrow));
    const afterArrow = javaTrim(header.slice(arrow + 3));
    const wsMatch = afterArrow.match(/\s/);
    const endIdx = wsMatch && wsMatch.index !== undefined ? wsMatch.index : afterArrow.length;
    const start = parseTimestamp(startStr);
    const end = parseTimestamp(afterArrow.slice(0, endIdx));
    if (start === undefined || end === undefined) {
      skipped = true;
      continue;
    }
    if (end < start) return null;
    let markup = '';
    while (idx < lines.length) {
      const l = stripBom(lines[idx++]);
      if (l === '') break;
      markup = markup ? `${markup}\n${javaTrim(l)}` : javaTrim(l);
      if (markup.length > MAX_CUE_BYTES) return null;
    }
    const text = auto ? parseAutoPayload(markup) : htmlPlain(markup, true);
    if (text === null) return null;
    cues.push({ start, end, text, positioned: isPositioned(afterArrow.slice(endIdx)) });
    if (cues.length > 100000) return null;
  }
  if (skipped && cues.length === 0) return null;
  return cues;
}

function buildEvents(cues: Cue[], maxMs: number): Array<[number, CueEvent]> {
  const map = new Map<number, CueEvent>();
  const ensure = (t: number) => {
    let e = map.get(t);
    if (!e) {
      e = { starts: [], ends: [] };
      map.set(t, e);
    }
    return e;
  };
  for (let i = 0; i < cues.length; i++) {
    const end = Math.min(cues[i].end, cues[i].start + maxMs);
    if (cues[i].start < end) {
      ensure(cues[i].start).starts.push(i);
      ensure(end).ends.push(i);
    }
  }
  return Array.from(map.entries()).sort((a, b) => a[0] - b[0]);
}

function decodeActive(cues: Cue[], indices: number[]): { decoded: string[]; winner?: number } {
  const decoded: string[] = [];
  const normal: string[] = [];
  let positioned: number | undefined;
  let unpositioned: number | undefined;
  for (let k = 0; k < indices.length; k++) {
    const i = indices[k];
    const cue = cues[i];
    if (cue.positioned) {
      decoded.push(cue.text);
      positioned = i;
    } else {
      normal.push(cue.text);
      unpositioned = i;
    }
  }
  if (normal.length > 0) decoded.push(normal.join('\n'));
  return { decoded, winner: unpositioned !== undefined ? unpositioned : positioned };
}

function arrayEq(a: string[], b: string[]): boolean {
  if (a.length !== b.length) return false;
  for (let i = 0; i < a.length; i++) if (a[i] !== b[i]) return false;
  return true;
}

function autoTimeline(cues: Cue[]): Array<[number, string]> | null {
  const events = buildEvents(cues, MAX_CUE_MS);
  let normalizer = new Normalizer();
  const active = new Set<number>();
  const displayed = new Map<number, { text: string; buffer: string | null; standalone: boolean }>();
  const frames: Frame[] = [];
  let prevWinner: number | undefined;
  let bytes = 0;

  for (let eIdx = 0; eIdx < events.length; eIdx++) {
    const [ms, event] = events[eIdx];
    for (let i = 0; i < event.ends.length; i++) {
      active.delete(event.ends[i]);
      displayed.delete(event.ends[i]);
    }
    for (let i = 0; i < event.starts.length; i++) active.add(event.starts[i]);
    if (active.size > MAX_ACTIVE) return null;

    const sortedActive = Array.from(active).sort((a, b) => a - b);
    const { decoded, winner } = decodeActive(cues, sortedActive);
    let normalized: string[] = [];
    let standalone = false;

    if (winner !== undefined) {
      const lastFrame = frames.length > 0 ? frames[frames.length - 1] : undefined;
      const saved = displayed.get(winner);
      if (event.starts.indexOf(winner) >= 0) {
        const incoming = decodeActive(cues, event.starts).decoded;
        normalized = normalizer.apply(incoming);
        standalone = event.starts.length === 1;
      } else if (prevWinner === winner && lastFrame && arrayEq(lastFrame.decoded, decoded)) {
        normalized = lastFrame.normalized.slice();
        standalone = saved ? saved.standalone : false;
      } else if (
        saved &&
        saved.text.length > 0 &&
        (saved.standalone || (decoded.length > 0 && decoded[decoded.length - 1].endsWith(saved.text)))
      ) {
        normalizer.buffer = saved.buffer;
        normalized = [saved.text];
        standalone = saved.standalone;
      } else {
        normalizer = new Normalizer();
        normalized = normalizer.apply(decoded);
        standalone = active.size === 1;
      }
      if (normalized.length > 0) {
        displayed.set(winner, {
          text: normalized[normalized.length - 1],
          buffer: normalizer.buffer,
          standalone,
        });
      } else {
        displayed.delete(winner);
      }
    } else {
      normalizer = new Normalizer();
    }

    prevWinner = winner;
    for (let i = 0; i < decoded.length; i++) bytes += decoded[i].length;
    for (let i = 0; i < normalized.length; i++) bytes += normalized[i].length;
    if (bytes > MAX_OUTPUT_BYTES) return null;
    frames.push({ ms, decoded, normalized });
  }

  return frames.map((f) => [f.ms, f.normalized.length > 0 ? f.normalized[f.normalized.length - 1] : '']);
}

function trimLineEdges(s: string): string {
  return s
    .split('\n')
    .map((line) => line.replace(/^[\s\u200b]+|[\s\u200b]+$/g, ''))
    .filter((line) => line.length > 0)
    .join('\n');
}

function manualFrames(cues: Cue[]): Array<[number, string]> | null {
  const events = buildEvents(cues, Number.MAX_SAFE_INTEGER);
  const texts = cues.map((c) => trimLineEdges(c.text));
  const active = new Set<number>();
  const frames: Array<[number, string]> = [];
  let bytes = 0;

  for (let eIdx = 0; eIdx < events.length; eIdx++) {
    const [ms, event] = events[eIdx];
    for (let i = 0; i < event.ends.length; i++) active.delete(event.ends[i]);
    for (let i = 0; i < event.starts.length; i++) active.add(event.starts[i]);
    if (active.size > MAX_ACTIVE) return null;

    const sortedActive = Array.from(active).sort((a, b) => a - b);
    const lines: string[] = [];
    for (let k = 0; k < sortedActive.length; k++) {
      const shown = lines.length;
      const cueLines = texts[sortedActive[k]].split('\n');
      for (let j = 0; j < cueLines.length; j++) {
        const l = cueLines[j];
        if (!l) continue;
        let dup = false;
        for (let m = 0; m < shown; m++) {
          if (lines[m] === l) {
            dup = true;
            break;
          }
        }
        if (!dup) lines.push(l);
      }
    }
    const text = lines.join('\n');
    if (frames.length > 0 && frames[frames.length - 1][1] === text) continue;
    bytes += text.length;
    if (bytes > MAX_OUTPUT_BYTES) return null;
    frames.push([ms, text]);
  }
  return frames;
}

function escapePayload(s: string): string {
  return s
    .split('\n')
    .map((line) => (line === '' ? '&nbsp;' : line.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')))
    .join('\n');
}

function wrapLine(line: string): string {
  if (line.length <= MAX_LINE_LEN) return line;
  const words = line.split(' ');
  const out: string[] = [];
  let cur = '';
  for (let i = 0; i < words.length; i++) {
    const w = words[i];
    if (!cur) cur = w;
    else if (cur.length + 1 + w.length <= MAX_LINE_LEN) cur += ' ' + w;
    else {
      out.push(cur);
      cur = w;
    }
  }
  if (cur) out.push(cur);
  return out.join('\n');
}

export function isStyledVtt(raw: string): boolean {
  const lines = raw.replace(/^\ufeff/, '').split(/\r?\n/);
  if (lines.length === 0 || !lines[0].startsWith('WEBVTT')) return false;
  for (let i = 1; i < lines.length; i++) {
    if (lines[i] === '') break;
    if (lines[i].startsWith('Style:')) return true;
  }
  return false;
}

export function renderWebVtt(raw: string, auto: boolean): string | null {
  const cues = parseVtt(raw, auto);
  if (!cues) return null;
  const rawFrames = auto ? autoTimeline(cues) : manualFrames(cues);
  if (!rawFrames) return null;

  // Deduplicate adjacent identical text frames
  const frames: Array<[number, string]> = [];
  for (let i = 0; i < rawFrames.length; i++) {
    if (frames.length > 0 && frames[frames.length - 1][1] === rawFrames[i][1]) continue;
    frames.push(rawFrames[i]);
  }

  let out = 'WEBVTT\n\n';
  for (let i = 0; i + 1 < frames.length; i++) {
    const [start, text] = frames[i];
    if (!text.trim()) continue;
    const wrapped = text.split('\n').map(wrapLine).join('\n');
    out += `${formatTimestamp(start)} --> ${formatTimestamp(frames[i + 1][0])}\n${escapePayload(wrapped)}\n\n`;
    if (out.length > MAX_OUTPUT_BYTES) return null;
  }
  return out;
}
