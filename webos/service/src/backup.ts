/**
 * Import/Export of subscriptions, watch history, playlists, and settings.
 * Supports: MyTube / StreamTube / FerroTube JSON backup, YouTube Takeout (CSV & watch-history.json),
 * NewPipe subscriptions JSON, OPML, and FreeTube NDJSON (.db, including channelsHidden).
 * Ported from Stream-Tube-Desktop `src/import.rs` (MIT).
 */
import { formatDuration } from './jsonParse';
import { Store } from './store';
import { BackupPayload, ImportReport, VideoItem } from './types';

function isChannelId(id: string): boolean {
  return id.length === 24 && id.startsWith('UC') && /^[A-Za-z0-9_-]{22}$/.test(id.slice(2));
}

function channelIdFromUrl(u: string): string | undefined {
  const idx = u.indexOf('/channel/');
  if (idx < 0) return undefined;
  const m = u.slice(idx + 9).match(/^([A-Za-z0-9_-]{24})/);
  return m ? m[1] : undefined;
}

function splitCsv(line: string): string[] {
  const out: string[] = [];
  let cur = '';
  let inQuotes = false;
  for (let i = 0; i < line.length; i++) {
    const ch = line[i];
    if (ch === '"' && inQuotes && line[i + 1] === '"') {
      cur += '"';
      i++;
    } else if (ch === '"') {
      inQuotes = !inQuotes;
    } else if (ch === ',' && !inQuotes) {
      out.push(cur.trim());
      cur = '';
    } else {
      cur += ch;
    }
  }
  out.push(cur.trim());
  return out;
}

function existingOrCreatePlaylist(targetStore: Store, name: string): string {
  const existing = targetStore.getPlaylists().find((p) => p.name === name);
  return existing ? existing.id : targetStore.createPlaylist(name).id;
}

function freetubeVideo(v: Record<string, unknown>): VideoItem | null {
  const id = typeof v.videoId === 'string' ? v.videoId : '';
  if (!id) return null;
  const lenNum = Number(v.lengthSeconds);
  const durationSecs = Number.isFinite(lenNum) && lenNum >= 0 ? Math.floor(lenNum) : undefined;
  return {
    id,
    title: typeof v.title === 'string' ? v.title : '',
    channelName: typeof v.author === 'string' ? v.author : '',
    channelId: typeof v.authorId === 'string' ? v.authorId : undefined,
    thumbnail: `https://i.ytimg.com/vi/${id}/mqdefault.jpg`,
    durationSecs,
    durationText: durationSecs !== undefined ? formatDuration(durationSecs) : undefined,
    isLive: false,
    isShort: false,
    isUpcoming: false,
    isMembersOnly: false,
  };
}

export function extractFreeTubeBlockedChannels(text: string): Array<{ id: string; name: string }> {
  let channels: Array<{ id: string; name: string }> = [];
  const lines = text.split(/\r?\n/);
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i].trim();
    if (!line) continue;
    let rec: Record<string, unknown>;
    try {
      rec = JSON.parse(line) as Record<string, unknown>;
    } catch {
      continue;
    }
    if (rec._id !== 'channelsHidden') continue;
    let val: unknown = rec.value;
    if (typeof val === 'string') {
      try {
        val = JSON.parse(val);
      } catch {
        continue;
      }
    }
    if (!Array.isArray(val)) continue;
    const next: Array<{ id: string; name: string }> = [];
    for (let j = 0; j < val.length; j++) {
      const entry = val[j];
      let id = '';
      let name = '';
      if (typeof entry === 'string') {
        id = entry.trim();
      } else if (entry && typeof entry === 'object') {
        const o = entry as Record<string, unknown>;
        id = typeof o.name === 'string' ? o.name.trim() : '';
        name = typeof o.preferredName === 'string' ? o.preferredName.trim() : '';
      }
      if (!isChannelId(id) || next.some((c) => c.id === id)) continue;
      next.push({ id, name: name || id });
    }
    channels = next;
  }
  return channels;
}

