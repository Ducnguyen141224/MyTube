import React from 'react';
import type { StatsForNerdsData } from '../types';
import { t } from '../i18n';

interface StatsOverlayProps {
  stats: StatsForNerdsData;
}

export const StatsOverlay: React.FC<StatsOverlayProps> = ({ stats }) => {
  const na = t('N/A');
  return (
    <div className="stats-overlay" role="status" aria-live="polite">
      <div style={{ fontWeight: 700, marginBottom: 8, color: 'var(--accent)' }}>
        {t('Stats for nerds')}
      </div>
      <div className="stats-row">
        <span>{t('Video ID')}</span>
        <span>{stats.videoId}</span>
      </div>
      <div className="stats-row">
        <span>{t('Resolution')}</span>
        <span>{stats.resolution || na}</span>
      </div>
      <div className="stats-row">
        <span>{t('Video codec')}</span>
        <span>{stats.codec || na}</span>
      </div>
      <div className="stats-row">
        <span>{t('Audio codec')}</span>
        <span>{stats.audioCodec || na}</span>
      </div>
      <div className="stats-row">
        <span>{t('Connection speed')}</span>
        <span>{stats.bandwidthKbps !== null ? t('{0} kbps', stats.bandwidthKbps) : na}</span>
      </div>
      <div className="stats-row">
        <span>{t('Buffer health')}</span>
        <span>{stats.bufferAheadSec !== null ? t('{0} s', stats.bufferAheadSec) : na}</span>
      </div>
      <div className="stats-row">
        <span>{t('Dropped frames')}</span>
        <span>
          {stats.droppedFrames !== null &&
          Number.isFinite(stats.droppedFrames) &&
          stats.totalFrames !== null &&
          Number.isFinite(stats.totalFrames)
            ? `${stats.droppedFrames} / ${stats.totalFrames}`
            : na}
        </span>
      </div>
      <div className="stats-row">
        <span>{t('Speed')}</span>
        <span>{stats.playbackRate.toFixed(2)}×</span>
      </div>
      <div className="stats-row">
        <span>{t('Video engine')}</span>
        <span>{stats.client || na}</span>
      </div>
      <div className="stats-row">
        <span>DOM / LRU</span>
        <span>
          {stats.domNodes} / {stats.cacheEntries}
        </span>
      </div>
    </div>
  );
};
