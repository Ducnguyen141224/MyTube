/**
 * Third-party enhancements: SponsorBlock, DeArrow, Return YouTube Dislike, and YouTube Channel RSS.
 * Ported from Stream-Tube-Desktop `src/api/services.rs` (MIT).
 */
import crypto from 'crypto';
import * as http from './http';
import { compactNumber, relativeFromTs } from './jsonParse';
import { LruCache } from './lru';
import { DeArrowBranding, RydVotes, SbUserInfo, SponsorSegment, VideoItem } from './types';

export const SB_CATEGORIES: ReadonlyArray<{ id: string; name: string; color: string }> = [
  { id: 'sponsor', name: 'Sponsor', color: '#00d400' },
  { id: 'selfpromo', name: 'Unpaid/Self Promotion', color: '#ffff00' },
  { id: 'interaction', name: 'Interaction Reminder', color: '#cc00ff' },
  { id: 'intro', name: 'Intermission/Intro', color: '#00ffff' },
  { id: 'outro', name: 'Endcards/Credits', color: '#0202ed' },
  { id: 'preview', name: 'Preview/Recap', color: '#008fd6' },
  { id: 'hook', name: 'Hook/Greetings', color: '#395699' },
  { id: 'music_offtopic', name: 'Music: Non-Music', color: '#ff9900' },
  { id: 'filler', name: 'Filler Tangent', color: '#7300ff' },
  { id: 'poi_highlight', name: 'Highlight', color: '#ff1684' },
  { id: 'exclusive_access', name: 'Exclusive Access', color: '#008a5c' },
];

export function sha256Prefix4(id: string): string {
  return crypto.createHash('sha256').update(id, 'utf8').digest('hex').slice(0, 4);
}

export function sponsorCategoryColor(cat: string): string {
  const found = SB_CATEGORIES.find((c) => c.id === cat);
  return found ? found.color : '#aaaaaa';
}

export function sponsorCategoryName(cat: string): string {
  const found = SB_CATEGORIES.find((c) => c.id === cat);
  return found ? found.name : 'Segment';
}

export function parseSponsorSegmentsResponse(videoId: string, payload: unknown): SponsorSegment[] {
  if (!Array.isArray(payload)) return [];
  const out: SponsorSegment[] = [];
  for (let i = 0; i < payload.length; i++) {
    const entry = payload[i] as Record<string, unknown>;
    if (!entry || entry.videoID !== videoId || !Array.isArray(entry.segments)) continue;
    for (let j = 0; j < entry.segments.length; j++) {
      const seg = entry.segments[j] as Record<string, unknown>;
      if (!seg || !Array.isArray(seg.segment) || seg.segment.length < 2) continue;
      const start = Number(seg.segment[0]);
      const end = Number(seg.segment[1]);
      if (!Number.isFinite(start) || !Number.isFinite(end)) continue;
      const category = typeof seg.category === 'string' ? seg.category : '';
      out.push({
        category,
        action: typeof seg.actionType === 'string' ? seg.actionType : 'skip',
        start,
        end,
        uuid: typeof seg.UUID === 'string' ? seg.UUID : '',
        color: sponsorCategoryColor(category),
        name: sponsorCategoryName(category),
      });
    }
  }
  out.sort((a, b) => a.start - b.start);
  return out;
}

export async function sponsorSegments(
  videoId: string,
  server: string,
  categories: string[],
): Promise<SponsorSegment[]> {
  if (!videoId || categories.length === 0) return [];
  const catsJson = JSON.stringify(categories);
  const url =
    `${server.replace(/\/+$/, '')}/api/skipSegments/${sha256Prefix4(videoId)}` +
    `?categories=${http.urlencode(catsJson)}&actionTypes=${http.urlencode('["skip","mute","poi","full"]')}`;
  const { status, data } = await http.getJsonStatus(url);
  if (status === 404 || !data) return [];
  return parseSponsorSegmentsResponse(videoId, data);
}

export async function sponsorViewed(server: string, uuid: string): Promise<boolean> {
  if (!uuid) return false;
  try {
    const url = `${server.replace(/\/+$/, '')}/api/viewedVideoSponsorTime?UUID=${http.urlencode(uuid)}`;
    const { status } = await http.postJsonStatus(url, null);
    return status >= 200 && status < 300;
  } catch {
    return false;
  }
}

