import { describe, expect, it, vi } from 'vitest';
import { LruCache } from '../src/lib/lru';

describe('LruCache', () => {
  it('evicts least recently used entry when exceeding maxEntries', () => {
    const onEvict = vi.fn();
    const cache = new LruCache<string>({ maxEntries: 2, onEvict });
    cache.set('a', '1');
    cache.set('b', '2');
    // Touch 'a' so 'b' becomes oldest
    expect(cache.get('a')).toBe('1');
    cache.set('c', '3');

    expect(cache.has('b')).toBe(false);
    expect(cache.has('a')).toBe(true);
    expect(cache.has('c')).toBe(true);
    expect(onEvict).toHaveBeenCalledWith('b', '2');
  });

  it('enforces maxBytes budget for storyboard sprite caching', () => {
    const cache = new LruCache<number>({
      maxEntries: 10,
      maxBytes: 1000,
      getSize: (v) => v,
    });
    cache.set('s1', 400);
    cache.set('s2', 400);
    cache.set('s3', 400);
    expect(cache.size).toBe(2);
    expect(cache.bytes).toBe(800);
    expect(cache.has('s1')).toBe(false);
  });
});
