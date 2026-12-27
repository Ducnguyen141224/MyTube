import crypto from 'crypto';
import http from 'http';
import { URL } from 'url';
import * as httpClient from './http';
import { renderWebVtt } from './captions';
import { LruCache } from './lru';
import { StreamFormat, StreamInfo } from './types';

export const FIRST_CHUNK_BYTES = 1 << 20; // 1 MB fast start & seek
export const CHUNK_BYTES = 8 << 20; // 8 MB steady chunks
export const FRESH_URL_WAIT_MS = 6000; // 6 s retry window for freshly minted URLs returning 403

const MAX_MEDIA_ENTRIES = 12000; // low RAM while fitting multi-hour HLS videos
const MAX_HLS_ENTRIES = 512;
const MAX_PLAYLIST_CACHE = 16;
const MAX_MPD_ENTRIES = 64;
const MAX_CAPTION_CACHE = 12;

const KIND_STREAM = 'stream';
const KIND_HLS = 'hls';
const KIND_PASS = 'pass';
const KIND_CAPTION = 'caption';
const KIND_CAPTION_ASR = 'caption-asr';
const KIND_MPD = 'mpd';

interface ProxyEntry {
  id: number;
  url: string;
  len?: number;
  mime: string;
  kind: string;
  addedAt: number;
  headers?: Record<string, string>;
  mpdBody?: string;
}

export function qualityClass(width: number, height: number): number {
  const ladder = [144, 240, 360, 480, 720, 1080, 1440, 2160, 4320];
  const shortSide = Math.min(width, height);
  const longSide = Math.max(width, height);
  const eq = width === 0 ? height : Math.max(shortSide, Math.floor((longSide * 9) / 16));
  let best = ladder[0];
  let bestDiff = Math.abs(ladder[0] - eq);
  for (let i = 1; i < ladder.length; i++) {
    const diff = Math.abs(ladder[i] - eq);
    if (diff < bestDiff) {
      bestDiff = diff;
      best = ladder[i];
    }
  }
  return best;
}

export function isAvcCodecs(codecs: string): boolean {
  return codecs
    .toLowerCase()
    .split(',')
    .map((c) => c.trim())
    .some((c) => c.startsWith('avc1') || c.startsWith('avc3') || c === 'h264');
}

export function isHdrCodecs(codecs: string): boolean {
  return codecs
    .toLowerCase()
    .split(',')
    .map((c) => c.trim())
    .some((c) => {
      if (c.startsWith('vp9.2') || c.startsWith('vp09.02')) return true;
      if (c.startsWith('av01')) {
        const parts = c.split('.');
        if (parts.length > 3 && parts[3] === '10') return true;
      }
      return false;
    });
}

export function isOriginalAudioLabel(name: string): boolean {
  const lower = name.toLowerCase();
  return (
    lower.indexOf('original') >= 0 ||
    lower.indexOf('orijinal') >= 0 ||
    lower.indexOf('(orig)') >= 0 ||
    lower.indexOf('оригинал') >= 0 ||
    lower.indexOf('原声') >= 0 ||
    lower.indexOf('オリジナル') >= 0 ||
    lower.indexOf('원본') >= 0 ||
    lower.indexOf('الأصلية') >= 0
  );
}

export function hlsAttr(line: string, key: string): string | undefined {
  let search = line;
  const needle = `${key}=`;
  while (true) {
    const i = search.indexOf(needle);
    if (i < 0) return undefined;
    const before = i > 0 ? search[i - 1] : '';
    const rest = search.slice(i + needle.length);
    if (before === ':' || before === ',' || before === ' ') {
      if (rest.startsWith('"')) {
        const end = rest.indexOf('"', 1);
        return end >= 0 ? rest.slice(1, end) : undefined;
      }
      const comma = rest.indexOf(',');
      return comma >= 0 ? rest.slice(0, comma) : rest;
    }
    search = rest;
  }
}

export function hlsMediaName(line: string): string | undefined {
  return hlsAttr(line, 'NAME');
}

