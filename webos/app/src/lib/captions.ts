export interface CaptionCue {
  startSec: number;
  endSec: number;
  text: string;
}

function parseTimestamp(raw: string): number {
  const m = raw.trim().match(/(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{1,3})/);
  if (!m) return 0;
  const h = m[1] ? Number(m[1]) : 0;
  const min = Number(m[2]);
  const sec = Number(m[3]);
  const ms = Number(m[4].padEnd(3, '0'));
  return h * 3600 + min * 60 + sec + ms / 1000;
}

function stripTags(line: string): string {
  return line
    .replace(/<[^>]+>/g, '')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/\s+/g, ' ')
    .trim();
}

/**
 * Parses WebVTT and applies SmartTube-inspired rolling caption deduplication
 * so auto-generated YouTube captions do not repeat previous lines endlessly.
 * (Attribution: SmartTube MIT / ExoPlayer WebVTT Apache-2.0)
 */
export function parseAndDedupVtt(vtt: string): CaptionCue[] {
  if (!vtt) return [];
  const blocks = vtt.replace(/\r\n/g, '\n').split(/\n\n+/);
  const rawCues: CaptionCue[] = [];

  for (const block of blocks) {
    const lines = block.split('\n').map((l) => l.trim()).filter(Boolean);
    if (!lines.length || lines[0].startsWith('WEBVTT') || lines[0].startsWith('NOTE')) {
      continue;
    }
    const timeIdx = lines.findIndex((l) => l.includes('-->'));
    if (timeIdx === -1) continue;
    const [startRaw, endRaw] = lines[timeIdx].split('-->');
    const startSec = parseTimestamp(startRaw);
    const endSec = parseTimestamp(endRaw.split(' ')[0]);
    if (endSec <= startSec) continue;

    const textLines = lines
      .slice(timeIdx + 1)
      .map(stripTags)
      .filter(Boolean);
    if (!textLines.length) continue;

    rawCues.push({
      startSec,
      endSec,
      text: textLines.join('\n'),
    });
  }

  const deduped: CaptionCue[] = [];
  let prevLine = '';
  for (const cue of rawCues) {
    const lines = cue.text.split('\n');
    const filtered: string[] = [];
    for (const line of lines) {
      if (line === prevLine && lines.length > 1) continue;
      if (filtered[filtered.length - 1] === line) continue;
      filtered.push(line);
    }
    const nextText = filtered.join('\n').trim();
    if (!nextText) continue;

    const prevCue = deduped[deduped.length - 1];
    if (prevCue && prevCue.text === nextText && cue.startSec - prevCue.endSec < 0.25) {
      prevCue.endSec = Math.max(prevCue.endSec, cue.endSec);
    } else if (prevCue && cue.text.startsWith(prevCue.text) && cue.startSec - prevCue.startSec < 1.2) {
      prevCue.text = nextText;
      prevCue.endSec = Math.max(prevCue.endSec, cue.endSec);
    } else {
      deduped.push({ startSec: cue.startSec, endSec: cue.endSec, text: nextText });
    }
    prevLine = filtered[filtered.length - 1] ?? '';
  }

  return deduped;
}

export function findActiveCue(cues: readonly CaptionCue[], timeSec: number): CaptionCue | null {
  for (let i = cues.length - 1; i >= 0; i -= 1) {
    const cue = cues[i];
    if (timeSec >= cue.startSec && timeSec <= cue.endSec) {
      return cue;
    }
  }
  return null;
}
