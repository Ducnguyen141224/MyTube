/**
 * Local LAN Cast HTTP receiver — users scan a QR code on their phone and send
 * a YouTube video URL to play on LG webOS TV.
 * Ported from Stream-Tube-Desktop `src/lan_cast.rs` (MIT).
 */
import crypto from 'crypto';
import http from 'http';
import os from 'os';
import { URL } from 'url';
import { urldecode } from './http';
import { constantTimeEqual } from './proxy';
import { CastVideoEvent } from './types';

const MAX_BODY_BYTES = 4096;
const ALLOWED_HOSTS = new Set(['youtu.be', 'youtube.com', 'www.youtube.com', 'm.youtube.com']);

const CAST_FORM_HTML =
  '<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">' +
  '<title>MyTube Cast</title>' +
  '<style>body{background:#0f0f0f;color:#f1f1f1;font-family:system-ui,sans-serif;display:flex;min-height:92vh;align-items:center;justify-content:center;margin:0}' +
  'main{width:min(420px,90vw);padding:24px;background:#212121;border-radius:16px}h1{margin:0 0 16px;font-size:22px;color:#ff0033}' +
  'input{width:100%;box-sizing:border-box;padding:12px;border-radius:10px;border:1px solid #444;background:#0f0f0f;color:#fff;font-size:16px;margin:8px 0 12px}' +
  'button{width:100%;padding:12px;border:0;border-radius:10px;background:#ff0033;color:#fff;font-size:16px;font-weight:600;cursor:pointer}</style>' +
  '<main><h1>MyTube</h1><form method="post">' +
  '<label>YouTube link<input name="url" type="url" placeholder="https://youtu.be/..." required></label>' +
  '<button type="submit">Play on TV</button></form></main>';

function isPrivateOrLinkLocalIpv4(addr: string): boolean {
  const parts = addr.split('.').map(Number);
  if (parts.length !== 4 || parts.some((n) => !Number.isInteger(n) || n < 0 || n > 255)) return false;
  if (parts[0] === 10) return true;
  if (parts[0] === 172 && parts[1] >= 16 && parts[1] <= 31) return true;
  if (parts[0] === 192 && parts[1] === 168) return true;
  if (parts[0] === 169 && parts[1] === 254) return true;
  return false;
}

export function listLanAddresses(): string[] {
  const nets = os.networkInterfaces();
  const out: string[] = [];
  const keys = Object.keys(nets);
  for (let i = 0; i < keys.length; i++) {
    const list = nets[keys[i]];
    if (!list) continue;
    for (let j = 0; j < list.length; j++) {
      const info = list[j];
      if (!info || info.internal) continue;
      if (info.family === 'IPv4' && isPrivateOrLinkLocalIpv4(info.address)) {
        if (out.indexOf(info.address) < 0) out.push(info.address);
      }
    }
  }
  out.sort();
  return out;
}

function isVideoId(id: string): boolean {
  return /^[A-Za-z0-9_-]{11}$/.test(id);
}

function isBrowseId(id: string): boolean {
  return /^[A-Za-z0-9_-]{2,64}$/.test(id);
}

/**
 * Parses YouTube `t=` / `start=` parameters such as `"90"`, `"90s"`, `"1m30s"`, `"1h2m3s"`.
 */
export function parseStartSeconds(raw: string | null | undefined): number | undefined {
  if (!raw) return undefined;
  const s = raw.trim().toLowerCase();
  if (!s) return undefined;
  if (/^\d+$/.test(s)) {
    const n = Number(s);
    return Number.isSafeInteger(n) && n >= 0 ? n : undefined;
  }
  const m = s.match(/^(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s)?$/);
  if (!m || (!m[1] && !m[2] && !m[3])) return undefined;
  const total = (Number(m[1] || 0) * 3600) + (Number(m[2] || 0) * 60) + Number(m[3] || 0);
  return Number.isSafeInteger(total) && total >= 0 ? total : undefined;
}

/**
 * Strictly validates a cast URL: only http/https schemes, exact YouTube hosts,
 * no `@` userinfo tricks, and must resolve to a concrete video ID.
 */
