package com.mytube.tv.core.player

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.define
import com.mytube.tv.core.net.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** YouTube TV player JavaScript bundle with extracted `signatureTimestamp`. */
data class PlayerScript(
    val id: String,
    val js: String,
    val sts: Long?,
)

/** Output of solving scrambled `n` and `signatureCipher` challenges. */
data class SolvedChallenges(
    val n: Map<String, String> = emptyMap(),
    val sig: Map<String, String> = emptyMap(),
)

/** Abstraction over the JS runtime so unit tests can substitute a fake executor. */
fun interface JsExecutor {
    suspend fun execute(program: String): String
}

/** Default executor backed by `io.github.dokar3:quickjs-kt` (runs cleanly on both JVM and Android TV). */
class QuickJsExecutor : JsExecutor {
    override suspend fun execute(program: String): String {
        val quickJs = QuickJs.create(Dispatchers.Default)
        return try {
            // Increase stack size for deeply nested YouTube player AST transformations.
            quickJs.maxStackSize = 48L * 1024L * 1024L
            quickJs.memoryLimit = 256L * 1024L * 1024L
            val logged = StringBuilder()
            quickJs.define("console") {
                function("log") { args ->
                    logged.append(args.joinToString(" ") { it?.toString().orEmpty() }).append('\n')
                    Unit
                }
            }
            quickJs.evaluate<Unit>(program)
            logged.toString()
        } finally {
            quickJs.close()
        }
    }
}

/**
 * Pure JVM port of Stream-Tube-Desktop `src/api/jsc.rs` using `yt-dlp/ejs` + `quickjs-kt`.
 *
 * Bundled scripts live in `core/src/main/resources/ejs/`:
 * - `yt.solver.lib.min.js` (meriyah + astring, ISC/MIT)
 * - `yt.solver.core.min.js` (yt-dlp/ejs, Unlicense)
 *
 * Optionally supports SHA-256 verified script updates into a local writable directory.
 */
