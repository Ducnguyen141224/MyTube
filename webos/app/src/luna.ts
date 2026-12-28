import type {
  AccountHistoryResponse,
  AccountProfile,
  AppSettings,
  ChannelSummary,
  CommentItem,
  DeviceCodeState,
  HomeResponse,
  LanCastStatus,
  LibraryData,
  LiveChatMessage,
  PlaylistSummary,
  SearchFilters,
  SearchResponse,
  SponsorCategory,
  SponsorSegment,
  SubscriptionsResponse,
  VideoDetails,
  VideoItem,
} from './types';
import { SPONSOR_CATEGORIES } from './types';
import { getAppVersion } from './lib/version';
import {
  MOCK_ACCOUNT,
  MOCK_CHANNELS,
  MOCK_CHAT,
  MOCK_COMMENTS,
  MOCK_HOME,
  MOCK_LAN_CAST,
  MOCK_LIBRARY,
  MOCK_PLAYLISTS,
  MOCK_SEARCH,
  MOCK_SHORTS,
  MOCK_VIDEOS,
  buildMockWatchDetails,
} from './data/mockFixtures';
import { loadLocalSettings, saveLocalSettings } from './lib/storage';

const SERVICE_URI = 'luna://com.mytube.tv.service';
const DEFAULT_BRIDGE_URL = 'http://127.0.0.1:17890';

type LunaResponse = Record<string, unknown> & {
  returnValue?: boolean;
  errorCode?: number | string;
  errorText?: string;
};

interface PalmBridgeInstance {
  onservicecallback?: (msg: string) => void;
  call: (uri: string, payload: string) => void;
  cancel?: () => void;
}

declare global {
  interface Window {
    webOS?: {
      service?: {
        request: (
          uri: string,
          options: {
            method: string;
            parameters?: Record<string, unknown>;
            subscribe?: boolean;
            onSuccess?: (res: LunaResponse) => void;
            onFailure?: (res: LunaResponse) => void;
          }
        ) => { cancel?: () => void };
      };
      platformBack?: () => void;
    };
    PalmServiceBridge?: new () => PalmBridgeInstance;
  }
}

export type TransportMode = 'luna' | 'bridge' | 'mock';

function getSearchParams(): URLSearchParams {
  if (typeof window === 'undefined') return new URLSearchParams();
  return new URLSearchParams(window.location.search);
}

export function detectTransportMode(): TransportMode {
  const params = getSearchParams();
  if (params.get('mock') === '1') return 'mock';
  if (typeof window !== 'undefined') {
    if (window.webOS?.service?.request || window.PalmServiceBridge) {
      return 'luna';
    }
  }
  if (params.get('bridge')) return 'bridge';
  return 'bridge';
}

function getBridgeBase(): string {
  return getSearchParams().get('bridge') || DEFAULT_BRIDGE_URL;
}

async function rawCall(
  method: string,
  params: Record<string, unknown> = {},
  timeoutMs = 15000
): Promise<LunaResponse> {
  if (typeof window !== 'undefined' && window.webOS?.service?.request) {
    return new Promise((resolve, reject) => {
      let settled = false;
      const timer = window.setTimeout(() => {
        if (!settled) {
          settled = true;
          reject(new Error(`Luna timeout: ${method}`));
        }
      }, timeoutMs);

      window.webOS!.service!.request(SERVICE_URI, {
        method,
        parameters: params,
        onSuccess: (res) => {
          if (settled) return;
          settled = true;
          window.clearTimeout(timer);
          resolve(res);
        },
        onFailure: (res) => {
          if (settled) return;
          settled = true;
          window.clearTimeout(timer);
          reject(new Error(String(res.errorText ?? `Luna error: ${method}`)));
        },
      });
    });
  }

  if (typeof window !== 'undefined' && window.PalmServiceBridge) {
    return new Promise((resolve, reject) => {
      const bridge = new window.PalmServiceBridge!();
      let settled = false;
      const timer = window.setTimeout(() => {
        if (!settled) {
          settled = true;
          bridge.cancel?.();
          reject(new Error(`PalmBridge timeout: ${method}`));
        }
      }, timeoutMs);

      bridge.onservicecallback = (msg: string) => {
        if (settled) return;
        settled = true;
        window.clearTimeout(timer);
        try {
          const parsed = JSON.parse(msg) as LunaResponse;
          if (parsed.returnValue === false) {
            reject(new Error(String(parsed.errorText ?? `Service error: ${method}`)));
          } else {
            resolve(parsed);
          }
        } catch (err) {
          reject(err);
        }
      };

      bridge.call(`${SERVICE_URI}/${method}`, JSON.stringify(params));
    });
  }

  const controller = new AbortController();
  const timer = window.setTimeout(() => controller.abort(), timeoutMs);
  try {
    const resp = await fetch(`${getBridgeBase()}/${method}`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(params),
      signal: controller.signal,
    });
    const data = (await resp.json()) as LunaResponse;
    if (!resp.ok || data.returnValue === false) {
      throw new Error(String(data.errorText ?? `Bridge HTTP ${resp.status}`));
    }
    return data;
  } finally {
    window.clearTimeout(timer);
  }
}

function asArray<T = Record<string, unknown>>(val: unknown): T[] {
  return Array.isArray(val) ? (val as T[]) : [];
}

function asStr(val: unknown, fallback = ''): string {
  return typeof val === 'string' ? val : fallback;
}

function asNum(val: unknown, fallback = 0): number {
  return typeof val === 'number' && Number.isFinite(val) ? val : fallback;
}

