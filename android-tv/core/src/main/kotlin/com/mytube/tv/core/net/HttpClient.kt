package com.mytube.tv.core.net

import okhttp3.Cache
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

enum class IpFamily { ANY, IPV4_ONLY, IPV6_ONLY }

data class NetworkConfig(
    val ipv4Only: Boolean = false,
    /** "none" | "http" | "socks" */
    val proxyType: String = "none",
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val proxyUsername: String? = null,
    val proxyPassword: String? = null,
) {
    val hasProxy: Boolean
        get() = proxyType in setOf("http", "socks") && proxyHost.isNotBlank() && proxyPort in 1..65535
}

/**
 * Pure JVM OkHttp client manager with:
 * - Dynamic IPv4-only DNS toggle + session IPv4/IPv6 auto-flip on bot check.
 * - Dynamic HTTP / SOCKS5 proxy selector.
 * - Separate RAM-friendly 16 MB cached API client and uncached media client.
 */
class HttpClient(cacheDir: File? = null) {
    private val configRef = AtomicReference(NetworkConfig())
    private val switchedFamily = AtomicBoolean(false)

    var config: NetworkConfig
        get() = configRef.get()
        set(value) {
            configRef.set(value)
        }

    fun updateConfig(cfg: NetworkConfig) {
        configRef.set(cfg)
    }

    /** Effective address family considering user preference and session auto-flip. */
    fun effectiveFamily(): IpFamily {
        val ipv4 = configRef.get().ipv4Only
        val flipped = switchedFamily.get()
        return when {
            !ipv4 && !flipped -> IpFamily.ANY
            !ipv4 && flipped -> IpFamily.IPV4_ONLY
            ipv4 && !flipped -> IpFamily.IPV4_ONLY
            else -> IpFamily.IPV6_ONLY
        }
    }

    /** Flips address family for the rest of the session; returns false when a proxy controls routing. */
    fun switchFamily(): Boolean {
        if (configRef.get().hasProxy) return false
        while (true) {
            val current = switchedFamily.get()
            if (switchedFamily.compareAndSet(current, !current)) return true
        }
    }

    fun resetFamilySwitch() {
        switchedFamily.set(false)
    }

    private fun familyDns(override: IpFamily?): Dns = Dns { hostname ->
        val all = Dns.SYSTEM.lookup(hostname)
        when (override ?: effectiveFamily()) {
            IpFamily.ANY -> all
            IpFamily.IPV4_ONLY -> all.filterIsInstance<Inet4Address>().ifEmpty { all }
            IpFamily.IPV6_ONLY -> all.filterIsInstance<Inet6Address>().ifEmpty { all }
        }
    }

