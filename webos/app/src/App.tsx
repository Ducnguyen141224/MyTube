import React, { useCallback, useEffect, useRef, useState } from 'react';
import type {
  AccountProfile,
  AppSettings,
  RouteEntry,
  ScreenName,
  UpdateCheckResult,
  VideoItem,
  WatchPanel,
  WatchState,
} from './types';
import { NavRail } from './components/NavRail';
import { OledScreensaver } from './components/OledScreensaver';
import { Focusable } from './components/Focusable';
import { HomeScreen } from './screens/HomeScreen';
import { SearchScreen } from './screens/SearchScreen';
import { ChannelScreen } from './screens/ChannelScreen';
import { PlaylistScreen } from './screens/PlaylistScreen';
import { SubscriptionsScreen } from './screens/SubscriptionsScreen';
import { HistoryScreen } from './screens/HistoryScreen';
import { LibraryScreen } from './screens/LibraryScreen';
import { ShortsScreen } from './screens/ShortsScreen';
import { MusicScreen } from './screens/MusicScreen';
import { AccountScreen } from './screens/AccountScreen';
import { LanCastScreen } from './screens/LanCastScreen';
import { SettingsScreen, type CategoryTab } from './screens/SettingsScreen';
import { WatchScreen } from './screens/WatchScreen';
import { myTubeClient } from './luna';
import { loadLocalSettings } from './lib/storage';
import {
  dismissUpdateVersion,
  fetchRuntimeAppVersion,
  getDismissedUpdateVersion,
  shouldShowUpdateBanner,
} from './lib/version';
import { reduceBack } from './lib/backStack';
import { parseRelaunchParams } from './lib/relaunch';
import { focusManager, isBackKey, isOkKey, keyToDirection, LG_KEYS } from './lib/spatialNav';
import { setLocale, t } from './i18n';

declare global {
  interface Window {
    PalmSystem?: {
      activate?: () => void;
    };
  }
}

function parseInitialRoute(): {
  route: RouteEntry;
  watch: WatchState | null;
  expandRail: boolean;
  openPanel: WatchPanel;
  mockUpdate: boolean;
} {
  const params = new URLSearchParams(window.location.search);
  const screenParam = params.get('screen') as ScreenName | null;
  const watchParam = params.get('watch');
  const panelParam = params.get('panel') as WatchPanel;
  const expandRail = params.get('rail') === '1';
  const mockUpdate = params.get('mockUpdate') === '1' && params.get('mock') === '1';

  const validScreens: ScreenName[] = [
    'home',
    'search',
    'subscriptions',
    'shorts',
    'music',
    'history',
    'library',
    'channel',
    'playlist',
    'account',
    'lancast',
    'settings',
  ];

  const screen: ScreenName =
    screenParam && validScreens.includes(screenParam) ? screenParam : 'home';

  return {
    route: {
      screen,
      id: params.get('id') || undefined,
    },
    watch: watchParam ? { videoId: watchParam } : null,
    expandRail,
    openPanel: panelParam || null,
    mockUpdate,
  };
}

function isEditableFocused(): boolean {
  const el = document.activeElement;
  if (!el) return false;
  const tag = el.tagName.toLowerCase();
  return tag === 'input' || tag === 'textarea' || (el as HTMLElement).isContentEditable;
}

