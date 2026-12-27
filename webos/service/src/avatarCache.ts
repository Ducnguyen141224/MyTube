/**
 * Bounded LRU Channel Avatar Cache (500 entries, 10-min miss cache, concurrency 4).
 * Mirrors Stream-Tube-Desktop `src/api/auth.rs:435-512` (MIT) and persists cleanly in `store`.
 */
import * as innertube from './innertube';
import { LruCache } from './lru';
import { store } from './store';
import { FeedItem, VideoItem } from './types';

const MAX_CACHE_ENTRIES = 500;
const MISS_TTL_MS = 10 * 60 * 1000;
const MAX_CONCURRENCY = 4;
const MAX_LOOKUPS_PER_BATCH = 16;

function nameKey(name: string): string {
  return `name:${name.trim().toLowerCase()}`;
}

class ChannelAvatarCache {
  private readonly mem = new LruCache<string, string>(MAX_CACHE_ENTRIES);
  private readonly nameToChannel = new LruCache<string, { id?: string; avatar?: string }>(MAX_CACHE_ENTRIES);
  private readonly misses = new LruCache<string, number>(MAX_CACHE_ENTRIES);
  private readonly inflight = new Map<string, Promise<string | undefined>>();

  private isMissed(key: string): boolean {
    const ts = this.misses.get(key);
    if (ts === undefined) return false;
    if (Date.now() - ts < MISS_TTL_MS) return true;
    this.misses.delete(key);
    return false;
  }

  private rememberId(channelId: string, avatar: string): void {
    if (!channelId || !avatar) return;
    this.mem.set(channelId, avatar);
    this.misses.delete(`id:${channelId}`);
    store.setCachedAvatar(`id:${channelId}`, avatar);
  }

  getCached(channelId?: string, channelName?: string): { id?: string; avatar?: string } {
    if (channelId) {
      const m = this.mem.get(channelId);
      if (m) return { id: channelId, avatar: m };
      const persisted = store.getCachedAvatar(`id:${channelId}`);
      if (persisted) {
        this.mem.set(channelId, persisted);
        return { id: channelId, avatar: persisted };
      }
    }
    if (channelName) {
      const nk = nameKey(channelName);
      const cached = this.nameToChannel.get(nk);
      if (cached && cached.avatar) return cached;
      const persisted = store.getCachedAvatar(nk);
      if (persisted) {
        const sep = persisted.indexOf('|');
        const id = sep >= 0 ? persisted.slice(0, sep) : undefined;
        const avatar = sep >= 0 ? persisted.slice(sep + 1) : persisted;
        if (avatar) {
          this.nameToChannel.set(nk, { id, avatar });
          return { id, avatar };
        }
      }
    }
    return {};
  }

  seedFromSubscriptions(): void {
    const subs = store.getSubscriptions();
    for (let i = 0; i < subs.length; i++) {
      const s = subs[i];
      if (s.channelId && s.avatar) {
        this.mem.set(s.channelId, s.avatar);
        if (s.name) {
          this.nameToChannel.set(nameKey(s.name), { id: s.channelId, avatar: s.avatar });
        }
      }
    }
  }

  seedFromItems(items: Array<FeedItem | VideoItem>): void {
    for (let i = 0; i < items.length; i++) {
      const it = items[i] as unknown as Record<string, unknown>;
      if (!it) continue;
      if (it.kind === 'channel') {
        const id = typeof it.id === 'string' ? it.id : '';
        const av = typeof it.avatar === 'string' ? it.avatar : '';
        const nm = typeof it.name === 'string' ? it.name : '';
        if (id && av) {
          this.rememberId(id, av);
          if (nm) {
            this.nameToChannel.set(nameKey(nm), { id, avatar: av });
            store.setCachedAvatar(nameKey(nm), `${id}|${av}`);
          }
        }
      } else {
        const id = typeof it.channelId === 'string' ? it.channelId : '';
        const av = typeof it.channelAvatar === 'string' ? it.channelAvatar : '';
        const nm = typeof it.channelName === 'string' ? it.channelName : '';
        if (id && av) {
          this.rememberId(id, av);
          if (nm) {
            this.nameToChannel.set(nameKey(nm), { id, avatar: av });
            store.setCachedAvatar(nameKey(nm), `${id}|${av}`);
          }
        }
      }
    }
  }

  private async lookupById(channelId: string): Promise<string | undefined> {
    const hit = this.getCached(channelId);
    if (hit.avatar) return hit.avatar;
    const missKey = `id:${channelId}`;
    if (this.isMissed(missKey)) return undefined;
    const pending = this.inflight.get(missKey);
    if (pending) return pending;
    if (this.inflight.size >= MAX_CONCURRENCY) return undefined;

    const p = innertube
      .channelAvatar(channelId)
      .then((av) => {
        if (av) {
          this.rememberId(channelId, av);
        } else {
          this.misses.set(missKey, Date.now());
        }
        return av;
      })
      .catch(() => {
        this.misses.set(missKey, Date.now());
        return undefined;
      })
      .finally(() => {
        this.inflight.delete(missKey);
      });
    this.inflight.set(missKey, p);
    return p;
  }

