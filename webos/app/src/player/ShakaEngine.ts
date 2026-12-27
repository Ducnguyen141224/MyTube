import type { AppSettings, MediaStream, StatsForNerdsData } from '../types';
import {
  probeMediaCapabilities,
  selectOptimalAudioStream,
  selectOptimalVideoStream,
  type CodecSupportReport,
} from '../lib/mediaProbe';

export interface ShakaLoadRequest {
  manifestUrl?: string;
  hlsUrl?: string;
  dashUrl?: string;
  streams?: readonly MediaStream[];
  startSec?: number;
  audioOnly?: boolean;
  settings: AppSettings;
}

export interface ShakaQualityOption {
  id: string;
  label: string;
  height: number;
  bandwidth: number;
  active: boolean;
}

interface ShakaPlayerLike {
  configure: (cfg: Record<string, unknown>) => void;
  load: (uri: string, startTime?: number) => Promise<void>;
  unload: () => Promise<void>;
  destroy: () => Promise<void>;
  getVariantTracks: () => Array<{
    id: number;
    height?: number;
    width?: number;
    bandwidth: number;
    videoCodec?: string;
    audioCodec?: string;
    language?: string;
    active: boolean;
  }>;
  selectVariantTrack: (track: unknown, clearBuffer?: boolean) => void;
  getAudioLanguages: () => string[];
  selectAudioLanguage: (lang: string) => void;
  getStats: () => {
    estimatedBandwidth?: number;
    droppedFrames?: number;
    decodedFrames?: number;
    width?: number;
    height?: number;
  };
  addEventListener: (event: string, cb: (evt: unknown) => void) => void;
}

interface ShakaModuleLike {
  polyfill?: { installAll?: () => void };
  Player: {
    new (video: HTMLVideoElement): ShakaPlayerLike;
    isBrowserSupported: () => boolean;
  };
}

/**
 * Lazy-loaded Shaka Player controller tuned for LG webOS 22-26 MSE playback.
 * Enforces TV RAM bounds (bufferingGoal: 25s, rebufferingGoal: 2s) and
 * clean destroy/detach on unmount to prevent webOS OOM kills.
 */
export class ShakaEngine {
  private player: ShakaPlayerLike | null = null;
  private video: HTMLVideoElement | null = null;
  private caps: CodecSupportReport | null = null;
  private polyfillInstalled = false;
  private onError?: (err: unknown) => void;

  constructor(onError?: (err: unknown) => void) {
    this.onError = onError;
  }

  getCaps(): CodecSupportReport | null {
    return this.caps;
  }

  async attach(video: HTMLVideoElement, settings: AppSettings): Promise<boolean> {
    this.video = video;
    this.caps = await probeMediaCapabilities(settings.preferredCodec);
    const mod = (await import('shaka-player')) as unknown as {
      default?: ShakaModuleLike;
    } & ShakaModuleLike;
    const shaka = mod.default?.Player ? mod.default : mod;

    if (!this.polyfillInstalled && shaka.polyfill?.installAll) {
      shaka.polyfill.installAll();
      this.polyfillInstalled = true;
    }

    if (!shaka.Player.isBrowserSupported()) {
      return false;
    }

    if (this.player) {
      await this.destroy();
    }

    const player = new shaka.Player(video);
    player.configure({
      streaming: {
        bufferingGoal: settings.lowRamMode ? 18 : 25,
        rebufferingGoal: 2,
        bufferBehind: settings.lowRamMode ? 6 : 14,
        ignoreTextStreamFailures: true,
        retryParameters: {
          maxAttempts: 4,
          baseDelay: 600,
          backoffFactor: 1.8,
          fuzzFactor: 0.3,
          timeout: 15000,
        },
      },
      abr: {
        enabled: settings.defaultQuality === 'auto',
        defaultBandwidthEstimate: 6_500_000,
        restrictions: {
          maxHeight:
            settings.defaultQuality === 'auto'
              ? 2160
              : Number(settings.defaultQuality),
        },
      },
      preferredAudioLanguage: settings.language === 'vi' ? 'vi' : 'en',
    });

    player.addEventListener('error', (evt) => {
      this.onError?.(evt);
    });

    this.player = player;
    return true;
  }

  async load(req: ShakaLoadRequest): Promise<'shaka' | 'native' | 'mock'> {
    if (!this.video) return 'mock';
    const targetUrl =
      req.dashUrl || req.hlsUrl || req.manifestUrl || this.pickFallbackDirectUrl(req);

    if (!targetUrl) {
      return 'mock';
    }

    if (this.player) {
      try {
        await this.player.load(targetUrl, req.startSec ?? 0);
        return 'shaka';
      } catch (err) {
        this.onError?.(err);
      }
    }

    // Native HTML5 fallback (e.g. HLS on LG webOS if Shaka rejects manifest)
    try {
      this.video.src = targetUrl;
      if (req.startSec && req.startSec > 0) {
        this.video.currentTime = req.startSec;
      }
      await this.video.play();
      return 'native';
    } catch {
      return 'mock';
    }
  }

