package com.mytube.tv.core.innertube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Ad renderer & marker filtering ported from Stream-Tube-Desktop `src/api/json.rs`.
 * Blocks all 20 known InnerTube ad renderers plus embedded ad metadata markers/badges.
 */
object AdFilter {
    /** Exact 20 ad-only renderers from Stream-Tube-Desktop. */
    val AD_RENDERERS: Set<String> = linkedSetOf(
        "adSlotRenderer",
        "inFeedAdLayoutRenderer",
        "adSlotAndLayoutMetadata",
        "promotedVideoRenderer",
        "compactPromotedVideoRenderer",
        "promotedSparklesWebRenderer",
        "promotedSparklesTextSearchRenderer",
        "searchPyvRenderer",
        "bannerPromoRenderer",
        "statementBannerRenderer",
        "brandVideoShelfRenderer",
        "brandVideoSingletonRenderer",
        "videoMastheadAdV3Renderer",
        "mastheadAdV4Renderer",
        "primetimePromoRenderer",
        "playerLegacyDesktopWatchAdsRenderer",
        "adBreakServiceRenderer",
        "displayAdRenderer",
        "actionCompanionAdRenderer",
        "feedAdMetadataViewModel",
    )

    /** Exact ad markers carried on regular video renderers/lockups. */
    val AD_MARKERS: Set<String> = linkedSetOf(
        "adSlotLoggingData",
        "adLayoutLoggingData",
        "adClientParams",
        "adVideoId",
        "promotedVideoRenderer",
    )

    private val AD_BADGE_STYLES = setOf(
        "BADGE_STYLE_TYPE_AD",
        "BADGE_STYLE_TYPE_AD_INFO",
    )

    private val MEMBERS_BADGE_STYLES = setOf(
        "BADGE_MEMBERS_ONLY",
        "BADGE_STYLE_TYPE_MEMBERS_ONLY",
    )

    fun isAdRendererKey(key: String): Boolean = key in AD_RENDERERS

    /** Returns true if any subtree contains an ad renderer, ad marker, or ad badge. */
    fun isAd(element: JsonElement?): Boolean {
        if (element == null) return false
        return when (element) {
            is JsonObject -> element.entries.any { (k, v) ->
                k in AD_MARKERS ||
                    k in AD_RENDERERS ||
                    ((k == "style" || k == "badgeStyle") && (v as? JsonPrimitive)?.content in AD_BADGE_STYLES) ||
                    (k == "iconType" && (v as? JsonPrimitive)?.content == "AD_BADGE") ||
                    isAd(v)
            }
            is JsonArray -> element.any(::isAd)
            else -> false
        }
    }

    /** Returns true if a renderer carries a "Members only" badge. */
    fun isMembersOnly(element: JsonElement?): Boolean {
        if (element == null) return false
        return when (element) {
            is JsonObject -> element.entries.any { (k, v) ->
                ((k == "style" || k == "badgeStyle") && (v as? JsonPrimitive)?.content in MEMBERS_BADGE_STYLES) ||
                    isMembersOnly(v)
            }
            is JsonArray -> element.any(::isMembersOnly)
            else -> false
        }
    }

    /** Strips internal newlines and collapses whitespace for single-line titles/channel names. */
    fun oneLine(text: String): String {
        if (text.none { it == '\n' || it == '\r' || it == '\u2028' || it == '\u2029' } && text.trim().length == text.length) {
            return text
        }
        return text.split('\n', '\r', '\u2028', '\u2029')
            .map(String::trim)
            .filter(String::isNotEmpty)
            .joinToString(" ")
    }
}
