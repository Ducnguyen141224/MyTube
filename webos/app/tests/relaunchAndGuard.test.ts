import { describe, expect, it } from 'vitest';
import { parseRelaunchParams } from '../src/lib/relaunch';
import { RequestGuard } from '../src/lib/requestGuard';

describe('relaunch (W03)', () => {
  it('parses videoId, playlistId, and YouTube URL deep links', () => {
    expect(parseRelaunchParams({ videoId: 'dQw4w9WgXcQ', startSec: 45 })).toEqual({
      kind: 'video',
      videoId: 'dQw4w9WgXcQ',
      startSec: 45,
    });
    expect(parseRelaunchParams({ playlistId: 'PL_4k_demo_123' })).toEqual({
      kind: 'playlist',
      playlistId: 'PL_4k_demo_123',
    });
    expect(parseRelaunchParams({ url: 'https://youtu.be/dQw4w9WgXcQ?t=1m30s' })).toEqual({
      kind: 'video',
      videoId: 'dQw4w9WgXcQ',
      startSec: 90,
    });
    expect(parseRelaunchParams({ contentTarget: 'https://evil.example/watch?v=dQw4w9WgXcQ' })).toEqual({
      kind: 'none',
    });
  });
});

describe('RequestGuard (W06 / W17)', () => {
  it('rejects stale out-of-order responses when a newer request starts', () => {
    const guard = new RequestGuard();
    const reqA = guard.next();
    const reqB = guard.next();
    expect(guard.isLatest(reqA)).toBe(false);
    expect(guard.isLatest(reqB)).toBe(true);
    guard.invalidate();
    expect(guard.isLatest(reqB)).toBe(false);
  });
});
