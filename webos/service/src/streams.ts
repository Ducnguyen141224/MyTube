/**
 * Multi-client YouTube stream extractor with fallback waterfall:
 *   VISIONOS -> TV (signed in) -> IOS (rotating visitor) -> ANDROID -> TV (anon) -> ANDROID_VR
 * Zero external binaries: TVHTML5 v5 `n` and `signatureCipher` challenges run in V8 via `ejs.ts`.
 * Ported from Stream-Tube-Desktop `src/api/streams.rs` (MIT).
 */
import { URL } from 'url';
import * as auth from './auth';
import * as ejs from './ejs';
import * as http from './http';
import * as innertube from './innertube';
import { getPath, strAt, text } from './jsonParse';
import { LruCache } from './lru';
import { hlsAttr, hlsMediaName, isAvcCodecs, isHdrCodecs, isOriginalAudioLabel, qualityClass, streamProxy } from './proxy';
import { store } from './store';
import { CaptionTrack, EndScreenElement, EndScreenTarget, Storyboard, StreamFormat, StreamInfo } from './types';

const VISION_VERSION = '1.02';
const VISION_UA =
  'Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15';

const IOS_VERSION = '20.10.4';
const IOS_UA = 'com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)';

const VR_VERSION = '1.65.10';
const VR_UA =
  'com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip';

const ANDROID_VERSION = '20.10.38';
const ANDROID_UA = 'com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip';

export const TV5_VERSION = '5.20251120';
const TV5_UA =
  'Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1';

const STREAM_CACHE_TTL_MS = 2 * 3600 * 1000;
const streamCache = new LruCache<string, { info: StreamInfo; at: number }>(32);

let cachedVisitor: { value: string; at: number } | null = null;
let keptIosVisitor = '';

export function clearStreamCache(): void {
  streamCache.clear();
}

export async function getVisitorData(): Promise<string> {
  if (cachedVisitor && Date.now() - cachedVisitor.at < 6 * 3600 * 1000) {
    return cachedVisitor.value;
  }
  try {
    const r = await http.postJson<Record<string, unknown>>(
      'https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false',
      {
        context: {
          client: { clientName: 'WEB', clientVersion: innertube.WEB_VERSION, hl: 'en', gl: 'US' },
        },
      },
    );
    const v = strAt(r, '/responseContext/visitorData');
    if (v) {
      cachedVisitor = { value: v, at: Date.now() };
      return v;
    }
  } catch {
    // ignore
  }
  return '';
}

function playabilityError(r: unknown, label?: string): string | null {
  const status = strAt(r, '/playabilityStatus/status') || '';
  if (status === 'OK') return null;
  const reason = strAt(r, '/playabilityStatus/reason') || '';
  let detail = status;
  if (reason && status && reason.toLowerCase() !== status.toLowerCase()) detail = `${reason} (${status})`;
  else if (reason) detail = reason;
  return label ? `${label}: ${detail}` : detail;
}

function isBotCheck(errMsg: string): boolean {
  const low = errMsg.toLowerCase();
  return low.indexOf('not a bot') >= 0 || low.indexOf('login_required') >= 0;
}

function cleanLang(code: string): string | undefined {
  const c = code.trim().replace(/-orig$/, '').trim();
  if (!c) return undefined;
  const low = c.toLowerCase();
  if (low === 'und' || low === 'zxx' || low === 'mul' || low === 'qaa' || low === 'none' || low === 'unknown') {
    return undefined;
  }
  return c;
}

function parseRangePair(node: unknown): [number, number] | undefined {
  if (!node || typeof node !== 'object') return undefined;
  const o = node as Record<string, unknown>;
  const start = Number(o.start);
  const end = Number(o.end);
  if (Number.isFinite(start) && Number.isFinite(end) && end >= start) return [start, end];
  return undefined;
}

