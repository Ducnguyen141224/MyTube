package com.mytube.tv.core.model

import kotlinx.serialization.Serializable

/** Unified feed item rendered in shelves, grids, search, and playlists. */
sealed interface ContentItem {
    val key: String
}

data class VideoItem(
    val id: String,
    val title: String,
    val channelName: String = "",
    val channelUrl: String = "",
    val channelAvatar: String? = null,
    val thumbnail: String = thumbnailFor(id),
    val durationSec: Long = 0L,
    val viewCount: Long = -1L,
    val viewCountText: String? = null,
    val uploadedText: String? = null,
    val uploadedAt: Long? = null,
    val isLive: Boolean = false,
    val isUpcoming: Boolean = false,
    val isShort: Boolean = false,
    val verified: Boolean = false,
    val channelId: String? = null,
    val deArrowTitle: String? = null,
    val deArrowThumbnail: String? = null,
    val resumePercent: Float = 0f,
) : ContentItem {
    override val key: String get() = "v:$id"
    val url: String get() = "https://www.youtube.com/watch?v=$id"
    val displayTitle: String get() = deArrowTitle?.takeIf { it.isNotBlank() } ?: title
    val displayThumbnail: String get() = deArrowThumbnail?.takeIf { it.isNotBlank() } ?: thumbnail

    companion object {
        fun thumbnailFor(id: String): String = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
        fun hq720For(id: String): String = "https://i.ytimg.com/vi/$id/hq720.jpg"
        fun maxThumbnailFor(id: String): String = "https://i.ytimg.com/vi/$id/maxresdefault.jpg"
        fun shortsThumbFor(id: String): String = "https://i.ytimg.com/vi/$id/oar2.jpg"
    }
}

data class ChannelItem(
    val url: String,
    val id: String,
    val name: String,
    val avatar: String?,
    val subscribers: Long = -1L,
    val videoCount: Long = -1L,
    val description: String? = null,
    val verified: Boolean = false,
    val handle: String? = null,
) : ContentItem {
    override val key: String get() = "c:$id"
}

data class PlaylistItem(
    val url: String,
    val id: String,
    val name: String,
    val thumbnail: String?,
    val uploader: String = "",
    val count: Long = -1L,
    val isMix: Boolean = false,
) : ContentItem {
    override val key: String get() = "p:$id"
}

data class PagedResult<T>(
    val items: List<T>,
    val continuation: String? = null,
)

data class ChipItem(
    val label: String,
    val token: String? = null,
    val selected: Boolean = false,
)

data class Shelf(
    val title: String,
    val items: List<ContentItem>,
    val isShorts: Boolean = false,
)

data class HomeFeed(
    val shelves: List<Shelf>,
    val items: List<ContentItem>,
    val chips: List<ChipItem> = emptyList(),
    val continuation: String? = null,
)

