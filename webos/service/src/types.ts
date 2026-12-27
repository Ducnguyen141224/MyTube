export interface VideoItem {
  id: string;
  title: string;
  channelName: string;
  channelId?: string;
  channelAvatar?: string;
  thumbnail: string;
  compactThumbnail?: string;
  durationText?: string;
  durationSecs?: number;
  viewsText?: string;
  publishedText?: string;
  publishedTs?: number;
  descriptionSnippet?: string;
  resumePercent?: number;
  isLive: boolean;
  isShort: boolean;
  isUpcoming: boolean;
  playlistId?: string;
  isMembersOnly: boolean;
  feedbackToken?: string;
}

export interface ChannelItem {
  id: string;
  name: string;
  avatar?: string;
  handle?: string;
  subscribersText?: string;
  videoCountText?: string;
  description?: string;
}

export interface PlaylistItem {
  id: string;
  title: string;
  thumbnail?: string;
  channelName?: string;
  channelId?: string;
  videoCountText?: string;
  firstVideoId?: string;
}

export type FeedItem =
  | ({ kind: 'video' } & VideoItem)
  | ({ kind: 'channel' } & ChannelItem)
  | ({ kind: 'playlist' } & PlaylistItem);

export interface ShelfItem {
  id: string;
  title: string;
  kind?: 'videos' | 'shorts' | 'live' | 'channels' | 'playlists';
  items: FeedItem[];
}

export interface Page {
  items: FeedItem[];
  shelves?: ShelfItem[];
  continuation?: string;
}

export interface ChipItem {
  title: string;
  params?: string;
  token?: string;
  selected?: boolean;
}

export interface Chapter {
  title: string;
  start: number;
  thumbnail?: string;
}

export interface HeatmapPoint {
  start: number;
  duration: number;
  intensity: number;
}

export interface DescriptionLink {
  start: number;
  end: number;
  url: string;
}

export interface WatchPlaylist {
  id: string;
  title: string;
  items: VideoItem[];
}

export interface WatchInfo {
  id: string;
  title: string;
  viewsText: string;
  dateText: string;
  likesText?: string;
  description: string;
  descriptionLinks: DescriptionLink[];
  channel: ChannelItem;
  chapters: Chapter[];
  heatmap: HeatmapPoint[];
  related: FeedItem[];
  relatedContinuation?: string;
  commentsToken?: string;
  commentsSort: { top?: string; timed?: string; newest?: string };
  commentCountText?: string;
  isLive: boolean;
  liveChat?: { top: string; all: string };
  playlist?: WatchPlaylist;
}

export interface CommentItem {
  id: string;
  author: string;
  authorId?: string;
  authorAvatar?: string;
  text: string;
  published: string;
  likes: string;
  replyCount: string;
  repliesToken?: string;
  isCreator: boolean;
  isVerified: boolean;
  isPinned: boolean;
  hearted: boolean;
  emojis: Array<{ code: string; url: string }>;
  image?: { url: string; aspectRatio: number };
}

export interface CommentPage {
  comments: CommentItem[];
  continuation?: string;
  countText?: string;
  sortTopToken?: string;
  sortTimedToken?: string;
  sortNewToken?: string;
}

export interface ChannelTab {
  title: string;
  kind: string;
  params?: string;
  selected: boolean;
}

export interface SortChip {
  title: string;
  token: string;
  selected: boolean;
}

export interface ChannelPage {
  info: ChannelItem;
  banner?: string;
  tabs: ChannelTab[];
  sortChips: SortChip[];
  items: FeedItem[];
  continuation?: string;
}

export interface PlaylistPage {
  info: PlaylistItem;
  description?: string;
  videos: VideoItem[];
  continuation?: string;
}

export interface StreamFormat {
  itag: number;
  url: string;
  mime: string;
  codecs: string;
  bitrate: number;
  width: number;
  height: number;
  fps: number;
  qualityLabel: string;
  audioTrackId?: string;
  audioLanguage?: string;
  audioDefault: boolean;
  isAutoDubbed?: boolean;
  contentLength?: number;
  isAudio: boolean;
  isMuxed: boolean;
  initRange?: [number, number];
  indexRange?: [number, number];
  colorInfo?: {
    primaries?: string;
    transferCharacteristics?: string;
    matrixCoefficients?: string;
  };
  xtags?: string;
}

export interface CaptionTrack {
  lang: string;
  name: string;
  url: string;
  json3Url?: string;
  srv3Url?: string;
  auto: boolean;
  proxyUrl?: string;
}

export interface Storyboard {
  urlTemplate: string;
  width: number;
  height: number;
  count: number;
  cols: number;
  rows: number;
  intervalMs: number;
}

export interface EndScreenTarget {
  kind: 'video' | 'playlist' | 'channel';
  id: string;
  playlistId?: string;
  videoId?: string;
}

export interface EndScreenElement {
  style: string;
  title: string;
  image?: string;
  left: number;
  top: number;
  width: number;
  aspectRatio: number;
  startSecs: number;
  endSecs: number;
  target: EndScreenTarget;
}

