package com.mytube.tv.core.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.Settings
import androidx.core.content.FileProvider
import com.mytube.tv.core.net.HttpClient
import com.mytube.tv.core.prefs.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class AppRelease(
    val tag: String,
    val version: String,
    val name: String,
    val notes: String,
    val apkName: String,
    val apkUrl: String,
    val apkSize: Long,
    val sha256: String?,
    val prerelease: Boolean = false,
    val abi: String? = null,
)

/** Localized error/status codes mapped in UI via `strings.xml` / `GeneratedI18n` (no raw English leakage). */
enum class UpdateErrorCode {
    NOT_CONFIGURED,
    DEBUG_BUILD,
    PLAY_STORE_MANAGED,
    OFFLINE,
    HTTP_ERROR,
    INVALID_MANIFEST,
    LOW_STORAGE,
    CANCELLED,
    DOWNLOAD_FAILED,
    MISSING_CHECKSUM,
    CHECKSUM_MISMATCH,
    INVALID_PACKAGE,
    PACKAGE_MISMATCH,
    DOWNGRADE_REJECTED,
    SIGNATURE_MISSING,
    SIGNATURE_MISMATCH,
    PERMISSION_REQUIRED,
    INSTALL_LAUNCH_FAILED,
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data object NotConfigured : UpdateState
    data object PlayStoreManaged : UpdateState
    data class Available(val release: AppRelease) : UpdateState
    data class Downloading(
        val release: AppRelease,
        val progress: Float,
        val bytesRead: Long = 0L,
        val totalBytes: Long = 0L,
    ) : UpdateState
    data class ReadyToInstall(val release: AppRelease, val file: File) : UpdateState
    data class Error(
        val code: UpdateErrorCode,
        val detail: String = "",
        val release: AppRelease? = null,
    ) : UpdateState
}

/** Result of inspecting a staged `.apk` / `.part` archive before committing install. */
data class ApkInspectResult(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val signingCertSha256: Set<String>,
)

interface ApkVerifier {
    fun inspect(file: File): ApkInspectResult?
    fun installedVersionCode(): Long
    fun installedSigningCertSha256(): Set<String>
    fun isPlayStoreInstall(): Boolean
}

