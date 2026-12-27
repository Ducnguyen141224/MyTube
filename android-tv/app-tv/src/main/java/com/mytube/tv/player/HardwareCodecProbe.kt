package com.mytube.tv.player

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build

/** Hardware decoder capability snapshot probed via [MediaCodecList]. */
data class CodecCapabilities(
    val hasHwAv1: Boolean,
    val hasHwVp9: Boolean,
    val hasHwHevc: Boolean,
    val hasHwH264: Boolean,
    val supportsHdr10: Boolean,
    val supportsHlg: Boolean,
    val supportsDolbyVision: Boolean,
    val isLowRamDevice: Boolean,
    val totalRamMb: Int,
) {
    val preferredCodecOrder: List<String>
        get() = buildList {
            if (hasHwAv1) add("av1")
            if (hasHwVp9) add("vp9")
            if (hasHwHevc) add("hevc")
            add("h264")
        }

    val summaryBadges: List<String>
        get() = buildList {
            if (hasHwAv1) add("AV1 HW")
            if (hasHwVp9) add("VP9 HW")
            if (hasHwHevc) add("HEVC HW")
            if (supportsDolbyVision) add("DV")
            if (supportsHdr10) add("HDR10")
            if (supportsHlg) add("HLG")
            if (isLowRamDevice) add("Low-RAM")
        }
}

object HardwareCodecProbe {
    private const val LOW_RAM_THRESHOLD_MB = 2_400

    fun probe(context: Context): CodecCapabilities {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalRamMb = if (memInfo.totalMem > 0L) (memInfo.totalMem / (1024L * 1024L)).toInt() else 2048
        val isLowRam = (am?.isLowRamDevice == true) || totalRamMb <= LOW_RAM_THRESHOLD_MB

        var hwAv1 = false
        var hwVp9 = false
        var hwHevc = false
        var hwH264 = false
        var hdr10 = false
        var hlg = false
        var dv = false

        val codecList = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos }.getOrDefault(emptyArray())
        for (info in codecList) {
            if (info.isEncoder) continue
            val isHardware = isHardwareAccelerated(info)
            for (type in info.supportedTypes) {
                when {
                    type.equals(MediaFormat.MIMETYPE_VIDEO_AV1, ignoreCase = true) -> {
                        if (isHardware) hwAv1 = true
                        if (isHardware) {
                            val caps = runCatching { info.getCapabilitiesForType(type) }.getOrNull()
                            if (caps != null) {
                                if (hasProfile(caps, MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10) ||
                                    hasProfile(caps, MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10Plus)
                                ) {
                                    hdr10 = true
                                }
                                if (hasProfile(caps, MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10)) {
                                    hlg = true
                                }
                            }
                        }
                    }
                    type.equals(MediaFormat.MIMETYPE_VIDEO_VP9, ignoreCase = true) -> {
                        if (isHardware) hwVp9 = true
                        if (isHardware) {
                            val caps = runCatching { info.getCapabilitiesForType(type) }.getOrNull()
                            if (caps != null) {
                                if (hasProfile(caps, MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR) ||
                                    hasProfile(caps, MediaCodecInfo.CodecProfileLevel.VP9Profile3HDR) ||
                                    hasProfile(caps, MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR10Plus)
                                ) {
                                    hdr10 = true
                                }
                                if (hasProfile(caps, MediaCodecInfo.CodecProfileLevel.VP9Profile2)) {
                                    hlg = true
                                }
                            }
                        }
                    }
                    type.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true) -> {
                        if (isHardware) hwHevc = true
                        if (isHardware) {
                            val caps = runCatching { info.getCapabilitiesForType(type) }.getOrNull()
                            if (caps != null) {
                                if (hasProfile(caps, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10) ||
                                    hasProfile(caps, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus)
                                ) {
                                    hdr10 = true
                                }
                                if (hasProfile(caps, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10)) {
                                    hlg = true
                                }
                            }
                        }
                    }
                    type.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) -> {
                        if (isHardware) hwH264 = true
                    }
                    type.equals(MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION, ignoreCase = true) -> {
                        if (isHardware) dv = true
                    }
                }
            }
        }

        return CodecCapabilities(
            hasHwAv1 = hwAv1,
            hasHwVp9 = hwVp9,
            hasHwHevc = hwHevc,
            hasHwH264 = hwH264,
            supportsHdr10 = hdr10,
            supportsHlg = hlg,
            supportsDolbyVision = dv,
            isLowRamDevice = isLowRam,
            totalRamMb = totalRamMb,
        )
    }

    private fun isHardwareAccelerated(info: MediaCodecInfo): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isHardwareAccelerated && !info.isSoftwareOnly
        } else {
            val lower = info.name.lowercase()
            !lower.startsWith("omx.google.") && !lower.startsWith("c2.android.") && !lower.contains(".sw.")
        }
    }

    private fun hasProfile(caps: MediaCodecInfo.CodecCapabilities, profile: Int): Boolean =
        caps.profileLevels?.any { it.profile == profile } == true
}
