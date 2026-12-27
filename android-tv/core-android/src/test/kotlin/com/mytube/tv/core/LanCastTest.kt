package com.mytube.tv.core

import com.mytube.tv.core.lan.CastVideoRequest
import com.mytube.tv.core.lan.LanCastServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference

class LanCastTest {
    @Test
    fun acceptsOnlyYouTubeVideoUrlsAndRejectsSpoofedOrPlaylistUrls() {
        val watch = LanCastServer.parseYouTubeVideoUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=90")
        assertEquals("dQw4w9WgXcQ", watch?.videoId)
        assertEquals(90L, watch?.startSec)

        assertEquals("dQw4w9WgXcQ", LanCastServer.parseYouTubeVideoUrl("https://youtu.be/dQw4w9WgXcQ")?.videoId)
        assertEquals("dQw4w9WgXcQ", LanCastServer.parseYouTubeVideoUrl("https://m.youtube.com/shorts/dQw4w9WgXcQ")?.videoId)
        assertEquals("dQw4w9WgXcQ", LanCastServer.parseYouTubeVideoUrl("https://youtube.com/live/dQw4w9WgXcQ")?.videoId)

        assertNull(LanCastServer.parseYouTubeVideoUrl("https://youtube.com.evil.example/watch?v=dQw4w9WgXcQ"))
        assertNull(LanCastServer.parseYouTubeVideoUrl("https://evil.com@www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(LanCastServer.parseYouTubeVideoUrl("https://www.youtube.com/playlist?list=PLExample"))
        assertNull(LanCastServer.parseYouTubeVideoUrl("javascript:alert(1)"))
    }

    @Test
    fun servesStrictCspFormAndRejectsInvalidSecret() {
        val received = AtomicReference<CastVideoRequest?>(null)
        val server = LanCastServer()
        val url = server.start(InetAddress.getByName("127.0.0.1") as Inet4Address)
        try {
            val secret = url.substringAfterLast('/')
            assertEquals(48, secret.length)

            val getResp = sendRaw(url, "GET /$secret HTTP/1.1\r\nHost: localhost\r\n\r\n")
            assertTrue(getResp.startsWith("HTTP/1.1 200 OK"))
            assertTrue(getResp.contains("Content-Security-Policy: default-src 'none'; form-action 'self'; frame-ancestors 'none'"))
            assertTrue(getResp.contains("<form method=post>"))

            val body = "url=https%3A%2F%2Fyoutu.be%2FdQw4w9WgXcQ"
            val postOk = sendRaw(url, "POST /$secret HTTP/1.1\r\nHost: localhost\r\nContent-Length: ${body.length}\r\n\r\n$body")
            assertTrue(postOk.startsWith("HTTP/1.1 200 OK"))

            val badResp = sendRaw(url, "POST /bad-token HTTP/1.1\r\nHost: localhost\r\nContent-Length: ${body.length}\r\n\r\n$body")
            assertTrue(badResp.startsWith("HTTP/1.1 404 Not Found"))

            // Direct handler check for captured video request.
            val listener = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
            val worker = Thread {
                listener.accept().use { sock ->
                    LanCastServer.handleClient(sock, secret) { req ->
                        received.set(req)
                        true
                    }
                }
            }.apply { start() }
            Socket("127.0.0.1", listener.localPort).use { client ->
                client.getOutputStream().write("POST /$secret HTTP/1.1\r\nHost: localhost\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray())
                client.getInputStream().readBytes()
            }
            worker.join(2000)
            listener.close()
            assertNotNull(received.get())
            assertEquals("dQw4w9WgXcQ", received.get()?.videoId)
        } finally {
            server.stop()
        }
    }

    private fun sendRaw(endpoint: String, request: String): String {
        val port = endpoint.substringAfter("://").substringAfter(':').substringBefore('/').toInt()
        return Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 3000
            sock.getOutputStream().write(request.toByteArray())
            sock.getInputStream().readBytes().toString(Charsets.UTF_8)
        }
    }
}
