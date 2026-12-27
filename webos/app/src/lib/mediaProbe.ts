import type { MediaStream } from '../types';

export interface CodecSupportReport {
  av1: boolean;
  vp9: boolean;
  h264: boolean;
  hevc: boolean;
  opus: boolean;
  aac: boolean;
  hdr: boolean;
  preferredVideo: 'av1' | 'vp9' | 'h264';
  preferredAudio: 'opus' | 'aac';
}

export interface MediaCapabilitiesLike {
  decodingInfo?: (
    config: MediaDecodingConfiguration
  ) => Promise<{ supported: boolean; smooth?: boolean; powerEfficient?: boolean }>;
}

export interface MseSupportLike {
  isTypeSupported?: (mimeType: string) => boolean;
}

const PROBE_CONTENT_TYPES = {
  av1: 'video/mp4; codecs="av01.0.08M.08"',
  vp9: 'video/webm; codecs="vp09.00.41.08"',
  h264: 'video/mp4; codecs="avc1.640028"',
  hevc: 'video/mp4; codecs="hvc1.1.6.L120.90"',
  hdr: 'video/webm; codecs="vp09.02.51.10.01.09.16.09.00"',
  opus: 'audio/webm; codecs="opus"',
  aac: 'audio/mp4; codecs="mp4a.40.2"',
} as const;

async function probeCodec(
  kind: 'video' | 'audio',
  contentType: string,
  mc?: MediaCapabilitiesLike,
  mse?: MseSupportLike
): Promise<boolean> {
  if (mse?.isTypeSupported) {
    try {
      if (!mse.isTypeSupported(contentType)) {
        return false;
      }
    } catch {
      return false;
    }
  }

  if (mc?.decodingInfo) {
    try {
      const config: MediaDecodingConfiguration =
        kind === 'video'
          ? {
              type: 'media-source',
              video: {
                contentType,
                width: 1920,
                height: 1080,
                bitrate: 8_000_000,
                framerate: 30,
              },
            }
          : {
              type: 'media-source',
              audio: {
                contentType,
                channels: '2',
                bitrate: 128_000,
                samplerate: 48_000,
              },
            };
      const info = await mc.decodingInfo(config);
      return Boolean(info.supported);
    } catch {
      // Older Chromium builds may reject HDR or AV1 queries; fall through to MSE result
    }
  }

  return mse?.isTypeSupported ? mse.isTypeSupported(contentType) : true;
}

/**
 * Runtime MediaCapabilities + MSE probe for LG webOS 22-26 (Chromium 87-132).
 * Safely falls back to AAC when MSE Opus fails or reports unsupported.
 */
export async function probeMediaCapabilities(
  preference: 'auto' | 'av1' | 'vp9' | 'h264' = 'auto',
  customMc?: MediaCapabilitiesLike,
  customMse?: MseSupportLike
): Promise<CodecSupportReport> {
  const mc: MediaCapabilitiesLike | undefined =
    customMc ?? (typeof navigator !== 'undefined' ? navigator.mediaCapabilities : undefined);
  const mse: MseSupportLike | undefined =
    customMse ??
    (typeof window !== 'undefined' && 'MediaSource' in window
      ? (window.MediaSource as MseSupportLike)
      : undefined);

  const [av1, vp9, h264, hevc, hdr, opus, aac] = await Promise.all([
    probeCodec('video', PROBE_CONTENT_TYPES.av1, mc, mse),
    probeCodec('video', PROBE_CONTENT_TYPES.vp9, mc, mse),
    probeCodec('video', PROBE_CONTENT_TYPES.h264, mc, mse),
    probeCodec('video', PROBE_CONTENT_TYPES.hevc, mc, mse),
    probeCodec('video', PROBE_CONTENT_TYPES.hdr, mc, mse),
    probeCodec('audio', PROBE_CONTENT_TYPES.opus, mc, mse),
    probeCodec('audio', PROBE_CONTENT_TYPES.aac, mc, mse),
  ]);

  let preferredVideo: 'av1' | 'vp9' | 'h264' = 'h264';
  if (preference === 'av1' && av1) preferredVideo = 'av1';
  else if (preference === 'vp9' && vp9) preferredVideo = 'vp9';
  else if (preference === 'h264' && h264) preferredVideo = 'h264';
  else if (av1) preferredVideo = 'av1';
  else if (vp9) preferredVideo = 'vp9';
  else preferredVideo = 'h264';

  // Prefer AAC fallback if Opus MSE is unavailable on older webOS builds
  const preferredAudio: 'opus' | 'aac' = opus ? 'opus' : aac ? 'aac' : 'aac';

  return { av1, vp9, h264, hevc, opus, aac, hdr, preferredVideo, preferredAudio };
}

export function selectOptimalVideoStream(
  streams: readonly MediaStream[],
  caps: CodecSupportReport,
  maxHeight: number | 'auto'
): MediaStream | null {
  const candidates = streams.filter((s) => !s.isAudioOnly);
  if (!candidates.length) return null;

  const targetMax = maxHeight === 'auto' ? 2160 : maxHeight;
  const scoreCodec = (codecs: string): number => {
    const c = codecs.toLowerCase();
    if (c.includes('av01')) {
      if (!caps.av1) return -50;
      return caps.preferredVideo === 'av1' ? 30 : 20;
    }
    if (c.includes('vp9') || c.includes('vp09')) {
      if (!caps.vp9) return -40;
      return caps.preferredVideo === 'vp9' ? 30 : 22;
    }
    if (c.includes('avc1')) {
      return caps.preferredVideo === 'h264' ? 30 : 15;
    }
    return 0;
  };

  const scored = candidates.map((s) => {
    const h = s.height ?? 0;
    const withinCap = h === 0 || h <= targetMax ? 100 : -Math.min(80, (h - targetMax) / 10);
    const hdrPenalty = s.isHdr && !caps.hdr ? -100 : 0;
    const codecScore = scoreCodec(s.codecs);
    const heightScore = Math.min(h, targetMax) / 100;
    const fpsScore = (s.fps ?? 30) >= 50 ? 2 : 0;
    return { s, score: withinCap + hdrPenalty + codecScore + heightScore + fpsScore };
  });

  scored.sort((a, b) => b.score - a.score);
  return scored[0]?.s ?? null;
}

export function selectOptimalAudioStream(
  streams: readonly MediaStream[],
  caps: CodecSupportReport
): MediaStream | null {
  const candidates = streams.filter((s) => s.isAudioOnly);
  if (!candidates.length) return null;

  const scored = candidates.map((s) => {
    const c = s.codecs.toLowerCase();
    const isOpus = c.includes('opus');
    const isAac = c.includes('mp4a') || c.includes('aac');
    let score = 0;
    if (isOpus) score += caps.opus ? (caps.preferredAudio === 'opus' ? 40 : 20) : -100;
    if (isAac) score += caps.aac ? (caps.preferredAudio === 'aac' ? 40 : 30) : -50;
    score += Math.min(20, (s.bitrate ?? 0) / 16000);
    return { s, score };
  });

  scored.sort((a, b) => b.score - a.score);
  return scored[0]?.s ?? null;
}