class AndroidApkVerifier(
    private val context: Context,
    private val expectedPackageName: String,
) : ApkVerifier {
    private val pm: PackageManager get() = context.packageManager

    @Suppress("DEPRECATION")
    override fun inspect(file: File): ApkInspectResult? = runCatching {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val info = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: return null
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
        val certs = extractCertSha256(info)
        ApkInspectResult(
            packageName = info.packageName.orEmpty(),
            versionCode = versionCode,
            versionName = info.versionName.orEmpty(),
            signingCertSha256 = certs,
        )
    }.getOrNull()

    @Suppress("DEPRECATION")
    override fun installedVersionCode(): Long = runCatching {
        val info = pm.getPackageInfo(expectedPackageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
    }.getOrDefault(0L)

    @Suppress("DEPRECATION")
    override fun installedSigningCertSha256(): Set<String> = runCatching {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val info = pm.getPackageInfo(expectedPackageName, flags)
        extractCertSha256(info)
    }.getOrDefault(emptySet())

    @Suppress("DEPRECATION")
    override fun isPlayStoreInstall(): Boolean = runCatching {
        val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            pm.getInstallSourceInfo(expectedPackageName).installingPackageName
        } else {
            pm.getInstallerPackageName(expectedPackageName)
        }
        installer == PLAY_STORE_PACKAGE
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun extractCertSha256(info: android.content.pm.PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            signingInfo.apkContentsSigners?.takeIf { it.isNotEmpty() }
                ?: signingInfo.signingCertificateHistory
        } else {
            info.signatures
        } ?: return emptySet()
        return sigs.map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    private companion object {
        const val PLAY_STORE_PACKAGE = "com.android.vending"
    }
}

private class UpdateFailure(val code: UpdateErrorCode, val detail: String = "") : IOException(code.name)

/**
 * Hardened GitHub Releases APK updater (R03 / U01-Android / R07):
 * - No hardcoded fake/placeholder repository — unconfigured repo emits [UpdateState.NotConfigured].
 * - Strict HTTPS-only manifest & download URL validation locked to the configured `owner/repo`.
 * - Rejects debug APKs, unsigned APKs, wrong ABIs, prereleases (unless opted in), and downgrades.
 * - Matches `SHA256SUMS.txt` by exact basename OR normalized path tail (`ci/out/app.apk`).
 * - Atomic `.part` staged download with free-space check, cancel, retry, and 6h auto-check throttle.
 * - Mandatory SHA-256 + package ID + versionCode + signing-certificate verification before ready/install.
 * - Play Store install detection (`isPlayStoreInstall`) refuses sideloading over Store-managed installs.
 * - Never leaves partial files or alters user DB/settings on failure.
 */
class AppUpdater(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: SettingsRepository,
    private val http: HttpClient,
    private val appVersionName: String,
    private val applicationId: String,
    private val isDebug: Boolean,
    private val repoProvider: () -> String = { "" },
    private val includePrereleaseProvider: () -> Boolean = { false },
    private val lastCheckMsProvider: () -> Long = { 0L },
    private val saveLastCheckMs: (Long) -> Unit = {},
    private val deviceAbisProvider: () -> List<String> = { Build.SUPPORTED_ABIS?.toList().orEmpty() },
    private val apkVerifier: ApkVerifier = AndroidApkVerifier(context, applicationId),
    private val freeSpaceBytesProvider: (File) -> Long = { dir ->
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            StatFs(dir.absolutePath).availableBytes
        }.getOrDefault(Long.MAX_VALUE)
    },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val updatesDirOverride: File? = null,
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _showDialog = MutableStateFlow(false)
    val showDialog: StateFlow<Boolean> = _showDialog.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var downloadJob: Job? = null
    private val downloadGeneration = AtomicLong(0L)
    private val activeCall = AtomicReference<Call?>(null)
    private val checkInFlight = AtomicBoolean(false)
    private val downloadCancelled = AtomicBoolean(false)

    private fun updatesDir(): File = updatesDirOverride ?: File(context.filesDir, "updates")

    fun dismissDialog() {
        _showDialog.value = false
    }

    fun openDialog() {
        _showDialog.value = true
    }

    fun isPlayStoreInstall(): Boolean = apkVerifier.isPlayStoreInstall()

    /** Removes stale `.part` / `.staging.apk` files always, and old APKs when cleanup preference is enabled. */
    fun cleanupDownloadedApks() {
        scope.launch(Dispatchers.IO) {
            runCatching {
                val dir = updatesDir()
                if (!dir.exists()) return@runCatching
                if (settings.current.deleteApkAfterInstall) {
                    dir.deleteRecursively()
                } else {
                    dir.listFiles()
                        ?.filter { it.name.endsWith(".part") || it.name.endsWith(".staging.apk") }
                        ?.forEach { it.delete() }
                }
            }
        }
    }

    fun checkForUpdate(manual: Boolean) {
        if (_state.value is UpdateState.Downloading) return
        if (isPlayStoreInstall()) {
            _state.value = if (manual) UpdateState.PlayStoreManaged else UpdateState.Idle
            return
        }
        val repo = repoProvider().trim()
        if (repo.isEmpty() || !isValidRepoSlug(repo)) {
            _state.value = if (manual) UpdateState.NotConfigured else UpdateState.Idle
            return
        }
        if (isDebug && !manual) {
            _state.value = UpdateState.Idle
            return
        }
        if (isDebug) {
            _state.value = UpdateState.Error(UpdateErrorCode.DEBUG_BUILD)
            return
        }
        val now = nowMs()
        if (!manual && now - lastCheckMsProvider() < AUTO_CHECK_INTERVAL_MS) {
            return
        }
        if (!checkInFlight.compareAndSet(false, true)) return
        _state.value = UpdateState.Checking
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    fetchLatestRelease(
                        repo = repo,
                        includePrerelease = includePrereleaseProvider(),
                        deviceAbis = deviceAbisProvider(),
                    )
                }
                result.fold(
                    onSuccess = { release ->
                        saveLastCheckMs(nowMs())
                        if (release != null) {
                            _state.value = UpdateState.Available(release)
                            _showDialog.value = true
                        } else {
                            _state.value = UpdateState.UpToDate
                        }
                    },
                    onFailure = { e ->
                        val code = (e as? UpdateFailure)?.code ?: classifyNetworkError(e)
                        val detail = (e as? UpdateFailure)?.detail.orEmpty()
                        _state.value = if (manual) UpdateState.Error(code, detail) else UpdateState.Idle
                    },
                )
            } finally {
                checkInFlight.set(false)
            }
        }
    }

    fun cancelDownload() {
        downloadGeneration.incrementAndGet()
        downloadCancelled.set(true)
        activeCall.getAndSet(null)?.cancel()
        downloadJob?.cancel()
        downloadJob = null
        val cur = _state.value
        if (cur is UpdateState.Downloading) {
            _state.value = UpdateState.Error(UpdateErrorCode.CANCELLED, release = cur.release)
        }
    }

    fun retry(release: AppRelease) {
        downloadAndInstall(release)
    }

    fun downloadAndInstall(release: AppRelease) {
        if (isPlayStoreInstall()) {
            _state.value = UpdateState.PlayStoreManaged
            return
        }
        // Cancel any previous in-flight attempt before starting a new generation.
        activeCall.getAndSet(null)?.cancel()
        downloadJob?.cancel()
        val gen = downloadGeneration.incrementAndGet()
        downloadCancelled.set(false)
        _state.value = UpdateState.Downloading(release, 0f, 0L, release.apkSize)
        downloadJob = scope.launch {
            val result = withContext(Dispatchers.IO) { downloadAndVerify(release, gen) }
            if (downloadGeneration.get() != gen) return@launch
            result.fold(
                onSuccess = { file ->
                    if (downloadGeneration.get() != gen) return@launch
                    _state.value = UpdateState.ReadyToInstall(release, file)
                    launchInstaller(file, release)
                },
                onFailure = { e ->
                    if (downloadGeneration.get() != gen) return@launch
                    if (e is CancellationException) {
                        _state.value = UpdateState.Error(UpdateErrorCode.CANCELLED, release = release)
                    } else {
                        val code = (e as? UpdateFailure)?.code ?: classifyNetworkError(e)
                        val detail = (e as? UpdateFailure)?.detail.orEmpty()
                        _state.value = UpdateState.Error(code, detail, release)
                    }
                },
            )
        }
    }

    fun launchInstaller(file: File, release: AppRelease? = null): Boolean {
        if (!file.exists()) return false
        if (isPlayStoreInstall()) {
            _state.value = UpdateState.PlayStoreManaged
            return false
        }
        // Re-verify final APK integrity and signing identity immediately before launching OS installer.
        runCatching {
            if (release?.sha256 != null) {
                val actual = sha256OfFile(file)
                if (!verifySha256(actual, release.sha256)) {
                    throw UpdateFailure(UpdateErrorCode.CHECKSUM_MISMATCH)
                }
            }
            verifyArchiveIdentity(file, release?.version.orEmpty())
        }.onFailure { e ->
            val code = (e as? UpdateFailure)?.code ?: UpdateErrorCode.INVALID_PACKAGE
            val detail = (e as? UpdateFailure)?.detail.orEmpty()
            _state.value = UpdateState.Error(code, detail, release)
            return false
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateState.Error(UpdateErrorCode.PERMISSION_REQUIRED, release = release)
            runCatching {
                val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(permIntent)
            }
            return false
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(context, "$applicationId.files", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrElse { e ->
            _state.value = UpdateState.Error(UpdateErrorCode.INSTALL_LAUNCH_FAILED, e.message.orEmpty(), release)
            false
        }
    }

    internal fun fetchLatestRelease(
        repo: String,
        includePrerelease: Boolean,
        deviceAbis: List<String>,
    ): Result<AppRelease?> = runCatching {
        if (!isValidRepoSlug(repo)) throw UpdateFailure(UpdateErrorCode.NOT_CONFIGURED)
        val (code, body) = try {
            http.getTextOrNull(
                "https://api.github.com/repos/$repo/releases?per_page=20",
                mapOf("Accept" to "application/vnd.github+json", "User-Agent" to HttpClient.BROWSER_UA),
            )
        } catch (e: IOException) {
            throw UpdateFailure(UpdateErrorCode.OFFLINE, e.message.orEmpty())
        }
        if (code !in 200..299) throw UpdateFailure(UpdateErrorCode.HTTP_ERROR, code.toString())
        val releases = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull()
            ?: throw UpdateFailure(UpdateErrorCode.INVALID_MANIFEST)
        var best: AppRelease? = null
        for (item in releases) {
            val obj = item as? JsonObject ?: continue
            if (obj["draft"]?.jsonPrimitive?.booleanOrNull == true) continue
            val isPre = obj["prerelease"]?.jsonPrimitive?.booleanOrNull == true
            if (isPre && !includePrerelease) continue
            val tag = obj["tag_name"]?.jsonPrimitive?.contentOrNull ?: continue
            val assets = obj["assets"] as? JsonArray ?: continue
            val parsed = pickBestApkAsset(tag, obj, assets, repo, deviceAbis, isPre) ?: continue
            if (parsed.prerelease && !includePrerelease) continue
            if (!isNewer(parsed.version, appVersionName)) continue
            if (best == null || compareVersions(parsed.version, best.version) > 0) {
                best = parsed
            }
        }
        best
    }

    internal fun downloadAndVerify(
        release: AppRelease,
        gen: Long = downloadGeneration.get(),
    ): Result<File> = runCatching {
        val repo = repoProvider().trim()
        if (!isHttpsGitHubAssetUrl(release.apkUrl, repo)) {
            throw UpdateFailure(UpdateErrorCode.INVALID_MANIFEST, "Invalid URL")
        }
        val expectedSha = release.sha256?.lowercase()?.takeIf(::isValidSha256)
            ?: throw UpdateFailure(UpdateErrorCode.MISSING_CHECKSUM)
        val dir = updatesDir().apply {
            if (!exists()) mkdirs()
        }
        val minRequiredBytes = maxOf(release.apkSize * 2L, MIN_FREE_SPACE_BYTES)
        val available = freeSpaceBytesProvider(dir)
        if (available < minRequiredBytes) {
            throw UpdateFailure(UpdateErrorCode.LOW_STORAGE, "${available / (1024 * 1024)}MB")
        }

        val safeName = release.apkName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        // Unique per-attempt staging file ending in `.apk` so PackageManager.getPackageArchiveInfo works across Android 11+/OEM TV boxes.
        val stagingFile = File(dir, "$safeName.$gen.staging.apk")
        val finalFile = File(dir, safeName)
        if (stagingFile.exists()) stagingFile.delete()

        val req = Request.Builder().url(release.apkUrl).header("User-Agent", HttpClient.BROWSER_UA).build()
        val call = http.mediaClient.newCall(req)
        activeCall.set(call)
        try {
            if (downloadGeneration.get() != gen) {
                call.cancel()
                throw UpdateFailure(UpdateErrorCode.CANCELLED)
            }
            call.execute().use { resp ->
                if (!resp.isSuccessful) throw UpdateFailure(UpdateErrorCode.HTTP_ERROR, resp.code.toString())
                val total = resp.body.contentLength().takeIf { it > 0 } ?: release.apkSize
                val digest = MessageDigest.getInstance("SHA-256")
                var written = 0L
                resp.body.byteStream().use { input ->
                    stagingFile.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (downloadGeneration.get() != gen) throw UpdateFailure(UpdateErrorCode.CANCELLED)
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            written += n
                            if (downloadGeneration.get() == gen) {
                                val pct = if (total > 0) (written.toFloat() / total).coerceIn(0f, 1f) else 0f
                                _state.value = UpdateState.Downloading(release, pct, written, total)
                            }
                        }
                    }
                }
                if (downloadGeneration.get() != gen) throw UpdateFailure(UpdateErrorCode.CANCELLED)
                if (written <= 0L) {
                    throw UpdateFailure(UpdateErrorCode.DOWNLOAD_FAILED, "empty")
                }
                if (release.apkSize > 0 && stagingFile.length() != release.apkSize) {
                    throw UpdateFailure(UpdateErrorCode.DOWNLOAD_FAILED, "incomplete")
                }
                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (!verifySha256(actualSha, expectedSha)) {
                    throw UpdateFailure(UpdateErrorCode.CHECKSUM_MISMATCH)
                }
            }

            // Inspect APK archive metadata + strict versionCode/versionName + fail-closed signing cert BEFORE committing finalFile.
            verifyArchiveIdentity(stagingFile, release.version)

            if (downloadGeneration.get() != gen) throw UpdateFailure(UpdateErrorCode.CANCELLED)
            if (finalFile.exists()) finalFile.delete()
            if (!stagingFile.renameTo(finalFile)) {
                stagingFile.copyTo(finalFile, overwrite = true)
                stagingFile.delete()
            }
            finalFile
        } catch (e: Exception) {
            if (stagingFile.exists()) stagingFile.delete()
            throw e
        } finally {
            activeCall.compareAndSet(call, null)
        }
    }

    internal fun verifyArchiveIdentity(apkFile: File, expectedVersion: String) {
        val archive = apkVerifier.inspect(apkFile)
            ?: throw UpdateFailure(UpdateErrorCode.INVALID_PACKAGE)
        if (archive.packageName != applicationId) {
            throw UpdateFailure(UpdateErrorCode.PACKAGE_MISMATCH, archive.packageName)
        }
        val installedCode = apkVerifier.installedVersionCode()
        if (installedCode > 0L && archive.versionCode <= installedCode) {
            throw UpdateFailure(UpdateErrorCode.DOWNGRADE_REJECTED, "${archive.versionCode}<=$installedCode")
        }
        if (archive.versionName.isBlank() || !isNewer(archive.versionName, appVersionName)) {
            throw UpdateFailure(UpdateErrorCode.DOWNGRADE_REJECTED, archive.versionName)
        }
        if (expectedVersion.isNotBlank() && !isNewer(expectedVersion, appVersionName)) {
            throw UpdateFailure(UpdateErrorCode.DOWNGRADE_REJECTED, expectedVersion)
        }
        if (archive.signingCertSha256.isEmpty()) {
            throw UpdateFailure(UpdateErrorCode.SIGNATURE_MISSING)
        }
        // Fail closed: if installed signing certs cannot be read, reject instead of silently bypassing verification.
        val installedCerts = apkVerifier.installedSigningCertSha256()
        if (installedCerts.isEmpty() || archive.signingCertSha256 != installedCerts) {
            throw UpdateFailure(UpdateErrorCode.SIGNATURE_MISMATCH)
        }
    }

    private fun sha256OfFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun pickBestApkAsset(
        tag: String,
        releaseObj: JsonObject,
        assets: JsonArray,
        allowedRepo: String,
        deviceAbis: List<String>,
        isReleasePrerelease: Boolean,
    ): AppRelease? {
        val candidates = ArrayList<Pair<Int, AppRelease>>()
        var sumsFetched = false
        var cachedSumsText: String? = null
        fun cachedShaFor(targetName: String): String? {
            if (!sumsFetched) {
                sumsFetched = true
                cachedSumsText = fetchSha256SumsText(assets, allowedRepo)
            }
            return cachedSumsText?.let { parseSha256Sums(it, targetName) }
        }
        for (a in assets) {
            val obj = a as? JsonObject ?: continue
            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: continue
            val url = obj["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: continue
            if (!isEligibleApkName(name)) continue
            if (!isHttpsGitHubAssetUrl(url, allowedRepo)) continue
            val abi = extractApkAbi(name)
            val abiScore = abiCompatibilityScore(abi, deviceAbis)
            if (abiScore < 0) continue

            val version = extractApkVersion(name) ?: tag.trim().trimStart('v', 'V')
            val isPre = isReleasePrerelease || isPrereleaseVersion(version)
            val size = obj["size"]?.jsonPrimitive?.longOrNull ?: 0L
            val sha = obj["digest"]?.jsonPrimitive?.contentOrNull
                ?.removePrefix("sha256:")
                ?.lowercase()
                ?.takeIf(::isValidSha256)
                ?: cachedShaFor(name)
            candidates += abiScore to AppRelease(
                tag = tag,
                version = version,
                name = releaseObj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: tag,
                notes = releaseObj["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                apkName = name,
                apkUrl = url,
                apkSize = size,
                sha256 = sha,
                prerelease = isPre,
                abi = abi,
            )
        }
        return candidates.maxByOrNull { it.first }?.second
    }

    private fun fetchSha256SumsText(assets: JsonArray, allowedRepo: String): String? {
        val sumsUrl = assets.firstNotNullOfOrNull { a ->
            val o = a as? JsonObject ?: return@firstNotNullOfOrNull null
            val n = o["name"]?.jsonPrimitive?.contentOrNull
            val u = o["browser_download_url"]?.jsonPrimitive?.contentOrNull
            if (n != null && n.equals("SHA256SUMS.txt", ignoreCase = true) && u != null && isHttpsGitHubAssetUrl(u, allowedRepo)) u else null
        } ?: return null
        val (code, text) = runCatching { http.getTextOrNull(sumsUrl) }.getOrNull() ?: return null
        return if (code in 200..299) text else null
    }

    private fun classifyNetworkError(e: Throwable): UpdateErrorCode =
        if (e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketTimeoutException) {
            UpdateErrorCode.OFFLINE
        } else {
            UpdateErrorCode.DOWNLOAD_FAILED
        }

    companion object {
        /** Default official public GitHub Releases repository for MyTube. */
        const val DEFAULT_REPO = "Ducnguyen141224/MyTube"
        const val AUTO_CHECK_INTERVAL_MS: Long = 6L * 3_600_000L
        const val MIN_FREE_SPACE_BYTES: Long = 16L * 1024L * 1024L

        private val REPO_SLUG_REGEX = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
        private val KNOWN_ABIS = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

        fun isValidRepoSlug(repo: String): Boolean =
            REPO_SLUG_REGEX.matches(repo) && !repo.contains("..")

        fun isHttpsGitHubAssetUrl(url: String, allowedRepo: String): Boolean {
            if (allowedRepo.isBlank() || !isValidRepoSlug(allowedRepo)) return false
            val uri = runCatching { URI(url) }.getOrNull() ?: return false
            if (!uri.scheme.equals("https", ignoreCase = true)) return false
            if (!uri.host.equals("github.com", ignoreCase = true)) return false
            if (uri.rawAuthority?.contains('@') == true) return false
            return url.startsWith("https://github.com/$allowedRepo/releases/download/")
        }

        fun isEligibleApkName(name: String): Boolean {
            if (!name.endsWith(".apk", ignoreCase = true)) return false
            if (name.contains('/') || name.contains('\\') || name.startsWith('.') || name.contains("..")) return false
            val low = name.lowercase()
            if (low.contains("debug") || low.contains("unsigned")) return false
            return true
        }

        fun extractApkAbi(name: String): String? {
            val low = name.lowercase()
            return KNOWN_ABIS.firstOrNull { abi -> low.contains(abi) }
        }

        /** Returns -1 if incompatible ABI, 1 for universal/untagged, 100 - idx for matching device ABI. */
        fun abiCompatibilityScore(apkAbi: String?, deviceAbis: List<String>): Int {
            if (apkAbi == null) return 1
            if (deviceAbis.isEmpty()) return 1
            val idx = deviceAbis.indexOfFirst { it.equals(apkAbi, ignoreCase = true) }
            return if (idx >= 0) 100 - idx else -1
        }

        fun isValidSha256(s: String): Boolean =
            s.length == 64 && s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

        fun verifySha256(actualHex: String, expectedHex: String): Boolean {
            if (!isValidSha256(actualHex) || !isValidSha256(expectedHex)) return false
            return MessageDigest.isEqual(
                actualHex.lowercase().toByteArray(Charsets.US_ASCII),
                expectedHex.lowercase().toByteArray(Charsets.US_ASCII),
            )
        }

        /** Matches BOTH exact basename AND normalized path tail (`ci/out/MyTube-1.2.0.apk`). */
        fun parseSha256Sums(text: String, targetFileName: String): String? {
            val targetBase = targetFileName.replace('\\', '/').substringAfterLast('/')
            return text.lineSequence()
                .map(String::trim)
                .filter { it.isNotEmpty() }
                .firstNotNullOfOrNull { line ->
                    val parts = line.split(Regex("\\s+"), limit = 2)
                    if (parts.size != 2) return@firstNotNullOfOrNull null
                    val hash = parts[0].lowercase()
                    val fileEntry = parts[1].trimStart('*', ' ').replace('\\', '/')
                    val entryBase = fileEntry.substringAfterLast('/')
                    if ((fileEntry == targetFileName || entryBase == targetBase) && isValidSha256(hash)) {
                        hash
                    } else null
                }
        }

        private val APK_VERSION_REGEX = Regex(
            """(\d+\.\d+\.\d+(?:-(?:alpha|beta|rc|pre|dev|nightly|snapshot)[A-Za-z0-9.]*)?)""",
            RegexOption.IGNORE_CASE,
        )

        fun extractApkVersion(fileName: String): String? {
            val stem = fileName.removeSuffix(".apk").removeSuffix(".APK")
            return APK_VERSION_REGEX.find(stem)?.groupValues?.getOrNull(1)
        }

        fun isPrereleaseVersion(version: String): Boolean {
            val pre = version.trim().trimStart('v', 'V').substringAfter('-', "")
            return pre.isNotEmpty()
        }

        fun isNewer(remote: String, current: String): Boolean = compareVersions(remote, current) > 0

        fun compareVersions(a: String, b: String): Int {
            val pa = parseVersion(a)
            val pb = parseVersion(b)
            for (i in pa.indices) {
                val c = pa[i].compareTo(pb[i])
                if (c != 0) return c
            }
            return 0
        }

        private fun parseVersion(v: String): LongArray {
            val clean = v.trim().trimStart('v', 'V')
            val parts = clean.split('-', limit = 2)
            val nums = parts[0].split('.').map { it.toLongOrNull() ?: 0L }
            val pre = parts.getOrNull(1)?.lowercase().orEmpty()
            val stage = when {
                pre.isEmpty() -> 9L
                pre.startsWith("rc") -> 3L
                pre.startsWith("beta") -> 2L
                pre.startsWith("alpha") -> 1L
                else -> 0L
            }
            val preNum = pre.filter { it.isDigit() }.toLongOrNull() ?: 0L
            return longArrayOf(
                nums.getOrElse(0) { 0L },
                nums.getOrElse(1) { 0L },
                nums.getOrElse(2) { 0L },
                stage,
                preNum,
            )
        }
    }
}