/** CICP color metadata preserved from InnerTube and HLS/DASH manifests for HDR TV playback. */
@Serializable
data class ColorInfo(
    val primaries: Int? = null,
    val transferCharacteristics: Int? = null,
    val matrixCoefficients: Int? = null,
    val rawPrimaries: String? = null,
    val rawTransfer: String? = null,
    val rawMatrix: String? = null,
) {
    val isHdr: Boolean
        get() = transferCharacteristics == TRANSFER_PQ ||
            transferCharacteristics == TRANSFER_HLG ||
            rawTransfer == "COLOR_TRANSFER_CHARACTERISTICS_SMPTEST2084" ||
            rawTransfer == "COLOR_TRANSFER_CHARACTERISTICS_ARIB_STD_B67"

    val label: String
        get() = when {
            transferCharacteristics == TRANSFER_PQ -> "HDR10 (PQ)"
            transferCharacteristics == TRANSFER_HLG -> "HLG"
            primaries == PRIMARIES_BT2020 -> "BT.2020"
            else -> "SDR"
        }

    companion object {
        const val PRIMARIES_BT709 = 1
        const val PRIMARIES_BT2020 = 9
        const val TRANSFER_BT709 = 1
        const val TRANSFER_PQ = 16
        const val TRANSFER_HLG = 18
        const val MATRIX_BT709 = 1
        const val MATRIX_BT2020_NCL = 9

        val SDR = ColorInfo()
        val HDR10_PQ = ColorInfo(
            primaries = PRIMARIES_BT2020,
            transferCharacteristics = TRANSFER_PQ,
            matrixCoefficients = MATRIX_BT2020_NCL,
            rawPrimaries = "COLOR_PRIMARIES_BT2020",
            rawTransfer = "COLOR_TRANSFER_CHARACTERISTICS_SMPTEST2084",
            rawMatrix = "COLOR_MATRIX_COEFFICIENTS_BT2020_NCL",
        )
        val HLG = ColorInfo(
            primaries = PRIMARIES_BT2020,
            transferCharacteristics = TRANSFER_HLG,
            matrixCoefficients = MATRIX_BT2020_NCL,
            rawPrimaries = "COLOR_PRIMARIES_BT2020",
            rawTransfer = "COLOR_TRANSFER_CHARACTERISTICS_ARIB_STD_B67",
            rawMatrix = "COLOR_MATRIX_COEFFICIENTS_BT2020_NCL",
        )

        fun fromInnerTube(
            primaries: String?,
            transfer: String?,
            matrix: String?,
            codecs: String = "",
        ): ColorInfo {
            val p = when (primaries) {
                "COLOR_PRIMARIES_BT2020" -> PRIMARIES_BT2020
                "COLOR_PRIMARIES_BT709" -> PRIMARIES_BT709
                else -> null
            }
            val t = when (transfer) {
                "COLOR_TRANSFER_CHARACTERISTICS_SMPTEST2084" -> TRANSFER_PQ
                "COLOR_TRANSFER_CHARACTERISTICS_ARIB_STD_B67" -> TRANSFER_HLG
                "COLOR_TRANSFER_CHARACTERISTICS_BT709" -> TRANSFER_BT709
                else -> null
            }
            val m = when (matrix) {
                "COLOR_MATRIX_COEFFICIENTS_BT2020_NCL" -> MATRIX_BT2020_NCL
                "COLOR_MATRIX_COEFFICIENTS_BT709" -> MATRIX_BT709
                else -> null
            }
            if (p != null || t != null || m != null) {
                return ColorInfo(
                    primaries = p,
                    transferCharacteristics = t,
                    matrixCoefficients = m,
                    rawPrimaries = primaries,
                    rawTransfer = transfer,
                    rawMatrix = matrix,
                )
            }
            // Fallback detection from codec string (VP9 Profile 2 or 10-bit AV1).
            return if (isHdrCodec(codecs)) HDR10_PQ else SDR
        }

        fun isHdrCodec(codecs: String): Boolean {
            return codecs.lowercase().split(',').map(String::trim).any { c ->
                c.startsWith("vp9.2") ||
                    c.startsWith("vp09.02") ||
                    (c.startsWith("av01") && c.split('.').getOrNull(3) == "10")
            }
        }
    }
}

/** One adaptive or muxed media stream. */
data class MediaStream(
    val url: String,
    val itag: Int = 0,
    val mimeType: String = "",
    val codec: String = "",
    val bitrate: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val qualityLabel: String = "",
    val contentLength: Long = -1L,
    val initStart: Int = -1,
    val initEnd: Int = -1,
    val indexStart: Int = -1,
    val indexEnd: Int = -1,
    val audioSampleRate: Int = 0,
    val audioChannels: Int = 2,
    val audioTrackId: String? = null,
    val audioTrackName: String? = null,
    val isOriginalAudio: Boolean = true,
    val isDescriptiveAudio: Boolean = false,
    val isAutoDubbed: Boolean = false,
    val language: String? = null,
    val isAudio: Boolean = false,
    val isMuxed: Boolean = false,
    val colorInfo: ColorInfo = ColorInfo.SDR,
) {
    val hasIndex: Boolean get() = initEnd > 0 && indexEnd > indexStart && indexStart > 0
    val isHdr: Boolean get() = colorInfo.isHdr || ColorInfo.isHdrCodec(codec)
    val codecFamily: String
        get() {
            val c = codec.lowercase()
            return when {
                c.startsWith("av01") || c == "av1" -> "av1"
                c.startsWith("vp9") || c.startsWith("vp09") -> "vp9"
                c.startsWith("avc1") || c.startsWith("avc3") || c == "h264" -> "h264"
                c.startsWith("hev1") || c.startsWith("hvc1") || c == "hevc" -> "hevc"
                c.startsWith("mp4a") -> "aac"
                c.startsWith("opus") -> "opus"
                else -> c
            }
        }
}

data class CaptionTrack(
    val url: String,
    val language: String,
    val label: String,
    val autoGenerated: Boolean,
    val mimeType: String = "text/vtt",
    val json3Url: String? = null,
    val srv3Url: String? = null,
)

data class Chapter(
    val title: String,
    val startSec: Long,
    val thumbnail: String? = null,
)

