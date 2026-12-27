import React, { useEffect, useState } from 'react';

interface ChannelAvatarProps {
  src?: string;
  name?: string;
  id?: string;
  size?: number;
  className?: string;
}

const AVATAR_COLORS = [
  '#C62828',
  '#AD1457',
  '#6A1B9A',
  '#4527A0',
  '#283593',
  '#1565C0',
  '#0277BD',
  '#00695C',
  '#2E7D32',
  '#EF6C00',
  '#D84315',
  '#4E342E',
];

function pickColor(seed: string): string {
  let hash = 0;
  for (let i = 0; i < seed.length; i += 1) {
    hash = (hash * 31 + seed.charCodeAt(i)) | 0;
  }
  return AVATAR_COLORS[Math.abs(hash) % AVATAR_COLORS.length];
}

function makeInitials(name?: string): string {
  const clean = (name || '').trim().replace(/^@/, '');
  if (!clean) return 'YT';
  const parts = clean.split(/\s+/).filter(Boolean);
  if (parts.length >= 2) {
    return (parts[0][0] + parts[1][0]).toUpperCase();
  }
  return clean.slice(0, 2).toUpperCase();
}

/**
 * Deterministic channel avatar component: renders real avatar image when
 * available, and cleanly falls back to a colored initials circle (never an
 * empty or broken grey circle).
 */
export const ChannelAvatar: React.FC<ChannelAvatarProps> = React.memo(
  ({ src, name, id, size = 36, className = '' }) => {
    const [failed, setFailed] = useState(false);

    useEffect(() => {
      setFailed(false);
    }, [src]);

    const showImg = Boolean(src) && !failed;
    const bg = pickColor(id || name || 'mytube');
    const initials = makeInitials(name);

    if (showImg) {
      return (
        <img
          src={src}
          alt=""
          loading="lazy"
          decoding="async"
          width={size}
          height={size}
          className={`channel-avatar-img ${className}`}
          style={{ width: size, height: size }}
          onError={() => setFailed(true)}
        />
      );
    }

    return (
      <span
        className={`channel-avatar-fallback ${className}`}
        style={{
          width: size,
          height: size,
          backgroundColor: bg,
          fontSize: Math.max(11, Math.round(size * 0.36)),
        }}
        aria-hidden="true"
      >
        {initials}
      </span>
    );
  }
);
