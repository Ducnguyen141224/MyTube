/**
 * MyTube LG webOS Luna JS Service (`com.mytube.tv.service`).
 *
 * Dual-mode entrypoint:
 * - On LG webOS TV: registers every method via `webos-service` over Luna Bus 2.
 * - On PC dev/test (`--dev --port=17890`): serves the exact same JSON handlers
 *   over `http://127.0.0.1:17890/<method>` with CORS headers + `GET /health`.
 */
import http from 'http';
import * as auth from './auth';
import { exportBackup, importBackupText } from './backup';
import { applyContentFilter, cachedSubscriptionFeed, personalFeed, refreshSubscriptionFeed } from './feed';
import * as httpClient from './http';
import * as innertube from './innertube';
import { keepAlive } from './keepAlive';
import { lanCast } from './lanCast';
import { isAllowedOrigin, streamProxy } from './proxy';
import * as services from './services';
import { store, redactSecrets } from './store';
import { attachProxyUrls, clearStreamCache, getStreams } from './streams';
import { CastVideoEvent, SearchFilter, Settings, VideoItem } from './types';
import { checkForUpdate } from './updater';
import { watchReporter } from './watchReporter';

const SERVICE_ID = 'com.mytube.tv.service';
const SERVICE_VERSION = '1.0.0';
const STARTED_AT = Date.now();

httpClient.configureHttp(() => {
  const s = store.getSettings();
  return { ipv4Only: s.ipv4Only, proxy: s.proxy };
});

streamProxy.configure({
  codecPrefGetter: () => store.getSettings().codecPref,
});

function ok<T extends Record<string, unknown>>(data: T): { returnValue: true } & T {
  return { returnValue: true, ...data };
}

function fail(err: unknown, code = -1): { returnValue: false; errorCode: number; errorText: string } {
  const msg = redactSecrets(err instanceof Error ? err.message : String(err || 'Unknown error'));
  return { returnValue: false, errorCode: code, errorText: msg };
}

function getPingPayload() {
  const mem = process.memoryUsage();
  return {
    ok: true,
    version: SERVICE_VERSION,
    uptimeSec: Math.floor((Date.now() - STARTED_AT) / 1000),
    rssBytes: mem.rss,
    rssMb: Number((mem.rss / (1024 * 1024)).toFixed(2)),
    heapUsedMb: Number((mem.heapUsed / (1024 * 1024)).toFixed(2)),
    heapTotalMb: Number((mem.heapTotal / (1024 * 1024)).toFixed(2)),
    externalMb: Number((mem.external / (1024 * 1024)).toFixed(2)),
    proxyBase: streamProxy.baseUrl(),
    incognito: store.isIncognito(),
    signedIn: auth.isSignedIn(),
    mode: isWebOsMode ? 'webos' : 'dev',
  };
}

let isWebOsMode = false;

type MethodHandler = (payload: Record<string, unknown>) => Promise<Record<string, unknown>> | Record<string, unknown>;

