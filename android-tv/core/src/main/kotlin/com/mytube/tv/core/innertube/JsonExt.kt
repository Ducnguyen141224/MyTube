package com.mytube.tv.core.innertube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** Concise JSON traversal helpers matching Stream-Tube-Desktop `src/api/json.rs`. */
object JsonExt {
    operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)
    operator fun JsonElement?.get(index: Int): JsonElement? = (this as? JsonArray)?.getOrNull(index)

    fun str(v: JsonElement?): String? = (v as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    fun long(v: JsonElement?): Long? = (v as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }
    fun double(v: JsonElement?): Double? = (v as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
    fun bool(v: JsonElement?): Boolean? = (v as? JsonPrimitive)?.booleanOrNull
    fun arr(v: JsonElement?): List<JsonElement> = (v as? JsonArray) ?: emptyList()

    /** JSON Pointer traversal (e.g. `"/streamingData/hlsManifestUrl"`). */
    fun at(v: JsonElement?, pointer: String): JsonElement? {
        if (v == null || pointer.isEmpty()) return v
        var cur: JsonElement? = v
        for (raw in pointer.trimStart('/').split('/')) {
            val part = raw.replace("~1", "/").replace("~0", "~")
            cur = when (cur) {
                is JsonObject -> cur[part]
                is JsonArray -> part.toIntOrNull()?.let { cur.getOrNull(it) }
                else -> return null
            }
            if (cur == null) return null
        }
        return cur
    }

    fun s(v: JsonElement?, pointer: String): String? = str(at(v, pointer))

    /** Extracts text from string, `{simpleText}`, `{runs:[{text}]}`, or `{content}`. */
    fun text(v: JsonElement?): String {
        if (v == null || v is JsonNull) return ""
        (v as? JsonPrimitive)?.contentOrNull?.let { return it }
        str(v["simpleText"])?.let { return it }
        val runs = v["runs"] as? JsonArray
        if (runs != null) {
            return buildString {
                for (r in runs) {
                    str(r["text"])?.let(::append)
                }
            }
        }
        str(v["content"])?.let { return it }
        return ""
    }

    fun optText(v: JsonElement?): String? = text(v).takeIf { it.isNotEmpty() }

    /** Depth-first search for the first value under [key]. */
    fun find(v: JsonElement?, key: String): JsonElement? = when (v) {
        is JsonObject -> {
            v[key]?.let { return it }
            v.values.firstNotNullOfOrNull { find(it, key) }
        }
        is JsonArray -> v.firstNotNullOfOrNull { find(it, key) }
        else -> null
    }

    /** Depth-first collection of every value under [key]. */
    fun findAll(v: JsonElement?, key: String): List<JsonElement> {
        val out = ArrayList<JsonElement>()
        fun walk(e: JsonElement?) {
            when (e) {
                is JsonObject -> for ((k, c) in e) {
                    if (k == key) out.add(c) else walk(c)
                }
                is JsonArray -> e.forEach(::walk)
                else -> Unit
            }
        }
        walk(v)
        return out
    }

    fun feedbackToken(v: JsonElement?, icons: Set<String>): String? {
        val items = findAll(v, "menuServiceItemRenderer") + findAll(v, "listItemViewModel")
        return items.firstNotNullOfOrNull { item ->
            val icon = str(find(item, "iconType") ?: find(item, "imageName"))
            if (icon == null || icon !in icons) return@firstNotNullOfOrNull null
            str(find(item, "feedbackEndpoint")?.get("feedbackToken"))
        }
    }

    fun fixUrl(u: String): String = if (u.startsWith("//")) "https:$u" else u

    /** Downscales oversized 900px YouTube avatars to 240px to save RAM on Android TV. */
    fun limitAvatar(u: String): String {
        if (!u.contains("yt3.ggpht.com") && !u.contains("yt3.googleusercontent.com")) return u
        val idx = u.lastIndexOf("=s")
        if (idx < 0) return u
        val rest = u.substring(idx + 2)
        val digits = rest.takeWhile { it in '0'..'9' }
        val px = digits.toIntOrNull() ?: return u
        if (px <= 240) return u
        return u.substring(0, idx) + "=s240" + rest.substring(digits.length)
    }

    fun bestThumb(v: JsonElement?): String? {
        val arr = (v?.get("thumbnails") ?: v?.get("sources")) as? JsonArray ?: return null
        fun w(t: JsonElement) = long(t["width"]) ?: 0L
        fun h(t: JsonElement) = long(t["height"]) ?: 0L
        val best = arr.filter { w(it) >= 600L || h(it) >= 700L }
            .minByOrNull { w(it) * h(it).coerceAtLeast(1L) }
            ?: arr.maxByOrNull(::w)
            ?: return null
        return str(best["url"])?.let(::fixUrl)?.let(::limitAvatar)
    }

    fun smallThumb(v: JsonElement?): String? {
        val arr = (v?.get("thumbnails") ?: v?.get("sources")) as? JsonArray ?: return null
        val first = arr.firstOrNull() ?: return null
        return str(first["url"])?.let(::fixUrl)?.let(::limitAvatar)
    }
}
