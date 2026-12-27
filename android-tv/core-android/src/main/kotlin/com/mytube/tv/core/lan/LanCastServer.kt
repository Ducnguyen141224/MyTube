package com.mytube.tv.core.lan

import com.mytube.tv.core.net.HttpClient
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class CastVideoRequest(
    val videoId: String,
    val startSec: Long = 0L,
    val receivedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Temporary private IPv4 HTTP server accepting YouTube video URLs via a 48-hex secret path
 * and strict CSP HTML form (ported from Stream-Tube-Desktop `src/lan_cast.rs`).
 */
class LanCastServer : Closeable {
    private val _url = MutableStateFlow<String?>(null)
    val url: StateFlow<String?> = _url.asStateFlow()

    private val _incoming = MutableSharedFlow<CastVideoRequest>(extraBufferCapacity = 8)
    val incoming: SharedFlow<CastVideoRequest> = _incoming.asSharedFlow()

    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null
    private var token: String = ""
    private val running = AtomicBoolean(false)

    val isRunning: Boolean get() = running.get()

    @Synchronized
    fun start(bindAddress: Inet4Address = lanAddresses().firstOrNull() ?: error("No private LAN IPv4 address available")): String {
        _url.value?.let { return it }
        require(bindAddress.isSiteLocalAddress || bindAddress.isLinkLocalAddress || bindAddress.isLoopbackAddress) {
            "Refusing to bind LAN Cast to non-private address: ${bindAddress.hostAddress}"
        }
        val secret = ByteArray(24).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
        val socket = ServerSocket(0, 16, bindAddress)
        val exec = Executors.newCachedThreadPool { r -> Thread(r, "mytube-lan-cast").apply { isDaemon = true } }
        token = secret
        serverSocket = socket
        executor = exec
        running.set(true)
        val endpoint = "http://${bindAddress.hostAddress}:${socket.localPort}/$secret"
        _url.value = endpoint

        exec.execute {
            while (running.get()) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    if (!running.get()) break else continue
                }
                exec.execute {
                    try {
                        client.use { handleClient(it, secret) { req -> _incoming.tryEmit(req) } }
                    } catch (_: Exception) {
                        // Drop malformed or timed-out requests silently.
                    }
                }
            }
        }
        return endpoint
    }

    @Synchronized
    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        executor?.shutdownNow()
        executor = null
        token = ""
        _url.value = null
    }

    override fun close() = stop()

    companion object {
        private const val MAX_REQUEST_BYTES = 8192
        private val ALLOWED_HOSTS = setOf("youtu.be", "youtube.com", "www.youtube.com", "m.youtube.com")

        private const val FORM_HTML =
            "<!doctype html><meta charset=utf-8><meta name=viewport content=\"width=device-width,initial-scale=1\">" +
                "<title>MyTube</title><main><h1>MyTube</h1><form method=post>" +
                "<label>YouTube link <input name=url type=url required></label> <button>Play</button></form></main>"

        /** Returns sorted private / link-local IPv4 addresses on active non-loopback interfaces. */
        fun lanAddresses(): List<Inet4Address> {
            val out = LinkedHashSet<Inet4Address>()
            val ifaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return emptyList()
            for (iface in ifaces) {
                if (!iface.isUp || iface.isLoopback || iface.isPointToPoint) continue
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && (addr.isSiteLocalAddress || addr.isLinkLocalAddress)) {
                        out += addr
                    }
                }
            }
            return out.sortedBy { it.hostAddress }
        }

        /** Strictly accepts ONLY http(s) YouTube video URLs (`watch?v=`, `youtu.be/`, `/shorts/`, `/live/`). */
        fun parseYouTubeVideoUrl(input: String): CastVideoRequest? {
            val trimmed = input.trim()
            if (trimmed.isEmpty() || trimmed.length > 2048) return null
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            if (uri.rawAuthority?.contains('@') == true) return null
            val host = uri.host?.lowercase() ?: return null
            if (host !in ALLOWED_HOSTS) return null

            val path = uri.rawPath.orEmpty()
            val query = uri.rawQuery.orEmpty().split('&')
                .filter { it.contains('=') }
                .associate { it.substringBefore('=') to HttpClient.urldecode(it.substringAfter('=')) }

            val startSec = parseStartSec(query["t"] ?: uri.rawFragment?.substringAfter("t=", "").orEmpty())
            val videoId = when {
                host == "youtu.be" -> path.trim('/').substringBefore('/')
                path == "/watch" -> query["v"].orEmpty()
                path.startsWith("/shorts/") || path.startsWith("/live/") || path.startsWith("/embed/") ->
                    path.trim('/').split('/').getOrNull(1).orEmpty()
                else -> return null
            }
            if (!isVideoId(videoId)) return null
            return CastVideoRequest(videoId = videoId, startSec = startSec)
        }

        private fun isVideoId(s: String): Boolean =
            s.length == 11 && s.all { it.isLetterOrDigit() || it == '-' || it == '_' }

        private fun parseStartSec(raw: String): Long {
            raw.toLongOrNull()?.let { return it }
            var total = 0L
            Regex("(\\d+)([hms])").findAll(raw).forEach { m ->
                val v = m.groupValues[1].toLongOrNull() ?: 0L
                total += when (m.groupValues[2]) {
                    "h" -> v * 3600L
                    "m" -> v * 60L
                    else -> v
                }
            }
            return total
        }

        internal fun handleClient(
            socket: Socket,
            expectedToken: String,
            accept: (CastVideoRequest) -> Boolean,
        ) {
            socket.soTimeout = 2000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1))
            val out = socket.getOutputStream()
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(' ')
            val method = parts.getOrNull(0).orEmpty()
            val path = parts.getOrNull(1).orEmpty()

            val expectedPath = "/$expectedToken"
            val valid = MessageDigest.isEqual(
                path.toByteArray(StandardCharsets.ISO_8859_1),
                expectedPath.toByteArray(StandardCharsets.ISO_8859_1),
            )
            if (!valid) {
                sendHtml(out, "404 Not Found", "Not found")
                return
            }

            var totalRead = requestLine.length
            var contentLength: Int? = null
            while (true) {
                val line = reader.readLine() ?: run {
                    sendHtml(out, "400 Bad Request", "Incomplete request")
                    return
                }
                totalRead += line.length
                if (totalRead > MAX_REQUEST_BYTES) {
                    sendHtml(out, "400 Bad Request", "Request too large")
                    return
                }
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val name = line.substring(0, colon).trim()
                    val value = line.substring(colon + 1).trim()
                    if (name.equals("Transfer-Encoding", ignoreCase = true)) {
                        sendHtml(out, "400 Bad Request", "Unsupported request")
                        return
                    }
                    if (name.equals("Content-Length", ignoreCase = true)) {
                        val parsed = value.toIntOrNull()
                        if (contentLength != null || parsed == null) {
                            sendHtml(out, "400 Bad Request", "Invalid Content-Length")
                            return
                        }
                        contentLength = parsed
                    }
                }
            }

            when (method) {
                "GET" -> sendHtml(out, "200 OK", FORM_HTML)
                "POST" -> {
                    val len = contentLength?.takeIf { it in 1..4096 } ?: run {
                        sendHtml(out, "400 Bad Request", "Invalid Content-Length")
                        return
                    }
                    val bodyChars = CharArray(len)
                    var read = 0
                    while (read < len) {
                        val n = reader.read(bodyChars, read, len - read)
                        if (n <= 0) break
                        read += n
                    }
                    val body = String(bodyChars, 0, read)
                    val encoded = body.removePrefix("url=").takeIf { body.startsWith("url=") }
                    val req = encoded?.let { parseYouTubeVideoUrl(HttpClient.urldecode(it.replace('+', ' '))) }
                    if (req == null) {
                        sendHtml(out, "400 Bad Request", "Enter a valid YouTube video URL.")
                        return
                    }
                    if (accept(req)) {
                        sendHtml(out, "200 OK", "$FORM_HTML<p>Link sent to MyTube.</p>")
                    } else {
                        sendHtml(out, "503 Service Unavailable", "MyTube is busy.")
                    }
                }
                else -> sendHtml(out, "405 Method Not Allowed", "Method not allowed")
            }
        }

        private fun sendHtml(out: OutputStream, status: String, body: String) {
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            val headers = "HTTP/1.1 $status\r\n" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Cache-Control: no-store\r\n" +
                "Content-Security-Policy: default-src 'none'; form-action 'self'; frame-ancestors 'none'\r\n" +
                "Referrer-Policy: no-referrer\r\n" +
                "X-Content-Type-Options: nosniff\r\n" +
                "Connection: close\r\n\r\n"
            out.write(headers.toByteArray(StandardCharsets.ISO_8859_1))
            out.write(bytes)
            out.flush()
        }
    }
}
