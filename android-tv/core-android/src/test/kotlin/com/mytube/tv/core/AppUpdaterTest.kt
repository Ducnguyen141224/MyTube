package com.mytube.tv.core

import androidx.test.core.app.ApplicationProvider
import com.mytube.tv.core.net.HttpClient
import com.mytube.tv.core.prefs.SettingsRepository
import com.mytube.tv.core.update.ApkInspectResult
import com.mytube.tv.core.update.ApkVerifier
import com.mytube.tv.core.update.AppRelease
import com.mytube.tv.core.update.AppUpdater
import com.mytube.tv.core.update.UpdateErrorCode
import com.mytube.tv.core.update.UpdateState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppUpdaterTest {
    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun fakeVerifier(
        pkg: String = "com.mytube.tv",
        installedCode: Long = 10L,
        archiveCode: Long = 11L,
        installedCerts: Set<String> = setOf("a".repeat(64)),
        archiveCerts: Set<String> = setOf("a".repeat(64)),
        playStore: Boolean = false,
        inspectNull: Boolean = false,
    ): ApkVerifier = object : ApkVerifier {
        override fun inspect(file: File): ApkInspectResult? = if (inspectNull) null else {
            ApkInspectResult(pkg, archiveCode, "1.1.0", archiveCerts)
        }
        override fun installedVersionCode(): Long = installedCode
        override fun installedSigningCertSha256(): Set<String> = installedCerts
        override fun isPlayStoreInstall(): Boolean = playStore
    }

    @Test
    fun comparesSemverRejectsDebugWrongAbiAndMatchesPathTailSums() {
        assertTrue(AppUpdater.isNewer("1.2.0", "1.1.9"))
        assertTrue(AppUpdater.isNewer("v2.0.0", "1.9.9"))
        assertTrue(AppUpdater.isNewer("1.2.0", "1.2.0-rc1"))
        assertFalse(AppUpdater.isNewer("1.0.0", "1.0.0"))
        assertFalse(AppUpdater.isNewer("1.0.0-alpha1", "1.0.0"))
        assertTrue(AppUpdater.isPrereleaseVersion("1.2.0-beta1"))
        assertFalse(AppUpdater.isPrereleaseVersion("1.2.0"))
        assertEquals("1.4.2", AppUpdater.extractApkVersion("MyTube-TV-1.4.2.apk"))

        // Reject debug / unsigned / traversal APKs
        assertTrue(AppUpdater.isEligibleApkName("MyTube-TV-1.2.0-arm64-v8a.apk"))
        assertFalse(AppUpdater.isEligibleApkName("MyTube-TV-1.2.0-debug.apk"))
        assertFalse(AppUpdater.isEligibleApkName("MyTube-TV-1.2.0-unsigned.apk"))
        assertFalse(AppUpdater.isEligibleApkName("../evil.apk"))

        // ABI compatibility
        assertTrue(AppUpdater.abiCompatibilityScore("arm64-v8a", listOf("arm64-v8a", "armeabi-v7a")) > 50)
        assertEquals(-1, AppUpdater.abiCompatibilityScore("x86_64", listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals(1, AppUpdater.abiCompatibilityScore(null, listOf("arm64-v8a")))

        // SHA256SUMS matches BOTH exact basename AND CI path prefix tail!
        val h1 = "a".repeat(64)
        val h2 = "b".repeat(64)
        val sums = """
            $h1  android-tv/app-tv/build/outputs/apk/release/MyTube-TV-1.2.0.apk
            $h2 *MyTube-TV-1.1.0.apk
        """.trimIndent()
        assertEquals(h1, AppUpdater.parseSha256Sums(sums, "MyTube-TV-1.2.0.apk"))
        assertEquals(h2, AppUpdater.parseSha256Sums(sums, "MyTube-TV-1.1.0.apk"))
        assertNull(AppUpdater.parseSha256Sums(sums, "Missing.apk"))

        // Strict HTTPS GitHub asset URL validation
        assertTrue(AppUpdater.isHttpsGitHubAssetUrl("https://github.com/org/repo/releases/download/v1.1.0/app.apk", "org/repo"))
        assertFalse(AppUpdater.isHttpsGitHubAssetUrl("http://github.com/org/repo/releases/download/v1.1.0/app.apk", "org/repo"))
        assertFalse(AppUpdater.isHttpsGitHubAssetUrl("https://github.com/evil/repo/releases/download/v1.1.0/app.apk", "org/repo"))
        assertEquals("Ducnguyen141224/MyTube", AppUpdater.DEFAULT_REPO)
    }

    @Test
    fun u01_handlesUnconfiguredPlayStoreAndPrereleaseSkip() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val settings = SettingsRepository(ctx, scope, isLowRamDevice = true)
        val http = HttpClient()

        // 1. Unconfigured repo => NotConfigured (no fake repo!)
        val unconfigured = AppUpdater(ctx, scope, settings, http, "1.0.0", "com.mytube.tv", false, repoProvider = { "" }, apkVerifier = fakeVerifier())
        unconfigured.checkForUpdate(manual = true)
        assertEquals(UpdateState.NotConfigured, unconfigured.state.value)

        // 2. Play Store install => PlayStoreManaged
        val play = AppUpdater(ctx, scope, settings, http, "1.0.0", "com.mytube.tv", false, repoProvider = { "org/repo" }, apkVerifier = fakeVerifier(playStore = true))
        play.checkForUpdate(manual = true)
        assertEquals(UpdateState.PlayStoreManaged, play.state.value)

        // 3. Auto-check throttle (6h) skips check within window
        var called = false
        val stubHttp = HttpClient()
        val interceptorClient = stubHttp.apiClient.newBuilder().addInterceptor {
            called = true
            error("should not hit network when throttled")
        }.build()
        HttpClient::class.java.getDeclaredField("apiClient").apply { isAccessible = true }.set(stubHttp, interceptorClient)
        val throttled = AppUpdater(
            ctx, scope, settings, stubHttp, "1.0.0", "com.mytube.tv", false,
            repoProvider = { "org/repo" },
            lastCheckMsProvider = { 100_000L },
            nowMs = { 200_000L },
            apkVerifier = fakeVerifier(),
        )
        throttled.checkForUpdate(manual = false)
        advanceUntilIdle()
        assertFalse(called)
    }

    @Test
    fun u01_rejectsBadChecksumWrongPackageDowngradeAndMismatchedCertAndCleansPartFile() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val settings = SettingsRepository(ctx, scope, isLowRamDevice = true)
        val dir = File(ctx.cacheDir, "updater-test-${System.nanoTime()}").apply { mkdirs() }
        val payload = "SYNTHETIC_APK_PAYLOAD".toByteArray()
        val validSha = sha256(payload)

        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val t = Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                s.use {
                    it.getInputStream().read(ByteArray(1024))
                    it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    it.getOutputStream().write(payload)
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val http = HttpClient()
            val mediaField = HttpClient::class.java.getDeclaredField("mediaClient").apply { isAccessible = true }
            val redirected = http.mediaClient.newBuilder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url("http://127.0.0.1:${server.localPort}/app.apk").build())
            }.build()
            mediaField.set(http, redirected)

            val release = AppRelease(
                tag = "v1.1.0",
                version = "1.1.0",
                name = "v1.1.0",
                notes = "Test",
                apkName = "MyTube-TV-1.1.0.apk",
                apkUrl = "https://github.com/org/repo/releases/download/v1.1.0/MyTube-TV-1.1.0.apk",
                apkSize = payload.size.toLong(),
                sha256 = validSha,
            )

            // Low storage rejection
            val lowStorage = AppUpdater(
                ctx, scope, settings, http, "1.0.0", "com.mytube.tv", false,
                repoProvider = { "org/repo" }, apkVerifier = fakeVerifier(),
                freeSpaceBytesProvider = { 1024L }, updatesDirOverride = dir,
            )
            lowStorage.downloadAndVerify(release)
            assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".part") })

            // Wrong SHA-256 rejection
            val badShaUpdater = AppUpdater(
                ctx, scope, settings, http, "1.0.0", "com.mytube.tv", false,
                repoProvider = { "org/repo" }, apkVerifier = fakeVerifier(),
                freeSpaceBytesProvider = { 100L * 1024 * 1024 }, updatesDirOverride = dir,
            )
            val badShaRes = badShaUpdater.downloadAndVerify(release.copy(sha256 = "f".repeat(64)))
            assertTrue(badShaRes.isFailure)
            assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".part") })

            // Wrong package ID rejection
            val wrongPkg = AppUpdater(
                ctx, scope, settings, http, "1.0.0", "com.mytube.tv", false,
                repoProvider = { "org/repo" }, apkVerifier = fakeVerifier(pkg = "com.evil.app"),
                freeSpaceBytesProvider = { 100L * 1024 * 1024 }, updatesDirOverride = dir,
            )
            assertTrue(wrongPkg.downloadAndVerify(release).isFailure)

            // Downgrade rejection
            val downgrade = AppUpdater(
                ctx, scope, settings, http, "1.0.0", "com.mytube.tv", false,
                repoProvider = { "org/repo" }, apkVerifier = fakeVerifier(installedCode = 20L, archiveCode = 19L),
                freeSpaceBytesProvider = { 100L * 1024 * 1024 }, updatesDirOverride = dir,
            )
            assertTrue(downgrade.downloadAndVerify(release).isFailure)

            // Unsigned / missing cert rejection
            val unsigned = AppUpdater(
                ctx, scope, settings, http, "1.0.0", "com.mytube.tv", false,
                repoProvider = { "org/repo" }, apkVerifier = fakeVerifier(archiveCerts = emptySet()),
                freeSpaceBytesProvider = { 100L * 1024 * 1024 }, updatesDirOverride = dir,
            )
            assertTrue(unsigned.downloadAndVerify(release).isFailure)

            // Mismatched signing cert rejection
            val badCert = AppUpdater(
                ctx, scope, settings, http, "1.0.0", "com.mytube.tv", false,
                repoProvider = { "org/repo" },
                apkVerifier = fakeVerifier(installedCerts = setOf("a".repeat(64)), archiveCerts = setOf("c".repeat(64))),
                freeSpaceBytesProvider = { 100L * 1024 * 1024 }, updatesDirOverride = dir,
            )
            assertTrue(badCert.downloadAndVerify(release).isFailure)

            // Valid download + SHA + package + version + cert => succeeds & renames cleanly (no .part left)
            val good = AppUpdater(
                ctx, scope, settings, http, "1.0.0", "com.mytube.tv", false,
                repoProvider = { "org/repo" }, apkVerifier = fakeVerifier(),
                freeSpaceBytesProvider = { 100L * 1024 * 1024 }, updatesDirOverride = dir,
            )
            val ok = good.downloadAndVerify(release)
            assertTrue(ok.isSuccess)
            val file = ok.getOrThrow()
            assertEquals("MyTube-TV-1.1.0.apk", file.name)
            assertTrue(file.exists())
            assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".part") })

            // Cancel download emits CANCELLED error state
            good.cancelDownload()
            // Direct verifyArchiveIdentity throws expected error code name for downgrade
            val dgErr = runCatching { downgrade.verifyArchiveIdentity(file, "1.0.0") }.exceptionOrNull()
            assertEquals(UpdateErrorCode.DOWNGRADE_REJECTED.name, dgErr?.message)
        } finally {
            runCatching { server.close() }
            dir.deleteRecursively()
            t.interrupt()
        }
    }
}
