import React, { useCallback, useEffect, useState } from 'react';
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
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const load = useCallback(() => {
    setLoading(true);
    setError('');
    myTubeClient
      .search('acoustic music')
      .then((res) => {
        setTracks(res.items);
        setLoading(false);
      })
      .catch((err) => {
        setLoading(false);
        setError(err instanceof Error ? err.message : t('Something went wrong'));
      });
  }, []);

  useEffect(() => {
    load();
  }, [load]);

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

      {loading ? (
        <div className="stage-subtitle">{t('Loading…')}</div>
      ) : error ? (
        <div>
          <div className="stage-subtitle" style={{ marginBottom: 14 }}>
            {error}
          </div>
          <Focusable focusId="music:retry" className="pill-btn is-primary" onClick={load}>
            {t('Try again')}
          </Focusable>
        </div>
      ) : tracks.length === 0 ? (
        <div className="stage-subtitle">{t('Nothing here yet')}</div>
      ) : (
        <VirtualizedGrid
          prefix="music"
          items={tracks}
          onOpen={(v, q, i) => onOpenAudio(v, q, i)}
        />
      )}
    </div>
  );
};
