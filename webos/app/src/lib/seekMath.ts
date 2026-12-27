import type {
  Chapter,
  HeatmapPoint,
  SponsorAction,
  SponsorCategory,
  SponsorSegment,
  StoryboardSet,
} from '../types';
import { SPONSOR_COLORS } from '../types';

export function clampTime(sec: number, durationSec: number): number {
  if (!Number.isFinite(sec)) return 0;
  if (!Number.isFinite(durationSec) || durationSec <= 0) return Math.max(0, sec);
  return Math.max(0, Math.min(durationSec, sec));
}

/**
 * Hold-accelerated TV seek step:
 * 0-2 repeats: 10s
 * 3-6 repeats: 20s
 * 7-12 repeats: 45s
 * 13+ repeats: 90s
 */
export function seekStepForRepeat(repeatCount: number): number {
  if (repeatCount >= 13) return 90;
  if (repeatCount >= 7) return 45;
  if (repeatCount >= 3) return 20;
  return 10;
}

export function formatTime(sec: number): string {
  const safe = Math.max(0, Math.floor(Number.isFinite(sec) ? sec : 0));
  const h = Math.floor(safe / 3600);
  const m = Math.floor((safe % 3600) / 60);
  const s = safe % 60;
  const pad = (n: number) => (n < 10 ? `0${n}` : `${n}`);
  if (h > 0) return `${h}:${pad(m)}:${pad(s)}`;
  return `${m}:${pad(s)}`;
}

export interface SponsorBand {
  uuid: string;
  category: SponsorCategory;
  leftPct: number;
  widthPct: number;
  color: string;
  isPoi: boolean;
}

export function computeSponsorBands(
  segments: readonly SponsorSegment[],
  durationSec: number,
  enabled = true
): SponsorBand[] {
  if (!enabled || !Number.isFinite(durationSec) || durationSec <= 0) return [];
  const bands: SponsorBand[] = [];
  for (const seg of segments) {
    const start = clampTime(seg.startSec, durationSec);
    const end = clampTime(seg.endSec, durationSec);
    const isPoi = seg.actionType === 'poi' || seg.category === 'poi_highlight';
    if (!isPoi && end <= start) continue;
    const leftPct = (start / durationSec) * 100;
    const widthPct = isPoi
      ? 0.8
      : Math.max(0.35, ((end - start) / durationSec) * 100);
    bands.push({
      uuid: seg.uuid,
      category: seg.category,
      leftPct,
      widthPct: Math.min(100 - leftPct, widthPct),
      color: SPONSOR_COLORS[seg.category] ?? '#00D400',
      isPoi,
    });
  }
  return bands;
}

export interface ActiveSponsorAction {
  segment: SponsorSegment;
  action: SponsorAction;
}

export function findActiveSponsorSegment(
  segments: readonly SponsorSegment[],
  currentTimeSec: number,
  actions: Record<SponsorCategory, SponsorAction>,
  dismissedUuids: ReadonlySet<string>,
  enabled = true
): ActiveSponsorAction | null {
  if (!enabled || !Number.isFinite(currentTimeSec)) return null;
  for (const seg of segments) {
    if (dismissedUuids.has(seg.uuid)) continue;
    if (seg.actionType === 'poi' || seg.actionType === 'chapter') continue;
    const action = actions[seg.category] ?? 'ignore';
    if (action === 'ignore' || action === 'show') continue;
    if (currentTimeSec >= seg.startSec && currentTimeSec < seg.endSec - 0.15) {
      return { segment: seg, action };
    }
  }
  return null;
}

export interface ChapterGap {
  title: string;
  startSec: number;
  endSec: number;
  leftPct: number;
  widthPct: number;
}

