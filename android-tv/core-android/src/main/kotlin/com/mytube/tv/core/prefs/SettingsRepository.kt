package com.mytube.tv.core.prefs

import android.app.ActivityManager
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mytube.tv.core.model.CodecPref
import com.mytube.tv.core.model.SegmentAction
import com.mytube.tv.core.model.SponsorCategory
import com.mytube.tv.core.model.StreamBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import java.util.Locale

private val Context.myTubeDataStore: DataStore<Preferences> by preferencesDataStore(name = "mytube_settings")

/** Accent presets aligned with `docs/tv-design-system.md`. */
enum class TvAccent(val id: String, val argb: Long, val label: String) {
    RED("red", 0xFFFF0033L, "YouTube Red"),
    BLUE("blue", 0xFF3EA6FFL, "Sky Blue"),
    VIOLET("violet", 0xFFA855F7L, "Violet"),
    EMERALD("emerald", 0xFF10B981L, "Emerald"),
    AMBER("amber", 0xFFF59E0BL, "Amber"),
    ROSE("rose", 0xFFF43F5EL, "Rose"),
    CYAN("cyan", 0xFF06B6D4L, "Cyan");

    companion object {
        fun fromId(id: String?): TvAccent = entries.firstOrNull { it.id.equals(id, true) } ?: RED
    }
}

data class AppSettings(
    // Theme & Appearance
    /** "dark" (#0F0F0F) | "oled" (#000000) */
    val theme: String = "dark",
    val accentId: String = TvAccent.RED.id,
    /** "vi" | "en" */
    val language: String = defaultLanguage(),
    val region: String = defaultRegion(),
    /** Ambient glow behind player; defaults to OFF on low-RAM devices. */
    val ambientGlow: Boolean = false,
    /** OLED black pixel-shifting screensaver idle delay in seconds (0 = disabled). */
    val screensaverDelaySec: Int = 180,
    // Feed & Content Filters
    val hideShorts: Boolean = false,
    val hideLive: Boolean = false,
    val hideUpcoming: Boolean = false,
    val hideWatched: Boolean = false,
    val blockedKeywords: Set<String> = emptySet(),
    val dislikedVideos: Set<String> = emptySet(),
    val notInterested: Set<String> = emptySet(),
    // Playback
    /** 0 = Auto/Max, else 2160 / 1440 / 1080 / 720 / 480 / 360 */
    val qualityMaxHeight: Int = 0,
    val preferredCodec: CodecPref = CodecPref.AUTO,
    val preferHdr: Boolean = true,
    val enhancedBitrate: Boolean = false,
    val streamBackend: StreamBackend = StreamBackend.AUTO,
    val enableNewPipeFallback: Boolean = true,
    val audioOnly: Boolean = false,
    val defaultSpeed: Float = 1f,
    val holdSpeed: Float = 2f,
    val autoplayNext: Boolean = true,
    val showEndScreens: Boolean = true,
    val loop: Boolean = false,
    val resumePlayback: Boolean = true,
    val forceOriginalAudio: Boolean = true,
    val captionsByDefault: Boolean = false,
    val captionLanguage: String = "",
    val captionScale: Float = 1f,
    val captionBackground: Boolean = true,
    val seekbarThumbnails: Boolean = true,
    val seekbarChapters: Boolean = true,
    val seekbarHeatmap: Boolean = true,
    val controlsTimeoutSec: Int = 4,
    val sleepTimerMinutes: Int = 0,
    val shortsAutoAdvance: Boolean = true,
    // SponsorBlock (all 11 categories)
    val sbEnabled: Boolean = true,
    val sbActions: Map<String, SegmentAction> = SponsorCategory.defaultActions(),
    val sbShowToast: Boolean = true,
    val sbMinDurationSec: Float = 0f,
    val sbServer: String = "https://sponsor.ajay.app",
    val sbUserId: String = "",
    // DeArrow
    val daTitles: Boolean = false,
    val daThumbnails: Boolean = false,
    val daServer: String = "https://sponsor.ajay.app",
    val daThumbServer: String = "https://dearrow-thumb.ajay.app",
    // Return YouTube Dislike
    val rydEnabled: Boolean = true,
    val rydPercentage: Boolean = false,
    // Privacy & Incognito
    val incognito: Boolean = false,
    val saveWatchHistory: Boolean = true,
    val saveSearchHistory: Boolean = true,
    // Network
    val ipv4Only: Boolean = false,
    /** "none" | "http" | "socks" */
    val proxyType: String = "none",
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    // Optional custom OAuth override (blank = public TV client creds)
    val oauthClientId: String = "",
    val oauthClientSecret: String = "",
    // Updates (defaults to official public GitHub repository; clear to disable)
    val updateRepo: String = com.mytube.tv.core.update.AppUpdater.DEFAULT_REPO,
    val updateIncludePrerelease: Boolean = false,
    val lastUpdateCheckMs: Long = 0L,
    val checkUpdates: Boolean = true,
    val deleteApkAfterInstall: Boolean = true,
) {
    val accent: TvAccent get() = TvAccent.fromId(accentId)
    val isOled: Boolean get() = theme == "oled"
    fun sbAction(category: SponsorCategory): SegmentAction = sbActions[category.key] ?: category.defaultAction

    companion object {
        fun defaultLanguage(): String =
            if (Locale.getDefault().language.equals("vi", ignoreCase = true)) "vi" else "en"

        fun defaultRegion(): String =
            if (defaultLanguage() == "vi") "VN" else Locale.getDefault().country.ifBlank { "US" }
    }
}

