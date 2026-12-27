import test from 'node:test';
import assert from 'node:assert/strict';
import { AD_MARKERS, AD_RENDERERS, isAd } from '../src/adFilter';
import {
  compactNumber,
  feedbackToken,
  formatDuration,
  isMembersOnly,
  limitAvatar,
  oneLine,
  parseCount,
  parseDuration,
  parseRelativeTime,
  relativeSecs,
} from '../src/jsonParse';
import {
  chaptersFromDescription,
  collectItems,
  encodeSearchFilter,
  parseSuggestionsJsonp,
  parseYoutubeUrl,
} from '../src/innertube';

test('adFilter covers all 20 AD_RENDERERS and 5 AD_MARKERS', () => {
  assert.equal(AD_RENDERERS.size, 20);
  assert.equal(AD_MARKERS.size, 5);
  for (const r of AD_RENDERERS) {
    assert.equal(isAd({ [r]: { foo: 'bar' } }), true, `renderer ${r}`);
  }
  for (const m of AD_MARKERS) {
    assert.equal(isAd({ nested: { [m]: { x: 1 } } }), true, `marker ${m}`);
  }
  assert.equal(isAd({ badges: [{ style: 'BADGE_STYLE_TYPE_AD' }] }), true);
  assert.equal(isAd({ badgeStyle: 'BADGE_STYLE_TYPE_AD_INFO' }), true);
  assert.equal(isAd({ iconType: 'AD_BADGE' }), true);
  assert.equal(isAd({ videoId: 'dQw4w9WgXcQ', style: 'BADGE_STYLE_TYPE_SIMPLE' }), false);
});

test('collectItems strips ads and parses video/lockup/tile/shorts renderers', () => {
  const feed = {
    contents: [
      { richItemRenderer: { content: { adSlotRenderer: { renderingContent: { videoRenderer: { videoId: 'ad000000001' } } } } } },
      {
        richItemRenderer: {
          content: {
            lockupViewModel: {
              contentId: 'realVid0001',
              contentType: 'LOCKUP_CONTENT_TYPE_VIDEO',
              metadata: {
                lockupMetadataViewModel: {
                  title: { content: 'Video thật\n\n' },
                  metadata: {
                    contentMetadataViewModel: {
                      metadataRows: [
                        { metadataParts: [{ text: { content: '1,2 Tr lượt xem' } }, { text: { content: '3 ngày trước' } }] },
                      ],
                    },
                  },
                },
              },
            },
          },
        },
      },
      {
        videoRenderer: {
          videoId: 'ad000000002',
          title: { simpleText: 'Quảng cáo' },
          badges: [{ metadataBadgeRenderer: { style: 'BADGE_STYLE_TYPE_AD' } }],
        },
      },
      {
        tileRenderer: {
          contentId: 'tvTile00001',
          contentType: 'TILE_CONTENT_TYPE_VIDEO',
          metadata: {
            tileMetadataRenderer: {
              title: { simpleText: 'TV Video' },
              lines: [
                { lineRenderer: { items: [{ lineItemRenderer: { text: { simpleText: 'Kênh Test' } } }] } },
                { lineRenderer: { items: [{ lineItemRenderer: { text: { simpleText: '4 ngày trước' } } }] } },
              ],
            },
          },
        },
      },
      { shortsLockupViewModel: { entityId: 'shorts-shelf-item-shortVid001', overlayMetadata: { primaryText: { content: 'Short 1' } } } },
      { videoCardRenderer: { videoId: 'gameVid0001', title: { simpleText: 'Gaming Card' } } },
    ],
  };
  const page = collectItems(feed);
  assert.equal(page.items.length, 4);
  const ids = page.items.map((i) => i.id);
  assert.deepEqual(ids, ['realVid0001', 'tvTile00001', 'shortVid001', 'gameVid0001']);
  assert.equal((page.items[0] as { title: string }).title, 'Video thật');
  assert.equal((page.items[2] as { isShort: boolean }).isShort, true);
});

