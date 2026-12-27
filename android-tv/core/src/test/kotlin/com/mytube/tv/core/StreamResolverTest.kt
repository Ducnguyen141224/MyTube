package com.mytube.tv.core

import com.mytube.tv.core.innertube.InnerTube
import com.mytube.tv.core.innertube.StreamFallbackExtractor
import com.mytube.tv.core.innertube.StreamResolver
import com.mytube.tv.core.model.CodecPref
import com.mytube.tv.core.model.ColorInfo
import com.mytube.tv.core.model.MediaStream
import com.mytube.tv.core.model.StreamBackend
import com.mytube.tv.core.model.StreamInfo
import com.mytube.tv.core.net.HttpClient
import com.mytube.tv.core.player.EjsSolver
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger

class StreamResolverTest {
    @Test
    fun preservesHdrMetadataFromPlayerResponse() {
        val json = Json { ignoreUnknownKeys = true }
        val resp = json.parseToJsonElement(
            """
            {
              "videoDetails": {"videoId":"vid12345678","title":"HDR Demo","author":"Demo","channelId":"UC123","lengthSeconds":"120"},
              "streamingData": {
                "adaptiveFormats": [
                  {
                    "itag": 337,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=337",
                    "mimeType": "video/webm; codecs=\"vp9.2\"",
                    "bitrate": 12000000,
                    "width": 3840,
                    "height": 2160,
                    "fps": 60,
                    "colorInfo": {
                      "primaries": "COLOR_PRIMARIES_BT2020",
                      "transferCharacteristics": "COLOR_TRANSFER_CHARACTERISTICS_SMPTEST2084",
                      "matrixCoefficients": "COLOR_MATRIX_COEFFICIENTS_BT2020_NCL"
                    },
                    "initRange": {"start":"0","end":"219"},
                    "indexRange": {"start":"220","end":"1200"}
                  },
                  {
                    "itag": 251,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=251",
                    "mimeType": "audio/webm; codecs=\"opus\"",
                    "bitrate": 160000,
                    "audioTrack": {"id":"en.4","displayName":"English original","audioIsDefault":true}
                  }
                ]
              }
            }
            """.trimIndent(),
        ).jsonObject
        val parsed = StreamResolver.parsePlayerResponse(resp)
        assertEquals(1, parsed.video.size)
        val v = parsed.video.single()
        assertTrue(v.isHdr)
        assertEquals(ColorInfo.PRIMARIES_BT2020, v.colorInfo.primaries)
        assertEquals(ColorInfo.TRANSFER_PQ, v.colorInfo.transferCharacteristics)
        assertEquals("en", parsed.originalLanguage)
    }

    @Test
    fun parsesStoryboardSpec() {
        val spec = "https://i.ytimg.com/sb/abc/storyboard3_L\$L/\$N.jpg?sqp=1|48#27#100#10#10#5000#default#rsA|160#90#50#5#5#10000#M\$M#sig99"
        val sb = StreamResolver.parseStoryboard(spec)!!
        assertEquals(160, sb.frameWidth)
        assertEquals(90, sb.frameHeight)
        assertEquals(50, sb.totalCount)
        val frame = sb.frameAt(150_000L)!!
        assertEquals(0, frame.sheetIndex)
        assertTrue(frame.sheetUrl.contains("M0"))
        assertTrue(frame.sheetUrl.contains("sigh=sig99"))
    }

    @Test
    fun fallsBackToNewPipeOnlyWhenPrimaryClientsFailAndRespectsIncognitoCache() = runTest {
        val fallbackCalls = AtomicInteger(0)
        // Loopback stub that fails every InnerTube POST with 503.
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val t = Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                s.use {
                    it.getInputStream().read(ByteArray(4096))
                    it.getOutputStream().write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val http = HttpClient()
            val innerTube = InnerTube(http)
            val ejs = EjsSolver(http, executor = { """{"type":"result","responses":[]}""" })
            var incognito = false
            val resolver = StreamResolver(
                innerTube = innerTube,
                ejsSolver = ejs,
                http = http,
                fallbackExtractor = StreamFallbackExtractor { id ->
                    fallbackCalls.incrementAndGet()
                    StreamInfo(
                        id = id,
                        title = "Fallback OK",
                        muxed = listOf(MediaStream(url = "https://example.com/v.mp4", mimeType = "video/mp4", height = 720, isMuxed = true)),
                        source = "newpipe",
                    )
                },
                backendProvider = { StreamBackend.NEWPIPE },
                codecPrefProvider = { CodecPref.AUTO },
                incognitoProvider = { incognito },
                enableNewPipeFallbackProvider = { true },
            )

            // Concurrent calls deduplicate to 1 extraction and populate cache.
            val results = (1..3).map { async { resolver.resolve("vid12345678") } }.awaitAll()
            assertEquals("newpipe", results.first().source)
            assertEquals(1, fallbackCalls.get())

            // Cached hit.
            resolver.resolve("vid12345678")
            assertEquals(1, fallbackCalls.get())

            // Incognito bypasses cache.
            incognito = true
            resolver.resolve("vid12345678")
            assertEquals(2, fallbackCalls.get())
            assertFalse(StreamResolver.isBotCheck("HTTP 404 Not Found"))
            assertTrue(StreamResolver.isBotCheck("Sign in to confirm you're not a bot (LOGIN_REQUIRED)"))
        } finally {
            runCatching { server.close() }
            t.interrupt()
        }
    }

    @Test
    fun replacesNAndSignatureQueryParamsCorrectly() {
        val http = HttpClient()
        val resolver = StreamResolver(InnerTube(http), EjsSolver(http), http)
        val patched = resolver.replaceQueryParams(
            "https://rr1.googlevideo.com/videoplayback?expire=1&n=OLD_N&keep=ok",
            nSolved = "NEW_N+1",
            sigSolved = "sig" to "SOLVED_SIG",
        )
        assertTrue(patched.contains("n=NEW_N%2B1"))
        assertTrue(patched.contains("sig=SOLVED_SIG"))
        assertTrue(patched.contains("keep=ok"))
        assertFalse(patched.contains("OLD_N"))
    }
}
