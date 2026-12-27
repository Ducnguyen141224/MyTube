import React, { useEffect, useState } from 'react';
import type { LibraryData, VideoItem } from '../types';
import { Focusable } from '../components/Focusable';
import { VirtualizedGrid } from '../components/VirtualizedShelf';
import { myTubeClient } from '../luna';
import { t } from '../i18n';

interface LibraryScreenProps {
  onOpenWatch: (video: VideoItem, queue?: readonly VideoItem[], index?: number) => void;
  onOpenPlaylist: (playlistId: string) => void;
}

type LibraryTab = 'history' | 'watchLater' | 'liked' | 'favorites' | 'saved' | 'blocked';

export const LibraryScreen: React.FC<LibraryScreenProps> = ({
  onOpenWatch,
  onOpenPlaylist,
}) => {
  const [data, setData] = useState<LibraryData | null>(null);
  const [tab, setTab] = useState<LibraryTab>('history');

  useEffect(() => {
    let alive = true;
    myTubeClient
      .library()
      .then((res) => {
        if (alive) setData(res);
      })
      .catch(() => {});
    return () => {
      alive = false;
    };
  }, []);

  if (!data) return <div className="stage-subtitle">{t('Loading…')}</div>;

  const tabs: { id: LibraryTab; labelKey: string }[] = [
    { id: 'history', labelKey: 'History' },
    { id: 'watchLater', labelKey: 'Watch Later' },
    { id: 'liked', labelKey: 'Liked videos' },
    { id: 'favorites', labelKey: 'Favorites' },
    { id: 'saved', labelKey: 'Saved playlists' },
    { id: 'blocked', labelKey: 'Blocked channels' },
  ];

  return (
    <div>
      <h1 className="stage-title">{t('Library')}</h1>
      <div className="chips-row scroll-x">
        {tabs.map((tb) => (
          <Focusable
            key={tb.id}
            focusId={`lib:tab:${tb.id}`}
            className={`tv-chip ${tab === tb.id ? 'is-active' : ''}`}
            onClick={() => setTab(tb.id)}
          >
            {t(tb.labelKey)}
          </Focusable>
        ))}
      </div>

      {tab === 'history' && (
        <VirtualizedGrid
          prefix="lib-h"
          items={data.history}
          onOpen={(v, q, i) => onOpenWatch(v, q, i)}
        />
      )}
      {tab === 'watchLater' && (
        <VirtualizedGrid
          prefix="lib-wl"
          items={data.watchLater}
          onOpen={(v, q, i) => onOpenWatch(v, q, i)}
        />
      )}
      {tab === 'liked' && (
        <VirtualizedGrid
          prefix="lib-l"
          items={data.liked}
          onOpen={(v, q, i) => onOpenWatch(v, q, i)}
        />
      )}
      {tab === 'favorites' && (
        <VirtualizedGrid
          prefix="lib-f"
          items={data.favorites}
          onOpen={(v, q, i) => onOpenWatch(v, q, i)}
        />
      )}
      {tab === 'saved' && (
        <div className="video-grid">
          {data.savedPlaylists.map((pl) => (
            <Focusable
              key={pl.id}
              focusId={`lib:pl:${pl.id}`}
              className="video-card"
              onClick={() => onOpenPlaylist(pl.id)}
            >
              <div className="video-thumb-wrap">
                {pl.thumbnail && <img src={pl.thumbnail} alt="" className="video-thumb" />}
                <span className="thumb-duration">{t('{0} videos', pl.videoCount)}</span>
              </div>
              <div className="video-meta-row">
                <div className="video-text">
                  <h3 className="video-title">{pl.title}</h3>
                  <div className="video-sub">{pl.author}</div>
                </div>
              </div>
            </Focusable>
          ))}
        </div>
      )}
      {tab === 'blocked' && (
        <div>
          {data.blockedChannels.length === 0 ? (
            <div className="stage-subtitle">{t('Nothing here yet')}</div>
          ) : (
            data.blockedChannels.map((ch) => (
              <div key={ch.id} className="panel-row">
                <span>{ch.name}</span>
                <span>{t('Blocked')}</span>
              </div>
            ))
          )}
        </div>
      )}
    </div>
  );
};
