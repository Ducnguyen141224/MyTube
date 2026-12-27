package com.mytube.tv.core.backup

import androidx.room.withTransaction
import com.mytube.tv.core.db.AppDatabase
import com.mytube.tv.core.db.BlockedChannel
import com.mytube.tv.core.db.HistoryEntry
import com.mytube.tv.core.db.PlaylistEntity
import com.mytube.tv.core.db.PlaylistVideo
import com.mytube.tv.core.db.SavedPlaylist
import com.mytube.tv.core.db.SearchQuery
import com.mytube.tv.core.db.Subscription
import com.mytube.tv.core.prefs.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/** Subscription Import/Export formats: NewPipe JSON, Takeout CSV/JSON, OPML, FreeTube DB, MyTube FullBackup v1. */
object SubscriptionFormats {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val channelIdRegex = Regex("UC[0-9A-Za-z_-]{22}")

    enum class Format(val label: String) {
        NEWPIPE("NewPipe"),
        TAKEOUT("Google Takeout"),
        OPML("OPML"),
        FREETUBE("FreeTube"),
        MYTUBE("MyTube FullBackup v1"),
    }

    fun channelUrl(id: String): String = "https://www.youtube.com/channel/$id"

    private fun sub(id: String, name: String, avatar: String? = null): Subscription =
        Subscription(
            channelUrl = channelUrl(id),
            channelId = id,
            name = name.ifBlank { id },
            avatar = avatar?.takeIf { it.startsWith("http") },
        )

    fun detect(text: String): Format? {
        val t = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return when {
            t.startsWith("{") && (t.contains("\"mytube_backup\"") || t.contains("\"streamtube_backup\"")) -> Format.MYTUBE
            t.startsWith("{") && t.contains("\"subscriptions\"") && t.contains("\"service_id\"") -> Format.NEWPIPE
            t.startsWith("<") -> Format.OPML
            t.startsWith("[") && t.contains("\"snippet\"") && t.contains("\"channelId\"") -> Format.TAKEOUT
            t.startsWith("{") && t.contains("\"resourceId\"") && t.contains("\"channelId\"") -> Format.TAKEOUT
            t.startsWith("{") || t.startsWith("[") -> Format.FREETUBE
            channelIdRegex.containsMatchIn(t) -> Format.TAKEOUT
            else -> null
        }
    }

    fun parse(text: String, format: Format): List<Subscription> = when (format) {
        Format.NEWPIPE -> parseNewPipe(text)
        Format.TAKEOUT -> parseTakeout(text)
        Format.OPML -> parseOpml(text)
        Format.FREETUBE -> parseFreeTube(text)
        Format.MYTUBE -> FullBackup.parse(text).subscriptions.map { Subscription(it.url, it.id, it.name, it.avatar) }
    }.distinctBy { it.channelId }

    fun parseNewPipe(text: String): List<Subscription> {
        val root = json.parseToJsonElement(text).jsonObject
        return root["subscriptions"]?.jsonArray.orEmpty().mapNotNull { el ->
            val o = el.jsonObject
            if ((o["service_id"]?.jsonPrimitive?.longOrNull ?: 0L) != 0L) return@mapNotNull null
            val url = o["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val id = channelIdRegex.find(url)?.value ?: return@mapNotNull null
            sub(id, o["name"]?.jsonPrimitive?.contentOrNull.orEmpty())
        }
    }

    /** Handles both Takeout CSV (`Channel Id,Channel Url,Channel Title`) and Takeout JSON. */
    fun parseTakeout(text: String): List<Subscription> {
        val trimmed = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
            val out = ArrayList<Subscription>()
            fun visit(el: JsonElement) {
                when (el) {
                    is JsonArray -> el.forEach(::visit)
                    is JsonObject -> {
                        val snippet = el["snippet"] as? JsonObject
                        val resId = (snippet?.get("resourceId") ?: el["resourceId"]) as? JsonObject
                        val id = resId?.get("channelId")?.jsonPrimitive?.contentOrNull
                            ?.takeIf { channelIdRegex.matches(it) }
                        if (id != null) {
                            val title = snippet?.get("title")?.jsonPrimitive?.contentOrNull
                                ?: el["title"]?.jsonPrimitive?.contentOrNull
                                ?: id
                            out += sub(id, title)
                        } else {
                            el.values.forEach(::visit)
                        }
                    }
                    else -> Unit
                }
            }
            runCatching { visit(json.parseToJsonElement(trimmed)) }
            if (out.isNotEmpty()) return out
        }
        return text.lineSequence().mapNotNull { line ->
            val cols = splitCsv(line)
            val id = cols.firstNotNullOfOrNull { channelIdRegex.matchEntire(it.trim())?.value }
                ?: channelIdRegex.find(line)?.value
                ?: return@mapNotNull null
            val name = cols.getOrNull(2)?.trim().orEmpty()
            sub(id, name)
        }.toList()
    }

