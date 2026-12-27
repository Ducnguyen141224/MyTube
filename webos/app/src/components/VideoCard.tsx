import React, { useEffect } from 'react';
import type { VideoItem } from '../types';
import { Focusable } from './Focusable';
import { ChannelAvatar } from './ChannelAvatar';
import { formatTime } from '../lib/seekMath';
import { thumbnailCache } from '../lib/lru';
import { t } from '../i18n';

interface VideoCardProps {
  video: VideoItem;
  focusId: string;
  scope?: string;
  onOpen: (video: VideoItem) => void;
  variant?: 'standard' | 'short';
}

export const VideoCard: React.FC<VideoCardProps> = React.memo(
  ({ video, focusId, scope = 'main', onOpen, variant = 'standard' }) => {
    useEffect(() => {
      if (video.thumbnail) {
        thumbnailCache.set(video.id, video.thumbnail);
      }
    }, [video.id, video.thumbnail]);

    const progressPct =
      typeof video.resumePercent === 'number' && video.resumePercent > 0
        ? Math.min(100, Math.max(2, video.resumePercent > 1 ? video.resumePercent : video.resumePercent * 100))
        : video.resumeSec && video.durationSec > 0
          ? Math.min(100, Math.max(2, (video.resumeSec / video.durationSec) * 100))
          : 0;

    if (variant === 'short') {
      return (
        <Focusable
          focusId={focusId}
          scope={scope}
          className="short-card"
          onClick={() => onOpen(video)}
          aria-label={video.title}
        >
          <div className="short-thumb-wrap">
            {video.thumbnail && (
              <img
                src={video.thumbnail}
                alt=""
                loading="lazy"
                decoding="async"
                className="video-thumb"
              />
            )}
            <span className="thumb-duration">{t('SHORTS')}</span>
          </div>
          <div className="short-caption">{video.title}</div>
          {video.viewsText && <div className="video-sub">{video.viewsText}</div>}
        </Focusable>
      );
    }

    const durationLabel = video.isLive
      ? t('LIVE')
      : video.durationText || (video.durationSec > 0 ? formatTime(video.durationSec) : '');

    return (
      <Focusable
        focusId={focusId}
        scope={scope}
        className="video-card"
        onClick={() => onOpen(video)}
        aria-label={video.title}
      >
        <div className="video-thumb-wrap">
          {video.thumbnail && (
            <img
              src={video.thumbnail}
              alt=""
              loading="lazy"
              decoding="async"
              className="video-thumb"
            />
          )}
          <div className="thumb-badges-tl">
            {video.isLive && <span className="thumb-badge is-live">{t('● LIVE')}</span>}
            {video.badges?.includes('HDR') && (
              <span className="thumb-badge is-hdr">HDR</span>
            )}
            {video.badges?.includes('4K') && <span className="thumb-badge">4K</span>}
            {video.isWatched && <span className="thumb-badge">{t('Watched')}</span>}
          </div>
          {durationLabel && !video.isLive && (
            <span className="thumb-duration">{durationLabel}</span>
          )}
          {progressPct > 0 && (
            <div className="thumb-progress-track">
              <div
                className="thumb-progress-fill"
                style={{ width: `${progressPct.toFixed(1)}%` }}
              />
            </div>
          )}
        </div>
        <div className="video-meta-row">
          {(video.channelName || video.channelAvatar) && <ChannelAvatar
            src={video.channelAvatar}
            name={video.channelName}
            id={video.channelId || video.channelName}
            size={36}
            className="video-channel-avatar"
          />}
          <div className="video-text">
            <h3 className="video-title">{video.title}</h3>
            {video.channelName && <div className="video-sub">{video.channelName}</div>}
            {(video.viewsText || (!video.isLive && video.publishedText)) && (
              <div className="video-sub">
                {[video.viewsText, !video.isLive && video.publishedText].filter(Boolean).join(' · ')}
              </div>
            )}
          </div>
        </div>
      </Focusable>
    );
  }
);
