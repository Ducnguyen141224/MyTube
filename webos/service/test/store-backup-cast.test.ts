import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { exportBackup, extractFreeTubeBlockedChannels, importBackupText } from '../src/backup';
import { spreadByChannel } from '../src/feed';
import { LanCastServer, parseCastVideoUrl } from '../src/lanCast';
import { Store } from '../src/store';
import { FeedItem } from '../src/types';

function postForm(url: string, body: string): Promise<{ status: number; headers: http.IncomingHttpHeaders; body: string }> {
  return new Promise((resolve, reject) => {
    const req = http.request(
      url,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/x-www-form-urlencoded', 'Content-Length': Buffer.byteLength(body) },
      },
      (res) => {
        let data = '';
        res.on('data', (c) => (data += c));
        res.on('end', () => resolve({ status: res.statusCode || 0, headers: res.headers, body: data }));
      },
    );
    req.on('error', reject);
    req.write(body);
    req.end();
  });
}

test('store atomic persistence, incognito, and backup round-trip + multi-format imports', () => {
  const dirA = fs.mkdtempSync(path.join(os.tmpdir(), 'mytube-store-a-'));
  const dirB = fs.mkdtempSync(path.join(os.tmpdir(), 'mytube-store-b-'));
  try {
    const storeA = new Store(dirA);
    storeA.subscribe('UC1234567890123456789012', 'Kênh 1', 'https://example.com/a.jpg');
    storeA.recordHistory(
      {
        id: 'dQw4w9WgXcQ',
        title: 'Demo Video',
        channelName: 'Kênh 1',
        thumbnail: 'https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg',
        isLive: false,
        isShort: false,
        isUpcoming: false,
        isMembersOnly: false,
      },
      42,
      120,
    );
    const pl = storeA.createPlaylist('Danh sách phát');
    storeA.addToPlaylist(pl.id, {
      id: 'abcDEF12345',
      title: 'Clip 2',
      channelName: 'Kênh 2',
      thumbnail: 'https://i.ytimg.com/vi/abcDEF12345/mqdefault.jpg',
      isLive: false,
      isShort: false,
      isUpcoming: false,
      isMembersOnly: false,
    });
    storeA.addSearchQuery('rust tv');
    storeA.setIncognito(true);
    assert.equal(
      storeA.recordHistory(
        {
          id: 'incogVid001',
          title: 'Hidden',
          channelName: 'X',
          thumbnail: '',
          isLive: false,
          isShort: false,
          isUpcoming: false,
          isMembersOnly: false,
        },
        10,
        60,
      ),
      false,
    );
    storeA.setIncognito(false);
    storeA.flush();
    assert.ok(fs.existsSync(path.join(dirA, 'state.json')));

    // Reload from disk verifies atomic persistence
    const reloaded = new Store(dirA);
    assert.equal(reloaded.getSubscriptions().length, 1);
    assert.equal(reloaded.getHistory().length, 1);
    assert.equal(reloaded.getHistory()[0].progress, 42);

    // Full backup round-trip into clean store
    const storeB = new Store(dirB);
    const backupJson = JSON.stringify(exportBackup(reloaded));
    const rep = importBackupText(backupJson, storeB);
    assert.equal(rep.subscriptions, 1);
    assert.equal(rep.history, 1);
    assert.ok(storeB.getPlaylists().some((p) => p.name === 'Danh sách phát' && p.videos.length === 1));

    // Takeout CSV
    const csvRep = importBackupText('Channel Id,Channel Url,Channel Title\nUC2222222222222222222222,https://youtube.com/channel/UC2222222222222222222222,"Kênh CSV"\n', storeB);
    assert.equal(csvRep.subscriptions, 1);

    // NewPipe JSON
    const npRep = importBackupText(
      JSON.stringify({ subscriptions: [{ url: 'https://www.youtube.com/channel/UC3333333333333333333333', name: 'NewPipe Ch' }] }),
      storeB,
    );
    assert.equal(npRep.subscriptions, 1);

    // OPML
    const opmlRep = importBackupText(
      '<?xml version="1.0"?><opml><body><outline title="OPML Ch" xmlUrl="https://www.youtube.com/feeds/videos.xml?channel_id=UC4444444444444444444444"/></body></opml>',
      storeB,
    );
    assert.equal(opmlRep.subscriptions, 1);

    // FreeTube NDJSON channelsHidden
    const ft = [
      JSON.stringify({ _id: 'channelsHidden', value: JSON.stringify([{ name: 'UC5555555555555555555555', preferredName: 'Blocked Ch' }]) }),
      JSON.stringify({ _id: 'channelsHidden', value: 'not-json' }),
    ].join('\n');
    const blocked = extractFreeTubeBlockedChannels(ft);
    assert.deepEqual(blocked, [{ id: 'UC5555555555555555555555', name: 'Blocked Ch' }]);
  } finally {
    fs.rmSync(dirA, { recursive: true, force: true });
    fs.rmSync(dirB, { recursive: true, force: true });
  }
});

