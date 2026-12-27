package com.mytube.tv.core.account

import com.mytube.tv.core.innertube.ChannelAvatarCache
import com.mytube.tv.core.innertube.ClientProfile
import com.mytube.tv.core.innertube.InnerTube
import com.mytube.tv.core.innertube.InnerTubeAuth
import com.mytube.tv.core.innertube.ItemParser
import com.mytube.tv.core.innertube.JsonExt
import com.mytube.tv.core.innertube.JsonExt.get
import com.mytube.tv.core.model.ChannelItem
import com.mytube.tv.core.model.HomeFeed
import com.mytube.tv.core.model.PagedResult
import com.mytube.tv.core.model.PlaylistItem
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.core.net.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong

/** Abstraction for encrypted token storage (implemented by `KeystoreSecureStore` on Android). */
interface SecureStore {
    fun read(): String?
    fun write(value: String?)
}

data class OAuthCredentials(
    val clientId: String = DEFAULT_CLIENT_ID,
    val clientSecret: String = DEFAULT_CLIENT_SECRET,
) {
    companion object {
        // Public OAuth credentials of YouTube's TV app (same as SmartTube & Stream-Tube-Desktop).
        const val DEFAULT_CLIENT_ID = "861556708454-d6dlm3lh05idd8npek18k6be8ba3oc68.apps.googleusercontent.com"
        const val DEFAULT_CLIENT_SECRET = "SboVhoG9s0rNafixCSGGKXAT"
        const val SCOPE = "http://gdata.youtube.com https://www.googleapis.com/auth/youtube-paid-content"
    }
}

@Serializable
data class AccountInfo(
    val name: String,
    val handle: String? = null,
    val avatar: String? = null,
)

data class DeviceCode(
    val deviceCode: String,
    val userCode: String,
    val intervalSec: Int,
    val expiresInSec: Int,
    val verificationUrl: String = "https://www.youtube.com/activate",
) {
    val activateUrl: String
        get() = "https://www.youtube.com/activate?user_code=" + URLEncoder.encode(userCode, StandardCharsets.UTF_8.name())
}

enum class AuthFailureReason {
    ACCESS_DENIED,
    EXPIRED_TOKEN,
    INVALID_GRANT,
    OTHER,
}

sealed interface PollResult {
    data object Pending : PollResult
    data object SlowDown : PollResult
    data class Approved(val account: AccountInfo) : PollResult
    /** Terminal OAuth failure: caller MUST stop polling immediately. */
    data class TerminalFailure(val reason: AuthFailureReason, val errorCode: String) : PollResult
}

@Serializable
private data class TvSession(
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long,
    val account: AccountInfo,
)

/**
 * TV OAuth 2.0 Device Code sign-in repository.
 * Supports configurable OAuth credentials (defaulting to YouTube's public TV client).
 */