function importFreeTubeRecord(rec: Record<string, unknown>, targetStore: Store, rep: ImportReport): void {
  // FreeTube profiles.db
  if (Array.isArray(rec.subscriptions)) {
    for (let i = 0; i < rec.subscriptions.length; i++) {
      const s = rec.subscriptions[i] as Record<string, unknown>;
      if (s && typeof s.id === 'string' && isChannelId(s.id)) {
        targetStore.subscribe(s.id, typeof s.name === 'string' ? s.name : s.id, undefined);
        rep.subscriptions++;
      }
    }
  }
  // FreeTube history.db item
  if (typeof rec.videoId === 'string' && rec.timeWatched !== undefined) {
    const vi = freetubeVideo(rec);
    if (vi) {
      const ts = Number(rec.timeWatched);
      const watchedAt = Number.isFinite(ts) ? (ts > 1e12 ? Math.floor(ts / 1000) : Math.floor(ts)) : undefined;
      const progress = Number(rec.watchProgress) || 0;
      if (targetStore.importHistoryEntry(vi, watchedAt, progress, vi.durationSecs || 0)) {
        rep.history++;
      }
    }
  }
  // FreeTube playlists.db
  if (typeof rec.playlistName === 'string' && Array.isArray(rec.videos)) {
    const plId = existingOrCreatePlaylist(targetStore, rec.playlistName);
    rep.playlists++;
    for (let i = 0; i < rec.videos.length; i++) {
      const vi = freetubeVideo(rec.videos[i] as Record<string, unknown>);
      if (vi) {
        targetStore.addToPlaylist(plId, vi);
        rep.playlistVideos++;
      }
    }
  }
}

export function exportBackup(targetStore: Store): BackupPayload {
  return targetStore.exportBackup();
}