object SettingKeys {
    val theme = stringPreferencesKey("theme")
    val accentId = stringPreferencesKey("accent_id")
    val language = stringPreferencesKey("language")
    val region = stringPreferencesKey("region")
    val ambientGlow = booleanPreferencesKey("ambient_glow")
    val screensaverDelaySec = intPreferencesKey("screensaver_delay_sec")
    val hideShorts = booleanPreferencesKey("hide_shorts")
    val hideLive = booleanPreferencesKey("hide_live")
    val hideUpcoming = booleanPreferencesKey("hide_upcoming")
    val hideWatched = booleanPreferencesKey("hide_watched")
    val blockedKeywords = stringSetPreferencesKey("blocked_keywords")
    val dislikedVideos = stringSetPreferencesKey("disliked_videos")
    val notInterested = stringSetPreferencesKey("not_interested")
    val qualityMaxHeight = intPreferencesKey("quality_max_height")
    val preferredCodec = stringPreferencesKey("preferred_codec")
    val preferHdr = booleanPreferencesKey("prefer_hdr")
    val enhancedBitrate = booleanPreferencesKey("enhanced_bitrate")
    val streamBackend = stringPreferencesKey("stream_backend")
    val enableNewPipeFallback = booleanPreferencesKey("enable_newpipe_fallback")
    val audioOnly = booleanPreferencesKey("audio_only")
    val defaultSpeed = floatPreferencesKey("default_speed")
    val holdSpeed = floatPreferencesKey("hold_speed")
    val autoplayNext = booleanPreferencesKey("autoplay_next")
    val showEndScreens = booleanPreferencesKey("show_end_screens")
    val loop = booleanPreferencesKey("loop")
    val resumePlayback = booleanPreferencesKey("resume_playback")
    val forceOriginalAudio = booleanPreferencesKey("force_original_audio")
    val captionsByDefault = booleanPreferencesKey("captions_default")
    val captionLanguage = stringPreferencesKey("caption_language")
    val captionScale = floatPreferencesKey("caption_scale")
    val captionBackground = booleanPreferencesKey("caption_background")
    val seekbarThumbnails = booleanPreferencesKey("seekbar_thumbnails")
    val seekbarChapters = booleanPreferencesKey("seekbar_chapters")
    val seekbarHeatmap = booleanPreferencesKey("seekbar_heatmap")
    val controlsTimeoutSec = intPreferencesKey("controls_timeout_sec")
    val sleepTimerMinutes = intPreferencesKey("sleep_timer_minutes")
    val shortsAutoAdvance = booleanPreferencesKey("shorts_auto_advance")
    val sbEnabled = booleanPreferencesKey("sb_enabled")
    val sbActions = stringPreferencesKey("sb_actions")
    val sbShowToast = booleanPreferencesKey("sb_toast")
    val sbMinDurationSec = floatPreferencesKey("sb_min_duration_sec")
    val sbServer = stringPreferencesKey("sb_server")
    val sbUserId = stringPreferencesKey("sb_user_id")
    val daTitles = booleanPreferencesKey("da_titles")
    val daThumbnails = booleanPreferencesKey("da_thumbnails")
    val daServer = stringPreferencesKey("da_server")
    val daThumbServer = stringPreferencesKey("da_thumb_server")
    val rydEnabled = booleanPreferencesKey("ryd_enabled")
    val rydPercentage = booleanPreferencesKey("ryd_percentage")
    val incognito = booleanPreferencesKey("incognito")
    val saveWatchHistory = booleanPreferencesKey("save_watch_history")
    val saveSearchHistory = booleanPreferencesKey("save_search_history")
    val ipv4Only = booleanPreferencesKey("ipv4_only")
    val proxyType = stringPreferencesKey("proxy_type")
    val proxyHost = stringPreferencesKey("proxy_host")
    val proxyPort = intPreferencesKey("proxy_port")
    val oauthClientId = stringPreferencesKey("oauth_client_id")
    val oauthClientSecret = stringPreferencesKey("oauth_client_secret")
    val updateRepo = stringPreferencesKey("update_repo")
    val updateIncludePrerelease = booleanPreferencesKey("update_include_prerelease")
    val lastUpdateCheckMs = longPreferencesKey("last_update_check_ms")
    val checkUpdates = booleanPreferencesKey("check_updates")
    val deleteApkAfterInstall = booleanPreferencesKey("delete_apk_after_install")
}

