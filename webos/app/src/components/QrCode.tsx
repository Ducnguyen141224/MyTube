import React, { useEffect, useState } from 'react';
import { generateQrMatrix } from '../lib/qr';

interface QrCodeProps {
  value: string;
  size?: number;
}

export const QrCode: React.FC<QrCodeProps> = ({ value, size = 244 }) => {
  const [matrix, setMatrix] = useState<{ modules: number; path: string } | null>(null);

  useEffect(() => {
    let alive = true;
    if (!value) {
      setMatrix(null);
      return;
    }
    generateQrMatrix(value)
      .then((m) => {
        if (alive) setMatrix(m);
      })
      .catch(() => {
        if (alive) setMatrix(null);
      });
    return () => {
      alive = false;
    };
  }, [value]);

  if (!matrix) {
    return (
      <div
        className="qr-box"
        style={{ width: size + 36, height: size + 36, color: '#111' }}
      >
        QR…
      </div>
    );
  }

  return (
    <div className="qr-box" style={{ width: size + 36, height: size + 36 }}>
      <svg
        width={size}
        height={size}
        viewBox={`0 0 ${matrix.modules} ${matrix.modules}`}
        shapeRendering="crispEdges"
        role="img"
        aria-label={value}
      >
        <rect width={matrix.modules} height={matrix.modules} fill="#FFFFFF" />
        <path d={matrix.path} fill="#000000" />
      </svg>
    </div>
  );
};
