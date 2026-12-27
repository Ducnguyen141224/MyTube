import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type {
  AppSettings,
  CommentItem,
  LiveChatMessage,
  SponsorSegment,
  StatsForNerdsData,
  VideoDetails,
  VideoItem,
  WatchPanel,
} from '../types';
import { Focusable } from '../components/Focusable';
import { ChannelAvatar } from '../components/ChannelAvatar';
import { StatsOverlay } from '../components/StatsOverlay';
import { ShakaEngine } from '../player/ShakaEngine';
import { myTubeClient } from '../luna';
import {
  buildHeatmapPath,
  clampTime,
  computeChapterGaps,
  computeSponsorBands,
  computeStoryboardFrame,
  findActiveSponsorSegment,
  findChapterAt,
  formatTime,
  seekStepForRepeat,
} from '../lib/seekMath';
import { storyboardSpriteCache, thumbnailCache } from '../lib/lru';
import { getLocalReaction, setLocalReaction } from '../lib/localReactions';
import { parseAndDedupVtt, findActiveCue, type CaptionCue } from '../lib/captions';
import { focusManager, LG_KEYS } from '../lib/spatialNav';
import {
  IconCaptions,
  IconClose,
  IconComment,
  IconDescription,
  IconDislike,
  IconLike,
  IconNext,
  IconPause,
  IconPlay,
  IconPrev,
  IconSave,
  IconSettings,
} from '../lib/icons';
import { t } from '../i18n';

interface WatchScreenProps {
  videoId: string;
  initialSec?: number;
  initialTitle?: string;
  initialChannelName?: string;
  initialThumbnail?: string;
  initialAudioOnly?: boolean;
  settings: AppSettings;
  osdOpen: boolean;
  panel: WatchPanel;
  statsOpen: boolean;
  onSetOsdOpen: (open: boolean) => void;
  onSetPanel: (panel: WatchPanel) => void;
  onToggleStats: () => void;
  onUpdateSettings: (patch: Partial<AppSettings>) => void;
  onOpenChannel: (channelId: string) => void;
  onOpenVideo: (video: VideoItem) => void;
  onNextVideo?: () => void;
  onPrevVideo?: () => void;
}

const SPEED_OPTIONS = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2];

