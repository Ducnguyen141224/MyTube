import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { buildDashMpd, LocalStreamProxy, selectMasterPlaylist } from '../src/proxy';
import {
  parseChannelRssXml,
  parseDeArrowEntry,
  parseRydVotes,
  parseSponsorSegmentsResponse,
  SB_CATEGORIES,
  sha256Prefix4,
} from '../src/services';
import { StreamInfo } from '../src/types';

function fetchRaw(url: string, headers: Record<string, string> = {}): Promise<{ status: number; headers: http.IncomingHttpHeaders; body: string }> {
  return new Promise((resolve, reject) => {
    http
      .get(url, { headers }, (res) => {
        const chunks: Buffer[] = [];
        res.on('data', (c: Buffer) => chunks.push(c));
        res.on('end', () => resolve({ status: res.statusCode || 0, headers: res.headers, body: Buffer.concat(chunks).toString('utf8') }));
      })
      .on('error', reject);
  });
}

test('proxy enforces secret token, CORS, 403 retry window, HLS rewrite, pass-through, captions, and DASH MPD HDR/audio dedup', async () => {
  let mediaHits = 0;
  let lastUpstreamUa = '';
  let lastUpstreamOrigin = '';
  const samplePayload = Buffer.from('0123456789abcdefghijklmnopqrstuvwxyz');

  const upstream = http.createServer((req, res) => {
    const p = req.url || '/';
    if (p === '/video.mp4') {
      mediaHits++;
      lastUpstreamUa = String(req.headers['user-agent'] || '');
      lastUpstreamOrigin = String(req.headers.origin || '');
      // First hit returns 403 to test fresh-URL retry window
      if (mediaHits === 1) {
        res.writeHead(403);
        res.end('Wait');
        return;
      }
      const m = String(req.headers.range || '').match(/bytes=(\d+)-(\d+)/);
      const start = m ? Number(m[1]) : 0;
      const end = Math.min(m ? Number(m[2]) : samplePayload.length - 1, samplePayload.length - 1);
      const slice = samplePayload.subarray(start, end + 1);
      res.writeHead(206, {
        'Content-Type': 'video/mp4',
        'Content-Range': `bytes ${start}-${end}/${samplePayload.length}`,
        'Content-Length': String(slice.length),
      });
      res.end(slice);
      return;
    }
    if (p === '/master.m3u8') {
      const m3u8 = [
        '#EXTM3U',
        '#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English (Original)",LANGUAGE="en",DEFAULT=YES,URI="audio_en.m3u8"',
        '#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Vietnamese",LANGUAGE="vi",DEFAULT=NO,URI="audio_vi.m3u8"',
        '#EXT-X-STREAM-INF:BANDWIDTH=8000000,RESOLUTION=3840x2160,CODECS="avc1.640033",AUDIO="aud"',
        'vid_2160.m3u8',
        '#EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1920x1080,CODECS="avc1.640028",AUDIO="aud"',
        'vid_1080.m3u8',
      ].join('\n');
      res.writeHead(200, { 'Content-Type': 'application/vnd.apple.mpegurl' });
      res.end(m3u8);
      return;
    }
    if (p === '/vid_1080.m3u8') {
      const pl = [
        '#EXTM3U',
        '#EXT-X-MAP:URI="init.mp4"',
        '#EXTINF:5.0,',
        'seg001.m4s',
        '#EXT-X-ENDLIST',
      ].join('\n');
      res.writeHead(200, { 'Content-Type': 'application/vnd.apple.mpegurl' });
      res.end(pl);
      return;
    }
    if (p === '/sub.vtt') {
      res.writeHead(200, { 'Content-Type': 'text/vtt' });
      res.end('WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nHello\n\n00:00:01.000 --> 00:00:02.000\nHello world\n\n');
      return;
    }
    if (p === '/seg001.m4s') {
      res.writeHead(200, { 'Content-Type': 'video/mp4', 'Content-Length': '5' });
      res.end('SEG01');
      return;
    }
    if (p === '/flaky.m4s') {
      const range = String(req.headers.range || '');
      if (range === 'bytes=5-9') {
        res.writeHead(206, {
          'Content-Type': 'video/mp4',
          'Content-Range': 'bytes 5-9/10',
          'Content-Length': '5',
        });
        res.end('FGHIJ');
        return;
      }
      res.writeHead(200, { 'Content-Type': 'video/mp4', 'Content-Length': '10' });
      res.write('ABCDE');
      setTimeout(() => req.socket.destroy(), 15);
      return;
    }
    res.writeHead(404);
    res.end();
  });

  await new Promise<void>((r) => upstream.listen(0, '127.0.0.1', () => r()));
  const upPort = (upstream.address() as { port: number }).port;
  const upBase = `http://127.0.0.1:${upPort}`;

  const proxy = new LocalStreamProxy();
  proxy.configure({ codecPrefGetter: () => 'auto', retryWaitMs: 2000 });
  const base = await proxy.start();

  try {
    // 1. Secret check (48 hex chars)
    assert.equal(proxy.getToken().length, 48);
    const bad = await fetchRaw(`http://127.0.0.1:${proxy.getPort()}/wrong-secret/s/1`);
    assert.equal(bad.status, 403);
    assert.equal(bad.headers['cache-control'], 'no-store');

    // 2. Chunked Range proxy + 403 retry window + Origin/UA + strict CORS
    const streamUrl = proxy.registerStream(`${upBase}/video.mp4`, samplePayload.length, 'video/mp4');
    const resp = await fetchRaw(streamUrl, { Range: 'bytes=0-9', Origin: 'http://localhost:5173' });
    assert.equal(resp.status, 206);
    assert.equal(resp.body, '0123456789');
    assert.equal(mediaHits, 2, 'should retry once after initial 403');
    assert.equal(resp.headers['access-control-allow-origin'], 'http://localhost:5173');
    assert.equal(resp.headers['vary'], 'Origin');
    assert.equal(lastUpstreamOrigin, 'https://www.youtube.com');
    assert.ok(lastUpstreamUa.includes('Chrome'));

    // Arbitrary external origins must NOT receive Access-Control-Allow-Origin
    const extCors = await fetchRaw(streamUrl, { Range: 'bytes=0-3', Origin: 'https://evil.example' });
    assert.equal(extCors.headers['access-control-allow-origin'], undefined);
    // Packaged webOS null/file:// origins MUST be allowed
    const nullCors = await fetchRaw(streamUrl, { Range: 'bytes=0-3', Origin: 'null' });
    assert.equal(nullCors.headers['access-control-allow-origin'], 'null');
    const spoofCors = await fetchRaw(streamUrl, { Range: 'bytes=0-3', Origin: 'http://127.0.0.1.evil.example' });
    assert.equal(spoofCors.headers['access-control-allow-origin'], undefined);

    // 3. HLS master rewrite (picks 1 video variant <= 1080p + 1 audio rendition)
    const hlsUrl = proxy.registerHls(`${upBase}/master.m3u8`, 1080, 'Vietnamese');
    const hlsMaster = await fetchRaw(hlsUrl);
    assert.equal(hlsMaster.status, 200);
    assert.ok(hlsMaster.body.includes('NAME="Vietnamese"'));
    assert.ok(!hlsMaster.body.includes('English (Original)'));
    assert.ok(hlsMaster.body.includes('1920x1080'));
    assert.ok(!hlsMaster.body.includes('3840x2160'));
    assert.ok(hlsMaster.body.includes(`${base}/h/`));

    // Media playlist rewrite (#EXT-X-MAP + segment -> /p/<id>.ext)
    const vidPlLine = hlsMaster.body.split('\n').find((l) => l.startsWith(`${base}/h/`))!;
    const mediaPl = await fetchRaw(vidPlLine);
    assert.equal(mediaPl.status, 200);
    assert.ok(mediaPl.body.includes('#EXT-X-MAP:URI="' + base + '/p/'));
    assert.ok(mediaPl.body.includes('.m4s'));

    // Pass-through segment
    const segLine = mediaPl.body.split('\n').find((l) => l.startsWith(`${base}/p/`))!;
    const segResp = await fetchRaw(segLine);
    assert.equal(segResp.status, 200);
    assert.equal(segResp.body, 'SEG01');

    // Pass-through byte-exact resume on mid-stream drop
    const flakyUrl = proxy.registerPass(`${upBase}/flaky.m4s`, 'video/mp4');
    const flakyResp = await fetchRaw(flakyUrl);
    assert.equal(flakyResp.status, 200);
    assert.equal(flakyResp.body, 'ABCDEFGHIJ');

    // 4. Caption proxy with SmartTube rolling dedup
    const capUrl = proxy.registerCaption(`${upBase}/sub.vtt`, true);
    const capResp = await fetchRaw(capUrl);
    assert.equal(capResp.status, 200);
    assert.equal(
      capResp.body,
      'WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nHello\n\n00:00:01.000 --> 00:00:02.000\n world\n\n',
    );

    // 5. DASH MPD with HDR metadata and non-collapsing audio track dedup
    const fakeStream: StreamInfo = {
      id: 'hdrTest1234',
      title: 'HDR Demo',
      author: 'Demo',
      channelId: 'UC123',
      lengthSecs: 120,
      description: '',
      isLive: false,
      hlsOnly: false,
      source: 'android_vr',
      muxed: [],
      captions: [],
      endscreen: [],
      video: [
        {
          itag: 337,
          url: `${upBase}/video.mp4`,
          mime: 'video/webm',
          codecs: 'vp09.02.51.10.01.09.16.09.00',
          bitrate: 20000000,
          width: 3840,
          height: 2160,
          fps: 60,
          qualityLabel: '2160p60 HDR',
          audioDefault: false,
          isAudio: false,
          isMuxed: false,
          colorInfo: { primaries: 'COLOR_PRIMARIES_BT2020', transferCharacteristics: 'COLOR_TRANSFER_CHARACTERISTICS_SMPTEST2084' },
        },
        {
          itag: 399,
          url: `${upBase}/video.mp4`,
          mime: 'video/mp4',
          codecs: 'av01.0.08M.10',
          bitrate: 10000000,
          width: 1920,
          height: 1080,
          fps: 30,
          qualityLabel: '1080p',
          audioDefault: false,
          isAudio: false,
          isMuxed: false,
          colorInfo: { transferCharacteristics: 'COLOR_TRANSFER_CHARACTERISTICS_ARIB_STD_B67' },
        },
      ],
      audio: [
        // Same displayName "English" but distinct track IDs / auto-dub flags MUST both appear
        {
          itag: 140,
          url: `${upBase}/video.mp4`,
          mime: 'audio/mp4',
          codecs: 'mp4a.40.2',
          bitrate: 128000,
          width: 0,
          height: 0,
          fps: 0,
          qualityLabel: '',
          audioTrackId: 'en.4',
          audioLanguage: 'English',
          audioDefault: true,
          isAutoDubbed: false,
          isAudio: true,
          isMuxed: false,
        },
        {
          itag: 140,
          url: `${upBase}/video.mp4`,
          mime: 'audio/mp4',
          codecs: 'mp4a.40.2',
          bitrate: 128000,
          width: 0,
          height: 0,
          fps: 0,
          qualityLabel: '',
          audioTrackId: 'en.10',
          audioLanguage: 'English',
          audioDefault: false,
          isAutoDubbed: true,
          isAudio: true,
          isMuxed: false,
        },
      ],
    };
    const mpdUrl = proxy.registerDashMpd(fakeStream, 0);
    const mpdResp = await fetchRaw(mpdUrl);
    assert.equal(mpdResp.status, 200);
    assert.ok(mpdResp.body.includes('urn:mpeg:mpegB:cicp:ColourPrimaries" value="9"'));
    assert.ok(mpdResp.body.includes('urn:mpeg:mpegB:cicp:TransferCharacteristics" value="16"')); // PQ
    assert.ok(mpdResp.body.includes('urn:mpeg:mpegB:cicp:TransferCharacteristics" value="18"')); // HLG
    assert.ok(mpdResp.body.includes('value="main"'));
    assert.ok(mpdResp.body.includes('value="dub"'));
    const audioSets = (mpdResp.body.match(/contentType="audio"/g) || []).length;
    assert.equal(audioSets, 2, 'must not deduplicate distinct audio tracks sharing display label');
  } finally {
    await proxy.stop();
    await new Promise<void>((r) => upstream.close(() => r()));
  }

  // Unit check for helper selectMasterPlaylist
  const selected = selectMasterPlaylist(
    '#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100,RESOLUTION=640x360,CODECS="avc1"\na.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=500,RESOLUTION=1280x720,CODECS="avc1"\nb.m3u8\n',
    720,
    'auto',
  );
  assert.ok(selected && selected.includes('b.m3u8') && !selected.includes('a.m3u8'));
  assert.ok(buildDashMpd.name === 'buildDashMpd');
});

