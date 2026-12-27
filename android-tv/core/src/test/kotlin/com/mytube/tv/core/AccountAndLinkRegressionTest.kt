package com.mytube.tv.core

import com.mytube.tv.core.account.AccountRepository
import com.mytube.tv.core.account.AuthFailureReason
import com.mytube.tv.core.account.DeviceCode
import com.mytube.tv.core.account.PollResult
import com.mytube.tv.core.account.SecureStore
import com.mytube.tv.core.innertube.InnerTube
import com.mytube.tv.core.model.ResolvedLink
import com.mytube.tv.core.net.HttpClient
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket

class AccountAndLinkRegressionTest {
    private class MemoryStore(var value: String? = null) : SecureStore {
        override fun read(): String? = value
        override fun write(value: String?) {
            this.value = value
        }
    }

    @Test
    fun a03_resolveLinkHandlesEdgeCasesAndRejectsSpoofs() = runTest {
        val it = InnerTube(HttpClient())
        assertEquals(ResolvedLink.Video("dQw4w9WgXcQ", 90L), it.resolveLink("https://youtu.be/dQw4w9WgXcQ?t=1m30s"))
        assertEquals(ResolvedLink.Video("dQw4w9WgXcQ", 90L), it.resolveLink("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=90s"))
        assertEquals(ResolvedLink.Video("dQw4w9WgXcQ", 0L), it.resolveLink("https://m.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals(ResolvedLink.Video("dQw4w9WgXcQ", 3723L), it.resolveLink("https://www.youtube.com/live/dQw4w9WgXcQ#t=1h2m3s"))
        assertEquals(ResolvedLink.Playlist("https://www.youtube.com/playlist?list=PL123456"), it.resolveLink("https://www.youtube.com/playlist?list=PL123456"))
        assertTrue(it.resolveLink("https://www.youtube.com/@Fireship") is ResolvedLink.Channel)

        assertNull(it.resolveLink("javascript:youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(it.resolveLink("https://evil.com@www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(it.resolveLink("https://youtube.com.evil.com/watch?v=dQw4w9WgXcQ"))
        assertNull(it.resolveLink("https://www.youtube.com/playlist?list=../../bad"))
        assertNull(it.resolveLink("https://www.youtube.com/channel/../evil"))
    }

    @Test
    fun a16_pollReturnsTerminalFailureOnAccessDeniedExpiredAndInvalidGrant() = runTest {
        var nextBody = """{"error":"access_denied"}"""
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val t = Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                s.use {
                    val reader = BufferedReader(InputStreamReader(it.getInputStream()))
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val bytes = nextBody.toByteArray()
                    it.getOutputStream().write("HTTP/1.1 400 Bad Request\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    it.getOutputStream().write(bytes)
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val http = HttpClient()
            val account = AccountRepository(MemoryStore(), InnerTube(http), http)
            // Intercept OAuth endpoint to loopback stub by checking the real URL behavior via a proxy interceptor:
            val stubHttp = HttpClient()
            val stubClient = stubHttp.apiClient.newBuilder().addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .url("http://127.0.0.1:${server.localPort}/token")
                    .build()
                chain.proceed(req)
            }.build()
            val field = HttpClient::class.java.getDeclaredField("apiClient").apply { isAccessible = true }
            field.set(stubHttp, stubClient)
            val stubAccount = AccountRepository(MemoryStore(), InnerTube(stubHttp), stubHttp)
            val code = DeviceCode("dev", "USR-123", 5, 1800)

            nextBody = """{"error":"access_denied"}"""
            val denied = stubAccount.pollTvSignIn(code) as PollResult.TerminalFailure
            assertEquals(AuthFailureReason.ACCESS_DENIED, denied.reason)

            nextBody = """{"error":"expired_token"}"""
            val expired = stubAccount.pollTvSignIn(code) as PollResult.TerminalFailure
            assertEquals(AuthFailureReason.EXPIRED_TOKEN, expired.reason)

            nextBody = """{"error":"invalid_grant"}"""
            val invalid = stubAccount.pollTvSignIn(code) as PollResult.TerminalFailure
            assertEquals(AuthFailureReason.INVALID_GRANT, invalid.reason)

            nextBody = """{"error":"authorization_pending"}"""
            assertEquals(PollResult.Pending, stubAccount.pollTvSignIn(code))

            nextBody = """{"error":"slow_down"}"""
            assertEquals(PollResult.SlowDown, stubAccount.pollTvSignIn(code))

            assertTrue(account.accountEpoch >= 1L)
        } finally {
            runCatching { server.close() }
            t.interrupt()
        }
    }
}
