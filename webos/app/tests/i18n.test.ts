import fs from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { getAllKeys, hasKey, translate } from '../src/i18n';

function collectSourceFiles(dir: string): string[] {
  const out: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      if (entry.name === 'generated') continue;
      out.push(...collectSourceFiles(full));
    } else if (/\.(ts|tsx)$/.test(entry.name)) {
      out.push(full);
    }
  }
  return out;
}

describe('i18n', () => {
  it('loads synced shared/i18n dictionaries with parity', () => {
    const enKeys = getAllKeys('en');
    const viKeys = getAllKeys('vi');
    expect(enKeys.length).toBeGreaterThan(500);
    expect(viKeys.length).toBe(enKeys.length);
  });

  it('interpolates {0} placeholders in Vietnamese and English', () => {
    expect(translate('Skipped {0}', 'en', ['Sponsor'])).toBe('Skipped Sponsor');
    expect(translate('Skipped {0}', 'vi', ['Sponsor'])).toContain('Sponsor');
  });

  it('has zero missing dictionary keys across literal t(...) calls in src/', () => {
    const srcDir = path.resolve(__dirname, '..', 'src');
    const files = collectSourceFiles(srcDir);
    const missing: string[] = [];
    const rx = /\bt\(\s*(['"])((?:\\.|(?!\1).)*)\1/g;

    for (const file of files) {
      const text = fs.readFileSync(file, 'utf8');
      let m: RegExpExecArray | null;
      while ((m = rx.exec(text)) !== null) {
        const key = m[2].replace(/\\'/g, "'").replace(/\\"/g, '"');
        if (!hasKey(key, 'en') || !hasKey(key, 'vi')) {
          missing.push(`${path.basename(file)}: "${key}"`);
        }
      }
    }

    expect(missing).toEqual([]);
  });
});
