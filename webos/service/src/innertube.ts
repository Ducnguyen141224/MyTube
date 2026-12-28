/**
 * Innertube (YouTube internal API) client: home, explore, search, suggestions,
 * channel, playlist, shorts, watch-next, chapters, heatmap, comments, live chat.
 * Ported from Stream-Tube-Desktop `src/api/innertube.rs` (MIT).
 */
import { AD_RENDERERS, isAd } from './adFilter';
import * as auth from './auth';
import * as http from './http';
import {
  bestThumb,
  compactThumb,
  feedbackToken,
  find,
  findAll,
  getPath,
  isMembersOnly,
  oneLine,
  optText,
  parseDuration,
  parseRelativeTime,
  smallThumb,
  strAt,
  text,
} from './jsonParse';
import { store } from './store';
import {
  ChannelItem,
  ChannelPage,
  ChannelTab,
  Chapter,
  ChatBatch,
  ChatMessage,
  ChatRole,
  ChipItem,
  CommentItem,
  CommentPage,
  DescriptionLink,
  FeedItem,
  HeatmapPoint,
  Page,
  PlaylistItem,
  PlaylistPage,
  SearchFilter,
  ShelfItem,
  SortChip,
  VideoItem,
  WatchInfo,
} from './types';

const BASE = 'https://www.youtube.com/youtubei/v1';
export const WEB_VERSION = '2.20251120.01.00';

export const EXPLORE_CHANNELS: ReadonlyArray<{ id: string; title: string; titleVi: string }> = [
  { title: 'Music', titleVi: 'Âm nhạc', id: 'UC-9-kyTW8ZkZNDHQJ6FgpwQ' },
  { title: 'Gaming', titleVi: 'Trò chơi', id: 'UCOpNcN46UbXVtpKMrmU4Abg' },
  { title: 'News', titleVi: 'Tin tức', id: 'UCYfdidRxbB8Qhf0Nx7ioOYw' },
  { title: 'Sports', titleVi: 'Thể thao', id: 'UCEgdi0XIXXZ-qJOFPf4JSKw' },
  { title: 'Live', titleVi: 'Trực tiếp', id: 'UC4R8DWoMoI7CAwX8_LjQHig' },
  { title: 'Fashion & Beauty', titleVi: 'Thời trang & Làm đẹp', id: 'UCrpQ4p1Ql_hG8rKXIKM1MOQ' },
  { title: 'Learning', titleVi: 'Học tập', id: 'UCtFRv9O2AHqOZjjynzrv-xg' },
];

export function exploreLabel(cat: { title: string; titleVi: string }, lang?: string): string {
  const l = (lang || store.getSettings().language || 'vi').toLowerCase();
  return l.startsWith('vi') ? cat.titleVi : cat.title;
}

export const VIDEOS_TAB = 'EgZ2aWRlb3PyBgQKAjoA';
export const SHORTS_TAB = 'EgZzaG9ydHPyBgUKA5oBAA==';
export const LIVE_TAB = 'EgdzdHJlYW1z8gYECgJ6AA==';

function region(): { hl: string; gl: string } {
  const s = store.getSettings();
  return { hl: s.language || 'vi', gl: s.region || 'VN' };
}

function webContext(): Record<string, unknown> {
  const { hl, gl } = region();
  return { client: { clientName: 'WEB', clientVersion: WEB_VERSION, hl, gl } };
}

export async function call(
  endpoint: string,
  body: Record<string, unknown>,
  customContext?: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const payload = {
    ...body,
    context: customContext || webContext(),
  };
  return http.postJson<Record<string, unknown>>(`${BASE}/${endpoint}?prettyPrint=false`, payload, {
    'X-YouTube-Client-Name': '1',
    'X-YouTube-Client-Version': WEB_VERSION,
    Origin: 'https://www.youtube.com',
  }, endpoint === 'search' ? { timeoutMs: 6000 } : undefined);
}

export function defaultThumb(id: string): string {
  return `https://i.ytimg.com/vi/${id}/hqdefault.jpg`;
}

function isVideoId(id: string): boolean {
  return /^[A-Za-z0-9_-]{11}$/.test(id);
}

function isBrowseId(id: string): boolean {
  return /^[A-Za-z0-9_-]{2,64}$/.test(id);
}

function isCountText(low: string): boolean {
  const words = [
    'görüntüleme', 'izleyici', 'izlen', 'bekleniyor', 'vue', 'aufruf', 'visualiz', 'vista', 'weergave',
    'spectat', 'zuschau', 'visning', 'просмотр', 'перегляд', 'vizion', 'wyświetl', 'lượt xem', 'đang xem',
  ];
  return /^\d/.test(low) && words.some((w) => low.indexOf(w) >= 0);
}

export function continuationToken(c: unknown): string | undefined {
  const direct =
    strAt(c, '/continuationEndpoint/continuationCommand/token') ||
    strAt(c, '/button/buttonRenderer/command/continuationCommand/token');
  if (direct) return direct;
  const cmd = find(c, 'continuationCommand');
  if (cmd && typeof cmd === 'object' && typeof (cmd as Record<string, unknown>).token === 'string') {
    return (cmd as Record<string, unknown>).token as string;
  }
  return undefined;
}

function parseVideoRenderer(r: unknown): VideoItem | null {
  if (!r || typeof r !== 'object' || isAd(r)) return null;
  const obj = r as Record<string, unknown>;
  const id = typeof obj.videoId === 'string' ? obj.videoId : '';
  if (!id) return null;
  const title = optText(obj.title) || optText(obj.headline) || '';
  const owner = obj.ownerText || obj.longBylineText || obj.shortBylineText || obj.byline;
  const channelName = text(owner);
  const channelId =
    strAt(owner, '/runs/0/navigationEndpoint/browseEndpoint/browseId') ||
    (find(owner, 'browseEndpoint') as Record<string, unknown> | undefined)?.browseId as string | undefined;
  let durationText = optText(obj.lengthText);
  if (!durationText) {
    const ov = findAll(r, 'thumbnailOverlayTimeStatusRenderer');
    if (ov.length > 0) durationText = optText((ov[0] as Record<string, unknown>).text);
  }
  const badgesStr = obj.badges ? JSON.stringify(obj.badges) : '';
  const isLive =
    badgesStr.indexOf('LIVE_NOW') >= 0 ||
    badgesStr.indexOf('"LIVE"') >= 0 ||
    (durationText !== undefined && durationText.toLowerCase() === 'live');
  const isUpcoming = obj.upcomingEventData !== undefined;
  const durationSecs = durationText ? parseDuration(durationText) : undefined;
  const publishedText = optText(obj.publishedTimeText);
  const viewsText = optText(obj.shortViewCountText) || optText(obj.viewCountText);
  const snippet = optText(getPath(r, '/detailedMetadataSnippets/0/snippetText')) || optText(obj.descriptionSnippet);
  const avatarNode =
    getPath(r, '/channelThumbnailSupportedRenderers/channelThumbnailWithLinkRenderer/thumbnail') ||
    obj.channelThumbnail ||
    getPath(r, '/channelAvatar/thumbnail') ||
    getPath(find(r, 'decoratedAvatarViewModel'), '/avatar/avatarViewModel/image');
  const isShort = getPath(r, '/navigationEndpoint/reelWatchEndpoint') !== undefined;
  const resumePct = extractResumePercent(r);

  return {
    id,
    title: oneLine(title),
    channelName: oneLine(channelName),
    channelId,
    channelAvatar: smallThumb(avatarNode),
    thumbnail: bestThumb(obj.thumbnail) || defaultThumb(id),
    compactThumbnail: compactThumb(obj.thumbnail),
    durationText: isLive ? undefined : durationText,
    durationSecs,
    viewsText,
    publishedText,
    publishedTs: publishedText ? parseRelativeTime(publishedText) : undefined,
    descriptionSnippet: snippet,
    ...(resumePct !== undefined ? { resumePercent: resumePct } : {}),
    isLive,
    isShort,
    isUpcoming,
    isMembersOnly: isMembersOnly(r),
    feedbackToken: feedbackToken(r, ['NOT_INTERESTED']),
  };
}

