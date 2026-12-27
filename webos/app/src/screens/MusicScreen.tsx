import React, { useEffect, useState } from 'react';
import type { VideoItem } from '../types';
import { Focusable } from '../components/Focusable';
import { VirtualizedGrid } from '../components/VirtualizedShelf';
import { myTubeClient } from '../luna';
import { t } from '../i18n';

interface MusicScreenProps {
  onOpenAudio: (video: VideoItem, queue?: readonly VideoItem[], index?: number) => void;
  onStartScreensaver: () => void;
}

export const MusicScreen: React.FC<MusicScreenProps> = ({
  onOpenAudio,
  onStartScreensaver,
}) => {
  const [tracks, setTracks] = useState<VideoItem[]>([]);

  useEffect(() => {
    let alive = true;
    myTubeClient
      .search('acoustic music')
      .then((res) => {
        if (alive) setTracks(res.items);
      })
      .catch(() => {});
    return () => {
      alive = false;
    };
  }, []);

  return (
    <div>
      <div className="stage-header">
        <div>
          <h1 className="stage-title">{t('Music')}</h1>
          <div className="stage-subtitle">{t('Audio only mode')}</div>
        </div>
        <Focusable
          focusId="music:saver"
          className="pill-btn"
          onClick={onStartScreensaver}
        >
          {t('OLED Black')}
        </Focusable>
      </div>

      <VirtualizedGrid
        prefix="music"
        items={tracks}
        onOpen={(v, q, i) => onOpenAudio(v, q, i)}
      />
    </div>
  );
};
