import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { avatarCache } from '../src/avatarCache';
import { extractResumePercent, parseShelves } from '../src/innertube';
import { store } from '../src/store';
import { VideoItem } from '../src/types';

test('v1.0.1: parseShelves extracts TVHTML5_V7 sectionListRenderer shelfRenderer, horizontalListRenderer, and gridRenderer', () => {
  const tvResponse = {
    contents: {
      tvBrowseRenderer: {
        content: {
          tvSecondaryNavRenderer: {
            sections: [
              {
                sectionListRenderer: {
                  contents: [
                    {
                      shelfRenderer: {
                        headerRenderer: {
                          shelfHeaderRenderer: {
                            title: { simpleText: 'Đề xuất cho bạn' },
                          },
                        },
                        content: {
                          horizontalListRenderer: {
                            items: [
                              {
                                tileRenderer: {
                                  contentId: 'tvVid000001',
                                  contentType: 'TILE_CONTENT_TYPE_VIDEO',
                                  metadata: {
                                    tileMetadataRenderer: {
                                      title: { simpleText: 'Video TV 1' },
                                      lines: [
                                        { lineRenderer: { items: [{ lineItemRenderer: { text: { simpleText: 'Kênh A' } } }] } },
                                      ],
                                    },
                                  },
                                  header: {
                                    tileHeaderRenderer: {
                                      thumbnail: { thumbnails: [{ url: 'https://i.ytimg.com/vi/tvVid000001/hqdefault.jpg', width: 480, height: 360 }] },
                                      thumbnailOverlays: [
                                        { thumbnailOverlayResumePlaybackRenderer: { percentDurationWatched: 65 } },
                                      ],
                                    },
                                  },
                                },
                              },
                            ],
                          },
                        },
                      },
                    },
                    {
                      reelShelfRenderer: {
                        title: { simpleText: 'Shorts' },
                        items: [
                          { reelItemRenderer: { videoId: 'short000001', headline: { simpleText: 'Short clip' } } },
                        ],
                      },
                    },
                    {
                      gridRenderer: {
                        items: [
                          {
                            videoRenderer: {
                              videoId: 'gridVid0001',
                              title: { simpleText: 'Grid Video' },
                              channelAvatar: { thumbnail: { thumbnails: [{ url: 'https://yt3.ggpht.com/av1=s88' }] } },
                            },
                          },
                        ],
                      },
                    },
                  ],
                },
              },
            ],
          },
        },
      },
    },
  };

  const shelves = parseShelves(tvResponse);
  assert.equal(shelves.length, 3);
  assert.equal(shelves[0].title, 'Đề xuất cho bạn');
  assert.equal(shelves[0].kind, 'videos');
  assert.equal(shelves[0].items.length, 1);
  assert.equal((shelves[0].items[0] as VideoItem).resumePercent, 65);
  assert.equal(shelves[1].kind, 'shorts');
  assert.equal(shelves[1].items[0].id, 'short000001');
  assert.equal(shelves[2].items[0].id, 'gridVid0001');
  assert.equal((shelves[2].items[0] as VideoItem).channelAvatar, 'https://yt3.ggpht.com/av1=s88');
  assert.equal(extractResumePercent({ thumbnailOverlayProgressBarViewModel: { startPercent: 42 } }), 42);
});

test('v1.0.1: avatarCache deduplicates lookups, caches misses, and fills from subscriptions', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'mytube-av-'));
  const prevDir = process.env.MYTUBE_DATA_DIR;
  try {
    store.reconfigure(dir);
    avatarCache.clear();
    store.subscribe('UC_SUB_CHANNEL_00000001', 'Sub Channel', 'https://yt3.ggpht.com/sub-avatar');

    let lookups = 0;
    const mkVid = (id: string, channelId: string): VideoItem => ({
      id,
      title: id,
      channelName: 'Ch',
      channelId,
      thumbnail: '',
      isLive: false,
      isShort: false,
      isUpcoming: false,
      isMembersOnly: false,
    });

    const input = [
      mkVid('v1', 'UC_SUB_CHANNEL_00000001'),
      mkVid('v2', 'UC_LOOKUP_0000000000001'),
      mkVid('v3', 'UC_LOOKUP_0000000000001'), // duplicate -> single lookup
      mkVid('v4', 'UC_MISS_000000000000001'),
    ];
    const filled1 = await avatarCache.fillVideoItems(input, {
      lookupByIdFn: async (cid) => {
        lookups++;
        return cid === 'UC_LOOKUP_0000000000001' ? 'https://yt3.ggpht.com/looked-up' : undefined;
      },
    });
    assert.equal(lookups, 2);
    assert.equal(filled1[0].channelAvatar, 'https://yt3.ggpht.com/sub-avatar');
    assert.equal(filled1[1].channelAvatar, 'https://yt3.ggpht.com/looked-up');
    assert.equal(filled1[2].channelAvatar, 'https://yt3.ggpht.com/looked-up');
    assert.equal(filled1[3].channelAvatar, undefined);

    // Second pass hits both positive cache AND 10-min miss cache -> 0 new lookups!
    const filled2 = await avatarCache.fillVideoItems(input, {
      lookupByIdFn: async () => {
        lookups++;
        return 'https://should-not-run';
      },
    });
    assert.equal(lookups, 2);
    assert.equal(filled2[1].channelAvatar, 'https://yt3.ggpht.com/looked-up');

    // A slow avatar must not block a page or mutate an already delivered card.
    let finish!: (url: string) => void;
    const deferred = new Promise<string>((resolve) => { finish = resolve; });
    const slow = mkVid('slow', 'UC_SLOW_000000000000001');
    const early = await avatarCache.fillVideoItems([slow], {
      waitMs: 1,
      lookupByIdFn: () => deferred,
    });
    assert.equal(early[0].channelAvatar, undefined);
    finish('https://yt3.ggpht.com/late');
    await new Promise<void>((resolve) => setImmediate(resolve));
    assert.equal(early[0].channelAvatar, undefined);
    const cached = await avatarCache.fillVideoItems([slow], { maxLookups: 0 });
    assert.equal(cached[0].channelAvatar, 'https://yt3.ggpht.com/late');
  } finally {
    if (prevDir) process.env.MYTUBE_DATA_DIR = prevDir;
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
