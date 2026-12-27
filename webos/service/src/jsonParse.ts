/**
 * Innertube JSON extraction & multi-language locale parsing helpers.
 * Ported from Stream-Tube-Desktop `src/api/json.rs` (MIT).
 */

export function text(v: unknown): string {
  if (typeof v === 'string') return v;
  if (!v || typeof v !== 'object') return '';
  const obj = v as Record<string, unknown>;
  if (typeof obj.simpleText === 'string') return obj.simpleText;
  if (Array.isArray(obj.runs)) {
    let out = '';
    for (let i = 0; i < obj.runs.length; i++) {
      const r = obj.runs[i];
      if (r && typeof r === 'object' && typeof (r as Record<string, unknown>).text === 'string') {
        out += (r as Record<string, unknown>).text as string;
      }
    }
    return out;
  }
  if (typeof obj.content === 'string') return obj.content;
  return '';
}

export function optText(v: unknown): string | undefined {
  const s = text(v);
  return s.length > 0 ? s : undefined;
}

export function getPath(v: unknown, ptr: string): unknown {
  if (!v || typeof v !== 'object') return undefined;
  const parts = ptr.split('/').filter((p) => p.length > 0);
  let cur: unknown = v;
  for (let i = 0; i < parts.length; i++) {
    if (cur === null || cur === undefined || typeof cur !== 'object') return undefined;
    const key = parts[i].replace(/~1/g, '/').replace(/~0/g, '~');
    if (Array.isArray(cur)) {
      const idx = Number(key);
      if (!Number.isInteger(idx) || idx < 0 || idx >= cur.length) return undefined;
      cur = cur[idx];
    } else {
      cur = (cur as Record<string, unknown>)[key];
    }
  }
  return cur;
}

export function strAt(v: unknown, ptr: string): string | undefined {
  const val = getPath(v, ptr);
  return typeof val === 'string' ? val : undefined;
}

export function find(v: unknown, key: string): unknown {
  if (!v || typeof v !== 'object') return undefined;
  if (Array.isArray(v)) {
    for (let i = 0; i < v.length; i++) {
      const res = find(v[i], key);
      if (res !== undefined) return res;
    }
    return undefined;
  }
  const obj = v as Record<string, unknown>;
  if (Object.prototype.hasOwnProperty.call(obj, key)) {
    return obj[key];
  }
  const keys = Object.keys(obj);
  for (let i = 0; i < keys.length; i++) {
    const res = find(obj[keys[i]], key);
    if (res !== undefined) return res;
  }
  return undefined;
}

export function findAll(v: unknown, key: string, out: unknown[] = []): unknown[] {
  if (!v || typeof v !== 'object') return out;
  if (Array.isArray(v)) {
    for (let i = 0; i < v.length; i++) findAll(v[i], key, out);
    return out;
  }
  const obj = v as Record<string, unknown>;
  const keys = Object.keys(obj);
  for (let i = 0; i < keys.length; i++) {
    const k = keys[i];
    if (k === key) out.push(obj[k]);
    else findAll(obj[k], key, out);
  }
  return out;
}

export function oneLine(s: string): string {
  if (!s) return s;
  if (!/[\n\r\u2028\u2029]/.test(s) && s.trim().length === s.length) return s;
  return s
    .split(/[\n\r\u2028\u2029]+/)
    .map((p) => p.trim())
    .filter((p) => p.length > 0)
    .join(' ');
}

export function isMembersOnly(v: unknown): boolean {
  if (!v || typeof v !== 'object') return false;
  if (Array.isArray(v)) {
    for (let i = 0; i < v.length; i++) if (isMembersOnly(v[i])) return true;
    return false;
  }
  const obj = v as Record<string, unknown>;
  const keys = Object.keys(obj);
  for (let i = 0; i < keys.length; i++) {
    const k = keys[i];
    const c = obj[k];
    if ((k === 'style' || k === 'badgeStyle') && (c === 'BADGE_MEMBERS_ONLY' || c === 'BADGE_STYLE_TYPE_MEMBERS_ONLY')) {
      return true;
    }
    if (c && typeof c === 'object' && isMembersOnly(c)) return true;
  }
  return false;
}

export function feedbackToken(v: unknown, icons: string[]): string | undefined {
  const items: unknown[] = [];
  findAll(v, 'menuServiceItemRenderer', items);
  findAll(v, 'listItemViewModel', items);
  for (let i = 0; i < items.length; i++) {
    const item = items[i];
    const icon = find(item, 'iconType') || find(item, 'imageName');
    if (typeof icon === 'string' && icons.indexOf(icon) >= 0) {
      const ep = find(item, 'feedbackEndpoint');
      const tok = ep && typeof ep === 'object' ? (ep as Record<string, unknown>).feedbackToken : undefined;
      if (typeof tok === 'string' && tok.length > 0) return tok;
    }
  }
  return undefined;
}