    private val proxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val cfg = configRef.get()
            if (!cfg.hasProxy) return listOf(Proxy.NO_PROXY)
            val type = when (cfg.proxyType.lowercase()) {
                "http" -> Proxy.Type.HTTP
                "socks", "socks5" -> Proxy.Type.SOCKS
                else -> return listOf(Proxy.NO_PROXY)
            }
            return listOf(Proxy(type, InetSocketAddress.createUnresolved(cfg.proxyHost.trim(), cfg.proxyPort)))
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
    }

    private val baseBuilder: OkHttpClient.Builder
        get() = OkHttpClient.Builder()
            .proxySelector(proxySelector)
            .proxyAuthenticator { _, response ->
                val cfg = configRef.get()
                val user = cfg.proxyUsername
                val pass = cfg.proxyPassword
                if (!user.isNullOrBlank() && pass != null && response.request.header("Proxy-Authorization") == null) {
                    response.request.newBuilder()
                        .header("Proxy-Authorization", Credentials.basic(user, pass))
                        .build()
                } else {
                    null
                }
            }
            .connectionPool(ConnectionPool(8, 2, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)

    /** Cached client for API metadata calls (16 MB disk cache, RAM-friendly for TV). */
    val apiClient: OkHttpClient = baseBuilder
        .dns(familyDns(null))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .apply {
            if (cacheDir != null) {
                cache(Cache(File(cacheDir, "mytube-http"), API_CACHE_BYTES))
            }
        }
        .build()

    /** Uncached client for media segments, downloads, and proxying. */
    val mediaClient: OkHttpClient = apiClient.newBuilder()
        .cache(null)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private val ipv4MediaClient: OkHttpClient by lazy {
        mediaClient.newBuilder().dns(familyDns(IpFamily.IPV4_ONLY)).build()
    }

    private val ipv6MediaClient: OkHttpClient by lazy {
        mediaClient.newBuilder().dns(familyDns(IpFamily.IPV6_ONLY)).build()
    }

    /** Returns a media client bound to the IP family embedded in a googlevideo URL when present. */
    fun mediaClientFor(url: String): OkHttpClient {
        if (configRef.get().hasProxy) return mediaClient
        return when (familyOfUrl(url)) {
            IpFamily.IPV4_ONLY -> ipv4MediaClient
            IpFamily.IPV6_ONLY -> ipv6MediaClient
            else -> mediaClient
        }
    }

    /** Client for tracking pings that must never follow redirects with account credentials. */
    val trackingClient: OkHttpClient = apiClient.newBuilder()
        .cache(null)
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(5, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .build()

    fun getBytes(url: String, headers: Map<String, String> = emptyMap(), useMediaClient: Boolean = false): Pair<Int, ByteArray> {
        val req = Request.Builder().url(url).apply {
            if ("User-Agent" !in headers) header("User-Agent", BROWSER_UA)
            headers.forEach { (k, v) -> header(k, v) }
        }.build()
        val client = if (useMediaClient) mediaClientFor(url) else apiClient
        client.newCall(req).execute().use { r ->
            return r.code to r.body.bytes()
        }
    }

    fun getText(url: String, headers: Map<String, String> = emptyMap()): String {
        val (code, bytes) = getBytes(url, headers)
        if (code >= 400) throw IOException("HTTP $code for $url")
        return bytes.toString(StandardCharsets.UTF_8)
    }

    fun getTextOrNull(url: String, headers: Map<String, String> = emptyMap()): Pair<Int, String> {
        val (code, bytes) = getBytes(url, headers)
        return code to bytes.toString(StandardCharsets.UTF_8)
    }

    fun postJson(url: String, jsonBody: String, headers: Map<String, String> = emptyMap()): Pair<Int, String> {
        val req = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .apply {
                if ("User-Agent" !in headers) header("User-Agent", BROWSER_UA)
                headers.forEach { (k, v) -> header(k, v) }
            }
            .build()
        apiClient.newCall(req).execute().use { r ->
            return r.code to r.body.string()
        }
    }

    companion object {
        const val API_CACHE_BYTES: Long = 16L * 1024L * 1024L
        const val BROWSER_UA: String =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /**
         * googlevideo URLs carry the client address they were issued to (`ip=` or `/ip/<addr>/`)
         * and only play from that address family.
         */
        fun familyOfUrl(url: String): IpFamily? {
            val queryIp = url.split('?', '&').firstNotNullOfOrNull { p ->
                p.takeIf { it.startsWith("ip=") }?.removePrefix("ip=")
            }
            val rawIp = queryIp ?: url.substringAfter("/ip/", "").takeIf { it.isNotEmpty() } ?: return null
            val ip = rawIp.substringBefore('/').substringBefore('&').substringBefore('?')
            return when {
                ip.contains(':') || ip.lowercase().contains("%3a") -> IpFamily.IPV6_ONLY
                ip.isNotEmpty() && ip.all { it.isDigit() || it == '.' } -> IpFamily.IPV4_ONLY
                else -> null
            }
        }

        fun urlencode(s: String): String =
            URLEncoder.encode(s, StandardCharsets.UTF_8.name()).replace("+", "%20")

        fun urldecode(s: String): String =
            runCatching { URLDecoder.decode(s, StandardCharsets.UTF_8.name()) }.getOrDefault(s)
    }
}