function parseFormat(f: Record<string, unknown>, isMuxed = false): StreamFormat | null {
  const url = typeof f.url === 'string' ? f.url : '';
  if (!url) return null;
  const mimeFull = typeof f.mimeType === 'string' ? f.mimeType : '';
  const semi = mimeFull.indexOf(';');
  const mime = (semi >= 0 ? mimeFull.slice(0, semi) : mimeFull).trim();
  const codecs =
    semi >= 0
      ? mimeFull
          .slice(semi + 1)
          .trim()
          .replace(/^codecs=/i, '')
          .replace(/^"|"$/g, '')
      : '';
  const isAudio = mime.startsWith('audio');
  const colorRaw = f.colorInfo as Record<string, unknown> | undefined;
  const audioTrack = f.audioTrack as Record<string, unknown> | undefined;

  return {
    itag: Number(f.itag) || 0,
    url,
    mime,
    codecs,
    bitrate: Number(f.bitrate) || 0,
    width: Number(f.width) || 0,
    height: Number(f.height) || 0,
    fps: Number(f.fps) || 0,
    qualityLabel: typeof f.qualityLabel === 'string' ? f.qualityLabel : '',
    audioTrackId: audioTrack && typeof audioTrack.id === 'string' ? audioTrack.id : undefined,
    audioLanguage: audioTrack && typeof audioTrack.displayName === 'string' ? audioTrack.displayName : undefined,
    audioDefault: audioTrack && typeof audioTrack.audioIsDefault === 'boolean' ? audioTrack.audioIsDefault : true,
    isAutoDubbed: audioTrack ? Boolean(audioTrack.isAutoDubbed) : false,
    contentLength: f.contentLength !== undefined ? Number(f.contentLength) || undefined : undefined,
    isAudio,
    isMuxed,
    initRange: parseRangePair(f.initRange),
    indexRange: parseRangePair(f.indexRange),
    colorInfo: colorRaw
      ? {
          primaries: typeof colorRaw.primaries === 'string' ? colorRaw.primaries : undefined,
          transferCharacteristics:
            typeof colorRaw.transferCharacteristics === 'string' ? colorRaw.transferCharacteristics : undefined,
          matrixCoefficients: typeof colorRaw.matrixCoefficients === 'string' ? colorRaw.matrixCoefficients : undefined,
        }
      : undefined,
    xtags: typeof f.xtags === 'string' ? f.xtags : undefined,
  };
}

export function parseStoryboard(spec: string): Storyboard | undefined {
  const parts = spec.split('|');
  if (parts.length < 2) return undefined;
  const base = parts[0];
  const levelIdx = parts.length - 2;
  const f = parts[parts.length - 1].split('#');
  if (f.length < 8) return undefined;
  const width = Number(f[0]);
  const height = Number(f[1]);
  const count = Number(f[2]);
  const cols = Number(f[3]);
  const rows = Number(f[4]);
  const intervalMs = Number(f[5]);
  if (![width, height, count, cols, rows, intervalMs].every((n) => Number.isFinite(n))) return undefined;
  const urlTemplate = base.replace('$L', String(levelIdx)).replace('$N', f[6]) + `&sigh=${f[7]}`;
  return { urlTemplate, width, height, count, cols, rows, intervalMs };
}

function parseEndscreen(r: unknown): EndScreenElement[] {
  const elements = getPath(r, '/endscreen/endscreenRenderer/elements');
  if (!Array.isArray(elements)) return [];
  const out: EndScreenElement[] = [];
  for (let i = 0; i < elements.length; i++) {
    const el = (elements[i] as Record<string, unknown>).endscreenElementRenderer as Record<string, unknown> | undefined;
    if (!el) continue;
    const width = Number(el.width) || 0;
    const startMs = Number(el.startMs) || 0;
    const endMs = Number(el.endMs) || 0;
    if (width <= 0 || endMs <= startMs) continue;
    const style = typeof el.style === 'string' ? el.style : '';
    const vid = strAt(el, '/endpoint/watchEndpoint/videoId');
    const pid = strAt(el, '/endpoint/watchEndpoint/playlistId') || strAt(el, '/endpoint/watchPlaylistEndpoint/playlistId');
    const bid = strAt(el, '/endpoint/browseEndpoint/browseId');
    let target: EndScreenTarget | null = null;
    if (vid) {
      if (style === 'PLAYLIST' && pid) target = { kind: 'playlist', id: pid, videoId: vid };
      else target = { kind: 'video', id: vid, playlistId: pid };
    } else if (pid) {
      target = { kind: 'playlist', id: pid };
    } else if (bid) {
      target = bid.startsWith('VL') ? { kind: 'playlist', id: bid.slice(2) } : { kind: 'channel', id: bid };
    }
    if (!target) continue;
    const thumbs = getPath(el, '/image/thumbnails');
    const lastThumb = Array.isArray(thumbs) && thumbs.length > 0 ? (thumbs[thumbs.length - 1] as { url?: string }).url : undefined;
    out.push({
      style,
      title: text(el.title),
      image: lastThumb,
      left: Number(el.left) || 0,
      top: Number(el.top) || 0,
      width,
      aspectRatio: Math.max(0.25, Number(el.aspectRatio) || 16 / 9),
      startSecs: startMs / 1000,
      endSecs: endMs / 1000,
      target,
    });
  }
  return out;
}

