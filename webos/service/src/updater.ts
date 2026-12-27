/**
 * U01-webOS: Honest, HTTPS-only GitHub Releases update checker for LG webOS.
 *
 * - NO hardcoded fake/placeholder repo: if `settings.updateRepo` is empty,
 *   returns `{ configured: false }`.
 * - Enforces 6-hour auto-check throttle (bypassed with `force: true`).
 * - Compares strict semver (never downgrades, skips prereleases unless requested).
 * - Explicitly reports `canSelfInstall: false`, `installMode: 'store_or_devmode'`
 *   because stock LG webOS prohibits regular apps from silently self-installing IPKs.
 */
import * as http from './http';
import { store } from './store';
import { UpdateCheckResult } from './types';

export const AUTO_CHECK_THROTTLE_MS = 6 * 3600 * 1000;
const REPO_RE = /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/;

export interface ParsedSemver {
  major: number;
  minor: number;
  patch: number;
  prerelease: string;
}

export function parseSemver(raw: string): ParsedSemver | null {
  if (!raw || typeof raw !== 'string') return null;
  const cleaned = raw.trim().replace(/^v/i, '');
  const m = cleaned.match(/^(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$/);
  if (!m) return null;
  return {
    major: Number(m[1]),
    minor: Number(m[2]),
    patch: Number(m[3]),
    prerelease: m[4] || '',
  };
}

/**
 * Returns > 0 if `a > b`, < 0 if `a < b`, 0 if equal.
 * Follows SemVer 2.0: stable release > prerelease of same core version.
 */
export function compareSemver(a: ParsedSemver, b: ParsedSemver): number {
  if (a.major !== b.major) return a.major - b.major;
  if (a.minor !== b.minor) return a.minor - b.minor;
  if (a.patch !== b.patch) return a.patch - b.patch;
  if (!a.prerelease && !b.prerelease) return 0;
  if (!a.prerelease) return 1;
  if (!b.prerelease) return -1;
  const pa = a.prerelease.split('.');
  const pb = b.prerelease.split('.');
  const len = Math.max(pa.length, pb.length);
  for (let i = 0; i < len; i++) {
    if (i >= pa.length) return -1;
    if (i >= pb.length) return 1;
    const na = /^\d+$/.test(pa[i]) ? Number(pa[i]) : NaN;
    const nb = /^\d+$/.test(pb[i]) ? Number(pb[i]) : NaN;
    if (!Number.isNaN(na) && !Number.isNaN(nb)) {
      if (na !== nb) return na - nb;
    } else if (pa[i] !== pb[i]) {
      return pa[i] < pb[i] ? -1 : 1;
    }
  }
  return 0;
}

export function isValidRepoSlug(repo: string | undefined): repo is string {
  return typeof repo === 'string' && REPO_RE.test(repo.trim()) && repo.indexOf('..') < 0;
}

interface GithubRelease {
  tag_name?: string;
  body?: string;
  html_url?: string;
  published_at?: string;
  draft?: boolean;
  prerelease?: boolean;
}

let lastCheckAt = 0;
let lastCheckKey = '';
let lastResult: UpdateCheckResult | null = null;

export function resetUpdateCache(): void {
  lastCheckAt = 0;
  lastCheckKey = '';
  lastResult = null;
}

export function evaluateReleases(
  repo: string,
  currentVersion: string,
  releases: GithubRelease[],
  includePrerelease: boolean,
): UpdateCheckResult {
  const cur = parseSemver(currentVersion);
  if (!cur) {
    return {
      configured: true,
      currentVersion,
      hasUpdate: false,
      installMode: 'store_or_devmode',
      canSelfInstall: false,
      reason: 'invalid_current_version',
    };
  }

  let best: { semver: ParsedSemver; release: GithubRelease } | null = null;
  const expectedPrefix = `https://github.com/${repo}/`;
  for (let i = 0; i < releases.length; i++) {
    const rel = releases[i];
    if (!rel || rel.draft) continue;
    if (rel.prerelease && !includePrerelease) continue;
    const sv = parseSemver(rel.tag_name || '');
    if (!sv) continue;
    if (sv.prerelease && !includePrerelease) continue;
    if (rel.html_url && !rel.html_url.startsWith(expectedPrefix)) continue;
    if (!best || compareSemver(sv, best.semver) > 0) {
      best = { semver: sv, release: rel };
    }
  }

  if (!best) {
    return {
      configured: true,
      currentVersion,
      hasUpdate: false,
      installMode: 'store_or_devmode',
      canSelfInstall: false,
      reason: 'no_matching_release',
    };
  }

  const cmp = compareSemver(best.semver, cur);
  const latestVersion = (best.release.tag_name || '').trim().replace(/^v/i, '');
  const releaseUrl =
    best.release.html_url && best.release.html_url.startsWith(expectedPrefix)
      ? best.release.html_url
      : undefined;

  return {
    configured: true,
    currentVersion,
    latestVersion,
    hasUpdate: cmp > 0,
    changelog: typeof best.release.body === 'string' ? best.release.body.slice(0, 8000) : undefined,
    releaseUrl,
    publishedAt: typeof best.release.published_at === 'string' ? best.release.published_at : undefined,
    installMode: 'store_or_devmode',
    canSelfInstall: false,
    reason: cmp > 0 ? 'update_available' : cmp < 0 ? 'downgrade_skipped' : 'up_to_date',
  };
}

export async function checkForUpdate(
  opts: {
    currentVersion?: string;
    repo?: string;
    includePrerelease?: boolean;
    force?: boolean;
    fetchReleases?: (url: string) => Promise<GithubRelease[]>;
    nowMs?: number;
  } = {},
): Promise<UpdateCheckResult> {
  const currentVersion = (opts.currentVersion || '1.0.0').trim();
  const s = store.getSettings();
  const rawRepo = (opts.repo !== undefined ? opts.repo : s.updateRepo || '').trim();
  const includePrerelease = Boolean(opts.includePrerelease);
  const nowMs = opts.nowMs !== undefined ? opts.nowMs : Date.now();

  if (!rawRepo) {
    return {
      configured: false,
      currentVersion,
      hasUpdate: false,
      installMode: 'store_or_devmode',
      canSelfInstall: false,
      reason: 'not_configured',
    };
  }
  if (!isValidRepoSlug(rawRepo)) {
    return {
      configured: false,
      currentVersion,
      hasUpdate: false,
      installMode: 'store_or_devmode',
      canSelfInstall: false,
      reason: 'invalid_repo',
    };
  }

  const key = `${rawRepo}|${currentVersion}|${includePrerelease ? '1' : '0'}`;
  if (!opts.force && lastResult && lastCheckKey === key && nowMs - lastCheckAt < AUTO_CHECK_THROTTLE_MS) {
    return { ...lastResult, throttled: true };
  }

  const apiUrl = includePrerelease
    ? `https://api.github.com/repos/${rawRepo}/releases?per_page=10`
    : `https://api.github.com/repos/${rawRepo}/releases/latest`;

  let releases: GithubRelease[];
  if (opts.fetchReleases) {
    releases = await opts.fetchReleases(apiUrl);
  } else {
    const { status, data } = await http.getJsonStatus<GithubRelease | GithubRelease[]>(apiUrl, {
      Accept: 'application/vnd.github+json',
      'User-Agent': 'MyTube-webOS/1.0',
    });
    if (status === 404) {
      releases = [];
    } else if (status >= 400 || !data) {
      return {
        configured: true,
        currentVersion,
        hasUpdate: false,
        installMode: 'store_or_devmode',
        canSelfInstall: false,
        reason: `http_${status || 'error'}`,
      };
    } else {
      releases = Array.isArray(data) ? data : [data];
    }
  }

  const result = evaluateReleases(rawRepo, currentVersion, releases, includePrerelease);
  lastCheckAt = nowMs;
  lastCheckKey = key;
  lastResult = result;
  return result;
}
