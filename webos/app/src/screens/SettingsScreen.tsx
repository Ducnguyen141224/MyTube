import React, { useEffect, useRef, useState } from 'react';
import {
  ACCENT_HEX,
  SPONSOR_CATEGORIES,
  SPONSOR_COLORS,
  type AccentId,
  type AppSettings,
  type SponsorAction,
  type SponsorCategory,
  type UpdateCheckResult,
} from '../types';
import { Focusable } from '../components/Focusable';
import { myTubeClient } from '../luna';
import { getAppVersion } from '../lib/version';
import { t } from '../i18n';

interface SettingsScreenProps {
  settings: AppSettings;
  initialTab?: CategoryTab;
  initialUpdateResult?: UpdateCheckResult | null;
  onUpdate: (patch: Partial<AppSettings>) => void;
}

export type CategoryTab =
  | 'appearance'
  | 'playback'
  | 'sponsorblock'
  | 'filters'
  | 'network'
  | 'backup'
  | 'about';

const ACCENT_IDS: AccentId[] = ['red', 'pink', 'purple', 'blue', 'teal', 'green', 'amber'];
const SPONSOR_ACTION_CYCLE: SponsorAction[] = ['skip', 'ask', 'mute', 'show', 'ignore'];

const SB_LABEL_KEYS: Record<SponsorCategory, string> = {
  sponsor: 'Sponsor',
  intro: 'Intro',
  outro: 'Outro',
  interaction: 'Interaction Reminder',
  selfpromo: 'Self promotion',
  music_offtopic: 'Non-music section',
  preview: 'Preview',
  filler: 'Filler Tangent',
  poi_highlight: 'Highlight',
  exclusive_access: 'Exclusive Access',
  chapter: 'Chapters',
};

