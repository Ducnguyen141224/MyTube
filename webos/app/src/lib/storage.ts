import type { AppSettings, SponsorAction, SponsorCategory } from '../types';
import { SPONSOR_CATEGORIES } from '../types';

const SETTINGS_KEY = 'mytube.settings.v1';

export function defaultSponsorActions(): Record<SponsorCategory, SponsorAction> {
  return {
    sponsor: 'skip',
    intro: 'skip',
    outro: 'ask',
    interaction: 'mute',
    selfpromo: 'ask',
    music_offtopic: 'show',
    preview: 'show',
    filler: 'show',
    poi_highlight: 'show',
    exclusive_access: 'show',
    chapter: 'show',
  };
}

export const DEFAULT_SETTINGS: AppSettings = {
  language: 'vi',
  theme: 'dark',
  accent: 'red',
  lowRamMode: false,
  ambientGlow: true,
  screensaverDelaySec: 120,
  defaultQuality: 'auto',
  preferredCodec: 'auto',
  aspectRatio: 'fit',
  defaultSpeed: 1,
  autoplayNext: true,
  captionsEnabled: false,
  captionsSize: 'medium',
  captionsBgOpacity: 0.72,
  deArrowEnabled: true,
  rydEnabled: true,
  sponsorBlockEnabled: true,
  sponsorActions: defaultSponsorActions(),
  filterKeywords: [],
  hideShorts: false,
  hideLive: false,
  hideWatched: false,
  incognito: false,
  ipv4Only: false,
  proxyUrl: '',
  customOAuthClientId: '',
  customOAuthClientSecret: '',
  updateRepo: 'Ducnguyen141224/MyTube',
  updateAutoCheck: true,
  updateIncludePrerelease: false,
};

export function loadLocalSettings(): AppSettings {
  try {
    const raw = window.localStorage.getItem(SETTINGS_KEY);
    if (!raw) return { ...DEFAULT_SETTINGS, sponsorActions: defaultSponsorActions() };
    const parsed = JSON.parse(raw) as Partial<AppSettings>;
    const actions = defaultSponsorActions();
    if (parsed.sponsorActions) {
      for (const cat of SPONSOR_CATEGORIES) {
        if (parsed.sponsorActions[cat]) actions[cat] = parsed.sponsorActions[cat];
      }
    }
    return {
      ...DEFAULT_SETTINGS,
      ...parsed,
      sponsorActions: actions,
      filterKeywords: Array.isArray(parsed.filterKeywords) ? parsed.filterKeywords : [],
    };
  } catch {
    return { ...DEFAULT_SETTINGS, sponsorActions: defaultSponsorActions() };
  }
}

export function saveLocalSettings(settings: AppSettings): void {
  try {
    window.localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings));
  } catch {
    // Storage quota or restricted webview; service store remains source of truth
  }
}