const handlers: Record<string, MethodHandler> = {
  // ─── Health & Lifecycle ───
  ping: () => ok(getPingPayload()),

  keepAlive: (p) => ok(keepAlive.setActive(Boolean(p.active), typeof p.reason === 'string' ? p.reason : 'playback')),

  setIncognito: (p) => {
    const active = store.setIncognito(Boolean(p.active));
    clearStreamCache();
    return ok({ active });
  },

  // ─── Browse / Search ───
  home: async (p) => {
    const continuation = typeof p.continuation === 'string' && p.continuation ? p.continuation : undefined;
    const exploreCat = typeof p.exploreCategory === 'string' && p.exploreCategory ? p.exploreCategory : undefined;

    if (exploreCat) {
      const cat =
        innertube.EXPLORE_CHANNELS.find((c) => c.title.toLowerCase() === exploreCat.toLowerCase() || c.id === exploreCat) ||
        innertube.EXPLORE_CHANNELS[0];
      const page = await innertube.explore(cat.id);
      return ok({ items: applyContentFilter(page.items), continuation: page.continuation, source: 'explore' });
    }

    if (continuation) {
      if (continuation.startsWith('explore:')) {
        let idx = Number(continuation.slice(8));
        if (!Number.isInteger(idx) || idx < 0) idx = 0;
        while (idx < innertube.EXPLORE_CHANNELS.length) {
          const cat = innertube.EXPLORE_CHANNELS[idx];
          const page = await innertube.explore(cat.id);
          const filtered = applyContentFilter(page.items);
          idx++;
          if (filtered.length > 0 || page.continuation) {
            const nextCont =
              page.continuation ||
              (idx < innertube.EXPLORE_CHANNELS.length ? `explore:${idx}` : undefined);
            return ok({ items: filtered, continuation: nextCont, source: 'explore' });
          }
        }
        return ok({ items: [], source: 'explore' });
      }
      if (auth.isSignedIn()) {
        const res = await auth.tvCall('browse', { continuation });
        const page = innertube.collectItems(res);
        return ok({ items: applyContentFilter(page.items), continuation: page.continuation, source: 'account' });
      }
      const page = await innertube.browseContinue(continuation);
      return ok({ items: applyContentFilter(page.items), continuation: page.continuation, source: 'explore' });
    }

    if (auth.isSignedIn()) {
      try {
        const acc = await innertube.accountHome();
        if (acc.items.length > 0) {
          return ok({
            items: applyContentFilter(acc.items),
            continuation: acc.continuation,
            chips: acc.chips,
            source: 'account',
          });
        }
      } catch {
        // Fallback to personal / explore
      }
    }

    try {
      const personal = await personalFeed();
      if (personal.length > 0) {
        return ok({ items: applyContentFilter(personal), source: 'personal' });
      }
    } catch {
      // Fallback to explore
    }

    const fallback = await innertube.explore(innertube.EXPLORE_CHANNELS[0].id);
    return ok({
      items: applyContentFilter(fallback.items),
      continuation: fallback.continuation || 'explore:1',
      source: 'explore',
      chips: innertube.EXPLORE_CHANNELS.map((c) => ({ title: c.title, params: c.id })),
    });
  },

  search: async (p) => {
    const query = typeof p.query === 'string' ? p.query.trim() : '';
    const continuation = typeof p.continuation === 'string' && p.continuation ? p.continuation : undefined;
    const filter = p.filter && typeof p.filter === 'object' ? (p.filter as SearchFilter) : undefined;
    if (!query && !continuation) return ok({ items: [] });
    if (query && !continuation) store.addSearchQuery(query);
    const page = await innertube.search(query, filter, continuation);
    return ok({ items: applyContentFilter(page.items), continuation: page.continuation });
  },

  suggestions: async (p) => {
    const query = typeof p.query === 'string' ? p.query : '';
    return ok({ suggestions: await innertube.suggestions(query) });
  },

  channel: async (p) => {
    const channelId = typeof p.channelId === 'string' ? p.channelId : '';
    if (!channelId) throw new Error('Missing channelId');
    const tabParams = typeof p.tabParams === 'string' && p.tabParams ? p.tabParams : undefined;
    const continuation =
      typeof p.continuation === 'string' && p.continuation
        ? p.continuation
        : typeof p.sortToken === 'string' && p.sortToken
          ? p.sortToken
          : undefined;
    const page = await innertube.channel(channelId, tabParams, continuation);
    return ok({ ...page, items: applyContentFilter(page.items) });
  },

  playlist: async (p) => {
    const playlistId = typeof p.playlistId === 'string' ? p.playlistId : '';
    if (!playlistId) throw new Error('Missing playlistId');
    const continuation = typeof p.continuation === 'string' && p.continuation ? p.continuation : undefined;
    const page = await innertube.playlist(playlistId, continuation);
    return ok({ ...page });
  },

  shorts: async (p) => {
    const continuation = typeof p.continuation === 'string' && p.continuation ? p.continuation : undefined;
    const seed = typeof p.seed === 'string' && p.seed ? p.seed : undefined;
    const res = await innertube.shortsFeed(continuation, seed);
    return ok({ ...res });
  },

  resolveUrl: async (p) => {
    const url = typeof p.url === 'string' ? p.url : '';
    if (!url) throw new Error('Missing url');
    return ok(await innertube.resolveUrl(url));
  },

  // ─── Watch / Streams / Proxy ───
  watch: async (p) => {
    const videoId = typeof p.videoId === 'string' ? p.videoId : '';
    if (!videoId) throw new Error('Missing videoId');
    const playlistId = typeof p.playlistId === 'string' && p.playlistId ? p.playlistId : undefined;
    const w = await innertube.watchPage(videoId, playlistId);
    if (w.title) {
      watchReporter.rememberVideo({
        id: w.id || videoId,
        title: w.title,
        channelName: w.channel.name || '',
        channelId: w.channel.id || undefined,
        channelAvatar: w.channel.avatar,
        thumbnail: innertube.defaultThumb(videoId),
        viewsText: w.viewsText || undefined,
        publishedText: w.dateText || undefined,
        isLive: w.isLive,
        isShort: false,
        isUpcoming: false,
        isMembersOnly: false,
      });
    }
    return ok({ ...w, related: applyContentFilter(w.related) });
  },

  relatedContinue: async (p) => {
    const continuation = typeof p.continuation === 'string' ? p.continuation : '';
    if (!continuation) return ok({ items: [] });
    const page = await innertube.relatedContinue(continuation);
    return ok({ items: applyContentFilter(page.items), continuation: page.continuation });
  },

  streams: async (p) => {
    const videoId = typeof p.videoId === 'string' ? p.videoId : '';
    if (!videoId) throw new Error('Missing videoId');
    await streamProxy.start();
    const info = await getStreams(videoId, Boolean(p.forceRefresh));
    if (info.title) {
      watchReporter.rememberVideo({
        id: info.id || videoId,
        title: info.title,
        channelName: info.author || '',
        channelId: info.channelId || undefined,
        thumbnail: innertube.defaultThumb(videoId),
        durationSecs: info.lengthSecs || undefined,
        isLive: info.isLive,
        isShort: false,
        isUpcoming: false,
        isMembersOnly: false,
      });
    }
    const enriched = attachProxyUrls(info, {
      maxHeight: typeof p.maxHeight === 'number' ? p.maxHeight : undefined,
      codecPref: typeof p.codecPref === 'string' ? p.codecPref : undefined,
      audioLang: typeof p.audioLang === 'string' ? p.audioLang : undefined,
      preferAvc: Boolean(p.preferAvc),
    });
    return ok({ ...enriched });
  },

  proxyRegister: async (p) => {
    const url = typeof p.url === 'string' ? p.url : '';
    if (!url) throw new Error('Missing url');
    await streamProxy.start();
    const kind = typeof p.kind === 'string' ? p.kind : 'stream';
    let proxied = url;
    if (kind === 'hls') {
      proxied = streamProxy.registerHls(
        url,
        typeof p.maxHeight === 'number' ? p.maxHeight : 0,
        typeof p.audio === 'string' ? p.audio : undefined,
        Boolean(p.preferAvc),
      );
    } else if (kind === 'pass') {
      proxied = streamProxy.registerPass(url, typeof p.mime === 'string' ? p.mime : 'application/octet-stream');
    } else if (kind === 'caption') {
      proxied = streamProxy.registerCaption(url, Boolean(p.auto));
    } else {
      proxied = streamProxy.registerStream(
        url,
        typeof p.length === 'number' ? p.length : undefined,
        typeof p.mime === 'string' ? p.mime : 'video/mp4',
      );
    }
    return ok({ url: proxied });
  },

  comments: async (p) => {
    const continuation = typeof p.continuation === 'string' ? p.continuation : '';
    if (!continuation) return ok({ comments: [] });
    return ok({ ...(await innertube.comments(continuation)) });
  },

  liveChat: async (p) => {
    const continuation = typeof p.continuation === 'string' ? p.continuation : '';
    if (!continuation) throw new Error('Missing continuation');
    return ok({ ...(await innertube.liveChat(continuation)) });
  },

  reportWatch: async (p) => {
    const action = (typeof p.action === 'string' ? p.action : 'tick') as 'start' | 'tick' | 'pause' | 'end';
    const videoId = typeof p.videoId === 'string' ? p.videoId : '';
    if (!videoId) throw new Error('Missing videoId');
    const pos = typeof p.positionSec === 'number' ? p.positionSec : 0;
    const dur = typeof p.durationSec === 'number' ? p.durationSec : 0;
    const video = p.video && typeof p.video === 'object' ? (p.video as VideoItem) : undefined;
    return ok(await watchReporter.report(action, videoId, pos, dur, video));
  },

  // ─── Third-party services ───
  sponsorSegments: async (p) => {
    const videoId = typeof p.videoId === 'string' ? p.videoId : '';
    if (!videoId) return ok({ segments: [] });
    const s = store.getSettings();
    const server = typeof p.server === 'string' && p.server ? p.server : s.sponsorBlockServer;
    const categories = Array.isArray(p.categories)
      ? (p.categories as string[])
      : Object.keys(s.sponsorCategories).filter((k) => s.sponsorCategories[k] !== 'off');
    const segments = await services.sponsorSegments(videoId, server, categories);
    return ok({ segments });
  },

  sponsorViewed: async (p) => {
    const uuid = typeof p.uuid === 'string' ? p.uuid : '';
    const server = typeof p.server === 'string' && p.server ? p.server : store.getSettings().sponsorBlockServer;
    return ok({ ok: await services.sponsorViewed(server, uuid) });
  },

  sponsorVote: async (p) => {
    const uuid = typeof p.uuid === 'string' ? p.uuid : '';
    if (!uuid) throw new Error('Missing uuid');
    const s = store.getSettings();
    const server = typeof p.server === 'string' && p.server ? p.server : s.sponsorBlockServer;
    const userId = typeof p.userId === 'string' && p.userId ? p.userId : s.sponsorBlockUserId;
    return ok({ ok: await services.sponsorVote(server, uuid, userId, Boolean(p.up)) });
  },

  sponsorStats: async (p) => {
    const s = store.getSettings();
    const server = typeof p.server === 'string' && p.server ? p.server : s.sponsorBlockServer;
    const userId = typeof p.userId === 'string' && p.userId ? p.userId : s.sponsorBlockUserId;
    return ok({ ...(await services.sponsorStats(server, userId)) });
  },

  dearrow: async (p) => {
    const videoId = typeof p.videoId === 'string' ? p.videoId : '';
    if (!videoId) return ok({});
    const branding = await services.dearrowBranding(videoId);
    return ok({ ...(branding || {}) });
  },

  ryd: async (p) => {
    const videoId = typeof p.videoId === 'string' ? p.videoId : '';
    if (!videoId) throw new Error('Missing videoId');
    return ok({ ...(await services.rydVotes(videoId)) });
  },

  // ─── Auth (TV Device Code) ───
  authStatus: () => ok(auth.authStatus()),

  authStart: async (p) => {
    const res = await auth.startLogin(
      typeof p.clientId === 'string' ? p.clientId : undefined,
      typeof p.clientSecret === 'string' ? p.clientSecret : undefined,
    );
    return ok({ ...res });
  },

  authPoll: async (p) => {
    const deviceCode = typeof p.deviceCode === 'string' ? p.deviceCode : '';
    const res = await auth.pollLogin(deviceCode);
    if (res.status === 'approved') clearStreamCache();
    return ok({ ...res });
  },

  authSwitch: (p) => {
    const idx = Number(p.index);
    const account = auth.switchAccount(Number.isInteger(idx) ? idx : -1);
    clearStreamCache();
    return ok({ ...(account ? { account } : {}) });
  },

  authSignOut: () => {
    auth.signOut();
    clearStreamCache();
    return ok({ ok: true });
  },

  // ─── Persistence / Store ───
  settingsGet: () => ok({ settings: store.getSettings() }),

  settingsUpdate: (p) => {
    const patch = p.patch && typeof p.patch === 'object' ? (p.patch as Partial<Settings>) : {};
    const prev = store.getSettings();
    const updated = store.updateSettings(patch);
    if (prev.streamBackend !== updated.streamBackend || prev.ipv4Only !== updated.ipv4Only || prev.proxy !== updated.proxy) {
      clearStreamCache();
    }
    return ok({ settings: updated });
  },

  subscriptionsList: () => ok({ subscriptions: store.getSubscriptions() }),

  subscribe: (p) => {
    const channelId = typeof p.channelId === 'string' ? p.channelId : '';
    if (!channelId) throw new Error('Missing channelId');
    const name = typeof p.name === 'string' ? p.name : channelId;
    const avatar = typeof p.avatar === 'string' ? p.avatar : undefined;
    const cur = store.isSubscribed(channelId);
    const want = typeof p.subscribed === 'boolean' ? p.subscribed : !cur;
    const subscriptions = want ? store.subscribe(channelId, name, avatar) : store.unsubscribe(channelId);
    return ok({ subscribed: want, subscriptions });
  },

  subscriptionsFeed: async (p) => {
    const filter = Array.isArray(p.channelFilter) ? (p.channelFilter as string[]) : undefined;
    if (p.refresh) {
      return ok(await refreshSubscriptionFeed(filter));
    }
    return ok({ ...cachedSubscriptionFeed(filter), failed: 0 });
  },

  historyList: (p) => {
    const query = typeof p.query === 'string' ? p.query : '';
    const limit = typeof p.limit === 'number' ? p.limit : 200;
    return ok({ entries: store.getHistory(query, limit) });
  },

  historyRemove: (p) => {
    store.removeHistory(typeof p.videoId === 'string' ? p.videoId : undefined, Boolean(p.clearAll));
    return ok({ ok: true });
  },

  playlistsList: () => ok({ playlists: store.getPlaylists() }),

  playlistAction: (p) => {
    const action = typeof p.action === 'string' ? p.action : '';
    const id = typeof p.id === 'string' ? p.id : '';
    const name = typeof p.name === 'string' ? p.name : '';
    const video = p.video && typeof p.video === 'object' ? (p.video as VideoItem) : undefined;
    const videoId = typeof p.videoId === 'string' ? p.videoId : '';
    let active;
    if (action === 'create') active = store.createPlaylist(name || 'Playlist');
    else if (action === 'rename' && id) active = store.renamePlaylist(id, name);
    else if (action === 'delete' && id) store.deletePlaylist(id);
    else if (action === 'add' && id && video) active = store.addToPlaylist(id, video);
    else if (action === 'remove' && id && videoId) active = store.removeFromPlaylist(id, videoId);
    else if (action === 'toggle' && id && video) active = store.toggleInPlaylist(id, video);
    return ok({ playlists: store.getPlaylists(), ...(active ? { active } : {}) });
  },

  blockedToggle: (p) => {
    const channelId = typeof p.channelId === 'string' ? p.channelId : '';
    if (!channelId) throw new Error('Missing channelId');
    const name = typeof p.name === 'string' ? p.name : undefined;
    const force = typeof p.blocked === 'boolean' ? p.blocked : undefined;
    return ok({ blockedChannels: store.toggleBlockedChannel(channelId, name, force) });
  },

  searchHistory: (p) => {
    const action = typeof p.action === 'string' ? p.action : 'list';
    const query = typeof p.query === 'string' ? p.query : '';
    const limit = typeof p.limit === 'number' ? p.limit : 20;
    if (action === 'add') return ok({ queries: store.addSearchQuery(query) });
    if (action === 'remove') return ok({ queries: store.removeSearchQuery(query) });
    if (action === 'clear') return ok({ queries: store.clearSearchHistory() });
    return ok({ queries: store.getSearchHistory(query, limit) });
  },

  exportData: () => ok({ backup: exportBackup(store) }),

  importData: (p) => {
    const content = typeof p.content === 'string' ? p.content : '';
    const format = typeof p.format === 'string' ? p.format : 'auto';
    return ok({ ...importBackupText(content, store, format) });
  },

  // ─── LAN Cast ───
  lanCastStart: async (p) => {
    const addr = typeof p.address === 'string' && p.address ? p.address : undefined;
    const res = await lanCast.start(addr);
    keepAlive.setActive(true, 'lan-cast');
    return ok(res);
  },

  lanCastStop: async () => {
    await lanCast.stop();
    keepAlive.setActive(false, 'lan-cast');
    return ok({ active: false });
  },

  lanCastStatus: () => ok(lanCast.status()),

  // ─── Updates (U01-webOS) ───
  updateCheck: async (p) => {
    const res = await checkForUpdate({
      currentVersion: typeof p.currentVersion === 'string' && p.currentVersion ? p.currentVersion : SERVICE_VERSION,
      repo: typeof p.repo === 'string' ? p.repo : undefined,
      includePrerelease: Boolean(p.includePrerelease),
      force: Boolean(p.force),
    });
    return ok({ ...res });
  },
};