export function computeChapterGaps(
  chapters: readonly Chapter[],
  durationSec: number
): ChapterGap[] {
  if (!chapters.length || !Number.isFinite(durationSec) || durationSec <= 0) {
    return [];
  }
  const sorted = [...chapters].sort((a, b) => a.startSec - b.startSec);
  return sorted.map((ch, idx) => {
    const startSec = clampTime(ch.startSec, durationSec);
    const nextStart =
      idx + 1 < sorted.length ? sorted[idx + 1].startSec : durationSec;
    const endSec = clampTime(
      ch.endSec > ch.startSec ? ch.endSec : nextStart,
      durationSec
    );
    const leftPct = (startSec / durationSec) * 100;
    const widthPct = Math.max(0, ((endSec - startSec) / durationSec) * 100);
    return { title: ch.title, startSec, endSec, leftPct, widthPct };
  });
}

export function findChapterAt(
  chapters: readonly Chapter[],
  timeSec: number
): Chapter | null {
  if (!chapters.length) return null;
  for (let i = chapters.length - 1; i >= 0; i -= 1) {
    if (timeSec >= chapters[i].startSec) return chapters[i];
  }
  return chapters[0];
}

export interface StoryboardFrame {
  sheetUrl: string;
  sheetIndex: number;
  x: number;
  y: number;
  width: number;
  height: number;
  bgSizeW: number;
  bgSizeH: number;
}

export function computeStoryboardFrame(
  storyboard: StoryboardSet | undefined,
  timeSec: number
): StoryboardFrame | null {
  if (!storyboard || storyboard.intervalSec <= 0 || storyboard.count <= 0) {
    return null;
  }
  const cols = Math.max(1, storyboard.cols);
  const rows = Math.max(1, storyboard.rows);
  const perSheet = cols * rows;
  const frameIndex = Math.max(
    0,
    Math.min(storyboard.count - 1, Math.floor(timeSec / storyboard.intervalSec))
  );
  const sheetIndex = Math.floor(frameIndex / perSheet);
  const localIndex = frameIndex % perSheet;
  const col = localIndex % cols;
  const row = Math.floor(localIndex / cols);
  const sheetUrl = storyboard.baseUrl
    .replace('{M}', String(sheetIndex))
    .replace('$M', String(sheetIndex));
  return {
    sheetUrl,
    sheetIndex,
    x: col * storyboard.width,
    y: row * storyboard.height,
    width: storyboard.width,
    height: storyboard.height,
    bgSizeW: cols * storyboard.width,
    bgSizeH: rows * storyboard.height,
  };
}

/**
 * Generates an SVG area path (normalized viewBox 0..1000 x 0..100)
 * for YouTube's "Most Replayed" heatmap curve above the seekbar.
 */
export function buildHeatmapPath(
  points: readonly HeatmapPoint[],
  durationSec: number,
  viewWidth = 1000,
  viewHeight = 44
): string {
  if (!points.length || !Number.isFinite(durationSec) || durationSec <= 0) {
    return '';
  }
  const clamped = points.map((p) => ({
    x: (clampTime((p.startSec + p.endSec) / 2, durationSec) / durationSec) * viewWidth,
    y: viewHeight - Math.max(0, Math.min(1, p.intensity)) * (viewHeight - 4),
  }));

  let d = `M 0 ${viewHeight} L ${clamped[0].x.toFixed(1)} ${clamped[0].y.toFixed(1)}`;
  for (let i = 1; i < clamped.length; i += 1) {
    const prev = clamped[i - 1];
    const curr = clamped[i];
    const mx = ((prev.x + curr.x) / 2).toFixed(1);
    d += ` Q ${prev.x.toFixed(1)} ${prev.y.toFixed(1)} ${mx} ${((prev.y + curr.y) / 2).toFixed(1)}`;
  }
  const last = clamped[clamped.length - 1];
  d += ` L ${last.x.toFixed(1)} ${last.y.toFixed(1)} L ${viewWidth} ${viewHeight} Z`;
  return d;
}

export function findMostReplayedPeak(points: readonly HeatmapPoint[]): HeatmapPoint | null {
  if (!points.length) return null;
  let best = points[0];
  for (let i = 1; i < points.length; i += 1) {
    if (points[i].intensity > best.intensity) best = points[i];
  }
  return best.intensity > 0.3 ? best : null;
}
