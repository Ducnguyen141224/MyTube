/**
 * Complete YouTube Innertube ad-filtering rules ported from Stream-Tube-Desktop (MIT).
 */
export const AD_RENDERERS: ReadonlySet<string> = new Set([
  'adSlotRenderer',
  'inFeedAdLayoutRenderer',
  'adSlotAndLayoutMetadata',
  'promotedVideoRenderer',
  'compactPromotedVideoRenderer',
  'promotedSparklesWebRenderer',
  'promotedSparklesTextSearchRenderer',
  'searchPyvRenderer',
  'bannerPromoRenderer',
  'statementBannerRenderer',
  'brandVideoShelfRenderer',
  'brandVideoSingletonRenderer',
  'videoMastheadAdV3Renderer',
  'mastheadAdV4Renderer',
  'primetimePromoRenderer',
  'playerLegacyDesktopWatchAdsRenderer',
  'adBreakServiceRenderer',
  'displayAdRenderer',
  'actionCompanionAdRenderer',
  'feedAdMetadataViewModel',
]);

export const AD_MARKERS: ReadonlySet<string> = new Set([
  'adSlotLoggingData',
  'adLayoutLoggingData',
  'adClientParams',
  'adVideoId',
  'promotedVideoRenderer',
]);

export function isAd(node: unknown): boolean {
  if (!node || typeof node !== 'object') return false;
  if (Array.isArray(node)) {
    for (let i = 0; i < node.length; i++) {
      if (isAd(node[i])) return true;
    }
    return false;
  }
  const obj = node as Record<string, unknown>;
  const keys = Object.keys(obj);
  for (let i = 0; i < keys.length; i++) {
    const k = keys[i];
    if (AD_MARKERS.has(k) || AD_RENDERERS.has(k)) return true;
    const v = obj[k];
    if ((k === 'style' || k === 'badgeStyle') && (v === 'BADGE_STYLE_TYPE_AD' || v === 'BADGE_STYLE_TYPE_AD_INFO')) {
      return true;
    }
    if (k === 'iconType' && v === 'AD_BADGE') return true;
    if (v && typeof v === 'object' && isAd(v)) return true;
  }
  return false;
}