function parseTile(t: unknown): VideoItem | null {
  if (!t || typeof t !== 'object' || isAd(t)) return null;
  const obj = t as Record<string, unknown>;
  const ctype = typeof obj.contentType === 'string' ? obj.contentType : '';
  if (ctype && ctype !== 'TILE_CONTENT_TYPE_VIDEO') return null;
  const id = (typeof obj.contentId === 'string' && obj.contentId) || strAt(t, '/onSelectCommand/watchEndpoint/videoId') || '';
  if (!id) return null;
  const meta = getPath(t, '/metadata/tileMetadataRenderer') as Record<string, unknown> | undefined;
  if (!meta) return null;
  const title = text(meta.title);
  const images = getPath(t, '/header/tileHeaderRenderer/thumbnail');
  const thumbnail = bestThumb(images) || defaultThumb(id);
  const overlays = findAll(t, 'thumbnailOverlayTimeStatusRenderer') as Array<Record<string, unknown>>;
  const badge = overlays.length > 0 ? optText(overlays[0].text) : undefined;
  const isLive = overlays.some((o) => o.style === 'LIVE');
  const parts: string[] = [];
  let channelId: string | undefined;

  const lines = Array.isArray(meta.lines) ? meta.lines : [];
  for (let i = 0; i < lines.length; i++) {
    const items = getPath(lines[i], '/lineRenderer/items');
    if (!Array.isArray(items)) continue;
    for (let j = 0; j < items.length; j++) {
      const r = (items[j] as Record<string, unknown>).lineItemRenderer || items[j];
      const rObj = r as Record<string, unknown>;
      let tx = text(rObj.text);
      const a11y = strAt(r, '/text/accessibility/accessibilityData/label');
      if (a11y && /^\s*\d/.test(a11y)) tx = a11y;
      if (!channelId) {
        const be = find(r, 'browseEndpoint');
        if (be && typeof be === 'object' && typeof (be as Record<string, unknown>).browseId === 'string') {
          channelId = (be as Record<string, unknown>).browseId as string;
        }
      }
      tx = tx.trim().replace(/^[•\s]+|[•\s]+$/g, '');
      if (tx) parts.push(tx);
    }
  }
  if (!channelId) {
    const eps = findAll(t, 'browseEndpoint') as Array<Record<string, unknown>>;
    const uc = eps.find((b) => typeof b.browseId === 'string' && b.browseId.startsWith('UC'));
    if (uc) channelId = uc.browseId as string;
  }

  const published =
    parts.find((p) => p.toLowerCase().indexOf('ago') >= 0 || p.toLowerCase().indexOf('streamed') >= 0) ||
    parts.find((p) => parseRelativeTime(p) !== undefined);
  const views =
    parts.find(
      (p) =>
        p.toLowerCase().indexOf('view') >= 0 ||
        p.toLowerCase().indexOf('watching') >= 0 ||
        p.toLowerCase().indexOf('lượt xem') >= 0 ||
        isCountText(p.toLowerCase()),
    ) || parts.slice(1).find((p) => p !== published && /^\d/.test(p));
  const channelName = parts.find((p) => p !== views && p !== published) || '';
  const durationSecs = badge ? parseDuration(badge) : undefined;

  const browseId = strAt(t, '/onSelectCommand/browseEndpoint/browseId');
  const watchPl = strAt(t, '/onSelectCommand/watchEndpoint/playlistId');
  const showPlaylist =
    (browseId && browseId.startsWith('VL') ? browseId.slice(2) : undefined) ||
    (watchPl && watchPl.startsWith('OL') ? watchPl : undefined);

  let finalTitle = title;
  let finalChannel = channelName;
  let finalViews = views;
  if (showPlaylist && parts.length === 2 && !views && !published) {
    const note = [title, durationSecs === undefined ? badge : undefined].filter(Boolean).join(' • ');
    finalTitle = parts[0];
    finalChannel = parts[1];
    finalViews = note || undefined;
  }

  const resumePct = extractResumePercent(t);
  const tileAvatar =
    bestThumb(getPath(t, '/header/tileHeaderRenderer/channelThumbnail')) ||
    smallThumb(getPath(meta, '/channelThumbnail')) ||
    smallThumb(getPath(find(t, 'decoratedAvatarViewModel'), '/avatar/avatarViewModel/image'));

  return {
    id,
    title: oneLine(finalTitle),
    channelName: oneLine(finalChannel),
    channelId,
    ...(tileAvatar ? { channelAvatar: tileAvatar } : {}),
    thumbnail,
    compactThumbnail: compactThumb(images),
    durationText: durationSecs !== undefined ? badge : undefined,
    durationSecs,
    viewsText: finalViews,
    publishedText: published,
    publishedTs: published ? parseRelativeTime(published) : undefined,
    ...(resumePct !== undefined ? { resumePercent: resumePct } : {}),
    isLive,
    isShort: false,
    isUpcoming: false,
    playlistId: showPlaylist,
    isMembersOnly: isMembersOnly(t),
    feedbackToken: feedbackToken(t, ['NOT_INTERESTED']),
  };
}

function parseReelItem(r: unknown): VideoItem | null {
  if (!r || typeof r !== 'object' || isAd(r)) return null;
  const obj = r as Record<string, unknown>;
  const id = typeof obj.videoId === 'string' ? obj.videoId : '';
  if (!id) return null;
  return {
    id,
    title: oneLine(optText(obj.headline) || ''),
    channelName: '',
    thumbnail: `https://i.ytimg.com/vi/${id}/oar2.jpg`,
    viewsText: optText(obj.viewCountText),
    isLive: false,
    isShort: true,
    isUpcoming: false,
    isMembersOnly: false,
    feedbackToken: feedbackToken(r, ['NOT_INTERESTED']),
  };
}

function parseShortsLockup(r: unknown): VideoItem | null {
  if (!r || typeof r !== 'object' || isAd(r)) return null;
  const obj = r as Record<string, unknown>;
  const id =
    strAt(r, '/onTap/innertubeCommand/reelWatchEndpoint/videoId') ||
    (typeof obj.entityId === 'string' ? obj.entityId.replace(/^shorts-shelf-item-/, '') : '');
  if (!id) return null;
  return {
    id,
    title: oneLine(strAt(r, '/overlayMetadata/primaryText/content') || ''),
    channelName: '',
    thumbnail: bestThumb(obj.thumbnail) || `https://i.ytimg.com/vi/${id}/oar2.jpg`,
    viewsText: strAt(r, '/overlayMetadata/secondaryText/content'),
    isLive: false,
    isShort: true,
    isUpcoming: false,
    isMembersOnly: false,
    feedbackToken: feedbackToken(r, ['NOT_INTERESTED']),
  };
}

function parseLockup(l: unknown): FeedItem | null {
  if (!l || typeof l !== 'object' || isAd(l)) return null;
  const obj = l as Record<string, unknown>;
  const id = typeof obj.contentId === 'string' ? obj.contentId : '';
  if (!id) return null;
  const ctype = typeof obj.contentType === 'string' ? obj.contentType : '';
  const meta = getPath(l, '/metadata/lockupMetadataViewModel');
  if (!meta) return null;
  const title = strAt(meta, '/title/content') || '';
  const thumbVm =
    getPath(l, '/contentImage/thumbnailViewModel') ||
    getPath(l, '/contentImage/collectionThumbnailViewModel/primaryThumbnail/thumbnailViewModel');
  const images = thumbVm ? getPath(thumbVm, '/image') : undefined;
  const thumbnail = bestThumb(images);
  const badgeTexts: string[] = [];
  if (thumbVm) {
    const badges = findAll(thumbVm, 'thumbnailBadgeViewModel') as Array<Record<string, unknown>>;
    for (let i = 0; i < badges.length; i++) {
      if (typeof badges[i].text === 'string') badgeTexts.push(badges[i].text as string);
    }
  }

  let channelName: string | undefined;
  let channelId: string | undefined;
  let views: string | undefined;
  let published: string | undefined;
  const others: string[] = [];

  const rows = getPath(meta, '/metadata/contentMetadataViewModel/metadataRows');
  if (Array.isArray(rows)) {
    for (let i = 0; i < rows.length; i++) {
      const row = rows[i] as Record<string, unknown>;
      const parts = Array.isArray(row.metadataParts) ? (row.metadataParts as Array<Record<string, unknown>>) : [];
      if (
        ctype === 'LOCKUP_CONTENT_TYPE_VIDEO' &&
        parts.length === 2 &&
        find(row, 'browseEndpoint') === undefined
      ) {
        const countTxt = optText(parts[0].text);
        const dateTxt = optText(parts[1].text);
        if (countTxt && /\d/.test(countTxt) && dateTxt && (parts[1].accessibilityLabel || parseRelativeTime(dateTxt) !== undefined)) {
          views = oneLine(optText(parts[0].accessibilityLabel) || countTxt);
          published = dateTxt;
          continue;
        }
      }
      for (let j = 0; j < parts.length; j++) {
        const part = parts[j];
        const tx = (strAt(part, '/text/content') || '').trim();
        if (!tx) continue;
        const be = find(part, 'browseEndpoint') as Record<string, unknown> | undefined;
        const browse = be && typeof be.browseId === 'string' ? be.browseId : undefined;
        const low = tx.toLowerCase();
        if (browse && browse.startsWith('UC')) {
          channelName = tx;
          channelId = browse;
        } else if (
          low.indexOf('view') >= 0 ||
          low.indexOf('watching') >= 0 ||
          low.indexOf('waiting') >= 0 ||
          low.indexOf('lượt xem') >= 0 ||
          isCountText(low)
        ) {
          views = tx;
        } else if (
          low.indexOf('ago') >= 0 ||
          low.indexOf('trước') >= 0 ||
          low.indexOf('streamed') >= 0 ||
          low.indexOf('premiere') >= 0 ||
          low.indexOf('scheduled') >= 0 ||
          parseRelativeTime(tx) !== undefined
        ) {
          published = tx;
        } else {
          others.push(tx);
        }
      }
    }
  }

  if (!channelId) {
    channelId = strAt(
      meta,
      '/image/decoratedAvatarViewModel/rendererContext/commandContext/onTap/innertubeCommand/browseEndpoint/browseId',
    );
  }
  const avatarNode =
    getPath(meta, '/image/decoratedAvatarViewModel/avatar/avatarViewModel/image') ||
    getPath(find(getPath(meta, '/image'), 'avatarStackViewModel'), '/avatars/0/avatarViewModel/image');
  if (!channelId) {
    const eps = findAll(l, 'browseEndpoint') as Array<Record<string, unknown>>;
    const uc = eps.find((b) => typeof b.browseId === 'string' && b.browseId.startsWith('UC'));
    if (uc) channelId = uc.browseId as string;
  }
  if (!channelName) {
    channelName = others.find((o) => !/^\d/.test(o));
  }

  if (ctype === 'LOCKUP_CONTENT_TYPE_VIDEO' || ctype === 'LOCKUP_CONTENT_TYPE_MUSIC' || ctype === 'LOCKUP_CONTENT_TYPE_SHORT') {
    const isShort = ctype === 'LOCKUP_CONTENT_TYPE_SHORT';
    const isLive = badgeTexts.some((b) => b.toLowerCase() === 'live');
    const isUpcoming = badgeTexts.some((b) => b.toLowerCase() === 'upcoming');
    const durationText = badgeTexts.find((b) => parseDuration(b) !== undefined);
    const pubFinal = published || others.find((o) => parseRelativeTime(o) !== undefined);
    let viewsFinal =
      views ||
      others.find((o) => o !== pubFinal && o !== channelName && /^\d/.test(o));
    if (viewsFinal && /^[\d.,KMB]+$/.test(viewsFinal)) {
      viewsFinal = `${viewsFinal} views`;
    }
    const resumePct = extractResumePercent(l);
    return {
      kind: 'video',
      id,
      title: oneLine(title),
      channelName: oneLine(channelName || ''),
      channelId,
      channelAvatar: smallThumb(avatarNode),
      thumbnail: thumbnail || defaultThumb(id),
      compactThumbnail: compactThumb(images),
      durationText,
      durationSecs: durationText ? parseDuration(durationText) : undefined,
      viewsText: viewsFinal,
      publishedText: pubFinal,
      publishedTs: pubFinal ? parseRelativeTime(pubFinal) : undefined,
      ...(resumePct !== undefined ? { resumePercent: resumePct } : {}),
      isLive,
      isShort,
      isUpcoming,
      isMembersOnly: isMembersOnly(l),
      feedbackToken: feedbackToken(l, ['NOT_INTERESTED']),
    };
  }
  if (
    ctype === 'LOCKUP_CONTENT_TYPE_PLAYLIST' ||
    ctype === 'LOCKUP_CONTENT_TYPE_PODCAST' ||
    ctype === 'LOCKUP_CONTENT_TYPE_ALBUM' ||
    ctype === 'LOCKUP_CONTENT_TYPE_COURSE' ||
    ctype === 'LOCKUP_CONTENT_TYPE_SHOW'
  ) {
    const we = find(l, 'watchEndpoint') as Record<string, unknown> | undefined;
    return {
      kind: 'playlist',
      id,
      title: oneLine(title),
      thumbnail,
      channelName: channelName ? oneLine(channelName) : undefined,
      channelId,
      videoCountText: badgeTexts[0],
      firstVideoId: we && typeof we.videoId === 'string' ? we.videoId : undefined,
    };
  }
  if (ctype === 'LOCKUP_CONTENT_TYPE_CHANNEL') {
    return {
      kind: 'channel',
      id,
      name: oneLine(title),
      avatar: thumbnail,
    };
  }
  return null;
}

