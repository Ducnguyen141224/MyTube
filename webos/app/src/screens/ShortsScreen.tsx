import React, { useEffect, useState } from 'react';
import type { VideoItem } from '../types';
import { Focusable } from '../components/Focusable';
import { myTubeClient } from '../luna';
import { getLocalReaction, setLocalReaction } from '../lib/localReactions';
import { IconArrowDown, IconArrowUp, IconComment, IconLike } from '../lib/icons';
import { LG_KEYS } from '../lib/spatialNav';
import { t } from '../i18n';

interface ShortsScreenProps {
  onOpenWatch: (video: VideoItem, queue?: readonly VideoItem[], index?: number, openComments?: boolean) => void;
  disabled?: boolean;
}

/**
 * Shorts screen using a SINGLE shared video viewport slot (never creates
 * multiple concurrent video elements / decoders on LG webOS).
 */
export const ShortsScreen: React.FC<ShortsScreenProps> = ({ onOpenWatch, disabled }) => {
  const [items, setItems] = useState<VideoItem[]>([]);
  const [index, setIndex] = useState(0);
  const [error, setError] = useState('');
  const [likedIds, setLikedIds] = useState<Set<string>>(() => new Set());
  const [toast, setToast] = useState('');

  useEffect(() => {
    let alive = true;
    myTubeClient
      .shorts()
      .then((list) => {
        if (!alive) return;
        setItems(list);
        const liked = new Set<string>();
        for (const v of list) {
          if (getLocalReaction(v.id) === 'like') liked.add(v.id);
        }
        setLikedIds(liked);
      })
      .catch((err) => {
        if (alive) setError(err instanceof Error ? err.message : t('Failed to load Shorts'));
      });
    return () => {
      alive = false;
    };
  }, []);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (disabled || !items.length) return;
      if (e.keyCode === LG_KEYS.DOWN || e.keyCode === LG_KEYS.CH_UP) {
        setIndex((i) => Math.min(items.length - 1, i + 1));
      } else if (e.keyCode === LG_KEYS.UP || e.keyCode === LG_KEYS.CH_DOWN) {
        setIndex((i) => Math.max(0, i - 1));
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [items.length, disabled]);

  if (error) {
    return (
      <div>
        <div className="stage-subtitle" style={{ marginBottom: 14 }}>
          {error}
        </div>
        <Focusable
          focusId="shorts:retry"
          className="pill-btn is-primary"
          onClick={() => {
            setError('');
            myTubeClient.shorts().then(setItems).catch((e) => setError(String(e)));
          }}
        >
          {t('Try again')}
        </Focusable>
      </div>
    );
  }

  const current = items[index];
  if (!current) {
    return <div className="stage-subtitle">{t('Loading…')}</div>;
  }

  const isLiked = likedIds.has(current.id);

  return (
    <div className="shorts-stage">
      <div className="shorts-frame">
        <img src={current.thumbnail} alt="" />
        <div className="shorts-overlay-info">
          <div style={{ fontWeight: 700, fontSize: 20, marginBottom: 6 }}>
            @{current.channelName}
          </div>
          <div style={{ fontSize: 17 }}>{current.title}</div>
          <div className="stage-subtitle" style={{ marginTop: 6 }}>
            {index + 1} / {items.length}
          </div>
          {toast && (
            <div style={{ marginTop: 8, fontSize: 14, color: 'var(--accent)' }}>{toast}</div>
          )}
        </div>
      </div>

      <div className="shorts-actions">
        <Focusable
          focusId="shorts:prev"
          className="osd-icon-btn"
          aria-label={t('Previous')}
          onClick={() => setIndex((i) => Math.max(0, i - 1))}
        >
          <IconArrowUp size={22} />
        </Focusable>
        <Focusable
          focusId="shorts:play"
          className="pill-btn is-accent"
          onClick={() => onOpenWatch(current, items, index)}
        >
          {t('Watch now')}
        </Focusable>
        <Focusable
          focusId="shorts:like"
          className={`osd-icon-btn ${isLiked ? 'is-active' : ''}`}
          aria-label={t('Like')}
          onClick={() => {
            const nextLiked = !isLiked;
            setLocalReaction(current.id, nextLiked ? 'like' : 'none');
            setLikedIds((prev) => {
              const copy = new Set(prev);
              if (nextLiked) copy.add(current.id);
              else copy.delete(current.id);
              return copy;
            });
            setToast(t('Like saved locally. Sign in to sync with YouTube'));
            window.setTimeout(() => setToast(''), 2500);
          }}
        >
          <IconLike size={22} />
        </Focusable>
        <Focusable
          focusId="shorts:comments"
          className="osd-icon-btn"
          aria-label={t('Comments')}
          onClick={() => onOpenWatch(current, items, index, true)}
        >
          <IconComment size={22} />
        </Focusable>
        <Focusable
          focusId="shorts:next"
          className="osd-icon-btn"
          aria-label={t('Next')}
          onClick={() => setIndex((i) => Math.min(items.length - 1, i + 1))}
        >
          <IconArrowDown size={22} />
        </Focusable>
      </div>
    </div>
  );
};