export async function sponsorVote(server: string, uuid: string, userId: string, up: boolean): Promise<boolean> {
  const url =
    `${server.replace(/\/+$/, '')}/api/voteOnSponsorTime?UUID=${http.urlencode(uuid)}` +
    `&userID=${http.urlencode(userId)}&type=${up ? 1 : 0}`;
  const { status } = await http.postJsonStatus(url, {});
  if (status >= 400) throw new Error(`SponsorBlock vote failed: HTTP ${status}`);
  return true;
}

export async function sponsorStats(server: string, privateUserId: string): Promise<SbUserInfo> {
  const url = `${server.replace(/\/+$/, '')}/api/userInfo?userID=${http.urlencode(privateUserId)}`;
  const { status, data } = await http.getJsonStatus<Record<string, unknown>>(url);
  if (status === 404 || !data) {
    return { userName: '', segments: 0, views: 0, minutesSaved: 0, reputation: 0, warnings: 0, vip: false };
  }
  if (status >= 400) throw new Error(`SponsorBlock stats failed: HTTP ${status}`);
  const pubId = typeof data.userID === 'string' ? data.userID : '';
  const name = typeof data.userName === 'string' ? data.userName : '';
  return {
    userName: name === pubId ? '' : name,
    segments: Number(data.segmentCount) || 0,
    views: Number(data.viewCount) || 0,
    minutesSaved: Number(data.minutesSaved) || 0,
    reputation: Number(data.reputation) || 0,
    warnings: Number(data.warnings) || 0,
    vip: Boolean(data.vip),
  };
}

// ───────────────────────── DeArrow ─────────────────────────

const dearrowCache = new LruCache<string, DeArrowBranding | null>(500);

export function pickDeArrowThumbnailTime(entry: Record<string, unknown>): number | undefined {
  const thumbs = Array.isArray(entry.thumbnails) ? (entry.thumbnails as Array<Record<string, unknown>>) : [];
  const ranked = thumbs
    .filter((x) => Boolean(x.locked) || (Number(x.votes) || 0) >= 0)
    .sort((a, b) => {
      const la = a.locked ? 1 : 0;
      const lb = b.locked ? 1 : 0;
      if (lb !== la) return lb - la;
      return (Number(b.votes) || 0) - (Number(a.votes) || 0);
    });
  if (ranked.length > 0 && ranked[0].original) return undefined;
  for (let i = 0; i < ranked.length; i++) {
    const x = ranked[i];
    if (x.original || x.timestamp === null || x.timestamp === undefined) continue;
    const t = Number(x.timestamp);
    if (Number.isFinite(t) && t >= 1) return t;
  }
  const randomTime = Number(entry.randomTime);
  const duration = Number(entry.videoDuration);
  if (Number.isFinite(randomTime) && Number.isFinite(duration)) {
    const candidate = randomTime * duration;
    if (Number.isFinite(candidate) && candidate >= 1) return candidate;
  }
  return undefined;
}

export function parseDeArrowEntry(videoId: string, payload: unknown): DeArrowBranding | null {
  if (!payload || typeof payload !== 'object') return null;
  const entry = (payload as Record<string, unknown>)[videoId] as Record<string, unknown> | undefined;
  if (!entry || typeof entry !== 'object') return null;
  let title: string | undefined;
  if (Array.isArray(entry.titles)) {
    const match = (entry.titles as Array<Record<string, unknown>>).find(
      (x) => !x.original && (Boolean(x.locked) || (Number(x.votes) || 0) >= 0) && typeof x.title === 'string',
    );
    if (match && typeof match.title === 'string') {
      title = match.title.replace(/>/g, '').trim() || undefined;
    }
  }
  const thumbnailTime = pickDeArrowThumbnailTime(entry);
  const thumbnailUrl =
    thumbnailTime !== undefined
      ? `https://dearrow-thumb.ajay.app/api/v1/getThumbnail?videoID=${http.urlencode(videoId)}&time=${thumbnailTime}`
      : undefined;
  return { title, thumbnailTime, thumbnailUrl };
}

