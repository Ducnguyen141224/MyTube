package com.mytube.tv.core

import com.mytube.tv.core.innertube.AdFilter
import com.mytube.tv.core.innertube.ItemParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdFilterTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun blocksAll20AdRenderers() {
        assertEquals(20, AdFilter.AD_RENDERERS.size)
        for (renderer in AdFilter.AD_RENDERERS) {
            val payload = """{"$renderer":{"videoId":"ad123456789","title":{"simpleText":"Buy now"}}}"""
            val el = json.parseToJsonElement(payload)
            assertTrue("Expected renderer $renderer to be blocked", AdFilter.isAd(el))
            assertTrue("Expected key $renderer to be flagged", AdFilter.isAdRendererKey(renderer))
        }
    }

    @Test
    fun blocksEmbeddedAdMarkersAndBadges() {
        for (marker in AdFilter.AD_MARKERS) {
            val el = json.parseToJsonElement("""{"videoRenderer":{"videoId":"abcdefghijk","$marker":{}}}""")
            assertTrue("Expected marker $marker to be flagged as ad", AdFilter.isAd(el))
        }
        assertTrue(AdFilter.isAd(json.parseToJsonElement("""{"badges":[{"metadataBadgeRenderer":{"style":"BADGE_STYLE_TYPE_AD"}}]}""")))
        assertTrue(AdFilter.isAd(json.parseToJsonElement("""{"icon":{"iconType":"AD_BADGE"}}""")))
        assertTrue(AdFilter.isAd(json.parseToJsonElement("""{"badgeStyle":"BADGE_STYLE_TYPE_AD_INFO"}""")))
    }

    @Test
    fun keepsOrganicVideosAndStripsAdSlotsInItemParser() {
        val response = json.parseToJsonElement(
            """
            {
              "contents": [
                {"adSlotRenderer":{"adSlotMetadata":{"adSlotId":"slot1"},"fulfillmentContent":{"videoRenderer":{"videoId":"ADVIDEO0001","title":{"simpleText":"Sponsored"}}}}},
                {"videoRenderer":{"videoId":"REALVID0001","title":{"simpleText":"Normal Video\nExtra Line"},"ownerText":{"runs":[{"text":"Good Channel"}]}}},
                {"videoRenderer":{"videoId":"ADVIDEO0002","adClientParams":{},"title":{"simpleText":"Sneaky Ad"}}}
              ]
            }
            """.trimIndent(),
        )
        val collected = ItemParser.collect(response)
        assertEquals(1, collected.items.size)
        val video = collected.items.single() as com.mytube.tv.core.model.VideoItem
        assertEquals("REALVID0001", video.id)
        assertEquals("Normal Video Extra Line", video.title)
        assertFalse(AdFilter.isAd(json.parseToJsonElement("""{"videoId":"REALVID0001","title":"Hello"}""").jsonObject))
    }

    @Test
    fun detectsMembersOnlyBadge() {
        assertTrue(AdFilter.isMembersOnly(json.parseToJsonElement("""{"badges":[{"badgeStyle":"BADGE_MEMBERS_ONLY"}]}""")))
        assertTrue(AdFilter.isMembersOnly(json.parseToJsonElement("""{"style":"BADGE_STYLE_TYPE_MEMBERS_ONLY"}""")))
        assertFalse(AdFilter.isMembersOnly(json.parseToJsonElement("""{"style":"BADGE_STYLE_TYPE_VERIFIED"}""")))
    }
}
