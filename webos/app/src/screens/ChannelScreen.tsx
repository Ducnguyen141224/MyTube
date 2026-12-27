import React, { useEffect, useRef, useState } from 'react';
import type { ChannelSummary, PlaylistSummary, VideoItem } from '../types';
import { Focusable } from '../components/Focusable';
import { ChannelAvatar } from '../components/ChannelAvatar';
import { VirtualizedGrid } from '../components/VirtualizedShelf';
import { myTubeClient } from '../luna';
import { RequestGuard } from '../lib/requestGuard';
import { t } from '../i18n';

interface ChannelScreenProps {
  channelId: string;
  onOpenWatch: (video: VideoItem, queue?: readonly VideoItem[], index?: number) => void;
  onOpenPlaylist?: (playlistId: string) => void;
}

interface ResolvedTab {
  id: string;
  title: string;
  params?: string;
}

export const ChannelScreen: React.FC<ChannelScreenProps> = ({
  channelId,
  onOpenWatch,
  onOpenPlaylist,
}) => {
  const [info, setInfo] = useState<ChannelSummary | null>(null);
  const [tabs, setTabs] = useState<ResolvedTab[]>([]);
  const [items, setItems] = useState<VideoItem[]>([]);
  const [playlists, setPlaylists] = useState<PlaylistSummary[]>([]);
  const [activeTab, setActiveTab] = useState<string>('videos');
  const [subscribed, setSubscribed] = useState(false);
  const [loading, setLoading] = useState(true);
  const guardRef = useRef(new RequestGuard());

  const loadTab = (cid: string, tabId: string, tabParams?: string) => {
    const reqId = guardRef.current.next();
    setLoading(true);
    setActiveTab(tabId);
    myTubeClient
      .channel(cid, tabParams)
      .then((res) => {
        if (!guardRef.current.isLatest(reqId)) return;
        setInfo(res.info);
        setSubscribed(Boolean(res.info.isSubscribed));
        if (res.tabs.length) setTabs(res.tabs);
        setItems(res.items);
        setPlaylists(res.playlists);
        setLoading(false);
      })
      .catch(() => {
        if (!guardRef.current.isLatest(reqId)) return;
        setLoading(false);
      });
  };

  useEffect(() => {
    loadTab(channelId, 'videos', undefined);
    return () => {
      guardRef.current.invalidate();
    };
  }, [channelId]);

  if (!info && loading) return <div className="stage-subtitle">{t('Loading…')}</div>;
  if (!info) return <div className="stage-subtitle">{t('Failed to load channel')}</div>;

  const displayTabs: ResolvedTab[] = tabs.length
    ? tabs
    : [
        { id: 'home', title: t('Home'), params: 'mock:home' },
        { id: 'videos', title: t('Videos'), params: 'mock:videos' },
        { id: 'shorts', title: t('Shorts'), params: 'mock:shorts' },
        { id: 'live', title: t('Live'), params: 'mock:live' },
        { id: 'playlists', title: t('Playlists'), params: 'mock:playlists' },
        { id: 'about', title: t('About'), params: 'mock:about' },
      ];

  return (
    <div>
      {info.banner && (
        <div className="channel-banner">
          <img src={info.banner} alt="" />
        </div>
      )}

      <div className="channel-hero-row">
        <ChannelAvatar
          src={info.avatar}
          name={info.name}
          id={info.id}
          size={88}
          className="channel-avatar-lg"
        />
        <div style={{ flex: 1 }}>
          <h1 className="stage-title">{info.name}</h1>
          <div className="stage-subtitle">
            {[info.handle, info.subscriberText, info.videoCountText]
              .filter(Boolean)
              .join(' · ')}
          </div>
        </div>
        <Focusable
          focusId="channel:sub"
          className={`pill-btn ${subscribed ? '' : 'is-primary'}`}
          onClick={() => {
            const next = !subscribed;
            setSubscribed(next);
            void myTubeClient.toggleSubscribe(info.id, info.name, next);
          }}
        >
          {subscribed ? t('Subscribed') : t('Subscribe')}
        </Focusable>
      </div>

      <div className="chips-row scroll-x">
        {displayTabs.map((tb) => (
          <Focusable
            key={`${tb.id}:${tb.params || tb.title}`}
            focusId={`channel:tab:${tb.id}`}
            className={`tv-chip ${activeTab === tb.id ? 'is-active' : ''}`}
            onClick={() => loadTab(channelId, tb.id, tb.params)}
          >
            {tb.title}
          </Focusable>
        ))}
      </div>

      {activeTab === 'about' ? (
        <div className="settings-card">
          <p className="panel-description">{info.description || t('Nothing here yet')}</p>
        </div>
      ) : loading ? (
        <div className="stage-subtitle">{t('Loading…')}</div>
      ) : activeTab === 'playlists' ? (
        playlists.length ? (
          <div className="video-grid">
            {playlists.map((pl) => (
              <Focusable
                key={pl.id}
                focusId={`ch:pl:${pl.id}`}
                className="video-card"
                onClick={() => onOpenPlaylist?.(pl.id)}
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
        ) : (
          <div className="stage-subtitle">{t('Nothing here yet')}</div>
        )
      ) : items.length ? (
        <VirtualizedGrid
          prefix={`ch-${channelId}-${activeTab}`}
          items={items}
          onOpen={(v, q, i) => onOpenWatch(v, q, i)}
        />
      ) : (
        <div className="stage-subtitle">{t('This channel has no content here')}</div>
      )}
    </div>
  );
};
