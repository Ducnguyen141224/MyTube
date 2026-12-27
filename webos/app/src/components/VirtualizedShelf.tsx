import React, { useEffect, useMemo, useRef, useState } from 'react';
import type { VideoItem } from '../types';
import { VideoCard } from './VideoCard';
import { Focusable } from './Focusable';
import { focusManager } from '../lib/spatialNav';
import { t } from '../i18n';

interface VirtualizedShelfProps {
  id: string;
  title?: string;
  items: readonly VideoItem[];
  variant?: 'standard' | 'short';
  maxVisibleWindow?: number;
  onOpen: (video: VideoItem, queue?: readonly VideoItem[], index?: number) => void;
}

/**
 * True sliding-window horizontal shelf: keeps mounted DOM strictly bounded
 * and slides automatically when D-pad focus nears either edge (W02 / W18).
 */
export const VirtualizedShelf: React.FC<VirtualizedShelfProps> = ({
  id,
  title,
  items,
  variant = 'standard',
  maxVisibleWindow = 10,
  onOpen,
}) => {
  const trackRef = useRef<HTMLDivElement | null>(null);
  const [startIdx, setStartIdx] = useState(0);

  const total = items.length;
  const maxStart = Math.max(0, total - maxVisibleWindow);
  const clampedStart = Math.min(startIdx, maxStart);
  const endIdx = Math.min(total, clampedStart + maxVisibleWindow);

  const visible = useMemo(
    () => items.slice(clampedStart, endIdx),
    [items, clampedStart, endIdx]
  );

  // The flex gap next to a spacer already accounts for one gap.
  const spacer = (count: number) => ({
    flex: `0 0 calc((var(--tile-width) + var(--tile-gap)) * ${count} - var(--tile-gap))`,
  });

  const shiftWindowForFocus = (absIndex: number) => {
    if (total <= maxVisibleWindow) return;
    if (absIndex >= endIdx - 2 && clampedStart < maxStart) {
      setStartIdx(Math.min(maxStart, absIndex - maxVisibleWindow + 3));
    } else if (absIndex <= clampedStart + 1 && clampedStart > 0) {
      setStartIdx(Math.max(0, absIndex - 2));
    }
  };

  const handleScroll = () => {
    const el = trackRef.current;
    if (!el || total <= maxVisibleWindow) return;
    const first = el.querySelector<HTMLElement>('.shelf-tile');
    const second = first?.nextElementSibling as HTMLElement | null;
    if (!first || !second) return;
    const stride = second.offsetLeft - first.offsetLeft;
    if (stride <= 0) return;
    const nextStart = Math.max(
      0,
      Math.min(maxStart, Math.floor(el.scrollLeft / stride) - 1)
    );
    if (nextStart !== clampedStart) {
      setStartIdx(nextStart);
    }
  };

  return (
    <section className="shelf-block" aria-label={title || id}>
      {title && <h2 className="shelf-heading">{title}</h2>}
      <div
        ref={trackRef}
        className={`shelf-track scroll-x ${variant === 'short' ? 'shelf-shorts' : ''}`}
        onScroll={handleScroll}
      >
        {clampedStart > 0 && (
          <div style={spacer(clampedStart)} aria-hidden="true" />
        )}
        {visible.map((video, offset) => {
          const idx = clampedStart + offset;
          return (
            <div
              className="shelf-tile"
              key={`${id}:${video.id}:${idx}`}
              onFocusCapture={() => shiftWindowForFocus(idx)}
            >
              <VideoCard
                video={video}
                focusId={`shelf:${id}:${idx}`}
                onOpen={(v) => onOpen(v, items, idx)}
                variant={variant}
              />
            </div>
          );
        })}
        {total > endIdx && (
          <div style={spacer(total - endIdx)} aria-hidden="true" />
        )}
      </div>
    </section>
  );
};

interface VirtualizedGridProps {
  prefix: string;
  items: readonly VideoItem[];
  pageSize?: number;
  onOpen: (video: VideoItem, queue?: readonly VideoItem[], index?: number) => void;
}

/**
 * Bounded sliding-window grid: keeps at most `pageSize` cards mounted in the DOM
 * at once (W18) with D-pad `<Focusable>` Previous / Load-more window buttons so
 * ALL items (e.g. 26/26 or 200/200) are reachable via remote (W02).
 */
export const VirtualizedGrid: React.FC<VirtualizedGridProps> = ({
  prefix,
  items,
  pageSize = 24,
  onOpen,
}) => {
  const [windowStart, setWindowStart] = useState(0);
  const focusPage = useRef(false);

  // Reset to start when dataset shrinks (e.g. new search query / tab switch)
  useEffect(() => {
    setWindowStart((prev) => (prev >= items.length ? 0 : prev));
  }, [items.length, prefix]);

  const end = Math.min(items.length, windowStart + pageSize);
  const shown = useMemo(() => items.slice(windowStart, end), [items, windowStart, end]);

  useEffect(() => {
    if (!focusPage.current) return;
    focusPage.current = false;
    focusManager.focus(`grid:${prefix}:${windowStart}`);
  }, [prefix, windowStart]);

  const goWindow = (nextStart: number) => {
    const clamped = Math.max(0, Math.min(Math.max(0, items.length - 1), nextStart));
    focusPage.current = true;
    setWindowStart(clamped);
  };

  return (
    <div>
      {windowStart > 0 && (
        <div style={{ display: 'flex', justifyContent: 'center', paddingBottom: 14 }}>
          <Focusable
            focusId={`grid:${prefix}:prev`}
            className="pill-btn"
            onClick={() => goWindow(windowStart - pageSize)}
          >
            {t('Previous')} ({windowStart})
          </Focusable>
        </div>
      )}

      <div className="video-grid">
        {shown.map((video, offset) => {
          const idx = windowStart + offset;
          return (
            <VideoCard
              key={`${prefix}:${video.id}:${idx}`}
              video={video}
              focusId={`grid:${prefix}:${idx}`}
              onOpen={(v) => onOpen(v, items, idx)}
            />
          );
        })}
      </div>

      {end < items.length && (
        <div style={{ display: 'flex', justifyContent: 'center', paddingBottom: 24 }}>
          <Focusable
            focusId={`grid:${prefix}:more`}
            className="pill-btn"
            onClick={() => goWindow(end)}
          >
            {t('Load more')} (+{items.length - end})
          </Focusable>
        </div>
      )}
    </div>
  );
};