class AccountRepository(
    private val store: SecureStore,
    private val innerTube: InnerTube,
    private val http: HttpClient,
    private val credentialsProvider: () -> OAuthCredentials = { OAuthCredentials() },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Mutex()
    private val epochCounter = AtomicLong(1L)
    private var session: TvSession? = load()
    @Volatile var avatarCache: ChannelAvatarCache? = null

    /** Monotonic session generation bumped whenever sign-in state or account identity changes. */
    val accountEpoch: Long get() = epochCounter.get()

    private val _account = MutableStateFlow(session?.account)
    val account: StateFlow<AccountInfo?> = _account.asStateFlow()

    val signedIn: Boolean get() = _account.value != null

    private fun load(): TvSession? = runCatching {
        store.read()?.let { innerTube.json.decodeFromString(TvSession.serializer(), it) }
    }.getOrNull()

    private fun save(next: TvSession?) {
        val prev = session
        val identityChanged = (prev == null) != (next == null) ||
            prev?.refreshToken != next?.refreshToken ||
            prev?.account != next?.account
        session = next
        if (identityChanged) {
            epochCounter.incrementAndGet()
        }
        runCatching {
            store.write(next?.let { innerTube.json.encodeToString(TvSession.serializer(), it) })
        }
        _account.value = next?.account
    }

    suspend fun startTvSignIn(): DeviceCode {
        val creds = credentialsProvider()
        val deviceId = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val payload = buildJsonObject {
            put("client_id", creds.clientId)
            put("scope", OAuthCredentials.SCOPE)
            put("device_id", deviceId)
            put("device_model", "ytlr::")
        }
        val (_, v) = oauthPostStatus("https://www.youtube.com/o/oauth2/device/code", payload)
        return DeviceCode(
            deviceCode = JsonExt.str(v["device_code"]) ?: throw IOException("YouTube sent no device code"),
            userCode = JsonExt.str(v["user_code"]) ?: throw IOException("YouTube sent no user code"),
            intervalSec = (JsonExt.long(v["interval"]) ?: 5L).toInt().coerceIn(1, 60),
            expiresInSec = (JsonExt.long(v["expires_in"]) ?: 1800L).toInt(),
            verificationUrl = JsonExt.str(v["verification_url"]) ?: "https://www.youtube.com/activate",
        )
    }

    suspend fun pollTvSignIn(code: DeviceCode): PollResult {
        val creds = credentialsProvider()
        val payload = buildJsonObject {
            put("client_id", creds.clientId)
            put("client_secret", creds.clientSecret)
            put("code", code.deviceCode)
            put("grant_type", "http://oauth.net/grant_type/device/1.0")
        }
        val (_, v) = oauthPostStatus("https://www.youtube.com/o/oauth2/token", payload)
        JsonExt.str(v["error"])?.let { err ->
            return when (err) {
                "authorization_pending" -> PollResult.Pending
                "slow_down" -> PollResult.SlowDown
                "access_denied" -> PollResult.TerminalFailure(AuthFailureReason.ACCESS_DENIED, err)
                "expired_token" -> PollResult.TerminalFailure(AuthFailureReason.EXPIRED_TOKEN, err)
                "invalid_grant" -> PollResult.TerminalFailure(AuthFailureReason.INVALID_GRANT, err)
                else -> PollResult.TerminalFailure(AuthFailureReason.OTHER, err)
            }
        }
        val access = JsonExt.str(v["access_token"]) ?: throw IOException("No access token received")
        val refresh = JsonExt.str(v["refresh_token"])?.takeIf { it.isNotEmpty() } ?: throw IOException("No refresh token received")
        val expiresAt = nowMs() + ((JsonExt.long(v["expires_in"]) ?: 3600L) - 60L) * 1000L
        val info = runCatching { fetchTvAccount(access) }.getOrDefault(AccountInfo("YouTube account"))
        lock.withLock { save(TvSession(access, refresh, expiresAt, info)) }
        return PollResult.Approved(info)
    }

    /** Returns a valid Bearer token (auto-refreshing if expired), or null if signed out/revoked. */
    suspend fun tvAuth(): InnerTubeAuth.Bearer? = lock.withLock {
        val s = session ?: return@withLock null
        if (s.expiresAt > nowMs() && s.accessToken.isNotEmpty()) {
            return@withLock InnerTubeAuth.Bearer(s.accessToken)
        }
        val creds = credentialsProvider()
        val payload = buildJsonObject {
            put("client_id", creds.clientId)
            put("client_secret", creds.clientSecret)
            put("refresh_token", s.refreshToken)
            put("grant_type", "refresh_token")
        }
        val (status, v) = runCatching { oauthPostStatus("https://www.youtube.com/o/oauth2/token", payload) }
            .getOrElse { return@withLock null }
        val newAccess = JsonExt.str(v["access_token"])
        if (!newAccess.isNullOrEmpty()) {
            val exp = nowMs() + ((JsonExt.long(v["expires_in"]) ?: 3600L) - 60L) * 1000L
            save(s.copy(accessToken = newAccess, expiresAt = exp))
            return@withLock InnerTubeAuth.Bearer(newAccess)
        }
        if (status == 400 || status == 401) {
            save(null)
        }
        null
    }

    suspend fun accessTokenOrNull(): String? = tvAuth()?.token

    /**
     * Returns a valid access token ONLY if the active account epoch still equals [expectedEpoch].
     * Prevents in-flight watch reports from leaking onto a different account after sign-out/switch.
     */
    suspend fun accessTokenForEpoch(expectedEpoch: Long): String? = lock.withLock {
        if (epochCounter.get() != expectedEpoch) return@withLock null
        val s = session ?: return@withLock null
        if (s.expiresAt > nowMs() && s.accessToken.isNotEmpty()) {
            return@withLock s.accessToken
        }
        val creds = credentialsProvider()
        val payload = buildJsonObject {
            put("client_id", creds.clientId)
            put("client_secret", creds.clientSecret)
            put("refresh_token", s.refreshToken)
            put("grant_type", "refresh_token")
        }
        val (status, v) = runCatching { oauthPostStatus("https://www.youtube.com/o/oauth2/token", payload) }
            .getOrElse { return@withLock null }
        if (epochCounter.get() != expectedEpoch) return@withLock null
        val newAccess = JsonExt.str(v["access_token"])
        if (!newAccess.isNullOrEmpty()) {
            val exp = nowMs() + ((JsonExt.long(v["expires_in"]) ?: 3600L) - 60L) * 1000L
            save(s.copy(accessToken = newAccess, expiresAt = exp))
            return@withLock newAccess
        }
        if (status == 400 || status == 401) {
            save(null)
        }
        null
    }

    suspend fun signOut() {
        val refresh = lock.withLock { session?.refreshToken.also { save(null) } }
        if (!refresh.isNullOrBlank()) revoke(refresh)
    }

    private suspend fun fetchTvAccount(token: String): AccountInfo {
        val r = innerTube.call("account/accounts_list", ClientProfile.TVHTML5_V7, InnerTubeAuth.Bearer(token)) {
            putJsonObject("accountReadMask") { put("returnOwner", true) }
        }
        val item = JsonExt.find(r, "accountItem") ?: JsonExt.find(r, "accountItemRenderer") ?: r
        return AccountInfo(
            name = JsonExt.optText(item["accountName"]) ?: "YouTube account",
            handle = JsonExt.optText(item["channelHandle"]),
            avatar = JsonExt.bestThumb(item["accountPhoto"]),
        )
    }

    /** kind: "like" | "dislike" | "removelike". */
    suspend fun rate(videoId: String, kind: String) {
        val auth = tvAuth() ?: throw IOException("Not signed in")
        innerTube.call("like/$kind", ClientProfile.TVHTML5_V7, auth) {
            putJsonObject("target") { put("videoId", videoId) }
        }
    }

    suspend fun setSubscribed(channelId: String, subscribed: Boolean) {
        val auth = tvAuth() ?: throw IOException("Not signed in")
        val endpoint = if (subscribed) "subscription/subscribe" else "subscription/unsubscribe"
        innerTube.call(endpoint, ClientProfile.TVHTML5_V7, auth) {
            putJsonArray("channelIds") { add(channelId) }
        }
    }

    suspend fun homeFeed(continuation: String? = null): HomeFeed? {
        val auth = tvAuth() ?: return null
        val feed = innerTube.browseHome(continuation = continuation, auth = auth)
        return avatarCache?.fillFeed(feed, maxLookups = 12) ?: feed
    }

    /** Account subscription videos (`FEsubscriptions` via `TVHTML5_V7`) with continuation & avatars. */
    suspend fun subscriptionsFeed(continuation: String? = null): PagedResult<VideoItem> {
        val auth = tvAuth() ?: return PagedResult(emptyList(), null)
        val page = innerTube.browseSubscriptionsFeed(auth, continuation)
        val filled = avatarCache?.fillAvatars(page.items, maxLookups = 16) ?: page.items
        return page.copy(items = filled)
    }

    /** Account playlists (`FEplaylist_aggregation`, fallback `FElibrary`) incl. Watch Later & Liked Videos. */
    suspend fun playlists(): List<PlaylistItem> {
        val auth = tvAuth() ?: return emptyList()
        return innerTube.browseAccountPlaylists(auth)
    }

    suspend fun subscribedChannels(): List<ChannelItem> {
        val auth = tvAuth() ?: return emptyList()
        val out = LinkedHashMap<String, ChannelItem>()
        suspend fun scan(browseId: String) {
            val r = innerTube.call("browse", ClientProfile.TVHTML5_V7, auth) { put("browseId", browseId) }
            for (tag in listOf("tabRenderer", "pivotTabRenderer")) {
                for (t in JsonExt.findAll(r, tag)) {
                    val ep = JsonExt.at(t, "/endpoint/browseEndpoint")
                        ?: JsonExt.at(t, "/navigationEndpoint/browseEndpoint")
                        ?: JsonExt.find(t, "browseEndpoint")
                        ?: continue
                    val id = JsonExt.str(ep["browseId"])?.takeIf { it.startsWith("UC") }
                        ?: JsonExt.str(ep["params"])?.let(::channelIdFromParams)
                        ?: continue
                    val title = JsonExt.text(t["title"]).trim()
                    if (title.isEmpty() && id in out) continue
                    out.getOrPut(id) {
                        ChannelItem(
                            url = ItemParser.channelUrl(id),
                            id = id,
                            name = title,
                            avatar = JsonExt.smallThumb(t["thumbnail"]),
                        )
                    }
                }
            }
            val parsed = ItemParser.collect(r)
            for (item in parsed.items) {
                when (item) {
                    is ChannelItem -> out.putIfAbsent(item.id, item)
                    is VideoItem -> {
                        val id = item.channelId?.takeIf { it.startsWith("UC") } ?: continue
                        if (item.channelName.isBlank()) continue
                        out.getOrPut(id) {
                            ChannelItem(
                                url = ItemParser.channelUrl(id),
                                id = id,
                                name = item.channelName,
                                avatar = item.channelAvatar,
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }
        runCatching { scan("FEsubscriptions") }
        if (out.isEmpty()) {
            runCatching { scan("FEchannels") }
        }
        val list = out.values.toList()
        avatarCache?.seed(list)
        return list
    }

    /** Paginated live YouTube account watch history (`FEhistory`) with resume progress & avatars. */
    suspend fun watchHistoryPage(continuation: String? = null, limit: Int = 50): PagedResult<VideoItem> {
        val auth = tvAuth() ?: return PagedResult(emptyList(), null)
        val page = innerTube.browseHistoryPage(auth, continuation, limit)
        val filled = avatarCache?.fillAvatars(page.items, maxLookups = 16) ?: page.items
        return page.copy(items = filled)
    }

    suspend fun watchHistory(limit: Int = 200): List<VideoItem> {
        val auth = tvAuth() ?: return emptyList()
        val items = innerTube.browseHistory(auth, limit)
        return avatarCache?.fillAvatars(items, maxLookups = 16) ?: items
    }

    suspend fun searchHistory(): List<String> {
        val auth = tvAuth() ?: return emptyList()
        return innerTube.searchSuggestions("", auth)
    }

    private suspend fun oauthPostStatus(url: String, body: JsonObject): Pair<Int, JsonObject> = withContext(Dispatchers.IO) {
        val (code, text) = http.postJson(url, body.toString(), mapOf("User-Agent" to ClientProfile.TVHTML5_V7.userAgent))
        val obj = runCatching { innerTube.json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: throw IOException("Unexpected response from Google OAuth (HTTP $code)")
        code to obj
    }

    private suspend fun revoke(token: String) = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://oauth2.googleapis.com/revoke")
                .post(FormBody.Builder().add("token", token).build())
                .build()
            http.apiClient.newCall(req).execute().close()
        }
    }

    companion object {
        internal fun channelIdFromParams(params: String): String? {
            val normalized = params.replace("%3D", "=", ignoreCase = true).trimEnd('=')
            val bytes = runCatching { Base64.getUrlDecoder().decode(normalized) }
                .recoverCatching { Base64.getDecoder().decode(normalized) }
                .getOrNull() ?: return null
            val s = String(bytes, Charsets.ISO_8859_1)
            val i = s.indexOf("UC").takeIf { it >= 0 } ?: return null
            val id = s.substring(i).take(24)
            return id.takeIf { it.length == 24 && it.all { c -> c.isLetterOrDigit() || c == '_' || c == '-' } }
        }
    }
}
