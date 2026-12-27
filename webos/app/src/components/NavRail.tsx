import React from 'react';
import type { AccountProfile, ScreenName } from '../types';
import { Focusable } from './Focusable';
import {
  IconAccount,
  IconCast,
  IconHistory,
  IconHome,
  IconIncognito,
  IconLibrary,
  IconMusic,
  IconSearch,
  IconSettings,
  IconShorts,
  IconSubs,
  MyTubeMark,
} from '../lib/icons';
import { t } from '../i18n';

interface NavRailProps {
  expanded: boolean;
  activeScreen: ScreenName;
  account: AccountProfile;
  incognito: boolean;
  hasUpdate?: boolean;
  onSelect: (screen: ScreenName) => void;
  onExpand: () => void;
  onCollapse: () => void;
}

const MAIN_ITEMS: { screen: ScreenName; labelKey: string; icon: React.ReactNode }[] = [
  { screen: 'search', labelKey: 'Search', icon: <IconSearch size={22} /> },
  { screen: 'home', labelKey: 'Home', icon: <IconHome size={22} /> },
  { screen: 'subscriptions', labelKey: 'Subscriptions', icon: <IconSubs size={22} /> },
  { screen: 'shorts', labelKey: 'Shorts', icon: <IconShorts size={22} /> },
  { screen: 'music', labelKey: 'Music', icon: <IconMusic size={22} /> },
  { screen: 'history', labelKey: 'Watched videos', icon: <IconHistory size={22} /> },
  { screen: 'library', labelKey: 'Library', icon: <IconLibrary size={22} /> },
];

export const NavRail: React.FC<NavRailProps> = ({
  expanded,
  activeScreen,
  account,
  incognito,
  hasUpdate = false,
  onSelect,
  onExpand,
  onCollapse,
}) => {
  const initial = account.signedIn && account.name ? account.name.slice(0, 1).toUpperCase() : '';

  return (
    <>
      <div
        className={`nav-backdrop ${expanded ? 'is-visible' : ''}`}
        onClick={onCollapse}
      />
      <aside
        className={`nav-rail ${expanded ? 'is-expanded' : ''}`}
        aria-label="MyTube Navigation"
        onMouseEnter={onExpand}
        onMouseLeave={onCollapse}
      >
        <div className="rail-brand">
          <MyTubeMark size={28} />
          <span className="rail-brand-text">MyTube</span>
        </div>

        <Focusable
          focusId="rail:account"
          scope="rail"
          className={`rail-item ${activeScreen === 'account' ? 'is-active' : ''}`}
          onFocusItem={onExpand}
          onClick={() => onSelect('account')}
        >
          <span className="rail-item-icon">
            {account.signedIn && account.avatar ? (
              <img src={account.avatar} alt="" className="rail-avatar" />
            ) : initial ? (
              <span className="rail-avatar">{initial}</span>
            ) : (
              <IconAccount size={22} />
            )}
          </span>
          <span className="rail-item-label">
            {account.signedIn && account.name ? account.name : t('Account')}
          </span>
        </Focusable>

        {MAIN_ITEMS.map((item) => (
          <Focusable
            key={item.screen}
            focusId={`rail:${item.screen}`}
            scope="rail"
            className={`rail-item ${activeScreen === item.screen ? 'is-active' : ''}`}
            onFocusItem={onExpand}
            onClick={() => onSelect(item.screen)}
          >
            <span className="rail-item-icon">{item.icon}</span>
            <span className="rail-item-label">{t(item.labelKey)}</span>
          </Focusable>
        ))}

        <div className="rail-spacer" />

        {incognito && (
          <div className="rail-incognito-pill" title={t('Incognito')}>
            <IconIncognito size={18} />
            {expanded && <span>{t("You're incognito")}</span>}
          </div>
        )}

        <Focusable
          focusId="rail:lancast"
          scope="rail"
          className={`rail-item ${activeScreen === 'lancast' ? 'is-active' : ''}`}
          onFocusItem={onExpand}
          onClick={() => onSelect('lancast')}
        >
          <span className="rail-item-icon">
            <IconCast size={22} />
          </span>
          <span className="rail-item-label">{t('Cast over LAN')}</span>
        </Focusable>

        <Focusable
          focusId="rail:settings"
          scope="rail"
          className={`rail-item ${activeScreen === 'settings' ? 'is-active' : ''}`}
          onFocusItem={onExpand}
          onClick={() => onSelect('settings')}
        >
          <span className="rail-item-icon" style={{ position: 'relative' }}>
            <IconSettings size={22} />
            {hasUpdate && <span className="rail-badge-dot" aria-label={t('Update available')} />}
          </span>
          <span className="rail-item-label">{t('Settings')}</span>
        </Focusable>
      </aside>
    </>
  );
};
