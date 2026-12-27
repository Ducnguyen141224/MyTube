/**
 * Subscription feed (bounded concurrency = 4 for low TV RAM), smart PersonalFeed
 * ("For You" recommendations from local watch & search history with channel diversity),
 * and ContentFilter (blocked channels, keyword filter, Shorts/Live/Upcoming toggles).
 *
 * Ported from Stream-Tube-Desktop `src/feed.rs` and `src/recommend.rs` (MIT).
 */
import * as innertube from './innertube';
import { nowSec } from './jsonParse';
import { channelRss } from './services';
import { store } from './store';
import { FeedItem, Subscription, VideoItem } from './types';

function channelKey(v: VideoItem): string {
  return v.channelId && v.channelId.length > 0 ? v.channelId : v.channelName;
}

/**
 * Keeps feed order while holding back a channel's video when it already appears
 * twice inside the preceding 8 items. Nothing is dropped; diversity improves cleanly.
 */
export function spreadByChannel<T extends FeedItem>(items: T[]): T[] {
  const WINDOW = 8;
  const MAX_IN_WINDOW = 2;
  const pending = items.slice();
  const out: T[] = [];

  while (pending.length > 0) {
    const start = Math.max(0, out.length - WINDOW);
    const recentKeys: string[] = [];
    for (let i = start; i < out.length; i++) {
      const it = out[i];
      if (it.kind === 'video') recentKeys.push(channelKey(it));
    }
    let pickIdx = 0;
    for (let i = 0; i < pending.length; i++) {
      const candidate = pending[i];
      if (candidate.kind !== 'video') {
        pickIdx = i;
        break;
      }
      const key = channelKey(candidate);
      let count = 0;
      for (let j = 0; j < recentKeys.length; j++) {
        if (recentKeys[j] === key) count++;
      }
      if (count < MAX_IN_WINDOW) {
        pickIdx = i;
        break;
      }
    }
    out.push(pending.splice(pickIdx, 1)[0]);
  }
  return out;
}

export function applyContentFilter(items: FeedItem[]): FeedItem[] {
  const s = store.getSettings();
  const blockedIds = new Set(s.blockedChannels.map((c) => c.id));
  const blockedKeywords = s.blockedKeywords.map((k) => k.toLowerCase()).filter((k) => k.length > 0);

  return items.filter((item) => {
    if (item.kind === 'channel') {
      return !blockedIds.has(item.id);
    }
    if (item.kind === 'playlist') {
      return !(item.channelId && blockedIds.has(item.channelId));
    }
    if (item.channelId && blockedIds.has(item.channelId)) return false;
    if (s.hideShorts && item.isShort) return false;
    if (s.hideUpcoming && item.isUpcoming) return false;
    if (s.hideLive && item.isLive) return false;
    if (blockedKeywords.length > 0) {
      const titleLow = item.title.toLowerCase();
      const chLow = item.channelName.toLowerCase();
      for (let i = 0; i < blockedKeywords.length; i++) {
        const kw = blockedKeywords[i];
        if (titleLow.indexOf(kw) >= 0 || chLow.indexOf(kw) >= 0) return false;
      }
    }
    return true;
  });
}

export function cachedSubscriptionFeed(channelFilter?: string[]): { videos: VideoItem[]; updatedAt?: number } {
  const subs = store.getSubscriptions();
  const filterSet = channelFilter && channelFilter.length > 0 ? new Set(channelFilter) : null;
  const all: VideoItem[] = [];
  let oldest: number | undefined;

  for (let i = 0; i < subs.length; i++) {
    const sub = subs[i];
    if (filterSet && !filterSet.has(sub.channelId)) continue;
    const cached = store.getFeedCache(sub.channelId);
    if (!cached) continue;
    oldest = oldest === undefined ? cached.updatedAt : Math.min(oldest, cached.updatedAt);
    for (let j = 0; j < cached.videos.length; j++) all.push(cached.videos[j]);
  }
  all.sort((a, b) => (b.publishedTs || 0) - (a.publishedTs || 0));
  const seen = new Set<string>();
  const deduped: VideoItem[] = [];
  for (let i = 0; i < all.length; i++) {
    if (!seen.has(all[i].id)) {
      seen.add(all[i].id);
      deduped.push(all[i]);
    }
  }
  return { videos: deduped, updatedAt: oldest };
}

