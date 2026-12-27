import { describe, expect, it } from 'vitest';
import { reduceBack, type BackStackState } from '../src/lib/backStack';

describe('reduceBack', () => {
  const base: BackStackState = {
    exitConfirmOpen: false,
    statsOpen: false,
    screensaverOpen: false,
    watch: null,
    watchOsdOpen: false,
    watchPanel: null,
    railExpanded: false,
    history: [],
    current: { screen: 'home' },
  };

  it('walks the exact YouTube on TV back hierarchy top-to-bottom', () => {
    let state: BackStackState = {
      ...base,
      screensaverOpen: true,
      exitConfirmOpen: true,
      statsOpen: true,
      watch: { videoId: 'abc' },
      watchOsdOpen: true,
      watchPanel: 'comments',
      railExpanded: true,
      history: [{ screen: 'search' }],
      current: { screen: 'channel', id: 'UC1' },
    };

    const s1 = reduceBack(state);
    expect(s1.action).toBe('close_screensaver');
    state = s1.next;

    const s2 = reduceBack(state);
    expect(s2.action).toBe('close_exit_confirm');
    state = s2.next;

    const s3 = reduceBack(state);
    expect(s3.action).toBe('close_stats');
    state = s3.next;

    const s4 = reduceBack(state);
    expect(s4.action).toBe('close_watch_panel');
    state = s4.next;

    const s5 = reduceBack(state);
    expect(s5.action).toBe('hide_watch_osd');
    state = s5.next;

    const s6 = reduceBack(state);
    expect(s6.action).toBe('close_player');
    state = s6.next;

    const s7 = reduceBack(state);
    expect(s7.action).toBe('pop_route');
    expect(s7.next.current.screen).toBe('search');
    state = { ...s7.next, railExpanded: true };

    const s8 = reduceBack(state);
    expect(s8.action).toBe('collapse_rail');
    state = s8.next;

    const s9 = reduceBack(state);
    expect(s9.action).toBe('show_exit_confirm');
    expect(s9.next.exitConfirmOpen).toBe(true);
  });
});