export const SettingsScreen: React.FC<SettingsScreenProps> = ({
  settings,
  initialTab,
  initialUpdateResult,
  onUpdate,
}) => {
  const appVersion = getAppVersion();
  const [cat, setCat] = useState<CategoryTab>(initialTab ?? 'appearance');
  const [toast, setToast] = useState('');
  const [importText, setImportText] = useState('');
  const [importStatus, setImportStatus] = useState('');
  const [updateChecking, setUpdateChecking] = useState(false);
  const [updateResult, setUpdateResult] = useState<UpdateCheckResult | null>(
    initialUpdateResult ?? null
  );
  const [updateError, setUpdateError] = useState('');
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const toastTimerRef = useRef<number | null>(null);

  useEffect(() => {
    if (initialTab) setCat(initialTab);
  }, [initialTab]);

  useEffect(() => {
    if (initialUpdateResult) setUpdateResult(initialUpdateResult);
  }, [initialUpdateResult]);

  useEffect(() => {
    return () => {
      if (toastTimerRef.current) window.clearTimeout(toastTimerRef.current);
    };
  }, []);

  const flash = (msg: string) => {
    setToast(msg);
    if (toastTimerRef.current) window.clearTimeout(toastTimerRef.current);
    toastTimerRef.current = window.setTimeout(() => setToast(''), 3500);
  };

  const handleImportContent = async (raw: string) => {
    const trimmed = raw.trim();
    if (!trimmed) {
      setImportStatus(t('Invalid backup file'));
      return;
    }
    try {
      const report = await myTubeClient.importData(trimmed);
      const msg = t(
        'Imported {0} subscriptions, {1} history entries, {2} playlists',
        report.subscriptions,
        report.history,
        report.playlists
      );
      setImportStatus(msg);
      flash(t('Backup imported successfully'));
    } catch (err) {
      const msg = err instanceof Error ? err.message : t('Invalid backup file');
      setImportStatus(t('Import failed: {0}', msg));
    }
  };

  const runUpdateCheck = async (force: boolean) => {
    const repo = settings.updateRepo.trim();
    if (!repo) {
      setUpdateError('');
      setUpdateResult({
        configured: false,
        currentVersion: appVersion,
        hasUpdate: false,
        installMode: 'store_or_devmode',
        canSelfInstall: false,
        reason: 'not_configured',
      });
      return;
    }
    if (!/^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/.test(repo)) {
      setUpdateResult(null);
      setUpdateError(t('Invalid repository format. Use owner/repo'));
      return;
    }
    setUpdateChecking(true);
    setUpdateError('');
    try {
      const res = await myTubeClient.updateCheck({
        currentVersion: appVersion,
        repo,
        includePrerelease: settings.updateIncludePrerelease,
        force,
      });
      setUpdateResult(res);
    } catch (err) {
      setUpdateError(
        t('Could not check for updates: {0}', err instanceof Error ? err.message : String(err))
      );
    } finally {
      setUpdateChecking(false);
    }
  };

  const categories: { id: CategoryTab; labelKey: string }[] = [
    { id: 'appearance', labelKey: 'Appearance' },
    { id: 'playback', labelKey: 'Video engine' },
    { id: 'sponsorblock', labelKey: 'SponsorBlock & DeArrow' },
    { id: 'filters', labelKey: 'Content filters' },
    { id: 'network', labelKey: 'Backend & network' },
    { id: 'backup', labelKey: 'Import / export' },
    { id: 'about', labelKey: 'About MyTube' },
  ];

  return (
    <div>
      <div className="stage-header">
        <h1 className="stage-title">{t('Settings')}</h1>
        {toast && <span className="pill-btn is-accent">{toast}</span>}
      </div>

      <div className="settings-grid">
        <nav aria-label={t('Settings')}>
          {categories.map((c) => (
            <Focusable
              key={c.id}
              focusId={`set:cat:${c.id}`}
              className={`panel-row ${cat === c.id ? 'is-active' : ''}`}
              style={cat === c.id ? { background: 'rgba(255,255,255,0.14)' } : undefined}
              onClick={() => setCat(c.id)}
            >
              <span>{t(c.labelKey)}</span>
            </Focusable>
          ))}
        </nav>

        <div>
          {cat === 'appearance' && (
            <div className="settings-card">
              <Focusable
                focusId="set:lang"
                className="panel-row"
                onClick={() => onUpdate({ language: settings.language === 'vi' ? 'en' : 'vi' })}
              >
                <span>{t('App language')}</span>
                <span>{settings.language === 'vi' ? t('Vietnamese') : t('English (US)')}</span>
              </Focusable>

              <Focusable
                focusId="set:theme"
                className="panel-row"
                onClick={() => onUpdate({ theme: settings.theme === 'oled' ? 'dark' : 'oled' })}
              >
                <span>{t('OLED Black')}</span>
                <span>{settings.theme === 'oled' ? t('On') : t('Off')}</span>
              </Focusable>

              <Focusable
                focusId="set:lowram"
                className="panel-row"
                onClick={() =>
                  onUpdate({
                    lowRamMode: !settings.lowRamMode,
                    ambientGlow: !settings.lowRamMode ? false : settings.ambientGlow,
                  })
                }
              >
                <span>{t('Low-RAM mode')}</span>
                <span>{settings.lowRamMode ? t('On') : t('Off')}</span>
              </Focusable>

              <Focusable
                focusId="set:ambient"
                className="panel-row"
                onClick={() => onUpdate({ ambientGlow: !settings.ambientGlow })}
              >
                <span>{t('Ambient mode')}</span>
                <span>{settings.ambientGlow ? t('On') : t('Off')}</span>
              </Focusable>

              <Focusable
                focusId="set:incognito"
                className="panel-row"
                onClick={() => {
                  const next = !settings.incognito;
                  onUpdate({ incognito: next });
                  void myTubeClient.setIncognito(next);
                }}
              >
                <span>{t('Incognito')}</span>
                <span>{settings.incognito ? t('On') : t('Off')}</span>
              </Focusable>

              <div style={{ marginTop: 18 }}>
                <div style={{ fontWeight: 600 }}>{t('Accent color')}</div>
                <div className="accent-swatch-row">
                  {ACCENT_IDS.map((id) => (
                    <Focusable
                      key={id}
                      focusId={`set:accent:${id}`}
                      className={`accent-swatch ${settings.accent === id ? 'is-selected' : ''}`}
                      style={{ backgroundColor: ACCENT_HEX[id] }}
                      aria-label={id}
                      onClick={() => onUpdate({ accent: id })}
                    >
                      <span />
                    </Focusable>
                  ))}
                </div>
              </div>
            </div>
          )}

          {cat === 'playback' && (
            <div className="settings-card">
              <Focusable
                focusId="set:quality"
                className="panel-row"
                onClick={() => {
                  const order: AppSettings['defaultQuality'][] = ['auto', '2160', '1440', '1080', '720'];
                  const next = order[(order.indexOf(settings.defaultQuality) + 1) % order.length];
                  onUpdate({ defaultQuality: next });
                }}
              >
                <span>{t('Default quality')}</span>
                <span>{settings.defaultQuality === 'auto' ? t('Auto') : `${settings.defaultQuality}p`}</span>
              </Focusable>
              <Focusable
                focusId="set:codec"
                className="panel-row"
                onClick={() => {
                  const order: AppSettings['preferredCodec'][] = ['auto', 'av1', 'vp9', 'h264'];
                  const next = order[(order.indexOf(settings.preferredCodec) + 1) % order.length];
                  onUpdate({ preferredCodec: next });
                }}
              >
                <span>{t('Video codec')}</span>
                <span>{settings.preferredCodec.toUpperCase()}</span>
              </Focusable>
              <Focusable
                focusId="set:autoplay"
                className="panel-row"
                onClick={() => onUpdate({ autoplayNext: !settings.autoplayNext })}
              >
                <span>{t('Autoplay next video')}</span>
                <span>{settings.autoplayNext ? t('On') : t('Off')}</span>
              </Focusable>
              <Focusable
                focusId="set:dearrow"
                className="panel-row"
                onClick={() => onUpdate({ deArrowEnabled: !settings.deArrowEnabled })}
              >
                <span>{t('DeArrow titles')}</span>
                <span>{settings.deArrowEnabled ? t('On') : t('Off')}</span>
              </Focusable>
              <Focusable
                focusId="set:ryd"
                className="panel-row"
                onClick={() => onUpdate({ rydEnabled: !settings.rydEnabled })}
              >
                <span>{t('Return YouTube Dislike')}</span>
                <span>{settings.rydEnabled ? t('On') : t('Off')}</span>
              </Focusable>
            </div>
          )}

          {cat === 'sponsorblock' && (
            <div className="settings-card">
              <Focusable
                focusId="set:sb:enable"
                className="panel-row"
                onClick={() => onUpdate({ sponsorBlockEnabled: !settings.sponsorBlockEnabled })}
              >
                <span>{t('Enable SponsorBlock')}</span>
                <span>{settings.sponsorBlockEnabled ? t('On') : t('Off')}</span>
              </Focusable>
              {SPONSOR_CATEGORIES.map((sbCat) => {
                const action = settings.sponsorActions[sbCat] ?? 'show';
                return (
                  <Focusable
                    key={sbCat}
                    focusId={`set:sb:${sbCat}`}
                    className="panel-row"
                    onClick={() => {
                      const next =
                        SPONSOR_ACTION_CYCLE[
                          (SPONSOR_ACTION_CYCLE.indexOf(action) + 1) % SPONSOR_ACTION_CYCLE.length
                        ];
                      onUpdate({
                        sponsorActions: { ...settings.sponsorActions, [sbCat]: next },
                      });
                    }}
                  >
                    <span style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
                      <span
                        className="legend-dot"
                        style={{ background: SPONSOR_COLORS[sbCat] }}
                      />
                      {t(SB_LABEL_KEYS[sbCat])}
                    </span>
                    <span style={{ textTransform: 'uppercase', fontSize: 14 }}>{action}</span>
                  </Focusable>
                );
              })}
            </div>
          )}

          {cat === 'filters' && (
            <div className="settings-card">
              <Focusable
                focusId="set:hide:shorts"
                className="panel-row"
                onClick={() => onUpdate({ hideShorts: !settings.hideShorts })}
              >
                <span>{t('Hide Shorts')}</span>
                <span>{settings.hideShorts ? t('On') : t('Off')}</span>
              </Focusable>
              <Focusable
                focusId="set:hide:live"
                className="panel-row"
                onClick={() => onUpdate({ hideLive: !settings.hideLive })}
              >
                <span>{t('Hide live streams')}</span>
                <span>{settings.hideLive ? t('On') : t('Off')}</span>
              </Focusable>
              <Focusable
                focusId="set:hide:watched"
                className="panel-row"
                onClick={() => onUpdate({ hideWatched: !settings.hideWatched })}
              >
                <span>{t('Hide watched')}</span>
                <span>{settings.hideWatched ? t('On') : t('Off')}</span>
              </Focusable>
            </div>
          )}

          {cat === 'network' && (
            <div className="settings-card">
              <Focusable
                focusId="set:ipv4"
                className="panel-row"
                onClick={() => onUpdate({ ipv4Only: !settings.ipv4Only })}
              >
                <span>{t('Use IPv4 only')}</span>
                <span>{settings.ipv4Only ? t('On') : t('Off')}</span>
              </Focusable>
              <div className="panel-row">
                <span>{t('Proxy')}</span>
                <span style={{ color: 'var(--text-2)' }}>
                  {settings.proxyUrl || t('Off')}
                </span>
              </div>
              <div className="panel-row">
                <span>{t('Version')}</span>
                <span>{appVersion} (webOS)</span>
              </div>
            </div>
          )}

          {cat === 'backup' && (
            <div className="settings-card">
              <Focusable
                focusId="set:export"
                className="panel-row"
                onClick={async () => {
                  try {
                    const json = await myTubeClient.exportBackup();
                    const blob = new Blob([json], { type: 'application/json' });
                    const url = URL.createObjectURL(blob);
                    const a = document.createElement('a');
                    a.href = url;
                    a.download = 'mytube-backup.json';
                    a.click();
                    URL.revokeObjectURL(url);
                    flash(t('Backup exported successfully'));
                  } catch {
                    flash(t('Export failed: storage picker unavailable'));
                  }
                }}
              >
                <span>{t('Export backup (JSON)')}</span>
                <span>JSON</span>
              </Focusable>

              {/* Real file picker import (W13) */}
              <input
                ref={fileInputRef}
                type="file"
                accept=".json,.csv,.opml,text/*"
                style={{ display: 'none' }}
                onChange={async (e) => {
                  const file = e.target.files?.[0];
                  if (!file) return;
                  const text = await file.text();
                  await handleImportContent(text);
                  e.target.value = '';
                }}
              />
              <Focusable
                focusId="set:import:file"
                className="panel-row"
                onClick={() => {
                  if (fileInputRef.current) {
                    fileInputRef.current.click();
                  } else {
                    setImportStatus(t('Import failed: file picker unavailable'));
                  }
                }}
              >
                <span>{t('Import from file')}</span>
                <span>JSON / CSV / OPML</span>
              </Focusable>

              {/* TV-friendly JSON paste fallback (W13) */}
              <div style={{ marginTop: 14 }}>
                <textarea
                  value={importText}
                  onChange={(e) => setImportText(e.target.value)}
                  placeholder={t('Paste backup JSON here')}
                  aria-label={t('Paste backup JSON here')}
                  rows={5}
                  style={{
                    width: '100%',
                    padding: 12,
                    borderRadius: 10,
                    background: 'var(--bg-elevated)',
                    color: 'var(--text-1)',
                    border: '1px solid var(--border)',
                    fontFamily: 'Consolas, monospace',
                    fontSize: 14,
                    resize: 'vertical',
                  }}
                />
                <div style={{ marginTop: 10, display: 'flex', gap: 12, alignItems: 'center' }}>
                  <Focusable
                    focusId="set:import:text"
                    className="pill-btn is-primary"
                    onClick={() => void handleImportContent(importText)}
                  >
                    {t('Import from JSON text')}
                  </Focusable>
                  {importStatus && <span className="stage-subtitle">{importStatus}</span>}
                </div>
              </div>
            </div>
          )}

          {cat === 'about' && (
            <div className="settings-card">
              <div className="panel-row">
                <span>{t('Current version: {0}', appVersion)}</span>
                <span>LG webOS</span>
              </div>

              {/* Honest LG webOS update limitation notice (U01-webOS) */}
              <div
                style={{
                  padding: '12px 16px',
                  margin: '10px 0 14px',
                  borderRadius: 10,
                  background: 'rgba(255, 255, 255, 0.05)',
                  borderLeft: '4px solid var(--accent)',
                  fontSize: 15,
                  color: 'var(--text-2)',
                  lineHeight: 1.45,
                }}
              >
                <div style={{ color: 'var(--text-1)', fontWeight: 600, marginBottom: 4 }}>
                  {t('LG webOS does not allow apps to self-install IPK files silently')}
                </div>
                <div>
                  {t(
                    'Update via LG Content Store, or use webOS Dev Manager / ares-install in Developer Mode (settings and data are preserved when updating the same app ID)'
                  )}
                </div>
              </div>

              <div style={{ marginBottom: 12 }}>
                <div style={{ fontSize: 15, color: 'var(--text-2)', marginBottom: 6 }}>
                  {t('Update source repository')}
                </div>
                <input
                  type="text"
                  value={settings.updateRepo}
                  onChange={(e) => onUpdate({ updateRepo: e.target.value })}
                  placeholder={t('GitHub repository (owner/repo)')}
                  aria-label={t('GitHub repository (owner/repo)')}
                  style={{
                    width: '100%',
                    height: 44,
                    padding: '0 14px',
                    borderRadius: 10,
                    background: 'var(--bg-elevated)',
                    color: 'var(--text-1)',
                    border: '1px solid var(--border)',
                    fontSize: 16,
                  }}
                />
              </div>

              <Focusable
                focusId="set:update:prerelease"
                className="panel-row"
                onClick={() =>
                  onUpdate({ updateIncludePrerelease: !settings.updateIncludePrerelease })
                }
              >
                <span>{t('Include pre-releases')}</span>
                <span>{settings.updateIncludePrerelease ? t('On') : t('Off')}</span>
              </Focusable>

              <Focusable
                focusId="set:update:auto"
                className="panel-row"
                onClick={() => onUpdate({ updateAutoCheck: !settings.updateAutoCheck })}
              >
                <span>{t('Auto-check for updates')}</span>
                <span>{settings.updateAutoCheck ? t('On') : t('Off')}</span>
              </Focusable>

              <div style={{ marginTop: 14, display: 'flex', gap: 12, alignItems: 'center' }}>
                <Focusable
                  focusId="set:update:check"
                  className="pill-btn is-primary"
                  onClick={() => void runUpdateCheck(true)}
                >
                  {updateChecking ? t('Checking…') : t('Check for updates')}
                </Focusable>
              </div>

              {updateError && (
                <div className="stage-subtitle" style={{ marginTop: 12, color: 'var(--accent)' }}>
                  {updateError}
                </div>
              )}

              {updateResult && (
                <div style={{ marginTop: 14, fontSize: 15, lineHeight: 1.5 }}>
                  {!updateResult.configured ? (
                    <div className="stage-subtitle">
                      {t('No update source configured')}.{' '}
                      {t('Enter a GitHub repository (owner/repo) in Settings to check for updates')}
                    </div>
                  ) : updateResult.hasUpdate ? (
                    <div>
                      <div style={{ fontWeight: 700, color: 'var(--accent)' }}>
                        {t('Update available: {0}', updateResult.latestVersion || '')}
                      </div>
                      {updateResult.changelog && (
                        <div style={{ marginTop: 6, whiteSpace: 'pre-line', color: 'var(--text-2)' }}>
                          <strong>{t('Changelog')}:</strong> {updateResult.changelog}
                        </div>
                      )}
                      {updateResult.releaseUrl && (
                        <div style={{ marginTop: 6, color: 'var(--link)', wordBreak: 'break-all' }}>
                          {t('Open release page')}: {updateResult.releaseUrl}
                        </div>
                      )}
                    </div>
                  ) : (
                    <div className="stage-subtitle">{t('You have the latest version')}</div>
                  )}
                </div>
              )}
            </div>
          )}
        </div>
      </div>
    </div>
  );
};