export function parsePlayerResponse(r: Record<string, unknown>, source = 'innertube'): StreamInfo {
  const vd = (r.videoDetails || {}) as Record<string, unknown>;
  const sd = (r.streamingData || {}) as Record<string, unknown>;
  const video: StreamFormat[] = [];
  const audio: StreamFormat[] = [];
  const muxed: StreamFormat[] = [];

  const adaptive = Array.isArray(sd.adaptiveFormats) ? (sd.adaptiveFormats as Array<Record<string, unknown>>) : [];
  for (let i = 0; i < adaptive.length; i++) {
    const sf = parseFormat(adaptive[i], false);
    if (!sf) continue;
    if (sf.isAudio) audio.push(sf);
    else video.push(sf);
  }
  const fmts = Array.isArray(sd.formats) ? (sd.formats as Array<Record<string, unknown>>) : [];
  for (let i = 0; i < fmts.length; i++) {
    const sf = parseFormat(fmts[i], true);
    if (sf) muxed.push(sf);
  }

  video.sort((a, b) => b.height - a.height || b.fps - a.fps || b.bitrate - a.bitrate);
  audio.sort((a, b) => b.bitrate - a.bitrate);

  const captions: CaptionTrack[] = [];
  const rawCaps = getPath(r, '/captions/playerCaptionsTracklistRenderer/captionTracks');
  if (Array.isArray(rawCaps)) {
    for (let i = 0; i < rawCaps.length; i++) {
      const c = rawCaps[i] as Record<string, unknown>;
      const baseRaw = typeof c.baseUrl === 'string' ? c.baseUrl : '';
      if (!baseRaw) continue;
      const base = baseRaw.replace(/&fmt=srv3/g, '');
      captions.push({
        lang: typeof c.languageCode === 'string' ? c.languageCode : '',
        name: text(c.name),
        url: `${base}&fmt=vtt`,
        json3Url: `${base}&fmt=json3`,
        srv3Url: `${base}&fmt=srv3`,
        auto: c.kind === 'asr',
      });
    }
  }

  let originalLanguage: string | undefined;
  let defaultLang: string | undefined;
  for (let i = 0; i < audio.length; i++) {
    const a = audio[i];
    const langFromId = a.audioTrackId ? cleanLang(a.audioTrackId.split('.')[0]) : undefined;
    const xLangMatch = a.xtags ? a.xtags.match(/(?:^|:)lang=([^:]+)/) : null;
    const lang = langFromId || (xLangMatch ? cleanLang(xLangMatch[1]) : undefined);
    if (!lang) continue;
    if (
      (a.xtags && a.xtags.indexOf('acont=original') >= 0) ||
      (a.audioLanguage && isOriginalAudioLabel(a.audioLanguage)) ||
      (a.audioTrackId && a.audioTrackId.endsWith('.4'))
    ) {
      originalLanguage = lang;
      break;
    }
    if (a.audioDefault && !a.isAutoDubbed && !defaultLang) defaultLang = lang;
  }
  if (!originalLanguage) originalLanguage = defaultLang;

  const sbSpec = strAt(r, '/storyboards/playerStoryboardSpecRenderer/spec');
  return {
    id: typeof vd.videoId === 'string' ? vd.videoId : '',
    title: typeof vd.title === 'string' ? vd.title : '',
    author: typeof vd.author === 'string' ? vd.author : '',
    channelId: typeof vd.channelId === 'string' ? vd.channelId : '',
    lengthSecs: Number(vd.lengthSeconds) || 0,
    viewCount: vd.viewCount !== undefined ? Number(vd.viewCount) || undefined : undefined,
    description: typeof vd.shortDescription === 'string' ? vd.shortDescription : '',
    isLive: Boolean(vd.isLive),
    hlsUrl: typeof sd.hlsManifestUrl === 'string' ? sd.hlsManifestUrl : undefined,
    video,
    audio,
    muxed,
    captions,
    originalLanguage,
    storyboard: sbSpec ? parseStoryboard(sbSpec) : undefined,
    loudnessDb:
      typeof getPath(r, '/playerConfig/audioConfig/loudnessDb') === 'number'
        ? (getPath(r, '/playerConfig/audioConfig/loudnessDb') as number)
        : undefined,
    source,
    hlsOnly: false,
    endscreen: parseEndscreen(r),
  };
}