data class StoryboardSet(
    val urlTemplate: String? = null,
    val urls: List<String> = emptyList(),
    val frameWidth: Int,
    val frameHeight: Int,
    val totalCount: Int,
    val durationPerFrameMs: Int,
    val framesPerPageX: Int,
    val framesPerPageY: Int,
) {
    fun pageUrl(pageIndex: Int): String? {
        if (pageIndex < 0) return null
        if (urls.isNotEmpty()) return urls.getOrNull(pageIndex)
        return urlTemplate?.replace("\$M", pageIndex.toString())
    }

    data class SpriteFrame(
        val sheetUrl: String,
        val sheetIndex: Int,
        val offsetX: Int,
        val offsetY: Int,
        val width: Int,
        val height: Int,
    )

    fun frameAt(positionMs: Long): SpriteFrame? {
        if (durationPerFrameMs <= 0 || framesPerPageX <= 0 || framesPerPageY <= 0 || totalCount <= 0) return null
        val idx = (positionMs / durationPerFrameMs).toInt().coerceIn(0, totalCount - 1)
        val perPage = framesPerPageX * framesPerPageY
        val page = idx / perPage
        val local = idx % perPage
        val url = pageUrl(page) ?: return null
        val col = local % framesPerPageX
        val row = local / framesPerPageX
        return SpriteFrame(
            sheetUrl = url,
            sheetIndex = page,
            offsetX = col * frameWidth,
            offsetY = row * frameHeight,
            width = frameWidth,
            height = frameHeight,
        )
    }
}

data class HeatmapPoint(
    val startMs: Long,
    val durationMs: Long,
    val intensity: Double,
)

sealed interface EndScreenTarget {
    data class Video(val id: String, val playlistId: String? = null) : EndScreenTarget
    data class Playlist(val id: String, val videoId: String? = null) : EndScreenTarget
    data class Channel(val id: String) : EndScreenTarget
}

data class EndScreenItem(
    val style: String,
    val title: String,
    val image: String?,
    val left: Float,
    val top: Float,
    val width: Float,
    val aspectRatio: Float,
    val startMs: Long,
    val endMs: Long,
    val target: EndScreenTarget,
)

enum class StreamBackend(val id: String) {
    AUTO("auto"),
    VISIONOS("visionos"),
    TV("tv"),
    ANDROID_VR("android_vr"),
    NEWPIPE("newpipe");

    companion object {
        fun fromId(id: String?): StreamBackend = entries.firstOrNull { it.id.equals(id, true) } ?: AUTO
    }
}

enum class CodecPref(val id: String) {
    AUTO("auto"),
    AV1("av1"),
    VP9("vp9"),
    H264("h264");

    companion object {
        fun fromId(id: String?): CodecPref = entries.firstOrNull { it.id.equals(id, true) } ?: AUTO
    }
}

data class StreamInfo(
    val id: String = "",
    val title: String = "",
    val author: String = "",
    val channelId: String = "",
    val lengthSecs: Long = 0L,
    val viewCount: Long? = null,
    val description: String = "",
    val isLive: Boolean = false,
    val hlsUrl: String? = null,
    val dashUrl: String? = null,
    val video: List<MediaStream> = emptyList(),
    val audio: List<MediaStream> = emptyList(),
    val muxed: List<MediaStream> = emptyList(),
    val captions: List<CaptionTrack> = emptyList(),
    val storyboard: StoryboardSet? = null,
    val loudnessDb: Double? = null,
    val originalLanguage: String? = null,
    val defaultCaptionIndex: Int? = null,
    val endScreen: List<EndScreenItem> = emptyList(),
    val hlsOnly: Boolean = false,
    val source: String = "",
)

data class VideoDetails(
    val id: String,
    val title: String,
    val description: String,
    val channelName: String,
    val channelUrl: String,
    val channelId: String,
    val channelAvatar: String?,
    val channelSubscribers: Long,
    val channelVerified: Boolean,
    val viewCount: Long,
    val likeCount: Long,
    val uploadedText: String?,
    val uploadedAt: Long?,
    val durationSec: Long,
    val thumbnail: String,
    val isLive: Boolean,
    val isShort: Boolean,
    val hlsUrl: String?,
    val dashUrl: String?,
    val hlsOnly: Boolean,
    val videoStreams: List<MediaStream>,
    val audioStreams: List<MediaStream>,
    val muxedStreams: List<MediaStream>,
    val chapters: List<Chapter>,
    val heatmap: List<HeatmapPoint>,
    val captions: List<CaptionTrack>,
    val storyboards: List<StoryboardSet>,
    val related: List<ContentItem>,
    val endScreen: List<EndScreenItem> = emptyList(),
    val originalLanguage: String? = null,
    val defaultCaptionIndex: Int? = null,
    val loudnessDb: Double? = null,
    val streamSource: String = "",
    val tags: List<String> = emptyList(),
    val category: String? = null,
    val license: String? = null,
    val ageLimit: Int = 0,
) {
    fun toVideoItem(): VideoItem = VideoItem(
        id = id,
        title = title,
        channelName = channelName,
        channelUrl = channelUrl,
        channelId = channelId.ifBlank { null },
        channelAvatar = channelAvatar,
        thumbnail = thumbnail,
        durationSec = durationSec,
        viewCount = viewCount,
        uploadedText = uploadedText,
        uploadedAt = uploadedAt,
        isLive = isLive,
        isShort = isShort,
        verified = channelVerified,
    )
}