export function selectMasterPlaylist(
  text: string,
  maxHeight: number,
  codecPref: string,
  audioName?: string,
  preferAvc = false,
): string | null {
  const lines = text
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter((l) => l.length > 0);
  const header: string[] = [];
  const medias: string[] = [];
  const variants: Array<{ inf: string; uri: string }> = [];

  for (let i = 0; i < lines.length; i++) {
    const l = lines[i];
    if (l.startsWith('#EXT-X-STREAM-INF')) {
      if (i + 1 < lines.length && !lines[i + 1].startsWith('#')) {
        variants.push({ inf: l, uri: lines[i + 1] });
        i++;
      }
    } else if (l.startsWith('#EXT-X-MEDIA')) {
      medias.push(l);
    } else if (l.startsWith('#EXT-X-I-FRAME-STREAM-INF') || !l.startsWith('#')) {
      // skip i-frame playlists
    } else {
      header.push(l);
    }
  }
  if (variants.length === 0) return null;

  const classOf = (inf: string): number => {
    const res = hlsAttr(inf, 'RESOLUTION');
    if (!res) return 0;
    const parts = res.split('x');
    if (parts.length !== 2) return 0;
    const w = Number(parts[0]);
    const h = Number(parts[1]);
    return Number.isFinite(w) && Number.isFinite(h) ? qualityClass(w, h) : 0;
  };
  const bwOf = (inf: string): number => Number(hlsAttr(inf, 'BANDWIDTH') || 0) || 0;
  const codecRank = (inf: string): number => {
    const c = (hlsAttr(inf, 'CODECS') || '').toLowerCase();
    const kind = c.indexOf('av01') >= 0 ? 'av1' : c.indexOf('vp09') >= 0 || c.indexOf('vp9') >= 0 ? 'vp9' : 'h264';
    if (kind === codecPref) return 3;
    if (kind === 'h264') return 2;
    return 1;
  };
  const isAvc = (inf: string): number => (preferAvc && isAvcCodecs(hlsAttr(inf, 'CODECS') || '') ? 1 : 0);
  const isSdr = (inf: string): number => (isHdrCodecs(hlsAttr(inf, 'CODECS') || '') ? 0 : 1);

  const fits = maxHeight === 0 ? variants : variants.filter((v) => classOf(v.inf) <= maxHeight);
  let chosen: { inf: string; uri: string };
  if (fits.length === 0) {
    chosen = variants.reduce((a, b) => {
      const ca = classOf(a.inf);
      const cb = classOf(b.inf);
      if (cb !== ca) return cb < ca ? b : a;
      return bwOf(b.inf) < bwOf(a.inf) ? b : a;
    });
  } else {
    chosen = fits.reduce((a, b) => {
      const keysA = [isAvc(a.inf), classOf(a.inf), isSdr(a.inf), codecRank(a.inf), bwOf(a.inf)];
      const keysB = [isAvc(b.inf), classOf(b.inf), isSdr(b.inf), codecRank(b.inf), bwOf(b.inf)];
      for (let k = 0; k < keysA.length; k++) {
        if (keysB[k] !== keysA[k]) return keysB[k] > keysA[k] ? b : a;
      }
      return a;
    });
  }

  const out: string[] = header.slice();
  const group = hlsAttr(chosen.inf, 'AUDIO');
  if (group) {
    const inGroup = medias.filter(
      (m) => hlsAttr(m, 'TYPE') === 'AUDIO' && hlsAttr(m, 'GROUP-ID') === group,
    );
    let audio =
      (audioName ? inGroup.find((m) => hlsMediaName(m) === audioName) : undefined) ||
      inGroup.find(
        (m) =>
          m.indexOf('acont=original') >= 0 ||
          m.indexOf('acont%3Doriginal') >= 0 ||
          isOriginalAudioLabel(hlsMediaName(m) || ''),
      ) ||
      inGroup.find((m) => hlsAttr(m, 'DEFAULT') === 'YES') ||
      inGroup[0];
    if (audio) out.push(audio);
  }
  out.push(chosen.inf);
  out.push(chosen.uri);
  return out.join('\n') + '\n';
}

function xmlEscape(s: string): string {
  return s
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&apos;');
}

function detectHdrTransfer(f: StreamFormat): { primaries: number; transfer: number; matrix: number } | null {
  const tc = (f.colorInfo && f.colorInfo.transferCharacteristics) || '';
  const cp = (f.colorInfo && f.colorInfo.primaries) || '';
  const mc = (f.colorInfo && f.colorInfo.matrixCoefficients) || '';
  if (tc.indexOf('SMPTEST2084') >= 0 || tc.indexOf('PQ') >= 0) {
    return { primaries: 9, transfer: 16, matrix: mc.indexOf('BT2020') >= 0 || cp.indexOf('BT2020') >= 0 ? 9 : 9 };
  }
  if (tc.indexOf('ARIB_STD_B67') >= 0 || tc.indexOf('HLG') >= 0) {
    return { primaries: 9, transfer: 18, matrix: 9 };
  }
  if (isHdrCodecs(f.codecs)) {
    return { primaries: 9, transfer: 16, matrix: 9 };
  }
  return null;
}