async function hlsVariants(
  masterUrl: string,
  vod: boolean,
): Promise<{ video: StreamFormat[]; audio: StreamFormat[]; origLang?: string }> {
  const manifest = await http.getText(masterUrl);
  if (vod && manifest.indexOf('#EXT-X-STREAM-INF:') >= 0) {
    streamProxy.rememberVodPlaylist(masterUrl, manifest);
  }
  const lines = manifest.split(/\r?\n/);
  const video: StreamFormat[] = [];
  const audio: StreamFormat[] = [];
  let origLang: string | undefined;

  for (let i = 0; i < lines.length; i++) {
    const l = lines[i];
    if (l.startsWith('#EXT-X-MEDIA') && l.indexOf('TYPE=AUDIO') >= 0) {
      const langCode = cleanLang(hlsAttr(l, 'LANGUAGE') || '') || '';
      const name = hlsMediaName(l);
      const isOrig =
        l.indexOf('acont=original') >= 0 ||
        l.indexOf('acont%3Doriginal') >= 0 ||
        (name !== undefined && isOriginalAudioLabel(name));
      if (isOrig && langCode && !origLang) origLang = langCode;
      if (name && !audio.some((a) => a.audioLanguage === name)) {
        audio.push({
          itag: 0,
          url: '',
          mime: 'audio/hls',
          codecs: '',
          bitrate: 0,
          width: 0,
          height: 0,
          fps: 0,
          qualityLabel: langCode,
          audioLanguage: name,
          audioDefault: isOrig,
          isAudio: true,
          isMuxed: false,
        });
      }
      continue;
    }
    if (!l.startsWith('#EXT-X-STREAM-INF')) continue;
    const uri = lines[i + 1];
    if (!uri) break;
    i++;
    const res = hlsAttr(l, 'RESOLUTION') || '';
    const [w, h] = res.split('x').map((x) => Number(x) || 0);
    const fps = Math.floor(Number(hlsAttr(l, 'FRAME-RATE')) || 0);
    const bitrate = Number(hlsAttr(l, 'BANDWIDTH')) || 0;
    const cls = qualityClass(w, h);
    const codecs = hlsAttr(l, 'CODECS') || '';
    const existing = video.find((e) => qualityClass(e.width, e.height) === cls && e.fps === fps);
    if (existing) {
      const curHdr = isHdrCodecs(existing.codecs) ? 0 : 1;
      const newHdr = isHdrCodecs(codecs) ? 0 : 1;
      if (newHdr > curHdr || (newHdr === curHdr && bitrate > existing.bitrate)) {
        existing.bitrate = bitrate;
        existing.url = uri.trim();
        existing.codecs = codecs;
      }
      continue;
    }
    video.push({
      itag: 0,
      url: uri.trim(),
      mime: 'application/vnd.apple.mpegurl',
      codecs,
      bitrate,
      width: w,
      height: h,
      fps,
      qualityLabel: `${cls}p${fps > 30 ? fps : ''}`,
      audioDefault: true,
      isAudio: false,
      isMuxed: false,
    });
  }
  video.sort((a, b) => b.height - a.height || b.fps - a.fps || b.bitrate - a.bitrate);
  if (audio.length < 2) audio.length = 0;
  return { video, audio, origLang };
}

async function hlsClient(
  videoId: string,
  opts: {
    label: string;
    source: string;
    id: string;
    version: string;
    ua: string;
    client: Record<string, unknown>;
    useVisitor: boolean;
  },
): Promise<StreamInfo> {
  const s = store.getSettings();
  const callOnce = async (vd: string): Promise<Record<string, unknown>> => {
    const client: Record<string, unknown> = {
      ...opts.client,
      userAgent: opts.ua,
      hl: s.language || 'vi',
      gl: s.region || 'VN',
    };
    if (vd) client.visitorData = vd;
    const headers: Record<string, string> = {
      'User-Agent': opts.ua,
      'X-YouTube-Client-Name': opts.id,
      'X-YouTube-Client-Version': opts.version,
      Origin: 'https://www.youtube.com',
    };
    if (vd) headers['X-Goog-Visitor-Id'] = vd;
    const r = await http.postJson<Record<string, unknown>>(
      'https://www.youtube.com/youtubei/v1/player?prettyPrint=false',
      { videoId, contentCheckOk: true, racyCheckOk: true, context: { client } },
      headers,
    );
    const err = playabilityError(r, opts.label);
    if (err) throw new Error(err);
    return r;
  };

  let resp: Record<string, unknown> | null = null;
  if (opts.useVisitor) {
    resp = await callOnce(await getVisitorData());
  } else {
    // Rotating visitor strategy for iOS client
    for (let attempt = 0; attempt < 4; attempt++) {
      const vd = attempt % 2 === 0 ? keptIosVisitor : '';
      const r = await callOnce(vd);
      resp = r;
      if (strAt(r, '/streamingData/hlsManifestUrl')) {
        const returnedVd = strAt(r, '/responseContext/visitorData');
        if (!vd && returnedVd) keptIosVisitor = returnedVd;
        break;
      }
      if (keptIosVisitor && vd === keptIosVisitor && attempt >= 2) keptIosVisitor = '';
    }
  }
  if (!resp) throw new Error(`${opts.label}: no response`);
  const info = parsePlayerResponse(resp, opts.source);
  if (!info.hlsUrl) throw new Error(`${opts.label}: no HLS manifest`);
  info.audio = [];
  info.muxed = [];
  try {
    const parsed = await hlsVariants(info.hlsUrl, !info.isLive);
    info.video = parsed.video;
    info.audio = parsed.audio;
    if (!info.originalLanguage && parsed.origLang) info.originalLanguage = parsed.origLang;
  } catch {
    // Keep hlsUrl even if variant probe fails
  }
  info.hlsOnly = true;
  return info;
}

