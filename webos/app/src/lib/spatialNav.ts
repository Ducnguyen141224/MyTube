/**
 * Lightweight deterministic 5-way spatial navigation engine tailored for
 * LG webOS 22-26 (D-pad remote + Magic Remote pointer/wheel coexistence).
 *
 * Pure geometric scoring is exported separately (`findBestCandidate`) so
 * unit tests can validate focus transitions without a real layout engine.
 */

export type Direction = 'up' | 'down' | 'left' | 'right';

export interface Rect {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

export interface FocusNode {
  id: string;
  scope: string;
  rect: Rect;
  order?: number;
}

export const LG_KEYS = {
  LEFT: 37,
  UP: 38,
  RIGHT: 39,
  DOWN: 40,
  OK: 13,
  ESC: 27,
  BACKSPACE: 8,
  BACK_WEBOS: 461,
  RED: 403,
  GREEN: 404,
  YELLOW: 405,
  BLUE: 406,
  PLAY: 415,
  PAUSE: 19,
  PLAY_PAUSE_ALT: 179,
  PLAY_PAUSE_WEBOS: 10252,
  STOP: 413,
  REWIND: 412,
  FAST_FORWARD: 417,
  PREV_TRACK: 177,
  NEXT_TRACK: 176,
  PREV_WEBOS: 424,
  NEXT_WEBOS: 425,
  CH_UP: 427,
  CH_DOWN: 428,
  SPACE: 32,
} as const;

export function rectCenter(r: Rect): { x: number; y: number } {
  return {
    x: (r.left + r.right) / 2,
    y: (r.top + r.bottom) / 2,
  };
}

function overlap1D(a0: number, a1: number, b0: number, b1: number): number {
  return Math.max(0, Math.min(a1, b1) - Math.max(a0, b0));
}

/**
 * Finds the best focus target in `direction` from `current`.
 * Favors aligned items in the target corridor with minimal cross-axis drift
 * and zero risk of jumping backward or across unrelated sections.
 */
export function findBestCandidate(
  current: Rect,
  candidates: readonly FocusNode[],
  direction: Direction,
  currentId?: string
): FocusNode | null {
  const c = rectCenter(current);
  let best: FocusNode | null = null;
  let bestScore = Infinity;

  for (const node of candidates) {
    if (node.id === currentId) continue;
    const r = node.rect;
    if (r.right - r.left <= 0 || r.bottom - r.top <= 0) continue;

    const nc = rectCenter(r);
    let primaryDelta = 0;
    let secondaryDelta = 0;
    let alignedOverlap = 0;

    if (direction === 'right') {
      primaryDelta = nc.x - c.x;
      if (primaryDelta <= 4 || r.left < current.left + 4) continue;
      secondaryDelta = Math.abs(nc.y - c.y);
      alignedOverlap = overlap1D(current.top, current.bottom, r.top, r.bottom);
    } else if (direction === 'left') {
      primaryDelta = c.x - nc.x;
      if (primaryDelta <= 4 || r.right > current.right - 4) continue;
      secondaryDelta = Math.abs(nc.y - c.y);
      alignedOverlap = overlap1D(current.top, current.bottom, r.top, r.bottom);
    } else if (direction === 'down') {
      primaryDelta = nc.y - c.y;
      if (primaryDelta <= 4 || r.top < current.top + 4) continue;
      secondaryDelta = Math.abs(nc.x - c.x);
      alignedOverlap = overlap1D(current.left, current.right, r.left, r.right);
    } else {
      primaryDelta = c.y - nc.y;
      if (primaryDelta <= 4 || r.bottom > current.bottom - 4) continue;
      secondaryDelta = Math.abs(nc.x - c.x);
      alignedOverlap = overlap1D(current.left, current.right, r.left, r.right);
    }

    // Strongly reward items that share the same row/column corridor
    const edgeGap =
      direction === 'right'
        ? Math.max(0, r.left - current.right)
        : direction === 'left'
          ? Math.max(0, current.left - r.right)
          : direction === 'down'
            ? Math.max(0, r.top - current.bottom)
            : Math.max(0, current.top - r.bottom);

    const alignmentBonus = alignedOverlap > 0 ? 0.45 : 1.0;
    const score =
      (edgeGap + primaryDelta * 0.65 + secondaryDelta * 2.2) * alignmentBonus;

    if (score < bestScore) {
      bestScore = score;
      best = node;
    }
  }

  return best;
}

export function keyToDirection(keyCode: number, key?: string): Direction | null {
  if (keyCode === LG_KEYS.LEFT || key === 'ArrowLeft') return 'left';
  if (keyCode === LG_KEYS.RIGHT || key === 'ArrowRight') return 'right';
  if (keyCode === LG_KEYS.UP || key === 'ArrowUp') return 'up';
  if (keyCode === LG_KEYS.DOWN || key === 'ArrowDown') return 'down';
  return null;
}

export function isBackKey(keyCode: number, key?: string): boolean {
  return (
    keyCode === LG_KEYS.BACK_WEBOS ||
    keyCode === LG_KEYS.ESC ||
    keyCode === LG_KEYS.BACKSPACE ||
    key === 'Escape' ||
    key === 'GoBack' ||
    key === 'BrowserBack'
  );
}

export function isOkKey(keyCode: number, key?: string): boolean {
  return keyCode === LG_KEYS.OK || key === 'Enter';
}

export type InputMode = 'remote' | 'pointer';

export class SpatialFocusManager {
  private readonly elements = new Map<string, { el: HTMLElement; scope: string }>();
  private readonly scopeMemory = new Map<string, string>();
  private focusedId: string | null = null;
  private activeScope: string = 'main';
  private inputMode: InputMode = 'remote';
  private listeners = new Set<() => void>();
  private rectCache = new Map<string, Rect>();
  private rectCacheValidUntil = 0;
  private scrollBound = false;
  public lastMoveDurationMs = 0;
  public rectReadCount = 0;

