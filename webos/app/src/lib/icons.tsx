import React from 'react';

interface IconProps {
  size?: number;
  className?: string;
}

const base = (size = 24, className?: string): React.SVGProps<SVGSVGElement> => ({
  width: size,
  height: size,
  viewBox: '0 0 24 24',
  fill: 'none',
  stroke: 'currentColor',
  strokeWidth: 1.9,
  strokeLinecap: 'round',
  strokeLinejoin: 'round',
  className,
  'aria-hidden': true,
});

export const MyTubeMark: React.FC<IconProps> = ({ size = 28, className }) => (
  <svg width={size} height={size} viewBox="0 0 32 32" className={className} aria-hidden="true">
    <rect x="2" y="6" width="28" height="20" rx="6" fill="var(--accent, #FF0033)" />
    <path d="M13 11.5L21.5 16L13 20.5V11.5Z" fill="#FFFFFF" />
  </svg>
);

export const IconMic: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <rect x="9" y="2" width="6" height="13" rx="3" fill="currentColor" stroke="none" />
    <path d="M5 10a7 7 0 0 0 14 0M12 17v5" />
  </svg>
);

export const IconSearch: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <circle cx="11" cy="11" r="7" />
    <path d="M20 20L16.2 16.2" />
  </svg>
);

export const IconHome: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M4 10.5L12 4l8 6.5V20a1 1 0 0 1-1 1h-4.5v-6h-5v6H5a1 1 0 0 1-1-1v-9.5Z" />
  </svg>
);

export const IconSubs: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <rect x="4" y="8" width="16" height="12" rx="2" />
    <path d="M7 5h10M9 2h6" />
    <path d="M10.5 12l4.5 2-4.5 2v-4Z" fill="currentColor" stroke="none" />
  </svg>
);

export const IconShorts: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M14.5 3.5l-6 3.5a3 3 0 0 0 0 5.2l1.2.7-1.2.7a3 3 0 0 0 3 5.2l6-3.5a3 3 0 0 0 0-5.2l-1.2-.7 1.2-.7a3 3 0 0 0-3-5.2Z" />
    <path d="M10.8 10.2l3.4 2-3.4 2v-4Z" fill="currentColor" stroke="none" />
  </svg>
);

export const IconMusic: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <circle cx="12" cy="12" r="9" />
    <circle cx="12" cy="12" r="3" />
    <path d="M11 10.8l2.5 1.2-2.5 1.2v-2.4Z" fill="currentColor" stroke="none" />
  </svg>
);

export const IconHistory: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M3.5 12a8.5 8.5 0 1 0 2.5-6L3.5 8.5" />
    <path d="M3.5 4.5v4h4" />
    <path d="M12 7.5v5l3.2 1.8" />
  </svg>
);

export const IconLibrary: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <rect x="6" y="4" width="14" height="13" rx="2" />
    <path d="M3 8v10a2 2 0 0 0 2 2h11" />
    <path d="M11.5 8.5l4 2-4 2v-4Z" fill="currentColor" stroke="none" />
  </svg>
);

export const IconSettings: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <circle cx="12" cy="12" r="3.2" />
    <path d="M12 2.8v2.2M12 19v2.2M4.8 4.8l1.6 1.6M17.6 17.6l1.6 1.6M2.8 12H5M19 12h2.2M4.8 19.2l1.6-1.6M17.6 6.4l1.6-1.6" />
  </svg>
);

export const IconAccount: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <circle cx="12" cy="12" r="9" />
    <circle cx="12" cy="9.5" r="3" />
    <path d="M6.8 18.2c1.2-2.2 3.1-3.2 5.2-3.2s4 1 5.2 3.2" />
  </svg>
);

export const IconCast: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M3 16.5a4.5 4.5 0 0 1 4.5 4.5M3 12.5A8.5 8.5 0 0 1 11.5 21M3 21h.01" />
    <path d="M3 8V6a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-4" />
  </svg>
);

export const IconIncognito: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M3 11h18M5 11l2-5h10l2 5" />
    <circle cx="8.5" cy="16" r="2.5" />
    <circle cx="15.5" cy="16" r="2.5" />
    <path d="M11 16h2" />
  </svg>
);

export const IconPlay: React.FC<IconProps> = ({ size = 28, className }) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="currentColor" className={className} aria-hidden="true">
    <path d="M8 5.2v13.6L19 12 8 5.2Z" />
  </svg>
);

export const IconPause: React.FC<IconProps> = ({ size = 28, className }) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="currentColor" className={className} aria-hidden="true">
    <rect x="6" y="5" width="4.5" height="14" rx="1" />
    <rect x="13.5" y="5" width="4.5" height="14" rx="1" />
  </svg>
);

export const IconPrev: React.FC<IconProps> = ({ size = 24, className }) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="currentColor" className={className} aria-hidden="true">
    <rect x="5" y="5" width="2.5" height="14" rx="1" />
    <path d="M19 5.5v13L9 12l10-6.5Z" />
  </svg>
);

export const IconNext: React.FC<IconProps> = ({ size = 24, className }) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="currentColor" className={className} aria-hidden="true">
    <rect x="16.5" y="5" width="2.5" height="14" rx="1" />
    <path d="M5 5.5v13L15 12 5 5.5Z" />
  </svg>
);

export const IconLike: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M7 11v9H4a1 1 0 0 1-1-1v-7a1 1 0 0 1 1-1h3Zm0 0l4.2-7a2 2 0 0 1 3.3 1.5L14 10h4.5a2 2 0 0 1 1.9 2.6l-1.8 6A2 2 0 0 1 16.7 20H7" />
  </svg>
);

export const IconDislike: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M17 13V4h3a1 1 0 0 1 1 1v7a1 1 0 0 1-1 1h-3Zm0 0l-4.2 7a2 2 0 0 1-3.3-1.5L10 14H5.5a2 2 0 0 1-1.9-2.6l1.8-6A2 2 0 0 1 7.3 4H17" />
  </svg>
);

export const IconComment: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M4 5h16a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H9l-5 4V6a1 1 0 0 1 1-1Z" />
    <path d="M8 9.5h8M8 13h5" />
  </svg>
);

export const IconSave: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M6 4h12a1 1 0 0 1 1 1v15l-7-4-7 4V5a1 1 0 0 1 1-1Z" />
  </svg>
);

export const IconCaptions: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <rect x="3" y="5" width="18" height="14" rx="2" />
    <path d="M10.5 10.5a2 2 0 1 0 0 3M17 10.5a2 2 0 1 0 0 3" />
  </svg>
);

export const IconDescription: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M5 7h14M5 12h14M5 17h9" />
  </svg>
);

export const IconBell: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M6 16v-5a6 6 0 1 1 12 0v5l2 2H4l2-2ZM10 21h4" />
  </svg>
);

export const IconBackspace: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M21 6H9l-6 6 6 6h12a1 1 0 0 0 1-1V7a1 1 0 0 0-1-1ZM17 9.5l-5 5M12 9.5l5 5" />
  </svg>
);

export const IconCheck: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M5 12.5l4.5 4.5L19 7" />
  </svg>
);

export const IconArrowUp: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M12 19V5M6 11l6-6 6 6" />
  </svg>
);

export const IconArrowDown: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M12 5v14M6 13l6 6 6-6" />
  </svg>
);

export const IconClose: React.FC<IconProps> = ({ size, className }) => (
  <svg {...base(size, className)}>
    <path d="M6 6l12 12M18 6L6 18" />
  </svg>
);