async function visionos(videoId: string): Promise<StreamInfo> {
  return hlsClient(videoId, {
    label: 'visionOS',
    source: 'visionos',
    id: '101',
    version: VISION_VERSION,
    ua: VISION_UA,
    client: {
      clientName: 'VISIONOS',
      clientVersion: VISION_VERSION,
      deviceMake: 'Apple',
      deviceModel: 'RealityDevice17,1',
      osName: 'visionOS',
      osVersion: '26.5.23O471',
    },
    useVisitor: true,
  });
}

async function ios(videoId: string): Promise<StreamInfo> {
  return hlsClient(videoId, {
    label: 'iOS',
    source: 'ios',
    id: '5',
    version: IOS_VERSION,
    ua: IOS_UA,
    client: {
      clientName: 'IOS',
      clientVersion: IOS_VERSION,
      deviceMake: 'Apple',
      deviceModel: 'iPhone16,2',
      osName: 'iPhone',
      osVersion: '18.3.2.22D82',
    },
    useVisitor: false,
  });
}

async function androidVr(videoId: string): Promise<StreamInfo> {
  const s = store.getSettings();
  const vd = await getVisitorData();
  const headers: Record<string, string> = {
    'User-Agent': VR_UA,
    'X-YouTube-Client-Name': '28',
    'X-YouTube-Client-Version': VR_VERSION,
  };
  if (vd) headers['X-Goog-Visitor-Id'] = vd;
  const r = await http.postJson<Record<string, unknown>>(
    'https://www.youtube.com/youtubei/v1/player?prettyPrint=false',
    {
      videoId,
      contentCheckOk: true,
      racyCheckOk: true,
      context: {
        client: {
          clientName: 'ANDROID_VR',
          clientVersion: VR_VERSION,
          deviceMake: 'Oculus',
          deviceModel: 'Quest 3',
          androidSdkVersion: 32,
          osName: 'Android',
          osVersion: '12L',
          hl: s.language || 'vi',
          gl: s.region || 'VN',
          ...(vd ? { visitorData: vd } : {}),
        },
      },
    },
    headers,
  );
  const err = playabilityError(r, 'Android VR');
  if (err) throw new Error(err);
  const info = parsePlayerResponse(r, 'android_vr');
  if (info.video.length > 0 && info.audio.length === 0 && info.muxed.length === 0 && !info.hlsUrl) {
    throw new Error('Android VR: no audio formats');
  }
  return info;
}

async function android(videoId: string): Promise<StreamInfo> {
  const s = store.getSettings();
  const vd = await getVisitorData();
  const headers: Record<string, string> = {
    'User-Agent': ANDROID_UA,
    'X-YouTube-Client-Name': '3',
    'X-YouTube-Client-Version': ANDROID_VERSION,
  };
  if (vd) headers['X-Goog-Visitor-Id'] = vd;
  const r = await http.postJson<Record<string, unknown>>(
    'https://www.youtube.com/youtubei/v1/player?prettyPrint=false',
    {
      videoId,
      contentCheckOk: true,
      racyCheckOk: true,
      context: {
        client: {
          clientName: 'ANDROID',
          clientVersion: ANDROID_VERSION,
          androidSdkVersion: 30,
          osName: 'Android',
          osVersion: '11',
          hl: s.language || 'vi',
          gl: s.region || 'VN',
          ...(vd ? { visitorData: vd } : {}),
        },
      },
    },
    headers,
  );
  const err = playabilityError(r, 'Android');
  if (err) throw new Error(err);
  const info = parsePlayerResponse(r, 'android');
  info.video = [];
  info.audio = [];
  if (info.muxed.length === 0 && !info.hlsUrl) throw new Error('Android: no playable formats');
  return info;
}

