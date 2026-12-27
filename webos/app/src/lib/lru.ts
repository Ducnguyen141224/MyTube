export interface LruCacheOptions<V> {
  maxEntries: number;
  maxBytes?: number;
  getSize?: (value: V) => number;
  onEvict?: (key: string, value: V) => void;
}

interface CacheEntry<V> {
  value: V;
  bytes: number;
}

/**
 * Bounded LRU cache using Map insertion order (O(1) get/set/evict).
 * Used for thumbnail metadata, storyboard sprites, and decoded VTT tracks
 * to keep LG webOS memory footprint strictly bounded on long sessions.
 */
export class LruCache<V> {
  private readonly map = new Map<string, CacheEntry<V>>();
  private readonly maxEntries: number;
  private readonly maxBytes: number;
  private readonly getSize: (value: V) => number;
  private readonly onEvict?: (key: string, value: V) => void;
  private currentBytes = 0;

  constructor(options: LruCacheOptions<V>) {
    this.maxEntries = Math.max(1, options.maxEntries);
    this.maxBytes = options.maxBytes !== undefined ? Math.max(0, options.maxBytes) : Infinity;
    this.getSize = options.getSize ?? (() => 1);
    this.onEvict = options.onEvict;
  }

  get size(): number {
    return this.map.size;
  }

  get bytes(): number {
    return this.currentBytes;
  }

  has(key: string): boolean {
    return this.map.has(key);
  }

  get(key: string): V | undefined {
    const entry = this.map.get(key);
    if (!entry) return undefined;
    // Refresh recency
    this.map.delete(key);
    this.map.set(key, entry);
    return entry.value;
  }

  peek(key: string): V | undefined {
    return this.map.get(key)?.value;
  }

  set(key: string, value: V): void {
    const bytes = Math.max(0, this.getSize(value));
    if (this.maxBytes !== Infinity && bytes > this.maxBytes) {
      // Single item exceeds total budget; do not cache it
      this.delete(key);
      this.onEvict?.(key, value);
      return;
    }

    const existing = this.map.get(key);
    if (existing) {
      this.currentBytes -= existing.bytes;
      this.map.delete(key);
    }

    this.map.set(key, { value, bytes });
    this.currentBytes += bytes;
    this.trim();
  }

  delete(key: string): boolean {
    const existing = this.map.get(key);
    if (!existing) return false;
    this.map.delete(key);
    this.currentBytes -= existing.bytes;
    this.onEvict?.(key, existing.value);
    return true;
  }

  clear(): void {
    if (this.onEvict) {
      for (const [key, entry] of this.map) {
        this.onEvict(key, entry.value);
      }
    }
    this.map.clear();
    this.currentBytes = 0;
  }

  private trim(): void {
    while (
      this.map.size > this.maxEntries ||
      (this.maxBytes !== Infinity && this.currentBytes > this.maxBytes)
    ) {
      const oldestKey = this.map.keys().next().value;
      if (oldestKey === undefined) break;
      const oldest = this.map.get(oldestKey)!;
      this.map.delete(oldestKey);
      this.currentBytes -= oldest.bytes;
      this.onEvict?.(oldestKey, oldest.value);
    }
  }
}

// Shared bounded caches tuned for LG webOS 22-26 TV RAM budgets
export const storyboardSpriteCache = new LruCache<string>({
  maxEntries: 24,
  maxBytes: 12 * 1024 * 1024, // 12 MB conservative ceiling
  getSize: () => 512 * 1024, // ~512 KB decoded sheet estimate
});

export const thumbnailCache = new LruCache<string>({
  maxEntries: 160,
});