fun encodeSbActions(map: Map<String, SegmentAction>): String =
    map.entries.joinToString(",") { "${it.key}:${it.value.name}" }

fun decodeSbActions(raw: String?): Map<String, SegmentAction> {
    val result = SponsorCategory.defaultActions().toMutableMap()
    raw?.split(',')?.forEach { pair ->
        val k = pair.substringBefore(':')
        val v = runCatching { SegmentAction.valueOf(pair.substringAfter(':')) }.getOrNull()
        if (v != null && k.isNotBlank()) result[k] = v
    }
    return result
}

fun Preferences.toAppSettings(lowRamDevice: Boolean): AppSettings {
    val d = AppSettings(ambientGlow = !lowRamDevice)
    return AppSettings(
        theme = this[SettingKeys.theme] ?: d.theme,
        accentId = this[SettingKeys.accentId] ?: d.accentId,
        language = this[SettingKeys.language] ?: d.language,
        region = this[SettingKeys.region] ?: d.region,
        ambientGlow = this[SettingKeys.ambientGlow] ?: d.ambientGlow,
        screensaverDelaySec = this[SettingKeys.screensaverDelaySec] ?: d.screensaverDelaySec,
        hideShorts = this[SettingKeys.hideShorts] ?: d.hideShorts,
        hideLive = this[SettingKeys.hideLive] ?: d.hideLive,
        hideUpcoming = this[SettingKeys.hideUpcoming] ?: d.hideUpcoming,
        hideWatched = this[SettingKeys.hideWatched] ?: d.hideWatched,
        blockedKeywords = this[SettingKeys.blockedKeywords] ?: d.blockedKeywords,
        dislikedVideos = this[SettingKeys.dislikedVideos] ?: d.dislikedVideos,
        notInterested = this[SettingKeys.notInterested] ?: d.notInterested,
        qualityMaxHeight = this[SettingKeys.qualityMaxHeight] ?: d.qualityMaxHeight,
        preferredCodec = CodecPref.fromId(this[SettingKeys.preferredCodec]),
        preferHdr = this[SettingKeys.preferHdr] ?: d.preferHdr,
        enhancedBitrate = this[SettingKeys.enhancedBitrate] ?: d.enhancedBitrate,
        streamBackend = StreamBackend.fromId(this[SettingKeys.streamBackend]),
        enableNewPipeFallback = this[SettingKeys.enableNewPipeFallback] ?: d.enableNewPipeFallback,
        audioOnly = this[SettingKeys.audioOnly] ?: d.audioOnly,
        defaultSpeed = this[SettingKeys.defaultSpeed] ?: d.defaultSpeed,
        holdSpeed = this[SettingKeys.holdSpeed] ?: d.holdSpeed,
        autoplayNext = this[SettingKeys.autoplayNext] ?: d.autoplayNext,
        showEndScreens = this[SettingKeys.showEndScreens] ?: d.showEndScreens,
        loop = this[SettingKeys.loop] ?: d.loop,
        resumePlayback = this[SettingKeys.resumePlayback] ?: d.resumePlayback,
        forceOriginalAudio = this[SettingKeys.forceOriginalAudio] ?: d.forceOriginalAudio,
        captionsByDefault = this[SettingKeys.captionsByDefault] ?: d.captionsByDefault,
        captionLanguage = this[SettingKeys.captionLanguage] ?: d.captionLanguage,
        captionScale = this[SettingKeys.captionScale] ?: d.captionScale,
        captionBackground = this[SettingKeys.captionBackground] ?: d.captionBackground,
        seekbarThumbnails = this[SettingKeys.seekbarThumbnails] ?: d.seekbarThumbnails,
        seekbarChapters = this[SettingKeys.seekbarChapters] ?: d.seekbarChapters,
        seekbarHeatmap = this[SettingKeys.seekbarHeatmap] ?: d.seekbarHeatmap,
        controlsTimeoutSec = this[SettingKeys.controlsTimeoutSec] ?: d.controlsTimeoutSec,
        sleepTimerMinutes = this[SettingKeys.sleepTimerMinutes] ?: d.sleepTimerMinutes,
        shortsAutoAdvance = this[SettingKeys.shortsAutoAdvance] ?: d.shortsAutoAdvance,
        sbEnabled = this[SettingKeys.sbEnabled] ?: d.sbEnabled,
        sbActions = decodeSbActions(this[SettingKeys.sbActions]),
        sbShowToast = this[SettingKeys.sbShowToast] ?: d.sbShowToast,
        sbMinDurationSec = this[SettingKeys.sbMinDurationSec] ?: d.sbMinDurationSec,
        sbServer = this[SettingKeys.sbServer] ?: d.sbServer,
        sbUserId = this[SettingKeys.sbUserId] ?: d.sbUserId,
        daTitles = this[SettingKeys.daTitles] ?: d.daTitles,
        daThumbnails = this[SettingKeys.daThumbnails] ?: d.daThumbnails,
        daServer = this[SettingKeys.daServer] ?: d.daServer,
        daThumbServer = this[SettingKeys.daThumbServer] ?: d.daThumbServer,
        rydEnabled = this[SettingKeys.rydEnabled] ?: d.rydEnabled,
        rydPercentage = this[SettingKeys.rydPercentage] ?: d.rydPercentage,
        incognito = this[SettingKeys.incognito] ?: d.incognito,
        saveWatchHistory = this[SettingKeys.saveWatchHistory] ?: d.saveWatchHistory,
        saveSearchHistory = this[SettingKeys.saveSearchHistory] ?: d.saveSearchHistory,
        ipv4Only = this[SettingKeys.ipv4Only] ?: d.ipv4Only,
        proxyType = this[SettingKeys.proxyType] ?: d.proxyType,
        proxyHost = this[SettingKeys.proxyHost] ?: d.proxyHost,
        proxyPort = this[SettingKeys.proxyPort] ?: d.proxyPort,
        oauthClientId = this[SettingKeys.oauthClientId] ?: d.oauthClientId,
        oauthClientSecret = this[SettingKeys.oauthClientSecret] ?: d.oauthClientSecret,
        updateRepo = this[SettingKeys.updateRepo] ?: d.updateRepo,
        updateIncludePrerelease = this[SettingKeys.updateIncludePrerelease] ?: d.updateIncludePrerelease,
        lastUpdateCheckMs = this[SettingKeys.lastUpdateCheckMs] ?: d.lastUpdateCheckMs,
        checkUpdates = this[SettingKeys.checkUpdates] ?: d.checkUpdates,
        deleteApkAfterInstall = this[SettingKeys.deleteApkAfterInstall] ?: d.deleteApkAfterInstall,
    )
}