export async function tvPlayerResponse(
  videoId: string,
  token?: string,
  sts?: number,
): Promise<Record<string, unknown>> {
  const s = store.getSettings();
  const headers: Record<string, string> = {
    'User-Agent': TV5_UA,
    'X-YouTube-Client-Name': '7',
    'X-YouTube-Client-Version': TV5_VERSION,
    Origin: 'https://www.youtube.com',
  };
  if (token) headers.Authorization = `Bearer ${token}`;
  return http.postJson<Record<string, unknown>>(
    'https://www.youtube.com/youtubei/v1/player?prettyPrint=false',
    {
      videoId,
      contentCheckOk: true,
      racyCheckOk: true,
      context: {
        client: {
          clientName: 'TVHTML5',
          clientVersion: TV5_VERSION,
          deviceMake: 'Samsung',
          deviceModel: 'UKS9800',
          osName: 'Tizen',
          osVersion: '2.4.0',
          userAgent: TV5_UA,
          hl: s.language || 'vi',
          gl: s.region || 'VN',
        },
      },
      ...(sts !== undefined ? { playbackContext: { contentPlaybackContext: { signatureTimestamp: sts } } } : {}),
    },
    headers,
  );
}

async function unlockStreamUrls(r: Record<string, unknown>, player: ejs.PlayerScript): Promise<void> {
  const sd = r.streamingData as Record<string, unknown> | undefined;
  if (!sd) return;
  const listNames = ['adaptiveFormats', 'formats'] as const;
  interface Entry {
    fmt: Record<string, unknown>;
    url: URL;
    n?: string;
    sig?: { c: string; sp: string };
  }
  const entries: Entry[] = [];
  const nList: string[] = [];
  const sigList: string[] = [];

  for (const listName of listNames) {
    const arr = Array.isArray(sd[listName]) ? (sd[listName] as Array<Record<string, unknown>>) : [];
    for (let i = 0; i < arr.length; i++) {
      const f = arr[i];
      let urlStr = typeof f.url === 'string' ? f.url : '';
      let sig: { c: string; sp: string } | undefined;
      if (!urlStr && typeof f.signatureCipher === 'string') {
        const params = new URLSearchParams(f.signatureCipher);
        const u = params.get('url');
        const sc = params.get('s');
        const sp = params.get('sp') || 'signature';
        if (!u || !sc) continue;
        urlStr = u;
        sig = { c: sc, sp };
      }
      if (!urlStr) continue;
      let parsed: URL;
      try {
        parsed = new URL(urlStr);
      } catch {
        continue;
      }
      const n = parsed.searchParams.get('n') || undefined;
      if (n) nList.push(n);
      if (sig) sigList.push(sig.c);
      entries.push({ fmt: f, url: parsed, n, sig });
    }
  }

  const solved = nList.length > 0 || sigList.length > 0 ? await ejs.solve(player, nList, sigList) : { n: {}, sig: {} };
  for (let i = 0; i < entries.length; i++) {
    const e = entries[i];
    let ok = true;
    if (e.n) {
      const solvedN = solved.n[e.n];
      if (solvedN) e.url.searchParams.set('n', solvedN);
      else ok = false;
    }
    if (e.sig) {
      const solvedSig = solved.sig[e.sig.c];
      if (solvedSig) e.url.searchParams.set(e.sig.sp, solvedSig);
      else ok = false;
    }
    if (ok) e.fmt.url = e.url.toString();
    else delete e.fmt.url;
  }
}

async function tv(videoId: string): Promise<StreamInfo> {
  const token = await auth.getAccessToken();
  const label = token ? 'TV (signed in)' : 'TV';
  const player = await ejs.getPlayer();
  const r = await tvPlayerResponse(videoId, token, player.sts);
  const err = playabilityError(r, label);
  if (err) throw new Error(err);
  await unlockStreamUrls(r, player);
  const info = parsePlayerResponse(r, token ? 'tv-account' : 'tv');
  if (info.video.length === 0 && info.muxed.length === 0 && !info.hlsUrl) {
    throw new Error(`${label}: no playable formats`);
  }
  return info;
}

