/**
 * Lazy-loaded SVG QR matrix builder using tiny `qrcode-generator`.
 * Produces a crisp vector SVG path without canvas/image memory overhead.
 */
export async function generateQrMatrix(value: string): Promise<{
  modules: number;
  path: string;
}> {
  const mod = await import('qrcode-generator');
  const qrFactory = mod.default ?? (mod as unknown as typeof mod.default);
  const qr = qrFactory(0, 'M');
  qr.addData(value);
  qr.make();
  const count = qr.getModuleCount();
  const parts: string[] = [];
  for (let r = 0; r < count; r += 1) {
    for (let c = 0; c < count; c += 1) {
      if (qr.isDark(r, c)) {
        parts.push(`M${c},${r}h1v1h-1z`);
      }
    }
  }
  return { modules: count, path: parts.join('') };
}