function parseChannelRenderer(r: unknown): ChannelItem | null {
  if (!r || typeof r !== 'object' || isAd(r)) return null;
  const obj = r as Record<string, unknown>;
  const id = typeof obj.channelId === 'string' ? obj.channelId : '';
  if (!id) return null;
  const a = optText(obj.subscriberCountText);
  const b = optText(obj.videoCountText);
  const aIsHandle = a !== undefined && a.startsWith('@');
  return {
    id,
    name: oneLine(optText(obj.title) || ''),
    avatar: bestThumb(obj.thumbnail),
    handle: aIsHandle ? a : undefined,
    subscribersText: aIsHandle ? b : a,
    videoCountText: aIsHandle ? undefined : b,
    description: optText(obj.descriptionSnippet),
  };
}

function parsePlaylistRenderer(r: unknown): PlaylistItem | null {
  if (!r || typeof r !== 'object' || isAd(r)) return null;
  const obj = r as Record<string, unknown>;
  const browseId = strAt(r, '/navigationEndpoint/browseEndpoint/browseId');
  const id =
    (typeof obj.playlistId === 'string' && obj.playlistId) ||
    (browseId && browseId.startsWith('VL') && browseId.length > 2 ? browseId.slice(2) : '');
  if (!id) return null;
  const thumb =
    bestThumb(getPath(r, '/thumbnails/0')) ||
    bestThumb(obj.thumbnail) ||
    bestThumb(getPath(r, '/thumbnailRenderer/playlistVideoThumbnailRenderer/thumbnail')) ||
    bestThumb(getPath(r, '/thumbnailRenderer/showCustomThumbnailRenderer/thumbnail'));
  const owner = obj.longBylineText || obj.shortBylineText;
  const bottomOverlay = find(obj.thumbnailOverlays, 'thumbnailOverlayBottomPanelRenderer') as Record<string, unknown> | undefined;
  return {
    id,
    title: oneLine(optText(obj.title) || ''),
    thumbnail: thumb,
    channelName: owner ? oneLine(text(owner)) : undefined,
    channelId: strAt(owner, '/runs/0/navigationEndpoint/browseEndpoint/browseId'),
    videoCountText:
      optText(obj.videoCountText) ||
      optText(obj.videoCountShortText) ||
      (bottomOverlay ? optText(bottomOverlay.text) : undefined) ||
      (typeof obj.videoCount === 'string' ? `${obj.videoCount} videos` : undefined),
    firstVideoId: strAt(r, '/navigationEndpoint/watchEndpoint/videoId'),
  };
}

const SKIP_KEYS = new Set([
  'frameworkUpdates', 'topbar', 'header', 'engagementPanels', 'playerOverlays',
  'menu', 'endScreen', 'onResponseReceivedCommands',
]);

function walkItems(v: unknown, page: Page): void {
  if (!v || typeof v !== 'object') return;
  if (Array.isArray(v)) {
    for (let i = 0; i < v.length; i++) walkItems(v[i], page);
    return;
  }
  const obj = v as Record<string, unknown>;
  const keys = Object.keys(obj);
  for (let i = 0; i < keys.length; i++) {
    const k = keys[i];
    if (AD_RENDERERS.has(k) || SKIP_KEYS.has(k)) continue;
    const c = obj[k];
    if (
      k === 'videoRenderer' ||
      k === 'videoCardRenderer' ||
      k === 'compactVideoRenderer' ||
      k === 'gridVideoRenderer' ||
      k === 'playlistVideoRenderer' ||
      k === 'playlistPanelVideoRenderer' ||
      k === 'videoWithContextRenderer'
    ) {
      const vi = parseVideoRenderer(c);
      if (vi) page.items.push({ kind: 'video', ...vi });
    } else if (k === 'reelItemRenderer') {
      const vi = parseReelItem(c);
      if (vi) page.items.push({ kind: 'video', ...vi });
    } else if (k === 'shortsLockupViewModel') {
      const vi = parseShortsLockup(c);
      if (vi) page.items.push({ kind: 'video', ...vi });
    } else if (k === 'tileRenderer') {
      const vi = parseTile(c);
      if (vi) page.items.push({ kind: 'video', ...vi });
    } else if (k === 'lockupViewModel') {
      const item = parseLockup(c);
      if (item) page.items.push(item);
    } else if (k === 'channelRenderer' || k === 'gridChannelRenderer') {
      const ch = parseChannelRenderer(c);
      if (ch) page.items.push({ kind: 'channel', ...ch });
    } else if (
      k === 'playlistRenderer' ||
      k === 'gridPlaylistRenderer' ||
      k === 'radioRenderer' ||
      k === 'compactPlaylistRenderer' ||
      k === 'gridShowRenderer'
    ) {
      const pl = parsePlaylistRenderer(c);
      if (pl) page.items.push({ kind: 'playlist', ...pl });
    } else if (k === 'nextContinuationData') {
      const tok = c && typeof c === 'object' ? (c as Record<string, unknown>).continuation : undefined;
      if (typeof tok === 'string' && tok) page.continuation = tok;
    } else if (k === 'continuationItemRenderer') {
      const tok = continuationToken(c);
      if (tok) page.continuation = tok;
    } else if (k === 'continuationItemViewModel') {
      const cmd = c && typeof c === 'object' ? (c as Record<string, unknown>).continuationCommand : undefined;
      if (cmd) {
        const tokens = findAll(cmd, 'token');
        const tok = tokens.find((t) => typeof t === 'string' && t.length > 0) as string | undefined;
        if (tok) page.continuation = tok;
      }
    } else {
      walkItems(c, page);
    }
  }
}

export function extractResumePercent(node: unknown): number | undefined {
  const resumeObj = find(node, 'thumbnailOverlayResumePlaybackRenderer') as Record<string, unknown> | undefined;
  if (resumeObj && resumeObj.percentDurationWatched !== undefined) {
    const n = Number(resumeObj.percentDurationWatched);
    if (Number.isFinite(n) && n >= 0 && n <= 100) return n;
  }
  const pbVm = find(node, 'thumbnailOverlayProgressBarViewModel') as Record<string, unknown> | undefined;
  if (pbVm && pbVm.startPercent !== undefined) {
    const n = Number(pbVm.startPercent);
    if (Number.isFinite(n) && n >= 0 && n <= 100) return n;
  }
  return undefined;
}

export function collectItems(v: unknown): Page {
  const page: Page = { items: [] };
  walkItems(v, page);
  return page;
}

function classifyShelfKind(title: string, items: FeedItem[]): ShelfItem['kind'] {
  const low = title.toLowerCase();
  if (low.indexOf('short') >= 0) return 'shorts';
  if (items.length > 0 && items.every((i) => i.kind === 'video' && i.isShort)) return 'shorts';
  if (items.length > 0 && items.every((i) => i.kind === 'channel')) return 'channels';
  if (items.length > 0 && items.every((i) => i.kind === 'playlist')) return 'playlists';
  if (items.length > 0 && items.every((i) => i.kind === 'video' && i.isLive)) return 'live';
  return 'videos';
}

