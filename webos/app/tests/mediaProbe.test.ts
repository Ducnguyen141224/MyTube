import { describe, expect, it } from 'vitest';
import {
  probeMediaCapabilities,
  selectOptimalAudioStream,
  selectOptimalVideoStream,
} from '../src/lib/mediaProbe';

describe('mediaProbe', () => {
  it('falls back to AAC audio when MSE Opus is unsupported on older webOS', async () => {
    const caps = await probeMediaCapabilities(
      'auto',
      {
        decodingInfo: async (cfg) => {
          const ct = cfg.video?.contentType || cfg.audio?.contentType || '';
          const supported = !ct.includes('av01') && !ct.includes('opus');
          return { supported, smooth: supported, powerEfficient: supported };
        },
      },
      {
        isTypeSupported: (mime) => !mime.includes('opus') && !mime.includes('av01'),
      }
    );

    expect(caps.av1).toBe(false);
    expect(caps.vp9).toBe(true);
    expect(caps.opus).toBe(false);
    expect(caps.aac).toBe(true);
    expect(caps.preferredVideo).toBe('vp9');
    expect(caps.preferredAudio).toBe('aac');

    const pickedAudio = selectOptimalAudioStream(
      [
        { id: 'opus', url: 'u1', mimeType: 'audio/webm', codecs: 'opus', bitrate: 160000, isAudioOnly: true },
        { id: 'aac', url: 'u2', mimeType: 'audio/mp4', codecs: 'mp4a.40.2', bitrate: 128000, isAudioOnly: true },
      ],
      caps
    );
    expect(pickedAudio?.id).toBe('aac');

    const pickedVideo = selectOptimalVideoStream(
      [
        { id: 'av1', url: 'v1', mimeType: 'video/mp4', codecs: 'av01.0.08M.08', height: 2160, isVideoOnly: true },
        { id: 'vp9', url: 'v2', mimeType: 'video/webm', codecs: 'vp09.00.41.08', height: 1080, isVideoOnly: true },
      ],
      caps,
      'auto'
    );
    expect(pickedVideo?.id).toBe('vp9');
  });
});