function mapVideo(raw: Record<string, unknown>): VideoItem {
  const durationSec = asNum(raw.durationSec ?? raw.durationSecs ?? raw.lengthSecs ?? raw.duration);
  return {
    id: asStr(raw.id ?? raw.videoId),
    title: asStr(raw.title),
    channelId: asStr(raw.channelId ?? raw.authorId),
    channelName: asStr(raw.channelName ?? raw.author ?? raw.channel),
    channelAvatar: typeof raw.channelAvatar === 'string' ? raw.channelAvatar : undefined,
    thumbnail: asStr(raw.thumbnail ?? raw.thumb),
    durationSec,
    durationText: typeof raw.durationText === 'string' ? raw.durationText : undefined,
    viewsText: typeof raw.viewsText === 'string' ? raw.viewsText : undefined,
    publishedText: typeof raw.publishedText === 'string' ? raw.publishedText : undefined,
    isLive: Boolean(raw.isLive),
    isShort: Boolean(raw.isShort),
    isMembersOnly: Boolean(raw.isMembersOnly),
    isWatched: Boolean(raw.isWatched),
    resumeSec: typeof raw.resumeSec === 'number' ? raw.resumeSec : undefined,
    resumePercent:
      typeof raw.resumePercent === 'number'
        ? raw.resumePercent
        : typeof raw.percentWatched === 'number'
          ? raw.percentWatched
          : undefined,
  };
}

function mapChannel(raw: Record<string, unknown>): ChannelSummary {
  return {
    id: asStr(raw.id ?? raw.channelId),
    name: asStr(raw.name ?? raw.title),
    handle: typeof raw.handle === 'string' ? raw.handle : undefined,
    avatar: asStr(raw.avatar ?? raw.thumbnail),
    banner: typeof raw.banner === 'string' ? raw.banner : undefined,
    subscriberText: asStr(raw.subscriberText ?? raw.subscribersText) || undefined,
    videoCountText: typeof raw.videoCountText === 'string' ? raw.videoCountText : undefined,
    description: typeof raw.description === 'string' ? raw.description : undefined,
    isSubscribed: Boolean(raw.isSubscribed ?? raw.subscribed),
  };
}

function mapPlaylist(raw: Record<string, unknown>): PlaylistSummary {
  return {
    id: asStr(raw.id ?? raw.playlistId),
    title: asStr(raw.title ?? raw.name),
    author: asStr(raw.author ?? raw.channelName) || undefined,
    thumbnail: asStr(raw.thumbnail),
    videoCount: asNum(raw.videoCount ?? raw.count),
    isLocal: Boolean(raw.isLocal),
    isSaved: Boolean(raw.isSaved),
    description: typeof raw.description === 'string' ? raw.description : undefined,
  };
}

function isSponsorCategory(val: string): val is SponsorCategory {
  return (SPONSOR_CATEGORIES as readonly string[]).includes(val);
}

const ACCENT_HEX_MAP: Record<AppSettings['accent'], string> = {
  red: '#FF0033',
  pink: '#F0307E',
  purple: '#AB47BC',
  blue: '#3EA6FF',
  teal: '#00BFA5',
  green: '#2BA640',
  amber: '#FFA000',
};

function accentFromHex(hex: unknown, fallback: AppSettings['accent']): AppSettings['accent'] {
  if (typeof hex !== 'string') return fallback;
  const upper = hex.toUpperCase();
  const hit = (Object.entries(ACCENT_HEX_MAP) as Array<[AppSettings['accent'], string]>).find(
    ([, v]) => v === upper
  );
  return hit ? hit[0] : fallback;
}

function qualityFromMaxHeight(h: unknown, fallback: AppSettings['defaultQuality']): AppSettings['defaultQuality'] {
  if (typeof h !== 'number') return fallback;
  if (h >= 2160) return '2160';
  if (h >= 1440) return '1440';
  if (h >= 1080) return '1080';
  if (h >= 720) return '720';
  if (h >= 480) return '480';
  if (h >= 360) return '360';
  return 'auto';
}

function qualityToMaxHeight(q: AppSettings['defaultQuality']): number {
  return q === 'auto' ? 2160 : Number(q);
}

function mapSearchFilterToNumeric(filter?: SearchFilters): Record<string, number> | undefined {
  if (!filter) return undefined;
  const sortMap: Record<SearchFilters['sort'], number> = {
    relevance: 0,
    rating: 1,
    date: 2,
    views: 3,
  };
  const dateMap: Record<SearchFilters['uploadDate'], number> = {
    any: 0,
    hour: 1,
    today: 2,
    week: 3,
    month: 4,
    year: 5,
  };
  const kindMap: Record<SearchFilters['type'], number> = {
    all: 0,
    video: 1,
    channel: 2,
    playlist: 3,
    live: 0,
  };
  const durMap: Record<SearchFilters['duration'], number> = {
    any: 0,
    short: 1,
    long: 2,
    medium: 3,
  };
  const out: Record<string, number> = {};
  if (sortMap[filter.sort]) out.sort = sortMap[filter.sort];
  if (dateMap[filter.uploadDate]) out.date = dateMap[filter.uploadDate];
  if (kindMap[filter.type]) out.kind = kindMap[filter.type];
  if (durMap[filter.duration]) out.duration = durMap[filter.duration];
  if (filter.type === 'live') out.live = 1;
  return out;
}

class MyTubeClient {
  private mode: TransportMode = detectTransportMode();

  getMode(): TransportMode {
    return this.mode;
  }

  private isMock(): boolean {
    return this.mode === 'mock';
  }

  private async callOrFallback<T>(
    method: string,
    params: Record<string, unknown>,
    map: (res: LunaResponse) => T,
    mockFn: () => T
  ): Promise<T> {
    if (this.isMock()) return mockFn();
    const res = await rawCall(method, params);
    return map(res);
  }

  async ping(): Promise<{ ok: boolean; version: string; rssMb: number; mode: string }> {
    const fallbackVer = getAppVersion();
    return this.callOrFallback(
      'ping',
      {},
      (r) => ({
        ok: Boolean(r.ok ?? true),
        version: asStr(r.version, fallbackVer),
        rssMb: asNum(r.rssMb, 0),
        mode: asStr(r.mode, this.mode),
      }),
      () => ({ ok: true, version: fallbackVer, rssMb: 24.5, mode: 'mock' })
    );
  }

  async keepAlive(active: boolean, reason?: string): Promise<void> {
    if (this.isMock()) return;
    try {
      await rawCall('keepAlive', { active, reason });
    } catch {
      // Non-fatal in dev mode
    }
  }

  async setIncognito(active: boolean): Promise<void> {
    if (this.isMock()) return;
    try {
      await rawCall('setIncognito', { active });
    } catch {
      // Persist locally via settings even if service is momentarily offline
    }
  }

