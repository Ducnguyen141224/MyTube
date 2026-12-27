import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const appRoot = path.resolve(__dirname, '..');
const sharedI18nDir = path.resolve(appRoot, '..', '..', 'shared', 'i18n');
const outDir = path.join(appRoot, 'src', 'i18n', 'generated');
const strict = process.argv.includes('--strict');

const locales = ['en', 'vi'];

fs.mkdirSync(outDir, { recursive: true });

let syncedCount = 0;
for (const locale of locales) {
  const srcFile = path.join(sharedI18nDir, `${locale}.json`);
  const dstFile = path.join(outDir, `${locale}.json`);
  if (fs.existsSync(srcFile)) {
    const raw = fs.readFileSync(srcFile, 'utf8');
    // Validate JSON before copying
    JSON.parse(raw);
    fs.writeFileSync(dstFile, raw, 'utf8');
    syncedCount += 1;
  } else if (strict && !fs.existsSync(dstFile)) {
    console.error(`[sync-i18n] Missing required file: ${srcFile}`);
    process.exit(1);
  } else if (!fs.existsSync(dstFile)) {
    // Temporary empty placeholder only before shared/i18n lands
    fs.writeFileSync(dstFile, '{}\n', 'utf8');
  }
}

console.log(`[sync-i18n] Synced ${syncedCount}/${locales.length} locale files from shared/i18n`);