test('jsonParse handles Vietnamese and global relative times, counts, durations, avatars', () => {
  const day = 86400;
  assert.equal(relativeSecs('3 days ago'), 3 * day);
  assert.equal(relativeSecs('20 giờ trước'), 20 * 3600);
  assert.equal(relativeSecs('4 ngày trước'), 4 * day);
  assert.equal(relativeSecs('2 năm trước'), 2 * 365 * day);
  assert.equal(relativeSecs('5 phút trước'), 300);
  assert.equal(relativeSecs('1 tháng trước'), 30 * day);
  assert.equal(relativeSecs('2 tuần trước'), 14 * day);
  assert.equal(relativeSecs('il y a 3 jours'), 3 * day);
  assert.equal(relativeSecs('20 時間前'), 20 * 3600);
  assert.equal(relativeSecs('قبل يومين'), 2 * day);
  assert.equal(relativeSecs('108 N lượt xem'), undefined);
  assert.equal(relativeSecs('1.2M views'), undefined);
  assert.ok(parseRelativeTime('2 giờ trước') !== undefined);

  assert.equal(parseCount('27K'), 27000);
  assert.equal(parseCount('1.2M'), 1200000);
  assert.equal(parseCount('27,124'), 27124);
  assert.equal(parseCount('1,5 Tr lượt xem'), 1500000);
  assert.equal(parseCount('108 N lượt xem'), 108000);
  assert.equal(parseCount('2,3 T'), 2300000000);
  assert.equal(parseCount('Like'), undefined);

  assert.equal(compactNumber(1234567), '1.2M');
  assert.equal(parseDuration('1:02:03'), 3723);
  assert.equal(formatDuration(3723), '1:02:03');
  assert.equal(oneLine('Line 1 \r\n\n Line 2  '), 'Line 1 Line 2');
  assert.equal(
    limitAvatar('https://yt3.ggpht.com/abc=s900-c-k-c0x00ffffff-no-rj'),
    'https://yt3.ggpht.com/abc=s240-c-k-c0x00ffffff-no-rj',
  );
  assert.equal(isMembersOnly({ badgeStyle: 'BADGE_MEMBERS_ONLY' }), true);
  assert.equal(
    feedbackToken(
      {
        menuServiceItemRenderer: {
          icon: { iconType: 'NOT_INTERESTED' },
          serviceEndpoint: { feedbackEndpoint: { feedbackToken: 'tok-123' } },
        },
      },
      ['NOT_INTERESTED'],
    ),
    'tok-123',
  );
});

test('innertube filter encoding, suggestions JSONP, URL parse, and chapters', () => {
  assert.equal(encodeSearchFilter({ kind: 1 }), 'EgIQAQ==');
  assert.equal(encodeSearchFilter({ sort: 2 }), 'CAI=');
  assert.equal(encodeSearchFilter({}), undefined);

  assert.deepEqual(
    parseSuggestionsJsonp('window.google.ac.h(["lofi",[["lofi",0,[512]],["lofi vietnam",0,[512]]],{"k":1}])'),
    ['lofi', 'lofi vietnam'],
  );

  assert.deepEqual(parseYoutubeUrl('https://youtu.be/dQw4w9WgXcQ?t=15'), { kind: 'video', id: 'dQw4w9WgXcQ' });
  assert.deepEqual(parseYoutubeUrl('https://www.youtube.com/shorts/oImytUi5y-w'), { kind: 'video', id: 'oImytUi5y-w' });
  assert.deepEqual(parseYoutubeUrl('https://www.youtube.com/playlist?list=PL123456'), { kind: 'playlist', id: 'PL123456' });
  assert.deepEqual(parseYoutubeUrl('https://www.youtube.com/channel/UCsBjURrPoezykLs9EqgamOA'), {
    kind: 'channel',
    id: 'UCsBjURrPoezykLs9EqgamOA',
  });

  const chapters = chaptersFromDescription('0:00 Mở đầu\n1:15 Phần 1\n3:40 Kết luận');
  assert.equal(chapters.length, 3);
  assert.equal(chapters[1].start, 75);
  assert.equal(chapters[1].title, 'Phần 1');
});