  async home(opts?: { chipParams?: string; continuation?: string }): Promise<HomeResponse> {
    const exploreCategory =
      opts?.chipParams && opts.chipParams.startsWith('UC') ? opts.chipParams : undefined;
    const chipToken = opts?.chipParams?.startsWith('token:') ? opts.chipParams.slice(6) : undefined;
    return this.callOrFallback(
      'home',
      {
        chipParams: exploreCategory || chipToken ? undefined : opts?.chipParams,
        chipToken,
        deferShorts: true,
        exploreCategory,
        continuation: opts?.continuation,
      },
      (res) => {
        const rawShelves = asArray(res.shelves);
        const shelves: HomeResponse['shelves'] = [];

        if (rawShelves.length > 0) {
          for (let i = 0; i < rawShelves.length; i += 1) {
            const sh = rawShelves[i];
            const videos = asArray(sh.items)
              .filter((it) => !it.kind || it.kind === 'video')
              .map(mapVideo)
              .filter((v) => v.id);
            if (!videos.length) continue;
            const kindRaw = asStr(sh.kind, videos.every((v) => v.isShort) ? 'shorts' : 'videos');
            const kind: HomeResponse['shelves'][number]['kind'] =
              kindRaw === 'shorts' || kindRaw === 'live' ? kindRaw : 'videos';
            shelves.push({
              id: asStr(sh.id, `shelf_${i}`),
              title: asStr(sh.title),
              kind,
              items: videos,
            });
          }
        }

        if (shelves.length === 0) {
          const items = asArray(res.items);
          const videos = items
            .filter((it) => !it.kind || it.kind === 'video')
            .map(mapVideo)
            .filter((v) => v.id);
          const shorts = videos.filter((v) => v.isShort);
          const regular = videos.filter((v) => !v.isShort);
          if (regular.length) {
            shelves.push({ id: 'home_main', title: '', kind: 'videos', items: regular.slice(0, 12) });
          }
          if (shorts.length) {
            shelves.push({ id: 'home_shorts', title: 'Shorts', kind: 'shorts', items: shorts });
          }
          if (regular.length > 12) {
            shelves.push({ id: 'home_more', title: '', kind: 'videos', items: regular.slice(12) });
          }
        }

        const chips = asArray(res.chips).map((c, idx) => ({
          id: c.token ? `token:${asStr(c.token)}` : asStr(c.params ?? c.id, String(idx)),
          label: asStr(c.title ?? c.label),
        }));
        return {
          chips,
          shelves,
          continuation: typeof res.continuation === 'string' ? res.continuation : undefined,
          source: asStr(res.source, 'personal'),
        };
      },
      () => MOCK_HOME
    );
  }

  async searchHistory(query?: string): Promise<string[]> {
    if (this.isMock()) return [];
    const data = await rawCall('searchHistory', { action: query ? 'add' : 'list', query, limit: 6 });
    return asArray<string>(data.queries).filter((term) => typeof term === 'string' && !!term.trim()).slice(0, 6);
  }

  async search(query: string, filter?: SearchFilters, continuation?: string, preview = false): Promise<SearchResponse> {
    return this.callOrFallback(
      'search',
      {
        query,
        filter: mapSearchFilterToNumeric(filter),
        preview,
        continuation,
      },
      (res) => {
        const all = asArray(res.items);
        return {
          items: all.filter((i) => !i.kind || i.kind === 'video').map(mapVideo),
          channels: all.filter((i) => i.kind === 'channel').map(mapChannel),
          playlists: all.filter((i) => i.kind === 'playlist').map(mapPlaylist),
          continuation: typeof res.continuation === 'string' ? res.continuation : undefined,
        };
      },
      () => {
        const q = query.trim().toLowerCase();
        if (!q) return MOCK_SEARCH;
        return {
          items: MOCK_VIDEOS.filter(
            (v) => v.title.toLowerCase().includes(q) || v.channelName.toLowerCase().includes(q)
          ),
          channels: MOCK_CHANNELS.filter((c) => c.name.toLowerCase().includes(q)),
          playlists: MOCK_PLAYLISTS.filter((p) => p.title.toLowerCase().includes(q)),
        };
      }
    );
  }

  async suggestions(query: string): Promise<string[]> {
    return this.callOrFallback(
      'suggestions',
      { query },
      (res) => asArray<string>(res.suggestions).filter((s) => typeof s === 'string'),
      () => {
        const q = query.trim();
        if (!q) return ['4K HDR Vietnam', 'LG OLED C4', 'Nhạc Acoustic', 'Sài Gòn 4K60'];
        return [`${q} 4K HDR`, `${q} không quảng cáo`, `${q} mới nhất`, `${q} đánh giá`];
      }
    );
  }

