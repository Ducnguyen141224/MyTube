package com.mytube.tv.core.innertube

import com.mytube.tv.core.innertube.JsonExt.get
import com.mytube.tv.core.model.ChannelItem
import com.mytube.tv.core.model.ChipItem
import com.mytube.tv.core.model.ContentItem
import com.mytube.tv.core.model.PagedResult
import com.mytube.tv.core.model.PlaylistItem
import com.mytube.tv.core.model.Shelf
import com.mytube.tv.core.model.VideoItem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** Walks any InnerTube response and extracts clean ad-free items + continuation token. */
internal object ItemParser {
    private val SKIP_SECTIONS = setOf(
        "frameworkUpdates", "topbar", "header", "engagementPanels", "playerOverlays", "menu", "endScreen",
    )

    fun channelUrl(id: String): String = "https://www.youtube.com/channel/$id"

    fun collect(root: JsonElement?): PagedResult<ContentItem> {
        val out = ArrayList<ContentItem>()
        var continuation: String? = null

        fun walk(e: JsonElement?) {
            when (e) {
                is JsonObject -> for ((k, c) in e) {
                    if (AdFilter.isAdRendererKey(k)) continue
                    when (k) {
                        "videoRenderer", "compactVideoRenderer", "gridVideoRenderer", "videoCardRenderer",
                        "playlistVideoRenderer", "playlistPanelVideoRenderer", "videoWithContextRenderer" ->
                            videoRenderer(c)?.let(out::add)
                        "reelItemRenderer" -> reelItem(c)?.let(out::add)
                        "shortsLockupViewModel" -> shortsLockup(c)?.let(out::add)
                        "tileRenderer" -> tile(c)?.let(out::add)
                        "lockupViewModel" -> lockup(c)?.let(out::add)
                        "channelRenderer", "gridChannelRenderer" -> channelRenderer(c)?.let(out::add)
                        "playlistRenderer", "gridPlaylistRenderer", "radioRenderer",
                        "compactPlaylistRenderer", "gridShowRenderer" -> playlistRenderer(c)?.let(out::add)
                        "nextContinuationData" -> JsonExt.str(c["continuation"])?.let { continuation = it }
                        "continuationItemRenderer" -> continuationToken(c)?.let { continuation = it }
                        "continuationItemViewModel" -> JsonExt.findAll(c["continuationCommand"], "token")
                            .firstNotNullOfOrNull { JsonExt.str(it) }?.let { continuation = it }
                        in SKIP_SECTIONS -> Unit
                        else -> walk(c)
                    }
                }
                is JsonArray -> e.forEach(::walk)
                else -> Unit
            }
        }

        walk(root)
        val seen = HashSet<String>()
        return PagedResult(out.filter { seen.add(it.key) }, continuation)
    }

    fun chips(root: JsonElement?): List<ChipItem> {
        val bar = JsonExt.find(root, "feedFilterChipBarRenderer") ?: return emptyList()
        return JsonExt.arr(bar["contents"]).mapNotNull { el ->
            val chip = el["chipCloudChipRenderer"] ?: return@mapNotNull null
            val label = JsonExt.optText(chip["text"]) ?: return@mapNotNull null
            val token = JsonExt.s(chip, "/navigationEndpoint/continuationCommand/token")
            val selected = JsonExt.bool(chip["isSelected"]) == true
            ChipItem(label = label, token = token, selected = selected)
        }
    }