export function fixUrl(u: string): string {
  return u.startsWith('//') ? `https:${u}` : u;
}

export function limitAvatar(u: string): string {
  if (u.indexOf('yt3.ggpht.com') < 0 && u.indexOf('yt3.googleusercontent.com') < 0) {
    return u;
  }
  const idx = u.lastIndexOf('=s');
  if (idx < 0) return u;
  const rest = u.slice(idx + 2);
  const m = rest.match(/^(\d+)(.*)$/);
  if (m && Number(m[1]) > 240) {
    return `${u.slice(0, idx)}=s240${m[2]}`;
  }
  return u;
}

interface ThumbEntry {
  url?: string;
  width?: number;
  height?: number;
}

function getThumbArray(v: unknown): ThumbEntry[] | undefined {
  if (!v || typeof v !== 'object') return undefined;
  const obj = v as Record<string, unknown>;
  const arr = Array.isArray(obj.thumbnails) ? obj.thumbnails : Array.isArray(obj.sources) ? obj.sources : undefined;
  return arr as ThumbEntry[] | undefined;
}

export function bestThumb(v: unknown): string | undefined {
  const arr = getThumbArray(v);
  if (!arr || arr.length === 0) return undefined;
  const eligible = arr.filter((t) => (t.width || 0) >= 600 || (t.height || 0) >= 700);
  let chosen: ThumbEntry | undefined;
  if (eligible.length > 0) {
    chosen = eligible.reduce((a, b) =>
      (a.width || 0) * Math.max(a.height || 0, 1) <= (b.width || 0) * Math.max(b.height || 0, 1) ? a : b,
    );
  } else {
    chosen = arr.reduce((a, b) => ((b.width || 0) > (a.width || 0) ? b : a));
  }
  return chosen && typeof chosen.url === 'string' ? limitAvatar(fixUrl(chosen.url)) : undefined;
}

export function compactThumb(v: unknown): string | undefined {
  const arr = getThumbArray(v);
  if (!arr) return undefined;
  let best: ThumbEntry | undefined;
  let bestDiff = Infinity;
  for (let i = 0; i < arr.length; i++) {
    const t = arr[i];
    const w = t.width || 0;
    if (w >= 320 && w <= 480 && typeof t.url === 'string') {
      const diff = Math.abs(w - 336);
      if (diff < bestDiff) {
        bestDiff = diff;
        best = t;
      }
    }
  }
  return best && best.url ? fixUrl(best.url) : undefined;
}

export function smallThumb(v: unknown): string | undefined {
  const arr = getThumbArray(v);
  if (!arr || arr.length === 0) return undefined;
  const first = arr[0];
  return first && typeof first.url === 'string' ? fixUrl(first.url) : undefined;
}

export function parseDuration(s: string): number | undefined {
  const trimmed = s.trim();
  if (!trimmed) return undefined;
  const parts = trimmed.split(':');
  if (parts.length < 2) return undefined;
  let total = 0;
  for (let i = 0; i < parts.length; i++) {
    const p = parts[i].trim();
    if (!/^\d+$/.test(p)) return undefined;
    total = total * 60 + Number(p);
  }
  return total;
}

export function formatDuration(secs: number): string {
  const sAll = Math.max(0, Math.floor(secs));
  const h = Math.floor(sAll / 3600);
  const m = Math.floor((sAll % 3600) / 60);
  const s = sAll % 60;
  const pad = (n: number) => (n < 10 ? `0${n}` : String(n));
  return h > 0 ? `${h}:${pad(m)}:${pad(s)}` : `${m}:${pad(s)}`;
}

export function nowSec(): number {
  return Math.floor(Date.now() / 1000);
}

const MIN = 60;
const HOUR = 3600;
const DAY = 86400;

const COUNT_WORDS = [
  'view', 'vue', 'aufruf', 'visualiz', 'vista', 'weergave', 'watching', 'spectat', 'zuschau',
  'subscri', 'abonn', 'visning', 'просмотр', 'перегляд', 'vizion', 'wyświetl', 'lượt xem',
  'người đang xem', 'đăng ký', 'görüntüleme', 'izleyici', 'izlen', 'bekleniyor', 'ditonton',
  'katselukertaa', 'avspillinger', 'megtekintés', 'προβολές', 'مشاهدة', 'व्यू', 'การดู',
  '視聴', '观看', '조회수',
];