export function parseCastVideoUrl(rawInput: string): { videoId: string; startSec?: number; playlistId?: string } | null {
  const input = rawInput.trim();
  if (!input || input.length > 1024) return null;
  const schemeEnd = input.indexOf('://');
  if (schemeEnd > 0) {
    const afterScheme = input.slice(schemeEnd + 3);
    const authorityEnd = afterScheme.search(/[/?#]/);
    const authority = authorityEnd >= 0 ? afterScheme.slice(0, authorityEnd) : afterScheme;
    if (authority.indexOf('@') >= 0) return null;
  }
  let parsed: URL;
  try {
    parsed = new URL(input);
  } catch {
    return null;
  }
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return null;
  if (parsed.username || parsed.password) return null;
  const host = parsed.hostname.toLowerCase();
  if (!ALLOWED_HOSTS.has(host)) return null;

  let videoId: string | undefined;
  if (host === 'youtu.be') {
    const seg = parsed.pathname.slice(1).split('/')[0];
    if (isVideoId(seg)) videoId = seg;
  } else if (
    parsed.pathname.startsWith('/shorts/') ||
    parsed.pathname.startsWith('/live/') ||
    parsed.pathname.startsWith('/embed/')
  ) {
    const seg = parsed.pathname.split('/')[2] || '';
    if (isVideoId(seg)) videoId = seg;
  } else if (parsed.pathname === '/watch') {
    const v = parsed.searchParams.get('v') || '';
    if (isVideoId(v)) videoId = v;
  }

  if (!videoId) return null;
  const startSec = parseStartSeconds(parsed.searchParams.get('t') || parsed.searchParams.get('start'));
  const listRaw = parsed.searchParams.get('list');
  const playlistId = listRaw && isBrowseId(listRaw) ? listRaw : undefined;
  return { videoId, startSec, playlistId };
}

function sendSecureHtml(res: http.ServerResponse, status: number, body: string): void {
  const buf = Buffer.from(body, 'utf8');
  res.writeHead(status, {
    'Content-Type': 'text/html; charset=utf-8',
    'Content-Length': String(buf.length),
    'Cache-Control': 'no-store',
    'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'",
    'Referrer-Policy': 'no-referrer',
    'X-Content-Type-Options': 'nosniff',
  });
  res.end(buf);
}

export class LanCastServer {
  private server: http.Server | null = null;
  private url: string | null = null;
  private token = '';
  private lastVideo: CastVideoEvent | null = null;
  private listeners: Array<(event: CastVideoEvent) => void> = [];

  onVideo(listener: (event: CastVideoEvent) => void): () => void {
    this.listeners.push(listener);
    return () => {
      this.listeners = this.listeners.filter((l) => l !== listener);
    };
  }

  status(): { active: boolean; url?: string; addresses: string[]; lastVideo?: CastVideoEvent } {
    return {
      active: this.server !== null,
      ...(this.url ? { url: this.url } : {}),
      addresses: listLanAddresses(),
      ...(this.lastVideo ? { lastVideo: this.lastVideo } : {}),
    };
  }

  async start(preferredAddress?: string): Promise<{ active: boolean; url: string; addresses: string[] }> {
    if (this.server && this.url) {
      return { active: true, url: this.url, addresses: listLanAddresses() };
    }
    const addresses = listLanAddresses();
    const bindAddr = preferredAddress || addresses[0] || '127.0.0.1';
    if (bindAddr !== '127.0.0.1' && !isPrivateOrLinkLocalIpv4(bindAddr)) {
      throw new Error('LAN Cast only binds to private LAN addresses');
    }
    this.token = crypto.randomBytes(24).toString('hex');
    const server = http.createServer((req, res) => {
      this.handleRequest(req, res);
    });
    server.headersTimeout = 5000;
    server.requestTimeout = 5000;

    await new Promise<void>((resolve, reject) => {
      server.on('error', reject);
      server.listen(0, bindAddr, () => resolve());
    });
    const addr = server.address();
    const port = addr && typeof addr === 'object' ? addr.port : 0;
    this.server = server;
    this.url = `http://${bindAddr}:${port}/${this.token}`;
    return { active: true, url: this.url, addresses };
  }

  async stop(): Promise<void> {
    if (!this.server) return;
    const srv = this.server;
    this.server = null;
    this.url = null;
    this.token = '';
    await new Promise<void>((resolve) => srv.close(() => resolve()));
  }

  private handleRequest(req: http.IncomingMessage, res: http.ServerResponse): void {
    const pathname = (req.url || '').split('?')[0];
    const expected = `/${this.token}`;
    if (!this.token || !constantTimeEqual(pathname, expected)) {
      sendSecureHtml(res, 404, 'Not found');
      return;
    }
    if (req.method === 'GET') {
      sendSecureHtml(res, 200, CAST_FORM_HTML);
      return;
    }
    if (req.method !== 'POST') {
      sendSecureHtml(res, 405, 'Method not allowed');
      return;
    }
    if (req.headers['transfer-encoding']) {
      sendSecureHtml(res, 400, 'Unsupported request');
      return;
    }

    let size = 0;
    const chunks: Buffer[] = [];
    let rejected = false;
    req.on('data', (chunk: Buffer) => {
      size += chunk.length;
      if (size > MAX_BODY_BYTES) {
        rejected = true;
        sendSecureHtml(res, 400, 'Request body too large');
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      if (rejected) return;
      const body = Buffer.concat(chunks).toString('utf8');
      const match = body.match(/(?:^|&)url=([^&]+)/);
      if (!match) {
        sendSecureHtml(res, 400, 'Enter a YouTube video link.');
        return;
      }
      const parsed = parseCastVideoUrl(urldecode(match[1]));
      if (!parsed) {
        sendSecureHtml(res, 400, 'Enter a valid YouTube video link.');
        return;
      }
      const event: CastVideoEvent = {
        ...parsed,
        receivedAt: Math.floor(Date.now() / 1000),
      };
      this.lastVideo = event;
      for (let i = 0; i < this.listeners.length; i++) {
        try {
          this.listeners[i](event);
        } catch {
          // ignore listener error
        }
      }
      sendSecureHtml(res, 200, `${CAST_FORM_HTML}<p style="text-align:center;color:#2ba640">Link sent to MyTube TV.</p>`);
    });
  }
}

export const lanCast = new LanCastServer();