  async channel(
    channelId: string,
    tabParams?: string
  ): Promise<{
    info: ChannelSummary;
    tabs: { id: string; title: string; params?: string; selected?: boolean }[];
    items: VideoItem[];
    playlists: PlaylistSummary[];
  }> {
    return this.callOrFallback<{
      info: ChannelSummary;
      tabs: { id: string; title: string; params?: string; selected?: boolean }[];
      items: VideoItem[];
      playlists: PlaylistSummary[];
    }>(
      'channel',
      { channelId, tabParams },
      (res) => {
        const all = asArray(res.items);
        return {
          info: mapChannel((res.info ?? {}) as Record<string, unknown>),
          tabs: asArray(res.tabs).map((tb, idx) => ({
            id: asStr(tb.kind ?? tb.id, String(idx)),
            title: asStr(tb.title),
            params: typeof tb.params === 'string' ? tb.params : undefined,
            selected: Boolean(tb.selected),
          })),
          items: all.filter((i) => !i.kind || i.kind === 'video').map(mapVideo),
          playlists: all.filter((i) => i.kind === 'playlist').map(mapPlaylist),
        };
      },
      () => {
        const info = MOCK_CHANNELS.find((c) => c.id === channelId) ?? MOCK_CHANNELS[0];
        const byChannel = MOCK_VIDEOS.filter((v) => v.channelId === info.id);
        const shortsByChannel = MOCK_SHORTS.filter((s) => s.channelId === info.id);
        const liveByChannel = byChannel.filter((v) => v.isLive);
        const videosByChannel = byChannel.filter((v) => !v.isLive && !v.isShort);
        const tabs = [
          { id: 'home', title: 'Home', params: 'mock:home' },
          { id: 'videos', title: 'Videos', params: 'mock:videos' },
          { id: 'shorts', title: 'Shorts', params: 'mock:shorts' },
          { id: 'live', title: 'Live', params: 'mock:live' },
          { id: 'playlists', title: 'Playlists', params: 'mock:playlists' },
          { id: 'about', title: 'About', params: 'mock:about' },
        ];
        if (tabParams === 'mock:shorts') {
          return { info, tabs, items: shortsByChannel, playlists: [] };
        }
        if (tabParams === 'mock:live') {
          return { info, tabs, items: liveByChannel, playlists: [] };
        }
        if (tabParams === 'mock:playlists') {
          return { info, tabs, items: [], playlists: MOCK_PLAYLISTS };
        }
        if (tabParams === 'mock:videos') {
          return { info, tabs, items: videosByChannel, playlists: [] };
        }
        return { info, tabs, items: byChannel, playlists: [] };
      }
    );
  }

  async playlist(playlistId: string): Promise<{ info: PlaylistSummary; videos: VideoItem[] }> {
    return this.callOrFallback(
      'playlist',
      { playlistId },
      (res) => ({
        info: mapPlaylist((res.info ?? {}) as Record<string, unknown>),
        videos: asArray(res.videos).map(mapVideo),
      }),
      () => {
        const info = MOCK_PLAYLISTS.find((p) => p.id === playlistId) ?? MOCK_PLAYLISTS[0];
        return { info, videos: MOCK_VIDEOS.slice(0, 5) };
      }
    );
  }

  async shorts(forHome = false): Promise<VideoItem[]> {
    return this.callOrFallback(
      'shorts',
      { forHome },
      (res) => asArray(res.items).map(mapVideo),
      () => MOCK_SHORTS
    );
  }

  async watch(videoId: string): Promise<VideoDetails> {
    return this.callOrFallback(
      'watch',
      { videoId },
      (res) => {
        const ch = (res.channel ?? {}) as Record<string, unknown>;
        const chaptersRaw = asArray(res.chapters);
        const heatmapRaw = asArray(res.heatmap);
        const commentsSortRaw = (res.commentsSort ?? {}) as Record<string, unknown>;
        const liveChatRaw =
          res.liveChat && typeof res.liveChat === 'object'
            ? (res.liveChat as Record<string, unknown>)
            : null;
        return {
          video: {
            id: asStr(res.id, videoId),
            title: asStr(res.title),
            channelId: asStr(ch.id ?? ch.channelId),
            channelName: asStr(ch.name ?? ch.title),
            channelAvatar: typeof ch.avatar === 'string' ? ch.avatar : undefined,
            thumbnail:
              typeof res.thumbnail === 'string' && res.thumbnail
                ? res.thumbnail
                : `https://i.ytimg.com/vi/${encodeURIComponent(videoId)}/hqdefault.jpg`,
            durationSec: 0,
            viewsText: typeof res.viewsText === 'string' ? res.viewsText : undefined,
            publishedText: typeof res.dateText === 'string' ? res.dateText : undefined,
            isLive: Boolean(res.isLive),
          },
          description: asStr(res.description),
          likesText: typeof res.likesText === 'string' ? res.likesText : undefined,
          subscriberText: asStr(ch.subscriberText ?? ch.subscribersText) || undefined,
          isSubscribed: Boolean(ch.subscribed ?? ch.isSubscribed),
          isLive: Boolean(res.isLive),
          isAudioAvailable: true,
          commentsToken:
            typeof res.commentsToken === 'string' && res.commentsToken
              ? res.commentsToken
              : undefined,
          commentsSort: {
            top: typeof commentsSortRaw.top === 'string' ? commentsSortRaw.top : undefined,
            newest:
              typeof commentsSortRaw.newest === 'string' ? commentsSortRaw.newest : undefined,
            timed:
              typeof commentsSortRaw.timed === 'string' ? commentsSortRaw.timed : undefined,
          },
          liveChatTokens:
            liveChatRaw && typeof liveChatRaw.all === 'string' && typeof liveChatRaw.top === 'string'
              ? { top: liveChatRaw.top, all: liveChatRaw.all }
              : undefined,
          streams: [],
          captions: [],
          chapters: chaptersRaw.map((c, idx) => ({
            title: asStr(c.title),
            startSec: asNum(c.start),
            endSec: idx + 1 < chaptersRaw.length ? asNum(chaptersRaw[idx + 1].start) : 0,
            thumbnail: typeof c.thumbnail === 'string' ? c.thumbnail : undefined,
          })),
          heatmap: heatmapRaw.map((h) => ({
            startSec: asNum(h.start),
            endSec: asNum(h.start) + asNum(h.duration),
            intensity: asNum(h.intensity),
          })),
          related: asArray(res.related)
            .filter((i) => !i.kind || i.kind === 'video')
            .map(mapVideo),
          endScreens: [],
          sponsorSegments: [],
        };
      },
      () => buildMockWatchDetails(videoId)
    );
  }

