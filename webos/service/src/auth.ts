/**
 * Google TV OAuth 2.0 Device Flow authentication (youtube.com/activate).
 * Ported from Stream-Tube-Desktop `src/api/auth.rs` (MIT).
 * Supports configurable client ID/secret via Settings or authStart params.
 */
import crypto from 'crypto';
import * as http from './http';
import { nowSec } from './jsonParse';
import { redactSecrets, store } from './store';
import { AccountInfo } from './types';

// Public OAuth client of the YouTube TV app (overrideable in Settings)
const DEFAULT_CLIENT_ID = '861556708454-d6dlm3lh05idd8npek18k6be8ba3oc68.apps.googleusercontent.com';
const DEFAULT_CLIENT_SECRET = 'SboVhoG9s0rNafixCSGGKXAT';
const SCOPE = 'http://gdata.youtube.com https://www.googleapis.com/auth/youtube-paid-content';
export const TV7_VERSION = '7.20251120.13.00';
export const TV7_UA =
  'Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)';
const ACTIVATE_URL = 'https://www.youtube.com/activate';

export interface DeviceCodeResult {
  deviceCode: string;
  userCode: string;
  verificationUrl: string;
  manualUrl: string;
  interval: number;
  expiresIn: number;
}

export interface PollLoginResult {
  status: 'pending' | 'slow_down' | 'approved' | 'expired' | 'denied' | 'error';
  account?: AccountInfo;
  errorText?: string;
}

function activeClientCreds(overrideId?: string, overrideSecret?: string): { clientId: string; clientSecret: string } {
  const s = store.getSettings();
  const id = (overrideId || s.oauthClientId || '').trim() || DEFAULT_CLIENT_ID;
  const secret = (overrideSecret || s.oauthClientSecret || '').trim() || DEFAULT_CLIENT_SECRET;
  return { clientId: id, clientSecret: secret };
}

export function buildActivationUrl(userCode: string): string {
  return `${ACTIVATE_URL}?user_code=${http.urlencode(userCode)}`;
}

export function hasStoredAccount(): boolean {
  const a = store.getAuth();
  return Boolean(a && a.refreshToken);
}

export function isSignedIn(): boolean {
  return !store.isIncognito() && hasStoredAccount();
}

export function currentAccount(): AccountInfo | undefined {
  if (store.isIncognito()) return undefined;
  const a = store.getAuth();
  return a && a.refreshToken ? a.account : undefined;
}

export function otherAccounts(): AccountInfo[] {
  return store.getAuthAccounts().map((a) => a.account || { name: 'YouTube account' });
}

export function authStatus(): {
  signedIn: boolean;
  incognito: boolean;
  account?: AccountInfo;
  otherAccounts: AccountInfo[];
  hasCustomClient: boolean;
} {
  const s = store.getSettings();
  const acc = currentAccount();
  return {
    signedIn: isSignedIn(),
    incognito: store.isIncognito(),
    ...(acc ? { account: acc } : {}),
    otherAccounts: otherAccounts(),
    hasCustomClient: Boolean(s.oauthClientId && s.oauthClientId.trim()),
  };
}

export async function startLogin(overrideClientId?: string, overrideClientSecret?: string): Promise<DeviceCodeResult> {
  if (overrideClientId && overrideClientId.trim()) {
    store.updateSettings({
      oauthClientId: overrideClientId.trim(),
      oauthClientSecret: (overrideClientSecret || '').trim(),
    });
  }
  const { clientId } = activeClientCreds(overrideClientId, overrideClientSecret);
  const deviceId = crypto.randomBytes(16).toString('hex');
  const { data } = await http.postJsonStatus<Record<string, unknown>>(
    'https://www.youtube.com/o/oauth2/device/code',
    { client_id: clientId, scope: SCOPE, device_id: deviceId, device_model: 'ytlr::' },
    { 'User-Agent': TV7_UA },
  );
  if (!data || typeof data.device_code !== 'string' || typeof data.user_code !== 'string') {
    throw new Error('OAuth device code endpoint did not return a device/user code');
  }
  return {
    deviceCode: data.device_code,
    userCode: data.user_code,
    verificationUrl: buildActivationUrl(data.user_code),
    manualUrl: 'youtube.com/activate',
    interval: Number(data.interval) || 5,
    expiresIn: Number(data.expires_in) || 1800,
  };
}