export function buildDashMpd(
  info: StreamInfo,
  registerMediaUrl: (f: StreamFormat) => string,
  maxHeight = 0,
): string {
  const durationSec = Math.max(0, info.lengthSecs || 0);
  const videoFormats = info.video.filter(
    (f) => f.url && (maxHeight === 0 || qualityClass(f.width, f.height) <= maxHeight),
  );
  // Group video by container MIME (mp4 vs webm)
  const videoByMime = new Map<string, StreamFormat[]>();
  for (let i = 0; i < videoFormats.length; i++) {
    const f = videoFormats[i];
    const mime = f.mime || 'video/mp4';
    const arr = videoByMime.get(mime) || [];
    arr.push(f);
    videoByMime.set(mime, arr);
  }

  // Audio track dedup: keep distinct tracks by (language, trackId, autoDubbed, default, mime)
  // NEVER collapse purely by display label!
  const audioGroups = new Map<string, { lang: string; label: string; isDefault: boolean; isAutoDubbed: boolean; mime: string; formats: StreamFormat[] }>();
  for (let i = 0; i < info.audio.length; i++) {
    const f = info.audio[i];
    if (!f.url) continue;
    const rawLang = (f.audioTrackId ? f.audioTrackId.split('.')[0] : '') || '';
    const lang = rawLang || 'und';
    const label = f.audioLanguage || (f.audioDefault ? `${lang} (Original)` : lang);
    const key = [f.mime || 'audio/mp4', f.audioTrackId || '', lang, label, f.audioDefault ? '1' : '0', f.isAutoDubbed ? '1' : '0'].join('|');
    let grp = audioGroups.get(key);
    if (!grp) {
      grp = {
        lang,
        label,
        isDefault: Boolean(f.audioDefault),
        isAutoDubbed: Boolean(f.isAutoDubbed),
        mime: f.mime || 'audio/mp4',
        formats: [],
      };
      audioGroups.set(key, grp);
    }
    grp.formats.push(f);
  }

  const lines: string[] = [
    '<?xml version="1.0" encoding="UTF-8"?>',
    `<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" profiles="urn:mpeg:dash:profile:isoff-on-demand:2011" mediaPresentationDuration="PT${durationSec}S" minBufferTime="PT2S">`,
    `  <Period id="0" duration="PT${durationSec}S">`,
  ];

  let adaptId = 1;
  videoByMime.forEach((formats, mime) => {
    lines.push(
      `    <AdaptationSet id="${adaptId++}" contentType="video" mimeType="${xmlEscape(mime)}" subsegmentAlignment="true" subsegmentStartsWithSAP="1">`,
    );
    for (let i = 0; i < formats.length; i++) {
      const f = formats[i];
      const hdr = detectHdrTransfer(f);
      const local = registerMediaUrl(f);
      lines.push(
        `      <Representation id="v_${f.itag}_${i}" codecs="${xmlEscape(f.codecs)}" bandwidth="${Math.max(1, f.bitrate)}" width="${f.width}" height="${f.height}" frameRate="${Math.max(1, f.fps || 30)}">`,
      );
      if (hdr) {
        lines.push(
          `        <SupplementalProperty schemeIdUri="urn:mpeg:mpegB:cicp:ColourPrimaries" value="${hdr.primaries}"/>`,
        );
        lines.push(
          `        <SupplementalProperty schemeIdUri="urn:mpeg:mpegB:cicp:TransferCharacteristics" value="${hdr.transfer}"/>`,
        );
        lines.push(
          `        <SupplementalProperty schemeIdUri="urn:mpeg:mpegB:cicp:MatrixCoefficients" value="${hdr.matrix}"/>`,
        );
      }
      lines.push(`        <BaseURL>${xmlEscape(local)}</BaseURL>`);
      if (f.indexRange && f.initRange) {
        lines.push(`        <SegmentBase indexRange="${f.indexRange[0]}-${f.indexRange[1]}">`);
        lines.push(`          <Initialization range="${f.initRange[0]}-${f.initRange[1]}"/>`);
        lines.push('        </SegmentBase>');
      }
      lines.push('      </Representation>');
    }
    lines.push('    </AdaptationSet>');
  });

  audioGroups.forEach((grp) => {
    const role = grp.isDefault && !grp.isAutoDubbed ? 'main' : grp.isAutoDubbed ? 'dub' : 'alternate';
    lines.push(
      `    <AdaptationSet id="${adaptId++}" contentType="audio" mimeType="${xmlEscape(grp.mime)}" lang="${xmlEscape(grp.lang)}" subsegmentAlignment="true">`,
    );
    lines.push(`      <Role schemeIdUri="urn:mpeg:dash:role:2011" value="${role}"/>`);
    lines.push(`      <Label>${xmlEscape(grp.label)}</Label>`);
    for (let i = 0; i < grp.formats.length; i++) {
      const f = grp.formats[i];
      const local = registerMediaUrl(f);
      lines.push(
        `      <Representation id="a_${f.itag}_${adaptId}_${i}" codecs="${xmlEscape(f.codecs)}" bandwidth="${Math.max(1, f.bitrate)}">`,
      );
      lines.push(`        <BaseURL>${xmlEscape(local)}</BaseURL>`);
      if (f.indexRange && f.initRange) {
        lines.push(`        <SegmentBase indexRange="${f.indexRange[0]}-${f.indexRange[1]}">`);
        lines.push(`          <Initialization range="${f.initRange[0]}-${f.initRange[1]}"/>`);
        lines.push('        </SegmentBase>');
      }
      lines.push('      </Representation>');
    }
    lines.push('    </AdaptationSet>');
  });

  lines.push('  </Period>');
  lines.push('</MPD>');
  return lines.join('\n') + '\n';
}

