import type { RouteEntry, WatchPanel, WatchState } from '../types';

export interface BackStackState {
  exitConfirmOpen: boolean;
  statsOpen: boolean;
  screensaverOpen: boolean;
  watch: WatchState | null;
  watchOsdOpen: boolean;
  watchPanel: WatchPanel;
  railExpanded: boolean;
  history: RouteEntry[];
  current: RouteEntry;
}

export type BackOutcome =
  | { action: 'close_screensaver'; next: BackStackState }
  | { action: 'close_exit_confirm'; next: BackStackState }
  | { action: 'close_stats'; next: BackStackState }
  | { action: 'close_watch_panel'; next: BackStackState }
  | { action: 'hide_watch_osd'; next: BackStackState }
  | { action: 'close_player'; next: BackStackState }
  | { action: 'pop_route'; next: BackStackState }
  | { action: 'collapse_rail'; next: BackStackState }
  | { action: 'open_rail'; next: BackStackState }
  | { action: 'show_exit_confirm'; next: BackStackState };

/**
 * Deterministic Back-button reducer implementing the YouTube on TV hierarchy:
 * screensaver -> exit dialog -> stats/overlay -> watch side panel -> watch OSD
 * -> watch player -> previous route -> collapse rail -> show exit confirmation.
 */
export function reduceBack(state: BackStackState): BackOutcome {
  if (state.screensaverOpen) {
    return {
      action: 'close_screensaver',
      next: { ...state, screensaverOpen: false },
    };
  }

  if (state.exitConfirmOpen) {
    return {
      action: 'close_exit_confirm',
      next: { ...state, exitConfirmOpen: false },
    };
  }

  if (state.statsOpen) {
    return {
      action: 'close_stats',
      next: { ...state, statsOpen: false },
    };
  }

  if (state.watch) {
    if (state.watchPanel !== null) {
      return {
        action: 'close_watch_panel',
        next: { ...state, watchPanel: null },
      };
    }
    if (state.watchOsdOpen) {
      return {
        action: 'hide_watch_osd',
        next: { ...state, watchOsdOpen: false },
      };
    }
    return {
      action: 'close_player',
      next: {
        ...state,
        watch: null,
        watchOsdOpen: false,
        watchPanel: null,
      },
    };
  }

  if (state.history.length > 0) {
    const history = state.history.slice(0, -1);
    const prev = state.history[state.history.length - 1];
    return {
      action: 'pop_route',
      next: {
        ...state,
        history,
        current: prev,
        railExpanded: false,
      },
    };
  }

  if (state.railExpanded) {
    return {
      action: 'collapse_rail',
      next: { ...state, railExpanded: false },
    };
  }

  return {
    action: 'show_exit_confirm',
    next: { ...state, exitConfirmOpen: true },
  };
}
