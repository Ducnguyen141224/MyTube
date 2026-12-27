export type ReactionKind = 'like' | 'dislike' | 'none';

const REACTIONS_KEY = 'mytube.reactions.v1';

function readMap(): Record<string, ReactionKind> {
  try {
    const raw = window.localStorage.getItem(REACTIONS_KEY);
    if (!raw) return {};
    const parsed = JSON.parse(raw) as unknown;
    return parsed && typeof parsed === 'object' ? (parsed as Record<string, ReactionKind>) : {};
  } catch {
    return {};
  }
}

export function getLocalReaction(videoId: string): ReactionKind {
  return readMap()[videoId] ?? 'none';
}

export function setLocalReaction(videoId: string, kind: ReactionKind): void {
  const map = readMap();
  if (kind === 'none') delete map[videoId];
  else map[videoId] = kind;
  try {
    // Keep bounded (last 500 entries)
    const keys = Object.keys(map);
    if (keys.length > 500) {
      for (const k of keys.slice(0, keys.length - 500)) delete map[k];
    }
    window.localStorage.setItem(REACTIONS_KEY, JSON.stringify(map));
  } catch {
    // Storage unavailable
  }
}