test('spreadByChannel spreads crowded channels without losing videos', () => {
  const mk = (id: string, ch: string): FeedItem => ({
    kind: 'video',
    id,
    title: id,
    channelName: ch,
    channelId: ch,
    thumbnail: '',
    isLive: false,
    isShort: false,
    isUpcoming: false,
    isMembersOnly: false,
  });
  const out = spreadByChannel([mk('1', 'a'), mk('2', 'a'), mk('3', 'a'), mk('4', 'a'), mk('5', 'b'), mk('6', 'c'), mk('7', 'a')]);
  assert.equal(out.length, 7);
  assert.equal(out.map((i) => (i as { channelId: string }).channelId).join(''), 'aabcaaa');
});

test('LAN cast validates strict YouTube URLs and enforces secret token + CSP headers', async () => {
  assert.deepEqual(parseCastVideoUrl('https://youtu.be/dQw4w9WgXcQ?t=30'), {
    videoId: 'dQw4w9WgXcQ',
    startSec: 30,
    playlistId: undefined,
  });
  assert.deepEqual(parseCastVideoUrl('https://youtu.be/dQw4w9WgXcQ?t=90s'), {
    videoId: 'dQw4w9WgXcQ',
    startSec: 90,
    playlistId: undefined,
  });
  assert.deepEqual(parseCastVideoUrl('https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=1m30s'), {
    videoId: 'dQw4w9WgXcQ',
    startSec: 90,
    playlistId: undefined,
  });
  assert.deepEqual(parseCastVideoUrl('https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=1h2m3s'), {
    videoId: 'dQw4w9WgXcQ',
    startSec: 3723,
    playlistId: undefined,
  });
  assert.deepEqual(parseCastVideoUrl('https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLtest12'), {
    videoId: 'dQw4w9WgXcQ',
    startSec: undefined,
    playlistId: 'PLtest12',
  });
  assert.equal(parseCastVideoUrl('https://youtube.com.evil.org/watch?v=dQw4w9WgXcQ'), null);
  assert.equal(parseCastVideoUrl('https://youtube.com@evil.org/watch?v=dQw4w9WgXcQ'), null);
  assert.equal(parseCastVideoUrl('https://evil.org@www.youtube.com/watch?v=dQw4w9WgXcQ'), null);
  assert.equal(parseCastVideoUrl('javascript:alert(1)'), null);
  assert.equal(parseCastVideoUrl('https://www.youtube.com/playlist?list=PLonly'), null);

  const cast = new LanCastServer();
  const received: string[] = [];
  cast.onVideo((ev) => received.push(ev.videoId));
  const started = await cast.start('127.0.0.1');
  try {
    const valid = await postForm(started.url, 'url=https%3A%2F%2Fyoutu.be%2FdQw4w9WgXcQ');
    assert.equal(valid.status, 200);
    assert.ok(String(valid.headers['content-security-policy'] || '').includes("frame-ancestors 'none'"));
    assert.deepEqual(received, ['dQw4w9WgXcQ']);

    const badUrl = await postForm(started.url, 'url=https%3A%2F%2Fevil.example%2Fwatch%3Fv%3DdQw4w9WgXcQ');
    assert.equal(badUrl.status, 400);

    const badToken = await postForm(started.url.replace(/\/[0-9a-f]{48}$/, '/bad'), 'url=https%3A%2F%2Fyoutu.be%2FdQw4w9WgXcQ');
    assert.equal(badToken.status, 404);
  } finally {
    await cast.stop();
  }
});