function sameAccount(
  a: { refreshToken: string; account?: AccountInfo },
  b: { refreshToken: string; account?: AccountInfo },
): boolean {
  if (a.refreshToken === b.refreshToken) return true;
  if (a.account && b.account) {
    if (a.account.handle && b.account.handle) return a.account.handle === b.account.handle;
    if (!a.account.handle && !b.account.handle && a.account.name) return a.account.name === b.account.name;
  }
  return false;
}

function activateAuth(next: {
  accessToken: string;
  refreshToken: string;
  expiresAt: number;
  account: AccountInfo;
}): void {
  store.setIncognito(false);
  const cur = store.getAuth();
  const saved = store.getAuthAccounts();
  let historyKey = crypto.randomBytes(8).toString('hex');
  const existing = (cur ? [cur, ...saved] : saved).find((x) => sameAccount(x, next));
  if (existing && existing.historyKey) historyKey = existing.historyKey;

  const filteredSaved = saved.filter((x) => !sameAccount(x, next));
  if (cur && cur.refreshToken && !sameAccount(cur, next)) {
    filteredSaved.unshift(cur);
  }
  store.setAuth({ ...next, historyKey });
  store.setAuthAccounts(filteredSaved);
}

export async function pollLogin(deviceCode: string): Promise<PollLoginResult> {
  if (!deviceCode) return { status: 'error', errorText: 'Missing deviceCode' };
  const { clientId, clientSecret } = activeClientCreds();
  const { data } = await http.postJsonStatus<Record<string, unknown>>(
    'https://www.youtube.com/o/oauth2/token',
    {
      client_id: clientId,
      client_secret: clientSecret,
      code: deviceCode,
      grant_type: 'http://oauth.net/grant_type/device/1.0',
    },
    { 'User-Agent': TV7_UA },
  );
  if (!data) return { status: 'error', errorText: 'Empty token response' };
  if (typeof data.error === 'string') {
    switch (data.error) {
      case 'authorization_pending':
        return { status: 'pending' };
      case 'slow_down':
        return { status: 'slow_down' };
      case 'expired_token':
        return { status: 'expired', errorText: 'The code expired. Try again.' };
      case 'access_denied':
        return { status: 'denied', errorText: 'Sign-in was cancelled.' };
      default:
        return { status: 'error', errorText: redactSecrets(`Sign-in failed: ${data.error}`) };
    }
  }
  const accessToken = typeof data.access_token === 'string' ? data.access_token : '';
  const refreshToken = typeof data.refresh_token === 'string' ? data.refresh_token : '';
  if (!accessToken || !refreshToken) {
    return { status: 'error', errorText: 'Missing access/refresh token' };
  }
  const expiresIn = Number(data.expires_in) || 3600;
  const expiresAt = nowSec() + expiresIn - 60;
  let account: AccountInfo = { name: 'YouTube account' };
  try {
    account = await fetchAccount(accessToken);
  } catch {
    // Keep fallback name
  }
  activateAuth({ accessToken, refreshToken, expiresAt, account });
  return { status: 'approved', account };
}

export async function getAccessToken(): Promise<string | undefined> {
  if (store.isIncognito()) return undefined;
  const cur = store.getAuth();
  if (!cur || !cur.refreshToken) return undefined;
  if (cur.accessToken && cur.expiresAt > nowSec()) {
    return cur.accessToken;
  }
  const { clientId, clientSecret } = activeClientCreds();
  try {
    const { status, data } = await http.postJsonStatus<Record<string, unknown>>(
      'https://www.youtube.com/o/oauth2/token',
      {
        client_id: clientId,
        client_secret: clientSecret,
        refresh_token: cur.refreshToken,
        grant_type: 'refresh_token',
      },
      { 'User-Agent': TV7_UA },
    );
    if (data && typeof data.access_token === 'string') {
      const expiresIn = Number(data.expires_in) || 3600;
      cur.accessToken = data.access_token;
      cur.expiresAt = nowSec() + expiresIn - 60;
      store.setAuth(cur);
      return cur.accessToken;
    }
    if (status === 400 || status === 401) {
      store.setAuth(null);
    }
  } catch {
    return undefined;
  }
  return undefined;
}