  async streams(
    videoId: string,
    opts?: { maxHeight?: number; codecPref?: string; preferAvc?: boolean }
  ): Promise<Partial<VideoDetails> & { durationSec?: number }> {
    return this.callOrFallback<Partial<VideoDetails> & { durationSec?: number }>(
      'streams',
      { videoId, ...opts },
      (res) => {
        const videoStreams = asArray(res.video).map((f, i) => {
          const ci = (f.colorInfo ?? {}) as Record<string, unknown>;
          const transfer = typeof ci.transferCharacteristics === 'string' ? ci.transferCharacteristics : '';
          const isHdr = Boolean(
            f.isHdr || transfer === 'SMPTEST2084' || transfer === 'ARIB-STD-B67'
          );
          return {
            id: asStr(f.itag, `v_${i}`),
            url: asStr(f.url),
            mimeType: asStr(f.mimeType ?? f.mime, 'video/mp4'),
            codecs: asStr(f.codecs),
            width: typeof f.width === 'number' ? f.width : undefined,
            height: typeof f.height === 'number' ? f.height : undefined,
            fps: typeof f.fps === 'number' ? f.fps : undefined,
            bitrate: typeof f.bitrate === 'number' ? f.bitrate : undefined,
            qualityLabel: typeof f.qualityLabel === 'string' ? f.qualityLabel : undefined,
            isVideoOnly: true,
            isHdr,
          };
        });
        const audioStreams = asArray(res.audio).map((f, i) => ({
          id: asStr(f.itag, `a_${i}`),
          url: asStr(f.url),
          mimeType: asStr(f.mimeType ?? f.mime, 'audio/mp4'),
          codecs: asStr(f.codecs),
          bitrate: typeof f.bitrate === 'number' ? f.bitrate : undefined,
          language: typeof f.audioLanguage === 'string' ? f.audioLanguage : typeof f.language === 'string' ? f.language : undefined,
          audioLabel: typeof f.label === 'string' ? f.label : typeof f.audioTrackId === 'string' ? f.audioTrackId : undefined,
          isAudioOnly: true,
        }));
        const sb =
          res.storyboard && typeof res.storyboard === 'object'
            ? (res.storyboard as Record<string, unknown>)
            : null;
        return {
          hlsUrl:
            typeof res.proxyHlsUrl === 'string' && res.proxyHlsUrl
              ? res.proxyHlsUrl
              : typeof res.selectedMuxedUrl === 'string' && res.selectedMuxedUrl
                ? res.selectedMuxedUrl
                : undefined,
          dashUrl:
            typeof res.proxyDashUrl === 'string' && res.proxyDashUrl
              ? res.proxyDashUrl
              : undefined,
          streams: [...videoStreams, ...audioStreams],
          captions: asArray(res.captions).map((c, idx) => ({
            id: asStr(c.languageCode ?? c.lang, `cc_${idx}`),
            url: asStr(c.proxyUrl ?? c.url),
            languageCode: asStr(c.languageCode ?? c.lang, 'und'),
            name: asStr(c.name ?? c.label, 'CC'),
            isAutoGenerated: Boolean(c.isAutoGenerated ?? c.auto),
          })),
          storyboard:
            sb && typeof sb.urlTemplate === 'string'
              ? {
                  baseUrl: sb.urlTemplate,
                  width: asNum(sb.width, 160),
                  height: asNum(sb.height, 90),
                  cols: asNum(sb.cols, 5),
                  rows: asNum(sb.rows, 5),
                  intervalSec: Math.max(0.5, asNum(sb.intervalMs, 5000) / 1000),
                  count: asNum(sb.count, 0),
                }
              : undefined,
          clientUsed: asStr(res.source, 'mytube'),
          proxied: Boolean(res.proxyBase),
          durationSec:
            typeof res.lengthSecs === 'number' && res.lengthSecs > 0
              ? res.lengthSecs
              : undefined,
        };
      },
      () => {
        const mock = buildMockWatchDetails(videoId);
        return {
          streams: mock.streams,
          captions: mock.captions,
          clientUsed: mock.clientUsed,
          proxied: false,
        };
      }
    );
  }

  async sponsorSegments(videoId: string): Promise<SponsorSegment[]> {
    return this.callOrFallback(
      'sponsorSegments',
      { videoId },
      (res) =>
        asArray(res.segments)
          .filter((s) => isSponsorCategory(asStr(s.category)))
          .map((s) => ({
            uuid: asStr(s.uuid),
            category: asStr(s.category) as SponsorCategory,
            startSec: asNum(s.start),
            endSec: asNum(s.end),
            actionType: asStr(s.action, 'skip') as SponsorSegment['actionType'],
          })),
      () => buildMockWatchDetails(videoId).sponsorSegments
    );
  }

  async sponsorVote(uuid: string, up: boolean): Promise<void> {
    if (this.isMock()) return;
    try {
      await rawCall('sponsorVote', { uuid, up });
    } catch {
      // Non-fatal
    }
  }

  async comments(continuation?: string): Promise<CommentItem[]> {
    const batch = await this.commentsBatch(continuation);
    return batch.comments;
  }

  async commentsBatch(continuation?: string): Promise<{
    comments: CommentItem[];
    continuation?: string;
    sortTopToken?: string;
    sortNewToken?: string;
    sortTimedToken?: string;
  }> {
    return this.callOrFallback(
      'comments',
      { continuation: continuation ?? '' },
      (res) => ({
        comments: asArray(res.comments).map((c, i) => ({
          id: asStr(c.id, `c_${i}`),
          author: asStr(c.author),
          avatar: asStr(c.authorAvatar ?? c.avatar),
          text: asStr(c.text),
          publishedText: asStr(c.published ?? c.publishedText ?? c.time),
          likesText:
            typeof c.likes === 'string'
              ? c.likes
              : typeof c.likesText === 'string'
                ? c.likesText
                : undefined,
          replyCount:
            typeof c.replyCount === 'number'
              ? c.replyCount
              : typeof c.replyCount === 'string'
                ? parseInt(c.replyCount, 10) || 0
                : undefined,
          isPinned: Boolean(c.isPinned),
          isAuthorChannelOwner: Boolean(c.isCreator ?? c.isAuthorChannelOwner),
          isHearted: Boolean(c.hearted ?? c.isHearted),
        })),
        continuation: typeof res.continuation === 'string' ? res.continuation : undefined,
        sortTopToken: typeof res.sortTopToken === 'string' ? res.sortTopToken : undefined,
        sortNewToken: typeof res.sortNewToken === 'string' ? res.sortNewToken : undefined,
        sortTimedToken: typeof res.sortTimedToken === 'string' ? res.sortTimedToken : undefined,
      }),
      () => ({
        comments: MOCK_COMMENTS,
      })
    );
  }