  private ensureCacheInvalidationListeners(): void {
    if (this.scrollBound || typeof window === 'undefined') return;
    this.scrollBound = true;
    const clear = () => this.invalidateRectCache();
    window.addEventListener('scroll', clear, { capture: true, passive: true });
    window.addEventListener('resize', clear, { passive: true });
  }

  invalidateRectCache(): void {
    this.rectCache.clear();
    this.rectCacheValidUntil = 0;
  }

  private getCachedRect(id: string, el: HTMLElement, now: number): Rect {
    if (now > this.rectCacheValidUntil) {
      this.rectCache.clear();
      this.rectCacheValidUntil = now + 120;
    }
    const hit = this.rectCache.get(id);
    if (hit) return hit;
    this.rectReadCount += 1;
    const r = el.getBoundingClientRect();
    const rect: Rect = { left: r.left, top: r.top, right: r.right, bottom: r.bottom };
    this.rectCache.set(id, rect);
    return rect;
  }

  subscribe(fn: () => void): () => void {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  }

  private emit(): void {
    for (const fn of this.listeners) fn();
  }

  getInputMode(): InputMode {
    return this.inputMode;
  }

  setInputMode(mode: InputMode): void {
    if (this.inputMode === mode) return;
    this.inputMode = mode;
    if (typeof document !== 'undefined') {
      document.documentElement.dataset.inputMode = mode;
    }
    this.emit();
  }

  getFocusedId(): string | null {
    return this.focusedId;
  }

  getActiveScope(): string {
    return this.activeScope;
  }

  setActiveScope(scope: string): void {
    this.activeScope = scope;
  }

  getRememberedId(scope: string): string | null {
    const id = this.scopeMemory.get(scope);
    if (id && this.elements.has(id)) return id;
    return null;
  }

  register(id: string, scope: string, el: HTMLElement): () => void {
    this.ensureCacheInvalidationListeners();
    this.elements.set(id, { el, scope });
    el.dataset.focusId = id;
    el.dataset.focusScope = scope;
    // React may re-register a mounted button without moving DOM focus.
    if (!this.focusedId && el === document.activeElement && el.dataset.focused === 'true') {
      this.focusedId = id;
      this.scopeMemory.set(scope, id);
    }
    this.invalidateRectCache();
    return () => {
      const entry = this.elements.get(id);
      if (entry?.el === el) {
        this.elements.delete(id);
        this.rectCache.delete(id);
        if (this.focusedId === id) this.focusedId = null;
      }
    };
  }