function hasVideoCodec(info: StreamInfo, codec: string): boolean {
  const check = (f: StreamFormat): boolean => {
    const c = f.codecs.toLowerCase();
    if (codec === 'av1') return c.startsWith('av01') || c === 'av1';
    if (codec === 'vp9') return c.startsWith('vp9') || c.startsWith('vp09');
    if (codec === 'h264') return isAvcCodecs(c);
    return false;
  };
  return codec === 'h264' ? info.video.some(check) || info.muxed.some(check) : info.video.some(check);
}

async function resolveOnce(videoId: string): Promise<StreamInfo> {
  const s = store.getSettings();
  const mode = s.streamBackend || 'auto';
  const signedIn = auth.isSignedIn();
  const errors: string[] = [];

  const attempt = async (fn: () => Promise<StreamInfo>): Promise<StreamInfo | null> => {
    try {
      return await fn();
    } catch (e) {
      errors.push(e instanceof Error ? e.message : String(e));
      return null;
    }
  };

  if (mode === 'visionos') {
    return (await attempt(() => visionos(videoId))) || (await attempt(() => ios(videoId))) || (await attempt(() => androidVr(videoId))) || (() => { throw new Error(errors.join('\n')); })();
  }
  if (mode === 'android_vr') {
    return (await attempt(() => androidVr(videoId))) || (await attempt(() => visionos(videoId))) || (await attempt(() => ios(videoId))) || (() => { throw new Error(errors.join('\n')); })();
  }
  if (mode === 'tv') {
    return (await attempt(() => tv(videoId))) || (await attempt(() => visionos(videoId))) || (await attempt(() => ios(videoId))) || (() => { throw new Error(errors.join('\n')); })();
  }
  if (mode === 'ios') {
    return (await attempt(() => ios(videoId))) || (await attempt(() => visionos(videoId))) || (await attempt(() => androidVr(videoId))) || (() => { throw new Error(errors.join('\n')); })();
  }

  // Auto waterfall
  let vrCached: StreamInfo | null = null;
  if (!signedIn && s.codecPref === 'av1') {
    vrCached = await attempt(() => androidVr(videoId));
    if (vrCached && hasVideoCodec(vrCached, 'av1')) return vrCached;
  }

  const vis = await attempt(() => visionos(videoId));
  if (vis) return vis;

  if (signedIn) {
    const tvRes = await attempt(() => tv(videoId));
    if (tvRes) return tvRes;
  }

  const iosRes = await attempt(() => ios(videoId));
  if (iosRes) return iosRes;

  const andRes = await attempt(() => android(videoId));
  if (andRes && (andRes.video.length > 0 || andRes.muxed.length > 0 || andRes.hlsUrl)) return andRes;

  if (!signedIn) {
    const tvRes = await attempt(() => tv(videoId));
    if (tvRes) return tvRes;
  }

  const vrRes = vrCached || (await attempt(() => androidVr(videoId)));
  if (vrRes && (vrRes.video.length > 0 || vrRes.muxed.length > 0 || vrRes.hlsUrl)) return vrRes;

  throw new Error(errors.join('\n') || 'No playable streams found');
}

export async function getStreams(videoId: string, forceRefresh = false): Promise<StreamInfo> {
  if (!forceRefresh) {
    const hit = streamCache.get(videoId);
    if (hit && Date.now() - hit.at < STREAM_CACHE_TTL_MS) return hit.info;
  }
  let info: StreamInfo;
  try {
    info = await resolveOnce(videoId);
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    if (isBotCheck(msg) && http.switchFamily()) {
      try {
        info = await resolveOnce(videoId);
      } catch {
        http.switchFamily();
        throw err;
      }
    } else {
      throw err;
    }
  }
  if (!info.isLive) {
    streamCache.set(videoId, { info, at: Date.now() });
  }
  return info;
}