function extractShelfFromNode(node: unknown, idx: number, out: ShelfItem[], seenShelves: Set<string>): void {
  if (!node || typeof node !== 'object') return;
  const obj = node as Record<string, unknown>;
  const shelf =
    (obj.shelfRenderer as Record<string, unknown> | undefined) ||
    (obj.reelShelfRenderer as Record<string, unknown> | undefined) ||
    (obj.horizontalListRenderer as Record<string, unknown> | undefined) ||
    (obj.richShelfRenderer as Record<string, unknown> | undefined) ||
    (obj.gridRenderer as Record<string, unknown> | undefined);

  if (shelf) {
    const title =
      oneLine(
        optText(shelf.title) ||
          optText(getPath(shelf, '/headerRenderer/shelfHeaderRenderer/title')) ||
          optText(getPath(shelf, '/headerRenderer/shelfHeaderRenderer/avatarLockup/avatarLockupRenderer/title')) ||
          optText(getPath(shelf, '/header/richShelfHeaderRenderer/title')) ||
          '',
      );
    const page = collectItems(shelf.content || shelf.items || shelf.contents || shelf);
    if (page.items.length > 0) {
      const firstId = page.items[0].id || String(idx);
      const dedupKey = `${title}|${firstId}|${page.items.length}`;
      if (!seenShelves.has(dedupKey)) {
        seenShelves.add(dedupKey);
        const shelfTitle = title || (page.items.every((x) => x.kind === 'video' && x.isShort) ? 'Shorts' : '');
        out.push({
          id: `shelf_${idx}_${firstId}`,
          title: shelfTitle,
          kind: classifyShelfKind(shelfTitle, page.items),
          items: page.items,
        });
      }
    }
    return;
  }

  // itemSectionRenderer / richSectionRenderer wrapping shelfRenderer or horizontal lists
  const wrapped =
    (obj.itemSectionRenderer as Record<string, unknown> | undefined) ||
    (obj.richSectionRenderer as Record<string, unknown> | undefined);
  if (wrapped) {
    if (wrapped.content && typeof wrapped.content === 'object') {
      extractShelfFromNode(wrapped.content, idx, out, seenShelves);
      return;
    }
    if (Array.isArray(wrapped.contents)) {
      const nestedBefore = out.length;
      for (let i = 0; i < wrapped.contents.length; i++) {
        extractShelfFromNode(wrapped.contents[i], idx * 100 + i, out, seenShelves);
      }
      if (out.length === nestedBefore) {
        const headerTitle = oneLine(optText(getPath(wrapped, '/header/itemSectionHeaderRenderer/title')) || '');
        const page = collectItems(wrapped.contents);
        if (page.items.length > 0) {
          out.push({
            id: `section_${idx}_${page.items[0].id}`,
            title: headerTitle,
            kind: classifyShelfKind(headerTitle, page.items),
            items: page.items,
          });
        }
      }
    }
  }
}

/**
 * Extracts structured horizontal TV shelves from BOTH TVHTML5_V7
 * (`sectionListRenderer.contents[].shelfRenderer` / `horizontalListRenderer` / `gridRenderer`)
 * and Web (`itemSectionRenderer` / `richSectionRenderer` / `reelShelfRenderer`).
 */
export function parseShelves(v: unknown): ShelfItem[] {
  const out: ShelfItem[] = [];
  const seen = new Set<string>();
  const sectionLists = findAll(v, 'sectionListRenderer') as Array<Record<string, unknown>>;
  for (let s = 0; s < sectionLists.length; s++) {
    const contents = Array.isArray(sectionLists[s].contents) ? (sectionLists[s].contents as unknown[]) : [];
    for (let i = 0; i < contents.length; i++) {
      extractShelfFromNode(contents[i], s * 1000 + i, out, seen);
    }
  }
  if (out.length === 0) {
    const richSections = findAll(v, 'richSectionRenderer');
    for (let i = 0; i < richSections.length; i++) {
      extractShelfFromNode({ richSectionRenderer: richSections[i] }, i, out, seen);
    }
    const directShelves = findAll(v, 'shelfRenderer');
    for (let i = 0; i < directShelves.length; i++) {
      extractShelfFromNode({ shelfRenderer: directShelves[i] }, 5000 + i, out, seen);
    }
  }
  return out;
}

function parseChips(v: unknown): ChipItem[] {
  const out: ChipItem[] = [];
  const viewModels = findAll(v, 'chipViewModel') as Array<Record<string, unknown>>;
  for (let i = 0; i < viewModels.length; i++) {
    const c = viewModels[i];
    const title = typeof c.text === 'string' ? c.text : optText(c.text) || '';
    if (!title) continue;
    const tokens = c.tapCommand ? findAll(c.tapCommand, 'token') : [];
    const token = tokens.find((t) => typeof t === 'string') as string | undefined;
    if (token) out.push({ title, token, selected: Boolean(c.selected) });
  }
  if (out.length === 0) {
    const oldChips = findAll(v, 'chipCloudChipRenderer') as Array<Record<string, unknown>>;
    for (let i = 0; i < oldChips.length; i++) {
      const c = oldChips[i];
      const title = optText(c.text) || '';
      if (!title) continue;
      const token = strAt(c, '/navigationEndpoint/continuationCommand/token');
      const params = strAt(c, '/navigationEndpoint/browseEndpoint/params');
      if (token || params) out.push({ title, token, params, selected: Boolean(c.isSelected) });
    }
  }
  return out;
}

// ───────────────────────── Search Filter Protobuf ─────────────────────────

export function encodeSearchFilter(filter?: SearchFilter): string | undefined {
  if (!filter) return undefined;
  const sort = filter.sort || 0;
  const date = filter.date || 0;
  const kind = filter.kind || 0;
  const duration = filter.duration || 0;
  const hasFilters =
    date > 0 || kind > 0 || duration > 0 ||
    filter.hd || filter.subtitles || filter.creativeCommons || filter.live || filter.fourK || filter.hdr;
  if (sort === 0 && !hasFilters) return undefined;

  const varint = (out: number[], val: number): void => {
    let v = val >>> 0;
    while (true) {
      const b = v & 0x7f;
      v >>>= 7;
      if (v === 0) {
        out.push(b);
        return;
      }
      out.push(b | 0x80);
    }
  };
  const field = (out: number[], num: number, val: number): void => {
    varint(out, num << 3);
    varint(out, val);
  };

  const inner: number[] = [];
  if (date > 0) field(inner, 1, date);
  if (kind > 0) field(inner, 2, kind);
  if (duration > 0) field(inner, 3, duration);
  if (filter.hd) field(inner, 4, 1);
  if (filter.subtitles) field(inner, 5, 1);
  if (filter.creativeCommons) field(inner, 6, 1);
  if (filter.live) field(inner, 8, 1);
  if (filter.fourK) field(inner, 14, 1);
  if (filter.hdr) field(inner, 25, 1);

  const out: number[] = [];
  if (sort > 0) field(out, 1, sort);
  if (inner.length > 0) {
    varint(out, (2 << 3) | 2);
    varint(out, inner.length);
    for (let i = 0; i < inner.length; i++) out.push(inner[i]);
  }
  return Buffer.from(out).toString('base64');
}

// Search is read-only. Keep one retry inside the app's 15s Luna timeout.
export async function requestSearch(
  body: Record<string, unknown>,
  send = call,
): Promise<Record<string, unknown>> {
  const start = Date.now();
  try {
    return await send('search', body);
  } catch (err) {
    const message = err instanceof Error ? err.message : '';
    const transient = /^(HTTP (500|502|503|504)\b|Request timeout)|ECONNRESET|EPIPE|socket hang up|ETIMEDOUT/.test(message);
    if (/^HTTP 4/.test(message) || !transient || Date.now() - start > 7500) throw err;
    await new Promise((resolve) => setTimeout(resolve, 350));
    return send('search', body);
  }
}

export async function search(query: string, filter?: SearchFilter, continuation?: string): Promise<Page> {
  if (continuation) {
    const r = await requestSearch({ continuation });
    const page = collectItems(r);
    const cmds = Array.isArray(r.onResponseReceivedCommands) ? r.onResponseReceivedCommands : [];
    for (let i = 0; i < cmds.length; i++) {
      const items = getPath(cmds[i], '/appendContinuationItemsAction/continuationItems');
      if (items) walkItems(items, page);
    }
    return page;
  }
  const body: Record<string, unknown> = { query };
  const sp = encodeSearchFilter(filter);
  if (sp) body.params = sp;
  const r = await requestSearch(body);
  return collectItems(r);
}

export function parseSuggestionsJsonp(raw: string): string[] {
  const start = raw.indexOf('(');
  const end = raw.lastIndexOf(')');
  if (start < 0 || end <= start) return [];
  try {
    const data = JSON.parse(raw.slice(start + 1, end)) as unknown[];
    const list = Array.isArray(data[1]) ? data[1] : [];
    const out: string[] = [];
    for (let i = 0; i < list.length; i++) {
      const entry = list[i];
      if (typeof entry === 'string') out.push(entry);
      else if (Array.isArray(entry) && typeof entry[0] === 'string') out.push(entry[0]);
    }
    return out;
  } catch {
    return [];
  }
}

export async function suggestions(query: string): Promise<string[]> {
  if (!query.trim()) return [];
  const { hl, gl } = region();
  const q = http.urlencode(query);
  try {
    const raw = await http.getText(
      `https://suggestqueries-clients6.youtube.com/complete/search?client=youtube&ds=yt&hl=${hl}&gl=${gl}&q=${q}`,
    );
    const res = parseSuggestionsJsonp(raw);
    if (res.length > 0) return res;
  } catch {
    // fallback
  }
  try {
    const data = await http.getJson<unknown[]>(
      `https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&hl=${hl}&gl=${gl}&q=${q}`,
    );
    return Array.isArray(data[1]) ? data[1].filter((x): x is string => typeof x === 'string') : [];
  } catch {
    return [];
  }
}

