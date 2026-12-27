/**
 * YouTube account WatchReporter: sends playback & watchtime pings at
 * 0s (start), 10s, 20s, 30s, 40s, every 40s thereafter, on pause, and on end.
 * Uses `maxRedirects: 0` so Authorization headers are never leaked across redirects.
 */
import crypto from 'crypto';
import * as auth from './auth';
import * as ejs from './ejs';
import * as http from './http';
import { strAt } from './jsonParse';
import { LruCache } from './lru';
import { store } from './store';
import { TV5_VERSION, tvPlayerResponse } from './streams';
import { VideoItem } from './types';

interface ActiveReport {
  videoId: string;
  playbackUrl: string;
  watchtimeUrl: string;
  cpn: string;
  token: string;
  lastSentPos: number;
  lastMark: number;
  lengthSec: number;
}

const REPORT_MARKS = [10, 20, 30, 40];

function makeCpn(): string {
  const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_';
  const buf = crypto.randomBytes(16);
  let out = '';
  for (let i = 0; i < 16; i++) out += chars[buf[i] % chars.length];
  return out;
}

function appendParams(base: string, params: Record<string, string>): string {
  const sep = base.indexOf('?') >= 0 ? '&' : '?';
  const parts = Object.keys(params).map((k) => `${http.urlencode(k)}=${http.urlencode(params[k])}`);
  return `${base}${sep}${parts.join('&')}`;
}

export class WatchReporter {
  private active: ActiveReport | null = null;
  private readonly knownVideos = new LruCache<string, VideoItem>(64);

  /**
   * W08: Cache lightweight video metadata from watch/streams so reportWatch calls
   * without an inline `video` payload still save local watch history reliably.
   */
  rememberVideo(video: VideoItem): void {
    if (!video || !video.id) return;
    const prev = this.knownVideos.get(video.id);
    this.knownVideos.set(video.id, {
      ...(prev || {}),
      ...video,
      title: video.title || (prev ? prev.title : ''),
      channelName: video.channelName || (prev ? prev.channelName : ''),
      thumbnail: video.thumbnail || (prev ? prev.thumbnail : `https://i.ytimg.com/vi/${video.id}/hqdefault.jpg`),
    });
  }

  private resolveVideoForHistory(videoId: string, provided?: VideoItem, durationSec = 0): VideoItem | null {
    if (provided && provided.id) {
      this.rememberVideo(provided);
      return this.knownVideos.get(provided.id) || provided;
    }
    const cached = this.knownVideos.get(videoId);
    if (cached) return cached;
    const existing = store.getHistory('', 200).find((e) => e.video.id === videoId);
    if (existing) return existing.video;
    return {
      id: videoId,
      title: videoId,
      channelName: '',
      thumbnail: `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`,
      durationSecs: durationSec > 0 ? Math.floor(durationSec) : undefined,
      isLive: false,
      isShort: false,
      isUpcoming: false,
      isMembersOnly: false,
    };
  }

  private shouldReport(): boolean {
    return !store.isIncognito() && store.getSettings().reportWatchHistory && auth.isSignedIn();
  }

  private async ensureSession(videoId: string, durationSec: number): Promise<ActiveReport | null> {
    if (!this.shouldReport()) return null;
    if (this.active && this.active.videoId === videoId) return this.active;
    const token = await auth.getAccessToken();
    if (!token) return null;
    try {
      const sts = await ejs.getPlayer().then((p) => p.sts).catch(() => undefined);
      const r = await tvPlayerResponse(videoId, token, sts);
      const playbackUrl = strAt(r, '/playbackTracking/videostatsPlaybackUrl/baseUrl');
      const watchtimeUrl = strAt(r, '/playbackTracking/videostatsWatchtimeUrl/baseUrl');
      if (!playbackUrl || !watchtimeUrl) return null;
      const len = Number(strAt(r, '/videoDetails/lengthSeconds')) || durationSec || 0;
      const session: ActiveReport = {
        videoId,
        playbackUrl,
        watchtimeUrl,
        cpn: makeCpn(),
        token,
        lastSentPos: 0,
        lastMark: 0,
        lengthSec: len,
      };
      this.active = session;
      return session;
    } catch {
      return null;
    }
  }

  async report(
    action: 'start' | 'tick' | 'pause' | 'end',
    videoId: string,
    positionSec = 0,
    durationSec = 0,
    video?: VideoItem,
  ): Promise<{ reported: boolean; savedLocal: boolean }> {
    let savedLocal = false;
    const resolvedVideo = this.resolveVideoForHistory(videoId, video, durationSec);
    if (resolvedVideo && resolvedVideo.id) {
      savedLocal = store.recordHistory(resolvedVideo, positionSec, durationSec);
    }

    if (!this.shouldReport()) {
      if (action === 'end') this.active = null;
      return { reported: false, savedLocal };
    }

    const session = await this.ensureSession(videoId, durationSec);
    if (!session) return { reported: false, savedLocal };

    const pos = Math.max(0, positionSec);
    const common: Record<string, string> = {
      ns: 'yt',
      el: 'detailpage',
      cpn: session.cpn,
      docid: session.videoId,
      ver: '2',
      cmt: pos.toFixed(3),
      state: action === 'pause' ? 'paused' : action === 'end' ? 'ended' : 'playing',
      volume: '100',
      muted: '0',
      c: 'TVHTML5',
      cver: TV5_VERSION,
      cplatform: 'TV',
    };
    if (session.lengthSec > 0) common.len = String(Math.floor(session.lengthSec));

    let reported = false;
    try {
      if (action === 'start') {
        const url = appendParams(session.playbackUrl, { ...common, rtn: '0' });
        const status = await http.trackingStatus(url, { Authorization: `Bearer ${session.token}` });
        reported = status >= 200 && status < 400;
        session.lastSentPos = pos;
      } else if (action === 'tick') {
        const hitFixedMark = REPORT_MARKS.find((m) => session.lastMark < m && pos >= m);
        const hitRepeat = session.lastMark >= 40 && pos - session.lastSentPos >= 40;
        if (hitFixedMark || hitRepeat) {
          const url = appendParams(session.watchtimeUrl, {
            ...common,
            st: session.lastSentPos.toFixed(3),
            et: pos.toFixed(3),
            final: '0',
          });
          const status = await http.trackingStatus(url, { Authorization: `Bearer ${session.token}` });
          reported = status >= 200 && status < 400;
          session.lastSentPos = pos;
          session.lastMark = hitFixedMark || Math.floor(pos);
        }
      } else if (action === 'pause' || action === 'end') {
        const url = appendParams(session.watchtimeUrl, {
          ...common,
          st: session.lastSentPos.toFixed(3),
          et: pos.toFixed(3),
          final: action === 'end' ? '1' : '0',
        });
        const status = await http.trackingStatus(url, { Authorization: `Bearer ${session.token}` });
        reported = status >= 200 && status < 400;
        session.lastSentPos = pos;
        if (action === 'end') this.active = null;
      }
    } catch {
      reported = false;
    }
    return { reported, savedLocal };
  }
}

export const watchReporter = new WatchReporter();