export const App: React.FC = () => {
  const initial = parseInitialRoute();
  const [settings, setSettings] = useState<AppSettings>(() => {
    const loaded = loadLocalSettings();
    setLocale(loaded.language);
    return loaded;
  });
  const [account, setAccount] = useState<AccountProfile>({ signedIn: false });
  const [route, setRoute] = useState<RouteEntry>(initial.route);
  const [history, setHistory] = useState<RouteEntry[]>(
    initial.route.screen === 'home' ? [] : [{ screen: 'home' }]
  );
  const [railExpanded, setRailExpanded] = useState(initial.expandRail);
  const [watch, setWatch] = useState<WatchState | null>(initial.watch);
  const [watchOsdOpen, setWatchOsdOpen] = useState(Boolean(initial.watch));
  const [watchPanel, setWatchPanel] = useState<WatchPanel>(initial.openPanel);
  const [statsOpen, setStatsOpen] = useState(false);
  const [screensaverOpen, setScreensaverOpen] = useState(false);
  const [exitConfirmOpen, setExitConfirmOpen] = useState(false);
  const restoreMain = useRef(false);
  const [settingsInitialTab, setSettingsInitialTab] = useState<CategoryTab | undefined>(
    undefined
  );
  const [startupUpdate, setStartupUpdate] = useState<UpdateCheckResult | null>(() =>
    initial.mockUpdate
      ? {
          configured: true,
          currentVersion: '1.0.1',
          latestVersion: '1.1.0',
          hasUpdate: true,
          changelog: 'Cải thiện giao diện Home nhiều kệ, bổ sung lịch sử xem tài khoản và sửa lỗi avatar.',
          installMode: 'store_or_devmode',
          canSelfInstall: false,
          reason: 'update_available',
        }
      : null
  );
  const [dismissedUpdateVer, setDismissedUpdateVer] = useState<string>(() =>
    initial.mockUpdate ? '' : getDismissedUpdateVersion()
  );
  const [, setLocaleTick] = useState(0);

  // Sync theme / accent / language tokens onto <html>
  useEffect(() => {
    document.documentElement.dataset.theme = settings.theme;
    document.documentElement.dataset.accent = settings.accent;
    setLocale(settings.language);
    setLocaleTick((n) => n + 1);
  }, [settings.theme, settings.accent, settings.language]);

  // Hydrate settings & auth from Luna service (or mock), plus throttled startup update check
  useEffect(() => {
    let alive = true;
    myTubeClient.loadSettings().then(async (s) => {
      if (!alive) return;
      setSettings(s);
      if (s.updateAutoCheck && s.updateRepo.trim()) {
        try {
          const currentVersion = await fetchRuntimeAppVersion();
          const res = await myTubeClient.updateCheck({
            currentVersion,
            repo: s.updateRepo.trim(),
            includePrerelease: s.updateIncludePrerelease,
            force: false,
          });
          if (alive && res.configured && res.hasUpdate && res.latestVersion) {
            setStartupUpdate(res);
          }
        } catch {
          // Non-fatal on startup
        }
      }
    });
    myTubeClient.authStatus().then((a) => {
      if (alive) setAccount(a);
    });
    return () => {
      alive = false;
    };
  }, []);

  // Official LG webOS relaunch handler (W03 — handlesRelaunch: true)
  useEffect(() => {
    const onRelaunch = (evt: Event) => {
      try {
        window.PalmSystem?.activate?.();
      } catch {
        // Not running on real webOS firmware
      }
      const action = parseRelaunchParams((evt as CustomEvent).detail);
      if (action.kind === 'video' && action.videoId) {
        setRailExpanded(false);
        setWatch({ videoId: action.videoId, initialSec: action.startSec ?? 0 });
        setWatchOsdOpen(true);
        setWatchPanel(null);
        setStatsOpen(false);
      } else if (action.kind === 'playlist' && action.playlistId) {
        setWatch(null);
        setWatchPanel(null);
        setWatchOsdOpen(false);
        setRailExpanded(false);
        setRoute({ screen: 'playlist', id: action.playlistId });
      }
    };
    document.addEventListener('webOSRelaunch', onRelaunch);
    return () => document.removeEventListener('webOSRelaunch', onRelaunch);
  }, []);

  const updateSettings = useCallback((patch: Partial<AppSettings>) => {
    setSettings((prev) => {
      const next = { ...prev, ...patch };
      void myTubeClient.saveSettings(next);
      return next;
    });
  }, []);

  const navigate = useCallback(
    (next: RouteEntry, pushHistory = true) => {
      setWatch(null);
      setWatchPanel(null);
      setWatchOsdOpen(false);
      setRailExpanded(false);
      if (next.screen !== 'settings') {
        setSettingsInitialTab(undefined);
      }
      if (pushHistory) {
        setHistory((h) => [...h.slice(-12), route]);
      } else {
        setHistory(next.screen === 'home' ? [] : [{ screen: 'home' }]);
      }
      setRoute(next);
      focusManager.setActiveScope('main');
      restoreMain.current = true;
    },
    [route]
  );

  const openUpdateDetails = useCallback(() => {
    if (startupUpdate?.latestVersion) {
      dismissUpdateVersion(startupUpdate.latestVersion);
      setDismissedUpdateVer(startupUpdate.latestVersion);
    }
    setSettingsInitialTab('about');
    navigate({ screen: 'settings' }, true);
  }, [navigate, startupUpdate?.latestVersion]);

  const dismissUpdateBanner = useCallback(() => {
    if (startupUpdate?.latestVersion) {
      dismissUpdateVersion(startupUpdate.latestVersion);
      setDismissedUpdateVer(startupUpdate.latestVersion);
    }
  }, [startupUpdate?.latestVersion]);

  const openWatch = useCallback(
    (
      video: VideoItem,
      queue?: readonly VideoItem[],
      queueIndex?: number,
      audioOnly = false,
      openComments = false
    ) => {
      setRailExpanded(false);
      const resolvedQueue = queue && queue.length ? [...queue] : [video];
      const resolvedIdx =
        queueIndex !== undefined && queueIndex >= 0 && queueIndex < resolvedQueue.length
          ? queueIndex
          : resolvedQueue.findIndex((item) => item.id === video.id);
      setWatch({
        videoId: video.id,
        initialSec: video.resumeSec ?? 0,
        initialTitle: video.title,
        initialChannelName: video.channelName,
        initialThumbnail: video.thumbnail,
        audioOnly,
        queue: resolvedQueue,
        queueIndex: resolvedIdx >= 0 ? resolvedIdx : 0,
      });
      setWatchOsdOpen(true);
      setWatchPanel(openComments ? 'comments' : null);
      setStatsOpen(false);
    },
    []
  );

  const playQueueOffset = useCallback(
    (offset: 1 | -1) => {
      if (!watch?.queue?.length) return;
      const curIdx = watch.queueIndex ?? 0;
      const nextIdx = curIdx + offset;
      if (nextIdx < 0 || nextIdx >= watch.queue.length) return;
      const target = watch.queue[nextIdx];
      openWatch(target, watch.queue, nextIdx, watch.audioOnly);
    },
    [watch, openWatch]
  );

  const showUpdateBanner =
    !watch &&
    !exitConfirmOpen &&
    !screensaverOpen &&
    shouldShowUpdateBanner(startupUpdate, dismissedUpdateVer);

  // Global 5-way D-pad + webOS Back (461) + Magic Remote coexistence
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      const kc = e.keyCode;

      if (screensaverOpen) {
        e.preventDefault();
        setScreensaverOpen(false);
        return;
      }

      // Allow native <input> / <textarea> typing & Vietnamese IME freely (W17)
      if (isEditableFocused()) {
        if (isBackKey(kc, e.key) && kc !== LG_KEYS.BACKSPACE && e.key !== 'Backspace') {
          e.preventDefault();
          (document.activeElement as HTMLElement | null)?.blur();
          focusManager.focusScope('main', route.screen === 'search' ? 'kb:A' : undefined);
        }
        return;
      }

      if (watch && kc === LG_KEYS.STOP) {
        e.preventDefault();
        setWatch(null);
        setWatchOsdOpen(false);
        setWatchPanel(null);
        setStatsOpen(false);
        focusManager.setActiveScope('main');
        restoreMain.current = true;
        return;
      }

      if (isBackKey(kc, e.key)) {
        e.preventDefault();
        const outcome = reduceBack({
          exitConfirmOpen,
          statsOpen,
          screensaverOpen,
          watch,
          watchOsdOpen,
          watchPanel,
          railExpanded,
          history,
          current: route,
        });
        setExitConfirmOpen(outcome.next.exitConfirmOpen);
        setStatsOpen(outcome.next.statsOpen);
        setScreensaverOpen(outcome.next.screensaverOpen);
        setWatch(outcome.next.watch);
        setWatchOsdOpen(outcome.next.watchOsdOpen);
        setWatchPanel(outcome.next.watchPanel);
        setRailExpanded(outcome.next.railExpanded);
        setHistory(outcome.next.history);
        setRoute(outcome.next.current);
        if (
          outcome.action === 'close_player' ||
          outcome.action === 'pop_route' ||
          outcome.action === 'collapse_rail' ||
          outcome.action === 'close_exit_confirm'
        ) {
          focusManager.setActiveScope('main');
          restoreMain.current = true;
        }
        return;
      }

      if (exitConfirmOpen) {
        const dir = keyToDirection(kc, e.key);
        if (dir) {
          e.preventDefault();
          focusManager.move(dir, ['modal']);
        } else if (isOkKey(kc, e.key)) {
          e.preventDefault();
          focusManager.activateFocused();
        }
        return;
      }

      const dir = keyToDirection(kc, e.key);
      if (dir) {
        if (watch) {
          if (watchPanel) {
            e.preventDefault();
            const moved = focusManager.move(dir, ['panel']);
            // Allow D-pad Up/Down scrolling inside overflowing Comments / Chat panels (W12)
            if (!moved && (dir === 'down' || dir === 'up')) {
              const scroller = document.querySelector('.watch-side-panel .scroll-y');
              if (scroller) {
                scroller.scrollTop += dir === 'down' ? 180 : -180;
              }
            }
          } else {
            // Seekbar Left/Right handled inside WatchScreen
            const fid = focusManager.getFocusedId();
            if (!watchOsdOpen || ((dir === 'left' || dir === 'right') && fid === 'osd:seekbar')) {
              return;
            }
            e.preventDefault();
            focusManager.move(dir, ['osd']);
          }
          return;
        }

        e.preventDefault();
        if (railExpanded) {
          if (dir === 'right') {
            setRailExpanded(false);
            focusManager.setActiveScope('main');
            focusManager.focusScope('main');
          } else {
            focusManager.move(dir, ['rail']);
          }
        } else {
          const shelf = /^(shelf:.+):(\d+)$/.exec(focusManager.getFocusedId() ?? '');
          let moved: boolean;
          const searchFocus = route.screen === 'search' ? focusManager.getFocusedId() : null;
          if (searchFocus === 'kb:input' && dir === 'left') {
            moved = focusManager.focus('kb:mic');
          } else if (searchFocus === 'kb:mic' && dir === 'right') {
            moved = focusManager.focus('kb:input');
          } else if ((searchFocus === 'kb:mic' || searchFocus === 'kb:input') && dir === 'down') {
            moved = focusManager.focus('kb:A');
          } else if (searchFocus === 'kb:submit' && dir === 'right') {
            const first = document.querySelector<HTMLElement>(
              '.search-results .video-card, .search-results .short-card, .search-results .search-entity'
            );
            moved = (first?.dataset.focusId && focusManager.focus(first.dataset.focusId)) ||
              focusManager.move(dir, ['main']);
          } else if (shelf && (dir === 'left' || dir === 'right')) {
            const index = Number(shelf[2]);
            moved = dir === 'left'
              ? index > 0 ? focusManager.focus(`${shelf[1]}:${index - 1}`)
                : route.screen === 'search' && focusManager.focus('kb:submit')
              : focusManager.focus(`${shelf[1]}:${index + 1}`);
          } else {
            moved = focusManager.move(dir, ['main']);
          }
          if (!moved && dir === 'left') {
            setRailExpanded(true);
            focusManager.setActiveScope('rail');
            focusManager.focus(
              `rail:${route.screen === 'channel' || route.screen === 'playlist' ? 'home' : route.screen}`
            );
          }
        }
        return;
      }

      if (isOkKey(kc, e.key)) {
        if (watch && !watchPanel) {
          const fid = focusManager.getFocusedId();
          if (!watchOsdOpen || fid === 'osd:seekbar') return;
        }
        e.preventDefault();
        if (!e.repeat) focusManager.activateFocused();
      }
    };

    const onPointerMove = () => {
      focusManager.setInputMode('pointer');
    };

    window.addEventListener('keydown', onKeyDown);
    window.addEventListener('mousemove', onPointerMove, { passive: true });
    return () => {
      window.removeEventListener('keydown', onKeyDown);
      window.removeEventListener('mousemove', onPointerMove);
    };
  }, [
    exitConfirmOpen,
    history,
    railExpanded,
    route,
    screensaverOpen,
    statsOpen,
    watch,
    watchOsdOpen,
    watchPanel,
  ]);

  // Descendant controls are registered by the time these effects run.
  useEffect(() => {
    if (exitConfirmOpen) {
      focusManager.setActiveScope('modal');
      focusManager.focus('modal:cancel');
    }
  }, [exitConfirmOpen]);
  useEffect(() => {
    if (!restoreMain.current) return;
    restoreMain.current = false;
    if (!watch && !railExpanded && !exitConfirmOpen) focusManager.focusScope('main');
  }, [route, watch, railExpanded, exitConfirmOpen]);

  return (
    <div className="tv-shell">
      <NavRail
        expanded={railExpanded}
        activeScreen={route.screen}
        account={account}
        incognito={settings.incognito}
        hasUpdate={Boolean(startupUpdate?.configured && startupUpdate?.hasUpdate)}
        onSelect={(screen) => navigate({ screen }, false)}
        onExpand={() => setRailExpanded(true)}
        onCollapse={() => setRailExpanded(false)}
      />

      <main className="tv-stage" aria-hidden={Boolean(watch)}>
        {route.screen === 'home' && (
          <HomeScreen
            hideShorts={settings.hideShorts}
            hideLive={settings.hideLive}
            hideWatched={settings.hideWatched}
            onOpenWatch={(v, q, i) => openWatch(v, q, i)}
          />
        )}
        {route.screen === 'search' && (
          <SearchScreen
            incognito={settings.incognito}
            onOpenWatch={(v, q, i) => openWatch(v, q, i)}
            onOpenChannel={(id) => navigate({ screen: 'channel', id })}
            onOpenPlaylist={(id) => navigate({ screen: 'playlist', id })}
          />
        )}
        {route.screen === 'subscriptions' && (
          <SubscriptionsScreen
            account={account}
            onOpenWatch={(v, q, i) => openWatch(v, q, i)}
            onOpenChannel={(id) => navigate({ screen: 'channel', id })}
            onOpenAccount={() => navigate({ screen: 'account' }, true)}
          />
        )}
        {route.screen === 'shorts' && (
          <ShortsScreen
            onOpenWatch={(v, q, i, openComments) =>
              openWatch(v, q, i, false, openComments)
            }
            disabled={railExpanded || exitConfirmOpen || Boolean(watch)}
          />
        )}
        {route.screen === 'music' && (
          <MusicScreen
            onOpenAudio={(v, q, i) => openWatch(v, q, i, true)}
            onStartScreensaver={() => setScreensaverOpen(true)}
          />
        )}
        {route.screen === 'history' && (
          <HistoryScreen
            account={account}
            onOpenWatch={(v, q, i) => openWatch(v, q, i)}
            onOpenAccount={() => navigate({ screen: 'account' }, true)}
          />
        )}
        {route.screen === 'library' && (
          <LibraryScreen
            account={account}
            onOpenWatch={(v, q, i) => openWatch(v, q, i)}
            onOpenPlaylist={(id) => navigate({ screen: 'playlist', id })}
          />
        )}
        {route.screen === 'channel' && (
          <ChannelScreen
            channelId={route.id || 'UC_vn_tech'}
            onOpenWatch={(v, q, i) => openWatch(v, q, i)}
            onOpenPlaylist={(id) => navigate({ screen: 'playlist', id })}
          />
        )}
        {route.screen === 'playlist' && (
          <PlaylistScreen
            playlistId={route.id || 'PL_4k_demo'}
            onOpenWatch={(v, q, i) => openWatch(v, q, i)}
          />
        )}
        {route.screen === 'account' && (
          <AccountScreen
            account={account}
            customClientId={settings.customOAuthClientId}
            customClientSecret={settings.customOAuthClientSecret}
            onAccountChange={(next) => setAccount(next)}
          />
        )}
        {route.screen === 'lancast' && (
          <LanCastScreen
            onCastVideo={(videoId, startSec) => {
              setWatch({ videoId, initialSec: startSec ?? 0 });
              setWatchOsdOpen(true);
              setWatchPanel(null);
              setStatsOpen(false);
            }}
          />
        )}
        {route.screen === 'settings' && (
          <SettingsScreen
            settings={settings}
            initialTab={settingsInitialTab}
            initialUpdateResult={startupUpdate}
            onUpdate={updateSettings}
          />
        )}
      </main>

      {/* Startup Update Notification Banner (v1.0.1) */}
      {showUpdateBanner && startupUpdate?.latestVersion && (
        <aside className="update-banner" role="status" aria-live="polite">
          <div className="update-banner-title">
            <span className="update-banner-dot" aria-hidden="true" />
            {t('New update available: v{0}', startupUpdate.latestVersion)}
          </div>
          {startupUpdate.changelog && (
            <div className="update-banner-body">{startupUpdate.changelog}</div>
          )}
          <div className="update-banner-actions">
            <Focusable
              focusId="update:banner:details"
              className="pill-btn is-primary"
              onClick={openUpdateDetails}
            >
              {t('View details')}
            </Focusable>
            <Focusable
              focusId="update:banner:later"
              className="pill-btn"
              onClick={dismissUpdateBanner}
            >
              {t('Later')}
            </Focusable>
          </div>
        </aside>
      )}

      {watch && (
        <WatchScreen
          videoId={watch.videoId}
          initialSec={watch.initialSec}
          initialTitle={watch.initialTitle}
          initialChannelName={watch.initialChannelName}
          initialThumbnail={watch.initialThumbnail}
          initialAudioOnly={watch.audioOnly}
          settings={settings}
          osdOpen={watchOsdOpen}
          panel={watchPanel}
          statsOpen={statsOpen}
          onSetOsdOpen={setWatchOsdOpen}
          onSetPanel={setWatchPanel}
          onToggleStats={() => setStatsOpen((s) => !s)}
          onUpdateSettings={updateSettings}
          onOpenChannel={(id) => navigate({ screen: 'channel', id })}
          onOpenVideo={(v) => openWatch(v, watch.queue, watch.queueIndex)}
          onNextVideo={
            watch.queue && (watch.queueIndex ?? 0) + 1 < watch.queue.length
              ? () => playQueueOffset(1)
              : undefined
          }
          onPrevVideo={
            watch.queue && (watch.queueIndex ?? 0) > 0
              ? () => playQueueOffset(-1)
              : undefined
          }
        />
      )}

      <OledScreensaver
        visible={screensaverOpen}
        subtitle="MyTube · OLED Black"
        onDismiss={() => setScreensaverOpen(false)}
      />

      {exitConfirmOpen && (
        <div className="tv-modal-backdrop" role="dialog" aria-modal="true">
          <div className="tv-modal">
            <h2 className="stage-title" style={{ fontSize: 26 }}>
              {t('Exit MyTube?')}
            </h2>
            <div className="tv-modal-actions">
              <Focusable
                focusId="modal:cancel"
                scope="modal"
                className="pill-btn"
                onClick={() => setExitConfirmOpen(false)}
              >
                {t('Cancel')}
              </Focusable>
              <Focusable
                focusId="modal:exit"
                scope="modal"
                className="pill-btn is-accent"
                onClick={() => {
                  setExitConfirmOpen(false);
                  if (window.webOS?.platformBack) {
                    window.webOS.platformBack();
                  } else {
                    window.close();
                  }
                }}
              >
                {t('Exit')}
              </Focusable>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