export function constantTimeEqual(a: string, b: string): boolean {
  const bufA = Buffer.from(a, 'utf8');
  const bufB = Buffer.from(b, 'utf8');
  if (bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

export function parseRangeHeader(header: string | undefined): { start: number; end?: number } | null {
  if (!header) return null;
  const m = header.trim().match(/^bytes=(\d+)-(\d*)$/i);
  if (!m) return null;
  const start = Number(m[1]);
  if (!Number.isSafeInteger(start) || start < 0) return null;
  if (m[2] === '') return { start };
  const end = Number(m[2]);
  if (!Number.isSafeInteger(end) || end < start) return null;
  return { start, end };
}

function resolvePlaylistUrl(base: string, uri: string): string | null {
  if (uri.startsWith('http://') || uri.startsWith('https://')) return uri;
  try {
    const resolved = new URL(uri, base);
    if (resolved.protocol === 'http:' || resolved.protocol === 'https:') return resolved.toString();
  } catch {
    return null;
  }
  return null;
}

function withoutTranslation(urlStr: string): string | null {
  const qIdx = urlStr.indexOf('?');
  if (qIdx < 0) return null;
  const base = urlStr.slice(0, qIdx);
  const parts = urlStr.slice(qIdx + 1).split('&');
  const kept = parts.filter((p) => !p.startsWith('tlang='));
  return kept.length < parts.length ? `${base}?${kept.join('&')}` : null;
}

const ALLOWED_LOOPBACK_ORIGIN_RE = /^https?:\/\/(?:127\.0\.0\.1|localhost|\[::1\])(?::\d{1,5})?$/i;

export function isAllowedOrigin(origin: string | undefined): boolean {
  if (!origin) return false;
  return origin === 'null' || origin.startsWith('file://') || ALLOWED_LOOPBACK_ORIGIN_RE.test(origin);
}

function applyCorsHeaders(req: http.IncomingMessage, res: http.ServerResponse): void {
  const origin = req.headers.origin;
  res.setHeader('Vary', 'Origin');
  if (origin && isAllowedOrigin(origin)) {
    res.setHeader('Access-Control-Allow-Origin', origin);
  }
  res.setHeader('Access-Control-Allow-Methods', 'GET, HEAD, OPTIONS');
  res.setHeader('Access-Control-Allow-Headers', 'Range, Content-Type, Accept');
  res.setHeader('Access-Control-Expose-Headers', 'Content-Range, Content-Length, Accept-Ranges');
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
}

export class LocalStreamProxy {
  private server: http.Server | null = null;
  private port = 0;
  private readonly token = crypto.randomBytes(24).toString('hex'); // 48 hex chars
  private nextId = 1;

  private readonly mediaEntries = new LruCache<number, ProxyEntry>(MAX_MEDIA_ENTRIES);
  private readonly hlsEntries = new LruCache<number, ProxyEntry>(MAX_HLS_ENTRIES);
  private readonly mpdEntries = new LruCache<number, ProxyEntry>(MAX_MPD_ENTRIES);
  private readonly dedupMap = new LruCache<string, number>(MAX_MEDIA_ENTRIES);
  private readonly playlistCache = new LruCache<string, string>(MAX_PLAYLIST_CACHE);
  private readonly captionCache = new LruCache<string, { body: Buffer; mime: string }>(MAX_CAPTION_CACHE);

  private codecPrefGetter: () => string = () => 'auto';
  private retryWaitMs = FRESH_URL_WAIT_MS;
  private starting: Promise<void> | null = null;

  configure(opts: { codecPrefGetter?: () => string; retryWaitMs?: number }): void {
    if (opts.codecPrefGetter) this.codecPrefGetter = opts.codecPrefGetter;
    if (opts.retryWaitMs !== undefined) this.retryWaitMs = opts.retryWaitMs;
  }

  async start(): Promise<string> {
    if (this.server && this.port > 0) return this.baseUrl();
    if (this.starting) {
      await this.starting;
      return this.baseUrl();
    }
    this.starting = new Promise<void>((resolve, reject) => {
      const server = http.createServer((req, res) => {
        this.handleRequest(req, res).catch(() => {
          if (!res.headersSent) {
            res.writeHead(502, { 'Content-Type': 'text/plain' });
            res.end('Upstream error');
          } else {
            res.destroy();
          }
        });
      });
      server.keepAliveTimeout = 60000;
      server.headersTimeout = 65000;
      server.on('error', reject);
      server.listen(0, '127.0.0.1', () => {
        const addr = server.address();
        if (addr && typeof addr === 'object') {
          this.port = addr.port;
          this.server = server;
          resolve();
        } else {
          reject(new Error('Failed to bind local stream proxy'));
        }
      });
    });
    try {
      await this.starting;
    } finally {
      this.starting = null;
    }
    return this.baseUrl();
  }

  async stop(): Promise<void> {
    if (!this.server) return;
    const srv = this.server;
    this.server = null;
    this.port = 0;
    await new Promise<void>((resolve) => srv.close(() => resolve()));
  }

  baseUrl(): string {
    return `http://127.0.0.1:${this.port}/${this.token}`;
  }

  getToken(): string {
    return this.token;
  }

  getPort(): number {
    return this.port;
  }

  rememberVodPlaylist(url: string, text: string): void {
    if (text.length <= 2 * 1024 * 1024 && text.startsWith('#EXTM3U')) {
      this.playlistCache.set(url, text);
    }
  }

  rememberMediaPlaylist(url: string, text: string): void {
    if (text.indexOf('#EXT-X-ENDLIST') >= 0) {
      this.rememberVodPlaylist(url, text);
    }
  }

  private register(
    url: string,
    kind: string,
    mime: string,
    len?: number,
    headers?: Record<string, string>,
  ): number {
    const dedupKey = `${kind}|${mime}|${url}`;
    const existingId = this.dedupMap.get(dedupKey);
    if (existingId !== undefined) {
      const existing =
        kind === KIND_HLS ? this.hlsEntries.get(existingId) : this.mediaEntries.get(existingId);
      if (existing) {
        if (existing.len === undefined && len !== undefined) existing.len = len;
        return existingId;
      }
    }
    const id = this.nextId++;
    const entry: ProxyEntry = { id, url, len, mime, kind, addedAt: Date.now(), headers };
    if (kind === KIND_HLS) {
      this.hlsEntries.set(id, entry);
    } else {
      this.mediaEntries.set(id, entry);
    }
    this.dedupMap.set(dedupKey, id);
    return id;
  }

  private lookup(id: number, kind?: string): ProxyEntry | undefined {
    if (kind === KIND_HLS) return this.hlsEntries.get(id);
    if (kind === KIND_MPD) return this.mpdEntries.get(id);
    return this.mediaEntries.get(id) || this.hlsEntries.get(id);
  }

  registerStream(url: string, len?: number, mime = 'video/mp4', headers?: Record<string, string>): string {
    if (!url || this.port === 0) return url;
    const id = this.register(url, KIND_STREAM, mime, len, headers);
    return `${this.baseUrl()}/s/${id}`;
  }

  registerHls(url: string, maxHeight = 0, audio?: string, preferAvc = false): string {
    if (!url || this.port === 0) return url;
    const id = this.register(url, KIND_HLS, 'application/vnd.apple.mpegurl');
    let out = `${this.baseUrl()}/h/${id}.m3u8?max=${maxHeight}`;
    if (audio) out += `&audio=${httpClient.urlencode(audio)}`;
    if (preferAvc) out += '&avc=1';
    return out;
  }

  registerPass(url: string, mime = 'application/octet-stream', headers?: Record<string, string>): string {
    if (!url || this.port === 0) return url;
    if (!url.startsWith('http://') && !url.startsWith('https://')) return url;
    const id = this.register(url, KIND_PASS, mime, undefined, headers);
    return `${this.baseUrl()}/p/${id}`;
  }

  registerCaption(url: string, auto = false): string {
    if (!url || this.port === 0) return url;
    if (!url.startsWith('http://') && !url.startsWith('https://')) return url;
    const id = this.register(url, auto ? KIND_CAPTION_ASR : KIND_CAPTION, 'text/vtt');
    return `${this.baseUrl()}/c/${id}.vtt`;
  }

  registerDashMpd(info: StreamInfo, maxHeight = 0): string {
    if (this.port === 0) return '';
    const mpd = buildDashMpd(
      info,
      (f) => this.registerStream(f.url, f.contentLength, f.mime || 'video/mp4'),
      maxHeight,
    );
    const id = this.nextId++;
    this.mpdEntries.set(id, {
      id,
      url: `dash:${info.id}`,
      mime: 'application/dash+xml',
      kind: KIND_MPD,
      addedAt: Date.now(),
      mpdBody: mpd,
    });
    return `${this.baseUrl()}/m/${id}.mpd`;
  }

  private stripSecret(rawPath: string): string | null {
    if (!rawPath.startsWith('/')) return null;
    const given = rawPath.slice(1, 1 + this.token.length);
    if (given.length !== this.token.length) return null;
    if (!constantTimeEqual(given, this.token)) return null;
    const rest = rawPath.slice(1 + this.token.length);
    return rest.startsWith('/') ? rest : null;
  }

  private async handleRequest(req: http.IncomingMessage, res: http.ServerResponse): Promise<void> {
    applyCorsHeaders(req, res);
    if (req.method === 'OPTIONS') {
      res.writeHead(204);
      res.end();
      return;
    }
    if (req.method !== 'GET' && req.method !== 'HEAD') {
      res.writeHead(405, { 'Content-Type': 'text/plain' });
      res.end('Method Not Allowed');
      return;
    }

    const parsedUrl = new URL(req.url || '/', 'http://127.0.0.1');
    const innerPath = this.stripSecret(parsedUrl.pathname);
    if (!innerPath) {
      res.writeHead(403, { 'Content-Type': 'text/plain' });
      res.end('Forbidden');
      return;
    }

    const headOnly = req.method === 'HEAD';

    // /s/<id> -> chunked Range stream proxy for googlevideo.com
    let m = innerPath.match(/^\/s\/(\d+)$/);
    if (m) {
      const entry = this.lookup(Number(m[1]));
      if (!entry) {
        res.writeHead(404);
        res.end('Not Found');
        return;
      }
      await this.serveChunkedStream(req, res, entry, headOnly);
      return;
    }

    // /h/<id>.m3u8 -> HLS master/media playlist rewrite
    m = innerPath.match(/^\/h\/(\d+)\.m3u8$/);
    if (m) {
      const entry = this.lookup(Number(m[1]), KIND_HLS);
      if (!entry) {
        res.writeHead(404);
        res.end('Not Found');
        return;
      }
      const maxH = Number(parsedUrl.searchParams.get('max') || '0') || 0;
      const audio = parsedUrl.searchParams.get('audio') || undefined;
      const preferAvc = parsedUrl.searchParams.get('avc') === '1';
      await this.servePlaylist(res, entry, maxH, audio, preferAvc, headOnly);
      return;
    }

    // /p/<id>[.<ext>] -> pass-through streaming proxy with byte-exact Range support
    m = innerPath.match(/^\/p\/(\d+)(?:\.[a-zA-Z0-9]{1,8})?$/);
    if (m) {
      const entry = this.lookup(Number(m[1]));
      if (!entry) {
        res.writeHead(404);
        res.end('Not Found');
        return;
      }
      await this.servePassThrough(req, res, entry, headOnly);
      return;
    }

    // /c/<id>.vtt -> normalized captions w/ SmartTube dedup
    m = innerPath.match(/^\/c\/(\d+)\.vtt$/);
    if (m) {
      const entry = this.lookup(Number(m[1]));
      if (!entry) {
        res.writeHead(404);
        res.end('Not Found');
        return;
      }
      await this.serveCaption(req, res, entry, headOnly);
      return;
    }

    // /m/<id>.mpd -> generated DASH MPD manifest
    m = innerPath.match(/^\/m\/(\d+)\.mpd$/);
    if (m) {
      const entry = this.lookup(Number(m[1]), KIND_MPD);
      if (!entry || !entry.mpdBody) {
        res.writeHead(404);
        res.end('Not Found');
        return;
      }
      const body = Buffer.from(entry.mpdBody, 'utf8');
      res.writeHead(200, {
        'Content-Type': 'application/dash+xml; charset=utf-8',
        'Content-Length': String(body.length),
      });
      if (!headOnly) res.end(body);
      else res.end();
      return;
    }

    res.writeHead(404);
    res.end('Not Found');
  }

  private async fetchWith403Retry(
    url: string,
    headers: Record<string, string>,
    addedAt: number,
  ): Promise<{ res: http.IncomingMessage; req: http.ClientRequest }> {
    const family = httpClient.familyOfUrl(url);
    const deadline = addedAt + this.retryWaitMs;
    while (true) {
      const out = await httpClient.streamRequest(url, {
        method: 'GET',
        headers,
        family,
        timeoutMs: 20000,
      });
      if (out.res.statusCode !== 403) return out;
      out.res.resume();
      const remaining = deadline - Date.now();
      if (remaining <= 0) return out;
      await new Promise((r) => setTimeout(r, Math.min(250, remaining)));
    }
  }

  private async serveChunkedStream(
    req: http.IncomingMessage,
    res: http.ServerResponse,
    entry: ProxyEntry,
    headOnly: boolean,
  ): Promise<void> {
    const requested = parseRangeHeader(req.headers.range);
    const start = requested ? requested.start : 0;
    const reqEnd = requested && requested.end !== undefined ? requested.end : undefined;
    const isInitialOpen = start === 0;
    const defaultSpan = isInitialOpen ? FIRST_CHUNK_BYTES : CHUNK_BYTES;
    const end =
      reqEnd !== undefined
        ? reqEnd
        : entry.len !== undefined
          ? Math.min(start + defaultSpan - 1, entry.len - 1)
          : start + defaultSpan - 1;

    const upHeaders: Record<string, string> = {
      'User-Agent': httpClient.BROWSER_UA,
      Origin: 'https://www.youtube.com',
      Referer: 'https://www.youtube.com/',
      Range: `bytes=${start}-${end}`,
      ...(entry.headers || {}),
    };

    const { res: upRes, req: upReq } = await this.fetchWith403Retry(entry.url, upHeaders, entry.addedAt);
    const status = upRes.statusCode || 502;
    if (status >= 400) {
      upRes.resume();
      res.writeHead(status, { 'Content-Type': 'text/plain' });
      res.end(`Upstream HTTP ${status}`);
      return;
    }

    // Learn total length from Content-Range when available
    const cr = upRes.headers['content-range'];
    if (typeof cr === 'string') {
      const m = cr.match(/\/(\d+)$/);
      if (m) entry.len = Number(m[1]);
    } else if (status === 200 && upRes.headers['content-length'] && entry.len === undefined) {
      const cl = Number(upRes.headers['content-length']);
      if (Number.isFinite(cl)) entry.len = cl;
    }

    const outHeaders: http.OutgoingHttpHeaders = {
      'Content-Type': String(upRes.headers['content-type'] || entry.mime || 'application/octet-stream'),
      'Accept-Ranges': 'bytes',
    };
    if (upRes.headers['content-length']) outHeaders['Content-Length'] = upRes.headers['content-length'];
    if (upRes.headers['content-range']) outHeaders['Content-Range'] = upRes.headers['content-range'];

    // If caller asked for a chunked open-ended Range or received 206, return 206 so player fetches next chunk cleanly
    res.writeHead(status === 206 || requested ? status : 200, outHeaders);
    if (headOnly) {
      upReq.destroy();
      res.end();
      return;
    }

    res.on('close', () => {
      if (!res.writableEnded && !upReq.destroyed) upReq.destroy();
    });
    upRes.on('error', () => {
      if (!res.writableEnded) res.destroy();
    });
    // Pure streaming pipe: ZERO full-file buffering in RAM!
    upRes.pipe(res);
  }

  private async servePassThrough(
    req: http.IncomingMessage,
    res: http.ServerResponse,
    entry: ProxyEntry,
    headOnly: boolean,
  ): Promise<void> {
    const requested = parseRangeHeader(req.headers.range);
    const startOffset = requested ? requested.start : 0;
    const reqEnd = requested && requested.end !== undefined ? requested.end : undefined;

    const upHeaders: Record<string, string> = {
      'User-Agent': httpClient.BROWSER_UA,
      ...(entry.headers || {}),
    };
    if (req.headers.range) upHeaders.Range = req.headers.range;

    const { res: upRes, req: upReq } = await this.fetchWith403Retry(entry.url, upHeaders, entry.addedAt);
    const status = upRes.statusCode || 502;
    const totalLen =
      typeof upRes.headers['content-length'] === 'string' && Number.isFinite(Number(upRes.headers['content-length']))
        ? Number(upRes.headers['content-length'])
        : undefined;
    const outHeaders: http.OutgoingHttpHeaders = {
      'Content-Type': String(upRes.headers['content-type'] || entry.mime || 'application/octet-stream'),
      'Accept-Ranges': String(upRes.headers['accept-ranges'] || 'bytes'),
    };
    if (totalLen !== undefined) outHeaders['Content-Length'] = String(totalLen);
    if (upRes.headers['content-range']) outHeaders['Content-Range'] = upRes.headers['content-range'];

    res.writeHead(status, outHeaders);
    if (headOnly || status >= 400) {
      if (headOnly) {
        upReq.destroy();
        res.end();
      } else {
        upRes.pipe(res);
      }
      return;
    }

    let clientClosed = false;
    let activeReq: http.ClientRequest = upReq;
    res.on('close', () => {
      if (!res.writableEnded) {
        clientClosed = true;
        if (!activeReq.destroyed) activeReq.destroy();
      }
    });

    let bytesSent = 0;
    const expectedTotal = totalLen;
    const canResume =
      !upRes.headers['content-encoding'] || String(upRes.headers['content-encoding']).toLowerCase() === 'identity';

    const pump = (stream: http.IncomingMessage, skipBytes: number, retriesLeft: number): void => {
      let toSkip = skipBytes;
      let resumed = false;
      stream.on('data', (chunk: Buffer) => {
        if (clientClosed || res.writableEnded) {
          stream.destroy();
          return;
        }
        let slice = chunk;
        if (toSkip > 0) {
          if (slice.length <= toSkip) {
            toSkip -= slice.length;
            return;
          }
          slice = slice.subarray(toSkip);
          toSkip = 0;
        }
        bytesSent += slice.length;
        if (!res.write(slice)) {
          stream.pause();
          res.once('drain', () => {
            if (!clientClosed && !stream.destroyed) stream.resume();
          });
        }
      });

      const tryResume = () => {
        if (resumed || clientClosed || res.writableEnded) return;
        resumed = true;
        if (expectedTotal !== undefined && bytesSent >= expectedTotal) {
          res.end();
          return;
        }
        if (!canResume || retriesLeft <= 0 || expectedTotal === undefined) {
          res.destroy();
          return;
        }
        const nextStart = startOffset + bytesSent;
        const nextEnd = reqEnd !== undefined ? reqEnd : startOffset + expectedTotal - 1;
        const rHeaders: Record<string, string> = {
          'User-Agent': httpClient.BROWSER_UA,
          ...(entry.headers || {}),
          Range: `bytes=${nextStart}-${nextEnd}`,
        };
        httpClient
          .streamRequest(entry.url, {
            method: 'GET',
            headers: rHeaders,
            family: httpClient.familyOfUrl(entry.url),
            timeoutMs: 20000,
          })
          .then(({ res: retryRes, req: retryReq }) => {
            if (clientClosed) {
              retryReq.destroy();
              return;
            }
            activeReq = retryReq;
            const rc = retryRes.statusCode || 0;
            if (rc === 206) {
              pump(retryRes, 0, retriesLeft - 1);
            } else if (rc === 200) {
              pump(retryRes, nextStart, retriesLeft - 1);
            } else {
              retryRes.resume();
              res.destroy();
            }
          })
          .catch(() => {
            if (!res.writableEnded) res.destroy();
          });
      };

      stream.on('end', () => {
        if (clientClosed || res.writableEnded) return;
        if (expectedTotal !== undefined && bytesSent < expectedTotal) {
          tryResume();
        } else {
          res.end();
        }
      });
      stream.on('error', tryResume);
    };

    pump(upRes, 0, 2);
  }

  private rewritePlaylist(baseUrl: string, text: string, maxHeight: number): string {
    const fragmentedMp4 = text.indexOf('#EXT-X-MAP:') >= 0;
    const toLocal = (uri: string, isPlaylist: boolean): string => {
      const resolved = resolvePlaylistUrl(baseUrl, uri);
      if (!resolved) return `${this.baseUrl()}/invalid`;
      if (isPlaylist) {
        const id = this.register(resolved, KIND_HLS, 'application/vnd.apple.mpegurl');
        return `${this.baseUrl()}/h/${id}.m3u8?max=0`;
      }
      const cleanPath = resolved.split(/[?#]/)[0];
      const dotIdx = cleanPath.lastIndexOf('.');
      const slashIdx = cleanPath.lastIndexOf('/');
      let ext = dotIdx > slashIdx ? cleanPath.slice(dotIdx + 1) : '';
      if (!ext || ext.length > 8 || !/^[a-zA-Z0-9]+$/.test(ext)) {
        ext = fragmentedMp4 ? 'm4s' : 'ts';
      }
      const id = this.register(resolved, KIND_PASS, 'application/octet-stream');
      return `${this.baseUrl()}/p/${id}.${ext}`;
    };

    const lines = text.split(/\r?\n/);
    const heightOf = (l: string): number | undefined => {
      const res = hlsAttr(l, 'RESOLUTION');
      if (!res) return undefined;
      const parts = res.split('x');
      if (parts.length !== 2) return undefined;
      const w = Number(parts[0]);
      const h = Number(parts[1]);
      return Number.isFinite(w) && Number.isFinite(h) ? qualityClass(w, h) : undefined;
    };
    const anyFits =
      maxHeight === 0 ||
      lines.some((l) => {
        if (!l.startsWith('#EXT-X-STREAM-INF')) return false;
        const h = heightOf(l);
        return h === undefined || h <= maxHeight;
      });

    const out: string[] = [];
    let skipNextUri = false;
    let nextIsPlaylist = false;
    for (let i = 0; i < lines.length; i++) {
      const t = lines[i].trim();
      if (!t) continue;
      if (t.startsWith('#EXT-X-STREAM-INF')) {
        const h = heightOf(t);
        if (anyFits && maxHeight > 0 && h !== undefined && h > maxHeight) {
          skipNextUri = true;
          continue;
        }
        nextIsPlaylist = true;
      }
      if (!t.startsWith('#')) {
        if (skipNextUri) {
          skipNextUri = false;
          continue;
        }
        out.push(toLocal(t, nextIsPlaylist));
        nextIsPlaylist = false;
        continue;
      }
      const uriMatch = t.match(/URI="([^"]+)"/);
      if (uriMatch) {
        const isPl = t.startsWith('#EXT-X-MEDIA') || t.startsWith('#EXT-X-I-FRAME-STREAM-INF');
        out.push(t.replace(`URI="${uriMatch[1]}"`, `URI="${toLocal(uriMatch[1], isPl)}"`));
        continue;
      }
      out.push(t);
    }
    return out.join('\n') + '\n';
  }

  private async servePlaylist(
    res: http.ServerResponse,
    entry: ProxyEntry,
    maxHeight: number,
    audio: string | undefined,
    preferAvc: boolean,
    headOnly: boolean,
  ): Promise<void> {
    let text = this.playlistCache.get(entry.url);
    if (!text) {
      for (let attempt = 0; attempt < 3; attempt++) {
        if (attempt > 0) await new Promise((r) => setTimeout(r, 200));
        try {
          const fetched = await httpClient.getText(
            entry.url,
            { 'User-Agent': httpClient.BROWSER_UA },
            { family: httpClient.familyOfUrl(entry.url), maxBytes: 8 * 1024 * 1024 },
          );
          this.rememberMediaPlaylist(entry.url, fetched);
          text = fetched;
          break;
        } catch {
          // retry
        }
      }
    }
    if (!text) {
      res.writeHead(302, { Location: entry.url, 'Content-Length': '0' });
      res.end();
      return;
    }

    const selected =
      text.indexOf('#EXT-X-STREAM-INF') >= 0
        ? selectMasterPlaylist(text, maxHeight, this.codecPrefGetter(), audio, preferAvc)
        : null;
    const rewritten = this.rewritePlaylist(entry.url, selected || text, maxHeight);
    const body = Buffer.from(rewritten, 'utf8');
    res.writeHead(200, {
      'Content-Type': 'application/vnd.apple.mpegurl; charset=utf-8',
      'Content-Length': String(body.length),
    });
    if (!headOnly) res.end(body);
    else res.end();
  }

  private async serveCaption(
    req: http.IncomingMessage,
    res: http.ServerResponse,
    entry: ProxyEntry,
    headOnly: boolean,
  ): Promise<void> {
    const auto = entry.kind === KIND_CAPTION_ASR;
    const cacheKey = `${entry.id}|${auto ? '1' : '0'}`;
    let cached = this.captionCache.get(cacheKey);
    if (!cached) {
      let raw: Buffer;
      try {
        raw = await httpClient.getBytes(entry.url, { 'User-Agent': httpClient.BROWSER_UA });
      } catch {
        const orig = withoutTranslation(entry.url);
        if (!orig) {
          res.writeHead(502);
          res.end('Caption fetch failed');
          return;
        }
        raw = await httpClient.getBytes(orig, { 'User-Agent': httpClient.BROWSER_UA });
      }
      const rendered = renderWebVtt(raw.toString('utf8'), auto);
      const body = rendered ? Buffer.from(rendered, 'utf8') : raw;
      cached = { body, mime: 'text/vtt; charset=utf-8' };
      if (body.length <= 2 * 1024 * 1024) {
        this.captionCache.set(cacheKey, cached);
      }
    }

    const requested = parseRangeHeader(req.headers.range);
    const len = cached.body.length;
    if (requested) {
      const end = Math.min(requested.end !== undefined ? requested.end : len - 1, len - 1);
      if (requested.start >= len || end < requested.start) {
        res.writeHead(416, { 'Content-Range': `bytes */${len}`, 'Content-Length': '0' });
        res.end();
        return;
      }
      const slice = cached.body.subarray(requested.start, end + 1);
      res.writeHead(206, {
        'Content-Type': cached.mime,
        'Content-Range': `bytes ${requested.start}-${end}/${len}`,
        'Accept-Ranges': 'bytes',
        'Content-Length': String(slice.length),
      });
      if (!headOnly) res.end(slice);
      else res.end();
      return;
    }

    res.writeHead(200, {
      'Content-Type': cached.mime,
      'Accept-Ranges': 'bytes',
      'Content-Length': String(len),
    });
    if (!headOnly) res.end(cached.body);
    else res.end();
  }
}

export const streamProxy = new LocalStreamProxy();
