#!/usr/bin/env node
/**
 * Validates parity between shared/i18n/en.json and shared/i18n/vi.json:
 * - Valid JSON objects
 * - Zero missing or extra keys
 * - Zero empty or whitespace-only values
 * - Identical positional placeholders ({0}, {1}, {title}, etc.)
 */
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const enPath = path.join(__dirname, 'en.json');
const viPath = path.join(__dirname, 'vi.json');

const en = JSON.parse(fs.readFileSync(enPath, 'utf8'));
const vi = JSON.parse(fs.readFileSync(viPath, 'utf8'));

if (typeof en !== 'object' || en === null || Array.isArray(en)) {
  throw new Error('en.json must be a flat JSON object');
}
if (typeof vi !== 'object' || vi === null || Array.isArray(vi)) {
  throw new Error('vi.json must be a flat JSON object');
}

const enKeys = Object.keys(en);
const viKeys = Object.keys(vi);
const enSet = new Set(enKeys);
const viSet = new Set(viKeys);

const missingInVi = enKeys.filter((k) => !viSet.has(k));
const extraInVi = viKeys.filter((k) => !enSet.has(k));
const emptyInEn = enKeys.filter((k) => typeof en[k] !== 'string' || en[k].trim().length === 0);
const emptyInVi = viKeys.filter((k) => typeof vi[k] !== 'string' || vi[k].trim().length === 0);

const placeholderRe = /\{[a-zA-Z0-9_]+\}/g;
const extractPlaceholders = (s) => [...new Set(s.match(placeholderRe) || [])].sort().join(',');

const placeholderMismatches = [];
for (const k of enKeys) {
  if (!viSet.has(k) || typeof en[k] !== 'string' || typeof vi[k] !== 'string') continue;
  const pEn = extractPlaceholders(en[k]);
  const pVi = extractPlaceholders(vi[k]);
  if (pEn !== pVi) {
    placeholderMismatches.push({ key: k, en: pEn, vi: pVi });
  }
}

const sameAsEnAllowlist = new Set([
  'MyTube', 'Shorts', 'Podcast', 'Podcasts', 'SponsorBlock', 'DeArrow',
  'Return YouTube Dislike', 'SponsorBlock & DeArrow', 'Proxy', 'AV1', 'VP9',
  'HEVC', 'H.264', 'HDR', 'OLED', 'Auto', 'OK', 'CC', 'Wi-Fi', 'QR',
  'LAN Cast', 'Creative Commons', 'Live', 'LIVE', 'SHORTS', 'Video', 'Videos',
  'Argentina', 'Australia', 'Bangladesh', 'Brazil', 'Canada', 'Chile', 'Colombia',
  'Hungary', 'Indonesia', 'Ireland', 'Israel', 'Kenya', 'Sri Lanka', 'Mexico',
  'Malaysia', 'Nigeria', 'Nepal', 'New Zealand', 'Peru', 'Philippines',
  'Pakistan', 'Romania', 'Singapore', 'Taiwan', 'Serif', 'Sans-serif',
  'Monospace', 'RSS', 'OPML', 'JSON', 'CSV', 'NewPipe', 'FreeTube', 'Takeout',
  'GitHub', 'YouTube', '4K', '1080p', '720p', '480p', '360p', '2x',
  'MP4 (H.264 + AAC, 1080p)', 'MP4 (H.264 + AAC, 720p)',
  'MP4 (H.264 + AAC, 480p)', 'MP4 (H.264 + AAC, 360p)',
  '{0}%', '{0} kbps', '{0} Kbps', '{0} MB', '{0} ms', 'video {0}', 'N/A',
]);

const suspiciousUntranslated = enKeys.filter((k) => {
  if (!viSet.has(k)) return false;
  if (sameAsEnAllowlist.has(k)) return false;
  return vi[k] === en[k] && /[a-zA-Z]{4,}/.test(en[k]);
});

let failed = false;
const report = (label, items) => {
  if (items.length === 0) return;
  failed = true;
  console.error(`\n[FAIL] ${label} (${items.length}):`);
  for (const item of items.slice(0, 30)) {
    console.error('  -', typeof item === 'string' ? item : JSON.stringify(item));
  }
  if (items.length > 30) console.error(`  ... and ${items.length - 30} more`);
};

report('Missing keys in vi.json', missingInVi);
report('Extra keys in vi.json', extraInVi);
report('Empty values in en.json', emptyInEn);
report('Empty values in vi.json', emptyInVi);
report('Placeholder mismatches', placeholderMismatches);

if (suspiciousUntranslated.length > 0) {
  console.warn(`\n[WARN] Keys identical to English (${suspiciousUntranslated.length}):`);
  for (const k of suspiciousUntranslated.slice(0, 40)) {
    console.warn('  -', k);
  }
}

console.log(`\nChecked ${enKeys.length} en.json keys vs ${viKeys.length} vi.json keys.`);
if (failed) {
  process.exit(1);
}
console.log('[PASS] i18n parity check passed (0 missing, 0 extra, 0 empty, 0 placeholder mismatches).');
