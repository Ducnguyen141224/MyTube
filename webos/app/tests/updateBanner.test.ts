import { describe, expect, it, beforeEach } from 'vitest';
import {
  dismissUpdateVersion,
  getAppVersion,
  getDismissedUpdateVersion,
  shouldShowUpdateBanner,
} from '../src/lib/version';
import type { UpdateCheckResult } from '../src/types';

describe('version & startup update banner (v1.0.1)', () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  it('uses dynamic injected app version (not hardcoded 1.0.0)', () => {
    const version = getAppVersion();
    expect(version).toMatch(/^\d+\.\d+\.\d+/);
    expect(version).not.toBe('1.0.0');
  });

  it('shows startup update banner when a newer configured version exists and hides after dismiss', () => {
    const update: UpdateCheckResult = {
      configured: true,
      currentVersion: '1.0.1',
      latestVersion: '1.1.0',
      hasUpdate: true,
      changelog: 'Bugfixes',
      installMode: 'store_or_devmode',
      canSelfInstall: false,
    };

    expect(shouldShowUpdateBanner(update, getDismissedUpdateVersion())).toBe(true);
    expect(shouldShowUpdateBanner({ ...update, hasUpdate: false }, '')).toBe(false);
    expect(shouldShowUpdateBanner({ ...update, configured: false }, '')).toBe(false);

    dismissUpdateVersion('1.1.0');
    expect(getDismissedUpdateVersion()).toBe('1.1.0');
    expect(shouldShowUpdateBanner(update, getDismissedUpdateVersion())).toBe(false);

    // Newer version re-alerts cleanly
    expect(shouldShowUpdateBanner({ ...update, latestVersion: '1.2.0' }, getDismissedUpdateVersion())).toBe(true);
  });
});