export const WatchScreen: React.FC<WatchScreenProps> = ({
  videoId,
  initialSec = 0,
  initialTitle,
  initialChannelName,
  initialThumbnail,
  initialAudioOnly = false,
  settings,
  osdOpen,
  panel,
  statsOpen,
  onSetOsdOpen,
  onSetPanel,
  onToggleStats,
  onUpdateSettings,
  onOpenChannel,
  onOpenVideo,
  onNextVideo,
  onPrevVideo,
}) => {
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const engineRef = useRef<ShakaEngine | null>(null);
  const holdTimerRef = useRef<number | null>(null);
  const seekRepeatRef = useRef(0);
  const autoHideRef = useRef<number | null>(null);
  const skipToastTimerRef = useRef<number | null>(null);
  const scrubTimerRef = useRef<number | null>(null);
  const dismissedSponsorsRef = useRef<Set<string>>(new Set());
  const sbMutedUuidRef = useRef<string | null>(null);
  const prevSpeedRef = useRef<number>(settings.defaultSpeed || 1);
  const currentTimeRef = useRef<number>(initialSec);
  const durationRef = useRef<number>(0);
  const incognitoRef = useRef<boolean>(settings.incognito);

  const [details, setDetails] = useState<VideoDetails | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [retryTick, setRetryTick] = useState(0);
  const [comments, setComments] = useState<CommentItem[]>([]);
  const [commentSort, setCommentSort] = useState<'top' | 'timed' | 'newest'>('top');
  const [commentSortTokens, setCommentSortTokens] = useState<{
    top?: string;
    newest?: string;
    timed?: string;
  }>({});
  const [chatMessages, setChatMessages] = useState<LiveChatMessage[]>([]);
  const [chatNext, setChatNext] = useState<string | undefined>(undefined);
  const [descTab, setDescTab] = useState<'description' | 'chapters'>('description');
  const [playing, setPlaying] = useState(true);
  const [currentTime, setCurrentTime] = useState(initialSec);
  const [duration, setDuration] = useState(0);
  const [bufferedEnd, setBufferedEnd] = useState(0);
  const [scrubPreviewSec, setScrubPreviewSec] = useState<number | null>(null);
  const [speedBoost, setSpeedBoost] = useState(false);
  const [playbackRate, setPlaybackRate] = useState(settings.defaultSpeed || 1);
  const [audioOnly, setAudioOnly] = useState(initialAudioOnly);
  const [loopEnabled, setLoopEnabled] = useState(false);
  const [sleepTimerMin, setSleepTimerMin] = useState<number>(0);
  const [liked, setLiked] = useState(() => getLocalReaction(videoId) === 'like');
  const [disliked, setDisliked] = useState(() => getLocalReaction(videoId) === 'dislike');
  const [subscribed, setSubscribed] = useState(false);
  const [captionsOn, setCaptionsOn] = useState(settings.captionsEnabled);
  const [captionCues, setCaptionCues] = useState<CaptionCue[]>([]);
  const [selectedCaptionIdx, setSelectedCaptionIdx] = useState(0);
  const [activeCaptionText, setActiveCaptionText] = useState('');
  const [actionToast, setActionToast] = useState('');
  const [savedPlaylists, setSavedPlaylists] = useState<{ watchLater: boolean; favorites: boolean }>({
    watchLater: false,
    favorites: false,
  });
  const [qualityIdx, setQualityIdx] = useState(-1); // -1 = Auto
  const [qualityOptions, setQualityOptions] = useState<
    { id: string; label: string; height: number }[]
  >([]);
  const [skipToast, setSkipToast] = useState<{
    segment: SponsorSegment;
    fromSec: number;
    mode: 'skipped' | 'ask';
  } | null>(null);
  const [stats, setStats] = useState<StatsForNerdsData | null>(null);
  const [playbackMode, setPlaybackMode] = useState<'shaka' | 'native' | 'mock'>('mock');
  const [focusedId, setFocusedId] = useState<string | null>(() => focusManager.getFocusedId());

  useEffect(() => {
    return focusManager.subscribe(() => {
      setFocusedId(focusManager.getFocusedId());
    });
  }, []);

  const bumpAutoHide = useCallback(() => {
    if (autoHideRef.current) window.clearTimeout(autoHideRef.current);
    if (!panel && !statsOpen && playing) {
      autoHideRef.current = window.setTimeout(() => {
        if (!panel) onSetOsdOpen(false);
      }, 5500);
    }
  }, [onSetOsdOpen, panel, playing, statsOpen]);

  // Keep live refs updated for unmount cleanup (avoids stale closures)
  useEffect(() => {
    currentTimeRef.current = currentTime;
  }, [currentTime]);
  useEffect(() => {
    durationRef.current = duration;
  }, [duration]);
  useEffect(() => {
    incognitoRef.current = settings.incognito;
  }, [settings.incognito]);

  // Load metadata + streams + SponsorBlock + keepAlive
  useEffect(() => {
    let alive = true;
    dismissedSponsorsRef.current.clear();
    sbMutedUuidRef.current = null;
    if (videoRef.current) videoRef.current.muted = false;
    setSkipToast(null);
    setLoadError(null);
    setComments([]);
    setCommentSort('top');
    setCommentSortTokens({});
    setChatMessages([]);
    setChatNext(undefined);
    setCaptionCues([]);
    setSelectedCaptionIdx(0);
    setQualityIdx(-1);
    setQualityOptions([]);
    setLiked(getLocalReaction(videoId) === 'like');
    setDisliked(getLocalReaction(videoId) === 'dislike');
    setCurrentTime(initialSec);
    currentTimeRef.current = initialSec;
    setActiveCaptionText('');

    myTubeClient.keepAlive(true, `watch:${videoId}`);

    Promise.all([
      myTubeClient.watch(videoId),
      myTubeClient
        .streams(videoId, {
          maxHeight:
            settings.defaultQuality === 'auto'
              ? undefined
              : Number(settings.defaultQuality),
          codecPref: settings.preferredCodec,
        })
        .catch(() => null),
      settings.sponsorBlockEnabled
        ? myTubeClient.sponsorSegments(videoId).catch(() => [])
        : Promise.resolve([]),
    ])
      .then(async ([watchMeta, streamInfo, sponsorSegments]) => {
        if (!alive) return;
        const merged: VideoDetails = {
          ...watchMeta,
          video: {
            ...watchMeta.video,
            title: watchMeta.video.title || initialTitle || '',
            channelName: watchMeta.video.channelName || initialChannelName || '',
            thumbnail: initialThumbnail || watchMeta.video.thumbnail,
          },
          hlsUrl: streamInfo?.hlsUrl ?? watchMeta.hlsUrl,
          dashUrl: streamInfo?.dashUrl ?? watchMeta.dashUrl,
          streams: streamInfo?.streams?.length ? streamInfo.streams : watchMeta.streams,
          captions: streamInfo?.captions?.length ? streamInfo.captions : watchMeta.captions,
          storyboard: streamInfo?.storyboard ?? watchMeta.storyboard,
          sponsorSegments: sponsorSegments.length
            ? sponsorSegments
            : watchMeta.sponsorSegments,
          clientUsed: streamInfo?.clientUsed ?? watchMeta.clientUsed,
          proxied: streamInfo?.proxied ?? watchMeta.proxied,
        };
        setDetails(merged);
        setSubscribed(Boolean(merged.isSubscribed));
        if (merged.commentsSort) {
          setCommentSortTokens(merged.commentsSort);
        }
        const resolvedDuration =
          (streamInfo?.durationSec ?? 0) > 0
            ? streamInfo!.durationSec!
            : merged.video.durationSec;
        if (resolvedDuration > 0) {
          setDuration(resolvedDuration);
          durationRef.current = resolvedDuration;
        }
        if (!streamInfo && myTubeClient.getMode() !== 'mock') {
          setLoadError(t('All playback clients failed'));
        }

        const videoEl = videoRef.current;
        if (videoEl) {
          const engine = new ShakaEngine();
          engineRef.current = engine;
          await engine.attach(videoEl, settings);
          if (!alive) {
            await engine.destroy();
            if (engineRef.current === engine) engineRef.current = null;
            return;
          }
          const mode = await engine.load({
            hlsUrl: merged.hlsUrl,
            dashUrl: merged.dashUrl,
            streams: merged.streams,
            startSec: initialSec,
            audioOnly,
            settings,
          });
          if (!alive) {
            await engine.destroy();
            if (engineRef.current === engine) engineRef.current = null;
            return;
          }
          setPlaybackMode(mode);
          if (mode === 'shaka') {
            setQualityOptions(engine.getQualities());
            if (audioOnly) engine.setAudioOnly(true);
          }
          if (mode === 'mock') {
            if (myTubeClient.getMode() === 'mock') {
              setCurrentTime(Math.max(initialSec, 342));
              setBufferedEnd(Math.min(merged.video.durationSec || 1124, 520));
            } else {
              setLoadError(t('All playback clients failed'));
            }
          }
        }
      })
      .catch((err) => {
        if (!alive) return;
        setLoadError(err instanceof Error ? err.message : t('Something went wrong'));
      });

    // Seekbar-first focus when opening Watch OSD!
    focusManager.setActiveScope('osd');
    const focusTimer = window.setTimeout(() => {
      focusManager.focus('osd:seekbar', { scroll: false });
    }, 60);

    return () => {
      alive = false;
      window.clearTimeout(focusTimer);
      if (autoHideRef.current) window.clearTimeout(autoHideRef.current);
      if (holdTimerRef.current) window.clearTimeout(holdTimerRef.current);
      if (skipToastTimerRef.current) window.clearTimeout(skipToastTimerRef.current);
      if (scrubTimerRef.current) window.clearTimeout(scrubTimerRef.current);
      myTubeClient.keepAlive(false, `watch:${videoId}`);
      if (!incognitoRef.current) {
        myTubeClient.reportWatch('end', videoId, currentTimeRef.current, durationRef.current);
      }
      const engine = engineRef.current;
      engineRef.current = null;
      if (engine) void engine.destroy();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [videoId, retryTick]);

  // Focus side panel cleanly when opened, return to seekbar when closed
  useEffect(() => {
    if (panel) {
      focusManager.setActiveScope('panel');
      const timer = window.setTimeout(() => {
        focusManager.focusScope('panel');
      }, 40);
      if (panel === 'comments' && comments.length === 0) {
        const token =
          commentSort === 'newest'
            ? commentSortTokens.newest || details?.commentsSort?.newest || details?.commentsToken
            : commentSort === 'timed'
              ? commentSortTokens.timed || details?.commentsSort?.timed || details?.commentsToken
              : commentSortTokens.top || details?.commentsSort?.top || details?.commentsToken;
        if (token || myTubeClient.getMode() === 'mock') {
          myTubeClient
            .commentsBatch(token)
            .then((batch) => {
              setComments(batch.comments);
              setCommentSortTokens((prev) => ({
                top: batch.sortTopToken || prev.top,
                newest: batch.sortNewToken || prev.newest,
                timed: batch.sortTimedToken || prev.timed,
              }));
            })
            .catch(() => {});
        }
      }
      return () => window.clearTimeout(timer);
    }
    focusManager.setActiveScope('osd');
    const timer = window.setTimeout(() => {
      focusManager.focus('osd:seekbar', { scroll: false });
    }, 40);
    return () => window.clearTimeout(timer);
  }, [
    panel,
    comments.length,
    commentSort,
    commentSortTokens.top,
    commentSortTokens.newest,
    commentSortTokens.timed,
    details?.commentsToken,
    details?.commentsSort,
  ]);

  // Poll live chat cleanly while the chat panel is open
  useEffect(() => {
    if (panel !== 'chat') return;
    let alive = true;
    let timer: number | null = null;
    const initialToken = chatNext || details?.liveChatTokens?.all || details?.liveChatTokens?.top;
    if (!initialToken && myTubeClient.getMode() !== 'mock') return;

    const poll = (token?: string) => {
      myTubeClient
        .liveChat(token)
        .then((batch) => {
          if (!alive) return;
          if (batch.messages.length) {
            setChatMessages((prev) => {
              const seen = new Set(prev.map((m) => m.id));
              const merged = [...prev, ...batch.messages.filter((m) => !seen.has(m.id))];
              return merged.slice(-120);
            });
          }
          if (batch.next) setChatNext(batch.next);
          if (myTubeClient.getMode() !== 'mock' && batch.next) {
            timer = window.setTimeout(() => poll(batch.next), batch.timeoutMs);
          }
        })
        .catch(() => {
          // Non-fatal; stop polling on repeated failure
        });
    };

    poll(initialToken);
    return () => {
      alive = false;
      if (timer) window.clearTimeout(timer);
    };
  }, [panel, details?.liveChatTokens, chatNext]);

  // Refresh Stats for Nerds periodically when open
  useEffect(() => {
    if (!statsOpen) return;
    const collect = () => {
      const engine = engineRef.current;
      if (engine) {
        setStats(
          engine.collectStats(
            videoId,
            details?.clientUsed || 'mytube-webos',
            storyboardSpriteCache.size + thumbnailCache.size
          )
        );
      } else {
        setStats({
          videoId,
          client: details?.clientUsed || t('N/A'),
          resolution: t('N/A'),
          codec: t('N/A'),
          audioCodec: t('N/A'),
          bandwidthKbps: null,
          bufferAheadSec: null,
          droppedFrames: null,
          totalFrames: null,
          playbackRate,
          currentTimeSec: currentTime,
          durationSec: duration,
          cacheEntries: storyboardSpriteCache.size + thumbnailCache.size,
          domNodes: document.querySelectorAll('*').length,
        });
      }
    };
    collect();
    const id = window.setInterval(collect, 1000);
    return () => window.clearInterval(id);
  }, [statsOpen, videoId, details?.clientUsed, playbackRate, currentTime, duration]);

  // Sleep timer
  useEffect(() => {
    if (sleepTimerMin <= 0) return;
    const id = window.setTimeout(() => {
      videoRef.current?.pause();
      setPlaying(false);
      setSleepTimerMin(0);
    }, sleepTimerMin * 60_000);
    return () => window.clearTimeout(id);
  }, [sleepTimerMin]);

  // Fetch real WebVTT captions from proxy URL when CC is enabled (W09)
  useEffect(() => {
    if (!captionsOn) {
      setActiveCaptionText('');
      return;
    }
    const track = details?.captions[selectedCaptionIdx] ?? details?.captions[0];
    if (!track || !track.url) {
      setCaptionCues([]);
      setActiveCaptionText('');
      return;
    }
    let alive = true;
    fetch(track.url)
      .then((res) => (res.ok ? res.text() : ''))
      .then((raw) => {
        if (!alive) return;
        setCaptionCues(parseAndDedupVtt(raw));
      })
      .catch(() => {
        if (alive) setCaptionCues([]);
      });
    return () => {
      alive = false;
    };
  }, [captionsOn, details?.captions, selectedCaptionIdx]);

  // Match active caption cue to current playback time (W09)
  useEffect(() => {
    if (!captionsOn || captionCues.length === 0) {
      setActiveCaptionText('');
      return;
    }
    const cue = findActiveCue(captionCues, currentTime);
    setActiveCaptionText(cue ? cue.text : '');
  }, [captionsOn, captionCues, currentTime]);

  const showActionToast = useCallback((msg: string) => {
    setActionToast(msg);
    if (skipToastTimerRef.current) window.clearTimeout(skipToastTimerRef.current);
    skipToastTimerRef.current = window.setTimeout(() => setActionToast(''), 2800);
  }, []);

  const seekTo = useCallback(
    (targetSec: number) => {
      const clamped = clampTime(targetSec, duration);
      setCurrentTime(clamped);
      if (videoRef.current && playbackMode !== 'mock') {
        videoRef.current.currentTime = clamped;
      }
    },
    [duration, playbackMode]
  );

  const togglePlayPause = useCallback(() => {
    const el = videoRef.current;
    if (playbackMode !== 'mock' && el) {
      if (el.paused) {
        void el.play();
        setPlaying(true);
      } else {
        el.pause();
        setPlaying(false);
      }
    } else {
      setPlaying((p) => !p);
    }
    onSetOsdOpen(true);
    bumpAutoHide();
  }, [playbackMode, onSetOsdOpen, bumpAutoHide]);

  const applySpeed = useCallback((rate: number) => {
    setPlaybackRate(rate);
    prevSpeedRef.current = rate;
    if (videoRef.current) videoRef.current.playbackRate = rate;
  }, []);

  // SponsorBlock check on time update (with automatic unmute on segment exit)
  useEffect(() => {
    if (!details || !settings.sponsorBlockEnabled) {
      if (sbMutedUuidRef.current && videoRef.current) {
        videoRef.current.muted = false;
        sbMutedUuidRef.current = null;
      }
      return;
    }
    const hit = findActiveSponsorSegment(
      details.sponsorSegments,
      currentTime,
      settings.sponsorActions,
      dismissedSponsorsRef.current,
      settings.sponsorBlockEnabled
    );
    if (!hit) {
      if (sbMutedUuidRef.current && videoRef.current) {
        videoRef.current.muted = false;
        sbMutedUuidRef.current = null;
      }
      return;
    }

    if (hit.action === 'skip') {
      const fromSec = currentTime;
      dismissedSponsorsRef.current.add(hit.segment.uuid);
      seekTo(hit.segment.endSec);
      setSkipToast({ segment: hit.segment, fromSec, mode: 'skipped' });
      if (skipToastTimerRef.current) window.clearTimeout(skipToastTimerRef.current);
      skipToastTimerRef.current = window.setTimeout(() => setSkipToast(null), 5000);
    } else if (hit.action === 'ask') {
      setSkipToast({ segment: hit.segment, fromSec: currentTime, mode: 'ask' });
    } else if (hit.action === 'mute' && videoRef.current) {
      sbMutedUuidRef.current = hit.segment.uuid;
      videoRef.current.muted = true;
    }
  }, [currentTime, details, settings.sponsorActions, settings.sponsorBlockEnabled, seekTo]);

  // Watch screen keyboard handler:
  // - Left/Right on seekbar (or OSD closed) scrubs -10s/+10s w/ hold acceleration
  // - Tap OK = play/pause; Hold OK (>=450ms) = 2x speed boost!
  // - LG 4 color keys: 403 Red, 404 Green, 405 Yellow, 406 Blue
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      const kc = e.keyCode;
      if (kc === LG_KEYS.RED) {
        e.preventDefault();
        if (skipToast) {
          if (skipToast.mode === 'ask') {
            dismissedSponsorsRef.current.add(skipToast.segment.uuid);
            seekTo(skipToast.segment.endSec);
          } else {
            void myTubeClient.sponsorVote(skipToast.segment.uuid, true);
          }
          setSkipToast(null);
        } else if (details?.sponsorSegments.length) {
          const nextSeg = details.sponsorSegments.find((s) => s.endSec > currentTime);
          if (nextSeg) seekTo(nextSeg.endSec);
        }
        return;
      }
      if (kc === LG_KEYS.GREEN) {
        e.preventDefault();
        onSetOsdOpen(true);
        onSetPanel(panel === 'settings' ? null : 'settings');
        return;
      }
      if (kc === LG_KEYS.YELLOW) {
        e.preventDefault();
        setCaptionsOn((prev) => !prev);
        return;
      }
      if (kc === LG_KEYS.BLUE) {
        e.preventDefault();
        onToggleStats();
        return;
      }
      if (
        kc === LG_KEYS.PLAY ||
        kc === LG_KEYS.PAUSE ||
        kc === LG_KEYS.PLAY_PAUSE_ALT ||
        kc === LG_KEYS.PLAY_PAUSE_WEBOS ||
        kc === LG_KEYS.SPACE
      ) {
        e.preventDefault();
        togglePlayPause();
        return;
      }
      if (kc === LG_KEYS.REWIND) {
        e.preventDefault();
        onSetOsdOpen(true);
        seekTo(currentTime - 15);
        return;
      }
      if (kc === LG_KEYS.FAST_FORWARD) {
        e.preventDefault();
        onSetOsdOpen(true);
        seekTo(currentTime + 30);
        return;
      }
      if (kc === LG_KEYS.NEXT_TRACK || kc === LG_KEYS.NEXT_WEBOS || kc === LG_KEYS.CH_UP) {
        e.preventDefault();
        onNextVideo?.();
        return;
      }
      if (kc === LG_KEYS.PREV_TRACK || kc === LG_KEYS.PREV_WEBOS || kc === LG_KEYS.CH_DOWN) {
        e.preventDefault();
        onPrevVideo?.();
        return;
      }

      if (panel) return; // Let App global spatial nav drive panel buttons

      const focusedId = focusManager.getFocusedId();

      // Seekbar-first Left/Right scrubbing with hold acceleration
      if (
        (kc === LG_KEYS.LEFT || kc === LG_KEYS.RIGHT) &&
        (!osdOpen || focusedId === 'osd:seekbar')
      ) {
        e.preventDefault();
        onSetOsdOpen(true);
        seekRepeatRef.current = e.repeat ? seekRepeatRef.current + 1 : 0;
        const delta = seekStepForRepeat(seekRepeatRef.current);
        const target = clampTime(
          currentTime + (kc === LG_KEYS.RIGHT ? delta : -delta),
          duration
        );
        setScrubPreviewSec(target);
        seekTo(target);
        bumpAutoHide();
        return;
      }

      // Hold OK for 2x speed boost when seekbar focused or OSD hidden
      if (kc === LG_KEYS.OK && (!osdOpen || focusedId === 'osd:seekbar')) {
        e.preventDefault();
        if (!e.repeat && !holdTimerRef.current) {
          holdTimerRef.current = window.setTimeout(() => {
            holdTimerRef.current = null;
            prevSpeedRef.current = playbackRate;
            setSpeedBoost(true);
            setPlaybackRate(2);
            if (videoRef.current) videoRef.current.playbackRate = 2;
          }, 420);
        }
        return;
      }

      if (kc === LG_KEYS.UP || kc === LG_KEYS.DOWN) {
        onSetOsdOpen(true);
        bumpAutoHide();
      }
    };

    const onKeyUp = (e: KeyboardEvent) => {
      if (e.keyCode === LG_KEYS.LEFT || e.keyCode === LG_KEYS.RIGHT) {
        seekRepeatRef.current = 0;
        if (scrubTimerRef.current) window.clearTimeout(scrubTimerRef.current);
        scrubTimerRef.current = window.setTimeout(() => setScrubPreviewSec(null), 900);
      }
      if (e.keyCode === LG_KEYS.OK && !panel) {
        const focusedId = focusManager.getFocusedId();
        if (!osdOpen || focusedId === 'osd:seekbar') {
          if (speedBoost) {
            setSpeedBoost(false);
            const restore = prevSpeedRef.current || 1;
            setPlaybackRate(restore);
            if (videoRef.current) videoRef.current.playbackRate = restore;
          } else if (holdTimerRef.current) {
            window.clearTimeout(holdTimerRef.current);
            holdTimerRef.current = null;
            togglePlayPause();
          }
        }
      }
    };

    window.addEventListener('keydown', onKeyDown);
    window.addEventListener('keyup', onKeyUp);
    return () => {
      window.removeEventListener('keydown', onKeyDown);
      window.removeEventListener('keyup', onKeyUp);
    };
  }, [
    bumpAutoHide,
    currentTime,
    details,
    duration,
    onNextVideo,
    onPrevVideo,
    onSetOsdOpen,
    onSetPanel,
    onToggleStats,
    osdOpen,
    panel,
    playbackRate,
    seekTo,
    skipToast,
    speedBoost,
    togglePlayPause,
  ]);

  const sponsorBands = useMemo(
    () =>
      computeSponsorBands(
        details?.sponsorSegments ?? [],
        duration,
        settings.sponsorBlockEnabled
      ),
    [details?.sponsorSegments, duration, settings.sponsorBlockEnabled]
  );

  const chapterGaps = useMemo(
    () => computeChapterGaps(details?.chapters ?? [], duration),
    [details?.chapters, duration]
  );

  const heatmapPath = useMemo(
    () => buildHeatmapPath(details?.heatmap ?? [], duration),
    [details?.heatmap, duration]
  );

  const displayTime = scrubPreviewSec ?? currentTime;
  const activePct = duration > 0 ? Math.min(100, (displayTime / duration) * 100) : 0;
  const bufferedPct = duration > 0 ? Math.min(100, (bufferedEnd / duration) * 100) : 0;
  const currentChapter = findChapterAt(details?.chapters ?? [], displayTime);
  const storyboardFrame = computeStoryboardFrame(details?.storyboard, displayTime);

  // Cache storyboard sheet reference inside bounded LRU
  useEffect(() => {
    if (storyboardFrame?.sheetUrl) {
      storyboardSpriteCache.set(storyboardFrame.sheetUrl, storyboardFrame.sheetUrl);
    }
  }, [storyboardFrame?.sheetUrl]);

  const filteredComments = useMemo(() => {
    if (commentSort === 'timed' && !commentSortTokens.timed) {
      return comments.filter((c) => c.timestampSec !== undefined);
    }
    // Real server sort tokens are used for Top / Newest / Timed (W11); never client-reverse Top.
    return comments;
  }, [comments, commentSort, commentSortTokens.timed]);

  const captionFontSize =
    settings.captionsSize === 'small'
      ? 22
      : settings.captionsSize === 'large'
        ? 34
        : settings.captionsSize === 'xlarge'
          ? 42
          : 28;

  const videoFitClass =
    settings.aspectRatio === 'fill'
      ? 'fit-fill'
      : settings.aspectRatio === 'zoom'
        ? 'fit-zoom'
        : '';

  return (
    <div
      className="watch-root"
      onMouseMove={() => {
        if (!osdOpen) onSetOsdOpen(true);
        bumpAutoHide();
      }}
    >
      {/* Optional lightweight CSS Ambient Glow (disabled on low-RAM mode) */}
      {settings.ambientGlow && !settings.lowRamMode && details?.video.thumbnail && (
        <div
          className="watch-ambient-glow"
          style={{ backgroundImage: `url("${details.video.thumbnail}")` }}
        />
      )}

      {/* Video Surface */}
      <video
        ref={videoRef}
        className={`watch-video-el ${videoFitClass}`}
        playsInline
        loop={loopEnabled}
        autoPlay
        onTimeUpdate={(e) => {
          const el = e.currentTarget;
          setCurrentTime(el.currentTime);
          if (Number.isFinite(el.duration) && el.duration > 0) setDuration(el.duration);
          if (el.buffered.length > 0) {
            setBufferedEnd(el.buffered.end(el.buffered.length - 1));
          }
        }}
        onPlay={() => setPlaying(true)}
        onPause={() => setPlaying(false)}
        onEnded={() => {
          if (settings.autoplayNext && !loopEnabled) onNextVideo?.();
        }}
      />

      {/* Clean poster backdrop during mock preview or audio-only mode */}
      {(playbackMode === 'mock' || audioOnly) && details?.video.thumbnail && (
        <img
          src={details.video.thumbnail}
          alt=""
          className="watch-poster-backdrop"
          style={{ opacity: audioOnly ? 0.3 : 0.92 }}
        />
      )}

      {/* 2x Speed Boost Pill */}
      {speedBoost && <div className="speed-boost-pill">» {t('2× speed')}</div>}

      {/* Styled Captions Overlay */}
      {captionsOn && activeCaptionText && (
        <div className="captions-overlay">
          <span
            className="captions-line"
            style={{
              fontSize: captionFontSize,
              backgroundColor: `rgba(0, 0, 0, ${settings.captionsBgOpacity})`,
            }}
          >
            {activeCaptionText}
          </span>
        </div>
      )}

      {/* Stream Error Banner */}
      {loadError && (
        <div
          className="sb-toast"
          style={{ top: 132, bottom: 'auto', left: 'var(--safe-x)', right: 'auto', borderLeftColor: 'var(--accent)' }}
        >
          <span>{loadError}</span>
          <button
            type="button"
            className="pill-btn is-primary"
            onClick={() => setRetryTick((n) => n + 1)}
          >
            {t('Try again')}
          </button>
        </div>
      )}

      {/* Action Feedback Toast (Like/Dislike/Save/No Captions) */}
      {actionToast && (
        <div
          className="sb-toast"
          style={{ top: 204, bottom: 'auto', right: 'var(--safe-x)', left: 'auto', borderLeftColor: 'var(--link)' }}
        >
          <span>{actionToast}</span>
        </div>
      )}

      {/* SponsorBlock Toast */}
      {skipToast && (
        <div className="sb-toast">
          <span>
            {skipToast.mode === 'skipped'
              ? t('Skipped {0}', skipToast.segment.category)
              : t('Skip {0} now?', skipToast.segment.category)}
          </span>
          <button
            type="button"
            className="pill-btn is-primary"
            onClick={() => {
              if (skipToast.mode === 'skipped') {
                dismissedSponsorsRef.current.add(skipToast.segment.uuid);
                seekTo(skipToast.fromSec);
              } else {
                dismissedSponsorsRef.current.add(skipToast.segment.uuid);
                seekTo(skipToast.segment.endSec);
              }
              setSkipToast(null);
            }}
          >
            {skipToast.mode === 'skipped'
              ? t('Unskip')
              : t('Skip {0}', skipToast.segment.category)}
          </button>
        </div>
      )}

      {/* Stats for Nerds */}
      {statsOpen && stats && <StatsOverlay stats={stats} />}

      {/* Exact YouTube on TV 2025/2026 OSD */}
      <div className={`watch-osd ${osdOpen ? 'is-open' : ''}`}>
        {/* Static NON-CLICKABLE video title top-left */}
        <header className="watch-header-static">
          <h1 className="watch-title">{details?.video.title || t('Loading…')}</h1>
          <div className="watch-submeta">
            <span>{details?.video.channelName}</span>
            {details?.video.viewsText && <span>· {details.video.viewsText}</span>}
            {details?.video.publishedText && <span>· {details.video.publishedText}</span>}
            {details?.streams.some((s) => s.isHdr) && (
              <span className="thumb-badge is-hdr">HDR</span>
            )}
            {details?.streams.some((s) => (s.height ?? 0) >= 2160) && (
              <span className="thumb-badge">4K</span>
            )}
            {audioOnly && <span className="thumb-badge">{t('Audio only')}</span>}
          </div>
        </header>

        {/* Bottom Seekbar + 3-Cluster Control Bar */}
        <div className="watch-bottom">
          <div className="seek-section">
            {/* Most Replayed Heatmap Curve */}
            {heatmapPath && (
              <svg
                className="heatmap-svg"
                viewBox="0 0 1000 44"
                preserveAspectRatio="none"
                aria-hidden="true"
              >
                <path d={heatmapPath} fill="rgba(255, 255, 255, 0.34)" />
              </svg>
            )}

            {/* Floating Storyboard Preview + Chapter + Time Tooltip */}
            {(scrubPreviewSec !== null ||
              (focusedId === 'osd:seekbar' && myTubeClient.getMode() === 'mock')) && (
              <div
                className="seek-preview-card"
                style={{ left: `${Math.max(8, Math.min(92, activePct))}%` }}
              >
                <div
                  className="seek-preview-frame"
                  style={
                    storyboardFrame
                      ? {
                          backgroundImage: details?.video.thumbnail
                            ? `url("${storyboardFrame.sheetUrl}"), url("${details.video.thumbnail}")`
                            : `url("${storyboardFrame.sheetUrl}")`,
                          backgroundPosition: `-${storyboardFrame.x}px -${storyboardFrame.y}px, center`,
                          backgroundSize: `${storyboardFrame.bgSizeW}px ${storyboardFrame.bgSizeH}px, cover`,
                        }
                      : details?.video.thumbnail
                        ? { backgroundImage: `url("${details.video.thumbnail}")` }
                        : undefined
                  }
                >
                  {currentChapter && (
                    <div className="seek-preview-chapter">{currentChapter.title}</div>
                  )}
                </div>
                <div className="seek-preview-time">{formatTime(displayTime)}</div>
              </div>
            )}

            {/* Seekbar-First Focus Track */}
            <Focusable
              focusId="osd:seekbar"
              scope="osd"
              className="seekbar-button"
              aria-label={formatTime(displayTime)}
              onClick={togglePlayPause}
            >
              <div className="seekbar-track">
                <div
                  className="seekbar-buffered"
                  style={{ width: `${bufferedPct.toFixed(2)}%` }}
                />
                <div
                  className="seekbar-played"
                  style={{ width: `${activePct.toFixed(2)}%` }}
                />
                {sponsorBands.map((band) => (
                  <div
                    key={band.uuid}
                    className="seekbar-sponsor-band"
                    style={{
                      left: `${band.leftPct.toFixed(2)}%`,
                      width: `${band.widthPct.toFixed(2)}%`,
                      backgroundColor: band.color,
                    }}
                    title={band.category}
                  />
                ))}
                {chapterGaps.slice(1).map((ch) => (
                  <div
                    key={`${ch.title}-${ch.startSec}`}
                    className="seekbar-chapter-gap"
                    style={{ left: `${ch.leftPct.toFixed(2)}%` }}
                  />
                ))}
                <div
                  className="seekbar-thumb"
                  style={{ left: `${activePct.toFixed(2)}%` }}
                />
              </div>
            </Focusable>

            <div className="seek-time-row">
              <div>
                <span>{formatTime(displayTime)}</span>
                <span style={{ color: 'rgba(255,255,255,0.6)' }}>
                  {' '}
                  / {formatTime(duration)}
                </span>
              </div>
              {currentChapter && (
                <div className="chapter-inline-label">{currentChapter.title}</div>
              )}
            </div>
          </div>

          {/* 3-Cluster Control Bar */}
          <div className="osd-clusters">
            {/* Left Cluster: Channel, Description (unified w/ Chapters), Subscribe */}
            <div className="osd-cluster-left">
              <Focusable
                focusId="osd:channel"
                scope="osd"
                className="osd-channel-btn"
                onClick={() =>
                  details?.video.channelId && onOpenChannel(details.video.channelId)
                }
              >
                <ChannelAvatar
                  src={details?.video.channelAvatar}
                  name={details?.video.channelName}
                  id={details?.video.channelId}
                  size={36}
                />
                <span style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                  {details?.video.channelName || t('Channel')}
                </span>
              </Focusable>

              <Focusable
                focusId="osd:description"
                scope="osd"
                className={`osd-icon-btn ${panel === 'description' ? 'is-active' : ''}`}
                onClick={() => {
                  setDescTab('description');
                  onSetPanel(panel === 'description' ? null : 'description');
                }}
              >
                <IconDescription size={20} />
                <span>{t('Description')}</span>
              </Focusable>

              <Focusable
                focusId="osd:subscribe"
                scope="osd"
                className={`pill-btn ${subscribed ? '' : 'is-primary'}`}
                onClick={() => {
                  const next = !subscribed;
                  setSubscribed(next);
                  if (details?.video.channelId) {
                    void myTubeClient.toggleSubscribe(
                      details.video.channelId,
                      details.video.channelName,
                      next
                    );
                  }
                }}
              >
                {subscribed ? t('Subscribed') : t('Subscribe')}
              </Focusable>
            </div>

            {/* Center Cluster: Prev / Play-Pause / Next */}
            <div className="osd-cluster-center">
              <Focusable
                focusId="osd:prev"
                scope="osd"
                className="osd-icon-btn"
                aria-label={t('Previous')}
                onClick={() => onPrevVideo?.()}
              >
                <IconPrev size={24} />
              </Focusable>
              <Focusable
                focusId="osd:play"
                scope="osd"
                className="osd-icon-btn is-play-main"
                aria-label={playing ? t('Pause') : t('Play')}
                onClick={togglePlayPause}
              >
                {playing ? <IconPause size={30} /> : <IconPlay size={30} />}
              </Focusable>
              <Focusable
                focusId="osd:next"
                scope="osd"
                className="osd-icon-btn"
                aria-label={t('Next')}
                onClick={() => onNextVideo?.()}
              >
                <IconNext size={24} />
              </Focusable>
            </div>

            {/* Right Cluster: Like, Dislike (RYD), Comments/Chat, Save, CC, Settings */}
            <div className="osd-cluster-right">
              <Focusable
                focusId="osd:like"
                scope="osd"
                className={`osd-icon-btn ${liked ? 'is-active' : ''}`}
                onClick={() => {
                  const next = !liked;
                  setLiked(next);
                  if (next) setDisliked(false);
                  setLocalReaction(videoId, next ? 'like' : 'none');
                  showActionToast(t('Like saved locally. Sign in to sync with YouTube'));
                }}
              >
                <IconLike size={20} />
                {details?.likesText && <span>{details.likesText}</span>}
              </Focusable>

              <Focusable
                focusId="osd:dislike"
                scope="osd"
                className={`osd-icon-btn ${disliked ? 'is-active' : ''}`}
                aria-label={t('Dislike')}
                onClick={() => {
                  const next = !disliked;
                  setDisliked(next);
                  if (next) setLiked(false);
                  setLocalReaction(videoId, next ? 'dislike' : 'none');
                  showActionToast(t('Dislike saved locally. Sign in to sync with YouTube'));
                }}
              >
                <IconDislike size={20} />
                {settings.rydEnabled && details?.dislikeInfo && (
                  <span>{details.dislikeInfo.dislikes}</span>
                )}
              </Focusable>

              <Focusable
                focusId="osd:comments"
                scope="osd"
                className={`osd-icon-btn ${panel === 'comments' || panel === 'chat' ? 'is-active' : ''}`}
                aria-label={details?.isLive ? t('Live chat') : t('Comments')}
                onClick={() =>
                  onSetPanel(
                    details?.isLive
                      ? panel === 'chat'
                        ? null
                        : 'chat'
                      : panel === 'comments'
                        ? null
                        : 'comments'
                  )
                }
              >
                <IconComment size={20} />
              </Focusable>

              <Focusable
                focusId="osd:save"
                scope="osd"
                className={`osd-icon-btn ${panel === 'save' ? 'is-active' : ''}`}
                aria-label={t('Save')}
                onClick={() => onSetPanel(panel === 'save' ? null : 'save')}
              >
                <IconSave size={20} />
              </Focusable>

              <Focusable
                focusId="osd:cc"
                scope="osd"
                className={`osd-icon-btn ${captionsOn ? 'is-active' : ''}`}
                aria-label={t('CC')}
                onClick={() => {
                  if (!details?.captions.length) {
                    showActionToast(t('No captions available'));
                    return;
                  }
                  setCaptionsOn((c) => !c);
                }}
              >
                <IconCaptions size={22} />
              </Focusable>

              <Focusable
                focusId="osd:settings"
                scope="osd"
                className={`osd-icon-btn ${panel === 'settings' ? 'is-active' : ''}`}
                aria-label={t('Settings')}
                onClick={() => onSetPanel(panel === 'settings' ? null : 'settings')}
              >
                <IconSettings size={20} />
              </Focusable>
            </div>
          </div>

          {/* LG 4-Color Remote Key Legend */}
          <div className="color-legend" style={{ opacity: panel ? 0 : 1 }}>
            <span className="legend-item">
              <span className="legend-dot" style={{ background: 'var(--key-red)' }} />
              {t('Red: Skip / vote sponsor')}
            </span>
            <span className="legend-item">
              <span className="legend-dot" style={{ background: 'var(--key-green)' }} />
              {t('Green: Quick settings')}
            </span>
            <span className="legend-item">
              <span className="legend-dot" style={{ background: 'var(--key-yellow)' }} />
              {t('Yellow: Toggle captions')}
            </span>
            <span className="legend-item">
              <span className="legend-dot" style={{ background: 'var(--key-blue)' }} />
              {t('Blue: Stats for Nerds')}
            </span>
          </div>
        </div>
      </div>

      {/* Unified Side Panel */}
      {panel && (
        <aside className="watch-side-panel">
          <div className="panel-header">
            <h2 className="panel-title">
              {panel === 'description'
                ? t('Description')
                : panel === 'comments'
                  ? t('Comments')
                  : panel === 'chat'
                    ? t('Live chat')
                    : panel === 'save'
                      ? t('Save')
                      : panel === 'captions'
                        ? t('Captions')
                        : t('Settings')}
            </h2>
            <Focusable
              focusId="panel:close"
              scope="panel"
              className="osd-icon-btn"
              aria-label={t('Close')}
              onClick={() => onSetPanel(null)}
            >
              <IconClose size={20} />
            </Focusable>
          </div>

          <div className="scroll-y" style={{ flex: 1 }}>
            {panel === 'description' && (
              <>
                <div style={{ display: 'flex', gap: 10, marginBottom: 16 }}>
                  <Focusable
                    focusId="panel:tab:desc"
                    scope="panel"
                    className={`tv-chip ${descTab === 'description' ? 'is-active' : ''}`}
                    onClick={() => setDescTab('description')}
                  >
                    {t('Description')}
                  </Focusable>
                  <Focusable
                    focusId="panel:tab:chapters"
                    scope="panel"
                    className={`tv-chip ${descTab === 'chapters' ? 'is-active' : ''}`}
                    onClick={() => setDescTab('chapters')}
                  >
                    {t('Chapters')}
                  </Focusable>
                </div>
                {descTab === 'description' ? (
                  <>
                    <div className="panel-description">{details?.description}</div>
                    {details?.related.length ? (
                      <>
                        <h3 className="shelf-heading" style={{ fontSize: 18 }}>
                          {t('Up next')}
                        </h3>
                        {details.related.slice(0, 4).map((rv, idx) => (
                          <Focusable
                            key={rv.id}
                            focusId={`panel:rel:${idx}`}
                            scope="panel"
                            className="panel-row"
                            onClick={() => onOpenVideo(rv)}
                          >
                            <span style={{ fontSize: 15 }}>{rv.title}</span>
                          </Focusable>
                        ))}
                      </>
                    ) : null}
                  </>
                ) : (
                  (details?.chapters ?? []).map((ch, idx) => (
                    <Focusable
                      key={`${ch.title}-${idx}`}
                      focusId={`panel:ch:${idx}`}
                      scope="panel"
                      className="panel-row"
                      onClick={() => {
                        seekTo(ch.startSec);
                        onSetPanel(null);
                      }}
                    >
                      <span>{ch.title}</span>
                      <span style={{ color: 'var(--link)', fontVariantNumeric: 'tabular-nums' }}>
                        {formatTime(ch.startSec)}
                      </span>
                    </Focusable>
                  ))
                )}
              </>
            )}

            {panel === 'comments' && (
              <>
                <div style={{ display: 'flex', gap: 8, marginBottom: 14 }}>
                  {(['top', 'timed', 'newest'] as const).map((sort) => (
                    <Focusable
                      key={sort}
                      focusId={`panel:csort:${sort}`}
                      scope="panel"
                      className={`tv-chip ${commentSort === sort ? 'is-active' : ''}`}
                      onClick={() => {
                        setCommentSort(sort);
                        const tok =
                          sort === 'newest'
                            ? commentSortTokens.newest
                            : sort === 'timed'
                              ? commentSortTokens.timed
                              : commentSortTokens.top;
                        if (tok && myTubeClient.getMode() !== 'mock') {
                          setComments([]);
                          myTubeClient
                            .commentsBatch(tok)
                            .then((batch) => setComments(batch.comments))
                            .catch(() => {});
                        }
                      }}
                    >
                      {sort === 'top'
                        ? t('Top')
                        : sort === 'timed'
                          ? t('Timed')
                          : t('Newest')}
                    </Focusable>
                  ))}
                </div>
                {filteredComments.map((c) => (
                  <div key={c.id} className="comment-card">
                    {c.avatar && <img src={c.avatar} alt="" className="comment-avatar" />}
                    <div>
                      <div className="comment-meta">
                        <strong style={{ color: 'var(--text-1)' }}>{c.author}</strong> ·{' '}
                        {c.publishedText}
                      </div>
                      <div style={{ fontSize: 15, lineHeight: 1.4 }}>{c.text}</div>
                    </div>
                  </div>
                ))}
              </>
            )}

            {panel === 'chat' && (
              <>
                <div className="stage-subtitle" style={{ marginBottom: 12 }}>
                  {t('Live chat is read-only')}
                </div>
                {chatMessages.map((msg) => (
                  <div key={msg.id} className="chat-msg">
                    <span className={`chat-author-${msg.role || 'viewer'}`}>
                      {msg.author}:{' '}
                    </span>
                    <span>{msg.text}</span>
                  </div>
                ))}
              </>
            )}

            {panel === 'save' && (
              <>
                <Focusable
                  focusId="panel:save:wl"
                  scope="panel"
                  className="panel-row"
                  onClick={async () => {
                    if (details?.video) {
                      const res = await myTubeClient.playlistAction('toggle', {
                        id: 'watch_later',
                        video: details.video,
                      });
                      const next = res.active ?? !savedPlaylists.watchLater;
                      setSavedPlaylists((p) => ({ ...p, watchLater: next }));
                      showActionToast(next ? t('Saved to Watch later') : t('Remove from playlist'));
                    }
                    onSetPanel(null);
                  }}
                >
                  <span>{t('Watch Later')}</span>
                  <span>{savedPlaylists.watchLater ? '✓' : '+'}</span>
                </Focusable>
                <Focusable
                  focusId="panel:save:fav"
                  scope="panel"
                  className="panel-row"
                  onClick={async () => {
                    if (details?.video) {
                      const res = await myTubeClient.playlistAction('toggle', {
                        id: 'favorites',
                        video: details.video,
                      });
                      const next = res.active ?? !savedPlaylists.favorites;
                      setSavedPlaylists((p) => ({ ...p, favorites: next }));
                      showActionToast(next ? t('Added to YouTube Favorites') : t('Remove from playlist'));
                    }
                    onSetPanel(null);
                  }}
                >
                  <span>{t('Favorites')}</span>
                  <span>{savedPlaylists.favorites ? '✓' : '+'}</span>
                </Focusable>
              </>
            )}

            {panel === 'settings' && (
              <>
                <Focusable
                  focusId="panel:set:quality"
                  scope="panel"
                  className="panel-row"
                  onClick={() => {
                    if (qualityOptions.length > 0 && engineRef.current) {
                      const nextIdx = qualityIdx + 1 >= qualityOptions.length ? -1 : qualityIdx + 1;
                      setQualityIdx(nextIdx);
                      engineRef.current.selectQuality(
                        nextIdx === -1 ? 'auto' : qualityOptions[nextIdx].id
                      );
                    } else {
                      const order: AppSettings['defaultQuality'][] = [
                        'auto',
                        '2160',
                        '1440',
                        '1080',
                        '720',
                      ];
                      const next =
                        order[(order.indexOf(settings.defaultQuality) + 1) % order.length];
                      onUpdateSettings({ defaultQuality: next });
                    }
                  }}
                >
                  <span>{t('Quality')}</span>
                  <span>
                    {qualityOptions.length > 0
                      ? qualityIdx === -1
                        ? t('Auto')
                        : qualityOptions[qualityIdx]?.label || t('Auto')
                      : settings.defaultQuality === 'auto'
                        ? t('Auto')
                        : `${settings.defaultQuality}p`}
                  </span>
                </Focusable>
                <Focusable
                  focusId="panel:set:codec"
                  scope="panel"
                  className="panel-row"
                  onClick={() => {
                    const order: AppSettings['preferredCodec'][] = [
                      'auto',
                      'av1',
                      'vp9',
                      'h264',
                    ];
                    const next =
                      order[(order.indexOf(settings.preferredCodec) + 1) % order.length];
                    onUpdateSettings({ preferredCodec: next });
                  }}
                >
                  <span>{t('Video codec')}</span>
                  <span>{settings.preferredCodec.toUpperCase()}</span>
                </Focusable>
                <Focusable
                  focusId="panel:set:speed"
                  scope="panel"
                  className="panel-row"
                  onClick={() => {
                    const idx = SPEED_OPTIONS.indexOf(playbackRate);
                    applySpeed(SPEED_OPTIONS[(idx + 1) % SPEED_OPTIONS.length]);
                  }}
                >
                  <span>{t('Speed')}</span>
                  <span>{playbackRate}×</span>
                </Focusable>
                <Focusable
                  focusId="panel:set:aspect"
                  scope="panel"
                  className="panel-row"
                  onClick={() => {
                    const order: AppSettings['aspectRatio'][] = ['fit', 'fill', 'zoom'];
                    const next =
                      order[(order.indexOf(settings.aspectRatio) + 1) % order.length];
                    onUpdateSettings({ aspectRatio: next });
                  }}
                >
                  <span>{t('Aspect ratio')}</span>
                  <span>{settings.aspectRatio}</span>
                </Focusable>
                <Focusable
                  focusId="panel:set:ambient"
                  scope="panel"
                  className="panel-row"
                  onClick={() => onUpdateSettings({ ambientGlow: !settings.ambientGlow })}
                >
                  <span>{t('Ambient mode')}</span>
                  <span>{settings.ambientGlow ? t('On') : t('Off')}</span>
                </Focusable>
                <Focusable
                  focusId="panel:set:audioonly"
                  scope="panel"
                  className="panel-row"
                  onClick={() => {
                    const next = !audioOnly;
                    setAudioOnly(next);
                    engineRef.current?.setAudioOnly(
                      next,
                      settings.defaultQuality === 'auto' ? 2160 : Number(settings.defaultQuality)
                    );
                  }}
                >
                  <span>{t('Audio only')}</span>
                  <span>{audioOnly ? t('On') : t('Off')}</span>
                </Focusable>
                <Focusable
                  focusId="panel:set:loop"
                  scope="panel"
                  className="panel-row"
                  onClick={() => setLoopEnabled((l) => !l)}
                >
                  <span>{t('Loop')}</span>
                  <span>{loopEnabled ? t('On') : t('Off')}</span>
                </Focusable>
                <Focusable
                  focusId="panel:set:sleep"
                  scope="panel"
                  className="panel-row"
                  onClick={() => {
                    const steps = [0, 15, 30, 60];
                    setSleepTimerMin(steps[(steps.indexOf(sleepTimerMin) + 1) % steps.length]);
                  }}
                >
                  <span>{t('Sleep timer')}</span>
                  <span>{sleepTimerMin > 0 ? `${sleepTimerMin}m` : t('Off')}</span>
                </Focusable>
                <Focusable
                  focusId="panel:set:stats"
                  scope="panel"
                  className="panel-row"
                  onClick={onToggleStats}
                >
                  <span>{t('Stats for nerds')}</span>
                  <span>{statsOpen ? t('On') : t('Off')}</span>
                </Focusable>
              </>
            )}
          </div>
        </aside>
      )}
    </div>
  );
};
