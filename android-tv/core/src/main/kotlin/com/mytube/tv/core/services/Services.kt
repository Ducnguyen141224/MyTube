package com.mytube.tv.core.services

import com.mytube.tv.core.innertube.LocaleParser
import com.mytube.tv.core.model.DeArrowBranding
import com.mytube.tv.core.model.DislikeInfo
import com.mytube.tv.core.model.SponsorCategory
import com.mytube.tv.core.model.SponsorSegment
import com.mytube.tv.core.model.SponsorUserInfo
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.core.net.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.OffsetDateTime
import java.util.concurrent.ConcurrentHashMap
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

internal fun sha256Hex(input: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(input.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

internal fun sha256Prefix4(videoId: String): String = sha256Hex(videoId).take(4)

private val servicesJson = Json { ignoreUnknownKeys = true; isLenient = true }

/** SponsorBlock client covering all 11 categories with SHA-256 4-hex prefix privacy. */
class SponsorBlockClient(private val http: HttpClient) {
    private val cache = ConcurrentHashMap<String, List<SponsorSegment>>()

    suspend fun segments(
        videoId: String,
        server: String = DEFAULT_SERVER,
        categories: List<SponsorCategory> = SponsorCategory.entries,
    ): List<SponsorSegment> = withContext(Dispatchers.IO) {
        if (categories.isEmpty()) return@withContext emptyList()
        cache[videoId]?.let { return@withContext it }
        val catsJson = categories.joinToString(",", "[", "]") { "\"${it.key}\"" }
        val url = "${server.trimEnd('/')}/api/skipSegments/${sha256Prefix4(videoId)}" +
            "?categories=${HttpClient.urlencode(catsJson)}" +
            "&actionTypes=${HttpClient.urlencode("""["skip","mute","poi","full"]""")}"
        val (status, body) = http.getTextOrNull(url, mapOf("User-Agent" to "MyTube-AndroidTV"))
        if (status == 404) return@withContext emptyList<SponsorSegment>().also { cache[videoId] = it }
        if (status >= 400) return@withContext emptyList()
        val parsed = parseSegments(body, videoId)
        cache[videoId] = parsed
        parsed
    }

    suspend fun reportViewed(uuid: String, server: String = DEFAULT_SERVER) = withContext(Dispatchers.IO) {
        runCatching {
            val url = "${server.trimEnd('/')}/api/viewedVideoSponsorTime?UUID=${HttpClient.urlencode(uuid)}"
            http.postJson(url, "{}", mapOf("User-Agent" to "MyTube-AndroidTV"))
        }
    }

    suspend fun vote(uuid: String, userId: String, upvote: Boolean, server: String = DEFAULT_SERVER): Boolean =
        withContext(Dispatchers.IO) {
            val type = if (upvote) 1 else 0
            val url = "${server.trimEnd('/')}/api/voteOnSponsorTime?UUID=${HttpClient.urlencode(uuid)}" +
                "&userID=${HttpClient.urlencode(userId)}&type=$type"
            val (status, _) = runCatching {
                http.postJson(url, "{}", mapOf("User-Agent" to "MyTube-AndroidTV"))
            }.getOrNull() ?: return@withContext false
            status in 200..299
        }

    suspend fun userInfo(privateUserId: String, server: String = DEFAULT_SERVER): SponsorUserInfo =
        withContext(Dispatchers.IO) {
            val url = "${server.trimEnd('/')}/api/userInfo?userID=${HttpClient.urlencode(privateUserId)}"
            val (status, body) = http.getTextOrNull(url, mapOf("User-Agent" to "MyTube-AndroidTV"))
            if (status == 404) return@withContext SponsorUserInfo()
            if (status >= 400) error("SponsorBlock returned HTTP $status")
            parseUserInfo(body)
        }

    fun clearCache() = cache.clear()

    companion object {
        const val DEFAULT_SERVER = "https://sponsor.ajay.app"

        internal fun parseSegments(jsonText: String, videoId: String): List<SponsorSegment> {
            val arr = runCatching { servicesJson.parseToJsonElement(jsonText) as? JsonArray }.getOrNull() ?: return emptyList()
            val out = ArrayList<SponsorSegment>()
            for (el in arr) {
                val obj = el as? JsonObject ?: continue
                if (obj["videoID"]?.jsonPrimitive?.contentOrNull != videoId) continue
                val segs = obj["segments"] as? JsonArray ?: continue
                for (s in segs) {
                    val so = s as? JsonObject ?: continue
                    val cat = SponsorCategory.of(so["category"]?.jsonPrimitive?.contentOrNull.orEmpty()) ?: continue
                    val times = so["segment"] as? JsonArray ?: continue
                    val startSec = times.getOrNull(0)?.jsonPrimitive?.doubleOrNull ?: continue
                    val endSec = times.getOrNull(1)?.jsonPrimitive?.doubleOrNull ?: startSec
                    val uuid = so["UUID"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val action = so["actionType"]?.jsonPrimitive?.contentOrNull ?: "skip"
                    out += SponsorSegment(
                        uuid = uuid,
                        category = cat,
                        actionType = action,
                        startMs = (startSec * 1000.0).toLong().coerceAtLeast(0L),
                        endMs = (endSec * 1000.0).toLong().coerceAtLeast(0L),
                    )
                }
            }
            return out.sortedBy { it.startMs }
        }

        internal fun parseUserInfo(jsonText: String): SponsorUserInfo {
            val v = servicesJson.parseToJsonElement(jsonText).jsonObject
            val name = v["userName"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val publicId = v["userID"]?.jsonPrimitive?.contentOrNull.orEmpty()
            return SponsorUserInfo(
                userName = if (name == publicId) "" else name,
                segments = v["segmentCount"]?.jsonPrimitive?.longOrNull ?: 0L,
                views = v["viewCount"]?.jsonPrimitive?.longOrNull ?: 0L,
                minutesSaved = v["minutesSaved"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                reputation = v["reputation"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                warnings = v["warnings"]?.jsonPrimitive?.longOrNull ?: 0L,
                vip = v["vip"]?.jsonPrimitive?.booleanOrNull ?: false,
            )
        }

        fun newUserId(): String {
            val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
            val rnd = SecureRandom()
            return buildString(36) { repeat(36) { append(chars[rnd.nextInt(chars.length)]) } }
        }
    }
}

/** DeArrow client with SHA-256 4-hex prefix privacy and bounded 4000-entry cache. */
class DeArrowClient(private val http: HttpClient) {
    private val cache = ConcurrentHashMap<String, DeArrowBranding>()

    fun cached(videoId: String): DeArrowBranding? = cache[videoId]

    suspend fun branding(
        videoId: String,
        server: String = DEFAULT_SERVER,
        thumbServer: String = DEFAULT_THUMB_SERVER,
    ): DeArrowBranding = withContext(Dispatchers.IO) {
        cache[videoId]?.let { return@withContext it }
        val url = "${server.trimEnd('/')}/api/branding/${sha256Prefix4(videoId)}"
        val (status, body) = runCatching { http.getTextOrNull(url) }.getOrNull() ?: return@withContext DeArrowBranding()
        val result = if (status == 200) parseBranding(body, videoId, thumbServer) else DeArrowBranding()
        if (cache.size > 4000) cache.clear()
        cache[videoId] = result
        result
    }

    companion object {
        const val DEFAULT_SERVER = "https://sponsor.ajay.app"
        const val DEFAULT_THUMB_SERVER = "https://dearrow-thumb.ajay.app"

        fun thumbnailUrl(videoId: String, timeSec: Double, thumbServer: String = DEFAULT_THUMB_SERVER): String =
            "${thumbServer.trimEnd('/')}/api/v1/getThumbnail?videoID=${HttpClient.urlencode(videoId)}&time=$timeSec"

        internal fun parseBranding(jsonText: String, videoId: String, thumbServer: String = DEFAULT_THUMB_SERVER): DeArrowBranding {
            val root = runCatching { servicesJson.parseToJsonElement(jsonText) as? JsonObject }.getOrNull()
                ?: return DeArrowBranding()
            val entry = root[videoId] as? JsonObject ?: return DeArrowBranding()
            val title = (entry["titles"] as? JsonArray)?.firstOrNull { el ->
                val o = el as? JsonObject ?: return@firstOrNull false
                val orig = o["original"]?.jsonPrimitive?.booleanOrNull ?: false
                val locked = o["locked"]?.jsonPrimitive?.booleanOrNull ?: false
                val votes = o["votes"]?.jsonPrimitive?.longOrNull ?: 0L
                !orig && (locked || votes >= 0L)
            }?.jsonObject?.get("title")?.jsonPrimitive?.contentOrNull?.replace(">", "")?.trim()

            val thumbTime = selectThumbnailTime(entry)
            val thumbUrl = thumbTime?.let { thumbnailUrl(videoId, it, thumbServer) }
            return DeArrowBranding(title = title?.takeIf { it.isNotEmpty() }, thumbnailTime = thumbTime, thumbnailUrl = thumbUrl)
        }

        internal fun selectThumbnailTime(entry: JsonObject): Double? {
            val ranked = (entry["thumbnails"] as? JsonArray).orEmpty()
                .mapNotNull { it as? JsonObject }
                .filter { o ->
                    val locked = o["locked"]?.jsonPrimitive?.booleanOrNull ?: false
                    val votes = o["votes"]?.jsonPrimitive?.longOrNull ?: 0L
                    votes >= 0L || locked
                }
                .sortedWith(
                    compareByDescending<JsonObject> { it["locked"]?.jsonPrimitive?.booleanOrNull ?: false }
                        .thenByDescending { it["votes"]?.jsonPrimitive?.longOrNull ?: 0L },
                )
            if (ranked.firstOrNull()?.get("original")?.jsonPrimitive?.booleanOrNull == true) {
                return null
            }
            fun usable(t: Double) = t.isFinite() && t >= 1.0
            ranked.firstOrNull { (it["original"]?.jsonPrimitive?.booleanOrNull ?: false).not() }
                ?.let { o -> o["timestamp"]?.jsonPrimitive?.doubleOrNull?.takeIf(::usable)?.let { return it } }
            val randomTime = entry["randomTime"]?.jsonPrimitive?.doubleOrNull ?: return null
            val duration = entry["videoDuration"]?.jsonPrimitive?.doubleOrNull ?: return null
            return (randomTime * duration).takeIf(::usable)
        }
    }
}

/** Return YouTube Dislike client; treats all-zero responses as "no data yet". */
class ReturnYouTubeDislikeClient(private val http: HttpClient) {
    private val cache = ConcurrentHashMap<String, DislikeInfo>()

    suspend fun votes(videoId: String): DislikeInfo? = withContext(Dispatchers.IO) {
        cache[videoId]?.let { return@withContext it }
        val (status, body) = runCatching {
            http.getTextOrNull("https://returnyoutubedislikeapi.com/votes?videoId=${HttpClient.urlencode(videoId)}")
        }.getOrNull() ?: return@withContext null
        if (status != 200) return@withContext null
        val info = parseVotes(body) ?: return@withContext null
        if (cache.size > 1000) cache.clear()
        cache[videoId] = info
        info
    }

    companion object {
        internal fun parseVotes(jsonText: String): DislikeInfo? {
            val v = runCatching { servicesJson.parseToJsonElement(jsonText) as? JsonObject }.getOrNull() ?: return null
            val likes = v["likes"]?.jsonPrimitive?.longOrNull ?: 0L
            val dislikes = v["dislikes"]?.jsonPrimitive?.longOrNull ?: 0L
            val views = v["viewCount"]?.jsonPrimitive?.longOrNull ?: 0L
            val rating = v["rating"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            if (likes == 0L && dislikes == 0L && views == 0L) return null
            return DislikeInfo(likes = likes, dislikes = dislikes, views = views, rating = rating)
        }
    }
}

/** Pure-JVM XXE-safe YouTube Channel RSS feed fetcher. */
class ChannelRssClient(private val http: HttpClient) {
    suspend fun fetch(channelId: String): Pair<String, List<VideoItem>> = withContext(Dispatchers.IO) {
        val url = "https://www.youtube.com/feeds/videos.xml?channel_id=${HttpClient.urlencode(channelId)}"
        val xml = http.getText(url)
        parse(xml, channelId)
    }

    companion object {
        internal fun parse(xml: String, channelId: String): Pair<String, List<VideoItem>> {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                setFeature("http://xml.org/sax/features/external-general-entities", false)
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            }
            val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
            val root = doc.documentElement
            val channelName = root.getElementsByTagName("title").item(0)?.textContent?.trim().orEmpty()
            val entries = root.getElementsByTagName("entry")
            val out = ArrayList<VideoItem>(entries.length)
            for (i in 0 until entries.length) {
                val entry = entries.item(i) as? Element ?: continue
                val id = childText(entry, "videoId")?.takeIf { it.isNotBlank() } ?: continue
                val title = childText(entry, "title").orEmpty()
                val published = childText(entry, "published")?.let {
                    runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
                }
                val stats = entry.getElementsByTagNameNS("*", "statistics").item(0) as? Element
                val views = stats?.getAttribute("views")?.toLongOrNull() ?: -1L
                val link = (entry.getElementsByTagName("link").item(0) as? Element)?.getAttribute("href").orEmpty()
                out += VideoItem(
                    id = id,
                    title = title,
                    channelName = channelName,
                    channelId = channelId,
                    channelUrl = "https://www.youtube.com/channel/$channelId",
                    thumbnail = "https://i.ytimg.com/vi/$id/mqdefault.jpg",
                    viewCount = views,
                    viewCountText = views.takeIf { it >= 0 }?.let { "${LocaleParser.compactNumber(it)} views" },
                    uploadedAt = published,
                    uploadedText = published?.let { LocaleParser.relativeFromTs(it) },
                    isShort = link.contains("/shorts/"),
                )
            }
            return channelName to out
        }

        private fun childText(parent: Element, localName: String): String? {
            val nodes = parent.childNodes
            for (i in 0 until nodes.length) {
                val n = nodes.item(i)
                val name = n.localName ?: n.nodeName.substringAfter(':')
                if (name == localName) return n.textContent
            }
            return null
        }
    }
}