    fun shelves(content: JsonElement?): Pair<VideoItem?, List<Shelf>> {
        var featured: VideoItem? = null
        val out = ArrayList<Shelf>()
        fun visitContainer(container: JsonElement?) {
            for (c in JsonExt.arr(container)) {
                c["channelVideoPlayerRenderer"]?.let { p ->
                    val id = JsonExt.str(p["videoId"]) ?: return@let
                    featured = VideoItem(
                        id = id,
                        title = AdFilter.oneLine(JsonExt.text(p["title"])),
                        thumbnail = VideoItem.maxThumbnailFor(id),
                        viewCount = LocaleParser.parseCount(JsonExt.optText(p["viewCountText"])) ?: -1L,
                        uploadedText = JsonExt.optText(p["publishedTimeText"]),
                        uploadedAt = LocaleParser.parseRelativeTimeMs(JsonExt.optText(p["publishedTimeText"])),
                    )
                }
                c["shelfRenderer"]?.let { s ->
                    if (!AdFilter.isAd(s)) {
                        val items = collect(s["content"]).items
                        if (items.isNotEmpty()) {
                            out += Shelf(
                                title = AdFilter.oneLine(JsonExt.text(s["title"])),
                                items = items,
                                isShorts = items.all { it is VideoItem && it.isShort },
                            )
                        }
                    }
                }
                c["reelShelfRenderer"]?.let { s ->
                    if (!AdFilter.isAd(s)) {
                        val items = collect(s["items"]).items.map { if (it is VideoItem) it.copy(isShort = true) else it }
                        if (items.isNotEmpty()) {
                            out += Shelf(
                                title = AdFilter.oneLine(JsonExt.text(s["title"])).ifEmpty { "Shorts" },
                                items = items,
                                isShorts = true,
                            )
                        }
                    }
                }
                c["richShelfRenderer"]?.let { s ->
                    if (!AdFilter.isAd(s)) {
                        val items = collect(s["contents"]).items
                        if (items.isNotEmpty()) {
                            val title = AdFilter.oneLine(JsonExt.text(s["title"])).ifEmpty { "Shorts" }
                            out += Shelf(title = title, items = items, isShorts = items.all { it is VideoItem && it.isShort })
                        }
                    }
                }
            }
        }
        for (section in JsonExt.findAll(content, "itemSectionRenderer")) {
            visitContainer(section["contents"])
        }
        for (rich in JsonExt.findAll(content, "richSectionRenderer")) {
            visitContainer(rich["content"]?.let { JsonArray(listOf(it)) })
        }
        return featured to out
    }

    fun continuationToken(c: JsonElement?): String? =
        JsonExt.s(c, "/continuationEndpoint/continuationCommand/token")
            ?: JsonExt.s(c, "/button/buttonRenderer/command/continuationCommand/token")
            ?: JsonExt.str(JsonExt.find(c, "continuationCommand")["token"])

    fun videoRenderer(r: JsonElement): VideoItem? {
        if (AdFilter.isAd(r)) return null
        val id = JsonExt.str(r["videoId"]) ?: return null
        val title = JsonExt.optText(r["title"]) ?: JsonExt.optText(r["headline"]) ?: ""
        val owner = r["ownerText"] ?: r["longBylineText"] ?: r["shortBylineText"]
        val thumbLink = JsonExt.at(r, "/channelThumbnailSupportedRenderers/channelThumbnailWithLinkRenderer")
        val channelEndpoint = JsonExt.at(owner, "/runs/0/navigationEndpoint")
            ?: JsonExt.at(thumbLink, "/navigationEndpoint")
            ?: JsonExt.find(owner, "navigationEndpoint").takeIf { it !is JsonNull }
        val channelId = JsonExt.s(channelEndpoint, "/browseEndpoint/browseId")
            ?: JsonExt.str(JsonExt.find(r, "browseEndpoint")["browseId"])?.takeIf { it.startsWith("UC") }
        val canonicalChannel = JsonExt.s(channelEndpoint, "/browseEndpoint/canonicalBaseUrl")
            ?.takeIf { it.startsWith("/") }?.let { "https://www.youtube.com$it" }
        var duration = JsonExt.optText(r["lengthText"])
            ?: JsonExt.findAll(r, "thumbnailOverlayTimeStatusRenderer").firstOrNull()?.let { JsonExt.optText(it["text"]) }
        val badgesText = r["badges"]?.toString().orEmpty()
        val live = badgesText.contains("LIVE_NOW") || badgesText.contains("\"LIVE\"") || duration.equals("live", true)
        if (live) duration = null
        val published = JsonExt.optText(r["publishedTimeText"])
        val views = JsonExt.optText(r["shortViewCountText"]) ?: JsonExt.optText(r["viewCountText"])
        val avatar = JsonExt.at(r, "/channelThumbnailSupportedRenderers/channelThumbnailWithLinkRenderer/thumbnail") ?: r["channelThumbnail"]
        return VideoItem(
            id = id,
            title = AdFilter.oneLine(title),
            channelName = AdFilter.oneLine(JsonExt.text(owner)),
            channelId = channelId,
            channelUrl = channelId?.let(::channelUrl) ?: canonicalChannel.orEmpty(),
            channelAvatar = JsonExt.smallThumb(avatar),
            thumbnail = JsonExt.bestThumb(r["thumbnail"]) ?: VideoItem.thumbnailFor(id),
            durationSec = LocaleParser.parseDuration(duration) ?: 0L,
            viewCount = LocaleParser.parseCount(views) ?: -1L,
            viewCountText = views,
            uploadedText = published,
            uploadedAt = LocaleParser.parseRelativeTimeMs(published),
            isLive = live,
            isUpcoming = r["upcomingEventData"] != null,
            isShort = JsonExt.at(r, "/navigationEndpoint/reelWatchEndpoint") != null,
            verified = badgesText.contains("VERIFIED"),
        )
    }