export async function dearrowBranding(videoId: string): Promise<DeArrowBranding | null> {
  if (!videoId) return null;
  const cached = dearrowCache.get(videoId);
  if (cached !== undefined) return cached;
  try {
    const data = await http.getJson(`https://sponsor.ajay.app/api/branding/${sha256Prefix4(videoId)}`);
    const parsed = parseDeArrowEntry(videoId, data);
    dearrowCache.set(videoId, parsed);
    return parsed;
  } catch {
    dearrowCache.set(videoId, null);
    return null;
  }
}

// ───────────────────────── Return YouTube Dislike ─────────────────────────

export function parseRydVotes(data: unknown): RydVotes | null {
  if (!data || typeof data !== 'object') return null;
  const obj = data as Record<string, unknown>;
  const likes = Number(obj.likes) || 0;
  const dislikes = Number(obj.dislikes) || 0;
  const views = Number(obj.viewCount) || 0;
  const rating = Number(obj.rating) || 0;
  if (likes === 0 && dislikes === 0 && views === 0) return null;
  return { likes, dislikes, views, rating };
}

export async function rydVotes(videoId: string): Promise<RydVotes> {
  const data = await http.getJson(`https://returnyoutubedislikeapi.com/votes?videoId=${http.urlencode(videoId)}`);
  const votes = parseRydVotes(data);
  if (!votes) throw new Error('Return YouTube Dislike has no counts for this video yet');
  return votes;
}

// ───────────────────────── Channel RSS ─────────────────────────

function unescapeXml(s: string): string {
  return s
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/&apos;/g, "'");
}

function xmlTag(block: string, tag: string): string | undefined {
  const start = block.indexOf(`<${tag}`);
  if (start < 0) return undefined;
  const openEnd = block.indexOf('>', start);
  if (openEnd < 0) return undefined;
  const close = block.indexOf(`</${tag}>`, openEnd + 1);
  if (close < 0) return undefined;
  return unescapeXml(block.slice(openEnd + 1, close));
}

function xmlAttr(block: string, tag: string, attr: string): string | undefined {
  const start = block.indexOf(`<${tag} `);
  if (start < 0) return undefined;
  const end = block.indexOf('>', start);
  if (end < 0) return undefined;
  const el = block.slice(start, end);
  const needle = `${attr}="`;
  const p = el.indexOf(needle);
  if (p < 0) return undefined;
  const q = el.indexOf('"', p + needle.length);
  if (q < 0) return undefined;
  return unescapeXml(el.slice(p + needle.length, q));
}

export function parseChannelRssXml(channelId: string, xml: string, lang = 'vi'): { channelName: string; videos: VideoItem[] } {
  const parts = xml.split('<entry>');
  const channelName = xmlTag(parts[0] || '', 'title') || '';
  const videos: VideoItem[] = [];
  for (let i = 1; i < parts.length; i++) {
    const entry = parts[i];
    const id = xmlTag(entry, 'yt:videoId');
    if (!id) continue;
    const pubRaw = xmlTag(entry, 'published');
    const pubMs = pubRaw ? Date.parse(pubRaw) : NaN;
    const publishedTs = Number.isFinite(pubMs) ? Math.floor(pubMs / 1000) : undefined;
    const viewsRaw = xmlAttr(entry, 'media:statistics', 'views');
    const viewsNum = viewsRaw ? Number(viewsRaw) : NaN;
    const link = xmlAttr(entry, 'link', 'href') || '';
    videos.push({
      id,
      title: xmlTag(entry, 'title') || '',
      channelName,
      channelId,
      thumbnail: `https://i.ytimg.com/vi/${id}/mqdefault.jpg`,
      viewsText: Number.isFinite(viewsNum) ? `${compactNumber(viewsNum)} views` : undefined,
      publishedText: publishedTs !== undefined ? relativeFromTs(publishedTs, lang) : undefined,
      publishedTs,
      isLive: false,
      isShort: link.indexOf('/shorts/') >= 0,
      isUpcoming: false,
      isMembersOnly: false,
    });
  }
  return { channelName, videos };
}

export async function channelRss(channelId: string, lang = 'vi'): Promise<{ channelName: string; videos: VideoItem[] }> {
  const xml = await http.getText(`https://www.youtube.com/feeds/videos.xml?channel_id=${http.urlencode(channelId)}`);
  return parseChannelRssXml(channelId, xml, lang);
}
