package com.mytube.tv.core

import com.mytube.tv.core.account.AccountRepository
import com.mytube.tv.core.account.SecureStore
import com.mytube.tv.core.account.TrackingReport
import com.mytube.tv.core.account.TrackingSession
import com.mytube.tv.core.account.TrackingUtils
import com.mytube.tv.core.account.WatchReporter
import com.mytube.tv.core.account.WatchTrackingBackend
import com.mytube.tv.core.innertube.InnerTube
import com.mytube.tv.core.net.HttpClient
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WatchReporterTest {
    private class MemoryStore(var value: String? = null) : SecureStore {
        override fun read(): String? = value
        override fun write(value: String?) {
            this.value = value
        }
    }

    @Test
    fun reportsAt10_20_30_ThenEvery40AndPauseAndFinal() = runTest {
        val future = System.currentTimeMillis() + 3_600_000L
        val seed = """{"accessToken":"tok","refreshToken":"ref","expiresAt":$future,"account":{"name":"Tester"}}"""
        val http = HttpClient()
        val account = AccountRepository(MemoryStore(seed), InnerTube(http), http)

        val events = ArrayList<String>()
        val backend = object : WatchTrackingBackend {
            override suspend fun start(token: String, videoId: String, positionSec: Double, lengthSec: Double): TrackingSession {
                events += "start:$videoId@$positionSec"
                return TrackingSession(videoId, "https://www.youtube.com/p", "https://www.youtube.com/w", "0123456789abcdef", lengthSec)
            }

            override suspend fun report(token: String, session: TrackingSession, report: TrackingReport) {
                events += "report:cmt=${report.cmt.toInt()}:st=${report.st.toInt()}:playing=${report.playing}:last=${report.last}"
            }
        }

        var now = 0.0
        val reporter = WatchReporter(account, backend, isEnabled = { true }, scope = this, clockSec = { now })

        assertEquals(10, WatchReporter.nextIntervalSeconds(0))
        assertEquals(10, WatchReporter.nextIntervalSeconds(1))
        assertEquals(10, WatchReporter.nextIntervalSeconds(2))
        assertEquals(40, WatchReporter.nextIntervalSeconds(3))

        reporter.begin("vid12345678", 0.0, 300.0)
        advanceUntilIdle()

        // 10s ping
        now = 10.0; reporter.progress(10.0, true)
        // 15s (not due yet)
        now = 15.0; reporter.progress(15.0, true)
        // 20s ping
        now = 20.0; reporter.progress(20.0, true)
        // 30s ping
        now = 30.0; reporter.progress(30.0, true)
        // 50s (interval is now 40s, so not due)
        now = 50.0; reporter.progress(50.0, true)
        // 70s ping
        now = 70.0; reporter.progress(70.0, true)
        // Pause ping
        now = 72.0; reporter.progress(72.0, false)
        // Final ping
        now = 75.0; reporter.finish(75.0)
        reporter.close()
        advanceUntilIdle()

        assertEquals(
            listOf(
                "start:vid12345678@0.0",
                "report:cmt=10:st=0:playing=true:last=false",
                "report:cmt=20:st=10:playing=true:last=false",
                "report:cmt=30:st=20:playing=true:last=false",
                "report:cmt=70:st=30:playing=true:last=false",
                "report:cmt=72:st=70:playing=false:last=false",
                "report:cmt=75:st=72:playing=false:last=true",
            ),
            events,
        )
    }

    @Test
    fun respectsIncognitoAndValidatesYouTubeHost() = runTest {
        val future = System.currentTimeMillis() + 3_600_000L
        val seed = """{"accessToken":"tok","refreshToken":"ref","expiresAt":$future,"account":{"name":"Tester"}}"""
        val http = HttpClient()
        val account = AccountRepository(MemoryStore(seed), InnerTube(http), http)
        var called = false
        val reporter = WatchReporter(
            account = account,
            trackingBackend = object : WatchTrackingBackend {
                override suspend fun start(token: String, videoId: String, positionSec: Double, lengthSec: Double): TrackingSession {
                    called = true
                    return TrackingSession(videoId, "", "", "", lengthSec)
                }
                override suspend fun report(token: String, session: TrackingSession, report: TrackingReport) { called = true }
            },
            isEnabled = { false },
            scope = this,
        )
        reporter.begin("vid12345678", 0.0, 120.0)
        reporter.finish(60.0)
        reporter.close()
        advanceUntilIdle()
        assertFalse(called)

        assertTrue(TrackingUtils.isYouTubeHost("https://www.youtube.com/api/stats/watchtime?x=1"))
        assertTrue(TrackingUtils.isYouTubeHost("https://s.youtube.com/api/stats/playback"))
        assertFalse(TrackingUtils.isYouTubeHost("https://evil.example.com/api/stats"))
        assertFalse(TrackingUtils.isYouTubeHost("http://www.youtube.com/api/stats"))
        assertEquals("https://www.youtube.com/api/stats/playback", TrackingUtils.rewriteToWww("https://s.youtube.com/api/stats/playback"))
    }

    @Test
    fun a15_inFlightReportFromAccountANeverUsesAccountBTokenAfterSwitch() = runTest {
        val future = System.currentTimeMillis() + 3_600_000L
        val seedA = """{"accessToken":"TOKEN_A","refreshToken":"REF_A","expiresAt":$future,"account":{"name":"Alice"}}"""
        val seedB = """{"accessToken":"TOKEN_B","refreshToken":"REF_B","expiresAt":$future,"account":{"name":"Bob"}}"""
        val store = MemoryStore(seedA)
        val http = HttpClient()
        val account = AccountRepository(store, InnerTube(http), http)

        val seenTokens = ArrayList<String>()
        val backend = object : WatchTrackingBackend {
            override suspend fun start(token: String, videoId: String, positionSec: Double, lengthSec: Double): TrackingSession {
                seenTokens += "start:$token"
                return TrackingSession(videoId, "https://www.youtube.com/p", "https://www.youtube.com/w", "0123456789abcdef", lengthSec)
            }
            override suspend fun report(token: String, session: TrackingSession, report: TrackingReport) {
                seenTokens += "report:$token"
            }
        }
        var now = 0.0
        val reporter = WatchReporter(account, backend, isEnabled = { true }, scope = this, clockSec = { now })

        // Begin playback under Alice (epoch 1)
        reporter.begin("vidAlice001", 0.0, 200.0)
        advanceUntilIdle()
        assertEquals(listOf("start:TOKEN_A"), seenTokens)

        // Queue a progress ping for Alice, then sign out before executing!
        now = 10.0
        reporter.progress(10.0, true)
        account.signOut()
        // Swap store & simulate new account Bob via fresh session load/signOut epoch bump
        store.write(seedB)
        advanceUntilIdle()

        // Alice's queued report must NOT have fired with TOKEN_B!
        assertTrue("Expected zero TOKEN_B reports, got $seenTokens", seenTokens.none { it.contains("TOKEN_B") })
        assertNullOrDropped(seenTokens)
        reporter.close()
    }

    private fun assertNullOrDropped(tokens: List<String>) {
        assertEquals(1, tokens.size)
    }
}