test('services: SponsorBlock (11 categories), DeArrow, RYD, Channel RSS', () => {
  assert.equal(SB_CATEGORIES.length, 11);
  assert.equal(sha256Prefix4('dQw4w9WgXcQ').length, 4);

  const segs = parseSponsorSegmentsResponse('vid12345678', [
    { videoID: 'other000000', segments: [{ category: 'sponsor', segment: [0, 10], UUID: 'skip' }] },
    {
      videoID: 'vid12345678',
      segments: [
        { category: 'intro', actionType: 'skip', segment: [15, 30], UUID: 'u2' },
        { category: 'sponsor', actionType: 'mute', segment: [5, 10], UUID: 'u1' },
      ],
    },
  ]);
  assert.equal(segs.length, 2);
  assert.equal(segs[0].uuid, 'u1');
  assert.equal(segs[0].color, '#00d400');

  const da = parseDeArrowEntry('vid1', {
    vid1: {
      titles: [{ title: '>Clean Title', votes: 2, original: false }],
      thumbnails: [
        { timestamp: 12, votes: 5, locked: false, original: false },
        { timestamp: 45.5, votes: 1, locked: true, original: false },
      ],
    },
  });
  assert.equal(da?.title, 'Clean Title');
  assert.equal(da?.thumbnailTime, 45.5);

  const daOrig = parseDeArrowEntry('vid2', {
    vid2: { thumbnails: [{ original: true, votes: 5, locked: true }, { timestamp: 30, votes: 1 }] },
  });
  assert.equal(daOrig?.thumbnailTime, undefined);

  assert.equal(parseRydVotes({ likes: 0, dislikes: 0, viewCount: 0, rating: 0 }), null);
  assert.deepEqual(parseRydVotes({ likes: 100, dislikes: 10, viewCount: 1000, rating: 4.5 }), {
    likes: 100,
    dislikes: 10,
    views: 1000,
    rating: 4.5,
  });

  const rss = parseChannelRssXml(
    'UCabc',
    '<feed><title>Tech Channel</title><entry><yt:videoId>dQw4w9WgXcQ</yt:videoId><title>Demo</title><published>2025-01-01T00:00:00+00:00</published><link href="https://www.youtube.com/watch?v=dQw4w9WgXcQ"/><media:statistics views="12345"/></entry></feed>',
    'vi',
  );
  assert.equal(rss.channelName, 'Tech Channel');
  assert.equal(rss.videos.length, 1);
  assert.equal(rss.videos[0].viewsText, '12.3K views');
});