    private fun splitCsv(line: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> {
                    sb.append('"')
                    i++
                }
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> {
                    out += sb.toString()
                    sb.clear()
                }
                else -> sb.append(ch)
            }
            i++
        }
        out += sb.toString()
        return out
    }

    fun parseOpml(text: String): List<Subscription> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(text)))
        val outlines = doc.getElementsByTagName("outline")
        val out = ArrayList<Subscription>()
        for (i in 0 until outlines.length) {
            val el = outlines.item(i) as? Element ?: continue
            val xmlUrl = el.getAttribute("xmlUrl").ifBlank { el.getAttribute("htmlUrl") }
            val id = channelIdRegex.find(xmlUrl)?.value ?: continue
            val name = el.getAttribute("title").ifBlank { el.getAttribute("text") }
            out += sub(id, name)
        }
        return out
    }

    fun parseFreeTube(text: String): List<Subscription> {
        val objects = mutableListOf<JsonElement>()
        runCatching { objects += json.parseToJsonElement(text) }.onFailure {
            text.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                runCatching { objects += json.parseToJsonElement(line) }
            }
        }
        val out = mutableListOf<Subscription>()
        fun visit(e: JsonElement) {
            when (e) {
                is JsonArray -> e.forEach(::visit)
                is JsonObject -> {
                    val subs = e["subscriptions"] as? JsonArray
                    if (subs != null) {
                        for (s in subs) {
                            val o = s as? JsonObject ?: continue
                            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: continue
                            if (!channelIdRegex.matches(id)) continue
                            out += sub(id, o["name"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["thumbnail"]?.jsonPrimitive?.contentOrNull)
                        }
                    }
                }
                else -> Unit
            }
        }
        objects.forEach(::visit)
        return out
    }

    fun toNewPipe(subs: List<Subscription>): String = buildJsonObject {
        put("app_version", "0.27.1")
        put("app_version_int", 1002)
        put("subscriptions", JsonArray(subs.map { s ->
            buildJsonObject {
                put("service_id", 0)
                put("url", s.channelUrl)
                put("name", s.name)
            }
        }))
    }.toString()

    fun toOpml(subs: List<Subscription>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<opml version=\"1.1\">\n")
        append("<head><title>MyTube subscriptions</title></head>\n<body>\n")
        append("<outline text=\"YouTube Subscriptions\" title=\"YouTube Subscriptions\">\n")
        for (s in subs) {
            val n = escapeXml(s.name)
            append("<outline text=\"$n\" title=\"$n\" type=\"rss\" xmlUrl=\"https://www.youtube.com/feeds/videos.xml?channel_id=${s.channelId}\"/>\n")
        }
        append("</outline>\n</body>\n</opml>\n")
    }

    fun toTakeoutCsv(subs: List<Subscription>): String = buildString {
        append("Channel Id,Channel Url,Channel Title\n")
        for (s in subs) {
            val name = if (s.name.contains(',') || s.name.contains('"')) {
                "\"" + s.name.replace("\"", "\"\"") + "\""
            } else s.name
            append("${s.channelId},http://www.youtube.com/channel/${s.channelId},$name\n")
        }
    }

    private fun escapeXml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}

@Serializable
data class BackupChannel(val url: String, val id: String, val name: String, val avatar: String? = null, val at: Long = 0L)

@Serializable
data class BackupVideo(
    val id: String,
    val title: String,
    val channelName: String = "",
    val channelUrl: String = "",
    val thumbnail: String = "",
    val durationSec: Long = 0L,
)

@Serializable
data class BackupHistory(
    val video: BackupVideo,
    val watchedAt: Long,
    val positionMs: Long = 0L,
    val count: Int = 1,
    val isShort: Boolean = false,
)

