#!/usr/bin/env node
// Pure-Node PNG generator for MyTube LG webOS assets (zero external dependencies).
// Generates crisp YouTube-TV-style #FF0033 rounded-rect play badge on #0F0F0F.
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const outDir = path.join(__dirname, 'assets');
fs.mkdirSync(outDir, { recursive: true });

const CRC_TABLE = (() => {
  const t = new Uint32Array(256);
  for (let i = 0; i < 256; i++) {
    let c = i;
    for (let k = 0; k < 8; k++) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
    t[i] = c >>> 0;
  }
  return t;
})();

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) c = CRC_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

function pngChunk(type, data) {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(data.length, 0);
  const typeBuf = Buffer.from(type, 'ascii');
  const crcBuf = Buffer.alloc(4);
  crcBuf.writeUInt32BE(crc32(Buffer.concat([typeBuf, data])), 0);
  return Buffer.concat([len, typeBuf, data, crcBuf]);
}

function encodePng(width, height, rgba) {
  const raw = Buffer.alloc(height * (1 + width * 4));
  for (let y = 0; y < height; y++) {
    const rowStart = y * (1 + width * 4);
    raw[rowStart] = 0; // filter: None
    rgba.copy(raw, rowStart + 1, y * width * 4, (y + 1) * width * 4);
  }
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8; // bit depth
  ihdr[9] = 6; // RGBA
  ihdr[10] = 0;
  ihdr[11] = 0;
  ihdr[12] = 0;
  const sig = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
  const idat = zlib.deflateSync(raw, { level: 9 });
  return Buffer.concat([sig, pngChunk('IHDR', ihdr), pngChunk('IDAT', idat), pngChunk('IEND', Buffer.alloc(0))]);
}

// Signed distance to a rounded rectangle centered at (0,0) with half-sizes (bx, by) and corner radius r
function sdRoundRect(px, py, bx, by, r) {
  const qx = Math.abs(px) - bx + r;
  const qy = Math.abs(py) - by + r;
  const ox = Math.max(qx, 0);
  const oy = Math.max(qy, 0);
  return Math.hypot(ox, oy) + Math.min(Math.max(qx, qy), 0) - r;
}

// Signed distance to a right-pointing play triangle centered visually around (0,0)
function pointInTriangle(px, py, ax, ay, bx, by, cx, cy) {
  const s1 = (px - bx) * (ay - by) - (ax - bx) * (py - by);
  const s2 = (px - cx) * (by - cy) - (bx - cx) * (py - cy);
  const s3 = (px - ax) * (cy - ay) - (cx - ax) * (py - ay);
  const hasNeg = (s1 < 0) || (s2 < 0) || (s3 < 0);
  const hasPos = (s1 > 0) || (s2 > 0) || (s3 > 0);
  return !(hasNeg && hasPos);
}

function clamp01(v) { return v < 0 ? 0 : v > 1 ? 1 : v; }

function blend(dst, idx, r, g, b, a) {
  const sa = clamp01(a);
  if (sa <= 0) return;
  const da = 1 - sa;
  dst[idx] = Math.round(r * sa + dst[idx] * da);
  dst[idx + 1] = Math.round(g * sa + dst[idx + 1] * da);
  dst[idx + 2] = Math.round(b * sa + dst[idx + 2] * da);
  dst[idx + 3] = 255;
}

function renderAsset(width, height, { logoScale = 0.56, bgGlow = false, fullBgOnly = false } = {}) {
  const buf = Buffer.alloc(width * height * 4);
  const cx = width / 2;
  const cy = height / 2;
  const maxR = Math.hypot(cx, cy);

  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const idx = (y * width + x) * 4;
      // Base #0F0F0F (15, 15, 15) with subtle radial glow on splash/bg
      let r = 15, g = 15, b = 15;
      if (bgGlow) {
        const d = Math.hypot(x - cx, y - cy) / maxR;
        const glow = Math.pow(clamp01(1 - d * 1.35), 2.4);
        const vignette = clamp01(1 - d * 0.45);
        r = Math.round((15 + 34 * glow) * (0.65 + 0.35 * vignette));
        g = Math.round((15 + 4 * glow) * (0.65 + 0.35 * vignette));
        b = Math.round((15 + 8 * glow) * (0.65 + 0.35 * vignette));
      }
      buf[idx] = r;
      buf[idx + 1] = g;
      buf[idx + 2] = b;
      buf[idx + 3] = 255;
    }
  }

  if (fullBgOnly) return encodePng(width, height, buf);

  // Draw crisp anti-aliased #FF0033 rounded-rect pill + white play triangle using 4x4 supersampling inside logo bbox
  const base = Math.min(width, height) * logoScale;
  const pillW = base * 0.62;
  const pillH = base * 0.43;
  const pillR = base * 0.14;
  // Slightly right-shifted triangle for optical centering
  const tx = pillW * 0.34;
  const ty = pillH * 0.40;
  const ax = -tx * 0.72, ay = -ty;
  const bx = -tx * 0.72, by = ty;
  const pxC = tx * 1.05, pyC = 0;

  const minX = Math.max(0, Math.floor(cx - pillW - 4));
  const maxX = Math.min(width - 1, Math.ceil(cx + pillW + 4));
  const minY = Math.max(0, Math.floor(cy - pillH - 4));
  const maxY = Math.min(height - 1, Math.ceil(cy + pillH + 4));

  const samples = 4;
  const inv = 1 / (samples * samples);
  for (let y = minY; y <= maxY; y++) {
    for (let x = minX; x <= maxX; x++) {
      let pillCov = 0;
      let triCov = 0;
      for (let sy = 0; sy < samples; sy++) {
        for (let sx = 0; sx < samples; sx++) {
          const lx = (x + (sx + 0.5) / samples) - cx;
          const ly = (y + (sy + 0.5) / samples) - cy;
          if (sdRoundRect(lx, ly, pillW, pillH, pillR) <= 0) {
            pillCov += inv;
            if (pointInTriangle(lx, ly, ax, ay, bx, by, pxC, pyC)) {
              triCov += inv;
            }
          }
        }
      }
      const idx = (y * width + x) * 4;
      if (pillCov > 0) blend(buf, idx, 255, 0, 51, pillCov);
      if (triCov > 0) blend(buf, idx, 255, 255, 255, triCov);
    }
  }

  return encodePng(width, height, buf);
}

const files = [
  ['icon.png', 80, 80, { logoScale: 0.72, bgGlow: false }],
  ['largeIcon.png', 130, 130, { logoScale: 0.70, bgGlow: true }],
  ['bgImage.png', 1920, 1080, { bgGlow: true, fullBgOnly: true }],
  ['splashBackground.png', 1920, 1080, { logoScale: 0.24, bgGlow: true }],
];

for (const [name, w, h, opts] of files) {
  const png = renderAsset(w, h, opts);
  const out = path.join(outDir, name);
  fs.writeFileSync(out, png);
  console.log(`generated ${name} (${w}x${h}) -> ${(png.length / 1024).toFixed(1)} KB`);
}