class SettingsRepository(
    context: Context,
    scope: CoroutineScope,
    val isLowRamDevice: Boolean = detectLowRamDevice(context),
) {
    private val store = context.myTubeDataStore
    private val initial: AppSettings = runBlocking { store.data.first().toAppSettings(isLowRamDevice) }

    val settings: StateFlow<AppSettings> = store.data
        .map { it.toAppSettings(isLowRamDevice) }
        .stateIn(scope, SharingStarted.Eagerly, initial)

    val current: AppSettings get() = settings.value

    suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        store.edit { it[key] = value }
    }

    suspend fun edit(block: (MutablePreferences) -> Unit) {
        store.edit(block)
    }

    suspend fun setSbAction(category: SponsorCategory, action: SegmentAction) {
        val next = current.sbActions.toMutableMap().apply { put(category.key, action) }
        set(SettingKeys.sbActions, encodeSbActions(next))
    }

    suspend fun setIncognito(enabled: Boolean) {
        set(SettingKeys.incognito, enabled)
    }

    suspend fun resetAll() {
        store.edit { it.clear() }
    }

    suspend fun snapshot(): Map<String, Any> = store.data.first().asMap().mapKeys { it.key.name }

    suspend fun restore(values: Map<String, Any?>) {
        store.edit { prefs ->
            for ((name, v) in values) {
                when (v) {
                    is Boolean -> prefs[booleanPreferencesKey(name)] = v
                    is Int -> prefs[intPreferencesKey(name)] = v
                    is Long -> prefs[longPreferencesKey(name)] = v
                    is Float -> prefs[floatPreferencesKey(name)] = v
                    is String -> prefs[stringPreferencesKey(name)] = v
                    is Set<*> -> prefs[stringSetPreferencesKey(name)] = v.filterIsInstance<String>().toSet()
                }
            }
        }
    }

    companion object {
        fun detectLowRamDevice(context: Context): Boolean {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true
            if (am.isLowRamDevice) return true
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            // Treat <= 2.5 GB TV boxes/sticks as low-RAM so Ambient Glow defaults to OFF.
            return info.totalMem <= (2_684_354_560L)
        }
    }
}
