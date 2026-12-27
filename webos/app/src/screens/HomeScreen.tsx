import React, { useCallback, useEffect, useRef, useState } from 'react';
import type { HomeResponse, VideoItem, VideoShelf } from '../types';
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
  const [continueItems, setContinueItems] = useState<VideoItem[]>([]);
  const [activeChip, setActiveChip] = useState('all');
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const guardRef = useRef(new RequestGuard());
  const [shorts, setShorts] = useState<VideoItem[]>([]);
  const [moreFailed, setMoreFailed] = useState(false);
  const focusAfterLoad = useRef(false);
  const firstAddedShelf = useRef<number | null>(null);

  const load = useCallback((chipParams?: string) => {
    const reqId = guardRef.current.next();
    setError(null);
    setLoadingMore(false);
    firstAddedShelf.current = null;
    setMoreFailed(false);
    setLoading(true);
    myTubeClient
      .home(chipParams && chipParams !== 'all' ? { chipParams } : undefined)
      .then((res) => {
        if (!guardRef.current.isLatest(reqId)) return; // Discard stale chip response (W06)
        focusAfterLoad.current = true;
        setData((prev) => chipParams && prev?.source === 'account' && res.source === 'account'
          ? { ...res, chips: prev.chips } : res);
        setLoading(false);
      })
      .catch(() => {
        if (!guardRef.current.isLatest(reqId)) return;
        setLoading(false);
        setError(t('Failed to load home feed'));
      });
  }, []);

  const loadMoreShelves = useCallback(() => {
    if (!data?.continuation || loading || loadingMore) return;
    const reqId = guardRef.current.next();
    setMoreFailed(false);
    setLoadingMore(true);
    myTubeClient
      .home({
        chipParams: activeChip !== 'all' ? activeChip : undefined,
        continuation: data.continuation,
      })
      .then((res) => {
        if (!guardRef.current.isLatest(reqId)) return;
        if (focusManager.getFocusedId() === 'home:more') firstAddedShelf.current = data.shelves.length;
        setData((prev) => {
          if (!prev) return res;
          const merged = [...prev.shelves];
          for (const shelf of res.shelves) {
            const index = merged.findIndex((s) => s.id === shelf.id && s.title === shelf.title);
            if (index < 0) {
              const duplicate = merged.some((s) => s.id === shelf.id);
              merged.push(duplicate ? { ...shelf, id: `${shelf.id}_p${merged.length}` } : shelf);
              continue;
            }
            const current = merged[index];
            const seen = new Set(current.items.map((item) => item.id));
            const extra = shelf.items.filter((item) => {
              if (seen.has(item.id)) return false;
              seen.add(item.id);
              return true;
            });
            if (extra.length) merged[index] = { ...current, items: [...current.items, ...extra] };
          }
          return {
            ...prev,
            shelves: merged,
            continuation: res.continuation === prev.continuation ? undefined : res.continuation,
          };
        });
        setLoadingMore(false);
      })
      .catch(() => {
        if (!guardRef.current.isLatest(reqId)) return;
        setMoreFailed(true);
        setLoadingMore(false);
      });
  }, [data, loading, loadingMore, activeChip]);

  useEffect(() => {
    load();
    myTubeClient
      .library()
      .then((lib) => {
        const resumable = lib.history
          .filter(
            (v) =>
              (typeof v.resumePercent === 'number' && v.resumePercent > 0) ||
              (typeof v.resumeSec === 'number' && v.resumeSec > 0)
          )
          .slice(0, 8);
        setContinueItems(resumable);
      })
      .catch(() => {});
    return () => {
      guardRef.current.invalidate();
    };
  }, [load]);

  const needsShorts = !hideShorts && activeChip === 'all' && data && data.source !== 'account'
    && !data.shelves.some((s) => s.kind === 'shorts') && shorts.length === 0;
  useEffect(() => {
    if (!needsShorts) return;
    let active = true;
    myTubeClient.shorts(true).then((items) => {
      if (active) setShorts(items);
    }).catch(() => {});
    return () => { active = false; };
  }, [needsShorts]);

  useEffect(() => {
    if (loading) return;
    const shouldFocus = focusAfterLoad.current;
    focusAfterLoad.current = false;
    const added = firstAddedShelf.current;
    firstAddedShelf.current = null;
    if (focusManager.getActiveScope() !== 'main') return;
    if (error) focusManager.focus('home:retry');
    else if (shouldFocus) {
      const first = document.querySelector<HTMLElement>('.home-view .shelf-track [data-focus-id]');
      focusManager.focusScope('main', first?.dataset.focusId);
    } else if (added !== null && data) {
      for (const shelf of data.shelves.slice(added)) {
        if (focusManager.focus(`shelf:${shelf.id}:0`)) return;
      }
      if (!focusManager.getFocusedId()) {
        const rows = document.querySelectorAll('.home-view .shelf-track');
        const last = rows[rows.length - 1]?.querySelector<HTMLElement>('[data-focus-id]');
        focusManager.focusScope('main', last?.dataset.focusId);
      }
    }
  }, [data, loading, error]);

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

  const shelves: VideoShelf[] = [];
  if (activeChip === 'all' && continueItems.length > 0) {
    shelves.push({
      id: 'shelf_continue_watching',
      title: t('Continue watching'),
      kind: 'videos',
      items: continueItems,
    });
  }
  shelves.push(...data.shelves);
  if (activeChip === 'all' && !hideShorts && shorts.length && data.source !== 'account' &&
      !data.shelves.some((s) => s.kind === 'shorts')) {
    shelves.push({ id: 'home_shorts', title: 'Shorts', kind: 'shorts', items: shorts });
  }

  return (
    <div className="home-view">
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

      {shelves.map((shelf) => {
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

      {data.continuation && (
        <div style={{ display: 'flex', justifyContent: 'center', padding: '8px 0 32px' }}>
          <Focusable
            focusId="home:more"
            className="pill-btn"
            onClick={loadMoreShelves}
          >
            {loadingMore ? t('Loading…') : moreFailed ? t('Try again') : t('Load more shelves')}
          </Focusable>
        </div>
      )}
    </div>
  );
};
