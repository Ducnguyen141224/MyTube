import http from 'http';
import https from 'https';
import net from 'net';
import tls from 'tls';
import zlib from 'zlib';
import { URL } from 'url';

export const BROWSER_UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36';

export type IpFamilyMode = 0 | 4 | 6;

const DEFAULT_TIMEOUT_MS = 25000;
const MAX_REDIRECTS = 5;

let switchedFamily = false;
let configGetter: () => { ipv4Only: boolean; proxy: string } = () => ({ ipv4Only: false, proxy: '' });

export function configureHttp(getter: () => { ipv4Only: boolean; proxy: string }): void {
  configGetter = getter;
}

export function currentFamily(): IpFamilyMode {
  const { ipv4Only } = configGetter();
  if (!ipv4Only && !switchedFamily) return 0;
  if (ipv4Only && switchedFamily) return 6;
  return 4;
}

/**
 * YouTube's bot check is per address family (IPv4 vs IPv6). Toggles the active
 * family for the rest of the session unless an explicit proxy routes traffic.
 */
export function switchFamily(): boolean {
  if (configGetter().proxy.trim()) return false;
  switchedFamily = !switchedFamily;
  return true;
}

export function resetFamilySwitch(): void {
  switchedFamily = false;
}

/**
 * googlevideo URLs encode the IP they were signed for (`ip=` or `/ip/<addr>/`).
 */
