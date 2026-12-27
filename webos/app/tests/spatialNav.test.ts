import { describe, expect, it } from 'vitest';
import {
  findBestCandidate,
  isBackKey,
  isOkKey,
  keyToDirection,
  LG_KEYS,
  SpatialFocusManager,
  type FocusNode,
} from '../src/lib/spatialNav';

const makeGrid = (): FocusNode[] => [
  { id: 'r0c0', scope: 'main', rect: { left: 100, top: 100, right: 440, bottom: 290 } },
  { id: 'r0c1', scope: 'main', rect: { left: 464, top: 100, right: 804, bottom: 290 } },
  { id: 'r0c2', scope: 'main', rect: { left: 828, top: 100, right: 1168, bottom: 290 } },
  { id: 'r1c0', scope: 'main', rect: { left: 100, top: 340, right: 440, bottom: 530 } },
  { id: 'r1c1', scope: 'main', rect: { left: 464, top: 340, right: 804, bottom: 530 } },
  { id: 'r1c2', scope: 'main', rect: { left: 828, top: 340, right: 1168, bottom: 530 } },
];

describe('spatialNav', () => {
  it('keeps the selected card when an effect registers the same mounted button again', () => {
    const manager = new SpatialFocusManager();
    const card = document.createElement('button');
    document.body.appendChild(card);
    const unregister = manager.register('shelf:news:0', 'main', card);
    expect(manager.focus('shelf:news:0')).toBe(true);
    unregister();
    const cleanup = manager.register('shelf:news:0', 'main', card);
    expect(manager.getFocusedId()).toBe('shelf:news:0');
    cleanup();
    card.remove();
    expect(manager.getFocusedId()).toBeNull();
  });

  it('moves cleanly across rows and columns', () => {
    const grid = makeGrid();
    expect(findBestCandidate(grid[0].rect, grid, 'right', 'r0c0')?.id).toBe('r0c1');
    expect(findBestCandidate(grid[1].rect, grid, 'left', 'r0c1')?.id).toBe('r0c0');
    expect(findBestCandidate(grid[1].rect, grid, 'down', 'r0c1')?.id).toBe('r1c1');
    expect(findBestCandidate(grid[4].rect, grid, 'up', 'r1c1')?.id).toBe('r0c1');
  });

  it('returns null at grid boundary so caller can open left rail', () => {
    const grid = makeGrid();
    expect(findBestCandidate(grid[0].rect, grid, 'left', 'r0c0')).toBeNull();
    expect(findBestCandidate(grid[0].rect, grid, 'up', 'r0c0')).toBeNull();
  });

  it('recognizes LG webOS remote keys (461 Back, arrows, Enter)', () => {
    expect(isBackKey(LG_KEYS.BACK_WEBOS)).toBe(true);
    expect(isBackKey(27, 'Escape')).toBe(true);
    expect(isOkKey(LG_KEYS.OK)).toBe(true);
    expect(keyToDirection(LG_KEYS.LEFT)).toBe('left');
    expect(keyToDirection(LG_KEYS.RIGHT)).toBe('right');
    expect(keyToDirection(LG_KEYS.UP)).toBe('up');
    expect(keyToDirection(LG_KEYS.DOWN)).toBe('down');
  });
});
