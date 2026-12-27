import { describe, expect, it } from 'vitest';
import {
  buildHeatmapPath,
  clampTime,
  computeChapterGaps,
  computeSponsorBands,
  computeStoryboardFrame,
  findActiveSponsorSegment,
  formatTime,
  seekStepForRepeat,
} from '../src/lib/seekMath';
import { defaultSponsorActions } from '../src/lib/storage';
import { SPONSOR_CATEGORIES } from '../src/types';

describe('seekMath', () => {
  it('formats durations and clamps bounds', () => {
    expect(formatTime(65)).toBe('1:05');
    expect(formatTime(3723)).toBe('1:02:03');
    expect(clampTime(-5, 100)).toBe(0);
    expect(clampTime(150, 100)).toBe(100);
  });

  it('accelerates seek steps on remote hold', () => {
    expect(seekStepForRepeat(0)).toBe(10);
    expect(seekStepForRepeat(4)).toBe(20);
    expect(seekStepForRepeat(8)).toBe(45);
    expect(seekStepForRepeat(15)).toBe(90);
  });

  it('projects all 11 SponsorBlock categories cleanly onto the seekbar', () => {
    const segs = SPONSOR_CATEGORIES.map((category, idx) => ({
      uuid: `u_${idx}`,
      category,
      startSec: idx * 80,
      endSec: idx * 80 + 40,
      actionType: category === 'poi_highlight' ? ('poi' as const) : ('skip' as const),
    }));
    const bands = computeSponsorBands(segs, 1000, true);
    expect(bands).toHaveLength(11);
    expect(bands[0].leftPct).toBe(0);
    expect(bands[0].widthPct).toBe(4);
    expect(computeSponsorBands(segs, 1000, false)).toHaveLength(0);
  });

  it('detects active sponsor skip/mute segments and respects dismissed uuids', () => {
    const actions = defaultSponsorActions();
    const segs = [
      { uuid: 'sp1', category: 'sponsor' as const, startSec: 10, endSec: 40, actionType: 'skip' as const },
    ];
    expect(findActiveSponsorSegment(segs, 15, actions, new Set())?.action).toBe('skip');
    expect(findActiveSponsorSegment(segs, 15, actions, new Set(['sp1']))).toBeNull();
  });

  it('computes chapter gaps, storyboard coordinates, and heatmap path', () => {
    const gaps = computeChapterGaps(
      [
        { title: 'A', startSec: 0, endSec: 100 },
        { title: 'B', startSec: 100, endSec: 300 },
      ],
      300
    );
    expect(gaps[1].leftPct).toBeCloseTo(33.33, 1);

    const frame = computeStoryboardFrame(
      { baseUrl: 'https://img/L2_M{M}.jpg', width: 160, height: 90, cols: 5, rows: 5, intervalSec: 5, count: 60 },
      132
    );
    expect(frame?.sheetIndex).toBe(1);
    expect(frame?.x).toBe(160);
    expect(frame?.y).toBe(0);

    const frameDollar = computeStoryboardFrame(
      { baseUrl: 'https://img/M$M.jpg', width: 160, height: 90, cols: 5, rows: 5, intervalSec: 5, count: 60 },
      132
    );
    expect(frameDollar?.sheetUrl).toBe('https://img/M1.jpg');

    const path = buildHeatmapPath(
      [
        { startSec: 0, endSec: 50, intensity: 0.2 },
        { startSec: 50, endSec: 100, intensity: 0.9 },
      ],
      100
    );
    expect(path.startsWith('M 0 ')).toBe(true);
    expect(path.endsWith('Z')).toBe(true);
  });
});
