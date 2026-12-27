package com.mytube.tv.core.innertube

import com.mytube.tv.core.innertube.JsonExt.get
import com.mytube.tv.core.model.CaptionTrack
import com.mytube.tv.core.model.CodecPref
import com.mytube.tv.core.model.ColorInfo
import com.mytube.tv.core.model.MediaStream
import com.mytube.tv.core.model.StoryboardSet
import com.mytube.tv.core.model.StreamBackend
import com.mytube.tv.core.model.StreamInfo
import com.mytube.tv.core.net.HttpClient
import com.mytube.tv.core.player.EjsSolver
import com.mytube.tv.core.proxy.LocalStreamProxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Multi-client InnerTube stream extraction waterfall ported from Stream-Tube-Desktop `src/api/streams.rs`:
 *
 * `AUTO` mode order:
 * 1. Unsigned + AV1 pref: `android_vr` AV1 probe (kept for reuse if non-AV1).
 * 2. `visionos` (HLS up to 4K, audio playlist probed!).
 * 3. Signed-in: `tv` v5 (`TVHTML5 5.20251120` + Bearer token + EJS solver).
 * 4. `ios` (alternating kept visitor vs fresh visitor, up to 5 attempts).
 * 5. `android` (360p muxed safety net kept behind TV / android_vr / NewPipe).
 * 6. Unsigned: `tv` v5 + EJS solver.
 * 7. `android_vr` (reuses AV1 probe if already fetched).
 * 8. Optional last-resort `NewPipeExtractor v0.27.1` fallback (GPLv3+).
 *
 * Features:
 * - 4-hour cache (skipped for live streams and when incognito mode is enabled).
 * - Per-video in-flight deduplication mutex so concurrent callers share one resolution.
 * - Automatic IPv4/IPv6 family flip once on YouTube bot-check (`LOGIN_REQUIRED` / `"not a bot"`).
 * - Full HDR (`PQ`, `HLG`, `BT.2020`) metadata preserved on adaptive streams.
 */
