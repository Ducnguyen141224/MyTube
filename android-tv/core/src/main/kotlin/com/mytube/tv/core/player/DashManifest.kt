package com.mytube.tv.core.player

import com.mytube.tv.core.model.CaptionTrack
import com.mytube.tv.core.model.ColorInfo
import com.mytube.tv.core.model.MediaStream
import java.util.Locale

/**
 * In-memory static DASH MPD builder for ExoPlayer TV playback.
 *
 * Key fixes over Stream-Tube-Desktop's Android `DashManifest.kt`:
 * 1. Emits DASH-IF / MPEG-B CICP color descriptors (`ColourPrimaries`, `TransferCharacteristics`,
 *    `MatrixCoefficients`) so Android TV displays switch properly into HDR10 (PQ), HLG, and BT.2020.
 * 2. Preserves ALL distinct audio tracks even when they share the same display label — never
 *    deduplicates by `label` or `audioTrackName`; groups by `(trackId, language, mimeType, role)`
 *    and disambiguates duplicate display labels with their language tag.
 */
object DashManifest {
    private const val CICP_PRIMARIES = "urn:mpeg:mpegB:cicp:ColourPrimaries"
    private const val CICP_TRANSFER = "urn:mpeg:mpegB:cicp:TransferCharacteristics"
    private const val CICP_MATRIX = "urn:mpeg:mpegB:cicp:MatrixCoefficients"