  async playlistAction(
    action: 'create' | 'rename' | 'delete' | 'add' | 'remove' | 'toggle',
    opts: { id?: string; name?: string; video?: VideoItem; videoId?: string }
  ): Promise<{ active?: boolean }> {
    if (this.isMock()) {
      return { active: action === 'toggle' || action === 'add' };
    }
    const res = await rawCall('playlistAction', { action, ...opts });
    return {
      active: typeof res.active === 'boolean' ? res.active : undefined,
    };
  }

  async importData(
    content: string,
    format = 'auto'
  ): Promise<{ subscriptions: number; history: number; playlists: number; playlistVideos: number }> {
    if (this.isMock()) {
      const parsed = JSON.parse(content) as Record<string, unknown>;
      const lib = (parsed.library ?? parsed) as Record<string, unknown>;
      const subs = asArray(parsed.subscriptions ?? lib.subscriptions).length;
      const hist = asArray(parsed.history ?? lib.history).length;
      const pls = asArray(parsed.playlists ?? lib.localPlaylists).length;
      return { subscriptions: subs, history: hist, playlists: pls, playlistVideos: 0 };
    }
    const res = await rawCall('importData', { content, format });
    return {
      subscriptions: asNum(res.subscriptions),
      history: asNum(res.history),
      playlists: asNum(res.playlists),
      playlistVideos: asNum(res.playlistVideos),
    };
  }

  async updateCheck(opts: {
    currentVersion: string;
    repo?: string;
    includePrerelease?: boolean;
    force?: boolean;
  }): Promise<{
    configured: boolean;
    currentVersion: string;
    latestVersion?: string;
    hasUpdate: boolean;
    changelog?: string;
    releaseUrl?: string;
    publishedAt?: string;
    installMode: 'store_or_devmode';
    canSelfInstall: false;
    reason?: string;
  }> {
    if (this.isMock()) {
      if (!opts.repo) {
        return {
          configured: false,
          currentVersion: opts.currentVersion,
          hasUpdate: false,
          installMode: 'store_or_devmode',
          canSelfInstall: false,
          reason: 'not_configured',
        };
      }
      return {
        configured: true,
        currentVersion: opts.currentVersion,
        latestVersion: opts.currentVersion,
        hasUpdate: false,
        installMode: 'store_or_devmode',
        canSelfInstall: false,
        reason: 'up_to_date',
      };
    }
    const res = await rawCall('updateCheck', opts);
    return {
      configured: Boolean(res.configured),
      currentVersion: asStr(res.currentVersion, opts.currentVersion),
      latestVersion: typeof res.latestVersion === 'string' ? res.latestVersion : undefined,
      hasUpdate: Boolean(res.hasUpdate),
      changelog: typeof res.changelog === 'string' ? res.changelog : undefined,
      releaseUrl: typeof res.releaseUrl === 'string' ? res.releaseUrl : undefined,
      publishedAt: typeof res.publishedAt === 'string' ? res.publishedAt : undefined,
      installMode: 'store_or_devmode',
      canSelfInstall: false,
      reason: typeof res.reason === 'string' ? res.reason : undefined,
    };
  }

  async liveChat(
    continuation?: string
  ): Promise<{ messages: LiveChatMessage[]; next?: string; timeoutMs: number }> {
    return this.callOrFallback(
      'liveChat',
      { continuation: continuation ?? '' },
      (res) => ({
        messages: asArray(res.messages).map((m, i) => ({
          id: asStr(m.id, `m_${i}`),
          author: asStr(m.author),
          text: asStr(m.text),
          role: asStr(m.role, 'viewer') as LiveChatMessage['role'],
          superChatAmount: typeof m.paid === 'string' ? m.paid : undefined,
          timestampText: typeof m.timestampText === 'string' ? m.timestampText : undefined,
        })),
        next: typeof res.next === 'string' ? res.next : undefined,
        timeoutMs: Math.max(2000, asNum(res.timeoutMs, 5000)),
      }),
      () => ({ messages: MOCK_CHAT, timeoutMs: 8000 })
    );
  }

  async reportWatch(
    action: 'start' | 'tick' | 'pause' | 'end',
    videoId: string,
    positionSec: number,
    durationSec: number
  ): Promise<void> {
    if (this.isMock()) return;
    try {
      await rawCall('reportWatch', { action, videoId, positionSec, durationSec });
    } catch {
      // Non-fatal
    }
  }

  async subscriptions(opts?: {
    refresh?: boolean;
    continuation?: string;
    channelFilter?: string[];
  }): Promise<SubscriptionsResponse> {
    if (this.isMock()) {
      return {
        channels: MOCK_CHANNELS.filter((c) => c.isSubscribed),
        videos: MOCK_VIDEOS,
        source: 'mock',
      };
    }
    const [listRes, feedRes] = await Promise.all([
      rawCall('subscriptionsList', {}),
      rawCall('subscriptionsFeed', {
        refresh: Boolean(opts?.refresh),
        continuation: opts?.continuation,
        channelFilter: opts?.channelFilter,
      }).catch(() => ({ videos: [] } as LunaResponse)),
    ]);
    return {
      channels: asArray(listRes.subscriptions).map(mapChannel).filter((c) => c.id),
      videos: asArray(feedRes.videos).map(mapVideo).filter((v) => v.id),
      continuation: typeof feedRes.continuation === 'string' ? feedRes.continuation : undefined,
      source:
        feedRes.source === 'account' || feedRes.source === 'rss' || feedRes.source === 'cache'
          ? feedRes.source
          : feedRes.source === 'local'
            ? 'cache'
            : undefined,
    };
  }

  async accountHistory(opts?: {
    continuation?: string;
    limit?: number;
  }): Promise<AccountHistoryResponse> {
    if (this.isMock()) {
      return {
        signedIn: false,
        entries: [],
      };
    }
    const res = await rawCall('accountHistory', {
      continuation: opts?.continuation,
      limit: opts?.limit ?? 40,
    });
    const entries = asArray(res.entries)
      .map((entry) => {
        const nested =
          entry.video && typeof entry.video === 'object'
            ? (entry.video as Record<string, unknown>)
            : entry;
        const mapped = mapVideo(nested);
        if (typeof entry.progress === 'number' && entry.progress > 0) {
          mapped.resumeSec = entry.progress;
        }
        if (typeof entry.duration === 'number' && entry.duration > 0 && !mapped.durationSec) {
          mapped.durationSec = entry.duration;
        }
        if (typeof entry.resumePercent === 'number' && entry.resumePercent > 0) {
          mapped.resumePercent = entry.resumePercent;
        }
        return mapped;
      })
      .filter((v) => v.id);
    return {
      signedIn: Boolean(res.signedIn),
      entries,
      continuation: typeof res.continuation === 'string' ? res.continuation : undefined,
    };
  }