@Serializable
data class BackupPlaylist(
    val id: Long,
    val name: String,
    val system: Int = 0,
    val videos: List<BackupVideo> = emptyList(),
)

@Serializable
data class BackupSaved(
    val url: String,
    val name: String,
    val thumbnail: String? = null,
    val uploader: String = "",
    val count: Long = -1L,
)

@Serializable
data class BackupFile(
    @SerialName("mytube_backup") val version: Int = 1,
    val createdAt: Long = System.currentTimeMillis(),
    val settings: JsonObject = JsonObject(emptyMap()),
    val subscriptions: List<BackupChannel> = emptyList(),
    val history: List<BackupHistory> = emptyList(),
    val playlists: List<BackupPlaylist> = emptyList(),
    val saved: List<BackupSaved> = emptyList(),
    val searches: List<String> = emptyList(),
    val blocked: List<BackupChannel> = emptyList(),
)

data class RestoreResult(
    val subscriptions: Int,
    val history: Int,
    val playlists: Int,
    val settings: Boolean,
)

/** MyTube FullBackup v1 JSON export/restore (atomic Room transaction, playlist deduplication, SAF streams). */
object FullBackup {
    const val CURRENT_VERSION = 1
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }

    fun parse(text: String): BackupFile {
        val normalized = text.replace("\"streamtube_backup\"", "\"mytube_backup\"")
        val parsed = json.decodeFromString(BackupFile.serializer(), normalized)
        require(parsed.version in 1..CURRENT_VERSION) {
            "Unsupported backup version: ${parsed.version}"
        }
        return parsed
    }

    internal fun encodeSettings(values: Map<String, Any>): JsonObject = buildJsonObject {
        for ((k, v) in values) {
            val (t, p) = when (v) {
                is Boolean -> "b" to JsonPrimitive(v)
                is Int -> "i" to JsonPrimitive(v)
                is Long -> "l" to JsonPrimitive(v)
                is Float -> "f" to JsonPrimitive(v)
                is Double -> "f" to JsonPrimitive(v)
                is String -> "s" to JsonPrimitive(v)
                is Set<*> -> "ss" to JsonArray(v.map { JsonPrimitive(it.toString()) })
                else -> continue
            }
            put(k, buildJsonObject {
                put("t", t)
                put("v", p)
            })
        }
    }

    internal fun decodeSettings(o: JsonObject): Map<String, Any?> = o.mapValues { (_, e) ->
        val obj = e as? JsonObject ?: return@mapValues null
        val t = obj["t"]?.jsonPrimitive?.contentOrNull
        val v = obj["v"] ?: return@mapValues null
        when (t) {
            "b" -> v.jsonPrimitive.booleanOrNull
            "i" -> v.jsonPrimitive.longOrNull?.toInt()
            "l" -> v.jsonPrimitive.longOrNull
            "f" -> v.jsonPrimitive.doubleOrNull?.toFloat()
            "s" -> v.jsonPrimitive.contentOrNull
            "ss" -> (v as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }?.toSet()
            else -> null
        }
    }

    suspend fun export(db: AppDatabase, settings: SettingsRepository): String {
        val subs = db.subscriptions().list()
        val history = db.history().recent(100_000)
        val playlists = db.playlists().allPlaylists().map { p ->
            BackupPlaylist(
                id = p.id,
                name = p.name,
                system = p.system,
                videos = db.playlists().videosList(p.id).map { v ->
                    BackupVideo(v.videoId, v.title, v.channelName, v.channelUrl, v.thumbnail, v.durationSec)
                },
            )
        }
        val file = BackupFile(
            settings = encodeSettings(settings.snapshot()),
            subscriptions = subs.map { BackupChannel(it.channelUrl, it.channelId, it.name, it.avatar, it.subscribedAt) },
            history = history.map { h ->
                BackupHistory(
                    BackupVideo(h.videoId, h.title, h.channelName, h.channelUrl, h.thumbnail, h.durationSec),
                    h.watchedAt,
                    h.positionMs,
                    h.watchCount,
                    h.isShort,
                )
            },
            playlists = playlists,
            saved = db.playlists().saved().first().map { BackupSaved(it.url, it.name, it.thumbnail, it.uploader, it.count) },
            searches = db.misc().recentSearches(1000).map { it.query },
            blocked = db.misc().blocked().first().map { BackupChannel(it.url, "", it.name) },
        )
        return json.encodeToString(BackupFile.serializer(), file)
    }

    suspend fun exportToStream(db: AppDatabase, settings: SettingsRepository, out: OutputStream) {
        val payload = export(db, settings).toByteArray(Charsets.UTF_8)
        out.write(payload)
        out.flush()
    }

    suspend fun importFromStream(input: InputStream, db: AppDatabase, settings: SettingsRepository): RestoreResult {
        val text = input.bufferedReader(Charsets.UTF_8).use { it.readText() }
        return restore(text, db, settings)
    }

    /**
     * Atomically restores a backup inside a Room `withTransaction`:
     * - Rolls back all DB mutations if any step fails.
     * - Deduplicates non-system playlists by normalized name (double-restore creates 0 duplicates).
     */
    suspend fun restore(text: String, db: AppDatabase, settings: SettingsRepository): RestoreResult =
        restoreInternal(text, db, afterDbRestore = { decoded -> settings.restore(decoded) })

    internal suspend fun restoreInternal(
        text: String,
        db: AppDatabase,
        afterDbRestore: suspend (Map<String, Any?>) -> Unit = {},
        beforeCommitHook: suspend () -> Unit = {},
    ): RestoreResult {
        val f = parse(text)
        var newSubs = 0
        var lists = 0
        db.withTransaction {
            newSubs = db.subscriptions().insertAll(
                f.subscriptions.map {
                    Subscription(
                        channelUrl = it.url,
                        channelId = it.id,
                        name = it.name,
                        avatar = it.avatar,
                        subscribedAt = it.at.takeIf { at -> at > 0 } ?: System.currentTimeMillis(),
                    )
                },
            ).count { it != -1L }

            f.history.forEach { h ->
                db.history().upsert(
                    HistoryEntry(
                        videoId = h.video.id,
                        title = h.video.title,
                        channelName = h.video.channelName,
                        channelUrl = h.video.channelUrl,
                        thumbnail = h.video.thumbnail,
                        durationSec = h.video.durationSec,
                        watchedAt = h.watchedAt,
                        positionMs = h.positionMs,
                        watchCount = h.count,
                        isShort = h.isShort,
                    ),
                )
            }

            // Index existing user playlists by normalized name to avoid duplicates on double-restore.
            val existingUserPlaylists = db.playlists().userPlaylists()
                .associate { it.name.trim().lowercase(Locale.ROOT) to it.id }
                .toMutableMap()

            for (p in f.playlists) {
                val pid = if (p.system != 0) {
                    p.id
                } else {
                    val key = p.name.trim().lowercase(Locale.ROOT)
                    existingUserPlaylists[key] ?: db.playlists().insert(PlaylistEntity(name = p.name.trim().ifEmpty { p.name }))
                        .also { insertedId ->
                            existingUserPlaylists[key] = insertedId
                            lists++
                        }
                }
                val start = db.playlists().maxPosition(pid) + 1
                val existingVids = db.playlists().videosList(pid).map { it.videoId }.toHashSet()
                val toAdd = p.videos.filter { it.id.isNotBlank() && existingVids.add(it.id) }
                if (toAdd.isNotEmpty()) {
                    db.playlists().upsertVideos(
                        toAdd.mapIndexed { i, v ->
                            PlaylistVideo(
                                pid, v.id, start + i,
                                title = v.title,
                                channelName = v.channelName,
                                channelUrl = v.channelUrl,
                                thumbnail = v.thumbnail,
                                durationSec = v.durationSec,
                            )
                        },
                    )
                }
            }
            f.saved.forEach { db.playlists().save(SavedPlaylist(it.url, it.name, it.thumbnail, it.uploader, it.count)) }
            f.searches.forEach { db.misc().addSearch(SearchQuery(it)) }
            f.blocked.forEach { db.misc().block(BlockedChannel(it.url, it.name)) }
            beforeCommitHook()
        }
        val restoredSettings = f.settings.isNotEmpty()
        if (restoredSettings) afterDbRestore(decodeSettings(f.settings))
        return RestoreResult(newSubs, f.history.size, lists, restoredSettings)
    }
}