    fun build(
        durationSec: Long,
        video: List<MediaStream>,
        audio: List<MediaStream>,
        captions: List<CaptionTrack>,
    ): String {
        val sb = StringBuilder(4096)
        val dur = if (durationSec > 0) "PT${durationSec}S" else "PT0S"
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.append("""<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" profiles="urn:mpeg:dash:profile:full:2011" type="static" minBufferTime="PT1.5S" mediaPresentationDuration="$dur">""")
        sb.append("<Period>")
        var setId = 0

        // Video: group by (mimeType, codecFamily, hdrProfile) so SDR/PQ/HLG can be selected cleanly.
        video.filter { it.hasIndex }
            .groupBy { Triple(it.mimeType, it.codecFamily, colorGroupKey(it.colorInfo)) }
            .forEach { (key, streams) ->
                val sampleColor = streams.first().colorInfo
                val id = setId++
                sb.append("""<AdaptationSet id="$id" contentType="video" mimeType="${esc(key.first)}" subsegmentAlignment="true" startWithSAP="1">""")
                appendColorDescriptors(sb, sampleColor)
                streams.sortedByDescending { it.height * 1000 + it.fps }.forEach { s ->
                    sb.append("""<Representation id="v${s.itag}-$id" codecs="${esc(s.codec)}" bandwidth="${s.bitrate.coerceAtLeast(1L)}" width="${s.width}" height="${s.height}"""")
                    if (s.fps > 0) sb.append(""" frameRate="${s.fps}"""")
                    sb.append(">")
                    if (s.colorInfo != sampleColor) {
                        appendColorDescriptors(sb, s.colorInfo)
                    }
                    segmentBase(sb, s)
                    sb.append("</Representation>")
                }
                sb.append("</AdaptationSet>")
            }

        // Audio: group strictly by track identity + language + mime + role — NEVER by display label!
        data class AudioGroupKey(
            val trackId: String,
            val lang: String,
            val mime: String,
            val descriptive: Boolean,
            val original: Boolean,
            val autoDubbed: Boolean,
        )

        val audioGroups = audio.filter { it.hasIndex }
            .groupBy { s ->
                AudioGroupKey(
                    trackId = s.audioTrackId.orEmpty(),
                    lang = s.language.orEmpty().lowercase(Locale.ROOT),
                    mime = s.mimeType,
                    descriptive = s.isDescriptiveAudio,
                    original = s.isOriginalAudio,
                    autoDubbed = s.isAutoDubbed,
                )
            }
            .entries
            .toList()

        // Count duplicate display names so distinct languages sharing a label remain distinguishable.
        val labelCounts = audioGroups
            .mapNotNull { it.value.firstOrNull()?.audioTrackName?.trim()?.lowercase(Locale.ROOT) }
            .groupingBy { it }
            .eachCount()

        audioGroups.forEach { (key, streams) ->
            val first = streams.first()
            val id = setId++
            val langAttr = first.language?.takeIf { it.isNotBlank() }?.let { """ lang="${esc(it)}"""" } ?: ""
            sb.append("""<AdaptationSet id="$id" contentType="audio" mimeType="${esc(key.mime)}"$langAttr subsegmentAlignment="true" startWithSAP="1">""")
            val role = when {
                key.descriptive -> "description"
                key.original && !key.autoDubbed -> "main"
                else -> "dub"
            }
            sb.append("""<Role schemeIdUri="urn:mpeg:dash:role:2011" value="$role"/>""")
            val baseLabel = first.audioTrackName?.trim()?.takeIf { it.isNotEmpty() }
            val resolvedLabel = when {
                baseLabel == null -> first.language?.takeIf { it.isNotBlank() }
                (labelCounts[baseLabel.lowercase(Locale.ROOT)] ?: 0) > 1 && !first.language.isNullOrBlank() ->
                    "$baseLabel [${first.language}]"
                else -> baseLabel
            }
            resolvedLabel?.let { sb.append("<Label>${esc(it)}</Label>") }
            streams.distinctBy { Triple(it.itag, it.bitrate, it.codec) }
                .sortedByDescending { it.bitrate }
                .forEach { s ->
                    val sampleRateAttr = if (s.audioSampleRate > 0) """ audioSamplingRate="${s.audioSampleRate}"""" else ""
                    sb.append("""<Representation id="a${s.itag}-$id" codecs="${esc(s.codec)}" bandwidth="${s.bitrate.coerceAtLeast(1L)}"$sampleRateAttr>""")
                    sb.append("""<AudioChannelConfiguration schemeIdUri="urn:mpeg:dash:23003:3:audio_channel_configuration:2011" value="${s.audioChannels.coerceAtLeast(1)}"/>""")
                    segmentBase(sb, s)
                    sb.append("</Representation>")
                }
            sb.append("</AdaptationSet>")
        }

        // Captions as single-file WebVTT text tracks.
        captions.forEach { c ->
            val id = setId++
            sb.append("""<AdaptationSet id="$id" contentType="text" mimeType="${esc(c.mimeType.ifBlank { "text/vtt" })}" lang="${esc(c.language)}">""")
            sb.append("""<Role schemeIdUri="urn:mpeg:dash:role:2011" value="${if (c.autoGenerated) "caption" else "subtitle"}"/>""")
            sb.append("<Label>${esc(captionLabel(c))}</Label>")
            sb.append("""<Representation id="t$id" bandwidth="256"><BaseURL>${esc(c.url)}</BaseURL></Representation>""")
            sb.append("</AdaptationSet>")
        }

        sb.append("</Period></MPD>")
        return sb.toString()
    }

    private fun colorGroupKey(c: ColorInfo): String =
        "${c.primaries ?: 0}:${c.transferCharacteristics ?: 0}:${c.matrixCoefficients ?: 0}"

    private fun appendColorDescriptors(sb: StringBuilder, c: ColorInfo) {
        c.primaries?.let {
            sb.append("""<SupplementalProperty schemeIdUri="$CICP_PRIMARIES" value="$it"/>""")
        }
        c.transferCharacteristics?.let {
            sb.append("""<SupplementalProperty schemeIdUri="$CICP_TRANSFER" value="$it"/>""")
        }
        c.matrixCoefficients?.let {
            sb.append("""<SupplementalProperty schemeIdUri="$CICP_MATRIX" value="$it"/>""")
        }
    }

    fun captionLabel(c: CaptionTrack): String =
        if (c.autoGenerated && !c.label.contains("auto", ignoreCase = true)) "${c.label} (auto-generated)" else c.label

    fun qualityLabel(height: Int, fps: Int): String =
        if (fps > 30) String.format(Locale.US, "%dp%d", height, fps) else "${height}p"

    private fun segmentBase(sb: StringBuilder, s: MediaStream) {
        sb.append("<BaseURL>").append(esc(s.url)).append("</BaseURL>")
        sb.append("""<SegmentBase indexRange="${s.indexStart}-${s.indexEnd}"><Initialization range="${s.initStart}-${s.initEnd}"/></SegmentBase>""")
    }

    private fun esc(s: String): String {
        val out = StringBuilder(s.length + 16)
        for (ch in s) when (ch) {
            '&' -> out.append("&amp;")
            '<' -> out.append("&lt;")
            '>' -> out.append("&gt;")
            '"' -> out.append("&quot;")
            '\'' -> out.append("&apos;")
            else -> out.append(ch)
        }
        return out.toString()
    }
}