export interface StreamInfo {
  id: string;
  title: string;
  author: string;
  channelId: string;
  lengthSecs: number;
  viewCount?: number;
  description: string;
  isLive: boolean;
  hlsUrl?: string;
  video: StreamFormat[];
  audio: StreamFormat[];
  muxed: StreamFormat[];
  captions: CaptionTrack[];
  originalLanguage?: string;
  defaultCaptionIndex?: number;
  storyboard?: Storyboard;
  loudnessDb?: number;
  source: string;
  hlsOnly: boolean;
  endscreen: EndScreenElement[];
}

export type ChatRole = 'viewer' | 'member' | 'moderator' | 'owner';

export interface ChatMessage {
  id: string;
  author: string;
  authorPhoto?: string;
  text: string;
  role: ChatRole;
  verified: boolean;
  paid?: string;
}

export interface ChatBatch {
  messages: ChatMessage[];
  next?: string;
  timeoutMs: number;
}

export interface SearchFilter {
  sort?: number; // 0 relevance, 1 rating, 2 upload date, 3 view count
  date?: number; // 0 any, 1 hour, 2 today, 3 week, 4 month, 5 year
  kind?: number; // 0 any, 1 video, 2 channel, 3 playlist, 4 movie
  duration?: number; // 0 any, 1 short (<4m), 2 long (>20m), 3 medium (4-20m)
  hd?: boolean;
  subtitles?: boolean;
  creativeCommons?: boolean;
  live?: boolean;
  fourK?: boolean;
  hdr?: boolean;
}

export interface SponsorSegment {
  category: string;
  action: string;
  start: number;
  end: number;
  uuid: string;
  color: string;
  name: string;
}

export interface DeArrowBranding {
  title?: string;
  thumbnailTime?: number;
  thumbnailUrl?: string;
}

export interface RydVotes {
  likes: number;
  dislikes: number;
  views: number;
  rating: number;
}

export interface SbUserInfo {
  userName: string;
  segments: number;
  views: number;
  minutesSaved: number;
  reputation: number;
  warnings: number;
  vip: boolean;
}

export interface AccountInfo {
  name: string;
  handle?: string;
  avatar?: string;
}

export interface BlockedChannel {
  id: string;
  name: string;
}

export interface Subscription {
  channelId: string;
  name: string;
  avatar?: string;
  addedAt: number;
}

export interface HistoryEntry {
  video: VideoItem;
  watchedAt: number;
  progress: number;
  duration: number;
}

export interface LocalPlaylist {
  id: string;
  name: string;
  system?: 'watch_later' | 'favorites' | 'liked';
  createdAt: number;
  videos: VideoItem[];
}

export type SponsorActionMode = 'skip' | 'mute' | 'ask' | 'show' | 'off';

export interface Settings {
  language: string;
  region: string;
  accentColor: string;
  oledBlack: boolean;
  lowRamMode: boolean;
  ambientGlow: boolean;
  proxy: string;
  ipv4Only: boolean;
  streamBackend: 'auto' | 'visionos' | 'android_vr' | 'tv' | 'ios';
  codecPref: 'auto' | 'av1' | 'vp9' | 'h264';
  maxQuality: number;
  enhancedBitrate: boolean;
  originalAudio: boolean;
  originalVideoTitles: boolean;
  historyEnabled: boolean;
  reportWatchHistory: boolean;
  feedSource: 'innertube' | 'rss';
  feedIncludeShorts: boolean;
  feedIncludeLive: boolean;
  hideShorts: boolean;
  hideUpcoming: boolean;
  hideLive: boolean;
  dearrowEnabled: boolean;
  rydEnabled: boolean;
  sponsorBlockEnabled: boolean;
  sponsorBlockServer: string;
  sponsorBlockUserId: string;
  sponsorCategories: Record<string, SponsorActionMode>;
  blockedChannels: BlockedChannel[];
  blockedKeywords: string[];
  oauthClientId: string;
  oauthClientSecret: string;
  updateRepo?: string;
  sleepTimerMins: number;
  autoplay: boolean;
  captionsAutoEnable: boolean;
  captionsLang: string;
  captionsScale: number;
  captionsBgOpacity: number;
}

export interface ImportReport {
  subscriptions: number;
  history: number;
  playlists: number;
  playlistVideos: number;
}

export interface BackupPayload {
  mytube: string;
  exportedAt: number;
  settings: Settings;
  subscriptions: Subscription[];
  history: HistoryEntry[];
  playlists: LocalPlaylist[];
  searchHistory: string[];
}

export interface CastVideoEvent {
  videoId: string;
  startSec?: number;
  playlistId?: string;
  receivedAt: number;
}

export interface UpdateCheckResult {
  configured: boolean;
  currentVersion: string;
  latestVersion?: string;
  hasUpdate: boolean;
  changelog?: string;
  releaseUrl?: string;
  publishedAt?: string;
  installMode: 'store_or_devmode';
  canSelfInstall: false;
  throttled?: boolean;
  reason: string;
}

export type LunaResponse<T = Record<string, unknown>> =
  | ({ returnValue: true } & T)
  | { returnValue: false; errorCode: number; errorText: string };