  async accountPlaylists(): Promise<PlaylistSummary[]> {
    if (this.isMock()) {
      return [];
    }
    try {
      const res = await rawCall('accountPlaylists', {});
      return asArray(res.playlists).map(mapPlaylist).filter((p) => p.id);
    } catch {
      return [];
    }
  }

  async historyRemove(opts: { videoId?: string; clearAll?: boolean }): Promise<void> {
    if (this.isMock()) return;
    await rawCall('historyRemove', opts);
  }

  async toggleSubscribe(channelId: string, name: string, subscribed: boolean): Promise<void> {
    if (this.isMock()) return;
    try {
      await rawCall('subscribe', { channelId, name, subscribed });
    } catch {
      // Handled optimistically in UI
    }
  }

  async library(): Promise<LibraryData> {
    if (this.isMock()) {
      return MOCK_LIBRARY;
    }
    const [histRes, plRes, settingsRes] = await Promise.all([
      rawCall('historyList', { limit: 40 }),
      rawCall('playlistsList', {}).catch(() => ({ playlists: [] } as LunaResponse)),
      rawCall('settingsGet', {}).catch(() => ({ settings: {} } as LunaResponse)),
    ]);

    const history = asArray(histRes.entries)
      .map((entry) => {
        const nested =
          entry.video && typeof entry.video === 'object'
            ? (entry.video as Record<string, unknown>)
            : entry;
        const mapped = mapVideo(nested);
        if (typeof entry.progress === 'number' && entry.progress > 0) {
          mapped.resumeSec = entry.progress;
        }
        if (typeof entry.duration === 'number' && entry.duration > 0 && !mapped.durationSec) {
          mapped.durationSec = entry.duration;
        }
        return mapped;
      })
      .filter((v) => v.id);

    const rawPlaylists = asArray(plRes.playlists);
    const findSystemVideos = (sys: string): VideoItem[] => {
      const hit = rawPlaylists.find((p) => p.system === sys || p.id === sys);
      return hit ? asArray(hit.videos).map(mapVideo).filter((v) => v.id) : [];
    };
    const userPlaylists = rawPlaylists
      .filter((p) => !p.system && p.id !== 'watch_later' && p.id !== 'favorites' && p.id !== 'liked')
      .map((p) => {
        const vids = asArray(p.videos).map(mapVideo);
        return {
          id: asStr(p.id),
          title: asStr(p.name ?? p.title),
          author: 'MyTube',
          thumbnail: vids[0]?.thumbnail ?? '',
          videoCount: vids.length,
          isLocal: true,
          isSaved: true,
        };
      })
      .filter((p) => p.id);

    const settingsObj = (settingsRes.settings ?? {}) as Record<string, unknown>;
    const blockedChannels = asArray(settingsObj.blockedChannels)
      .map((c) => mapChannel(c))
      .filter((c) => c.id);

    return {
      history,
      watchLater: findSystemVideos('watch_later'),
      liked: findSystemVideos('liked'),
      favorites: findSystemVideos('favorites'),
      savedPlaylists: userPlaylists,
      localPlaylists: userPlaylists,
      blockedChannels,
    };
  }

  async authStatus(): Promise<AccountProfile> {
    return this.callOrFallback(
      'authStatus',
      {},
      (res) => {
        const acc = (res.account ?? {}) as Record<string, unknown>;
        return {
          signedIn: Boolean(res.signedIn),
          name: typeof acc.name === 'string' ? acc.name : undefined,
          handle: typeof acc.handle === 'string' ? acc.handle : undefined,
          avatar: typeof acc.avatar === 'string' ? acc.avatar : undefined,
        };
      },
      () => MOCK_ACCOUNT
    );
  }

  async authStart(clientId?: string, clientSecret?: string): Promise<DeviceCodeState> {
    return this.callOrFallback(
      'authStart',
      { clientId, clientSecret },
      (res) => {
        const url = asStr(res.verificationUrl, 'https://www.google.com/device');
        const userCode = asStr(res.userCode);
        return {
          deviceCode: typeof res.deviceCode === 'string' ? res.deviceCode : undefined,
          userCode,
          verificationUrl: url,
          qrUrl: asStr(res.manualUrl, `${url}?user_code=${encodeURIComponent(userCode)}`),
          expiresInSec: asNum(res.expiresIn, 1800),
          intervalSec: asNum(res.interval, 5),
          status: 'pending',
        };
      },
      () => ({
        deviceCode: 'mock-device-code',
        userCode: 'MYT-482-K9P',
        verificationUrl: 'https://youtube.com/activate',
        qrUrl: 'https://youtube.com/activate?user_code=MYT-482-K9P',
        expiresInSec: 1800,
        intervalSec: 5,
        status: 'pending',
      })
    );
  }

  async authPoll(deviceCode: string): Promise<{
    status: 'pending' | 'slow_down' | 'approved' | 'expired' | 'denied' | 'error';
    account?: AccountProfile;
    errorText?: string;
  }> {
    if (this.isMock()) return { status: 'pending' };
    const res = await rawCall('authPoll', { deviceCode });
    const status = asStr(res.status, 'pending') as
      | 'pending'
      | 'slow_down'
      | 'approved'
      | 'expired'
      | 'denied'
      | 'error';
    const acc = (res.account ?? {}) as Record<string, unknown>;
    return {
      status,
      account:
        status === 'approved'
          ? {
              signedIn: true,
              name: typeof acc.name === 'string' ? acc.name : undefined,
              handle: typeof acc.handle === 'string' ? acc.handle : undefined,
              avatar: typeof acc.avatar === 'string' ? acc.avatar : undefined,
            }
          : undefined,
      errorText: typeof res.errorText === 'string' ? res.errorText : undefined,
    };
  }