    private fun reelItem(r: JsonElement): VideoItem? {
        if (AdFilter.isAd(r)) return null
        val id = JsonExt.str(r["videoId"]) ?: return null
        val views = JsonExt.optText(r["viewCountText"])
        return VideoItem(
            id = id,
            title = AdFilter.oneLine(JsonExt.text(r["headline"])),
            thumbnail = VideoItem.shortsThumbFor(id),
            viewCount = LocaleParser.parseCount(views) ?: -1L,
            viewCountText = views,
            isShort = true,
        )
    }

    fun shortsLockup(r: JsonElement): VideoItem? {
        if (AdFilter.isAd(r)) return null
        val id = JsonExt.s(r, "/onTap/innertubeCommand/reelWatchEndpoint/videoId")
            ?: JsonExt.str(r["entityId"])?.removePrefix("shorts-shelf-item-")
            ?: return null
        val views = JsonExt.s(r, "/overlayMetadata/secondaryText/content")
        return VideoItem(
            id = id,
            title = AdFilter.oneLine(JsonExt.s(r, "/overlayMetadata/primaryText/content").orEmpty()),
            thumbnail = JsonExt.bestThumb(r["thumbnail"]) ?: VideoItem.shortsThumbFor(id),
            viewCount = LocaleParser.parseCount(views) ?: -1L,
            viewCountText = views,
            isShort = true,
        )
    }

    fun tile(t: JsonElement): VideoItem? {
        if (AdFilter.isAd(t)) return null
        val type = JsonExt.str(t["contentType"]).orEmpty()
        if (type.isNotEmpty() && type != "TILE_CONTENT_TYPE_VIDEO") return null
        val id = JsonExt.str(t["contentId"]) ?: JsonExt.s(t, "/onSelectCommand/watchEndpoint/videoId") ?: return null
        val meta = JsonExt.at(t, "/metadata/tileMetadataRenderer") ?: return null
        val images = JsonExt.at(t, "/header/tileHeaderRenderer/thumbnail")
        val overlays = JsonExt.findAll(t, "thumbnailOverlayTimeStatusRenderer")
        val badge = overlays.firstOrNull()?.let { JsonExt.text(it["text"]) }
        val live = overlays.any { JsonExt.str(it["style"]) == "LIVE" }
        val parts = ArrayList<String>()
        var channelId: String? = null
        for (line in JsonExt.arr(meta["lines"])) {
            for (item in JsonExt.arr(JsonExt.at(line, "/lineRenderer/items"))) {
                val r = item["lineItemRenderer"] ?: item
                if (channelId == null) {
                    channelId = JsonExt.str(JsonExt.find(r, "browseEndpoint")["browseId"])?.takeIf { it.startsWith("UC") }
                }
                val tx = JsonExt.text(r["text"]).trim().trim('•').trim()
                if (tx.isNotEmpty()) parts += tx
            }
        }
        if (channelId == null) {
            channelId = JsonExt.findAll(t, "browseEndpoint").mapNotNull { JsonExt.str(it["browseId"]) }.firstOrNull { it.startsWith("UC") }
        }
        val published = parts.firstOrNull { LocaleParser.relativeSeconds(it) != null }
        val views = parts.firstOrNull {
            val l = it.lowercase()
            "view" in l || "lượt xem" in l || "watching" in l
        } ?: parts.drop(1).firstOrNull { it != published && it.firstOrNull()?.isDigit() == true }
        val channel = parts.firstOrNull { it != views && it != published }.orEmpty()
        return VideoItem(
            id = id,
            title = AdFilter.oneLine(JsonExt.text(meta["title"])),
            channelName = AdFilter.oneLine(channel),
            channelId = channelId,
            channelUrl = channelId?.let(::channelUrl).orEmpty(),
            thumbnail = JsonExt.bestThumb(images) ?: VideoItem.thumbnailFor(id),
            durationSec = LocaleParser.parseDuration(badge) ?: 0L,
            viewCount = LocaleParser.parseCount(views) ?: -1L,
            viewCountText = views,
            uploadedText = published,
            uploadedAt = LocaleParser.parseRelativeTimeMs(published),
            isLive = live,
        )
    }