const RELATIVE_UNITS: Array<[string[], number]> = [
  [['minggu'], 7 * DAY],
  [['hari', 'ngày', 'gün', 'päiv', 'nap', 'døgn', 'zi', 'ден', 'дн', 'д', 'dzie', 'ημέρ', 'يوم', 'أيام', 'दिन', 'วัน', '日', '天', '일'], DAY],
  [['jam', 'giờ', 'saat', 'tunt', 'tim', 'hod', 'ór', 'час', 'ч', 'годин', 'ώρ', 'ساع', 'घंट', 'ชั', '時間', '小时', '小時', '시간'], HOUR],
  [[
    'mo', 'mois', 'mes', 'mês', 'monat', 'maand', 'mies', 'mån', 'kuuk', 'bulan', 'tháng', 'hónap', 'lun', 'měs',
    'месяц', 'мес', 'міс', 'μήν', 'شهر', 'أشهر', 'महीन', 'माह', 'เดือน', 'か月', 'ヶ月', 'カ月', '个月', '個月', '개월',
  ], 30 * DAY],
  [['min', 'menit', 'dak', 'perc', 'phút', 'мин', 'хвил', 'λεπτ', 'دق', 'मिनट', 'นาที', '分', '분'], MIN],
  [[
    'sem', 'settiman', 'woche', 'week', 'wk', 'w', 'tydz', 'tyg', 'veck', 'uge', 'uke', 'viik', 'hafta', 'tuần',
    'hét', 'týd', 'săpt', 'недел', 'нед', 'тиж', 'εβδ', 'أسبوع', 'أسابيع', 'सप्ताह', 'हफ', 'สัปดา', '週', '周', '주',
  ], 7 * DAY],
  [['sec', 'seg', 'sek', 'seconde', 'secondo', 'detik', 'san', 'giây', 'másod', 'сек', 'δευτ', 'ثان', 'ثوان', 'सेकंड', 'วินาที', '秒', '초', 's'], 1],
  [['h', 'heure', 'stund', 'ora', 'ore', 'uur', 'godz'], HOUR],
  [[
    'y', 'an', 'añ', 'jahr', 'jaar', 'jaren', 'ann', 'rok', 'lat', 'år', 'vuo', 'év', 'yıl', 'tahun', 'năm', 'let',
    'год', 'г', 'лет', 'л', 'рік', 'рок', 'έτ', 'سن', 'वर', 'साल', 'ปี', '年', '년', 'a',
  ], 365 * DAY],
  [['d', 'jour', 'j', 'tag', 'giorn', 'dag', 'dzie'], DAY],
];

const EXACT_SINGLE_CHAR_UNITS = new Set(['s', 'a', 'г', 'д', 'л', 'ч']);

