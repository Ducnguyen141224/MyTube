import React, { useEffect, useState } from 'react';
import type { PlaylistSummary, VideoItem } from '../types';
import { Focusable } from '../components/Focusable';
import { VirtualizedGrid } from '../components/VirtualizedShelf';
import { myTubeClient } from '../luna';
import { t } from '../i18n';

interface PlaylistScreenProps {
  playlistId: string;
  onOpenWatch: (video: VideoItem, queue?: readonly VideoItem[], index?: number) => void;
}

export const PlaylistScreen: React.FC<PlaylistScreenProps> = ({ playlistId, onOpenWatch }) => {
  const [info, setInfo] = useState<PlaylistSummary | null>(null);
  const [videos, setVideos] = useState<VideoItem[]>([]);

  useEffect(() => {
    let alive = true;
    myTubeClient
      .playlist(playlistId)
      .then((res) => {
        if (!alive) return;
        setInfo(res.info);
        setVideos(res.videos);
      })
      .catch(() => {});
    return () => {
      alive = false;
    };
  }, [playlistId]);

  if (!info) return <div className="stage-subtitle">{t('Loading…')}</div>;

  return (
    <div>
      <div className="stage-header">
        <div>
          <h1 className="stage-title">{info.title}</h1>
          <div className="stage-subtitle">
            {[info.author, t('{0} videos', info.videoCount)].filter(Boolean).join(' · ')}
          </div>
        </div>
        {videos[0] && (
          <Focusable
            focusId="playlist:playall"
            className="pill-btn is-primary"
            onClick={() => onOpenWatch(videos[0], videos, 0)}
          >
            {t('Play')}
          </Focusable>
        )}
      </div>

      {videos.length ? (
        <VirtualizedGrid
          prefix={`pl-${playlistId}`}
          items={videos}
          onOpen={(v, q, i) => onOpenWatch(v, q, i)}
        />
      ) : (
        <div className="stage-subtitle">{t('This playlist is empty')}</div>
      )}
    </div>
  );
};