  private pickFallbackDirectUrl(req: ShakaLoadRequest): string {
    const streams = req.streams ?? [];
    if (!streams.length || !this.caps) return '';
    if (req.audioOnly) {
      return selectOptimalAudioStream(streams, this.caps)?.url ?? '';
    }
    const maxH =
      req.settings.defaultQuality === 'auto'
        ? 'auto'
        : Number(req.settings.defaultQuality);
    return selectOptimalVideoStream(streams, this.caps, maxH)?.url ?? '';
  }

  getQualities(): ShakaQualityOption[] {
    if (!this.player) return [];
    const seen = new Set<string>();
    const options: ShakaQualityOption[] = [];
    for (const tr of this.player.getVariantTracks()) {
      const h = tr.height ?? 0;
      if (!h) continue;
      const key = `${h}`;
      if (seen.has(key) && !tr.active) continue;
      seen.add(key);
      options.push({
        id: String(tr.id),
        label: `${h}p`,
        height: h,
        bandwidth: tr.bandwidth,
        active: tr.active,
      });
    }
    options.sort((a, b) => b.height - a.height);
    return options;
  }

  selectQuality(trackId: string | 'auto'): void {
    if (!this.player) return;
    if (trackId === 'auto') {
      this.player.configure({
        abr: { enabled: true, restrictions: { maxHeight: 2160 } },
      });
      return;
    }
    const match = this.player
      .getVariantTracks()
      .find((t) => String(t.id) === trackId);
    if (match) {
      this.player.configure({ abr: { enabled: false } });
      this.player.selectVariantTrack(match, true);
    }
  }

  /**
   * Switches Shaka ABR to lowest/audio-only bandwidth mode or restores full video.
   * Note: HLS audio-only stream switching is also supported via `setAudioOnly()`.
   */
  setAudioOnly(enabled: boolean, maxHeight = 2160): void {
    if (!this.player) return;
    if (enabled) {
      const tracks = this.player.getVariantTracks();
      const sorted = [...tracks].sort((a, b) => (a.bandwidth || 0) - (b.bandwidth || 0));
      if (sorted[0]) {
        this.player.configure({ abr: { enabled: false } });
        this.player.selectVariantTrack(sorted[0], true);
      }
    } else {
      this.player.configure({
        abr: { enabled: true, restrictions: { maxHeight } },
      });
    }
  }

  getAudioLanguages(): string[] {
    return this.player ? this.player.getAudioLanguages() : [];
  }

  selectAudioLanguage(lang: string): void {
    this.player?.selectAudioLanguage(lang);
  }

  collectStats(
    videoId: string,
    client: string,
    cacheEntries: number
  ): StatsForNerdsData {
    const v = this.video;
    const stats = this.player?.getStats();
    const active = this.player?.getVariantTracks().find((t) => t.active);
    let bufferAheadSec: number | null = null;
    if (v && v.buffered.length > 0) {
      const ct = v.currentTime;
      for (let i = 0; i < v.buffered.length; i += 1) {
        if (v.buffered.start(i) <= ct && ct <= v.buffered.end(i)) {
          bufferAheadSec = Number(Math.max(0, v.buffered.end(i) - ct).toFixed(1));
          break;
        }
      }
    }
    const resolution =
      v && v.videoWidth > 0
        ? `${v.videoWidth}×${v.videoHeight}`
        : stats?.width && stats?.height
          ? `${stats.width}×${stats.height}`
          : 'N/A';
    return {
      videoId,
      client: client || 'N/A',
      resolution,
      codec: active?.videoCodec || 'N/A',
      audioCodec: active?.audioCodec || 'N/A',
      bandwidthKbps:
        typeof stats?.estimatedBandwidth === 'number' && stats.estimatedBandwidth > 0
          ? Math.round(stats.estimatedBandwidth / 1000)
          : null,
      bufferAheadSec,
      droppedFrames:
        typeof stats?.droppedFrames === 'number' && Number.isFinite(stats.droppedFrames)
          ? stats.droppedFrames
          : null,
      totalFrames:
        typeof stats?.decodedFrames === 'number' && Number.isFinite(stats.decodedFrames)
          ? stats.decodedFrames
          : null,
      playbackRate: v?.playbackRate ?? 1,
      currentTimeSec: v?.currentTime ?? 0,
      durationSec: Number.isFinite(v?.duration) ? (v?.duration ?? 0) : 0,
      cacheEntries,
      domNodes: typeof document !== 'undefined' ? document.querySelectorAll('*').length : 0,
    };
  }

  async destroy(): Promise<void> {
    const player = this.player;
    this.player = null;
    if (player) {
      try {
        await player.unload();
      } catch {
        // Ignore unload failures on already-torn-down streams
      }
      try {
        await player.destroy();
      } catch {
        // Ignore destroy errors during unmount
      }
    }
    if (this.video) {
      try {
        this.video.pause();
        this.video.removeAttribute('src');
        this.video.load();
      } catch {
        // Safe cleanup
      }
      this.video = null;
    }
  }
}