export function relativeSecs(raw: string): number | undefined {
  const lower = raw.toLowerCase();
  for (let i = 0; i < COUNT_WORDS.length; i++) {
    if (lower.indexOf(COUNT_WORDS[i]) >= 0) return undefined;
  }
  const m = lower.match(/\d+/);
  if (!m || m.index === undefined) {
    const trimmed = raw.trim();
    if (trimmed.startsWith('قبل ')) {
      const rest = trimmed.slice(4).trim();
      const map: Record<string, number> = {
        'دقيقة': MIN, 'دقيقة واحدة': MIN, 'دقيقتين': 2 * MIN,
        'ساعة': HOUR, 'ساعة واحدة': HOUR, 'ساعتين': 2 * HOUR,
        'يوم': DAY, 'يوم واحد': DAY, 'يومين': 2 * DAY,
        'أسبوع': 7 * DAY, 'أسبوع واحد': 7 * DAY, 'أسبوعين': 14 * DAY,
        'شهر': 30 * DAY, 'شهر واحد': 30 * DAY, 'شهرين': 60 * DAY,
        'سنة': 365 * DAY, 'سنة واحدة': 365 * DAY, 'سنتين': 730 * DAY,
      };
      return map[rest];
    }
    return undefined;
  }

  const n = Number(m[0]);
  if (!Number.isFinite(n)) return undefined;
  const after = lower.slice(m.index + m[0].length);
  if (after.startsWith('.') || after.startsWith(',')) return undefined;

  const attached = after.length > 0 && !/^\s/.test(after[0]);
  let word = after.trimStart();
  if (word.startsWith('de ')) word = word.slice(3);
  const unitMatch = word.match(/^[^\s\d.,;:!?()[\]{}"'/\-–—]+/);
  const u = unitMatch ? unitMatch[0] : '';
  if (!u || u === 'k') return undefined;
  if (u === 'm') {
    if (attached) return n * 60;
    if (lower.indexOf('il y a') >= 0) return n * 30 * DAY;
    return undefined;
  }
  if (u === 'ay') return n * 30 * DAY;

  for (let i = 0; i < RELATIVE_UNITS.length; i++) {
    const [prefixes, secs] = RELATIVE_UNITS[i];
    for (let j = 0; j < prefixes.length; j++) {
      const p = prefixes[j];
      const match = EXACT_SINGLE_CHAR_UNITS.has(p) ? u === p : u.startsWith(p);
      if (match) return n * secs;
    }
  }
  return undefined;
}

export function parseRelativeTime(s: string): number | undefined {
  const secs = relativeSecs(s);
  return secs !== undefined ? nowSec() - secs : undefined;
}

export function relativeFromTs(ts: number, lang = 'vi'): string {
  const d = Math.max(0, nowSec() - Math.floor(ts));
  const isVi = lang.toLowerCase().startsWith('vi');
  if (d < 60) return isVi ? 'vừa xong' : 'just now';
  if (d < 3600) {
    const n = Math.floor(d / 60);
    return isVi ? `${n} phút trước` : n === 1 ? '1 minute ago' : `${n} minutes ago`;
  }
  if (d < 86400) {
    const n = Math.floor(d / 3600);
    return isVi ? `${n} giờ trước` : n === 1 ? '1 hour ago' : `${n} hours ago`;
  }
  if (d < 7 * 86400) {
    const n = Math.floor(d / 86400);
    return isVi ? `${n} ngày trước` : n === 1 ? '1 day ago' : `${n} days ago`;
  }
  if (d < 30 * 86400) {
    const n = Math.floor(d / (7 * 86400));
    return isVi ? `${n} tuần trước` : n === 1 ? '1 week ago' : `${n} weeks ago`;
  }
  if (d < 365 * 86400) {
    const n = Math.floor(d / (30 * 86400));
    return isVi ? `${n} tháng trước` : n === 1 ? '1 month ago' : `${n} months ago`;
  }
  const n = Math.floor(d / (365 * 86400));
  return isVi ? `${n} năm trước` : n === 1 ? '1 year ago' : `${n} years ago`;
}

/**
 * Parses view/like counts including compact suffixes in English & Vietnamese
 * ("27K", "1.2M", "27,124", "1,5 Tr lượt xem", "108 N lượt xem", "2,3 T").
 */
export function parseCount(raw: string): number | undefined {
  const cleaned = raw.trim().replace(/\u00a0/g, ' ');
  const m = cleaned.match(/(\d+(?:[.,]\d+)*)\s*(triệu|tr|tỷ|nghìn|ngàn|n|k|m|b|t)?/i);
  if (!m) return undefined;
  let numStr = m[1];
  const suf = (m[2] || '').toLowerCase();

  // Distinguish thousands separators from decimal separators:
  // If suffix exists (e.g. "1,5 Tr", "1.2M") treat single comma/dot as decimal.
  if (suf) {
    numStr = numStr.replace(',', '.');
  } else {
    // Plain number: "27,124" or "27.124" -> remove grouping separators
    if (/^\d{1,3}([.,]\d{3})+$/.test(numStr)) {
      numStr = numStr.replace(/[.,]/g, '');
    } else {
      numStr = numStr.replace(/,/g, '');
    }
  }
  const num = Number(numStr);
  if (!Number.isFinite(num)) return undefined;
  let mult = 1;
  if (suf === 'k' || suf === 'n' || suf === 'nghìn' || suf === 'ngàn') mult = 1e3;
  else if (suf === 'm' || suf === 'tr' || suf === 'triệu') mult = 1e6;
  else if (suf === 'b' || suf === 't' || suf === 'tỷ') mult = 1e9;
  return Math.round(num * mult);
}

export function compactNumber(n: number): string {
  const trim = (v: number, suf: string) =>
    v >= 100 ? `${Math.round(v)}${suf}` : `${v.toFixed(1).replace(/\.0$/, '')}${suf}`;
  if (n < 1000) return String(Math.floor(n));
  if (n < 1_000_000) return trim(n / 1e3, 'K');
  if (n < 1_000_000_000) return trim(n / 1e6, 'M');
  return trim(n / 1e9, 'B');
}
