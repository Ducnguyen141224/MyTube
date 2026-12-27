import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vitest/config';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
let appVersion = '1.0.1';
try {
  const raw = fs.readFileSync(path.resolve(__dirname, '..', 'packaging', 'appinfo.json'), 'utf8');
  const parsed = JSON.parse(raw) as { version?: string };
  if (typeof parsed.version === 'string' && parsed.version.trim()) appVersion = parsed.version.trim();
} catch {
  // Keep fallback
}

export default defineConfig({
  define: {
    __APP_VERSION__: JSON.stringify(appVersion),
  },
  esbuild: {
    jsx: 'automatic',
  },
  test: {
    environment: 'jsdom',
    globals: true,
    include: ['tests/**/*.test.ts', 'tests/**/*.test.tsx'],
  },
});
