import React, { useEffect, useState } from 'react';
import { t } from '../i18n';

interface OledScreensaverProps {
  visible: boolean;
  subtitle?: string;
  onDismiss: () => void;
}

/**
 * True OLED Black (#000000) pixel-shifting screensaver.
 * Periodically shifts content subtly across the screen to prevent burn-in
 * during Music / Audio-only playback or prolonged pauses on LG OLED TVs.
 */
export const OledScreensaver: React.FC<OledScreensaverProps> = ({
  visible,
  subtitle,
  onDismiss,
}) => {
  const [now, setNow] = useState(() => new Date());
  const [shift, setShift] = useState({ x: 0, y: 0 });

  useEffect(() => {
    if (!visible) return;
    const tick = window.setInterval(() => {
      setNow(new Date());
      const angle = Date.now() / 15000;
      setShift({
        x: Math.round(Math.sin(angle) * 140),
        y: Math.round(Math.cos(angle * 0.7) * 90),
      });
    }, 25000);
    return () => window.clearInterval(tick);
  }, [visible]);

  if (!visible) return null;

  const hh = String(now.getHours()).padStart(2, '0');
  const mm = String(now.getMinutes()).padStart(2, '0');

  return (
    <div
      className="oled-screensaver"
      role="dialog"
      aria-label={t('OLED Black')}
      onClick={onDismiss}
    >
      <div
        className="oled-saver-clock"
        style={{ transform: `translate3d(${shift.x}px, ${shift.y}px, 0)` }}
      >
        <div style={{ fontSize: 108, fontWeight: 700, letterSpacing: -2, fontVariantNumeric: 'tabular-nums' }}>
          {hh}:{mm}
        </div>
        {subtitle && (
          <div style={{ fontSize: 22, marginTop: 12, color: '#aaaaaa', maxWidth: 680 }}>
            {subtitle}
          </div>
        )}
      </div>
    </div>
  );
};
