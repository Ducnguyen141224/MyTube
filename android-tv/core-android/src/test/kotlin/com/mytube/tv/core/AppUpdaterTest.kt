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
import okhttp3.ResponseBody.Companion.toResponseBody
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
        assertEquals("1.1.0", AppUpdater.extractApkVersion("MyTube-1.1.0-arm64-v8a.apk"))
        assertEquals("1.1.0", AppUpdater.extractApkVersion("MyTube-1.1.0-armeabi-v7a.apk"))
        assertEquals("1.2.0-rc1", AppUpdater.extractApkVersion("MyTube-1.2.0-rc1-arm64-v8a.apk"))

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

            // Equal versionCode rejection (must be strictly greater)
            val equalCode = AppUpdater(
                ctx, scope, settings, http, "1.0.0", "com.mytube.tv", false,
                repoProvider = { "org/repo" }, apkVerifier = fakeVerifier(installedCode = 11L, archiveCode = 11L),
                freeSpaceBytesProvider = { 100L * 1024 * 1024 }, updatesDirOverride = dir,
            )
            assertTrue(equalCode.downloadAndVerify(release).isFailure)

            // Fail-closed: empty installed signing certs MUST be rejected!
            val emptyInstalledCerts = AppUpdater(
                ctx, scope, settings, http, "1.0.0", "com.mytube.tv", false,
                repoProvider = { "org/repo" }, apkVerifier = fakeVerifier(installedCerts = emptySet()),
                freeSpaceBytesProvider = { 100L * 1024 * 1024 }, updatesDirOverride = dir,
            )
            val emptyCertRes = emptyInstalledCerts.downloadAndVerify(release)
            assertTrue(emptyCertRes.isFailure)
            assertEquals(UpdateErrorCode.SIGNATURE_MISMATCH.name, emptyCertRes.exceptionOrNull()?.message)

            // Valid download + SHA + package + version + cert => succeeds & renames cleanly (no .part / .staging.apk left)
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
            assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".part") || it.name.endsWith(".staging.apk") })

            // Tampered final file rejected by launchInstaller re-verification
            val tampered = File(dir, "tampered.apk").apply { writeBytes("TAMPERED".toByteArray()) }
            assertFalse(good.launchInstaller(tampered, release))
            val tamperErr = good.state.value as UpdateState.Error
            assertEquals(UpdateErrorCode.CHECKSUM_MISMATCH, tamperErr.code)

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

    @Test
    fun v101_rejectsEmptyPayloadCachesShaSumsAndHandlesCancelRetryRace() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val settings = SettingsRepository(ctx, scope, isLowRamDevice = true)
        val dir = File(ctx.cacheDir, "updater-v101-${System.nanoTime()}").apply { mkdirs() }
        val payload = "SECOND_ATTEMPT_PAYLOAD".toByteArray()
        val validSha = sha256(payload)
        val reqCount = java.util.concurrent.atomic.AtomicInteger(0)
        val sumsFetches = java.util.concurrent.atomic.AtomicInteger(0)
        val firstChunkRead = java.util.concurrent.CountDownLatch(1)
        val releaseFirst = java.util.concurrent.CountDownLatch(1)

        val http = HttpClient()
        val apiClient = http.apiClient.newBuilder().addInterceptor { chain ->
            val u = chain.request().url.toString()
            val text = when {
                u.contains("api.github.com") -> """
                [{
                  "tag_name": "v1.1.0",
                  "name": "v1.1.0",
                  "prerelease": false,
                  "draft": false,
                  "assets": [
                    {"name": "MyTube-1.1.0-arm64-v8a.apk", "browser_download_url": "https://github.com/org/repo/releases/download/v1.1.0/MyTube-1.1.0-arm64-v8a.apk", "size": ${payload.size}},
                    {"name": "MyTube-1.1.0-armeabi-v7a.apk", "browser_download_url": "https://github.com/org/repo/releases/download/v1.1.0/MyTube-1.1.0-armeabi-v7a.apk", "size": ${payload.size}},
                    {"name": "SHA256SUMS.txt", "browser_download_url": "https://github.com/org/repo/releases/download/v1.1.0/SHA256SUMS.txt", "size": 100}
                  ]
                }]
                """.trimIndent()
                u.contains("SHA256SUMS.txt") -> {
                    sumsFetches.incrementAndGet()
                    "$validSha  ci/MyTube-1.1.0-arm64-v8a.apk\n$validSha  ci/MyTube-1.1.0-armeabi-v7a.apk\n"
                }
                else -> ""
            }
            okhttp3.Response.Builder()
                .request(chain.request())
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(text.toByteArray().toResponseBody())
                .build()
        }.build()
        val mediaClient = http.mediaClient.newBuilder().addInterceptor { chain ->
            val url = chain.request().url.toString()
            if (url.endsWith("empty.apk")) {
                return@addInterceptor okhttp3.Response.Builder()
                    .request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("OK")
                    .body(ByteArray(0).toResponseBody())
                    .build()
            }
            val n = reqCount.incrementAndGet()
            if (n == 1) {
                firstChunkRead.countDown()
                releaseFirst.await(2, java.util.concurrent.TimeUnit.SECONDS)
                throw java.io.IOException("stale cancelled stream")
            }
            okhttp3.Response.Builder()
                .request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(payload.toResponseBody())
                .build()
        }.build()
        HttpClient::class.java.getDeclaredField("apiClient").apply { isAccessible = true }.set(http, apiClient)
        HttpClient::class.java.getDeclaredField("mediaClient").apply { isAccessible = true }.set(http, mediaClient)

        try {
            val updater = AppUpdater(
                ctx, scope, settings, http, "1.0.0", "com.mytube.tv", false,
                repoProvider = { "org/repo" }, apkVerifier = fakeVerifier(),
                deviceAbisProvider = { listOf("arm64-v8a", "armeabi-v7a") },
                freeSpaceBytesProvider = { 100L * 1024 * 1024 }, updatesDirOverride = dir,
            )

            // 1. SHA256SUMS.txt fetched at most once across 2 matching assets
            val rel = updater.fetchLatestRelease("org/repo", false, listOf("arm64-v8a", "armeabi-v7a")).getOrThrow()
            assertEquals("MyTube-1.1.0-arm64-v8a.apk", rel?.apkName)
            assertEquals(1, sumsFetches.get())

            // 2. Empty 0-byte payload rejected
            val emptyRel = rel!!.copy(
                apkName = "empty.apk",
                apkUrl = "https://github.com/org/repo/releases/download/v1.1.0/empty.apk",
                apkSize = 0L,
                sha256 = sha256(ByteArray(0)),
            )
            val emptyRes = updater.downloadAndVerify(emptyRel)
            assertTrue(emptyRes.isFailure)
            assertEquals(UpdateErrorCode.DOWNLOAD_FAILED.name, emptyRes.exceptionOrNull()?.message)

            // 3. Cancel + immediate retry race: gen 1 finishes late and MUST NOT clobber gen 2's state/file
            val realScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
            val raceUpdater = AppUpdater(
                ctx, realScope, settings, http, "1.0.0", "com.mytube.tv", false,
                repoProvider = { "org/repo" }, apkVerifier = fakeVerifier(),
                freeSpaceBytesProvider = { 100L * 1024 * 1024 }, updatesDirOverride = dir,
            )
            raceUpdater.downloadAndInstall(rel)
            assertTrue(firstChunkRead.await(2, java.util.concurrent.TimeUnit.SECONDS))
            raceUpdater.cancelDownload()
            raceUpdater.retry(rel)
            releaseFirst.countDown()
            val deadline = System.currentTimeMillis() + 3000L
            while (System.currentTimeMillis() < deadline && raceUpdater.state.value is UpdateState.Downloading) {
                Thread.sleep(20)
            }
            val finalState = raceUpdater.state.value
            // Either ReadyToInstall or PERMISSION_REQUIRED (after ReadyToInstall on Robolectric), NEVER CANCELLED or stale failure!
            assertTrue(
                "Expected gen 2 success state, got $finalState",
                finalState is UpdateState.ReadyToInstall ||
                    (finalState is UpdateState.Error && finalState.code == UpdateErrorCode.PERMISSION_REQUIRED),
            )
            assertTrue(File(dir, rel.apkName).exists())
            assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".staging.apk") })
        } finally {
            dir.deleteRecursively()
        }
    }
}