export function switchAccount(index: number): AccountInfo | undefined {
  const saved = store.getAuthAccounts();
  if (index < 0 || index >= saved.length) return undefined;
  const [next] = saved.splice(index, 1);
  const cur = store.getAuth();
  if (cur && cur.refreshToken) saved.unshift(cur);
  store.setAuthAccounts(saved);
  store.setAuth(next);
  store.setIncognito(false);
  return next.account;
}

export function signOut(): void {
  store.setIncognito(false);
  store.setAuth(null);
  store.setAuthAccounts([]);
  store.flush();
}

export async function tvCallWithToken(
  token: string,
  endpoint: string,
  body: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const s = store.getSettings();
  const payload = {
    ...body,
    context: {
      client: {
        clientName: 'TVHTML5',
        clientVersion: TV7_VERSION,
        hl: s.language || 'vi',
        gl: s.region || 'VN',
      },
    },
  };
  return http.postJson<Record<string, unknown>>(
    `https://www.youtube.com/youtubei/v1/${endpoint}?prettyPrint=false`,
    payload,
    {
      'User-Agent': TV7_UA,
      Authorization: `Bearer ${token}`,
      'X-YouTube-Client-Name': '7',
      'X-YouTube-Client-Version': TV7_VERSION,
      Origin: 'https://www.youtube.com',
    },
  );
}

export async function tvCall(endpoint: string, body: Record<string, unknown>): Promise<Record<string, unknown>> {
  const token = await getAccessToken();
  if (!token) throw new Error('Not signed in');
  return tvCallWithToken(token, endpoint, body);
}

async function fetchAccount(token: string): Promise<AccountInfo> {
  const r = await tvCallWithToken(token, 'account/accounts_list', {
    accountReadMask: { returnOwner: true },
  });
  // Shallow search for accountItem / accountItemRenderer
  const search = (v: unknown): Record<string, unknown> | undefined => {
    if (!v || typeof v !== 'object') return undefined;
    if (Array.isArray(v)) {
      for (let i = 0; i < v.length; i++) {
        const res = search(v[i]);
        if (res) return res;
      }
      return undefined;
    }
    const obj = v as Record<string, unknown>;
    if (obj.accountItem && typeof obj.accountItem === 'object') return obj.accountItem as Record<string, unknown>;
    if (obj.accountItemRenderer && typeof obj.accountItemRenderer === 'object') {
      return obj.accountItemRenderer as Record<string, unknown>;
    }
    const keys = Object.keys(obj);
    for (let i = 0; i < keys.length; i++) {
      const res = search(obj[keys[i]]);
      if (res) return res;
    }
    return undefined;
  };
  const item = search(r) || r;
  const pickText = (v: unknown): string => {
    if (typeof v === 'string') return v;
    if (!v || typeof v !== 'object') return '';
    const o = v as Record<string, unknown>;
    if (typeof o.simpleText === 'string') return o.simpleText;
    if (Array.isArray(o.runs)) {
      return (o.runs as Array<{ text?: string }>).map((x) => x.text || '').join('');
    }
    return '';
  };
  const thumbs =
    item.accountPhoto && typeof item.accountPhoto === 'object'
      ? (item.accountPhoto as { thumbnails?: Array<{ url?: string }> }).thumbnails
      : undefined;
  const avatar = thumbs && thumbs.length > 0 ? thumbs[thumbs.length - 1].url : undefined;
  return {
    name: pickText(item.accountName) || 'YouTube account',
    handle: pickText(item.channelHandle) || undefined,
    avatar,
  };
}