    fun lockup(l: JsonElement): ContentItem? {
        if (AdFilter.isAd(l)) return null
        val id = JsonExt.str(l["contentId"]) ?: return null
        val type = JsonExt.str(l["contentType"]).orEmpty()
        val meta = JsonExt.at(l, "/metadata/lockupMetadataViewModel") ?: return null
        val title = JsonExt.s(meta, "/title/content").orEmpty()
        val thumbVm = JsonExt.at(l, "/contentImage/thumbnailViewModel")
            ?: JsonExt.at(l, "/contentImage/collectionThumbnailViewModel/primaryThumbnail/thumbnailViewModel")
        val thumbnail = JsonExt.bestThumb(thumbVm["image"])
        val badges = JsonExt.findAll(thumbVm, "thumbnailBadgeViewModel").mapNotNull { JsonExt.str(it["text"]) }
        var channelName: String? = null
        var channelId: String? = null
        var views: String? = null
        var published: String? = null
        val others = ArrayList<String>()
        for (row in JsonExt.arr(JsonExt.at(meta, "/metadata/contentMetadataViewModel/metadataRows"))) {
            for (part in JsonExt.arr(row["metadataParts"])) {
                val tx = JsonExt.s(part, "/text/content")?.trim().orEmpty()
                if (tx.isEmpty()) continue
                val browse = JsonExt.str(JsonExt.find(part, "browseEndpoint")["browseId"])
                val low = tx.lowercase()
                when {
                    browse != null && browse.startsWith("UC") -> { channelName = tx; channelId = browse }
                    "view" in low || "lượt xem" in low || "watching" in low || "waiting" in low -> views = tx
                    LocaleParser.relativeSeconds(tx) != null || "ago" in low || "trước" in low || "streamed" in low || "premiere" in low -> published = tx
                    else -> others += tx
                }
            }
        }
        if (channelId == null) {
            channelId = JsonExt.s(meta, "/image/decoratedAvatarViewModel/rendererContext/commandContext/onTap/innertubeCommand/browseEndpoint/browseId")
        }
        if (channelId == null) {
            channelId = JsonExt.findAll(l, "browseEndpoint").mapNotNull { JsonExt.str(it["browseId"]) }.firstOrNull { it.startsWith("UC") }
        }
        if (channelName == null) channelName = others.firstOrNull()
        val avatar = JsonExt.smallThumb(JsonExt.at(meta, "/image/decoratedAvatarViewModel/avatar/avatarViewModel/image"))
            ?: JsonExt.findAll(meta["image"], "avatarViewModel").firstNotNullOfOrNull { JsonExt.smallThumb(it["image"]) }

        return when (type) {
            "LOCKUP_CONTENT_TYPE_VIDEO", "LOCKUP_CONTENT_TYPE_MUSIC", "LOCKUP_CONTENT_TYPE_SHORT" -> {
                val live = badges.any { it.equals("live", true) || it.equals("trực tiếp", true) }
                val duration = badges.firstOrNull { LocaleParser.parseDuration(it) != null }
                val pub = published ?: others.firstOrNull { LocaleParser.relativeSeconds(it) != null }
                val v = views ?: others.firstOrNull { it != pub && it != channelName && it.firstOrNull()?.isDigit() == true }
                VideoItem(
                    id = id,
                    title = AdFilter.oneLine(title),
                    channelName = AdFilter.oneLine(channelName.orEmpty()),
                    channelId = channelId,
                    channelUrl = channelId?.let(::channelUrl).orEmpty(),
                    channelAvatar = avatar,
                    thumbnail = thumbnail ?: VideoItem.thumbnailFor(id),
                    durationSec = LocaleParser.parseDuration(duration) ?: 0L,
                    viewCount = LocaleParser.parseCount(v) ?: -1L,
                    viewCountText = v,
                    uploadedText = pub,
                    uploadedAt = LocaleParser.parseRelativeTimeMs(pub),
                    isLive = live,
                    isUpcoming = badges.any { it.equals("upcoming", true) },
                    isShort = type == "LOCKUP_CONTENT_TYPE_SHORT",
                )
            }
            "LOCKUP_CONTENT_TYPE_PLAYLIST", "LOCKUP_CONTENT_TYPE_PODCAST", "LOCKUP_CONTENT_TYPE_ALBUM",
            "LOCKUP_CONTENT_TYPE_COURSE", "LOCKUP_CONTENT_TYPE_SHOW" -> PlaylistItem(
                url = "https://www.youtube.com/playlist?list=$id",
                id = id,
                name = AdFilter.oneLine(title),
                thumbnail = thumbnail,
                uploader = AdFilter.oneLine(channelName.orEmpty()),
                count = LocaleParser.parseCount(badges.firstOrNull()) ?: -1L,
                isMix = id.startsWith("RD"),
            )
            "LOCKUP_CONTENT_TYPE_CHANNEL" -> ChannelItem(channelUrl(id), id, AdFilter.oneLine(title), thumbnail)
            else -> null
        }
    }

