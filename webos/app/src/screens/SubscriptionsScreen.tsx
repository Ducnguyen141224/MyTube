import React, { useEffect, useState } from 'react';
import type { ChannelSummary, VideoItem } from '../types';
import { Focusable } from '../components/Focusable';
import { VirtualizedGrid } from '../components/VirtualizedShelf';
import { myTubeClient } from '../luna';
import { t } from '../i18n';

interface SubscriptionsScreenProps {
  onOpenWatch: (video: VideoItem, queue?: readonly VideoItem[], index?: number) => void;
  onOpenChannel: (channelId: string) => void;
}

export const SubscriptionsScreen: React.FC<SubscriptionsScreenProps> = ({
  onOpenWatch,
  onOpenChannel,
}) => {
  const [channels, setChannels] = useState<ChannelSummary[]>([]);
  const [videos, setVideos] = useState<VideoItem[]>([]);
  const [selectedChannel, setSelectedChannel] = useState<string>('all');

  useEffect(() => {
    let alive = true;
    myTubeClient
      .subscriptions()
      .then((res) => {
        if (!alive) return;
        setChannels(res.channels);
        setVideos(res.videos);
      })
      .catch(() => {});
    return () => {
      alive = false;
    };
  }, []);

  const shownVideos =
    selectedChannel === 'all'
      ? videos
      : videos.filter((v) => v.channelId === selectedChannel);

  return (
    <div>
      <h1 className="stage-title">{t('Subscriptions')}</h1>

      <div className="channel-strip scroll-x">
        <Focusable
          focusId="subs:ch:all"
          className={`tv-chip ${selectedChannel === 'all' ? 'is-active' : ''}`}
          onClick={() => setSelectedChannel('all')}
        >
          {t('All')}
        </Focusable>
        {channels.map((ch) => (
          <Focusable
            key={ch.id}
            focusId={`subs:ch:${ch.id}`}
            className="channel-chip-card"
            onClick={() => {
              setSelectedChannel(ch.id);
              onOpenChannel(ch.id);
            }}
          >
            {ch.avatar && <img src={ch.avatar} alt="" />}
            <span style={{ fontSize: 14, textAlign: 'center' }}>{ch.name}</span>
          </Focusable>
        ))}
      </div>

      {shownVideos.length ? (
        <VirtualizedGrid
          prefix="subs"
          items={shownVideos}
          onOpen={(v, q, i) => onOpenWatch(v, q, i)}
        />
      ) : (
        <div className="stage-subtitle">{t('Nothing here yet')}</div>
      )}
    </div>
  );
};