  private async lookupByName(name: string): Promise<{ id?: string; avatar?: string }> {
    const nk = nameKey(name);
    const hit = this.getCached(undefined, name);
    if (hit.avatar) return hit;
    if (this.isMissed(nk)) return {};
    const pending = this.inflight.get(nk);
    if (pending) {
      const av = await pending;
      return av ? this.getCached(undefined, name) : {};
    }

    if (this.inflight.size >= MAX_CONCURRENCY) return {};
    const p = innertube
      .channelByName(name)
      .then((res) => {
        if (res && res.avatar) {
          this.rememberId(res.id, res.avatar);
          this.nameToChannel.set(nk, { id: res.id, avatar: res.avatar });
          store.setCachedAvatar(nk, `${res.id}|${res.avatar}`);
          return res.avatar;
        }
        this.misses.set(nk, Date.now());
        return undefined;
      })
      .catch(() => {
        this.misses.set(nk, Date.now());
        return undefined;
      })
      .finally(() => {
        this.inflight.delete(nk);
      });
    this.inflight.set(nk, p);
    const av = await p;
    return av ? this.getCached(undefined, name) : {};
  }

  async fillVideoItems(
    videos: VideoItem[],
    opts: { maxLookups?: number; waitMs?: number; lookupByIdFn?: (id: string) => Promise<string | undefined> } = {},
  ): Promise<VideoItem[]> {
    if (videos.length === 0) return videos;
    this.seedFromSubscriptions();
    this.seedFromItems(videos);

    const maxLookups = opts.maxLookups !== undefined ? opts.maxLookups : MAX_LOOKUPS_PER_BATCH;
    const byIdQueue: string[] = [];
    const byNameQueue: string[] = [];
    const seenIds = new Set<string>();
    const seenNames = new Set<string>();

    for (let i = 0; i < videos.length; i++) {
      const v = videos[i];
      if (v.channelAvatar) continue;
      const hit = this.getCached(v.channelId, v.channelName);
      if (hit.avatar) continue;
      if (v.channelId) {
        if (!seenIds.has(v.channelId) && !this.isMissed(`id:${v.channelId}`)) {
          seenIds.add(v.channelId);
          if (byIdQueue.length + byNameQueue.length < maxLookups) byIdQueue.push(v.channelId);
        }
      } else if (v.channelName && !seenNames.has(nameKey(v.channelName)) && !this.isMissed(nameKey(v.channelName))) {
        seenNames.add(nameKey(v.channelName));
        if (byIdQueue.length + byNameQueue.length < maxLookups) byNameQueue.push(v.channelName);
      }
    }

    const jobs: Array<() => Promise<void>> = [];
    const fetchId = opts.lookupByIdFn || ((id: string) => this.lookupById(id));
    for (let i = 0; i < byIdQueue.length; i++) {
      const id = byIdQueue[i];
      jobs.push(async () => {
        const av = await fetchId(id);
        if (opts.lookupByIdFn) {
          if (av) this.rememberId(id, av);
          else this.misses.set(`id:${id}`, Date.now());
        }
      });
    }
    if (!opts.lookupByIdFn) {
      for (let i = 0; i < byNameQueue.length; i++) {
        const nm = byNameQueue[i];
        jobs.push(async () => {
          await this.lookupByName(nm);
        });
      }
    }

    if (jobs.length > 0) {
      let cursor = 0;
      const workers: Array<Promise<void>> = [];
      const count = Math.min(MAX_CONCURRENCY, jobs.length);
      for (let w = 0; w < count; w++) {
        workers.push(
          (async () => {
            while (cursor < jobs.length) {
              const idx = cursor++;
              await jobs[idx]();
            }
          })(),
        );
      }
      const done = Promise.all(workers);
      if (opts.waitMs === undefined) {
        await done;
      } else {
        // Late answers still warm the cache, without holding up the feed.
        let timer: ReturnType<typeof setTimeout> | undefined;
        try {
          await Promise.race([done, new Promise<void>((resolve) => {
            timer = setTimeout(resolve, opts.waitMs);
          })]);
        } finally {
          if (timer) clearTimeout(timer);
        }
      }
    }

    return videos.map((v) => {
      if (v.channelAvatar) return v;
      const hit = this.getCached(v.channelId, v.channelName);
      if (!hit.avatar) return v;
      return {
        ...v,
        channelId: v.channelId || hit.id,
        channelAvatar: hit.avatar,
      };
    });
  }

  async fillFeedItems(items: FeedItem[], opts?: { maxLookups?: number; waitMs?: number }): Promise<FeedItem[]> {
    if (items.length === 0) return items;
    const videos: VideoItem[] = [];
    for (let i = 0; i < items.length; i++) {
      const it = items[i];
      if (it.kind === 'video') videos.push(it);
    }
    if (videos.length === 0) return items;
    const filled = await this.fillVideoItems(videos, opts);
    let vi = 0;
    return items.map((it) => {
      if (it.kind !== 'video') return it;
      const v = filled[vi++];
      return { ...it, channelId: v.channelId, channelAvatar: v.channelAvatar };
    });
  }

  clear(): void {
    this.mem.clear();
    this.nameToChannel.clear();
    this.misses.clear();
    this.inflight.clear();
  }

  stats(): { memSize: number; missSize: number } {
    return { memSize: this.mem.size, missSize: this.misses.size };
  }
}

export const avatarCache = new ChannelAvatarCache();