    fun channelRenderer(r: JsonElement): ChannelItem? {
        if (AdFilter.isAd(r)) return null
        val id = JsonExt.str(r["channelId"]) ?: return null
        val a = JsonExt.optText(r["subscriberCountText"])
        val b = JsonExt.optText(r["videoCountText"])
        val handleFirst = a?.startsWith("@") == true
        return ChannelItem(
            url = channelUrl(id),
            id = id,
            name = AdFilter.oneLine(JsonExt.text(r["title"])),
            avatar = JsonExt.bestThumb(r["thumbnail"]),
            subscribers = LocaleParser.parseCount(if (handleFirst) b else a) ?: -1L,
            videoCount = if (handleFirst) -1L else (LocaleParser.parseCount(b) ?: -1L),
            description = JsonExt.optText(r["descriptionSnippet"]),
            handle = if (handleFirst) a else null,
            verified = r["ownerBadges"]?.toString()?.contains("VERIFIED") == true,
        )
    }

    fun playlistRenderer(r: JsonElement): PlaylistItem? {
        if (AdFilter.isAd(r)) return null
        val id = JsonExt.str(r["playlistId"])
            ?: JsonExt.s(r, "/navigationEndpoint/browseEndpoint/browseId")?.removePrefix("VL")?.takeIf { it.isNotEmpty() }
            ?: return null
        val thumb = JsonExt.bestThumb(JsonExt.at(r, "/thumbnails/0"))
            ?: JsonExt.bestThumb(r["thumbnail"])
            ?: JsonExt.bestThumb(JsonExt.at(r, "/thumbnailRenderer/playlistVideoThumbnailRenderer/thumbnail"))
        val owner = r["longBylineText"] ?: r["shortBylineText"]
        val count = JsonExt.optText(r["videoCountText"]) ?: JsonExt.optText(r["videoCountShortText"]) ?: JsonExt.str(r["videoCount"])
        return PlaylistItem(
            url = "https://www.youtube.com/playlist?list=$id",
            id = id,
            name = AdFilter.oneLine(JsonExt.text(r["title"])),
            thumbnail = thumb,
            uploader = AdFilter.oneLine(JsonExt.text(owner)),
            count = LocaleParser.parseCount(count) ?: -1L,
            isMix = id.startsWith("RD"),
        )
    }
}