async function fetchSingleChannel(
  sub: Subscription,
  full: boolean,
  includeShorts: boolean,
  includeLive: boolean,
): Promise<{ videos?: VideoItem[]; error?: string }> {
  const out: VideoItem[] = [];
  let ok = false;
  let lastErr: string | undefined;
  if (full) {
    try {
      const page = await innertube.channel(sub.channelId, innertube.VIDEOS_TAB);
      ok = true;
      if (page.info.name) store.subscribe(sub.channelId, page.info.name, page.info.avatar);
      for (let i = 0; i < page.items.length; i++) {
        const it = page.items[i];
        if (it.kind === 'video') out.push(it);
      }
      if (includeShorts) {
        try {
          const sh = await innertube.channel(sub.channelId, innertube.SHORTS_TAB);
          for (let i = 0; i < sh.items.length; i++) {
            const it = sh.items[i];
            if (it.kind === 'video') {
              out.push({ ...it, publishedTs: it.publishedTs || nowSec() - 7 * 86400 });
            }
          }
        } catch {
          // ignore
        }
      }
      if (includeLive) {
        try {
          const lv = await innertube.channel(sub.channelId, innertube.LIVE_TAB);
          for (let i = 0; i < lv.items.length; i++) {
            const it = lv.items[i];
            if (it.kind === 'video') out.push(it);
          }
        } catch {
          // ignore
        }
      }
    } catch (e) {
      ok = false;
      lastErr = e instanceof Error ? e.message : String(e);
    }
  }
  if (!ok) {
    for (let attempt = 0; attempt < 2 && !ok; attempt++) {
      try {
        const rss = await channelRss(sub.channelId, store.getSettings().language);
        ok = true;
        for (let i = 0; i < rss.videos.length; i++) {
          if (includeShorts || !rss.videos[i].isShort) out.push(rss.videos[i]);
        }
      } catch (e) {
        lastErr = e instanceof Error ? e.message : String(e);
        if (attempt === 0) await new Promise((r) => setTimeout(r, 250));
      }
    }
  }
  if (!ok) return { error: `${sub.channelId}: ${lastErr || 'unknown error'}` };
  return {
    videos: out.map((v) => ({
      ...v,
      channelName: v.channelName || sub.name,
      channelId: v.channelId || sub.channelId,
      channelAvatar: v.channelAvatar || sub.avatar,
    })),
  };
}

export async function refreshSubscriptionFeed(
  channelFilter?: string[],
): Promise<{ videos: VideoItem[]; updatedAt?: number; failed: number; errors?: string[] }> {
  const s = store.getSettings();
  const full = s.feedSource !== 'rss';
  const includeShorts = s.feedIncludeShorts && !s.hideShorts;
  const includeLive = s.feedIncludeLive;
  const filterSet = channelFilter && channelFilter.length > 0 ? new Set(channelFilter) : null;
  const subs = store.getSubscriptions().filter((sub) => !filterSet || filterSet.has(sub.channelId));

  let cursor = 0;
  let failed = 0;
  const errors: string[] = [];
  const workerCount = Math.min(4, Math.max(1, subs.length));
  const workers: Array<Promise<void>> = [];
  for (let w = 0; w < workerCount; w++) {
    workers.push(
      (async () => {
        while (true) {
          const idx = cursor++;
          if (idx >= subs.length) return;
          const res = await fetchSingleChannel(subs[idx], full, includeShorts, includeLive);
          if (res.videos) store.setFeedCache(subs[idx].channelId, res.videos);
          else {
            failed++;
            if (res.error && errors.length < 5) errors.push(res.error);
          }
        }
      })(),
    );
  }
  await Promise.all(workers);
  const cached = cachedSubscriptionFeed(channelFilter);
  return { ...cached, failed, ...(errors.length > 0 ? { errors } : {}) };
}

let personalCache: { items: FeedItem[]; at: number; mark: string } | null = null;

export async function personalFeed(): Promise<FeedItem[]> {
  if (store.isIncognito() || !store.getSettings().historyEnabled) return [];
  const latest = store.getHistory('', 3);
  if (latest.length === 0) return [];
  const mark = latest.map((h) => `${h.video.id}:${h.watchedAt}`).join('|');
  if (personalCache && personalCache.mark === mark && Date.now() - personalCache.at < 20 * 60 * 1000) {
    return personalCache.items;
  }

  const history = store.getHistory('', 200);
  const watched = new Set(history.map((h) => h.video.id));
  const seenCh = new Set<string>();
  const longs: VideoItem[] = [];
  for (let i = 0; i < history.length; i++) {
    const v = history[i].video;
    if (v.isShort) continue;
    const ck = channelKey(v);
    if (!seenCh.has(ck)) {
      seenCh.add(ck);
      longs.push(v);
    }
  }
  const seeds = longs.slice(0, 5).map((v) => v.id);
  const queries = store.getSearchHistory('', 2);

  const tasks: Array<Promise<VideoItem[]>> = [];
  for (let i = 0; i < seeds.length; i++) {
    const id = seeds[i];
    tasks.push(
      innertube
        .watchNext(id)
        .then((w) => w.related.filter((it): it is { kind: 'video' } & VideoItem => it.kind === 'video' && !it.isShort && !it.isUpcoming))
        .catch(() => []),
    );
  }
  for (let i = 0; i < queries.length; i++) {
    const q = queries[i];
    tasks.push(
      innertube
        .search(q)
        .then((p) => p.items.filter((it): it is { kind: 'video' } & VideoItem => it.kind === 'video' && !it.isShort && !it.isUpcoming).slice(0, 8))
        .catch(() => []),
    );
  }

  const lists = await Promise.all(tasks);
  const cursors = lists.map(() => 0);
  const out: FeedItem[] = [];
  const perChannel = new Map<string, number>();

  while (true) {
    let any = false;
    for (let i = 0; i < lists.length; i++) {
      for (let step = 0; step < 2; step++) {
        if (cursors[i] < lists[i].length) {
          any = true;
          const v = lists[i][cursors[i]++];
          if (!watched.has(v.id)) {
            watched.add(v.id);
            const ck = channelKey(v);
            const cnt = perChannel.get(ck) || 0;
            if (cnt < 4) {
              perChannel.set(ck, cnt + 1);
              out.push({ kind: 'video', ...v });
            }
          }
        }
      }
    }
    if (!any) break;
  }

  const diverse = spreadByChannel(out);
  if (diverse.length > 0) {
    personalCache = { items: diverse, at: Date.now(), mark };
  }
  return diverse;
}
