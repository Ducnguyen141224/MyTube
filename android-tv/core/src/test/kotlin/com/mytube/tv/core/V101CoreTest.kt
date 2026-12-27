package com.mytube.tv.core

import com.mytube.tv.core.account.AccountRepository
import com.mytube.tv.core.account.SecureStore
import com.mytube.tv.core.innertube.ChannelAvatarCache
import com.mytube.tv.core.innertube.InnerTube
import com.mytube.tv.core.innertube.InnerTubeAuth
import com.mytube.tv.core.innertube.ItemParser
import com.mytube.tv.core.model.ChannelItem
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.core.net.HttpClient
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class V101CoreTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun stubHttp(handler: (url: String, body: String) -> Pair<Int, String>): HttpClient {
        val http = HttpClient()
        val client = http.apiClient.newBuilder().addInterceptor { chain ->
            val req = chain.request()
            val buf = okio.Buffer()
            req.body?.writeTo(buf)
            val (code, text) = handler(req.url.toString(), buf.readUtf8())
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("OK")
                .body(text.toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        HttpClient::class.java.getDeclaredField("apiClient").apply { isAccessible = true }.set(http, client)
        return http
    }

    private fun fakeStore(initial: String?): SecureStore = object : SecureStore {
        private var v: String? = initial
        override fun read(): String? = v
        override fun write(value: String?) { v = value }
    }

    @Test
    fun itemParser_shelvesExtractsTvSectionListAndAvoidsDuplicates() {
        val payload = """
        {
          "contents": {
            "sectionListRenderer": {
              "contents": [
                {
                  "shelfRenderer": {
                    "title": {"simpleText": "Recommended"},
                    "content": {
                      "horizontalListRenderer": {
                        "items": [
                          {
                            "tileRenderer": {
                              "contentId": "vid00000001",
                              "contentType": "TILE_CONTENT_TYPE_VIDEO",
                              "header": {"tileHeaderRenderer": {"thumbnail": {"thumbnails": [{"url": "https://i.ytimg.com/vi/vid00000001/hqdefault.jpg", "width": 480}]}}},
                              "metadata": {"tileMetadataRenderer": {"title": {"simpleText": "TV Shelf Video"}}}
                            }
                          }
                        ]
                      }
                    }
                  }
                },
                {
                  "gridRenderer": {
                    "header": {"gridHeaderRenderer": {"title": {"simpleText": "Grid Shelf"}}},
                    "items": [
                      {"videoRenderer": {"videoId": "vid00000002", "title": {"simpleText": "Grid Item"}}}
                    ]
                  }
                },
                {
                  "itemSectionRenderer": {
                    "contents": [
                      {
                        "shelfRenderer": {
                          "title": {"simpleText": "Section Shelf"},
                          "content": {
                            "horizontalListRenderer": {
                              "items": [
                                {"videoRenderer": {"videoId": "vid00000003", "title": {"simpleText": "Nested Item"}}}
                              ]
                            }
                          }
                        }
                      }
                    ]
                  }
                }
              ]
            }
          }
        }
        """.trimIndent()
        val (_, shelves) = ItemParser.shelves(json.parseToJsonElement(payload))
        // Direct shelfRenderer + gridRenderer + nested itemSectionRenderer shelfRenderer (no duplicate horizontalList inside shelfRenderer!)
        val titles = shelves.map { it.title }
        assertTrue(titles.contains("Recommended"))
        assertTrue(titles.contains("Grid Shelf"))
        assertTrue(titles.contains("Section Shelf"))
        assertEquals(1, titles.count { it == "Section Shelf" })
        assertEquals(1, titles.count { it == "Recommended" })
    }

    @Test
    fun itemParser_extractsInlineAvatarsAndResumePercent() {
        val lockupJson = """
        {
          "lockupViewModel": {
            "contentId": "vid00000010",
            "contentType": "LOCKUP_CONTENT_TYPE_VIDEO",
            "contentImage": {
              "thumbnailViewModel": {
                "image": {"sources": [{"url": "https://i.ytimg.com/vi/vid00000010/hqdefault.jpg", "width": 480}]},
                "overlays": [{"thumbnailOverlayProgressBarViewModel": {"startPercent": 42}}]
              }
            },
            "metadata": {
              "lockupMetadataViewModel": {
                "title": {"content": "Lockup Resume"},
                "image": {
                  "avatarStackViewModel": {
                    "avatars": [
                      {"avatarViewModel": {"image": {"sources": [{"url": "https://yt3.ggpht.com/abc=s900", "width": 900}]}}}
                    ]
                  }
                },
                "metadata": {"contentMetadataViewModel": {"metadataRows": [{"metadataParts": [{"text": {"content": "Test Channel"}}]}]}}
              }
            }
          }
        }
        """.trimIndent()
        val lockupItem = ItemParser.collect(json.parseToJsonElement(lockupJson)).items.single() as VideoItem
        assertEquals("https://yt3.ggpht.com/abc=s240", lockupItem.channelAvatar)
        assertEquals(0.42f, lockupItem.resumePercent, 0.001f)

        val tileJson = """
        {
          "tileRenderer": {
            "contentId": "vid00000011",
            "contentType": "TILE_CONTENT_TYPE_VIDEO",
            "header": {
              "tileHeaderRenderer": {
                "channelThumbnail": {"thumbnails": [{"url": "https://yt3.ggpht.com/tile=s88", "width": 88}]},
                "thumbnailOverlays": [{"thumbnailOverlayResumePlaybackRenderer": {"percentDurationWatched": 75}}]
              }
            },
            "metadata": {"tileMetadataRenderer": {"title": {"simpleText": "Tile Resume"}}}
          }
        }
        """.trimIndent()
        val tileItem = ItemParser.collect(json.parseToJsonElement(tileJson)).items.single() as VideoItem
        assertEquals("https://yt3.ggpht.com/tile=s88", tileItem.channelAvatar)
        assertEquals(0.75f, tileItem.resumePercent, 0.001f)

        val compactChannel = """
        {
          "compactChannelRenderer": {
            "channelId": "UC0000000000000000000001",
            "title": {"simpleText": "Compact Ch"},
            "thumbnail": {"thumbnails": [{"url": "https://yt3.ggpht.com/ch=s88", "width": 88}]}
          }
        }
        """.trimIndent()
        val ch = ItemParser.collect(json.parseToJsonElement(compactChannel)).items.single() as ChannelItem
        assertEquals("UC0000000000000000000001", ch.id)
        assertEquals("https://yt3.ggpht.com/ch=s88", ch.avatar)
    }

    @Test
    fun channelAvatarCache_dedupsInFlightCachesMissesAndEnforcesLru() = runTest {
        val calls = AtomicInteger(0)
        var now = 1_000_000L
        val cache = ChannelAvatarCache(
            lookupById = { id ->
                calls.incrementAndGet()
                delay(20)
                if (id == "UCmiss000000000000000001") null else "https://yt3.ggpht.com/$id=s88"
            },
            lookupByName = { name ->
                calls.incrementAndGet()
                "UCname000000000000000001" to "https://yt3.ggpht.com/$name=s88"
            },
            maxEntries = 3,
            missTtlMs = 60_000L,
            nowMs = { now },
        )

        // Concurrent lookups for same channel ID -> single call
        val results = (1..5).map { async { cache.lookup("UCsame000000000000000001") } }.awaitAll()
        assertEquals(1, calls.get())
        assertTrue(results.all { it == "https://yt3.ggpht.com/UCsame000000000000000001=s88" })

        // Miss caching within TTL, retry after TTL expires
        assertNull(cache.lookup("UCmiss000000000000000001"))
        val afterFirstMiss = calls.get()
        assertNull(cache.lookup("UCmiss000000000000000001"))
        assertEquals(afterFirstMiss, calls.get())
        now += 61_000L
        assertNull(cache.lookup("UCmiss000000000000000001"))
        assertEquals(afterFirstMiss + 1, calls.get())

        // fillAvatars fills by channel name and assigns channelId
        val filled = cache.fillAvatars(listOf(VideoItem(id = "v1", title = "T", channelName = "Fireship")))
        assertEquals("UCname000000000000000001", filled.single().channelId)
        assertEquals("https://yt3.ggpht.com/Fireship=s88", filled.single().channelAvatar)

        // LRU eviction (maxEntries = 3)
        cache.lookup("UClru0000000000000000001")
        cache.lookup("UClru0000000000000000002")
        cache.lookup("UClru0000000000000000003")
        assertNull(cache.get("UCsame000000000000000001"))
    }

    @Test
    fun innerTube_browseExploreMultiShelfVietnameseAndPagination() = runTest {
        val http = stubHttp { url, body ->
            when {
                url.contains("reel_item_watch") -> 200 to """{"replacementEndpoint":{"reelWatchEndpoint":{"videoId":"short000001"}},"sequenceContinuation":"seq1"}"""
                url.contains("reel_watch_sequence") -> 200 to """{"entries":[{"command":{"reelWatchEndpoint":{"videoId":"short000002"}}}]}"""
                body.contains("FEwhat_to_watch") -> 200 to """{"contents":{}}"""
                else -> {
                    val id = Regex(""""browseId":"([^"]+)"""").find(body)?.groupValues?.get(1) ?: "UCx"
                    val vid = "v_${id.takeLast(6)}000"
                    200 to """
                    {"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"selected":true,"content":{
                      "richGridRenderer":{"contents":[{"videoRenderer":{"videoId":"$vid","title":{"simpleText":"Video $id"}}}]}
                    }}}]}}}
                    """.trimIndent()
                }
            }
        }
        val it = InnerTube(http, language = "vi", region = "VN")
        val page1 = it.browseHome()
        assertEquals("Tất cả", page1.chips.first().label)
        assertEquals(InnerTube.EXPLORE_ALL_TOKEN, page1.chips.first().token)
        assertEquals(listOf("Âm nhạc", "Shorts", "Trò chơi", "Tin tức", "Thể thao", "Trực tiếp"), page1.shelves.map { it.title })
        assertEquals("explore:5", page1.continuation)

        val page2 = it.browseHome(continuation = page1.continuation)
        assertEquals(listOf("Thời trang & Làm đẹp", "Học tập"), page2.shelves.map { it.title })
        assertNull(page2.continuation)
    }

    @Test
    fun account_subscriptionsFeedHistoryResumeAndPlaylists() = runTest {
        val sessionJson = """{"accessToken":"tok","refreshToken":"ref","expiresAt":${System.currentTimeMillis() + 3600_000},"account":{"name":"Test"}}"""
        val http = stubHttp { _, body ->
            when {
                body.contains("FEsubscriptions") -> 200 to """
                {
                  "contents": {
                    "twoColumnBrowseResultsRenderer": {
                      "tabs": [
                        {
                          "pivotTabRenderer": {
                            "title": {"simpleText": "SubChan"},
                            "endpoint": {"browseEndpoint": {"browseId": "UCsub0000000000000000001"}},
                            "thumbnail": {"thumbnails": [{"url": "https://yt3.ggpht.com/sub=s88", "width": 88}]}
                          }
                        }
                      ]
                    },
                    "sectionListRenderer": {
                      "contents": [
                        {
                          "tileRenderer": {
                            "contentId": "subvid00001",
                            "contentType": "TILE_CONTENT_TYPE_VIDEO",
                            "metadata": {"tileMetadataRenderer": {"title": {"simpleText": "Sub Upload"}}},
                            "header": {"tileHeaderRenderer": {"thumbnail": {"thumbnails": [{"url": "https://i.ytimg.com/vi/subvid00001/hqdefault.jpg"}]}}}
                          }
                        },
                        {"continuationItemRenderer": {"continuationEndpoint": {"continuationCommand": {"token": "sub_next"}}}}
                      ]
                    }
                  }
                }
                """.trimIndent()
                body.contains("FEplaylist_aggregation") -> 200 to """
                {
                  "contents": {
                    "tileRenderer": {
                      "contentId": "WL",
                      "contentType": "TILE_CONTENT_TYPE_PLAYLIST",
                      "metadata": {"tileMetadataRenderer": {"title": {"simpleText": "Watch later"}, "lines": [{"lineRenderer": {"items": [{"lineItemRenderer": {"text": {"simpleText": "12 videos"}}}]}}]}},
                      "header": {"tileHeaderRenderer": {"thumbnail": {"thumbnails": [{"url": "https://i.ytimg.com/vi/a/hqdefault.jpg"}]}}}
                    }
                  }
                }
                """.trimIndent()
                body.contains("FEhistory") -> 200 to """
                {
                  "contents": {
                    "tileRenderer": {
                      "contentId": "hist0000001",
                      "contentType": "TILE_CONTENT_TYPE_VIDEO",
                      "header": {
                        "tileHeaderRenderer": {
                          "channelThumbnail": {"thumbnails": [{"url": "https://yt3.ggpht.com/h=s88", "width": 88}]},
                          "thumbnailOverlays": [{"thumbnailOverlayResumePlaybackRenderer": {"percentDurationWatched": 60}}]
                        }
                      },
                      "metadata": {"tileMetadataRenderer": {"title": {"simpleText": "Watched One"}}}
                    },
                    "continuationItemRenderer": {"continuationEndpoint": {"continuationCommand": {"token": "hist_next"}}}
                  }
                }
                """.trimIndent()
                else -> 200 to "{}"
            }
        }
        val it = InnerTube(http)
        val acc = AccountRepository(fakeStore(sessionJson), it, http)

        val channels = acc.subscribedChannels()
        assertEquals(1, channels.size)
        assertEquals("UCsub0000000000000000001", channels.single().id)
        assertEquals("SubChan", channels.single().name)

        val subFeed = acc.subscriptionsFeed()
        assertEquals(1, subFeed.items.size)
        assertEquals("subvid00001", subFeed.items.single().id)
        assertEquals("sub_next", subFeed.continuation)

        val playlists = acc.playlists()
        assertEquals(1, playlists.size)
        assertEquals("WL", playlists.single().id)
        assertEquals("Watch later", playlists.single().name)
        assertEquals(12L, playlists.single().count)

        val history = acc.watchHistoryPage()
        assertEquals(1, history.items.size)
        assertEquals(0.6f, history.items.single().resumePercent, 0.001f)
        assertEquals("https://yt3.ggpht.com/h=s88", history.items.single().channelAvatar)
        assertEquals("hist_next", history.continuation)

        // Direct InnerTube auth check
        assertNotNull(it.browseHistoryPage(InnerTubeAuth.Bearer("tok")).continuation)
    }
}
