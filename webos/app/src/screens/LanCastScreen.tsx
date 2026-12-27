import React, { useEffect, useRef, useState } from 'react';
import type { LanCastStatus } from '../types';
import { Focusable } from '../components/Focusable';
import { QrCode } from '../components/QrCode';
import { myTubeClient } from '../luna';
import { t } from '../i18n';

interface LanCastScreenProps {
  onCastVideo?: (videoId: string, startSec?: number) => void;
}

export const LanCastScreen: React.FC<LanCastScreenProps> = ({ onCastVideo }) => {
  const [status, setStatus] = useState<LanCastStatus>({ running: false, url: '' });
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const lastSeenRef = useRef<number>(0);

  const start = () => {
    setError('');
    setLoading(true);
    myTubeClient
      .lanCastStart()
      .then((res) => {
        setStatus(res);
        setLoading(false);
      })
      .catch((err) => {
        setLoading(false);
        setStatus({ running: false, url: '' });
        setError(err instanceof Error ? err.message : t('LAN Cast unavailable'));
      });
  };

  const stop = () => {
    myTubeClient.lanCastStop().then(() => setStatus({ running: false, url: '' }));
  };

  useEffect(() => {
    start();
  }, []);

  // Poll for incoming LAN Cast links from phone
  useEffect(() => {
    if (!status.running || myTubeClient.getMode() === 'mock') return;
    let alive = true;
    const id = window.setInterval(() => {
      myTubeClient
        .lanCastStatus()
        .then((next) => {
          if (!alive) return;
          if (next.lastVideo && next.lastVideo.receivedAt > lastSeenRef.current) {
            lastSeenRef.current = next.lastVideo.receivedAt;
            onCastVideo?.(next.lastVideo.videoId, next.lastVideo.startSec);
          }
        })
        .catch(() => {});
    }, 2000);
    return () => {
      alive = false;
      window.clearInterval(id);
    };
  }, [status.running, onCastVideo]);

  return (
    <div>
      <h1 className="stage-title">{t('Cast over LAN')}</h1>
      <div className="qr-split-card">
        {/* Never render a fake/example IP QR when service isn't ready (W14) */}
        {status.url ? (
          <QrCode value={status.url} size={244} />
        ) : (
          <div
            className="qr-box"
            style={{
              width: 280,
              height: 280,
              background: 'var(--surface-2)',
              color: 'var(--text-2)',
              textAlign: 'center',
              fontSize: 16,
            }}
          >
            {loading
              ? t('Starting LAN Cast server…')
              : error || t('LAN Cast unavailable')}
          </div>
        )}
        <div>
          <h2 className="shelf-heading">
            {t('Scan to send a YouTube link from your phone')}
          </h2>
          {status.url && (
            <div
              style={{
                fontFamily: 'Consolas, monospace',
                fontSize: 16,
                color: 'var(--link)',
                wordBreak: 'break-all',
                margin: '12px 0 18px',
              }}
            >
              {status.url}
            </div>
          )}
          <div className="stage-subtitle" style={{ marginBottom: 22 }}>
            {loading
              ? t('Starting LAN Cast server…')
              : error || t('Waiting for a link from your phone…')}
          </div>
          {status.running ? (
            <Focusable focusId="lan:stop" className="pill-btn" onClick={stop}>
              {t('Stop LAN Cast')}
            </Focusable>
          ) : (
            <Focusable focusId="lan:start" className="pill-btn is-primary" onClick={start}>
              {t('Start LAN Cast')}
            </Focusable>
          )}
        </div>
      </div>
    </div>
  );
};