export function pickFormats(
  info: StreamInfo,
  maxHeight: number,
  codecPref: string,
  audioLang?: string,
  preferAvc = false,
): { video?: StreamFormat; audio?: StreamFormat } {
  const s = store.getSettings();
  const codecRank = (f: StreamFormat): number => {
    const c = f.codecs.toLowerCase();
    const kind = c.startsWith('av01') ? 'av1' : c.startsWith('vp9') || c.startsWith('vp09') ? 'vp9' : 'h264';
    if (codecPref === kind) return 3;
    if (kind === 'vp9') return 2;
    if (kind === 'h264') return 1;
    return 0;
  };
  const fits = info.video.filter((f) => maxHeight === 0 || qualityClass(f.width, f.height) <= maxHeight);
  const pool = fits.length > 0 ? fits : info.video;
  let video: StreamFormat | undefined;
  if (pool.length > 0) {
    video = pool.reduce((a, b) => {
      const avcA = preferAvc && isAvcCodecs(a.codecs) ? 1 : 0;
      const avcB = preferAvc && isAvcCodecs(b.codecs) ? 1 : 0;
      if (avcB !== avcA) return avcB > avcA ? b : a;
      const ca = qualityClass(a.width, a.height);
      const cb = qualityClass(b.width, b.height);
      if (cb !== ca) return cb > ca ? b : a;
      const sdrA = isHdrCodecs(a.codecs) ? 0 : 1;
      const sdrB = isHdrCodecs(b.codecs) ? 0 : 1;
      if (sdrB !== sdrA) return sdrB > sdrA ? b : a;
      if (b.fps !== a.fps) return b.fps > a.fps ? b : a;
      const ra = codecRank(a);
      const rb = codecRank(b);
      if (rb !== ra) return rb > ra ? b : a;
      return b.bitrate > a.bitrate ? b : a;
    });
  }

  let audioPool = info.audio.slice();
  if (audioLang) {
    const matched = audioPool.filter((a) => a.audioLanguage === audioLang || (a.audioTrackId || '').startsWith(audioLang));
    if (matched.length > 0) audioPool = matched;
  } else if (!s.originalAudio) {
    const langMatch = audioPool.filter((a) => (a.audioLanguage || '').toLowerCase().startsWith((s.language || 'vi').toLowerCase()));
    if (langMatch.length > 0) audioPool = langMatch;
  } else {
    const defs = audioPool.filter((a) => a.audioDefault);
    if (defs.length > 0) audioPool = defs;
  }
  const audio =
    audioPool.length > 0
      ? audioPool.reduce((a, b) => {
          const oa = a.codecs.indexOf('opus') >= 0 ? 1 : 0;
          const ob = b.codecs.indexOf('opus') >= 0 ? 1 : 0;
          if (ob !== oa) return ob > oa ? b : a;
          return b.bitrate > a.bitrate ? b : a;
        })
      : undefined;
  return { video, audio };
}

export function attachProxyUrls(
  info: StreamInfo,
  opts: { maxHeight?: number; codecPref?: string; audioLang?: string; preferAvc?: boolean } = {},
) {
  const s = store.getSettings();
  const maxHeight = opts.maxHeight !== undefined ? opts.maxHeight : s.maxQuality;
  const codecPref = opts.codecPref || s.codecPref || 'auto';
  const preferAvc = Boolean(opts.preferAvc);

  const captions = info.captions.map((c) => ({
    ...c,
    proxyUrl: streamProxy.registerCaption(c.url, c.auto),
  }));
  const proxyHlsUrl = info.hlsUrl
    ? streamProxy.registerHls(info.hlsUrl, maxHeight, opts.audioLang, preferAvc)
    : undefined;
  const proxyDashUrl =
    !info.hlsOnly && !info.isLive && info.video.length > 0 && info.audio.length > 0
      ? streamProxy.registerDashMpd(info, maxHeight)
      : undefined;
  const { video, audio } = info.hlsOnly
    ? { video: undefined, audio: undefined }
    : pickFormats(info, maxHeight, codecPref, opts.audioLang, preferAvc);
  const selectedVideoUrl =
    !info.hlsOnly && video && video.url
      ? streamProxy.registerStream(video.url, video.contentLength, video.mime)
      : undefined;
  const selectedAudioUrl =
    !info.hlsOnly && audio && audio.url
      ? streamProxy.registerStream(audio.url, audio.contentLength, audio.mime)
      : undefined;
  const bestMuxed = !info.hlsOnly && info.muxed.length > 0 ? info.muxed[0] : undefined;
  const selectedMuxedUrl =
    bestMuxed && bestMuxed.url ? streamProxy.registerStream(bestMuxed.url, bestMuxed.contentLength, bestMuxed.mime) : undefined;
  const selectedAudioOnlyUrl = selectedAudioUrl || selectedMuxedUrl || proxyHlsUrl;

  return {
    ...info,
    captions,
    proxyBase: streamProxy.baseUrl(),
    proxyHlsUrl,
    proxyDashUrl,
    selectedVideoUrl,
    selectedAudioUrl,
    selectedMuxedUrl,
    selectedAudioOnlyUrl,
  };
}