export async function browse(browseId: string, params?: string): Promise<Record<string, unknown>> {
  const body: Record<string, unknown> = { browseId };
  if (params) body.params = params;
  return call('browse', body);
}

export async function browseContinue(token: string, authed = false): Promise<Page> {
  const r = authed
    ? await auth.tvCall('browse', { continuation: token })
    : await call('browse', { continuation: token });
  return collectItems(r);
}

export async function explore(channelId: string): Promise<Page> {
  const r = await browse(channelId);
  return collectItems(r);
}

export async function accountHome(continuation?: string, params?: string): Promise<{
  items: FeedItem[];
  shelves: ShelfItem[];
  continuation?: string;
  chips: ChipItem[];
}> {
  const r = continuation
    ? await auth.tvCall('browse', { continuation })
    : await auth.tvCall('browse', { browseId: 'FEwhat_to_watch', params });
  const page = collectItems(r);
  const shelves = parseShelves(r);
  return { ...page, shelves, chips: parseChips(r) };
}

export async function accountSubscriptionsFeed(continuation?: string): Promise<{
  items: FeedItem[];
  videos: VideoItem[];
  continuation?: string;
}> {
  const r = continuation
    ? await auth.tvCall('browse', { continuation })
    : await auth.tvCall('browse', { browseId: 'FEsubscriptions' });
  const page = collectItems(r);
  const seen = new Set<string>();
  const videos: VideoItem[] = [];
  for (let i = 0; i < page.items.length; i++) {
    const it = page.items[i];
    if (it.kind === 'video' && !seen.has(it.id)) {
      seen.add(it.id);
      videos.push(it);
    }
  }
  return { items: page.items, videos, continuation: page.continuation };
}

export async function accountSubscribedChannels(): Promise<ChannelItem[]> {
  const channels: ChannelItem[] = [];
  const seen = new Set<string>();
  const push = (ch: ChannelItem) => {
    if (!ch.id || seen.has(ch.id)) return;
    seen.add(ch.id);
    channels.push(ch);
  };

  for (const browseId of ['FEsubscriptions', 'FEchannels']) {
    try {
      const r = await auth.tvCall('browse', { browseId });
      // Scan tabRenderer / pivotTabRenderer / channelRenderer / gridChannelRenderer / compactChannelRenderer
      const nodeKeys = ['channelRenderer', 'gridChannelRenderer', 'compactChannelRenderer'];
      for (let k = 0; k < nodeKeys.length; k++) {
        const list = findAll(r, nodeKeys[k]) as Array<Record<string, unknown>>;
        for (let i = 0; i < list.length; i++) {
          const parsed = parseChannelRenderer(list[i]);
          if (parsed) push(parsed);
        }
      }
      // TV pivot/tab entries referencing UC... channels
      const tabKeys = ['tabRenderer', 'pivotTabRenderer'];
      for (let k = 0; k < tabKeys.length; k++) {
        const tabs = findAll(r, tabKeys[k]) as Array<Record<string, unknown>>;
        for (let i = 0; i < tabs.length; i++) {
          const t = tabs[i];
          const bid = strAt(t, '/endpoint/browseEndpoint/browseId');
          const name = oneLine(optText(t.title) || '');
          if (bid && bid.startsWith('UC') && name) {
            push({ id: bid, name, avatar: bestThumb(t.thumbnail) });
          }
        }
      }
      // Fallback: extract distinct channels seen inside video/tile items
      const page = collectItems(r);
      for (let i = 0; i < page.items.length; i++) {
        const it = page.items[i];
        if (it.kind === 'channel') push(it);
        else if (it.kind === 'video' && it.channelId && it.channelName) {
          push({ id: it.channelId, name: it.channelName, avatar: it.channelAvatar });
        }
      }
    } catch {
      // continue to fallback browseId
    }
  }
  return channels;
}

export async function accountHistoryPage(continuation?: string, limit = 50): Promise<{
  entries: Array<{ video: VideoItem; watchedAt: number; progress: number; duration: number }>;
  continuation?: string;
}> {
  const r = continuation
    ? await auth.tvCall('browse', { continuation })
    : await auth.tvCall('browse', { browseId: 'FEhistory' });
  const page = collectItems(r);
  const entries: Array<{ video: VideoItem; watchedAt: number; progress: number; duration: number }> = [];
  const seen = new Set<string>();
  const nowTs = Math.floor(Date.now() / 1000);
  for (let i = 0; i < page.items.length && entries.length < limit; i++) {
    const it = page.items[i];
    if (it.kind !== 'video' || !seen.add(it.id)) continue;
    const duration = it.durationSecs || 0;
    const progress =
      it.resumePercent !== undefined && duration > 0
        ? Math.round((duration * it.resumePercent) / 100)
        : 0;
    entries.push({
      video: it,
      watchedAt: nowTs - i,
      progress,
      duration,
    });
  }
  return { entries, continuation: page.continuation };
}

export async function accountPlaylists(): Promise<PlaylistItem[]> {
  const out: PlaylistItem[] = [];
  const seen = new Set<string>();
  const push = (pl: PlaylistItem) => {
    if (!pl.id || seen.has(pl.id)) return;
    seen.add(pl.id);
    out.push(pl);
  };
  for (const browseId of ['FEplaylist_aggregation', 'FElibrary']) {
    try {
      const r = await auth.tvCall('browse', { browseId });
      const page = collectItems(r);
      for (let i = 0; i < page.items.length; i++) {
        const it = page.items[i];
        if (it.kind === 'playlist') push(it);
      }
      if (out.length > 0) break;
    } catch {
      // try fallback browseId
    }
  }
  return out;
}

export async function channelAvatar(channelId: string): Promise<string | undefined> {
  if (!channelId) return undefined;
  const r = await browse(channelId);
  return (
    smallThumb(getPath(r, '/metadata/channelMetadataRenderer/avatar')) ||
    smallThumb(getPath(r, '/header/pageHeaderRenderer/content/pageHeaderViewModel/image/decoratedAvatarViewModel/avatar/avatarViewModel/image')) ||
    bestThumb(getPath(r, '/header/c4TabbedHeaderRenderer/avatar'))
  );
}

export async function channelByName(name: string): Promise<{ id: string; avatar?: string } | null> {
  const q = name.trim();
  if (!q) return null;
  const page = await search(q, { kind: 2 });
  const want = q.toLowerCase();
  for (let i = 0; i < page.items.length; i++) {
    const it = page.items[i];
    if (it.kind === 'channel' && it.name.trim().toLowerCase() === want) {
      return { id: it.id, avatar: it.avatar };
    }
  }
  return null;
}

export function parseYoutubeUrl(input: string): { kind: 'video' | 'channel' | 'playlist'; id: string } | null {
  const s = input.trim();
  if (s.indexOf('youtu') < 0) return null;
  const getParam = (name: string): string | undefined => {
    const q = s.indexOf('?');
    if (q < 0) return undefined;
    const pairs = s.slice(q + 1).split('#')[0].split('&');
    for (let i = 0; i < pairs.length; i++) {
      const eq = pairs[i].indexOf('=');
      if (eq < 0) continue;
      if (pairs[i].slice(0, eq) === name) return pairs[i].slice(eq + 1);
    }
    return undefined;
  };
  const ytbe = s.indexOf('youtu.be/');
  if (ytbe >= 0) {
    const id = s.slice(ytbe + 9, ytbe + 20);
    if (isVideoId(id)) return { kind: 'video', id };
  }
  for (const marker of ['/shorts/', '/live/', '/embed/']) {
    const idx = s.indexOf(marker);
    if (idx >= 0) {
      const id = s.slice(idx + marker.length, idx + marker.length + 11);
      if (isVideoId(id)) return { kind: 'video', id };
    }
  }
  const v = getParam('v');
  if (v && isVideoId(v)) return { kind: 'video', id: v };
  const list = getParam('list');
  if (list && isBrowseId(list)) return { kind: 'playlist', id: list };
  const chIdx = s.indexOf('/channel/');
  if (chIdx >= 0) {
    const m = s.slice(chIdx + 9).match(/^([A-Za-z0-9_-]+)/);
    if (m && m[1].startsWith('UC') && isBrowseId(m[1])) return { kind: 'channel', id: m[1] };
  }
  return null;
}

export async function resolveUrl(url: string): Promise<{ kind: 'video' | 'channel' | 'playlist'; id: string }> {
  const local = parseYoutubeUrl(url);
  if (local) return local;
  const r = await call('navigation/resolve_url', { url });
  const ep = r.endpoint;
  const bid = strAt(ep, '/browseEndpoint/browseId');
  if (bid) {
    if (bid.startsWith('VL')) return { kind: 'playlist', id: bid.slice(2) };
    return { kind: 'channel', id: bid };
  }
  const vid = strAt(ep, '/watchEndpoint/videoId');
  if (vid) return { kind: 'video', id: vid };
  throw new Error('Could not resolve YouTube URL');
}

function tabKind(tab: unknown, title: string): string {
  const url = strAt(tab, '/endpoint/commandMetadata/webCommandMetadata/url');
  if (url) {
    const seg = url.split('?')[0].split('/').pop() || '';
    const low = seg.toLowerCase();
    if (low && !low.startsWith('@') && !low.startsWith('uc')) return low;
  }
  if (title === 'Home') return 'featured';
  if (title === 'Live') return 'streams';
  return title.toLowerCase();
}

