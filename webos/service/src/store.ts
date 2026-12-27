import crypto from 'crypto';
import fs from 'fs';
import os from 'os';
import path from 'path';
import {
  BackupPayload,
  HistoryEntry,
  LocalPlaylist,
  Settings,
  SponsorActionMode,
  Subscription,
  VideoItem,
} from './types';

const MAX_HISTORY_ENTRIES = 1000;
const MAX_SEARCH_HISTORY = 100;
const MAX_FEED_CHANNELS = 200;
const MAX_FEED_VIDEOS_PER_CHANNEL = 50;

export const DEFAULT_SPONSOR_CATEGORIES: Record<string, SponsorActionMode> = {
  sponsor: 'skip',
  selfpromo: 'skip',
  interaction: 'show',
  intro: 'skip',
  outro: 'show',
  preview: 'show',
  hook: 'show',
  music_offtopic: 'skip',
  filler: 'off',
  poi_highlight: 'show',
  exclusive_access: 'off',
};

export function randomId(bytes = 18): string {
  return crypto.randomBytes(bytes).toString('hex');
}

export function newSbUserId(): string {
  const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789';
  const buf = crypto.randomBytes(36);
  let out = '';
  for (let i = 0; i < 36; i++) {
    out += chars[buf[i] % chars.length];
  }
  return out;
}

export function defaultSettings(): Settings {
  return {
    language: 'vi',
    region: 'VN',
    accentColor: '#FF0033',
    oledBlack: true,
    lowRamMode: false,
    ambientGlow: true,
    proxy: '',
    ipv4Only: false,
    streamBackend: 'auto',
    codecPref: 'auto',
    maxQuality: 2160,
    enhancedBitrate: false,
    originalAudio: true,
    originalVideoTitles: false,
    historyEnabled: true,
    reportWatchHistory: true,
    feedSource: 'innertube',
    feedIncludeShorts: false,
    feedIncludeLive: true,
    hideShorts: false,
    hideUpcoming: false,
    hideLive: false,
    dearrowEnabled: false,
    rydEnabled: true,
    sponsorBlockEnabled: true,
    sponsorBlockServer: 'https://sponsor.ajay.app',
    sponsorBlockUserId: newSbUserId(),
    sponsorCategories: { ...DEFAULT_SPONSOR_CATEGORIES },
    blockedChannels: [],
    blockedKeywords: [],
    oauthClientId: '',
    oauthClientSecret: '',
    updateRepo: 'Ducnguyen141224/MyTube',
    sleepTimerMins: 0,
    autoplay: true,
    captionsAutoEnable: false,
    captionsLang: 'vi',
    captionsScale: 1,
    captionsBgOpacity: 0.75,
  };
}

interface FeedCacheEntry {
  updatedAt: number;
  videos: VideoItem[];
}

interface AuthStored {
  accessToken: string;
  refreshToken: string;
  expiresAt: number;
  account?: { name: string; handle?: string; avatar?: string };
  historyKey?: string;
}

interface PersistedState {
  version: number;
  settings: Settings;
  subscriptions: Subscription[];
  history: HistoryEntry[];
  playlists: LocalPlaylist[];
  searchHistory: string[];
  feedCache: Record<string, FeedCacheEntry>;
  auth: AuthStored | null;
  authAccounts: AuthStored[];
  avatarCache: Record<string, string>;
}

function defaultPlaylists(): LocalPlaylist[] {
  const now = Math.floor(Date.now() / 1000);
  return [
    { id: 'watch_later', name: 'Watch Later', system: 'watch_later', createdAt: now, videos: [] },
    { id: 'favorites', name: 'Favorites', system: 'favorites', createdAt: now, videos: [] },
    { id: 'liked', name: 'Liked', system: 'liked', createdAt: now, videos: [] },
  ];
}