  focus(id: string, options?: { scroll?: boolean; fromPointer?: boolean }): boolean {
    const entry = this.elements.get(id);
    if (!entry) return false;
    const prevId = this.focusedId;
    if (prevId && prevId !== id) {
      const prev = this.elements.get(prevId);
      prev?.el.classList.remove('is-focused');
      prev?.el.setAttribute('data-focused', 'false');
    }

    this.focusedId = id;
    this.scopeMemory.set(entry.scope, id);
    entry.el.classList.add('is-focused');
    entry.el.setAttribute('data-focused', 'true');

    if (options?.fromPointer) {
      this.setInputMode('pointer');
    } else {
      this.setInputMode('remote');
      if (options?.scroll !== false && typeof entry.el.scrollIntoView === 'function') {
        try {
          entry.el.scrollIntoView({ block: 'nearest', inline: 'nearest' });
        } catch {
          entry.el.scrollIntoView(false);
        }
        this.invalidateRectCache();
      }
      if (document.activeElement !== entry.el) {
        try {
          entry.el.focus({ preventScroll: true });
        } catch {
          entry.el.focus();
        }
      }
    }

    if (prevId !== id) {
      this.emit();
    }
    return true;
  }

  focusScope(scope: string, preferredId?: string): boolean {
    if (preferredId && this.focus(preferredId)) return true;
    const remembered = this.getRememberedId(scope);
    if (remembered && this.focus(remembered)) return true;
    for (const [id, entry] of this.elements) {
      if (entry.scope === scope && this.isVisible(entry.el)) {
        return this.focus(id);
      }
    }
    return false;
  }

  move(direction: Direction, allowedScopes?: readonly string[]): boolean {
    const t0 = typeof performance !== 'undefined' ? performance.now() : Date.now();
    this.setInputMode('remote');
    const now = typeof performance !== 'undefined' ? performance.now() : Date.now();
    const scopes = allowedScopes ?? [this.activeScope];
    const scopeSet = new Set(scopes);

    const nodes: FocusNode[] = [];
    for (const [id, entry] of this.elements) {
      if (!scopeSet.has(entry.scope)) continue;
      if (!this.isVisible(entry.el)) continue;
      const rect = this.getCachedRect(id, entry.el, now);
      if (rect.right - rect.left <= 0 || rect.bottom - rect.top <= 0) continue;
      nodes.push({ id, scope: entry.scope, rect });
    }

    if (!nodes.length) {
      this.lastMoveDurationMs = (typeof performance !== 'undefined' ? performance.now() : Date.now()) - t0;
      return false;
    }

    const currentEntry = this.focusedId ? this.elements.get(this.focusedId) : undefined;
    if (!currentEntry || !scopeSet.has(currentEntry.scope) || !this.isVisible(currentEntry.el)) {
      this.lastMoveDurationMs = (typeof performance !== 'undefined' ? performance.now() : Date.now()) - t0;
      return this.focus(nodes[0].id);
    }

    const cr = this.getCachedRect(this.focusedId!, currentEntry.el, now);
    const next = findBestCandidate(cr, nodes, direction, this.focusedId ?? undefined);
    this.lastMoveDurationMs = (typeof performance !== 'undefined' ? performance.now() : Date.now()) - t0;

    if (next) {
      return this.focus(next.id);
    }
    return false;
  }

  activateFocused(): boolean {
    if (!this.focusedId) return false;
    const entry = this.elements.get(this.focusedId);
    if (!entry) return false;
    entry.el.click();
    return true;
  }

  private isVisible(el: HTMLElement): boolean {
    if (!el.isConnected) return false;
    if (el.hasAttribute('disabled')) return false;
    if (el.getAttribute('aria-hidden') === 'true') return false;
    return true;
  }
}

export const focusManager = new SpatialFocusManager();