export async function channel(
  channelId: string,
  tabParams?: string,
  continuation?: string,
): Promise<ChannelPage> {
  if (continuation) {
    const page = await browseContinue(continuation);
    return {
      info: { id: channelId, name: '' },
      tabs: [],
      sortChips: [],
      items: page.items,
      continuation: page.continuation,
    };
  }
  const r = await browse(channelId, tabParams);
  const info: ChannelItem = { id: channelId, name: '' };
  const md = getPath(r, '/metadata/channelMetadataRenderer') as Record<string, unknown> | undefined;
  if (md) {
    info.name = oneLine(typeof md.title === 'string' ? md.title : '');
    info.description = typeof md.description === 'string' ? md.description : undefined;
    info.avatar = bestThumb(md.avatar);
    if (typeof md.externalId === 'string') info.id = md.externalId;
    if (typeof md.vanityChannelUrl === 'string') info.handle = md.vanityChannelUrl.split('/').pop();
  }
  let banner: string | undefined;
  const ph = getPath(r, '/header/pageHeaderRenderer/content/pageHeaderViewModel');
  if (ph) {
    if (!info.name) info.name = oneLine(strAt(ph, '/title/dynamicTextViewModel/text/content') || '');
    if (!info.avatar) info.avatar = bestThumb(getPath(ph, '/image/decoratedAvatarViewModel/avatar/avatarViewModel/image'));
    banner = bestThumb(getPath(ph, '/banner/imageBannerViewModel/image'));
    const rows = getPath(ph, '/metadata/contentMetadataViewModel/metadataRows');
    if (Array.isArray(rows)) {
      for (let i = 0; i < rows.length; i++) {
        const parts = (rows[i] as Record<string, unknown>).metadataParts;
        if (!Array.isArray(parts)) continue;
        for (let j = 0; j < parts.length; j++) {
          const t = strAt(parts[j], '/text/content');
          if (!t) continue;
          const low = t.toLowerCase();
          if (t.startsWith('@')) info.handle = t;
          else if (low.indexOf('subscriber') >= 0 || low.indexOf('đăng ký') >= 0) info.subscribersText = t;
          else if (low.indexOf('video') >= 0) info.videoCountText = t;
        }
      }
    }
  } else {
    const c4 = getPath(r, '/header/c4TabbedHeaderRenderer') as Record<string, unknown> | undefined;
    if (c4) {
      banner = bestThumb(c4.banner);
      info.subscribersText = optText(c4.subscriberCountText);
    }
  }

  const tabs: ChannelTab[] = [];
  let page: Page = { items: [] };
  const sortChips: SortChip[] = [];
  const rawTabs = getPath(r, '/contents/twoColumnBrowseResultsRenderer/tabs');
  if (Array.isArray(rawTabs)) {
    for (let i = 0; i < rawTabs.length; i++) {
      const tr = (rawTabs[i] as Record<string, unknown>).tabRenderer || (rawTabs[i] as Record<string, unknown>).expandableTabRenderer;
      if (!tr || typeof tr !== 'object') continue;
      const trObj = tr as Record<string, unknown>;
      const title = typeof trObj.title === 'string' ? trObj.title : '';
      const selected = Boolean(trObj.selected);
      const params = strAt(tr, '/endpoint/browseEndpoint/params');
      if (selected && trObj.content) {
        page = collectItems(trObj.content);
        const chips = parseChips(trObj.content);
        for (let k = 0; k < chips.length; k++) {
          if (chips[k].token) {
            sortChips.push({ title: chips[k].title, token: chips[k].token!, selected: Boolean(chips[k].selected) });
          }
        }
      }
      if (title) tabs.push({ title, kind: tabKind(tr, title), params, selected });
    }
  }

  for (let i = 0; i < page.items.length; i++) {
    const it = page.items[i];
    if (it.kind === 'video') {
      if (!it.channelName) it.channelName = info.name;
      if (!it.channelId) it.channelId = info.id;
      if (!it.channelAvatar) it.channelAvatar = info.avatar;
    }
  }

  return { info, banner, tabs, sortChips, items: page.items, continuation: page.continuation };
}

export async function playlist(playlistId: string, continuation?: string): Promise<PlaylistPage> {
  if (continuation) {
    const page = await browseContinue(continuation);
    return {
      info: { id: playlistId, title: '' },
      videos: page.items.filter((i): i is { kind: 'video' } & VideoItem => i.kind === 'video'),
      continuation: page.continuation,
    };
  }
  const r = await browse(`VL${playlistId}`);
  const page = collectItems(r.contents || null);
  const info: PlaylistItem = { id: playlistId, title: '' };
  const md = getPath(r, '/metadata/playlistMetadataRenderer') as Record<string, unknown> | undefined;
  if (md && typeof md.title === 'string') info.title = md.title;
  let description: string | undefined;
  const ph = getPath(r, '/header/pageHeaderRenderer');
  if (ph) {
    if (!info.title) info.title = strAt(ph, '/pageTitle') || '';
    const descNode = find(ph, 'descriptionPreviewViewModel');
    description = strAt(descNode, '/description/content');
    const metaPartsLists = findAll(ph, 'metadataParts');
    for (let i = 0; i < metaPartsLists.length; i++) {
      const arr = metaPartsLists[i];
      if (!Array.isArray(arr)) continue;
      for (let j = 0; j < arr.length; j++) {
        const t = strAt(arr[j], '/text/content');
        if (!t) continue;
        if (t.toLowerCase().indexOf('video') >= 0) info.videoCountText = t;
        const be = find(arr[j], 'browseEndpoint') as Record<string, unknown> | undefined;
        if (be && typeof be.browseId === 'string' && be.browseId.startsWith('UC')) {
          info.channelId = be.browseId;
          info.channelName = t.replace(/^by\s+/i, '');
        }
      }
    }
  } else {
    const h = getPath(r, '/header/playlistHeaderRenderer') as Record<string, unknown> | undefined;
    if (h) {
      info.videoCountText = optText(h.numVideosText);
      info.channelName = optText(h.ownerText);
      description = optText(h.descriptionText);
    }
  }
  const videos = page.items.filter((i): i is { kind: 'video' } & VideoItem => i.kind === 'video');
  if (videos.length > 0) {
    info.thumbnail = videos[0].thumbnail;
    info.firstVideoId = videos[0].id;
  }
  return { info, description, videos, continuation: page.continuation };
}

