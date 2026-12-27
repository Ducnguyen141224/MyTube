package com.mytube.tv.core.account

import com.mytube.tv.core.innertube.ClientProfile
import com.mytube.tv.core.innertube.InnerTube
import com.mytube.tv.core.innertube.InnerTubeAuth
import com.mytube.tv.core.innertube.JsonExt
import com.mytube.tv.core.net.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.put
import okhttp3.Request
import java.io.IOException
import java.security.SecureRandom
import java.util.Locale

/**
 * Reports playback progress to the signed-in TV account's YouTube watch history:
 * - Playback ping at start.
 * - Watchtime pings at **10s, 20s, 30s**, then **every 40s** thereafter.
 * - Immediate ping on pause/resume and final ping (`final=1`) on video exit.
 *
 * Strictly skips all reporting when incognito mode is active or `saveWatchHistory` is off.
 */
class WatchReporter(
    private val account: AccountRepository,
    private val trackingBackend: WatchTrackingBackend,
    private val isEnabled: () -> Boolean,
    scope: CoroutineScope,
    private val clockSec: () -> Double = { System.nanoTime() / 1e9 },
) {
    constructor(
        account: AccountRepository,
        innerTube: InnerTube,
        http: HttpClient,
        isEnabled: () -> Boolean,
        scope: CoroutineScope,
    ) : this(account, DefaultWatchTrackingBackend(innerTube, http), isEnabled, scope)

    private val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val stateLock = Any()

    private var videoId: String? = null
    private var tracker: TrackingSession? = null
    private var sessionEpoch: Long = -1L
    private var startedAt = 0.0
    private var lastPing = 0.0
    private var from = 0.0
    private var pings = 0
    private var playing = true

    init {
        scope.launch {
            for (work in queue) {
                try {
                    work()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Never log auth-bearing request details.
                }
            }
        }
    }

    fun begin(id: String, positionSec: Double, lengthSec: Double) {
        val capturedEpoch: Long
        synchronized(stateLock) {
            if (videoId == id && sessionEpoch == account.accountEpoch) return
            finishLocked(null)
            videoId = id
            if (!isEnabled() || !account.signedIn) return
            capturedEpoch = account.accountEpoch
            sessionEpoch = capturedEpoch
            val now = clockSec()
            startedAt = now
            lastPing = now
            from = positionSec.coerceAtLeast(0.0)
            pings = 0
            playing = true
        }
        enqueue {
            val token = account.accessTokenForEpoch(capturedEpoch) ?: return@enqueue
            val session = trackingBackend.start(token, id, positionSec, lengthSec)
            synchronized(stateLock) {
                if (videoId == id && sessionEpoch == capturedEpoch && account.accountEpoch == capturedEpoch) {
                    tracker = session
                }
            }
        }
    }

    /** Reports when due (10s / 20s / 30s / then every 40s) or on play/pause state change. */
    fun progress(positionSec: Double, isPlaying: Boolean) {
        if (!positionSec.isFinite() || positionSec < 0.0 || !isEnabled() || !account.signedIn) return
        val pendingWork: Pair<TrackingSession, Pair<Long, TrackingReport>>? = synchronized(stateLock) {
            val t = tracker ?: return
            val epoch = sessionEpoch
            if (account.accountEpoch != epoch) {
                tracker = null
                videoId = null
                sessionEpoch = -1L
                return
            }
            val everySec = nextIntervalSeconds(pings)
            val now = clockSec()
            if (isPlaying != playing || (isPlaying && now - lastPing >= everySec)) {
                val report = buildReportLocked(positionSec, isPlaying, last = false, now = now)
                t to (epoch to report)
            } else {
                null
            }
        }
        if (pendingWork != null) {
            val (t, pair) = pendingWork
            val (epoch, payload) = pair
            enqueue {
                val token = account.accessTokenForEpoch(epoch) ?: return@enqueue
                trackingBackend.report(token, t, payload)
            }
        }
    }

    fun seeked(positionSec: Double) {
        if (positionSec.isFinite() && positionSec >= 0.0) {
            synchronized(stateLock) { from = positionSec }
        }
    }

    fun finish(positionSec: Double?) {
        val finalWork = synchronized(stateLock) { finishLocked(positionSec) }
        if (finalWork != null) {
            val (t, pair) = finalWork
            val (epoch, payload) = pair
            enqueue {
                val token = account.accessTokenForEpoch(epoch) ?: return@enqueue
                trackingBackend.report(token, t, payload)
            }
        }
    }

    private fun finishLocked(positionSec: Double?): Pair<TrackingSession, Pair<Long, TrackingReport>>? {
        val t = tracker
        val epoch = sessionEpoch
        val result = if (positionSec != null && t != null && positionSec.isFinite() && positionSec >= 0.0 &&
            isEnabled() && account.signedIn && account.accountEpoch == epoch
        ) {
            t to (epoch to buildReportLocked(positionSec, isPlaying = false, last = true, now = clockSec()))
        } else {
            null
        }
        tracker = null
        videoId = null
        sessionEpoch = -1L
        return result
    }

    private fun buildReportLocked(cmt: Double, isPlaying: Boolean, last: Boolean, now: Double): TrackingReport {
        val payload = TrackingReport(
            cmt = cmt,
            st = from,
            playing = isPlaying,
            rt = (now - startedAt).coerceAtLeast(0.0),
            last = last,
        )
        from = cmt
        lastPing = now
        pings++
        playing = isPlaying
        return payload
    }

    fun close() {
        queue.close()
    }

    private fun enqueue(work: suspend () -> Unit) {
        queue.trySend(work)
    }

    companion object {
        /** 10s, 20s, 30s for the first 3 watchtime pings, then every 40s. */
        fun nextIntervalSeconds(completedPings: Int): Int = if (completedPings < 3) 10 else 40
    }
}

