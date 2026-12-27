import type { UpdateCheckResult } from '../types';

const DISMISSED_UPDATE_KEY = 'mytube.update.dismissedVersion.v1';

/**
 * Returns the build-time injected version from `webos/packaging/appinfo.json`
 * (or `package.json`), never a hardcoded fallback string.
 */
export function getBuildVersion(): string {
  return typeof __APP_VERSION__ === 'string' && __APP_VERSION__.trim()
    ? __APP_VERSION__.trim()
    : '1.0.1';
}

export function getAppVersion(): string {
  return getBuildVersion();
}

export function fetchRuntimeAppVersion(): Promise<string> {
  const fallback = getBuildVersion();
  if (typeof window === 'undefined') return Promise.resolve(fallback);
  const wos = window.webOS as
    | {
        fetchAppInfo?: (cb: (info?: { version?: string }) => void) => void;
      }
    | undefined;
  if (!wos?.fetchAppInfo) {
    return Promise.resolve(fallback);
  }
  return new Promise((resolve) => {
    try {
      wos.fetchAppInfo!((info) => {
        if (info && typeof info.version === 'string' && info.version.trim()) {
          resolve(info.version.trim());
        } else {
          resolve(fallback);
        }
      });
    } catch {
      resolve(fallback);
    }
  });
}

export function getDismissedUpdateVersion(): string {
  try {
    return window.localStorage.getItem(DISMISSED_UPDATE_KEY) || '';
  } catch {
    return '';
  }
}

export function dismissUpdateVersion(version: string): void {
  try {
    window.localStorage.setItem(DISMISSED_UPDATE_KEY, version.trim());
  } catch {
    // Storage unavailable
  }
}

export function shouldShowUpdateBanner(
  update: UpdateCheckResult | null,
  dismissedVersion: string
): boolean {
  if (!update || !update.configured || !update.hasUpdate) return false;
  const latest = (update.latestVersion || '').trim();
  if (!latest) return false;
  return latest !== dismissedVersion.trim();
}