export async function shortsFeed(continuation?: string, seed?: string): Promise<{ items: VideoItem[]; continuation?: string }> {
  let seq = continuation;
  if (!seq) {
    if (seed && isVideoId(seed)) {
      const raw = Buffer.concat([Buffer.from([0x0a, seed.length]), Buffer.from(seed, 'ascii')]);
      seq = raw.toString('base64').replace(/\+/g, '-').replace(/\//g, '_');
    } else {
      const r = await call('reel/reel_item_watch', {
        params: 'CA8%3D',
        disablePlayerResponse: true,
        inputType: 'REEL_WATCH_INPUT_TYPE_SEEDLESS',
      });
      const tok = typeof r.sequenceContinuation === 'string' ? r.sequenceContinuation : undefined;
      if (!tok) throw new Error('No shorts sequence continuation returned');
      const firstId = strAt(r, '/replacementEndpoint/reelWatchEndpoint/videoId');
      if (firstId) {
        return {
          items: [
            {
              id: firstId,
              title: '',
              channelName: '',
              thumbnail: defaultThumb(firstId),
              isLive: false,
              isShort: true,
              isUpcoming: false,
              isMembersOnly: false,
            },
          ],
          continuation: tok,
        };
      }
      seq = tok;
    }
  }
  const s = await call('reel/reel_watch_sequence', { sequenceParams: seq });
  const entries = Array.isArray(s.entries) ? s.entries : [];
  const seen = new Set<string>();
  const items: VideoItem[] = [];
  for (let i = 0; i < entries.length; i++) {
    const id = strAt(entries[i], '/command/reelWatchEndpoint/videoId');
    if (id && !seen.has(id)) {
      seen.add(id);
      items.push({
        id,
        title: '',
        channelName: '',
        thumbnail: defaultThumb(id),
        isLive: false,
        isShort: true,
        isUpcoming: false,
        isMembersOnly: false,
      });
    }
  }
  return {
    items,
    continuation: strAt(s, '/continuationEndpoint/continuationCommand/token'),
  };
}

export function chaptersFromDescription(desc: string): Chapter[] {
  const out: Chapter[] = [];
  const lines = desc.split(/\r?\n/);
  for (let i = 0; i < lines.length; i++) {
    const words = lines[i].trim().split(/\s+/);
    let tsIdx = -1;
    let secs = 0;
    for (let j = 0; j < words.length && j <= 1; j++) {
      const cleaned = words[j].replace(/^[()[\]\-]+|[()[\]\-]+$/g, '');
      if (cleaned.indexOf(':') >= 0) {
        const parsed = parseDuration(cleaned);
        if (parsed !== undefined) {
          tsIdx = j;
          secs = parsed;
          break;
        }
      }
    }
    if (tsIdx >= 0) {
      const title = words
        .filter((_, j) => j !== tsIdx)
        .join(' ')
        .replace(/^[-–:|\s]+/, '');
      out.push({ title, start: secs });
    }
  }
  return out.length >= 3 && out[0].start === 0 ? out : [];
}

function parseDescriptionLinks(attributed: Record<string, unknown>, content: string): DescriptionLink[] {
  const runs = Array.isArray(attributed.commandRuns) ? (attributed.commandRuns as Array<Record<string, unknown>>) : [];
  const links: DescriptionLink[] = [];
  for (let i = 0; i < runs.length; i++) {
    const run = runs[i];
    const start = Number(run.startIndex || 0);
    const len = Number(run.length || 0);
    if (!Number.isInteger(start) || !Number.isInteger(len) || start < 0 || len <= 0 || start + len > content.length) {
      continue;
    }
    const cmd = getPath(run, '/onTap/innertubeCommand') as Record<string, unknown> | undefined;
    if (!cmd) continue;
    let url: string | undefined;
    const watch = cmd.watchEndpoint as Record<string, unknown> | undefined;
    if (watch && typeof watch.videoId === 'string' && isVideoId(watch.videoId)) {
      url = `https://www.youtube.com/watch?v=${watch.videoId}`;
      if (typeof watch.playlistId === 'string' && isBrowseId(watch.playlistId)) url += `&list=${watch.playlistId}`;
      if (Number(watch.startTimeSeconds) > 0) url += `&t=${Math.floor(Number(watch.startTimeSeconds))}`;
    } else {
      const rawUrl = strAt(cmd, '/urlEndpoint/url');
      if (rawUrl) {
        let resolved = rawUrl;
        if (rawUrl.indexOf('youtube.com/redirect') >= 0 || rawUrl.startsWith('/redirect?')) {
          const m = rawUrl.match(/[?&]q=([^&]+)/);
          if (m) resolved = http.urldecode(m[1]);
        }
        if (resolved.startsWith('http://') || resolved.startsWith('https://')) url = resolved;
      } else {
        const bid = strAt(cmd, '/browseEndpoint/browseId');
        if (bid) {
          if (bid.startsWith('VL') && isBrowseId(bid.slice(2))) url = `https://www.youtube.com/playlist?list=${bid.slice(2)}`;
          else if (bid.startsWith('UC') && isBrowseId(bid)) url = `https://www.youtube.com/channel/${bid}`;
        }
      }
    }
    if (url) links.push({ start, end: start + len, url });
  }
  links.sort((a, b) => a.start - b.start);
  const nonOverlap: DescriptionLink[] = [];
  let cursor = 0;
  for (let i = 0; i < links.length; i++) {
    if (links[i].start < cursor) continue;
    nonOverlap.push(links[i]);
    cursor = links[i].end;
  }
  return nonOverlap;
}

export async function watchNext(videoId: string, playlistId?: string): Promise<WatchInfo> {
  const body: Record<string, unknown> = { videoId, contentCheckOk: true, racyCheckOk: true };
  if (playlistId) body.playlistId = playlistId;
  const r = await call('next', body);
  const w: WatchInfo = {
    id: videoId,
    title: '',
    viewsText: '',
    dateText: '',
    description: '',
    descriptionLinks: [],
    channel: { id: '', name: '' },
    chapters: [],
    heatmap: [],
    related: [],
    commentsSort: {},
    isLive: false,
  };

  const results = getPath(r, '/contents/twoColumnWatchNextResults');
  const primary = find(results, 'videoPrimaryInfoRenderer') as Record<string, unknown> | undefined;
  if (primary) {
    w.title = oneLine(optText(primary.title) || '');
    w.viewsText = text(getPath(primary, '/viewCount/videoViewCountRenderer/viewCount'));
    w.dateText = optText(primary.dateText) || '';
    w.isLive = Boolean(getPath(primary, '/viewCount/videoViewCountRenderer/isLive'));
    const likeVm = find(primary, 'likeButtonViewModel');
    w.likesText = strAt(find(likeVm, 'defaultButtonViewModel'), '/buttonViewModel/title');
  }

  const secondary = find(results, 'videoSecondaryInfoRenderer') as Record<string, unknown> | undefined;
  if (secondary) {
    const owner = getPath(secondary, '/owner/videoOwnerRenderer') as Record<string, unknown> | undefined;
    if (owner) {
      w.channel.name = oneLine(optText(owner.title) || strAt(owner, '/attributedTitle/content') || '');
      w.channel.id =
        strAt(owner, '/navigationEndpoint/browseEndpoint/browseId') ||
        strAt(owner, '/title/runs/0/navigationEndpoint/browseEndpoint/browseId') ||
        '';
      w.channel.avatar = bestThumb(owner.thumbnail);
      w.channel.subscribersText = optText(owner.subscriberCountText);
    }
    const attrDesc = secondary.attributedDescription as Record<string, unknown> | undefined;
    if (attrDesc && typeof attrDesc.content === 'string') {
      w.description = attrDesc.content;
      w.descriptionLinks = parseDescriptionLinks(attrDesc, attrDesc.content);
    } else {
      w.description = optText(secondary.description) || '';
    }
  }

  const sr = getPath(results, '/secondaryResults');
  if (sr) {
    const page = collectItems(sr);
    w.related = page.items;
    w.relatedContinuation = page.continuation;
  }

  const sections = findAll(results, 'itemSectionRenderer') as Array<Record<string, unknown>>;
  for (let i = 0; i < sections.length; i++) {
    if (sections[i].sectionIdentifier === 'comment-item-section') {
      w.commentsToken = continuationToken(getPath(sections[i], '/contents/0/continuationItemRenderer'));
    }
  }
  const sortMenu = find(r.engagementPanels, 'sortFilterSubMenuRenderer') as Record<string, unknown> | undefined;
  if (sortMenu && Array.isArray(sortMenu.subMenuItems)) {
    w.commentsSort = parseCommentSortTokens(sortMenu.subMenuItems);
  }
  const lc = find(r, 'liveChatRenderer') as Record<string, unknown> | undefined;
  if (lc && !lc.isReplay) {
    const first = strAt(lc, '/continuations/0/reloadContinuationData/continuation');
    if (first) w.liveChat = { top: first, all: first.replace('ggEMCAQY', 'ggEMCAEY') };
  }
  const cnt = find(results, 'commentsEntryPointHeaderRenderer') as Record<string, unknown> | undefined;
  if (cnt) w.commentCountText = optText(cnt.commentCount);

  // Chapters
  const chRenderers = findAll(r, 'chapterRenderer') as Array<Record<string, unknown>>;
  const chapters: Chapter[] = [];
  for (let i = 0; i < chRenderers.length; i++) {
    const c = chRenderers[i];
    chapters.push({
      title: optText(c.title) || '',
      start: (Number(c.timeRangeStartMillis) || 0) / 1000,
      thumbnail: bestThumb(c.thumbnail),
    });
  }
  if (chapters.length === 0) {
    const markers = findAll(r, 'macroMarkersListItemRenderer') as Array<Record<string, unknown>>;
    const seenStarts = new Set<number>();
    for (let i = 0; i < markers.length; i++) {
      const m = markers[i];
      const td = optText(m.timeDescription);
      const start = td ? parseDuration(td) : undefined;
      if (start !== undefined && !seenStarts.has(start)) {
        seenStarts.add(start);
        chapters.push({
          title: optText(m.title) || '',
          start,
          thumbnail: bestThumb(m.thumbnail),
        });
      }
    }
    chapters.sort((a, b) => a.start - b.start);
  }
  w.chapters = chapters.length > 0 ? chapters : chaptersFromDescription(w.description);

  // Heatmap ("Most replayed")
  const lists = findAll(r, 'macroMarkersListEntity') as Array<Record<string, unknown>>;
  for (let i = 0; i < lists.length; i++) {
    if (strAt(lists[i], '/markersList/markerType') !== 'MARKER_TYPE_HEATMAP') continue;
    const ms = getPath(lists[i], '/markersList/markers');
    if (Array.isArray(ms)) {
      const heatmap: HeatmapPoint[] = [];
      for (let j = 0; j < ms.length; j++) {
        const m = ms[j] as Record<string, unknown>;
        heatmap.push({
          start: (Number(m.startMillis) || 0) / 1000,
          duration: (Number(m.durationMillis) || 0) / 1000,
          intensity: Number(m.intensityScoreNormalized) || 0,
        });
      }
      w.heatmap = heatmap;
    }
    break;
  }

  // Playlist panel
  const pl = getPath(results, '/playlist/playlist') as Record<string, unknown> | undefined;
  if (pl) {
    const page = collectItems(pl.contents || null);
    w.playlist = {
      id: typeof pl.playlistId === 'string' ? pl.playlistId : '',
      title: typeof pl.title === 'string' ? pl.title : '',
      items: page.items.filter((i): i is { kind: 'video' } & VideoItem => i.kind === 'video'),
    };
  }

  return w;
}

export async function watchPage(videoId: string, playlistId?: string): Promise<WatchInfo> {
  const w = await watchNext(videoId, playlistId);
  if (w.related.length === 0 && w.channel.id) {
    try {
      const uploads = await channel(w.channel.id, VIDEOS_TAB);
      w.related = uploads.items.filter((i) => !(i.kind === 'video' && i.id === videoId));
    } catch {
      // ignore fallback error
    }
  }
  return w;
}

export async function relatedContinue(continuation: string): Promise<Page> {
  const r = await call('next', { continuation });
  return collectItems(r);
}

// ───────────────────────── Comments ─────────────────────────

/**
 * W11: Extracts YouTube's actual server comment sort tokens (Top, Timed, Newest)
 * across English and Vietnamese labels, never relying solely on array index.
 */
export function parseCommentSortTokens(subItems: unknown): {
  top?: string;
  timed?: string;
  newest?: string;
} {
  const out: { top?: string; timed?: string; newest?: string } = {};
  if (!Array.isArray(subItems)) return out;

  for (let i = 0; i < subItems.length; i++) {
    const item = subItems[i];
    const token = strAt(item, '/serviceEndpoint/continuationCommand/token');
    if (!token) continue;
    const rawTitle = (strAt(item, '/title') || optText(getPath(item, '/title')) || '').toLowerCase();
    if (
      rawTitle.indexOf('timed') >= 0 ||
      rawTitle.indexOf('time') >= 0 ||
      rawTitle.indexOf('thời gian') >= 0 ||
      rawTitle.indexOf('phát lại') >= 0
    ) {
      if (!out.timed) out.timed = token;
    } else if (
      rawTitle.indexOf('newest') >= 0 ||
      rawTitle.indexOf('latest') >= 0 ||
      rawTitle.indexOf('recent') >= 0 ||
      rawTitle.indexOf('mới nhất') >= 0
    ) {
      if (!out.newest) out.newest = token;
    } else if (
      rawTitle.indexOf('top') >= 0 ||
      rawTitle.indexOf('hàng đầu') >= 0 ||
      rawTitle.indexOf('phổ biến') >= 0
    ) {
      if (!out.top) out.top = token;
    } else if (!out.top && i === 0) {
      out.top = token;
    } else if (!out.newest && i === subItems.length - 1) {
      out.newest = token;
    } else if (!out.timed) {
      out.timed = token;
    }
  }
  return out;
}

function parseCommentsResponse(r: Record<string, unknown>): CommentPage {
  const page: CommentPage = { comments: [] };
  const payloads = new Map<string, Record<string, unknown>>();
  const toolbarStates = new Map<string, Record<string, unknown>>();
  const surfaces = new Map<string, Record<string, unknown>>();

  const muts = getPath(r, '/frameworkUpdates/entityBatchUpdate/mutations');
  if (Array.isArray(muts)) {
    for (let i = 0; i < muts.length; i++) {
      const m = muts[i] as Record<string, unknown>;
      const key = typeof m.entityKey === 'string' ? m.entityKey : '';
      const p = m.payload as Record<string, unknown> | undefined;
      if (!key || !p) continue;
      if (p.commentEntityPayload) payloads.set(key, p.commentEntityPayload as Record<string, unknown>);
      else if (p.engagementToolbarStateEntityPayload) {
        toolbarStates.set(key, p.engagementToolbarStateEntityPayload as Record<string, unknown>);
      } else if (p.commentSurfaceEntityPayload) {
        surfaces.set(key, p.commentSurfaceEntityPayload as Record<string, unknown>);
      }
    }
  }

  const lists: Array<Record<string, unknown>> = [];
  for (const rootKey of ['onResponseReceivedEndpoints', 'onResponseReceivedActions']) {
    const arr = r[rootKey];
    if (!Array.isArray(arr)) continue;
    for (let i = 0; i < arr.length; i++) {
      for (const actKey of ['reloadContinuationItemsCommand', 'appendContinuationItemsAction']) {
        const items = getPath(arr[i], `/${actKey}/continuationItems`);
        if (Array.isArray(items)) {
          for (let j = 0; j < items.length; j++) lists.push(items[j] as Record<string, unknown>);
        }
      }
    }
  }

  for (let i = 0; i < lists.length; i++) {
    const it = lists[i];
    const header = it.commentsHeaderRenderer as Record<string, unknown> | undefined;
    if (header) {
      page.countText = optText(header.countText);
      const subItems = getPath(header, '/sortMenu/sortFilterSubMenuRenderer/subMenuItems');
      if (Array.isArray(subItems)) {
        const sorted = parseCommentSortTokens(subItems);
        page.sortTopToken = sorted.top;
        page.sortTimedToken = sorted.timed;
        page.sortNewToken = sorted.newest;
      }
    }
    const thread = it.commentThreadRenderer as Record<string, unknown> | undefined;
    const vmWrap = thread ? (thread.commentViewModel as Record<string, unknown> | undefined) : (it.commentViewModel as Record<string, unknown> | undefined);
    const vm = vmWrap && vmWrap.commentViewModel ? (vmWrap.commentViewModel as Record<string, unknown>) : vmWrap;
    if (vm) {
      const cKey = typeof vm.commentKey === 'string' ? vm.commentKey : '';
      const p = payloads.get(cKey);
      if (p) {
        const props = (p.properties || {}) as Record<string, unknown>;
        const author = (p.author || {}) as Record<string, unknown>;
        const toolbar = (p.toolbar || {}) as Record<string, unknown>;
        const stKey = typeof vm.toolbarStateKey === 'string' ? vm.toolbarStateKey : '';
        const st = toolbarStates.get(stKey);
        const heartState = st && typeof st.heartState === 'string' ? st.heartState : '';
        const hearted = heartState.indexOf('HEARTED') >= 0 && heartState.indexOf('UNHEARTED') < 0;
        const surfKey = typeof vm.commentSurfaceKey === 'string' ? vm.commentSurfaceKey : '';
        const surf = surfaces.get(surfKey);
        const imgAtt = surf ? getPath(surf, '/imageAttachmentViewModel/commentImageAttachmentViewModel') : undefined;
        const imgUrl = strAt(imgAtt, '/image/sources/0/url');
        const imgRatio = Number(imgAtt && (imgAtt as Record<string, unknown>).aspectRatio) || 1;
        const replyContents = thread ? getPath(thread, '/replies/commentRepliesRenderer/contents') : undefined;
        let repliesToken: string | undefined;
        if (Array.isArray(replyContents)) {
          const contNode = replyContents.find((x) => (x as Record<string, unknown>).continuationItemRenderer) as Record<string, unknown> | undefined;
          if (contNode) repliesToken = continuationToken(contNode.continuationItemRenderer);
        }

        const item: CommentItem = {
          id: typeof props.commentId === 'string' ? props.commentId : '',
          author: typeof author.displayName === 'string' ? author.displayName : '',
          authorId: typeof author.channelId === 'string' ? author.channelId : undefined,
          authorAvatar: typeof author.avatarThumbnailUrl === 'string' ? author.avatarThumbnailUrl : undefined,
          text: strAt(props, '/content/content') || '',
          published: typeof props.publishedTime === 'string' ? props.publishedTime : '',
          likes: (typeof toolbar.likeCountNotliked === 'string' ? toolbar.likeCountNotliked : '').trim(),
          replyCount: typeof toolbar.replyCount === 'string' ? toolbar.replyCount : '',
          repliesToken,
          isCreator: Boolean(author.isCreator),
          isVerified: Boolean(author.isVerified),
          isPinned: vm.pinnedText !== undefined,
          hearted,
          emojis: [],
          ...(imgUrl ? { image: { url: imgUrl, aspectRatio: Math.max(0.2, Math.min(5, imgRatio)) } } : {}),
        };
        page.comments.push(item);
      }
    }
    if (it.continuationItemRenderer) {
      const tok = continuationToken(it.continuationItemRenderer);
      if (tok) page.continuation = tok;
    }
  }
  return page;
}

export async function comments(continuation: string): Promise<CommentPage> {
  const r = await call('next', { continuation });
  return parseCommentsResponse(r);
}

// ───────────────────────── Live Chat ─────────────────────────

function chatText(msg: unknown): string {
  if (!msg || typeof msg !== 'object') return '';
  const runs = (msg as Record<string, unknown>).runs;
  if (!Array.isArray(runs)) return text(msg);
  let out = '';
  for (let i = 0; i < runs.length; i++) {
    const r = runs[i] as Record<string, unknown>;
    if (typeof r.text === 'string') out += r.text;
    else if (r.emoji && typeof r.emoji === 'object') {
      const e = r.emoji as Record<string, unknown>;
      out += e.isCustomEmoji ? strAt(e, '/shortcuts/0') || '' : typeof e.emojiId === 'string' ? e.emojiId : '';
    }
  }
  return out;
}

export async function liveChat(continuation: string): Promise<ChatBatch> {
  const r = await call('live_chat/get_live_chat', { continuation });
  const c = getPath(r, '/continuationContents/liveChatContinuation') as Record<string, unknown> | undefined;
  if (!c) throw new Error('Live chat has ended');
  const messages: ChatMessage[] = [];
  const actions = Array.isArray(c.actions) ? c.actions : [];
  for (let i = 0; i < actions.length; i++) {
    const item = getPath(actions[i], '/addChatItemAction/item') as Record<string, unknown> | undefined;
    if (!item) continue;
    const paidR = item.liveChatPaidMessageRenderer as Record<string, unknown> | undefined;
    const msgR = (item.liveChatTextMessageRenderer as Record<string, unknown> | undefined) || paidR;
    if (!msgR) continue;
    let role: ChatRole = 'viewer';
    let verified = false;
    const badges = Array.isArray(msgR.authorBadges) ? msgR.authorBadges : [];
    for (let j = 0; j < badges.length; j++) {
      const b = ((badges[j] as Record<string, unknown>).liveChatAuthorBadgeRenderer || badges[j]) as Record<string, unknown>;
      const iconType = strAt(b, '/icon/iconType');
      if (iconType === 'OWNER') role = 'owner';
      else if (iconType === 'MODERATOR' && role !== 'owner') role = 'moderator';
      else if (iconType === 'VERIFIED') verified = true;
      else if (!iconType && b.customThumbnail && role === 'viewer') role = 'member';
    }
    messages.push({
      id: typeof msgR.id === 'string' ? msgR.id : '',
      author: optText(msgR.authorName) || '',
      authorPhoto: bestThumb(msgR.authorPhoto),
      text: chatText(msgR.message),
      role,
      verified,
      ...(paidR ? { paid: optText(paidR.purchaseAmountText) } : {}),
    });
  }
  const cont0 = getPath(c, '/continuations/0') as Record<string, unknown> | undefined;
  const contVal = cont0 ? (Object.values(cont0)[0] as Record<string, unknown> | undefined) : undefined;
  return {
    messages,
    next: contVal && typeof contVal.continuation === 'string' ? contVal.continuation : undefined,
    timeoutMs: (contVal && Number(contVal.timeoutMs)) || 5000,
  };
}
