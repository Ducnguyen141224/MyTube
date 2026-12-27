export interface RelaunchAction {
  kind: 'video' | 'playlist' | 'none';
  videoId?: string;
  playlistId?: string;
  startSec?: number;
}

function parseStartSeconds(raw: string | null): number | undefined {
  if (!raw) return undefined;
  const trimmed = raw.trim();
  if (/^\d+$/.test(trimmed)) return Number(trimmed);
  const m = trimmed.match(/^(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s?)?$/i);
  if (!m || (!m[1] && !m[2] && !m[3])) return undefined;
  return (Number(m[1] || 0) * 3600) + (Number(m[2] || 0) * 60) + Number(m[3] || 0);
}

function extractFromUrl(rawUrl: string): RelaunchAction {
  try {
    const parsed = new URL(rawUrl);
    const host = parsed.hostname.toLowerCase().replace(/^www\./, '');
    const startSec = parseStartSeconds(parsed.searchParams.get('t') || parsed.searchParams.get('start'));
    if (host === 'youtu.be') {
      const id = parsed.pathname.split('/').filter(Boolean)[0];
      if (id && /^[A-Za-z0-9_-]{6,20}$/.test(id)) {
        return { kind: 'video', videoId: id, startSec };
      }
    }
    if (host === 'youtube.com' || host === 'm.youtube.com' || host === 'music.youtube.com') {
      const v = parsed.searchParams.get('v');
      if (v && /^[A-Za-z0-9_-]{6,20}$/.test(v)) {
        return { kind: 'video', videoId: v, startSec };
      }
      const list = parsed.searchParams.get('list');
      if (list && /^[A-Za-z0-9_-]{6,64}$/.test(list)) {
        return { kind: 'playlist', playlistId: list };
      }
      const parts = parsed.pathname.split('/').filter(Boolean);
      if ((parts[0] === 'shorts' || parts[0] === 'live') && parts[1] && /^[A-Za-z0-9_-]{6,20}$/.test(parts[1])) {
        return { kind: 'video', videoId: parts[1], startSec };
      }
    }
  } catch {
    // Ignore malformed URLs
  }
  return { kind: 'none' };
}

/**
 * Parses LG webOS `webOSRelaunch` event detail payloads cleanly.
 * Supports `{ videoId }`, `{ playlistId }`, `{ url }`, or `{ contentTarget }`.
 */
export function parseRelaunchParams(detail: unknown): RelaunchAction {
  if (!detail || typeof detail !== 'object') return { kind: 'none' };
  const d = detail as Record<string, unknown>;
  const startSec =
    typeof d.startSec === 'number' && Number.isFinite(d.startSec) && d.startSec >= 0
      ? d.startSec
      : undefined;

  if (typeof d.videoId === 'string' && /^[A-Za-z0-9_-]{6,20}$/.test(d.videoId)) {
    return { kind: 'video', videoId: d.videoId, startSec };
  }
  if (typeof d.playlistId === 'string' && /^[A-Za-z0-9_-]{6,64}$/.test(d.playlistId)) {
    return { kind: 'playlist', playlistId: d.playlistId };
  }
  if (typeof d.url === 'string' && d.url) {
    return extractFromUrl(d.url);
  }
  if (typeof d.contentTarget === 'string' && d.contentTarget) {
    return extractFromUrl(d.contentTarget);
  }
  return { kind: 'none' };
}
