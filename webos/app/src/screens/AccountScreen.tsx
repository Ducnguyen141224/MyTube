import React, { useEffect, useState } from 'react';
import type { AccountProfile, DeviceCodeState } from '../types';
import { Focusable } from '../components/Focusable';
import { QrCode } from '../components/QrCode';
import { myTubeClient } from '../luna';
import { t } from '../i18n';

interface AccountScreenProps {
  account: AccountProfile;
  customClientId?: string;
  customClientSecret?: string;
  onAccountChange?: (account: AccountProfile) => void;
}

export const AccountScreen: React.FC<AccountScreenProps> = ({
  account,
  customClientId,
  customClientSecret,
  onAccountChange,
}) => {
  const [device, setDevice] = useState<DeviceCodeState | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  const generateCode = () => {
    setLoading(true);
    setError('');
    myTubeClient
      .authStart(customClientId || undefined, customClientSecret || undefined)
      .then((state) => setDevice(state))
      .catch((err) => setError(err instanceof Error ? err.message : t('Something went wrong')))
      .finally(() => setLoading(false));
  };

  useEffect(() => {
    if (!account.signedIn) {
      generateCode();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [account.signedIn]);

  // Poll Google TV Device Code authorization cleanly while pending
  useEffect(() => {
    if (account.signedIn || !device?.deviceCode || device.status !== 'pending') return;
    if (myTubeClient.getMode() === 'mock') return;
    let alive = true;
    const intervalMs = Math.max(3000, (device.intervalSec || 5) * 1000);
    const id = window.setInterval(() => {
      if (!device.deviceCode) return;
      myTubeClient
        .authPoll(device.deviceCode)
        .then((res) => {
          if (!alive) return;
          if (res.status === 'approved' && res.account) {
            onAccountChange?.(res.account);
            setDevice((prev) => (prev ? { ...prev, status: 'authorized' } : null));
          } else if (res.status === 'expired' || res.status === 'denied' || res.status === 'error') {
            setDevice((prev) => (prev ? { ...prev, status: 'expired' } : null));
            setError(res.errorText || t('The code expired. Try again.'));
          }
        })
        .catch(() => {
          // Keep waiting quietly until next poll
        });
    }, intervalMs);
    return () => {
      alive = false;
      window.clearInterval(id);
    };
  }, [account.signedIn, device?.deviceCode, device?.status, device?.intervalSec, onAccountChange]);

  return (
    <div>
      <h1 className="stage-title">{t('Account')}</h1>

      {account.signedIn ? (
        <div className="settings-card" style={{ maxWidth: 640, marginTop: 18 }}>
          <h2 className="shelf-heading">{account.name || t('Account connected')}</h2>
          {account.handle && <div className="stage-subtitle">{account.handle}</div>}
          <div style={{ marginTop: 20 }}>
            <Focusable
              focusId="account:signout"
              className="pill-btn"
              onClick={async () => {
                await myTubeClient.authSignOut().catch(() => {});
                onAccountChange?.({ signedIn: false });
              }}
            >
              {t('Sign out')}
            </Focusable>
          </div>
        </div>
      ) : (
        <div className="qr-split-card">
          <QrCode value={device?.qrUrl || 'https://youtube.com/activate'} size={244} />

          <div>
            <div className="stage-subtitle" style={{ fontSize: 20 }}>
              {t('Scan this QR code with your phone')}
            </div>
            <div style={{ marginTop: 10, color: 'var(--text-2)' }}>
              {device?.verificationUrl || 'https://youtube.com/activate'}
            </div>
            <div className="device-code-display">
              {loading ? '•••-•••' : device?.userCode || '---'}
            </div>
            <div className="stage-subtitle" style={{ marginBottom: 22 }}>
              {error || t('Waiting for approval…')}
            </div>
            <Focusable
              focusId="account:refresh"
              className="pill-btn is-primary"
              onClick={generateCode}
            >
              {t('Generate new code')}
            </Focusable>
          </div>
        </div>
      )}
    </div>
  );
};