function defaultState(): PersistedState {
  return {
    version: 1,
    settings: defaultSettings(),
    subscriptions: [],
    history: [],
    playlists: defaultPlaylists(),
    searchHistory: [],
    feedCache: {},
    auth: null,
    authAccounts: [],
    avatarCache: {},
  };
}

export function resolveDataDir(): string {
  if (process.env.MYTUBE_DATA_DIR && process.env.MYTUBE_DATA_DIR.trim()) {
    return process.env.MYTUBE_DATA_DIR.trim();
  }
  const home = os.homedir();
  if (home && home !== '/' && home.length > 0) {
    return path.join(home, '.local', 'share', 'com.mytube.tv');
  }
  return path.join(os.tmpdir(), 'com.mytube.tv');
}

function sleepSync(ms: number): void {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    // short retry backoff without async/Atomics requirement (Node 12 compatible)
  }
}

export interface AtomicWriteOps {
  renameSync?: (oldPath: string, newPath: string) => void;
  fsyncSync?: (fd: number) => void;
}

/**
 * W16: Safe atomic JSON persistence.
 * - Writes unique temp file -> fsync -> atomic rename (mode 0600 on POSIX;
 *   NOTE: Windows NTFS ACLs are not equivalent to POSIX 0600 permissions).
 * - NEVER unlinks the existing destination file before rename succeeds!
 * - On transient Windows EPERM/EBUSY/EACCES, retries rename leaving old data intact.
 */
export function atomicWriteJsonWithOps(
  filePath: string,
  data: unknown,
  ops: AtomicWriteOps = {},
): void {
  const dir = path.dirname(filePath);
  fs.mkdirSync(dir, { recursive: true });
  const tmpPath = `${filePath}.${process.pid}.${Date.now()}.${randomId(4)}.tmp`;
  const payload = Buffer.from(JSON.stringify(data), 'utf8');
  const rename = ops.renameSync || fs.renameSync;
  const fsync = ops.fsyncSync || fs.fsyncSync;

  let fd: number | null = null;
  try {
    fd = fs.openSync(tmpPath, 'w', 0o600);
    let offset = 0;
    while (offset < payload.length) {
      offset += fs.writeSync(fd, payload, offset, payload.length - offset);
    }
    try {
      fsync(fd);
    } catch {
      // Some virtual filesystems reject fsync on regular files
    }
    fs.closeSync(fd);
    fd = null;

    let lastErr: unknown;
    for (let attempt = 0; attempt < 3; attempt++) {
      try {
        rename(tmpPath, filePath);
        try {
          fs.chmodSync(filePath, 0o600);
        } catch {
          // Best-effort on POSIX; Windows uses NTFS ACLs
        }
        return;
      } catch (err) {
        lastErr = err;
        const code = err && typeof err === 'object' ? String((err as { code?: unknown }).code || '') : '';
        if (code !== 'EPERM' && code !== 'EBUSY' && code !== 'EACCES') break;
        if (attempt < 2) sleepSync(20 * (attempt + 1));
      }
    }
    throw lastErr;
  } catch (err) {
    if (fd !== null) {
      try {
        fs.closeSync(fd);
      } catch {
        // ignore
      }
    }
    try {
      if (fs.existsSync(tmpPath)) fs.unlinkSync(tmpPath);
    } catch {
      // ignore temp cleanup failure; original filePath stays untouched
    }
    throw err;
  }
}

function atomicWriteJson(filePath: string, data: unknown): void {
  atomicWriteJsonWithOps(filePath, data);
}

/**
 * W19: Redacts OAuth tokens, refresh tokens, client secrets, and device codes from logs/errors.
 */
