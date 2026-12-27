package com.mytube.tv.ui.mappers

import com.mytube.tv.core.model.ChannelItem
import com.mytube.tv.core.model.ChatRole
import com.mytube.tv.core.model.Comment
import com.mytube.tv.core.model.EndScreenItem
import com.mytube.tv.core.model.LiveChatMessage
import com.mytube.tv.core.model.PlaylistItem
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.i18n.TvStrings
import com.mytube.tv.ui.components.CommentRowUi
import com.mytube.tv.ui.components.EndScreenCardUi
import com.mytube.tv.ui.components.LiveChatRowUi
import com.mytube.tv.ui.components.TvCardChannel
import com.mytube.tv.ui.components.TvCardPlaylist
import com.mytube.tv.ui.components.TvCardVideo
import com.mytube.tv.util.TvFormat

fun VideoItem.toCardUi(
    strings: TvStrings,
    resumeProgress: Float = 0f,
): TvCardVideo {
    val views = if (viewCount >= 0L) {
        val compact = TvFormat.compactCount(viewCount, strings.isVietnamese)
        if (isLive) strings.get("Live viewers: {0}", compact) else compact
    } else {
        viewCountText.orEmpty()
    }
    return TvCardVideo(
        id = id,
        title = displayTitle,
        channelName = channelName,
        channelUrl = channelUrl,
        channelAvatar = channelAvatar,
        thumbnailUrl = displayThumbnail,
        durationSec = durationSec,
        metaText = TvFormat.joinMeta(views, if (isLive) null else uploadedText),
        isLive = isLive,
        isUpcoming = isUpcoming,
        isShort = isShort,
        resumeProgress = resumeProgress,
        liveBadgeText = strings.get("LIVE"),
        upcomingBadgeText = strings.get("UPCOMING"),
        shortsBadgeText = strings.get("SHORTS"),
        verified = verified,
    )
}

fun ChannelItem.toCardUi(strings: TvStrings): TvCardChannel {
    val subs = if (subscribers >= 0L) TvFormat.compactCount(subscribers, strings.isVietnamese) else ""
    val vids = if (videoCount > 0L) "${TvFormat.compactCount(videoCount, strings.isVietnamese)} ${strings.get("Videos")}" else ""
    return TvCardChannel(
        url = url,
        name = name,
        avatarUrl = avatar,
        metaText = TvFormat.joinMeta(subs, vids),
        verified = verified,
    )
}

fun PlaylistItem.toCardUi(strings: TvStrings): TvCardPlaylist = TvCardPlaylist(
    url = url,
    title = name,
    uploader = uploader,
    thumbnailUrl = thumbnail,
    count = count,
    metaText = TvFormat.joinMeta(uploader, strings.get("Playlist")),
)

fun Comment.toRowUi(): CommentRowUi = CommentRowUi(
    id = id,
    author = author,
    avatarUrl = authorAvatar,
    text = text,
    publishedText = publishedText,
    likesText = likesText,
    replyCountText = replyCountText,
    pinned = pinned,
    isCreator = isCreator,
)

fun LiveChatMessage.toRowUi(): LiveChatRowUi = LiveChatRowUi(
    id = id,
    author = author,
    message = text,
    avatarUrl = authorPhoto,
    badgeRole = when (role) {
        ChatRole.OWNER -> "owner"
        ChatRole.MODERATOR -> "moderator"
        ChatRole.MEMBER -> "member"
        ChatRole.VIEWER -> null
    },
    amountText = paid,
)

fun EndScreenItem.toCardUi(index: Int): EndScreenCardUi = EndScreenCardUi(
    id = "${style}_$index",
    title = title,
    imageUrl = image,
    style = style,
    left = left,
    top = top,
    width = width,
    aspectRatio = aspectRatio,
)