  async authSignOut(): Promise<void> {
    if (this.isMock()) return;
    await rawCall('authSignOut', {});
  }

  async lanCastStart(): Promise<LanCastStatus> {
    return this.callOrFallback(
      'lanCastStart',
      {},
      (res) => ({
        running: Boolean(res.active),
        url: asStr(res.url),
      }),
      () => MOCK_LAN_CAST
    );
  }

  async lanCastStatus(): Promise<LanCastStatus> {
    return this.callOrFallback(
      'lanCastStatus',
      {},
      (res) => {
        const lv =
          res.lastVideo && typeof res.lastVideo === 'object'
            ? (res.lastVideo as Record<string, unknown>)
            : null;
        return {
          running: Boolean(res.active),
          url: asStr(res.url),
          lastVideo:
            lv && typeof lv.videoId === 'string'
              ? {
                  videoId: lv.videoId,
                  startSec: typeof lv.startSec === 'number' ? lv.startSec : undefined,
                  playlistId: typeof lv.playlistId === 'string' ? lv.playlistId : undefined,
                  receivedAt: asNum(lv.receivedAt, 0),
                }
              : undefined,
        };
      },
      () => MOCK_LAN_CAST
    );
  }

  async lanCastStop(): Promise<void> {
    if (this.isMock()) return;
    try {
      await rawCall('lanCastStop', {});
    } catch {
      // Non-fatal
    }
  }

  async loadSettings(): Promise<AppSettings> {
    const local = loadLocalSettings();
    if (this.isMock()) return local;
    try {
      const res = await rawCall('settingsGet', {});
      const remote = (res.settings ?? {}) as Record<string, unknown>;
      const merged: AppSettings = {
        ...local,
        language: remote.language === 'en' ? 'en' : remote.language === 'vi' ? 'vi' : local.language,
        theme:
          typeof remote.oledBlack === 'boolean'
            ? remote.oledBlack
              ? 'oled'
              : 'dark'
            : local.theme,
        accent: accentFromHex(remote.accentColor, local.accent),
        lowRamMode:
          typeof remote.lowRamMode === 'boolean' ? remote.lowRamMode : local.lowRamMode,
        ambientGlow:
          typeof remote.ambientGlow === 'boolean' ? remote.ambientGlow : local.ambientGlow,
        defaultQuality: qualityFromMaxHeight(remote.maxQuality, local.defaultQuality),
        preferredCodec:
          remote.codecPref === 'av1' ||
          remote.codecPref === 'vp9' ||
          remote.codecPref === 'h264' ||
          remote.codecPref === 'auto'
            ? remote.codecPref
            : local.preferredCodec,
        autoplayNext:
          typeof remote.autoplay === 'boolean' ? remote.autoplay : local.autoplayNext,
        captionsEnabled:
          typeof remote.captionsAutoEnable === 'boolean'
            ? remote.captionsAutoEnable
            : local.captionsEnabled,
        deArrowEnabled:
          typeof remote.dearrowEnabled === 'boolean'
            ? remote.dearrowEnabled
            : local.deArrowEnabled,
        rydEnabled:
          typeof remote.rydEnabled === 'boolean' ? remote.rydEnabled : local.rydEnabled,
        sponsorBlockEnabled:
          typeof remote.sponsorBlockEnabled === 'boolean'
            ? remote.sponsorBlockEnabled
            : local.sponsorBlockEnabled,
        hideShorts:
          typeof remote.hideShorts === 'boolean' ? remote.hideShorts : local.hideShorts,
        hideLive: typeof remote.hideLive === 'boolean' ? remote.hideLive : local.hideLive,
        ipv4Only: typeof remote.ipv4Only === 'boolean' ? remote.ipv4Only : local.ipv4Only,
        proxyUrl: typeof remote.proxy === 'string' ? remote.proxy : local.proxyUrl,
        updateRepo: typeof remote.updateRepo === 'string' ? remote.updateRepo : local.updateRepo,
      };
      saveLocalSettings(merged);
      return merged;
    } catch {
      return local;
    }
  }

  async saveSettings(settings: AppSettings): Promise<void> {
    saveLocalSettings(settings);
    if (this.isMock()) return;
    const sponsorCategories: Record<string, string> = {};
    for (const cat of SPONSOR_CATEGORIES) {
      const a = settings.sponsorActions[cat];
      sponsorCategories[cat] = a === 'ignore' ? 'off' : a;
    }
    const servicePatch = {
      language: settings.language,
      oledBlack: settings.theme === 'oled',
      accentColor: ACCENT_HEX_MAP[settings.accent],
      lowRamMode: settings.lowRamMode,
      ambientGlow: settings.ambientGlow,
      maxQuality: qualityToMaxHeight(settings.defaultQuality),
      codecPref: settings.preferredCodec,
      autoplay: settings.autoplayNext,
      captionsAutoEnable: settings.captionsEnabled,
      dearrowEnabled: settings.deArrowEnabled,
      rydEnabled: settings.rydEnabled,
      sponsorBlockEnabled: settings.sponsorBlockEnabled,
      sponsorCategories,
      hideShorts: settings.hideShorts,
      hideLive: settings.hideLive,
      ipv4Only: settings.ipv4Only,
      proxy: settings.proxyUrl,
      oauthClientId: settings.customOAuthClientId,
      oauthClientSecret: settings.customOAuthClientSecret,
      updateRepo: settings.updateRepo,
    };
    try {
      await rawCall('settingsUpdate', { patch: servicePatch });
    } catch {
      // Local copy already persisted
    }
  }

  async exportBackup(): Promise<string> {
    if (this.isMock()) {
      return JSON.stringify({ version: 1, settings: loadLocalSettings(), library: MOCK_LIBRARY }, null, 2);
    }
    const res = await rawCall('exportData', {});
    return JSON.stringify(res.backup ?? {}, null, 2);
  }
}

export const myTubeClient = new MyTubeClient();
