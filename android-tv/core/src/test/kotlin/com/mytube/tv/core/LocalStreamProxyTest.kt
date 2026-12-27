package com.mytube.tv.core

import com.mytube.tv.core.net.HttpClient
import com.mytube.tv.core.proxy.LocalStreamProxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URI
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger

class LocalStreamProxyTest {
    @Test
    fun validates48HexSecretInConstantTime() {
        val secret = "a".repeat(48)
        assertEquals("/s/1", LocalStreamProxy.stripToken("/$secret/s/1", secret))
        assertNull(LocalStreamProxy.stripToken("/s/1", secret))
        assertNull(LocalStreamProxy.stripToken("/${"a".repeat(47)}b/s/1", secret))
        assertNull(LocalStreamProxy.stripToken("/${secret}x/s/1", secret))
    }

    @Test
    fun rejectsMissingSecretAndRewritesHlsMasterAndSegments() {
        val http = HttpClient()
        LocalStreamProxy(http, preferHdr = { false }).use { proxy ->
            // Missing secret => 403.
            val forbiddenConn = URI("http://127.0.0.1:${proxy.port}/h/1.m3u8").toURL().openConnection() as HttpURLConnection
            assertEquals(403, forbiddenConn.responseCode)

            // Master playlist selection keeps 1 video + 1 audio.
            val master = """
                #EXTM3U
                #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Original",DEFAULT=YES,LANGUAGE="en",URI="https://example.com/orig.m3u8"
                #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Dubbed",DEFAULT=NO,LANGUAGE="es",URI="https://example.com/es.m3u8"
                #EXT-X-STREAM-INF:BANDWIDTH=8000000,RESOLUTION=3840x2160,CODECS="hev1.2.4.L150",AUDIO="aud"
                https://example.com/4k.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=4000000,RESOLUTION=1920x1080,CODECS="avc1.640028",AUDIO="aud"
                https://example.com/1080.m3u8
            """.trimIndent()
            val selected = LocalStreamProxy.selectMaster(master, maxHeight = 1080, audioName = "Dubbed", preferHdr = false)!!
            assertTrue(selected.contains("1080.m3u8"))
            assertTrue(!selected.contains("4k.m3u8"))
            assertTrue(selected.contains("Dubbed"))
            assertTrue(!selected.contains("Original"))

            val mediaPlaylist = """
                #EXTM3U
                #EXT-X-MAP:URI="init.mp4"
                #EXTINF:5.0,
                seg0
                #EXTINF:5.0,
                seg1
                #EXT-X-ENDLIST
            """.trimIndent()
            val rewritten = proxy.rewritePlaylist("https://manifest.googlevideo.com/api/list.m3u8", mediaPlaylist, maxHeight = 0)
            assertTrue(rewritten.contains("/p/"))
            assertTrue(rewritten.contains(".m4s"))
            assertTrue(rewritten.contains(".mp4"))
        }
    }

    @Test
    fun retries403WithinFreshUrlWindowAndServesChunkedRanges() {
        val attempts = AtomicInteger(0)
        val payload = ByteArray(16 * 1024) { (it % 251).toByte() }
        val upstream = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val t = Thread {
            while (!upstream.isClosed) {
                val sock = runCatching { upstream.accept() }.getOrNull() ?: break
                sock.use {
                    val reader = BufferedReader(InputStreamReader(it.getInputStream()))
                    val reqLine = reader.readLine() ?: return@use
                    var rangeHeader: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.lowercase().startsWith("range:")) {
                            rangeHeader = line.substringAfter(':').trim()
                        }
                    }
                    val count = attempts.incrementAndGet()
                    val out = it.getOutputStream()
                    // First attempt answers 403 simulating freshly issued signed-in TV URL delay.
                    if (count == 1) {
                        out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        return@use
                    }
                    val range = rangeHeader?.removePrefix("bytes=")?.split('-')
                    val start = range?.getOrNull(0)?.toIntOrNull() ?: 0
                    val end = range?.getOrNull(1)?.toIntOrNull()?.coerceAtMost(payload.lastIndex) ?: payload.lastIndex
                    val len = end - start + 1
                    val header = "HTTP/1.1 206 Partial Content\r\nContent-Type: video/mp4\r\nContent-Range: bytes $start-$end/${payload.size}\r\nContent-Length: $len\r\nConnection: close\r\n\r\n"
                    out.write(header.toByteArray())
                    if (!reqLine.startsWith("HEAD")) {
                        out.write(payload, start, len)
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val http = HttpClient()
            LocalStreamProxy(http).use { proxy ->
                // Trigger via localPassUrl for localhost upstream; verify 403 retry succeeded.
                val localUrl = proxy.localPassUrl("http://127.0.0.1:${upstream.localPort}/videoplayback")
                val conn = URI(localUrl).toURL().openConnection() as HttpURLConnection
                conn.setRequestProperty("Range", "bytes=0-1023")
                assertEquals(206, conn.responseCode)
                val body = conn.inputStream.readBytes()
                assertEquals(1024, body.size)
                assertTrue("Expected retry after initial 403", attempts.get() >= 2)
                assertNotNull(proxy.localStreamUrl("https://rr1.googlevideo.com/videoplayback?id=1", 5000))
            }
        } finally {
            runCatching { upstream.close() }
            t.interrupt()
        }
    }
}