class StreamResolver(
    private val innerTube: InnerTube,
    private val ejsSolver: EjsSolver,
    private val http: HttpClient,
    private val proxy: LocalStreamProxy? = null,
    private val fallbackExtractor: StreamFallbackExtractor? = null,
    private val accessTokenProvider: suspend () -> String? = { null },
    private val backendProvider: () -> StreamBackend = { StreamBackend.AUTO },
    private val codecPrefProvider: () -> CodecPref = { CodecPref.AUTO },
    private val preferHdrProvider: () -> Boolean = { true },
    private val incognitoProvider: () -> Boolean = { false },
    private val enableNewPipeFallbackProvider: () -> Boolean = { true },
) {
    private val cache = ConcurrentHashMap<String, Pair<StreamInfo, Long>>()
    private val inflight = ConcurrentHashMap<String, Mutex>()
    private val switchingFamily = Mutex()
    private val iosVisitor = AtomicReference("")

    /** Returns cached playable streams or runs the waterfall with in-flight deduplication. */
    suspend fun resolve(videoId: String, forceRefresh: Boolean = false): StreamInfo {
        val incognito = incognitoProvider()
        if (!forceRefresh && !incognito) {
            cacheGet(videoId)?.let { return it }
        }
        val lock = inflight.computeIfAbsent(videoId) { Mutex() }
        return try {
            lock.withLock {
                if (!forceRefresh && !incognito) {
                    cacheGet(videoId)?.let { return@withLock it }
                }
                val info = resolveWithBotCheckRetry(videoId)
                if (!incognito && !info.isLive) {
                    cachePut(videoId, info)
                }
                info
            }
        } finally {
            if (inflight.size > 200) {
                inflight.entries.removeIf { !it.value.isLocked }
            }
        }
    }

    fun cacheGet(videoId: String): StreamInfo? {
        val (info, at) = cache[videoId] ?: return null
        return if (System.currentTimeMillis() - at < CACHE_TTL_MS) info else {
            cache.remove(videoId)
            null
        }
    }

    private fun cachePut(videoId: String, info: StreamInfo) {
        val now = System.currentTimeMillis()
        cache.entries.removeIf { now - it.value.second >= CACHE_TTL_MS }
        cache[videoId] = info to now
    }

    fun invalidate(videoId: String) {
        cache.remove(videoId)
    }

    fun clearCache() {
        cache.clear()
        iosVisitor.set("")
    }

    private suspend fun resolveWithBotCheckRetry(videoId: String): StreamInfo {
        val first = try {
            resolveOnce(videoId)
        } catch (e: Exception) {
            if (!isBotCheck(e.message.orEmpty())) throw e
            val before = http.effectiveFamily()
            switchingFamily.withLock {
                if (http.effectiveFamily() != before) {
                    return runCatching { resolveOnce(videoId) }.getOrElse { throw e }
                }
                if (!http.switchFamily()) throw e
                return try {
                    resolveOnce(videoId)
                } catch (_: Exception) {
                    http.switchFamily()
                    throw e
                }
            }
        }
        return first
    }

    private suspend fun resolveOnce(videoId: String): StreamInfo {
        val res = resolveWaterfall(videoId)
        // TV client returns live streams without an HLS manifest; grab one from visionOS/iOS.
        if (res.isLive && res.hlsUrl == null) {
            val hls = runCatching { visionos(videoId) }
                .recoverCatching { ios(videoId) }
                .getOrNull()
                ?.takeIf { it.hlsUrl != null }
            if (hls != null) return hls
        }
        return res
    }

    private suspend fun resolveWaterfall(videoId: String): StreamInfo {
        val backend = backendProvider()
        val codecPref = codecPrefProvider()
        val errors = ArrayList<String>()

        suspend fun attempt(label: String, block: suspend () -> StreamInfo): StreamInfo? =
            try {
                block()
            } catch (e: Exception) {
                val msg = e.message ?: e::class.java.simpleName
                errors += if (msg.startsWith("$label:")) msg else "$label: $msg"
                null
            }

        suspend fun tryNewPipe(): StreamInfo? {
            val fb = fallbackExtractor ?: return null
            if (!enableNewPipeFallbackProvider() && backend != StreamBackend.NEWPIPE) return null
            return attempt("NewPipe") { fb.extract(videoId) }
        }

        return when (backend) {
            StreamBackend.NEWPIPE -> tryNewPipe()
                ?: throw IOException(errors.joinToString("\n").ifBlank { "NewPipe fallback unavailable" })
            StreamBackend.VISIONOS -> attempt("visionOS") { visionos(videoId) }
                ?: attempt("iOS") { ios(videoId) }
                ?: attempt("Android VR") { androidVr(videoId) }
                ?: tryNewPipe()
                ?: throw IOException(errors.joinToString("\n"))
            StreamBackend.TV -> attempt("TV") { tv(videoId) }
                ?: attempt("visionOS") { visionos(videoId) }
                ?: attempt("iOS") { ios(videoId) }
                ?: tryNewPipe()
                ?: throw IOException(errors.joinToString("\n"))
            StreamBackend.ANDROID_VR -> attempt("Android VR") {
                androidVr(videoId).also {
                    if (it.video.isEmpty() && it.hlsUrl == null) throw IOException("No playable formats")
                }
            }
                ?: attempt("visionOS") { visionos(videoId) }
                ?: attempt("iOS") { ios(videoId) }
                ?: tryNewPipe()
                ?: throw IOException(errors.joinToString("\n"))
            StreamBackend.AUTO -> {
                val signedInToken = accessTokenProvider()
                val signedIn = !signedInToken.isNullOrBlank()
                var av1Probe: Result<StreamInfo>? = null

                // 1. AV1 preference probe on unsigned Android VR (Apple HLS omits AV1).
                if (!signedIn && codecPref == CodecPref.AV1) {
                    val probe = runCatching { androidVr(videoId) }
                    val hasAv1 = probe.getOrNull()?.video?.any { it.codecFamily == "av1" } == true
                    if (hasAv1) return probe.getOrThrow()
                    av1Probe = probe
                }

                // 2. visionOS HLS 4K (with audio playlist probe).
                attempt("visionOS") { visionos(videoId) }?.let { return it }

                // 3. Signed-in TV v5 + EJS solver (authenticated playback, bypasses bot check).
                if (signedIn) {
                    attempt("TV (signed in)") { tv(videoId, signedInToken) }?.let { return it }
                }

                // 4. iOS HLS alternating visitor id up to 5 attempts.
                attempt("iOS") { ios(videoId) }?.let { return it }

                // 5. Android 360p muxed held as last resort behind TV / android_vr / NewPipe.
                val androidFallback = attempt("Android") { android(videoId) }

                // 6. Unsigned TV v5 + EJS solver.
                if (!signedIn) {
                    attempt("TV") { tv(videoId, null) }?.let { return it }
                }

                // 7. Android VR (reuse AV1 probe if we already called it).
                val vrResult = av1Probe ?: runCatching { androidVr(videoId) }
                vrResult.getOrNull()?.takeIf { it.video.isNotEmpty() || it.hlsUrl != null }?.let { return it }
                vrResult.exceptionOrNull()?.let { errors += "Android VR: ${it.message}" }

                // 8. Optional GPLv3+ NewPipeExtractor last-resort fallback.
                tryNewPipe()?.let { return it }

                // Final safety net: 360p muxed Android stream if nothing better worked.
                androidFallback?.let { return it }

                throw IOException(errors.joinToString("\n").ifBlank { "No playable stream found for $videoId" })
            }
        }
    }

    // ───────────────────────── Individual clients ─────────────────────────

    internal suspend fun visionos(videoId: String): StreamInfo =
        hlsClient(videoId, ClientProfile.VISIONOS, label = "visionOS", source = "visionos", useAppVisitor = true)

    internal suspend fun ios(videoId: String): StreamInfo =
        hlsClient(videoId, ClientProfile.IOS, label = "iOS", source = "ios", useAppVisitor = false)

    private suspend fun hlsClient(
        videoId: String,
        profile: ClientProfile,
        label: String,
        source: String,
        useAppVisitor: Boolean,
    ): StreamInfo {
        suspend fun callPlayer(vd: String): JsonObject {
            val r = innerTube.call("player", profile, visitorData = vd.ifBlank { null }) {
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            }
            playabilityError(r, label)?.let { throw IOException(it) }
            return r
        }

        val response = if (useAppVisitor) {
            callPlayer(innerTube.visitorData().orEmpty())
        } else {
            var last: JsonObject? = null
            for (attempt in 0 until 5) {
                val kept = iosVisitor.get()
                val vd = if (attempt % 2 == 0) kept else ""
                val r = callPlayer(vd)
                if (JsonExt.s(r, "/streamingData/hlsManifestUrl") != null) {
                    if (vd.isEmpty()) {
                        JsonExt.s(r, "/responseContext/visitorData")?.let { iosVisitor.set(it) }
                    }
                    last = r
                    break
                }
                if (kept.isNotEmpty() && vd == kept && attempt >= 2) {
                    iosVisitor.compareAndSet(kept, "")
                }
                last = r
            }
            last ?: throw IOException("$label: no response")
        }

        val parsed = parsePlayerResponse(response)
        val hlsUrl = parsed.hlsUrl ?: throw IOException("$label: no HLS manifest")
        val (video, audio, origLang) = parseAndProbeHlsMaster(hlsUrl, !parsed.isLive)
        return parsed.copy(
            video = video,
            audio = audio,
            muxed = emptyList(),
            originalLanguage = parsed.originalLanguage ?: origLang,
            hlsOnly = true,
            source = source,
        )
    }

    private suspend fun parseAndProbeHlsMaster(
        masterUrl: String,
        isVod: Boolean,
    ): Triple<List<MediaStream>, List<MediaStream>, String?> = withContext(Dispatchers.IO) {
        val text = http.getText(masterUrl)
        if (isVod && text.contains("#EXT-X-STREAM-INF:")) {
            proxy?.rememberVodPlaylist(masterUrl, text)
        }
        val videos = ArrayList<MediaStream>()
        val audios = ArrayList<MediaStream>()
        var hlsOrigLang: String? = null
        val lines = text.lines()
        var idx = 0
        while (idx < lines.size) {
            val l = lines[idx].trim()
            idx++
            if (l.startsWith("#EXT-X-MEDIA") && l.contains("TYPE=AUDIO")) {
                val langCode = LocalStreamProxy.hlsAttr(l, "LANGUAGE")?.let(::cleanLang).orEmpty()
                val name = LocalStreamProxy.hlsAttr(l, "NAME")
                val isOrig = l.contains("acont=original") ||
                    l.contains("acont%3Doriginal") ||
                    (name != null && isOriginalAudioLabel(name))
                if (isOrig && langCode.isNotEmpty() && hlsOrigLang == null) {
                    hlsOrigLang = langCode
                }
                if (name != null && audios.none { it.audioTrackName == name && it.language == langCode }) {
                    audios += MediaStream(
                        url = LocalStreamProxy.hlsAttr(l, "URI").orEmpty(),
                        mimeType = "audio/hls",
                        isAudio = true,
                        isOriginalAudio = isOrig,
                        language = langCode.ifBlank { null },
                        audioTrackName = name,
                    )
                }
                continue
            }
            if (!l.startsWith("#EXT-X-STREAM-INF")) continue
            val uri = lines.getOrNull(idx)?.trim() ?: break
            idx++
            val res = LocalStreamProxy.hlsAttr(l, "RESOLUTION")?.split('x', limit = 2)
            val w = res?.getOrNull(0)?.toIntOrNull() ?: 0
            val h = res?.getOrNull(1)?.toIntOrNull() ?: 0
            val fps = LocalStreamProxy.hlsAttr(l, "FRAME-RATE")?.toDoubleOrNull()?.toInt() ?: 0
            val bw = LocalStreamProxy.hlsAttr(l, "BANDWIDTH")?.toLongOrNull() ?: 0L
            val codecs = LocalStreamProxy.hlsAttr(l, "CODECS").orEmpty()
            val qClass = LocalStreamProxy.qualityClass(w, h)
            val color = when {
                l.contains("VIDEO-RANGE=PQ") -> ColorInfo.HDR10_PQ
                l.contains("VIDEO-RANGE=HLG") -> ColorInfo.HLG
                ColorInfo.isHdrCodec(codecs) -> ColorInfo.HDR10_PQ
                else -> ColorInfo.SDR
            }
            val preferHdr = preferHdrProvider()
            val existingIdx = videos.indexOfFirst {
                LocalStreamProxy.qualityClass(it.width, it.height) == qClass && it.fps == fps && it.isHdr == color.isHdr
            }
            if (existingIdx >= 0) {
                val cur = videos[existingIdx]
                if (bw > cur.bitrate) {
                    videos[existingIdx] = cur.copy(url = uri, bitrate = bw, codec = codecs, colorInfo = color)
                }
            } else {
                videos += MediaStream(
                    url = uri,
                    mimeType = "application/vnd.apple.mpegurl",
                    codec = codecs,
                    bitrate = bw,
                    width = w,
                    height = h,
                    fps = fps,
                    qualityLabel = "${qClass}p${if (fps > 30) fps else ""}${if (color.isHdr && preferHdr) " HDR" else ""}",
                    colorInfo = color,
                )
            }
        }

        // Probe audio playlist for VOD streams so silent 404 manifests trigger fallback!
        if (isVod) {
            val mediaLines = lines.filter { it.startsWith("#EXT-X-MEDIA") && it.contains("TYPE=AUDIO") && it.contains("URI=\"") }
            val probeLine = mediaLines.firstOrNull { it.contains("acont=original") || it.contains("acont%3Doriginal") }
                ?: mediaLines.firstOrNull()
            val probeUri = probeLine?.let { LocalStreamProxy.hlsAttr(it, "URI") }
            if (!probeUri.isNullOrBlank()) {
                val (status, playlist) = http.getTextOrNull(probeUri)
                if (status !in 200..299 || !playlist.startsWith("#EXTM3U")) {
                    throw IOException("HLS audio playlist unavailable (HTTP $status)")
                }
                proxy?.rememberMediaPlaylist(probeUri, playlist)
            }
        }
        Triple(
            videos.sortedWith(compareByDescending<MediaStream> { it.height }.thenByDescending { it.fps }.thenByDescending { it.bitrate }),
            if (audios.size < 2) emptyList() else audios,
            hlsOrigLang,
        )
    }

    internal suspend fun androidVr(videoId: String): StreamInfo {
        val vd = innerTube.visitorData().orEmpty()
        val r = innerTube.call("player", ClientProfile.ANDROID_VR, visitorData = vd.ifBlank { null }) {
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        playabilityError(r, "Android VR")?.let { throw IOException(it) }
        val info = parsePlayerResponse(r).copy(source = "android_vr")
        if (info.video.isNotEmpty() && info.audio.isEmpty() && info.muxed.isEmpty() && info.hlsUrl == null) {
            throw IOException("Android VR: no audio formats")
        }
        return info
    }

    internal suspend fun android(videoId: String): StreamInfo {
        val vd = innerTube.visitorData().orEmpty()
        val r = innerTube.call("player", ClientProfile.ANDROID, visitorData = vd.ifBlank { null }) {
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        playabilityError(r, "Android")?.let { throw IOException(it) }
        val info = parsePlayerResponse(r).copy(video = emptyList(), audio = emptyList(), source = "android")
        if (info.muxed.isEmpty() && info.hlsUrl == null) {
            throw IOException("Android: no playable formats")
        }
        return info
    }

    internal suspend fun tv(videoId: String, token: String? = null): StreamInfo {
        val authToken = token ?: accessTokenProvider()
        val label = if (!authToken.isNullOrBlank()) "TV (signed in)" else "TV"
        val player = ejsSolver.fetchPlayer()
        val response = innerTube.call(
            endpoint = "player",
            profile = ClientProfile.TVHTML5_V5,
            auth = authToken?.let { InnerTubeAuth.Bearer(it) },
        ) {
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            if (player.sts != null) {
                put("playbackContext", buildJsonObject {
                    put("contentPlaybackContext", buildJsonObject {
                        put("signatureTimestamp", player.sts)
                    })
                })
            }
        }
        playabilityError(response, label)?.let { throw IOException(it) }
        val unlocked = unlockStreamUrls(response, player)
        val info = parsePlayerResponse(unlocked).copy(source = if (!authToken.isNullOrBlank()) "tv-account" else "tv")
        if (info.video.isEmpty() && info.muxed.isEmpty() && info.hlsUrl == null) {
            throw IOException("$label: no playable formats")
        }
        if (info.video.isNotEmpty() && info.audio.isEmpty() && info.muxed.isEmpty() && info.hlsUrl == null) {
            throw IOException("$label: no audio formats")
        }
        return info
    }

    private suspend fun unlockStreamUrls(response: JsonObject, player: com.mytube.tv.core.player.PlayerScript): JsonObject {
        val sd = response["streamingData"] as? JsonObject ?: return response
        data class Entry(val rawUrl: String, val n: String?, val sig: String?, val sp: String)

        fun extract(f: JsonObject): Entry? {
            val directUrl = JsonExt.str(f["url"])
            val (baseUrl, sig, sp) = if (directUrl != null) {
                Triple(directUrl, null, "signature")
            } else {
                val cipher = JsonExt.str(f["signatureCipher"]) ?: return null
                val params = cipher.split('&').mapNotNull { kv ->
                    val idx = kv.indexOf('=')
                    if (idx < 0) null else HttpClient.urldecode(kv.substring(0, idx)) to HttpClient.urldecode(kv.substring(idx + 1))
                }.toMap()
                val u = params["url"] ?: return null
                val s = params["s"] ?: return null
                Triple(u, s, params["sp"] ?: "signature")
            }
            val uri = runCatching { URI(baseUrl) }.getOrNull() ?: return null
            val nChallenge = uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("n=") }
                ?.substringAfter('=')?.let(HttpClient::urldecode)
            return Entry(baseUrl, nChallenge, sig, sp)
        }

        val adaptive = (sd["adaptiveFormats"] as? JsonArray).orEmpty().map { (it as? JsonObject)?.let(::extract) }
        val muxed = (sd["formats"] as? JsonArray).orEmpty().map { (it as? JsonObject)?.let(::extract) }
        val nList = (adaptive + muxed).filterNotNull().mapNotNull { it.n }
        val sigList = (adaptive + muxed).filterNotNull().mapNotNull { it.sig }
        val solved = if (nList.isEmpty() && sigList.isEmpty()) {
            com.mytube.tv.core.player.SolvedChallenges()
        } else {
            ejsSolver.solve(player, nList, sigList)
        }

        fun patchList(arr: JsonArray?, entries: List<Entry?>): JsonArray = JsonArray(
            arr.orEmpty().mapIndexed { i, el ->
                val obj = el as? JsonObject ?: return@mapIndexed el
                val entry = entries.getOrNull(i) ?: return@mapIndexed obj
                val nVal = entry.n?.let { solved.n[it] }
                val sigVal = entry.sig?.let { solved.sig[it] }
                if ((entry.n != null && nVal == null) || (entry.sig != null && sigVal == null)) {
                    JsonObject(obj - "url")
                } else {
                    val patched = replaceQueryParams(entry.rawUrl, nVal, if (entry.sig != null) entry.sp to sigVal!! else null)
                    JsonObject(obj + ("url" to kotlinx.serialization.json.JsonPrimitive(patched)))
                }
            },
        )

        val newSd = buildMap {
            putAll(sd)
            sd["adaptiveFormats"]?.let { put("adaptiveFormats", patchList(it as? JsonArray, adaptive)) }
            sd["formats"]?.let { put("formats", patchList(it as? JsonArray, muxed)) }
        }
        return JsonObject(response + ("streamingData" to JsonObject(newSd)))
    }

    internal fun replaceQueryParams(url: String, nSolved: String?, sigSolved: Pair<String, String>?): String {
        val base = url.substringBefore('?')
        val query = url.substringAfter('?', "")
        val pairs = if (query.isEmpty()) mutableListOf() else query.split('&').map {
            val k = it.substringBefore('=')
            val v = it.substringAfter('=', "")
            k to v
        }.toMutableList()
        if (nSolved != null) {
            val idx = pairs.indexOfFirst { it.first == "n" }
            val enc = HttpClient.urlencode(nSolved)
            if (idx >= 0) pairs[idx] = "n" to enc else pairs += "n" to enc
        }
        if (sigSolved != null) {
            val (sp, sig) = sigSolved
            pairs.removeAll { it.first == sp }
            pairs += sp to HttpClient.urlencode(sig)
        }
        return if (pairs.isEmpty()) base else "$base?${pairs.joinToString("&") { "${it.first}=${it.second}" }}"
    }

    companion object {
        const val CACHE_TTL_MS = 4L * 3_600_000L

        internal fun isBotCheck(error: String): Boolean {
            val e = error.lowercase()
            return e.contains("not a bot") || e.contains("login_required")
        }

        internal fun playabilityError(r: JsonObject, label: String): String? {
            val status = JsonExt.s(r, "/playabilityStatus/status").orEmpty()
            if (status == "OK") return null
            val reason = JsonExt.s(r, "/playabilityStatus/reason").orEmpty()
            val detail = when {
                reason.isEmpty() -> status
                status.isEmpty() -> reason
                reason.equals(status, ignoreCase = true) -> reason
                else -> "$reason ($status)"
            }
            return "$label: $detail"
        }

        internal fun parsePlayerResponse(r: JsonObject): StreamInfo {
            val vd = r["videoDetails"]
            val sd = r["streamingData"]
            val videoList = ArrayList<MediaStream>()
            val audioList = ArrayList<MediaStream>()
            val muxedList = ArrayList<MediaStream>()

            for (el in JsonExt.arr(sd?.get("adaptiveFormats"))) {
                val sf = parseFormat(el as? JsonObject ?: continue, muxed = false) ?: continue
                if (sf.isAudio) audioList += sf else videoList += sf
            }
            for (el in JsonExt.arr(sd?.get("formats"))) {
                val sf = parseFormat(el as? JsonObject ?: continue, muxed = true) ?: continue
                muxedList += sf
            }

            val captions = JsonExt.arr(JsonExt.at(r, "/captions/playerCaptionsTracklistRenderer/captionTracks")).mapNotNull { t ->
                val url = JsonExt.str(t["baseUrl"])?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val base = url.replace("&fmt=srv3", "")
                CaptionTrack(
                    url = "$base&fmt=vtt",
                    json3Url = "$base&fmt=json3",
                    srv3Url = "$base&fmt=srv3",
                    language = JsonExt.str(t["languageCode"]).orEmpty(),
                    label = JsonExt.text(t["name"]),
                    autoGenerated = JsonExt.str(t["kind"]) == "asr",
                )
            }

            val storyboard = JsonExt.s(r, "/storyboards/playerStoryboardSpecRenderer/spec")?.let(::parseStoryboard)
            val originalLang = extractOriginalLang(r)
            val defAudioIdx = (JsonExt.long(JsonExt.at(r, "/captions/playerCaptionsTracklistRenderer/defaultAudioTrackIndex")) ?: 0L).toInt()
            val defaultCaptionIndex = JsonExt.arr(JsonExt.at(r, "/captions/playerCaptionsTracklistRenderer/audioTracks"))
                .let { tracks ->
                    val orig = tracks.firstOrNull { JsonExt.str(it["audioTrackId"])?.endsWith(".4") == true }
                        ?: originalLang?.let { lang ->
                            tracks.firstOrNull { JsonExt.str(it["audioTrackId"])?.substringBefore('.')?.equals(lang, true) == true }
                        }
                        ?: tracks.getOrNull(defAudioIdx)
                    JsonExt.long(orig?.get("defaultCaptionTrackIndex"))?.toInt()?.takeIf { it in captions.indices }
                }

            return StreamInfo(
                id = JsonExt.str(vd?.get("videoId")).orEmpty(),
                title = JsonExt.str(vd?.get("title")).orEmpty(),
                author = JsonExt.str(vd?.get("author")).orEmpty(),
                channelId = JsonExt.str(vd?.get("channelId")).orEmpty(),
                lengthSecs = JsonExt.str(vd?.get("lengthSeconds"))?.toLongOrNull() ?: 0L,
                viewCount = JsonExt.str(vd?.get("viewCount"))?.toLongOrNull(),
                description = JsonExt.str(vd?.get("shortDescription")).orEmpty(),
                isLive = JsonExt.bool(vd?.get("isLive")) == true,
                hlsUrl = JsonExt.str(sd?.get("hlsManifestUrl")),
                dashUrl = JsonExt.str(sd?.get("dashManifestUrl")),
                video = videoList.sortedWith(compareByDescending<MediaStream> { it.height }.thenByDescending { it.fps }.thenByDescending { it.bitrate }),
                audio = audioList.sortedByDescending { it.bitrate },
                muxed = muxedList,
                captions = captions,
                storyboard = storyboard,
                loudnessDb = JsonExt.double(JsonExt.at(r, "/playerConfig/audioConfig/loudnessDb")),
                originalLanguage = originalLang,
                defaultCaptionIndex = defaultCaptionIndex,
                endScreen = InnerTube.parseEndScreens(r),
            )
        }

        private fun parseFormat(f: JsonObject, muxed: Boolean): MediaStream? {
            val url = JsonExt.str(f["url"]) ?: return null
            val mimeFull = JsonExt.str(f["mimeType"]).orEmpty()
            val (mime, codecs) = if (';' in mimeFull) {
                mimeFull.substringBefore(';').trim() to
                    mimeFull.substringAfter(';').trim().removePrefix("codecs=").trim('"')
            } else {
                mimeFull to ""
            }
            val isAudio = mime.startsWith("audio")
            val colorObj = f["colorInfo"] as? JsonObject
            val colorInfo = ColorInfo.fromInnerTube(
                primaries = JsonExt.str(colorObj?.get("primaries")),
                transfer = JsonExt.str(colorObj?.get("transferCharacteristics")),
                matrix = JsonExt.str(colorObj?.get("matrixCoefficients")),
                codecs = codecs,
            )
            val initRange = f["initRange"] as? JsonObject
            val indexRange = f["indexRange"] as? JsonObject
            val trackObj = f["audioTrack"] as? JsonObject
            val trackId = JsonExt.str(trackObj?.get("id"))
            val xtags = JsonExt.str(f["xtags"]).orEmpty()
            val langFromTrack = trackId?.substringBefore('.')?.let(::cleanLang)
                ?: xtags.split(':').firstNotNullOfOrNull { it.removePrefix("lang=").takeIf { v -> v != it }?.let(::cleanLang) }

            return MediaStream(
                url = url,
                itag = (JsonExt.long(f["itag"]) ?: 0L).toInt(),
                mimeType = mime,
                codec = codecs,
                bitrate = JsonExt.long(f["bitrate"]) ?: 0L,
                width = (JsonExt.long(f["width"]) ?: 0L).toInt(),
                height = (JsonExt.long(f["height"]) ?: 0L).toInt(),
                fps = (JsonExt.long(f["fps"]) ?: 0L).toInt(),
                qualityLabel = JsonExt.str(f["qualityLabel"]).orEmpty(),
                contentLength = JsonExt.str(f["contentLength"])?.toLongOrNull() ?: -1L,
                initStart = JsonExt.str(initRange?.get("start"))?.toIntOrNull() ?: -1,
                initEnd = JsonExt.str(initRange?.get("end"))?.toIntOrNull() ?: -1,
                indexStart = JsonExt.str(indexRange?.get("start"))?.toIntOrNull() ?: -1,
                indexEnd = JsonExt.str(indexRange?.get("end"))?.toIntOrNull() ?: -1,
                audioSampleRate = JsonExt.str(f["audioSampleRate"])?.toIntOrNull() ?: 0,
                audioChannels = (JsonExt.long(f["audioChannels"]) ?: 2L).toInt(),
                audioTrackId = trackId,
                audioTrackName = JsonExt.str(trackObj?.get("displayName")),
                isOriginalAudio = xtags.contains("acont=original") ||
                    (trackId?.endsWith(".4") == true) ||
                    (JsonExt.bool(trackObj?.get("audioIsDefault")) ?: true),
                isAutoDubbed = JsonExt.bool(trackObj?.get("isAutoDubbed")) == true,
                language = langFromTrack,
                isAudio = isAudio && !muxed,
                isMuxed = muxed,
                colorInfo = colorInfo,
            )
        }

        fun parseStoryboard(spec: String): StoryboardSet? {
            val parts = spec.split('|')
            if (parts.size < 2) return null
            val base = parts[0]
            val lastIdx = parts.size - 2
            val fields = parts.last().split('#')
            if (fields.size < 8) return null
            val w = fields[0].toIntOrNull() ?: return null
            val h = fields[1].toIntOrNull() ?: return null
            val count = fields[2].toIntOrNull() ?: return null
            val cols = fields[3].toIntOrNull() ?: return null
            val rows = fields[4].toIntOrNull() ?: return null
            val interval = fields[5].toIntOrNull() ?: return null
            val template = base.replace("\$L", lastIdx.toString()).replace("\$N", fields[6]) + "&sigh=${fields[7]}"
            return StoryboardSet(
                urlTemplate = template,
                frameWidth = w,
                frameHeight = h,
                totalCount = count,
                durationPerFrameMs = interval,
                framesPerPageX = cols,
                framesPerPageY = rows,
            )
        }

        internal fun isOriginalAudioLabel(name: String): Boolean {
            val low = name.lowercase()
            return low.contains("original") || low.contains("gốc") || low.contains("orijinal") ||
                low.contains("(orig)") || low.contains("оригинал") || low.contains("原声") ||
                low.contains("オリジナル") || low.contains("원본") || low.contains("الأصلية")
        }

        private fun cleanLang(code: String): String? {
            val c = code.trim().removeSuffix("-orig").trim()
            if (c.isEmpty()) return null
            return if (c.lowercase() in setOf("und", "zxx", "mul", "qaa", "none", "unknown")) null else c
        }

        private fun extractOriginalLang(r: JsonObject): String? {
            val sd = r["streamingData"]
            val fmts = JsonExt.arr(sd?.get("adaptiveFormats")) + JsonExt.arr(sd?.get("formats"))
            var fallbackDefault: String? = null
            for (f in fmts) {
                val mime = JsonExt.str(f["mimeType"]).orEmpty()
                if (!mime.startsWith("audio")) continue
                val xtags = JsonExt.str(f["xtags"]).orEmpty()
                val trackId = JsonExt.str(JsonExt.at(f, "/audioTrack/id")).orEmpty()
                val display = JsonExt.str(JsonExt.at(f, "/audioTrack/displayName")).orEmpty()
                val isDef = JsonExt.bool(JsonExt.at(f, "/audioTrack/audioIsDefault")) == true
                val isAuto = JsonExt.bool(JsonExt.at(f, "/audioTrack/isAutoDubbed")) == true
                val lang = trackId.substringBefore('.').let(::cleanLang)
                    ?: xtags.split(':').firstNotNullOfOrNull { it.removePrefix("lang=").takeIf { v -> v != it }?.let(::cleanLang) }
                    ?: continue
                if (xtags.contains("acont=original") || isOriginalAudioLabel(display) || trackId.endsWith(".4")) {
                    return lang
                }
                if (isDef && !isAuto && fallbackDefault == null) fallbackDefault = lang
            }
            return fallbackDefault
        }
    }
}
