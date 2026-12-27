import React, { useCallback, useEffect, useState } from 'react';
import type { AccountProfile, ChannelSummary, VideoItem } from '../types';
import { Focusable } from '../components/Focusable';
import { ChannelAvatar } from '../components/ChannelAvatar';
import { VirtualizedGrid } from '../components/VirtualizedShelf';
import { myTubeClient } from '../luna';
import { t } from '../i18n';

interface SubscriptionsScreenProps {
  account: AccountProfile;
  onOpenWatch: (video: VideoItem, queue?: readonly VideoItem[], index?: number) => void;
  onOpenChannel: (channelId: string) => void;
  onOpenAccount: () => void;
}

export const SubscriptionsScreen: React.FC<SubscriptionsScreenProps> = ({
  account,
  onOpenWatch,
  onOpenChannel,
  onOpenAccount,
}) => {
  const [channels, setChannels] = useState<ChannelSummary[]>([]);
  const [videos, setVideos] = useState<VideoItem[]>([]);
  const [continuation, setContinuation] = useState<string | undefined>(undefined);
  const [selectedChannel, setSelectedChannel] = useState<string>('all');
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState('');

  const load = useCallback(async (opts?: { refresh?: boolean; continuation?: string }) => {
    if (opts?.continuation) setLoadingMore(true);
    else setLoading(true);
    setError('');
    try {
      const res = await myTubeClient.subscriptions(opts);
      setChannels(res.channels);
      setContinuation(res.continuation);
      setVideos((prev) =>
        opts?.continuation ? [...prev, ...res.videos] : res.videos
      );
    } catch (err) {
      setError(err instanceof Error ? err.message : t('Something went wrong'));
    } finally {
      setLoading(false);
      setLoadingMore(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load, account.signedIn]);

  const shownVideos =
    selectedChannel === 'all'
      ? videos
      : videos.filter((v) => v.channelId === selectedChannel);

  return (
    <div>
      <div className="stage-header">
        <h1 className="stage-title">{t('Subscriptions')}</h1>
        <Focusable
          focusId="subs:refresh"
          className="pill-btn"
          onClick={() => void load({ refresh: true })}
        >
          {loading ? t('Loading subscriptions…') : t('Sync from account')}
        </Focusable>
      </div>

      {channels.length > 0 && (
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
              className={`channel-chip-card ${selectedChannel === ch.id ? 'is-selected' : ''}`}
              onClick={() => {
                if (selectedChannel === ch.id) {
                  onOpenChannel(ch.id);
                } else {
                  setSelectedChannel(ch.id);
                }
              }}
            >
              <ChannelAvatar src={ch.avatar} name={ch.name} id={ch.id} size={68} />
              <span style={{ fontSize: 14, textAlign: 'center', lineHeight: 1.2 }}>
                {ch.name}
              </span>
            </Focusable>
          ))}
        </div>
      )}

      {selectedChannel !== 'all' && (
        <div style={{ marginBottom: 14 }}>
          <Focusable
            focusId="subs:open-channel"
            className="pill-btn"
            onClick={() => onOpenChannel(selectedChannel)}
          >
            {t('Channel')}
          </Focusable>
        </div>
      )}

      {error ? (
        <div>
          <div className="stage-subtitle" style={{ marginBottom: 14 }}>
            {error}
          </div>
          <Focusable
            focusId="subs:retry"
            className="pill-btn is-primary"
            onClick={() => void load({ refresh: true })}
          >
            {t('Try again')}
          </Focusable>
        </div>
      ) : loading && videos.length === 0 ? (
        <div className="stage-subtitle">{t('Loading subscriptions…')}</div>
      ) : shownVideos.length > 0 ? (
        <>
          <VirtualizedGrid
            prefix="subs"
            items={shownVideos}
            onOpen={(v, q, i) => onOpenWatch(v, q, i)}
          />
          {continuation && selectedChannel === 'all' && (
            <div style={{ display: 'flex', justifyContent: 'center', paddingBottom: 24 }}>
              <Focusable
                focusId="subs:more"
                className="pill-btn"
                onClick={() => void load({ continuation })}
              >
                {loadingMore ? t('Loading…') : t('Load more')}
              </Focusable>
            </div>
          )}
        </>
      ) : channels.length === 0 && !account.signedIn ? (
        <div className="settings-card" style={{ maxWidth: 680 }}>
          <div className="stage-subtitle" style={{ marginBottom: 18, fontSize: 19 }}>
            {t('Sign in to view your YouTube subscriptions')}
          </div>
          <Focusable
            focusId="subs:signin"
            className="pill-btn is-primary"
            onClick={onOpenAccount}
          >
            {t('Sign in now')}
          </Focusable>
        </div>
      ) : (
        <div className="stage-subtitle">{t('Nothing here yet')}</div>
      )}
    </div>
  );
};