export function familyOfUrl(rawUrl: string): IpFamilyMode | undefined {
  let ip: string | undefined;
  const qMatch = rawUrl.match(/[?&]ip=([^&#]+)/);
  if (qMatch) ip = qMatch[1];
  else {
    const pMatch = rawUrl.match(/\/ip\/([^/?&#]+)/);
    if (pMatch) ip = pMatch[1];
  }
  if (!ip) return undefined;
  if (ip.indexOf(':') >= 0 || ip.toLowerCase().indexOf('%3a') >= 0) return 6;
  if (/^[0-9.]+$/.test(ip)) return 4;
  return undefined;
}

export function urlencode(s: string): string {
  return encodeURIComponent(s).replace(/[!'()*]/g, (c) => '%' + c.charCodeAt(0).toString(16).toUpperCase());
}

export function urldecode(s: string): string {
  try {
    return decodeURIComponent(s.replace(/\+/g, ' '));
  } catch {
    return s;
  }
}

export interface RequestOptions {
  method?: string;
  headers?: Record<string, string>;
  body?: string | Buffer;
  timeoutMs?: number;
  maxRedirects?: number;
  family?: IpFamilyMode;
  maxBytes?: number;
  proxyOverride?: string;
}

export interface RawResponse {
  status: number;
  headers: http.IncomingHttpHeaders;
  body: Buffer;
}

const keepAliveHttpAgent = new http.Agent({ keepAlive: true, maxSockets: 8, maxFreeSockets: 4 });
const keepAliveHttpsAgent = new https.Agent({ keepAlive: true, maxSockets: 8, maxFreeSockets: 4 });

function openTunneledSocket(
  proxyUrl: URL,
  targetHost: string,
  targetPort: number,
  timeoutMs: number,
): Promise<net.Socket> {
  return new Promise((resolve, reject) => {
    const proxyPort = Number(proxyUrl.port) || (proxyUrl.protocol === 'https:' ? 443 : 80);
    const headers: Record<string, string> = {
      Host: `${targetHost}:${targetPort}`,
    };
    if (proxyUrl.username || proxyUrl.password) {
      const creds = `${decodeURIComponent(proxyUrl.username)}:${decodeURIComponent(proxyUrl.password)}`;
      headers['Proxy-Authorization'] = `Basic ${Buffer.from(creds).toString('base64')}`;
    }
    const mod = proxyUrl.protocol === 'https:' ? https : http;
    const req = mod.request({
      host: proxyUrl.hostname,
      port: proxyPort,
      method: 'CONNECT',
      path: `${targetHost}:${targetPort}`,
      headers,
      timeout: timeoutMs,
    });
    req.on('connect', (res, socket) => {
      if (res.statusCode !== 200) {
        socket.destroy();
        reject(new Error(`Proxy CONNECT failed with HTTP ${res.statusCode}`));
        return;
      }
      resolve(socket);
    });
    req.on('timeout', () => {
      req.destroy(new Error('Proxy CONNECT timeout'));
    });
    req.on('error', reject);
    req.end();
  });
}

function buildRequestOptions(
  target: URL,
  opts: RequestOptions,
  family: IpFamilyMode,
  proxyStr: string,
): Promise<{ mod: typeof http | typeof https; reqOpts: https.RequestOptions }> {
  const isHttps = target.protocol === 'https:';
  const targetPort = Number(target.port) || (isHttps ? 443 : 80);
  const headers: Record<string, string> = {
    'User-Agent': BROWSER_UA,
    'Accept-Encoding': 'gzip, deflate',
    ...(opts.headers || {}),
  };

  if (proxyStr) {
    let proxyUrl: URL | null = null;
    try {
      proxyUrl = new URL(proxyStr);
    } catch {
      proxyUrl = null;
    }
    if (proxyUrl && (proxyUrl.protocol === 'http:' || proxyUrl.protocol === 'https:')) {
      if (isHttps) {
        return openTunneledSocket(proxyUrl, target.hostname, targetPort, opts.timeoutMs || DEFAULT_TIMEOUT_MS).then(
          (tunnel) => {
            const tlsSocket = tls.connect({ socket: tunnel, servername: target.hostname });
            return {
              mod: https,
              reqOpts: {
                protocol: 'https:',
                hostname: target.hostname,
                port: targetPort,
                path: target.pathname + target.search,
                method: opts.method || 'GET',
                headers,
                timeout: opts.timeoutMs || DEFAULT_TIMEOUT_MS,
                createConnection: () => tlsSocket,
              },
            };
          },
        );
      }
      // Plain HTTP forwarding proxy
      const pHeaders: Record<string, string> = { ...headers, Host: target.host };
      if (proxyUrl.username || proxyUrl.password) {
        const creds = `${decodeURIComponent(proxyUrl.username)}:${decodeURIComponent(proxyUrl.password)}`;
        pHeaders['Proxy-Authorization'] = `Basic ${Buffer.from(creds).toString('base64')}`;
      }
      return Promise.resolve({
        mod: proxyUrl.protocol === 'https:' ? https : http,
        reqOpts: {
          hostname: proxyUrl.hostname,
          port: Number(proxyUrl.port) || (proxyUrl.protocol === 'https:' ? 443 : 80),
          path: target.toString(),
          method: opts.method || 'GET',
          headers: pHeaders,
          timeout: opts.timeoutMs || DEFAULT_TIMEOUT_MS,
        },
      });
    }
  }

  const reqOpts: https.RequestOptions = {
    protocol: target.protocol,
    hostname: target.hostname,
    port: targetPort,
    path: target.pathname + target.search,
    method: opts.method || 'GET',
    headers,
    timeout: opts.timeoutMs || DEFAULT_TIMEOUT_MS,
    agent: isHttps ? keepAliveHttpsAgent : keepAliveHttpAgent,
  };
  if (family === 4 || family === 6) {
    reqOpts.family = family;
  }
  return Promise.resolve({ mod: isHttps ? https : http, reqOpts });
}

function decompress(buf: Buffer, encoding?: string): Buffer {
  if (!encoding) return buf;
  const enc = encoding.toLowerCase().trim();
  try {
    if (enc === 'gzip' || enc === 'x-gzip') return zlib.gunzipSync(buf);
    if (enc === 'deflate') return zlib.inflateSync(buf);
  } catch {
    return buf;
  }
  return buf;
}

/**
 * Low-level streaming request (caller reads/pipes `res` directly — zero full-file buffering).
 */
export async function streamRequest(
  rawUrl: string,
  opts: RequestOptions = {},
): Promise<{ res: http.IncomingMessage; req: http.ClientRequest; finalUrl: string }> {
  const maxRedirects = opts.maxRedirects !== undefined ? opts.maxRedirects : MAX_REDIRECTS;
  const family = opts.family !== undefined ? opts.family : currentFamily();
  const proxyStr = opts.proxyOverride !== undefined ? opts.proxyOverride : configGetter().proxy.trim();

  let currentUrl = rawUrl;
  for (let hop = 0; hop <= maxRedirects; hop++) {
    const target = new URL(currentUrl);
    if (target.protocol !== 'http:' && target.protocol !== 'https:') {
      throw new Error(`Unsupported protocol: ${target.protocol}`);
    }
    const { mod, reqOpts } = await buildRequestOptions(target, opts, family, proxyStr);
    const result = await new Promise<{ res: http.IncomingMessage; req: http.ClientRequest }>((resolve, reject) => {
      const req = mod.request(reqOpts, (res) => resolve({ res, req }));
      req.on('timeout', () => req.destroy(new Error(`Request timeout for ${currentUrl}`)));
      req.on('error', reject);
      if (opts.body !== undefined) {
        req.write(opts.body);
      }
      req.end();
    });

    const code = result.res.statusCode || 0;
    const loc = result.res.headers.location;
    if (loc && (code === 301 || code === 302 || code === 303 || code === 307 || code === 308) && hop < maxRedirects) {
      result.res.resume();
      currentUrl = new URL(loc, target).toString();
      if (code === 303) {
        opts = { ...opts, method: 'GET', body: undefined };
      }
      continue;
    }
    return { res: result.res, req: result.req, finalUrl: currentUrl };
  }
  throw new Error(`Too many redirects for ${rawUrl}`);
}

export async function request(rawUrl: string, opts: RequestOptions = {}): Promise<RawResponse> {
  const maxBytes = opts.maxBytes !== undefined ? opts.maxBytes : 16 * 1024 * 1024;
  const method = (opts.method || 'GET').toUpperCase();
  const attempts = method === 'GET' || method === 'HEAD' ? 2 : 1;
  let lastErr: unknown;
  for (let i = 0; i < attempts; i++) {
    try {
      const { res } = await streamRequest(rawUrl, opts);
      return await new Promise<RawResponse>((resolve, reject) => {
        const chunks: Buffer[] = [];
        let total = 0;
        res.on('data', (chunk: Buffer) => {
          total += chunk.length;
          if (total > maxBytes) {
            res.destroy(new Error(`Response exceeded ${maxBytes} bytes limit`));
            return;
          }
          chunks.push(chunk);
        });
        res.on('end', () => {
          const raw = Buffer.concat(chunks, total);
          const body = decompress(raw, res.headers['content-encoding']);
          resolve({ status: res.statusCode || 0, headers: res.headers, body });
        });
        res.on('error', reject);
      });
    } catch (err) {
      lastErr = err;
      const code = err && typeof err === 'object' ? String((err as { code?: unknown }).code || '') : '';
      const msg = err instanceof Error ? err.message : '';
      const retryable =
        code === 'ECONNRESET' || code === 'EPIPE' || msg.indexOf('socket hang up') >= 0 || msg.indexOf('ECONNRESET') >= 0;
      if (!retryable || i + 1 >= attempts) throw err;
    }
  }
  throw lastErr;
}

export async function getBytes(rawUrl: string, headers?: Record<string, string>, opts?: RequestOptions): Promise<Buffer> {
  const r = await request(rawUrl, { ...opts, method: 'GET', headers });
  if (r.status >= 400) throw new Error(`HTTP ${r.status} for ${rawUrl}`);
  return r.body;
}

export async function getText(rawUrl: string, headers?: Record<string, string>, opts?: RequestOptions): Promise<string> {
  return (await getBytes(rawUrl, headers, opts)).toString('utf8');
}

export async function getJson<T = unknown>(rawUrl: string, headers?: Record<string, string>): Promise<T> {
  const text = await getText(rawUrl, { Accept: 'application/json', ...(headers || {}) });
  return JSON.parse(text) as T;
}

export async function getJsonStatus<T = unknown>(
  rawUrl: string,
  headers?: Record<string, string>,
): Promise<{ status: number; data: T | null }> {
  const r = await request(rawUrl, {
    method: 'GET',
    headers: { Accept: 'application/json', ...(headers || {}) },
  });
  let data: T | null = null;
  try {
    data = JSON.parse(r.body.toString('utf8')) as T;
  } catch {
    data = null;
  }
  return { status: r.status, data };
}

export async function postJson<T = unknown>(
  rawUrl: string,
  body: unknown,
  headers?: Record<string, string>,
  opts?: RequestOptions,
): Promise<T> {
  const payload = body === null || body === undefined ? '' : JSON.stringify(body);
  const hdrs: Record<string, string> = {
    'Content-Type': 'application/json',
    'Content-Length': String(Buffer.byteLength(payload)),
    ...(headers || {}),
  };
  const r = await request(rawUrl, { ...opts, method: 'POST', headers: hdrs, body: payload });
  if (r.status >= 400) {
    throw new Error(`HTTP ${r.status}: ${r.body.toString('utf8').slice(0, 300)}`);
  }
  return JSON.parse(r.body.toString('utf8')) as T;
}

export async function postJsonStatus<T = unknown>(
  rawUrl: string,
  body: unknown,
  headers?: Record<string, string>,
  opts?: RequestOptions,
): Promise<{ status: number; data: T | null }> {
  const payload = body === null || body === undefined ? '' : JSON.stringify(body);
  const hdrs: Record<string, string> = {
    'Content-Type': 'application/json',
    'Content-Length': String(Buffer.byteLength(payload)),
    ...(headers || {}),
  };
  const r = await request(rawUrl, { ...opts, method: 'POST', headers: hdrs, body: payload });
  let data: T | null = null;
  try {
    data = JSON.parse(r.body.toString('utf8')) as T;
  } catch {
    data = null;
  }
  return { status: r.status, data };
}

/**
 * Playback tracking pings carry user account credentials: never follow redirects
 * and keep timeout tightly bounded to 2 seconds.
 */
export async function trackingStatus(rawUrl: string, headers: Record<string, string>): Promise<number> {
  const r = await request(rawUrl, {
    method: 'GET',
    headers,
    maxRedirects: 0,
    timeoutMs: 2000,
    maxBytes: 64 * 1024,
  });
  return r.status;
}