enum class CommentSort { TOP, TIMED, NEWEST }

data class CommentEdit(
    val apiPath: String,
    val paramsKey: String,
    val params: String,
    val isReply: Boolean,
)

data class Comment(
    val id: String,
    val author: String,
    val authorChannelId: String?,
    val authorAvatar: String?,
    val text: String,
    val publishedText: String,
    val likesText: String = "",
    val replyCountText: String = "",
    val repliesToken: String? = null,
    val isCreator: Boolean = false,
    val verified: Boolean = false,
    val pinned: Boolean = false,
    val hearted: Boolean = false,
    val imageUrl: String? = null,
    val imageAspectRatio: Float = 1f,
    val liked: Boolean = false,
    val likeActions: List<String> = emptyList(),
    val unlikeActions: List<String> = emptyList(),
    val replyParams: String? = null,
    val edit: CommentEdit? = null,
    val deleteActions: List<String> = emptyList(),
)

data class CommentPage(
    val comments: List<Comment>,
    val continuation: String?,
    val countText: String?,
    val sortTopToken: String? = null,
    val sortTimedToken: String? = null,
    val sortNewToken: String? = null,
    val createParams: String? = null,
)

data class CommentsEntry(
    val token: String?,
    val sortTop: String? = null,
    val sortTimed: String? = null,
    val sortNew: String? = null,
)

enum class ChatRole { VIEWER, MEMBER, MODERATOR, OWNER }

data class LiveChatMessage(
    val id: String,
    val author: String,
    val authorPhoto: String?,
    val text: String,
    val role: ChatRole = ChatRole.VIEWER,
    val verified: Boolean = false,
    val paid: String? = null,
    val emojis: Map<String, String> = emptyMap(),
)

data class LiveChatBatch(
    val messages: List<LiveChatMessage>,
    val nextContinuation: String?,
    val timeoutMs: Long,
)

data class LiveChatTokens(
    val topToken: String,
    val allToken: String,
    val channelId: String? = null,
)

data class ChannelTab(
    val title: String,
    val params: String? = null,
    val selected: Boolean = false,
)

data class ChannelDetails(
    val url: String,
    val id: String,
    val name: String,
    val avatar: String?,
    val banner: String?,
    val subscribers: Long = -1L,
    val description: String = "",
    val verified: Boolean = false,
    val handle: String? = null,
    val tabs: List<ChannelTab> = emptyList(),
    val featured: VideoItem? = null,
    val shelves: List<Shelf> = emptyList(),
    val items: List<ContentItem> = emptyList(),
    val continuation: String? = null,
)

data class PlaylistDetails(
    val url: String,
    val id: String,
    val name: String,
    val uploader: String,
    val uploaderUrl: String? = null,
    val uploaderAvatar: String? = null,
    val thumbnail: String? = null,
    val count: Long = -1L,
    val description: String = "",
    val items: List<VideoItem> = emptyList(),
    val continuation: String? = null,
)

/** What action SponsorBlock takes for a given segment category. */
enum class SegmentAction {
    SKIP,
    MUTE,
    ASK,
    SHOW,
    OFF,
}