class EjsSolver(
    private val http: HttpClient,
    private val executor: JsExecutor = QuickJsExecutor(),
    private val updateDir: File? = null,
    private val maxCacheEntries: Int = 512,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()

    private var cachedPlayer: Pair<PlayerScript, Long>? = null
    private var cachedScripts: Pair<String, String>? = null

    private val solvedLru = object : LinkedHashMap<Triple<String, Boolean, String>, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Triple<String, Boolean, String>, String>?): Boolean =
            size > maxCacheEntries
    }

    /** Fetches current TV player script and `signatureTimestamp`, cached for 1 hour. */
    suspend fun fetchPlayer(forceRefresh: Boolean = false): PlayerScript = mutex.withLock {
        val now = System.currentTimeMillis()
        cachedPlayer?.let { (p, at) ->
            if (!forceRefresh && now - at < PLAYER_TTL_MS) return@withLock p
        }
        val (id, js, sts) = withContext(Dispatchers.IO) {
            val api = http.getText("https://www.youtube.com/iframe_api")
            val pid = parsePlayerId(api) ?: throw IOException("No player id in iframe_api")
            val existing = cachedPlayer?.first?.takeIf { it.id == pid }
            if (existing != null) {
                Triple(existing.id, existing.js, existing.sts)
            } else {
                val playerJs = http.getText("https://www.youtube.com/s/player/$pid/tv-player-ias.vflset/tv-player-ias.js")
                Triple(pid, playerJs, parseSignatureTimestamp(playerJs))
            }
        }
        val script = PlayerScript(id, js, sts)
        cachedPlayer = script to now
        script
    }

    /** Solves `n` and `sig` challenges with bounded LRU caching keyed by `(playerId, isSig, challenge)`. */
    suspend fun solve(
        player: PlayerScript,
        nChallenges: List<String>,
        sigChallenges: List<String>,
    ): SolvedChallenges {
        val outN = LinkedHashMap<String, String>()
        val outSig = LinkedHashMap<String, String>()
        val todoN = ArrayList<String>()
        val todoSig = ArrayList<String>()

        synchronized(solvedLru) {
            for (c in nChallenges.distinct()) {
                val hit = solvedLru[Triple(player.id, false, c)]
                if (hit != null) outN[c] = hit else todoN += c
            }
            for (c in sigChallenges.distinct()) {
                val hit = solvedLru[Triple(player.id, true, c)]
                if (hit != null) outSig[c] = hit else todoSig += c
            }
        }

        if (todoN.isEmpty() && todoSig.isEmpty()) {
            return SolvedChallenges(outN, outSig)
        }

        val (libJs, coreJs) = loadScripts()
        val requests = buildJsonArray {
            if (todoN.isNotEmpty()) {
                add(buildJsonObject {
                    put("type", "n")
                    put("challenges", buildJsonArray { todoN.forEach { add(JsonPrimitive(it)) } })
                })
            }
            if (todoSig.isNotEmpty()) {
                add(buildJsonObject {
                    put("type", "sig")
                    put("challenges", buildJsonArray { todoSig.forEach { add(JsonPrimitive(it)) } })
                })
            }
        }
        val data = buildJsonObject {
            put("type", "player")
            put("player", player.js)
            put("requests", requests)
            put("output_preprocessed", false)
        }
        val program = buildSolverProgram(libJs, coreJs, data.toString())
        val stdout = executor.execute(program).trim()
        val root = json.parseToJsonElement(stdout).jsonObject
        if (root["type"]?.jsonPrimitive?.contentOrNull == "error") {
            throw IOException("EJS solver error: ${root["error"]?.jsonPrimitive?.contentOrNull ?: "unknown"}")
        }
        val responses = root["responses"]?.jsonArray ?: throw IOException("EJS solver returned no responses")

        synchronized(solvedLru) {
            requests.zip(responses).forEach { (reqEl, respEl) ->
                val isSig = reqEl.jsonObject["type"]?.jsonPrimitive?.contentOrNull == "sig"
                val resp = respEl as? JsonObject ?: return@forEach
                if (resp["type"]?.jsonPrimitive?.contentOrNull == "error") return@forEach
                val map = resp["data"] as? JsonObject ?: return@forEach
                for ((challenge, valueEl) in map) {
                    val solved = (valueEl as? JsonPrimitive)?.contentOrNull ?: continue
                    solvedLru[Triple(player.id, isSig, challenge)] = solved
                    if (isSig) outSig[challenge] = solved else outN[challenge] = solved
                }
            }
        }
        return SolvedChallenges(outN, outSig)
    }

    /** Optionally downloads updated solver scripts when SHA-256 checksums match expected values. */
    suspend fun updateScripts(
        expectedLibSha256: String,
        expectedCoreSha256: String,
        baseUrl: String = EJS_RELEASE_BASE,
    ): Boolean = withContext(Dispatchers.IO) {
        val dir = updateDir ?: return@withContext false
        val libBytes = http.getBytes("${baseUrl.trimEnd('/')}/$LIB_SCRIPT").let { (code, b) ->
            if (code !in 200..299) return@withContext false
            b
        }
        val coreBytes = http.getBytes("${baseUrl.trimEnd('/')}/$CORE_SCRIPT").let { (code, b) ->
            if (code !in 200..299) return@withContext false
            b
        }
        if (!sha256(libBytes).equals(expectedLibSha256, ignoreCase = true)) return@withContext false
        if (!sha256(coreBytes).equals(expectedCoreSha256, ignoreCase = true)) return@withContext false
        if (!dir.exists()) dir.mkdirs()
        File(dir, LIB_SCRIPT).writeBytes(libBytes)
        File(dir, CORE_SCRIPT).writeBytes(coreBytes)
        synchronized(this@EjsSolver) {
            cachedScripts = libBytes.toString(Charsets.UTF_8) to coreBytes.toString(Charsets.UTF_8)
        }
        true
    }

    internal fun loadScripts(): Pair<String, String> {
        synchronized(this) {
            cachedScripts?.let { return it }
            val updatedLib = updateDir?.let { File(it, LIB_SCRIPT) }?.takeIf { it.isFile }
            val updatedCore = updateDir?.let { File(it, CORE_SCRIPT) }?.takeIf { it.isFile }
            val lib = updatedLib?.readText(Charsets.UTF_8) ?: readResource("/ejs/$LIB_SCRIPT")
            val core = updatedCore?.readText(Charsets.UTF_8) ?: readResource("/ejs/$CORE_SCRIPT")
            return (lib to core).also { cachedScripts = it }
        }
    }

    private fun readResource(path: String): String {
        val stream = javaClass.getResourceAsStream(path)
            ?: throw IOException("Missing bundled EJS resource: $path")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    fun clearCache() {
        synchronized(solvedLru) { solvedLru.clear() }
    }

    companion object {
        const val EJS_RELEASE_BASE = "https://github.com/yt-dlp/ejs/releases/latest/download"
        const val LIB_SCRIPT = "yt.solver.lib.min.js"
        const val CORE_SCRIPT = "yt.solver.core.min.js"
        private const val PLAYER_TTL_MS = 3_600_000L

        /** Polyfill missing in QuickJS, needed by meriyah AST cloning inside yt-dlp/ejs. */
        private const val STRUCTURED_CLONE_POLYFILL = """
if (typeof structuredClone === 'undefined') {
  globalThis.structuredClone = (root) => {
    const seen = new Map();
    const copy = (v) => {
      if (typeof v === 'function' || typeof v === 'symbol') throw new TypeError('value could not be cloned');
      if (v === null || typeof v !== 'object') return v;
      if (seen.has(v)) return seen.get(v);
      if (v instanceof RegExp) return new RegExp(v.source, v.flags);
      if (v instanceof Date) return new Date(v.getTime());
      let out;
      if (v instanceof Map) { seen.set(v, out = new Map()); v.forEach((x, k) => out.set(copy(k), copy(x))); return out; }
      if (v instanceof Set) { seen.set(v, out = new Set()); v.forEach((x) => out.add(copy(x))); return out; }
      seen.set(v, out = Array.isArray(v) ? new Array(v.length) : {});
      for (const k of Object.keys(v)) out[k] = copy(v[k]);
      return out;
    };
    return copy(root);
  };
}
"""

        /** Extracts 8-hex player id from `iframe_api` script (handles escaped `player\/`). */
        fun parsePlayerId(apiScript: String): String? {
            val escapedIdx = apiScript.indexOf("player\\/").takeIf { it >= 0 }?.let { it + 8 }
            val plainIdx = apiScript.indexOf("player/").takeIf { it >= 0 }?.let { it + 7 }
            val start = escapedIdx ?: plainIdx ?: return null
            val id = apiScript.substring(start).takeWhile {
                it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
            }
            return id.takeIf { it.length == 8 }
        }

        /** Extracts `signatureTimestamp` integer from `tv-player-ias.js`. */
        fun parseSignatureTimestamp(playerJs: String): Long? {
            val marker = "signatureTimestamp"
            val idx = playerJs.indexOf(marker)
            if (idx < 0) return null
            val rest = playerJs.substring(idx + marker.length).trimStart(':', '=', ' ')
            return rest.takeWhile { it in '0'..'9' }.toLongOrNull()
        }

        /** Builds the runnable JS program handling both `{ default: fn }` and direct `jsc` exports. */
        fun buildSolverProgram(libJs: String, coreJs: String, dataJson: String): String = buildString(libJs.length + coreJs.length + dataJson.length + 512) {
            append(STRUCTURED_CLONE_POLYFILL)
            append('\n')
            append(libJs)
            append("\nif (typeof lib !== 'undefined') Object.assign(globalThis, lib);\n")
            append("var require = (name) => (globalThis.lib && globalThis.lib[name]) || globalThis[name];\n")
            append(coreJs)
            append("\nvar __jsc = typeof jsc === 'function' ? jsc : jsc.default;\n")
            append("console.log(JSON.stringify(__jsc(")
            append(dataJson)
            append(")));\n")
        }

        internal fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