interface LunaMessage {
  payload?: Record<string, unknown>;
  respond: (res: Record<string, unknown>) => void;
  isSubscription?: boolean;
  uniqueToken?: string;
}

function tryLoadWebOsService(): unknown | null {
  try {
    // eslint-disable-next-line @typescript-eslint/no-var-requires
    const ServiceCtor = require('webos-service');
    return new ServiceCtor(SERVICE_ID);
  } catch {
    return null;
  }
}

function startLunaMode(service: {
  register: (
    name: string,
    cb: (msg: LunaMessage) => void,
    cancelCb?: (msg: LunaMessage) => void,
  ) => void;
  activityManager?: {
    create?: (options: Record<string, unknown>, cb?: (activity: unknown) => void) => unknown;
    complete?: (activity: unknown, cb?: () => void) => void;
  };
  call?: (uri: string, payload: Record<string, unknown>, cb?: (msg: { payload?: Record<string, unknown> }) => void) => { cancel?: () => void } | undefined;
}): void {
  isWebOsMode = true;
  keepAlive.attach(service, 'webos');

  const subscribers = new Map<string, LunaMessage>();
  lanCast.onVideo((event: CastVideoEvent) => {
    const payload = ok({ ...lanCast.status(), lastVideo: event });
    subscribers.forEach((msg) => {
      try {
        msg.respond(payload);
      } catch {
        // ignore dropped subscriber
      }
    });
  });

  const names = Object.keys(handlers);
  for (let i = 0; i < names.length; i++) {
    const name = names[i];
    if (name === 'lanCastStatus') {
      service.register(
        name,
        (msg) => {
          if (msg.isSubscription && msg.uniqueToken) {
            subscribers.set(msg.uniqueToken, msg);
          }
          msg.respond(ok(lanCast.status()));
        },
        (msg) => {
          if (msg.uniqueToken) subscribers.delete(msg.uniqueToken);
        },
      );
      continue;
    }
    const fn = handlers[name];
    service.register(name, (msg) => {
      Promise.resolve()
        .then(() => fn(msg.payload || {}))
        .then((res) => msg.respond(res))
        .catch((err) => msg.respond(fail(err)));
    });
  }
}

