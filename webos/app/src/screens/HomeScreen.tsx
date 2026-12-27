import React, { useCallback, useEffect, useRef, useState } from 'react';
import type { HomeResponse, VideoItem } from '../types';
import { Focusable } from '../components/Focusable';
import { VirtualizedShelf } from '../components/VirtualizedShelf';
import { myTubeClient } from '../luna';
import { RequestGuard } from '../lib/requestGuard';
import { focusManager } from '../lib/spatialNav';
import { t } from '../i18n';

interface HomeScreenProps {
  hideShorts: boolean;
  hideLive: boolean;
  hideWatched: boolean;
  onOpenWatch: (video: VideoItem, queue?: readonly VideoItem[], index?: number) => void;
}

export const HomeScreen: React.FC<HomeScreenProps> = ({
  hideShorts,
  hideLive,
  hideWatched,
  onOpenWatch,
}) => {
  const [data, setData] = useState<HomeResponse | null>(null);
  const [activeChip, setActiveChip] = useState('all');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const guardRef = useRef(new RequestGuard());
  const focusTimerRef = useRef<number | null>(null);

  const load = useCallback((chipParams?: string) => {
    const reqId = guardRef.current.next();
    setError(null);
    setLoading(true);
    myTubeClient
      .home(chipParams && chipParams !== 'all' ? { chipParams } : undefined)
      .then((res) => {
        if (!guardRef.current.isLatest(reqId)) return; // Discard stale chip response (W06)
        setData(res);
        setLoading(false);
        if (focusTimerRef.current) window.clearTimeout(focusTimerRef.current);
        focusTimerRef.current = window.setTimeout(() => {
          if (!focusManager.getFocusedId()?.startsWith('rail:')) {
            focusManager.focus('shelf:shelf_continue:0', { scroll: false }) ||
              focusManager.focusScope('main');
          }
        }, 50);
      })
      .catch(() => {
        if (!guardRef.current.isLatest(reqId)) return;
        setLoading(false);
        setError(t('Failed to load home feed'));
      });
  }, []);

  useEffect(() => {
    load();
    return () => {
      guardRef.current.invalidate();
      if (focusTimerRef.current) window.clearTimeout(focusTimerRef.current);
    };
  }, [load]);

  if (error) {
    return (
      <div>
        <h1 className="stage-title">{t('Home')}</h1>
        <p className="stage-subtitle">{error}</p>
        <Focusable
          focusId="home:retry"
          className="pill-btn is-primary"
          onClick={() => load(activeChip)}
        >
          {t('Try again')}
        </Focusable>
      </div>
    );
  }

  if (!data) {
    return <div className="stage-subtitle">{t('Loading…')}</div>;
  }

  const filterVideos = (items: VideoItem[]) =>
    items.filter((v) => {
      if (hideShorts && v.isShort) return false;
      if (hideLive && v.isLive) return false;
      if (hideWatched && v.isWatched) return false;
      return true;
    });

  return (
    <div>
      {data.chips.length > 0 && (
        <div className="chips-row scroll-x" role="tablist" aria-label={t('Filters')}>
          {data.chips.map((chip) => (
            <Focusable
              key={chip.id}
              focusId={`home:chip:${chip.id}`}
              className={`tv-chip ${activeChip === chip.id ? 'is-active' : ''}`}
              onClick={() => {
                setActiveChip(chip.id);
                load(chip.id);
              }}
            >
              {chip.label}
            </Focusable>
          ))}
        </div>
      )}

      {loading && (
        <div className="stage-subtitle" style={{ padding: '4px 4px 12px' }}>
          {t('Loading…')}
        </div>
      )}

      {data.shelves.map((shelf) => {
        if (shelf.kind === 'shorts' && hideShorts) return null;
        const filtered = filterVideos(shelf.items);
        if (!filtered.length) return null;
        return (
          <VirtualizedShelf
            key={shelf.id}
            id={shelf.id}
            title={shelf.title || undefined}
            items={filtered}
            variant={shelf.kind === 'shorts' ? 'short' : 'standard'}
            onOpen={(v, q, i) => onOpenWatch(v, q, i)}
          />
        );
      })}
    </div>
  );
};