/** All 11 SponsorBlock categories matching Stream-Tube-Desktop `src/api/services.rs`. */
enum class SponsorCategory(
    val key: String,
    val displayName: String,
    val colorRgb: Long,
    val defaultAction: SegmentAction,
) {
    SPONSOR("sponsor", "Sponsor", 0xFF00D400L, SegmentAction.SKIP),
    SELF_PROMO("selfpromo", "Unpaid/Self Promotion", 0xFFFFFF00L, SegmentAction.SKIP),
    INTERACTION("interaction", "Interaction Reminder", 0xFFCC00FFL, SegmentAction.SKIP),
    INTRO("intro", "Intermission/Intro", 0xFF00FFFFL, SegmentAction.ASK),
    OUTRO("outro", "Endcards/Credits", 0xFF0202EDL, SegmentAction.ASK),
    PREVIEW("preview", "Preview/Recap", 0xFF008FD6L, SegmentAction.SHOW),
    HOOK("hook", "Hook/Greetings", 0xFF395699L, SegmentAction.ASK),
    MUSIC_OFFTOPIC("music_offtopic", "Music: Non-Music", 0xFFFF9900L, SegmentAction.SKIP),
    FILLER("filler", "Filler Tangent", 0xFF7300FFL, SegmentAction.SHOW),
    POI_HIGHLIGHT("poi_highlight", "Highlight", 0xFFFF1684L, SegmentAction.ASK),
    EXCLUSIVE_ACCESS("exclusive_access", "Exclusive Access", 0xFF008A5CL, SegmentAction.SHOW);

    companion object {
        fun of(key: String): SponsorCategory? = entries.firstOrNull { it.key == key }
        fun defaultActions(): Map<String, SegmentAction> = entries.associate { it.key to it.defaultAction }
    }
}

data class SponsorSegment(
    val uuid: String,
    val category: SponsorCategory,
    val actionType: String,
    val startMs: Long,
    val endMs: Long,
) {
    val isHighlight: Boolean get() = category == SponsorCategory.POI_HIGHLIGHT || actionType == "poi"
    val isFullVideo: Boolean get() = actionType == "full"
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

@Serializable
data class SponsorUserInfo(
    val userName: String = "",
    val segments: Long = 0L,
    val views: Long = 0L,
    val minutesSaved: Double = 0.0,
    val reputation: Double = 0.0,
    val warnings: Long = 0L,
    val vip: Boolean = false,
)

data class DeArrowBranding(
    val title: String? = null,
    val thumbnailTime: Double? = null,
    val thumbnailUrl: String? = null,
)

@Serializable
data class DislikeInfo(
    val likes: Long = 0L,
    val dislikes: Long = 0L,
    val views: Long = 0L,
    val rating: Double = 0.0,
)

data class SearchFilters(
    /** 0 relevance, 1 rating, 2 upload date, 3 view count */
    val sort: Int = 0,
    /** 0 any, 1 last hour, 2 today, 3 this week, 4 this month, 5 this year */
    val date: Int = 0,
    /** 0 any, 1 video, 2 channel, 3 playlist, 4 movie */
    val type: Int = 0,
    /** 0 any, 1 under 4m, 2 over 20m, 3 4-20m */
    val duration: Int = 0,
    val live: Boolean = false,
    val fourK: Boolean = false,
    val hd: Boolean = false,
    val subtitles: Boolean = false,
    val creativeCommons: Boolean = false,
    val hdr: Boolean = false,
) {
    val isDefault: Boolean get() = this == SearchFilters()
    val activeCount: Int
        get() = listOf(sort != 0, date != 0, type != 0, duration != 0, live, fourK, hd, subtitles, creativeCommons, hdr).count { it }

    fun encode(): String? {
        if (isDefault) return null
        fun java.io.ByteArrayOutputStream.varint(value: Long) {
            var v = value
            while (true) {
                val b = (v and 0x7f).toInt()
                v = v ushr 7
                if (v == 0L) {
                    write(b)
                    return
                }
                write(b or 0x80)
            }
        }
        fun java.io.ByteArrayOutputStream.field(num: Int, v: Long) {
            varint((num shl 3).toLong())
            varint(v)
        }
        val filters = java.io.ByteArrayOutputStream().apply {
            if (date > 0) field(1, date.toLong())
            if (type > 0) field(2, type.toLong())
            if (duration > 0) field(3, duration.toLong())
            if (hd) field(4, 1)
            if (subtitles) field(5, 1)
            if (creativeCommons) field(6, 1)
            if (live) field(8, 1)
            if (fourK) field(14, 1)
            if (hdr) field(25, 1)
        }.toByteArray()
        val out = java.io.ByteArrayOutputStream().apply {
            if (sort > 0) field(1, sort.toLong())
            if (filters.isNotEmpty()) {
                varint(((2 shl 3) or 2).toLong())
                varint(filters.size.toLong())
                write(filters)
            }
        }
        return java.util.Base64.getEncoder().encodeToString(out.toByteArray())
    }
}

sealed interface ResolvedLink {
    data class Video(val id: String, val startSec: Long = 0L) : ResolvedLink
    data class Channel(val url: String) : ResolvedLink
    data class Playlist(val url: String) : ResolvedLink
}
