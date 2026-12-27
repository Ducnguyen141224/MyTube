package com.mytube.tv.core

import com.mytube.tv.core.model.SponsorCategory
import com.mytube.tv.core.services.ChannelRssClient
import com.mytube.tv.core.services.DeArrowClient
import com.mytube.tv.core.services.ReturnYouTubeDislikeClient
import com.mytube.tv.core.services.SponsorBlockClient
import com.mytube.tv.core.services.sha256Prefix4
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServicesTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun sponsorBlockHasAll11CategoriesAndParsesSegments() {
        assertEquals(11, SponsorCategory.entries.size)
        assertEquals(4, sha256Prefix4("dQw4w9WgXcQ").length)
        val payload = """
            [
              {
                "videoID": "dQw4w9WgXcQ",
                "segments": [
                  {"category": "outro", "actionType": "skip", "segment": [200.5, 212.0], "UUID": "u2"},
                  {"category": "sponsor", "actionType": "skip", "segment": [10.0, 25.2], "UUID": "u1"},
                  {"category": "hook", "actionType": "skip", "segment": [0.0, 4.5], "UUID": "u0"},
                  {"category": "exclusive_access", "actionType": "full", "segment": [0.0, 0.0], "UUID": "u3"}
                ]
              },
              {"videoID": "otherVideo1", "segments": [{"category": "sponsor", "actionType": "skip", "segment": [1.0, 2.0], "UUID": "ux"}]}
            ]
        """.trimIndent()
        val parsed = SponsorBlockClient.parseSegments(payload, "dQw4w9WgXcQ")
        assertEquals(4, parsed.size)
        assertEquals(SponsorCategory.HOOK, parsed[0].category)
        assertEquals(10_000L, parsed[2].startMs)
        assertTrue(parsed[1].isFullVideo)
        assertEquals(36, SponsorBlockClient.newUserId().length)
    }

    @Test
    fun deArrowPrefersLockedThenVotesAndSkipsOriginalOrSubSecond() {
        val lockedJson = json.parseToJsonElement(
            """{"thumbnails":[{"timestamp":12.0,"votes":5,"locked":false},{"timestamp":45.12,"votes":1,"locked":true}]}""",
        ).jsonObject
        assertEquals(45.12, DeArrowClient.selectThumbnailTime(lockedJson)!!, 0.001)

        val origWin = json.parseToJsonElement(
            """{"thumbnails":[{"original":true,"votes":4,"locked":true},{"timestamp":30.0,"votes":1}]}""",
        ).jsonObject
        assertNull(DeArrowClient.selectThumbnailTime(origWin))

        val randomFallback = json.parseToJsonElement(
            """{"thumbnails":[{"timestamp":0.5,"votes":2}],"randomTime":0.25,"videoDuration":200.0}""",
        ).jsonObject
        assertEquals(50.0, DeArrowClient.selectThumbnailTime(randomFallback)!!, 0.001)

        val branding = DeArrowClient.parseBranding(
            """{"abc12345678":{"titles":[{"title":">Clear Title","votes":3}],"thumbnails":[{"timestamp":22.0,"votes":1}]}}""",
            "abc12345678",
        )
        assertEquals("Clear Title", branding.title)
        assertTrue(branding.thumbnailUrl!!.contains("time=22.0"))
    }

    @Test
    fun rydRejectsAllZeroAndParsesCounts() {
        assertNull(ReturnYouTubeDislikeClient.parseVotes("""{"likes":0,"dislikes":0,"viewCount":0,"rating":0}"""))
        val votes = ReturnYouTubeDislikeClient.parseVotes("""{"likes":1200,"dislikes":35,"viewCount":50000,"rating":4.88}""")!!
        assertEquals(1200L, votes.likes)
        assertEquals(35L, votes.dislikes)
    }

    @Test
    fun parsesChannelRssFeed() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns:media="http://search.yahoo.com/mrss/" xmlns="http://www.w3.org/2005/Atom">
              <title>Test Channel</title>
              <entry>
                <yt:videoId>vid12345678</yt:videoId>
                <title>Upload One</title>
                <link rel="alternate" href="https://www.youtube.com/shorts/vid12345678"/>
                <published>2025-12-01T10:00:00+00:00</published>
                <media:group><media:statistics views="12345"/></media:group>
              </entry>
            </feed>
        """.trimIndent()
        val (name, items) = ChannelRssClient.parse(xml, "UC1234567890123456789012")
        assertEquals("Test Channel", name)
        assertEquals(1, items.size)
        assertEquals("vid12345678", items[0].id)
        assertEquals(12345L, items[0].viewCount)
        assertTrue(items[0].isShort)
    }
}