function startDevHttpBridge(port: number): Promise<http.Server> {
  return new Promise((resolve, reject) => {
    const server = http.createServer((req, res) => {
      const origin = req.headers.origin;
      res.setHeader('Vary', 'Origin');
      if (origin && isAllowedOrigin(origin)) {
        res.setHeader('Access-Control-Allow-Origin', origin);
      }
      res.setHeader('Access-Control-Allow-Methods', 'GET, POST, OPTIONS');
      res.setHeader('Access-Control-Allow-Headers', 'Content-Type');
      res.setHeader('Cache-Control', 'no-store');
      if (req.method === 'OPTIONS') {
        res.writeHead(204);
        res.end();
        return;
      }

      const methodPath = ((req.url || '/').split('?')[0] || '/').replace(/^\/+/, '');
      if (req.method === 'GET' && (methodPath === 'health' || methodPath === 'ping')) {
        const body = JSON.stringify(ok(getPingPayload()));
        res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
        res.end(body);
        return;
      }

      const handler = handlers[methodPath];
      if (!handler) {
        const body = JSON.stringify(fail(`Unknown method: ${methodPath}`, 404));
        res.writeHead(404, { 'Content-Type': 'application/json; charset=utf-8' });
        res.end(body);
        return;
      }

      const chunks: Buffer[] = [];
      let total = 0;
      req.on('data', (c: Buffer) => {
        total += c.length;
        if (total <= 16 * 1024 * 1024) chunks.push(c);
      });
      req.on('end', () => {
        let payload: Record<string, unknown> = {};
        if (chunks.length > 0) {
          try {
            const raw = Buffer.concat(chunks).toString('utf8').trim();
            if (raw) payload = JSON.parse(raw) as Record<string, unknown>;
          } catch (e) {
            res.writeHead(400, { 'Content-Type': 'application/json; charset=utf-8' });
            res.end(JSON.stringify(fail(e, 400)));
            return;
          }
        }
        Promise.resolve()
          .then(() => handler(payload))
          .then((result) => {
            res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
            res.end(JSON.stringify(result));
          })
          .catch((err) => {
            res.writeHead(500, { 'Content-Type': 'application/json; charset=utf-8' });
            res.end(JSON.stringify(fail(err)));
          });
      });
    });
    server.on('error', reject);
    server.listen(port, '127.0.0.1', () => resolve(server));
  });
}

