import React, { useCallback, useEffect, useState } from 'react';
import type { AccountProfile, VideoItem } from '../types';
import { Focusable } from '../components/Focusable';
import { VirtualizedGrid } from '../components/VirtualizedShelf';
import { myTubeClient } from '../luna';
import { t } from '../i18n';

interface HistoryScreenProps {
  account: AccountProfile;
  onOpenWatch: (video: VideoItem, queue?: readonly VideoItem[], index?: number) => void;
  onOpenAccount: () => void;
}

type HistoryTab = 'account' | 'local';

export const HistoryScreen: React.FC<HistoryScreenProps> = ({
  account,
  onOpenWatch,
  onOpenAccount,
}) => {
  const [tab, setTab] = useState<HistoryTab>(account.signedIn ? 'account' : 'local');
  const [accountEntries, setAccountEntries] = useState<VideoItem[]>([]);
  const [accountCont, setAccountCont] = useState<string | undefined>(undefined);
  const [accountSignedIn, setAccountSignedIn] = useState<boolean>(account.signedIn);
  const [accountLoading, setAccountLoading] = useState(false);
  const [accountError, setAccountError] = useState('');

  const [localEntries, setLocalEntries] = useState<VideoItem[]>([]);
  const [localLoading, setLocalLoading] = useState(true);
  const [confirmClear, setConfirmClear] = useState(false);

  const loadAccountHistory = useCallback(async (continuation?: string) => {
    setAccountLoading(true);
    setAccountError('');
    try {
      const res = await myTubeClient.accountHistory({ continuation, limit: 40 });
      setAccountSignedIn(res.signedIn);
      setAccountCont(res.continuation);
      setAccountEntries((prev) =>
        continuation ? [...prev, ...res.entries] : res.entries
      );
    } catch (err) {
      setAccountError(err instanceof Error ? err.message : t('Something went wrong'));
    } finally {
      setAccountLoading(false);
    }
  }, []);

  const loadLocalHistory = useCallback(async () => {
    setLocalLoading(true);
    try {
      const lib = await myTubeClient.library();
      setLocalEntries(lib.history);
    } catch {
      setLocalEntries([]);
    } finally {
      setLocalLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadLocalHistory();
    if (account.signedIn) {
      void loadAccountHistory();
    }
  }, [account.signedIn, loadAccountHistory, loadLocalHistory]);

  return (
    <div>
      <div className="stage-header">
        <h1 className="stage-title">{t('Watched videos')}</h1>
        <div style={{ display: 'flex', gap: 10 }}>
          {tab === 'account' && account.signedIn && (
            <Focusable
              focusId="hist:refresh"
              className="pill-btn"
              onClick={() => void loadAccountHistory()}
            >
              {accountLoading ? t('Refreshing history…') : t('Sync from account')}
            </Focusable>
          )}
          {tab === 'local' && localEntries.length > 0 && (
            <Focusable
              focusId="hist:clear"
              className="pill-btn"
              onClick={() => setConfirmClear(true)}
            >
              {t('Clear watch history')}
            </Focusable>
          )}
        </div>
      </div>

      <div className="chips-row scroll-x">
        <Focusable
          focusId="hist:tab:account"
          className={`tv-chip ${tab === 'account' ? 'is-active' : ''}`}
          onClick={() => {
            setTab('account');
            if (account.signedIn && accountEntries.length === 0) {
              void loadAccountHistory();
            }
          }}
        >
          {t('Account history')}
        </Focusable>
        <Focusable
          focusId="hist:tab:local"
          className={`tv-chip ${tab === 'local' ? 'is-active' : ''}`}
          onClick={() => setTab('local')}
        >
          {t('History')}
        </Focusable>
      </div>

      {tab === 'account' ? (
        !accountSignedIn && !account.signedIn ? (
          <div className="settings-card" style={{ maxWidth: 680 }}>
            <div className="stage-subtitle" style={{ marginBottom: 18, fontSize: 19 }}>
              {t('Sign in to view your YouTube account watch history')}
            </div>
            <Focusable
              focusId="hist:signin"
              className="pill-btn is-primary"
              onClick={onOpenAccount}
            >
              {t('Sign in now')}
            </Focusable>
          </div>
        ) : accountLoading && accountEntries.length === 0 ? (
          <div className="stage-subtitle">{t('Refreshing history…')}</div>
        ) : accountError ? (
          <div>
            <div className="stage-subtitle" style={{ marginBottom: 14 }}>
              {accountError}
            </div>
            <Focusable
              focusId="hist:retry"
              className="pill-btn is-primary"
              onClick={() => void loadAccountHistory()}
            >
              {t('Try again')}
            </Focusable>
          </div>
        ) : accountEntries.length === 0 ? (
          <div className="stage-subtitle">{t('No account watch history found')}</div>
        ) : (
          <>
            <VirtualizedGrid
              prefix="hist-acc"
              items={accountEntries}
              onOpen={(v, q, i) => onOpenWatch(v, q, i)}
            />
            {accountCont && (
              <div style={{ display: 'flex', justifyContent: 'center', paddingBottom: 24 }}>
                <Focusable
                  focusId="hist:acc:more"
                  className="pill-btn"
                  onClick={() => void loadAccountHistory(accountCont)}
                >
                  {accountLoading ? t('Loading…') : t('Load more')}
                </Focusable>
              </div>
            )}
          </>
        )
      ) : localLoading ? (
        <div className="stage-subtitle">{t('Loading…')}</div>
      ) : localEntries.length === 0 ? (
        <div className="stage-subtitle">{t('Your watch history is empty')}</div>
      ) : (
        <VirtualizedGrid
          prefix="hist-local"
          items={localEntries}
          onOpen={(v, q, i) => onOpenWatch(v, q, i)}
        />
      )}

      {confirmClear && (
        <div className="tv-modal-backdrop" role="dialog" aria-modal="true">
          <div className="tv-modal">
            <h2 className="stage-title" style={{ fontSize: 24 }}>
              {t('Confirm clear history')}
            </h2>
            <p className="stage-subtitle" style={{ marginTop: 10 }}>
              {t('All watch history on this device and resume positions will be deleted.')}
            </p>
            <div className="tv-modal-actions">
              <Focusable
                focusId="hist:clear:cancel"
                className="pill-btn"
                onClick={() => setConfirmClear(false)}
              >
                {t('Cancel')}
              </Focusable>
              <Focusable
                focusId="hist:clear:confirm"
                className="pill-btn is-accent"
                onClick={async () => {
                  setConfirmClear(false);
                  await myTubeClient.historyRemove({ clearAll: true }).catch(() => {});
                  setLocalEntries([]);
                }}
              >
                {t('Confirm')}
              </Focusable>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