export function importBackupText(
  rawText: string,
  targetStore: Store,
  _format = 'auto',
): ImportReport {
  const text = rawText.replace(/^\ufeff/, '');
  const trimmed = text.trimStart();
  const rep: ImportReport = { subscriptions: 0, history: 0, playlists: 0, playlistVideos: 0 };

  if (!trimmed) throw new Error('Empty import content');

  // OPML
  if (trimmed.startsWith('<?xml') || trimmed.startsWith('<opml')) {
    const parts = text.split('<outline').slice(1);
    for (let i = 0; i < parts.length; i++) {
      const p = parts[i];
      const getAttr = (a: string): string | undefined => {
        const m = p.match(new RegExp(`${a}="([^"]*)"`));
        return m ? m[1].replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&#39;/g, "'") : undefined;
      };
      const xmlUrl = getAttr('xmlUrl');
      if (!xmlUrl) continue;
      const cidMatch = xmlUrl.match(/channel_id=([A-Za-z0-9_-]{24})/);
      if (!cidMatch) continue;
      const id = cidMatch[1];
      const name = getAttr('title') || getAttr('text') || id;
      targetStore.subscribe(id, name, undefined);
      rep.subscriptions++;
    }
    return rep;
  }

  // JSON or FreeTube NDJSON
  if (trimmed.startsWith('{') || trimmed.startsWith('[')) {
    let parsed: unknown = undefined;
    let isValidJson = false;
    try {
      parsed = JSON.parse(text);
      isValidJson = true;
    } catch {
      isValidJson = false;
    }

    if (isValidJson) {
      if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
        const obj = parsed as Record<string, unknown>;
        // MyTube / StreamTube / FerroTube backup JSON
        if (obj.mytube !== undefined || obj.streamtube !== undefined || obj.ferrotube !== undefined) {
          if (Array.isArray(obj.subscriptions)) {
            for (let i = 0; i < obj.subscriptions.length; i++) {
              const s = obj.subscriptions[i] as Record<string, unknown>;
              const cid = typeof s.channelId === 'string' ? s.channelId : typeof s.channel_id === 'string' ? s.channel_id : '';
              const name = typeof s.name === 'string' ? s.name : cid;
              if (cid) {
                targetStore.subscribe(cid, name, typeof s.avatar === 'string' ? s.avatar : undefined);
                rep.subscriptions++;
              }
            }
          }
          if (Array.isArray(obj.history)) {
            for (let i = 0; i < obj.history.length; i++) {
              const h = obj.history[i] as Record<string, unknown>;
              if (h && h.video && typeof h.video === 'object') {
                const vRaw = h.video as Record<string, unknown>;
                const vi: VideoItem = {
                  id: String(vRaw.id || ''),
                  title: String(vRaw.title || ''),
                  channelName: String(vRaw.channelName || vRaw.channel_name || ''),
                  channelId: (vRaw.channelId || vRaw.channel_id) as string | undefined,
                  channelAvatar: (vRaw.channelAvatar || vRaw.channel_avatar) as string | undefined,
                  thumbnail: String(vRaw.thumbnail || `https://i.ytimg.com/vi/${vRaw.id}/mqdefault.jpg`),
                  durationSecs: typeof vRaw.durationSecs === 'number' ? vRaw.durationSecs : typeof vRaw.duration_secs === 'number' ? vRaw.duration_secs : undefined,
                  durationText: (vRaw.durationText || vRaw.duration_text) as string | undefined,
                  viewsText: (vRaw.viewsText || vRaw.views_text) as string | undefined,
                  publishedText: (vRaw.publishedText || vRaw.published_text) as string | undefined,
                  isLive: Boolean(vRaw.isLive ?? vRaw.is_live),
                  isShort: Boolean(vRaw.isShort ?? vRaw.is_short),
                  isUpcoming: Boolean(vRaw.isUpcoming ?? vRaw.is_upcoming),
                  isMembersOnly: Boolean(vRaw.isMembersOnly ?? vRaw.is_members_only),
                };
                if (!vi.id) continue;
                const watchedAt = Number(h.watchedAt ?? h.watched_at);
                const progress = Number(h.progress) || 0;
                const duration = Number(h.duration) || 0;
                if (targetStore.importHistoryEntry(vi, Number.isFinite(watchedAt) ? watchedAt : undefined, progress, duration)) {
                  rep.history++;
                }
              }
            }
          }
          if (Array.isArray(obj.playlists)) {
            for (let i = 0; i < obj.playlists.length; i++) {
              const p = obj.playlists[i] as Record<string, unknown>;
              const plId = existingOrCreatePlaylist(targetStore, String(p.name || 'Imported'));
              rep.playlists++;
              if (Array.isArray(p.videos)) {
                for (let j = 0; j < p.videos.length; j++) {
                  const vRaw = p.videos[j] as Record<string, unknown>;
                  if (vRaw && typeof vRaw.id === 'string' && vRaw.id) {
                    targetStore.addToPlaylist(plId, {
                      id: vRaw.id,
                      title: String(vRaw.title || ''),
                      channelName: String(vRaw.channelName || vRaw.channel_name || ''),
                      channelId: (vRaw.channelId || vRaw.channel_id) as string | undefined,
                      thumbnail: String(vRaw.thumbnail || `https://i.ytimg.com/vi/${vRaw.id}/mqdefault.jpg`),
                      isLive: Boolean(vRaw.isLive ?? vRaw.is_live),
                      isShort: Boolean(vRaw.isShort ?? vRaw.is_short),
                      isUpcoming: Boolean(vRaw.isUpcoming ?? vRaw.is_upcoming),
                      isMembersOnly: Boolean(vRaw.isMembersOnly ?? vRaw.is_members_only),
                    });
                    rep.playlistVideos++;
                  }
                }
              }
            }
          }
          if (Array.isArray(obj.searchHistory)) {
            for (let i = obj.searchHistory.length - 1; i >= 0; i--) {
              if (typeof obj.searchHistory[i] === 'string') targetStore.addSearchQuery(obj.searchHistory[i]);
            }
          }
          if (obj.settings && typeof obj.settings === 'object') {
            targetStore.updateSettings(obj.settings as Record<string, unknown>);
          }
          return rep;
        }

        // NewPipe subscriptions JSON
        if (obj._id === undefined && Array.isArray(obj.subscriptions)) {
          const subs = obj.subscriptions as Array<Record<string, unknown>>;
          if (subs.some((s) => typeof s.url === 'string')) {
            for (let i = 0; i < subs.length; i++) {
              const s = subs[i];
              const id = typeof s.url === 'string' ? channelIdFromUrl(s.url) : undefined;
              if (id) {
                targetStore.subscribe(id, typeof s.name === 'string' ? s.name : id, undefined);
                rep.subscriptions++;
              }
            }
            return rep;
          }
        }

        importFreeTubeRecord(obj, targetStore, rep);
        if (rep.subscriptions + rep.history + rep.playlists === 0) {
          throw new Error('Nothing to import in this JSON file');
        }
        return rep;
      }

      // YouTube Takeout watch-history.json array
      if (Array.isArray(parsed)) {
        for (let i = 0; i < parsed.length; i++) {
          const e = parsed[i] as Record<string, unknown>;
          if (!e || typeof e.titleUrl !== 'string') continue;
          const m = e.titleUrl.match(/[?&]v=([A-Za-z0-9_-]{11})/);
          if (!m) continue;
          const id = m[1];
          const title = typeof e.title === 'string' ? e.title.replace(/^Watched\s+/, '') : '';
          const subs = Array.isArray(e.subtitles) ? (e.subtitles[0] as Record<string, unknown> | undefined) : undefined;
          const chName = subs && typeof subs.name === 'string' ? subs.name : '';
          const chId = subs && typeof subs.url === 'string' ? channelIdFromUrl(subs.url) : undefined;
          const tMs = typeof e.time === 'string' ? Date.parse(e.time) : NaN;
          const vi: VideoItem = {
            id,
            title,
            channelName: chName,
            channelId: chId,
            thumbnail: `https://i.ytimg.com/vi/${id}/mqdefault.jpg`,
            isLive: false,
            isShort: false,
            isUpcoming: false,
            isMembersOnly: false,
          };
          if (targetStore.importHistoryEntry(vi, Number.isFinite(tMs) ? Math.floor(tMs / 1000) : undefined, 0, 0)) {
            rep.history++;
          }
        }
        if (rep.history === 0) {
          for (let i = 0; i < parsed.length; i++) {
            const p = parsed[i];
            if (p && typeof p === 'object') importFreeTubeRecord(p as Record<string, unknown>, targetStore, rep);
          }
        }
        return rep;
      }
    }

    // NDJSON FreeTube .db (including channelsHidden)
    const blocked = extractFreeTubeBlockedChannels(text);
    if (blocked.length > 0) {
      for (let i = 0; i < blocked.length; i++) {
        targetStore.toggleBlockedChannel(blocked[i].id, blocked[i].name, true);
      }
    }
    const lines = text.split(/\r?\n/);
    for (let i = 0; i < lines.length; i++) {
      const l = lines[i].trim();
      if (!l) continue;
      try {
        const rec = JSON.parse(l) as Record<string, unknown>;
        importFreeTubeRecord(rec, targetStore, rep);
      } catch {
        // skip bad line
      }
    }
    if (rep.subscriptions + rep.history + rep.playlists > 0 || blocked.length > 0) {
      return rep;
    }
    throw new Error('Unrecognized JSON/NDJSON format');
  }

  // CSV (YouTube Takeout subscriptions.csv)
  const lines = text.split(/\r?\n/);
  const header = (lines[0] || '').toLowerCase();
  if (header.indexOf('channel') >= 0) {
    for (let i = 1; i < lines.length; i++) {
      const line = lines[i].trim();
      if (!line) continue;
      const cols = splitCsv(line);
      let id: string | undefined;
      for (let j = 0; j < cols.length; j++) {
        if (isChannelId(cols[j])) {
          id = cols[j];
          break;
        }
        const fromUrl = channelIdFromUrl(cols[j]);
        if (fromUrl) {
          id = fromUrl;
          break;
        }
      }
      if (id) {
        const name = cols[2] && cols[2].length > 0 ? cols[2] : id;
        targetStore.subscribe(id, name, undefined);
        rep.subscriptions++;
      }
    }
    return rep;
  }

  throw new Error('Unrecognized import file format');
}