async function main(): Promise<void> {
  await streamProxy.start();

  const devFlag = process.argv.indexOf('--dev') >= 0;
  const portArg = process.argv.find((a) => a.startsWith('--port='));
  const port = portArg ? Number(portArg.slice(7)) : 17890;

  const webosSvc = devFlag ? null : tryLoadWebOsService();
  if (webosSvc) {
    startLunaMode(webosSvc as Parameters<typeof startLunaMode>[0]);
  } else {
    keepAlive.attach(null, 'dev');
    const srv = await startDevHttpBridge(Number.isFinite(port) ? port : 17890);
    const addr = srv.address();
    const actualPort = addr && typeof addr === 'object' ? addr.port : port;
    process.stdout.write(
      `[mytube-service] dev bridge listening on http://127.0.0.1:${actualPort} | proxy: ${streamProxy.baseUrl()}\n`,
    );
  }

  const shutdown = () => {
    store.flush();
    lanCast.stop().catch(() => {});
    streamProxy.stop().catch(() => {});
    process.exit(0);
  };
  process.on('SIGTERM', shutdown);
  process.on('SIGINT', shutdown);
  process.on('beforeExit', () => store.flush());
}

main().catch((err) => {
  process.stderr.write(`[mytube-service] fatal: ${err instanceof Error ? err.stack || err.message : String(err)}\n`);
  process.exit(1);
});