data class TrackingSession(
    val videoId: String,
    val playbackUrl: String,
    val watchtimeUrl: String,
    val cpn: String,
    val lengthSec: Double,
)

data class TrackingReport(
    val cmt: Double,
    val st: Double,
    val playing: Boolean,
    val rt: Double,
    val last: Boolean = false,
)

interface WatchTrackingBackend {
    suspend fun start(token: String, videoId: String, positionSec: Double, lengthSec: Double): TrackingSession
    suspend fun report(token: String, session: TrackingSession, report: TrackingReport)
}

internal class DefaultWatchTrackingBackend(
    private val innerTube: InnerTube,
    private val http: HttpClient,
) : WatchTrackingBackend {
    override suspend fun start(token: String, videoId: String, positionSec: Double, lengthSec: Double): TrackingSession {
        val r = innerTube.call("player", ClientProfile.TVHTML5_V5, InnerTubeAuth.Bearer(token)) {
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        fun url(key: String): String? = JsonExt.s(r, "/playbackTracking/$key/baseUrl")?.let(TrackingUtils::rewriteToWww)
        val status = JsonExt.s(r, "/playabilityStatus/status").orEmpty()
        val session = TrackingSession(
            videoId = videoId,
            playbackUrl = url("videostatsPlaybackUrl") ?: throw IOException("No playback tracking ($status)"),
            watchtimeUrl = url("videostatsWatchtimeUrl") ?: throw IOException("No watchtime tracking ($status)"),
            cpn = TrackingUtils.newCpn(),
            lengthSec = JsonExt.s(r, "/videoDetails/lengthSeconds")?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: lengthSec,
        )
        ping(token, session, session.playbackUrl, 0.0, listOf("cmt" to f3(positionSec), "rtn" to "0", "state" to "playing"))
        return session
    }

    override suspend fun report(token: String, session: TrackingSession, report: TrackingReport) {
        ping(token, session, session.watchtimeUrl, report.rt, TrackingUtils.watchtimeFields(report))
    }

    private suspend fun ping(
        token: String,
        session: TrackingSession,
        baseUrl: String,
        rt: Double,
        fields: List<Pair<String, String>>,
    ) = withContext(Dispatchers.IO) {
        if (!TrackingUtils.isYouTubeHost(baseUrl)) throw IOException("Rejected non-YouTube stats host")
        val all = listOf(
            "ver" to "2",
            "cpn" to session.cpn,
            "c" to "TVHTML5",
            "cver" to ClientProfile.TVHTML5_V5.clientVersion,
            "cplayer" to "UNIPLAYER",
            "cplatform" to "TV",
            "cos" to "Tizen",
            "cosver" to "2.4.0",
            "fs" to "0",
            "volume" to "100",
            "muted" to "0",
            "lact" to "1200",
            "len" to f3(session.lengthSec),
            "rt" to f3(rt),
        ) + fields
        val req = Request.Builder()
            .url(TrackingUtils.mergeParams(baseUrl, all))
            .header("User-Agent", ClientProfile.TVHTML5_V5.userAgent)
            .header("Authorization", "Bearer $token")
            .header("Referer", "https://www.youtube.com/watch?v=${session.videoId}")
            .header("Origin", "https://www.youtube.com")
            .build()
        fun send(): Int = http.trackingClient.newCall(req).execute().use { it.code }
        val status = runCatching { send() }.getOrNull()?.takeIf { it < 500 } ?: send()
        if (status !in 200..299) throw IOException("Stats ping HTTP $status")
    }

    private fun f3(v: Double): String = String.format(Locale.US, "%.3f", v)
}

object TrackingUtils {
    private const val CPN_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private val random = SecureRandom()

    fun newCpn(): String = buildString(16) { repeat(16) { append(CPN_CHARS[random.nextInt(64)]) } }

    fun rewriteToWww(url: String): String =
        if (url.startsWith("https://s.youtube.com/")) {
            "https://www.youtube.com/" + url.removePrefix("https://s.youtube.com/")
        } else {
            url
        }

    fun isYouTubeHost(url: String): Boolean {
        if (!url.startsWith("https://")) return false
        val host = url.removePrefix("https://").substringBefore('/').substringBefore('?').lowercase(Locale.ROOT)
        return host == "youtube.com" || host.endsWith(".youtube.com")
    }

    fun mergeParams(base: String, fields: List<Pair<String, String>>): String {
        val path = base.substringBefore('?')
        val pairs = base.substringAfter('?', "")
            .split('&')
            .filter { it.isNotEmpty() }
            .map { it.substringBefore('=') to it.substringAfter('=', "") }
            .toMutableList()
        for ((k, v) in fields) {
            val i = pairs.indexOfFirst { it.first == k }
            if (i >= 0) pairs[i] = k to v else pairs += k to v
        }
        return "$path?${pairs.joinToString("&") { "${it.first}=${it.second}" }}"
    }

    fun watchtimeFields(r: TrackingReport): List<Pair<String, String>> {
        val st = if (r.cmt >= r.st && r.cmt - r.st < 120.0) r.st else r.cmt
        val rtn = String.format(Locale.US, "%.0f", maxOf(r.rt, 1.0))
        return buildList {
            add("cmt" to String.format(Locale.US, "%.3f", r.cmt))
            add("st" to String.format(Locale.US, "%.3f", st))
            add("et" to String.format(Locale.US, "%.3f", r.cmt))
            add("state" to if (r.playing) "playing" else "paused")
            add("rtn" to rtn)
            add("rti" to rtn)
            add("idpj" to "-1")
            add("ldpj" to "-1")
            if (r.last) add("final" to "1")
        }
    }
}