export function redactSecrets(input: string): string {
  if (!input) return input;
  return input
    .replace(/(Bearer\s+)[A-Za-z0-9._~+/=-]+/gi, '$1[REDACTED]')
    .replace(/("(?:access_?token|refresh_?token|oauthClientSecret|client_?secret|device_?code)"\s*:\s*")[^"]*"/gi, '$1[REDACTED]"')
    .replace(/((?:access_?token|refresh_?token|client_?secret|device_?code)=)[^&\s]+/gi, '$1[REDACTED]');
}

export class Store {
  private filePath: string;
  private state: PersistedState;
  private incognitoFlag = false;
  private saveTimer: NodeJS.Timeout | null = null;
  private dirty = false;

  constructor(customDir?: string) {
    const dir = customDir || resolveDataDir();
    this.filePath = path.join(dir, 'state.json');
    this.state = this.load();
  }

  reconfigure(customDir: string): void {
    this.flush();
    this.filePath = path.join(customDir, 'state.json');
    this.state = this.load();
  }

  private load(): PersistedState {
    try {
      if (!fs.existsSync(this.filePath)) return defaultState();
      const raw = fs.readFileSync(this.filePath, 'utf8');
      const parsed = JSON.parse(raw) as Partial<PersistedState>;
      const base = defaultState();
      const mergedSettings: Settings = {
        ...base.settings,
        ...(parsed.settings || {}),
        sponsorCategories: {
          ...DEFAULT_SPONSOR_CATEGORIES,
          ...((parsed.settings && parsed.settings.sponsorCategories) || {}),
        },
        blockedChannels: Array.isArray(parsed.settings && parsed.settings.blockedChannels)
          ? parsed.settings!.blockedChannels
          : [],
        blockedKeywords: Array.isArray(parsed.settings && parsed.settings.blockedKeywords)
          ? parsed.settings!.blockedKeywords
          : [],
      };
      const playlists = Array.isArray(parsed.playlists) && parsed.playlists.length > 0
        ? parsed.playlists
        : base.playlists;
      for (const sys of base.playlists) {
        if (!playlists.some((p) => p.id === sys.id)) {
          playlists.unshift(sys);
        }
      }
      return {
        version: 1,
        settings: mergedSettings,
        subscriptions: Array.isArray(parsed.subscriptions) ? parsed.subscriptions : [],
        history: Array.isArray(parsed.history) ? parsed.history.slice(0, MAX_HISTORY_ENTRIES) : [],
        playlists,
        searchHistory: Array.isArray(parsed.searchHistory) ? parsed.searchHistory.slice(0, MAX_SEARCH_HISTORY) : [],
        feedCache: parsed.feedCache && typeof parsed.feedCache === 'object' ? parsed.feedCache : {},
        auth: parsed.auth || null,
        authAccounts: Array.isArray(parsed.authAccounts) ? parsed.authAccounts : [],
        avatarCache: parsed.avatarCache && typeof parsed.avatarCache === 'object' ? parsed.avatarCache : {},
      };
    } catch {
      // Preserve corrupt state file for manual inspection rather than silently clobbering it
      try {
        if (fs.existsSync(this.filePath)) {
          const backupPath = `${this.filePath}.corrupt.${Date.now()}`;
          fs.copyFileSync(this.filePath, backupPath);
        }
      } catch {
        // ignore copy error
      }
      return defaultState();
    }
  }

  private scheduleSave(): void {
    this.dirty = true;
    if (this.saveTimer) return;
    this.saveTimer = setTimeout(() => {
      this.saveTimer = null;
      this.flush();
    }, 150);
    if (this.saveTimer.unref) this.saveTimer.unref();
  }

  flush(): void {
    if (this.saveTimer) {
      clearTimeout(this.saveTimer);
      this.saveTimer = null;
    }
    if (!this.dirty) return;
    try {
      atomicWriteJson(this.filePath, this.state);
      this.dirty = false;
    } catch {
      // Keep dirty flag; retry on next mutation
    }
  }

  isIncognito(): boolean {
    return this.incognitoFlag;
  }

  setIncognito(active: boolean): boolean {
    this.incognitoFlag = Boolean(active);
    return this.incognitoFlag;
  }

  getSettings(): Settings {
    return {
      ...this.state.settings,
      sponsorCategories: { ...this.state.settings.sponsorCategories },
      blockedChannels: this.state.settings.blockedChannels.slice(),
      blockedKeywords: this.state.settings.blockedKeywords.slice(),
    };
  }

  updateSettings(patch: Partial<Settings>): Settings {
    const cur = this.state.settings;
    const next: Settings = {
      ...cur,
      ...patch,
      sponsorCategories: patch.sponsorCategories
        ? { ...cur.sponsorCategories, ...patch.sponsorCategories }
        : { ...cur.sponsorCategories },
      blockedChannels: Array.isArray(patch.blockedChannels)
        ? patch.blockedChannels.filter((c) => c && typeof c.id === 'string' && c.id.length > 0)
        : cur.blockedChannels.slice(),
      blockedKeywords: Array.isArray(patch.blockedKeywords)
        ? patch.blockedKeywords.filter((k) => typeof k === 'string' && k.trim().length > 0).map((k) => k.trim())
        : cur.blockedKeywords.slice(),
    };
    this.state.settings = next;
    this.scheduleSave();
    return this.getSettings();
  }

  // Subscriptions
  getSubscriptions(): Subscription[] {
    return this.state.subscriptions.slice();
  }

  subscribe(channelId: string, name: string, avatar?: string): Subscription[] {
    if (!channelId) return this.getSubscriptions();
    const existing = this.state.subscriptions.find((s) => s.channelId === channelId);
    if (existing) {
      if (name) existing.name = name;
      if (avatar) existing.avatar = avatar;
    } else {
      this.state.subscriptions.push({
        channelId,
        name: name || channelId,
        avatar,
        addedAt: Math.floor(Date.now() / 1000),
      });
    }
    this.scheduleSave();
    return this.getSubscriptions();
  }

  unsubscribe(channelId: string): Subscription[] {
    this.state.subscriptions = this.state.subscriptions.filter((s) => s.channelId !== channelId);
    delete this.state.feedCache[channelId];
    this.scheduleSave();
    return this.getSubscriptions();
  }

  isSubscribed(channelId: string): boolean {
    return this.state.subscriptions.some((s) => s.channelId === channelId);
  }

  // Feed cache (bounded)
  getFeedCache(channelId: string): FeedCacheEntry | undefined {
    return this.state.feedCache[channelId];
  }

  setFeedCache(channelId: string, videos: VideoItem[]): void {
    const keys = Object.keys(this.state.feedCache);
    if (!this.state.feedCache[channelId] && keys.length >= MAX_FEED_CHANNELS) {
      let oldestKey = keys[0];
      let oldestTs = this.state.feedCache[oldestKey].updatedAt;
      for (let i = 1; i < keys.length; i++) {
        const k = keys[i];
        if (this.state.feedCache[k].updatedAt < oldestTs) {
          oldestTs = this.state.feedCache[k].updatedAt;
          oldestKey = k;
        }
      }
      delete this.state.feedCache[oldestKey];
    }
    this.state.feedCache[channelId] = {
      updatedAt: Math.floor(Date.now() / 1000),
      videos: videos.slice(0, MAX_FEED_VIDEOS_PER_CHANNEL),
    };
    this.scheduleSave();
  }

  // History
  getHistory(query = '', limit = 200): HistoryEntry[] {
    const q = query.trim().toLowerCase();
    const out: HistoryEntry[] = [];
    for (let i = 0; i < this.state.history.length && out.length < limit; i++) {
      const entry = this.state.history[i];
      if (!q || entry.video.title.toLowerCase().includes(q) || entry.video.channelName.toLowerCase().includes(q)) {
        out.push(entry);
      }
    }
    return out;
  }

  recordHistory(video: VideoItem, progress = 0, duration = 0, watchedAt?: number): boolean {
    if (this.incognitoFlag || !this.state.settings.historyEnabled) return false;
    return this.importHistoryEntry(video, watchedAt || Math.floor(Date.now() / 1000), progress, duration);
  }

  importHistoryEntry(video: VideoItem, watchedAt?: number, progress = 0, duration = 0): boolean {
    if (!video || !video.id) return false;
    const ts = watchedAt && Number.isFinite(watchedAt) ? watchedAt : Math.floor(Date.now() / 1000);
    const idx = this.state.history.findIndex((h) => h.video.id === video.id);
    const entry: HistoryEntry = {
      video: { ...video },
      watchedAt: ts,
      progress: Number.isFinite(progress) && progress >= 0 ? progress : 0,
      duration: Number.isFinite(duration) && duration >= 0 ? duration : (video.durationSecs || 0),
    };
    if (idx >= 0) {
      const prev = this.state.history[idx];
      if (progress <= 0 && prev.progress > 0 && watchedAt === undefined) {
        entry.progress = prev.progress;
      }
      if (!entry.video.title && prev.video.title) entry.video.title = prev.video.title;
      if (!entry.video.channelName && prev.video.channelName) entry.video.channelName = prev.video.channelName;
      if (!entry.video.thumbnail && prev.video.thumbnail) entry.video.thumbnail = prev.video.thumbnail;
      this.state.history.splice(idx, 1);
    }
    this.state.history.unshift(entry);
    this.state.history.sort((a, b) => b.watchedAt - a.watchedAt);
    if (this.state.history.length > MAX_HISTORY_ENTRIES) {
      this.state.history.length = MAX_HISTORY_ENTRIES;
    }
    this.scheduleSave();
    return true;
  }

  removeHistory(videoId?: string, clearAll = false): void {
    if (clearAll) {
      this.state.history = [];
    } else if (videoId) {
      this.state.history = this.state.history.filter((h) => h.video.id !== videoId);
    }
    this.scheduleSave();
  }

  // Search history
  getSearchHistory(prefix = '', limit = 20): string[] {
    const p = prefix.trim().toLowerCase();
    const out: string[] = [];
    for (let i = 0; i < this.state.searchHistory.length && out.length < limit; i++) {
      const q = this.state.searchHistory[i];
      if (!p || q.toLowerCase().includes(p)) out.push(q);
    }
    return out;
  }

  addSearchQuery(query: string): string[] {
    const q = query.trim();
    if (!q || this.incognitoFlag || !this.state.settings.historyEnabled) {
      return this.getSearchHistory();
    }
    this.state.searchHistory = this.state.searchHistory.filter((x) => x.toLowerCase() !== q.toLowerCase());
    this.state.searchHistory.unshift(q);
    if (this.state.searchHistory.length > MAX_SEARCH_HISTORY) {
      this.state.searchHistory.length = MAX_SEARCH_HISTORY;
    }
    this.scheduleSave();
    return this.getSearchHistory();
  }

  removeSearchQuery(query: string): string[] {
    this.state.searchHistory = this.state.searchHistory.filter((x) => x !== query);
    this.scheduleSave();
    return this.getSearchHistory();
  }

  clearSearchHistory(): string[] {
    this.state.searchHistory = [];
    this.scheduleSave();
    return [];
  }

  // Local playlists
  getPlaylists(): LocalPlaylist[] {
    return this.state.playlists.map((p) => ({ ...p, videos: p.videos.slice() }));
  }

  createPlaylist(name: string): LocalPlaylist {
    const clean = (name || 'Playlist').trim().slice(0, 120) || 'Playlist';
    const pl: LocalPlaylist = {
      id: `pl_${randomId(8)}`,
      name: clean,
      createdAt: Math.floor(Date.now() / 1000),
      videos: [],
    };
    this.state.playlists.push(pl);
    this.scheduleSave();
    return { ...pl, videos: [] };
  }

  renamePlaylist(id: string, name: string): LocalPlaylist | undefined {
    const pl = this.state.playlists.find((p) => p.id === id);
    if (!pl || pl.system) return undefined;
    pl.name = (name || pl.name).trim().slice(0, 120) || pl.name;
    this.scheduleSave();
    return { ...pl, videos: pl.videos.slice() };
  }

  deletePlaylist(id: string): boolean {
    const pl = this.state.playlists.find((p) => p.id === id);
    if (!pl || pl.system) return false;
    this.state.playlists = this.state.playlists.filter((p) => p.id !== id);
    this.scheduleSave();
    return true;
  }

  addToPlaylist(id: string, video: VideoItem): LocalPlaylist | undefined {
    const pl = this.state.playlists.find((p) => p.id === id);
    if (!pl || !video || !video.id) return undefined;
    if (!pl.videos.some((v) => v.id === video.id)) {
      pl.videos.unshift({ ...video });
      if (pl.videos.length > 500) pl.videos.length = 500;
      this.scheduleSave();
    }
    return { ...pl, videos: pl.videos.slice() };
  }

  removeFromPlaylist(id: string, videoId: string): LocalPlaylist | undefined {
    const pl = this.state.playlists.find((p) => p.id === id);
    if (!pl) return undefined;
    pl.videos = pl.videos.filter((v) => v.id !== videoId);
    this.scheduleSave();
    return { ...pl, videos: pl.videos.slice() };
  }

  toggleInPlaylist(id: string, video: VideoItem): LocalPlaylist | undefined {
    const pl = this.state.playlists.find((p) => p.id === id);
    if (!pl || !video || !video.id) return undefined;
    if (pl.videos.some((v) => v.id === video.id)) {
      return this.removeFromPlaylist(id, video.id);
    }
    return this.addToPlaylist(id, video);
  }

  // Blocked channels
  toggleBlockedChannel(channelId: string, name?: string, force?: boolean): Array<{ id: string; name: string }> {
    const cur = this.state.settings.blockedChannels;
    const exists = cur.some((c) => c.id === channelId);
    const shouldBlock = force !== undefined ? force : !exists;
    if (shouldBlock && !exists) {
      cur.push({ id: channelId, name: name || channelId });
      this.scheduleSave();
    } else if (!shouldBlock && exists) {
      this.state.settings.blockedChannels = cur.filter((c) => c.id !== channelId);
      this.scheduleSave();
    }
    return this.state.settings.blockedChannels.slice();
  }

  // Auth storage
  getAuth(): AuthStored | null {
    return this.state.auth ? { ...this.state.auth } : null;
  }

  setAuth(auth: AuthStored | null): void {
    this.state.auth = auth;
    this.scheduleSave();
  }

  getAuthAccounts(): AuthStored[] {
    return this.state.authAccounts.map((a) => ({ ...a }));
  }

  setAuthAccounts(accounts: AuthStored[]): void {
    this.state.authAccounts = accounts;
    this.scheduleSave();
  }

  // Avatar cache (bounded to 500 entries)
  getCachedAvatar(key: string): string | undefined {
    return this.state.avatarCache[key];
  }

  setCachedAvatar(key: string, url: string): void {
    const keys = Object.keys(this.state.avatarCache);
    if (keys.length >= 500 && !this.state.avatarCache[key]) {
      delete this.state.avatarCache[keys[0]];
    }
    this.state.avatarCache[key] = url;
    this.scheduleSave();
  }

  // Export backup (W19: redact OAuth client secret; auth tokens are never included)
  exportBackup(): BackupPayload {
    const safeSettings = this.getSettings();
    safeSettings.oauthClientSecret = '';
    return {
      mytube: '1.0',
      exportedAt: Math.floor(Date.now() / 1000),
      settings: safeSettings,
      subscriptions: this.getSubscriptions(),
      history: this.getHistory('', MAX_HISTORY_ENTRIES),
      playlists: this.getPlaylists(),
      searchHistory: this.getSearchHistory('', MAX_SEARCH_HISTORY),
    };
  }
}

export const store = new Store();
