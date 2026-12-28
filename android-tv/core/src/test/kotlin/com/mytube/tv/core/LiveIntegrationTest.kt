package com.mytube.tv.core

import com.mytube.tv.core.account.AccountRepository
import com.mytube.tv.core.account.SecureStore
import com.mytube.tv.core.innertube.AdFilter
import com.mytube.tv.core.innertube.ClientProfile
import com.mytube.tv.core.innertube.ItemParser
import com.mytube.tv.core.innertube.InnerTube
import com.mytube.tv.core.innertube.NewPipeFallbackExtractor
import com.mytube.tv.core.innertube.StreamResolver
import com.mytube.tv.core.model.CodecPref
import com.mytube.tv.core.model.SearchFilters
import com.mytube.tv.core.model.StreamBackend
import com.mytube.tv.core.model.VideoItem
import com.mytube.tv.core.net.HttpClient
import com.mytube.tv.core.player.EjsSolver
import com.mytube.tv.core.proxy.LocalStreamProxy
import com.mytube.tv.core.services.ChannelRssClient
import com.mytube.tv.core.services.DeArrowClient
import com.mytube.tv.core.services.ReturnYouTubeDislikeClient
import com.mytube.tv.core.services.SponsorBlockClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.put
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URI
import kotlin.time.Duration.Companion.minutes

/**
 * Opt-in live end-to-end YouTube integration tests.
 * Disabled by default; run with: `./gradlew :core:test --tests "*LiveIntegrationTest" -PliveTest=true`
 */
class LiveIntegrationTest {
    private fun requireLive() {
        assumeTrue(
            "Skipping live test (pass -PliveTest=true to enable)",
            System.getProperty("mytube.liveTest").equals("true", ignoreCase = true),
        )
    }

    private fun memoryStore(): SecureStore = object : SecureStore {
        private var v: String? = null
        override fun read(): String? = v
        override fun write(value: String?) {
            v = value
        }
    }

    private fun httpRangeGet(url: String, rangeHeader: String? = null): Triple<Int, String, ByteArray> {
        val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            if (rangeHeader != null) setRequestProperty("Range", rangeHeader)
        }
        return try {
            val code = conn.responseCode
            val contentType = conn.contentType.orEmpty()
            val stream = if (code in 200..399) conn.inputStream else conn.errorStream
            val bytes = stream?.use { input ->
                val buf = ByteArray(65536)
                var total = 0
                while (total < buf.size) {
                    val n = input.read(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                }
                buf.copyOf(total)
            } ?: ByteArray(0)
            Triple(code, contentType, bytes)
        } finally {
            conn.disconnect()
        }
    }

    @Test
    fun liveVietnameseSearchAndNextPage() = runTest(timeout = 2.minutes) {
        requireLive()
        val api = InnerTube(HttpClient(), language = "vi", region = "VN")
        val tv = api.call("search", ClientProfile.TVHTML5_V7) { put("query", "Android Developers") }
        val tvVideos = ItemParser.collect(tv["contents"] ?: tv).items.filterIsInstance<VideoItem>()
        println("TVHTML5 search without account: ${tvVideos.size} videos")
        assertTrue(tvVideos.any { InnerTube.isVideoId(it.id) })
        for (term in listOf("lập trình Kotlin Android", "Android Developers", "bóng đá")) {
            val start = System.nanoTime()
            val page = api.search(term)
            val elapsed = (System.nanoTime() - start) / 1_000_000
            val videos = page.items.filterIsInstance<VideoItem>()
            println("Search $term: ${videos.size} videos, ${page.items.size} results in $elapsed ms")
            assertTrue("No usable video for $term", videos.any { it.title.isNotBlank() && InnerTube.isVideoId(it.id) })
            if (term == "lập trình Kotlin Android") {
                val token = requireNotNull(page.continuation)
                val next = api.searchMore(token)
                val ids = page.items.map { it.key }.toSet()
                assertTrue("Next page contained no new results", next.items.any { it.key !in ids })
            }
        }
    }

    @Test
    fun liveInnerTubeBrowseSearchCommentsShortsChannelPlaylist() = runTest(timeout = 2.minutes) {
        requireLive()
        val http = HttpClient()
        val it = InnerTube(http, language = "vi", region = "VN")

        // 1. Home (signed-out automatically falls back to official topic channels)
        val home = it.browseHome()
        println("[LIVE] home items=${home.items.size} shelves=${home.shelves.size} chips=${home.chips.map { c -> c.label }} cont=${home.continuation != null}")
        val homeVideos = home.items.filterIsInstance<VideoItem>()
        assertTrue("Expected real home items, got ${home.items.size}", homeVideos.isNotEmpty())
        homeVideos.forEach { v ->
            assertTrue("Expected 11-char video id, got '${v.id}'", InnerTube.isVideoId(v.id))
            assertTrue("Expected valid thumbnail for ${v.id}: ${v.thumbnail}", v.thumbnail.startsWith("http"))
        }

        // 1b. Explore & Music topic channels
        val explore = it.browseExplore()
        val music = it.browseMusic()
        println("[LIVE] explore items=${explore.items.size} music items=${music.items.size}")
        assertTrue("Expected explore items", explore.items.isNotEmpty())
        assertTrue("Expected music items", music.items.isNotEmpty())

        // 2. Search English & Vietnamese + Suggestions
        val searchEn = it.search("lofi hip hop", SearchFilters())
        println("[LIVE] search 'lofi hip hop' items=${searchEn.items.size} cont=${searchEn.continuation != null}")
        assertTrue("Expected results for 'lofi hip hop'", searchEn.items.isNotEmpty())
        val searchVi = it.search("nhạc việt", SearchFilters())
        val viVideos = searchVi.items.filterIsInstance<VideoItem>()
        println("[LIVE] search 'nhạc việt' items=${searchVi.items.size} sample=${viVideos.firstOrNull()?.let { v -> "${v.id} '${v.title}' views=${v.viewCount} (${v.viewCountText}) pub=${v.uploadedText} at=${v.uploadedAt}" }}")
        assertTrue("Expected results for 'nhạc việt'", viVideos.isNotEmpty())
        val sug = it.searchSuggestions("nhạc việt")
        println("[LIVE] suggestions=${sug.take(5)}")
        assertTrue("Expected suggestions", sug.isNotEmpty())

        // 3. WatchNext + Comments (Top / Timed / Newest) + Live stream discovery
        val liveSearch = it.search("live news", SearchFilters(live = true))
        val liveVid = liveSearch.items.filterIsInstance<VideoItem>().firstOrNull { v -> v.isLive }
            ?: liveSearch.items.filterIsInstance<VideoItem>().firstOrNull()
        println("[LIVE] discovered live=${liveVid?.id} '${liveVid?.title}' isLive=${liveVid?.isLive}")
        val next = liveVid?.let { lv -> it.watchNext(lv.id) }
        if (next != null) {
            println("[LIVE] watchNext(${liveVid.id}) title='${next.title}' ch='${next.channelName}' related=${next.related.size} liveChat=${next.liveChatTokens != null}")
        }
        val nextVod = it.watchNext("dQw4w9WgXcQ")
        println("[LIVE] watchNext(dQw4w9WgXcQ) title='${nextVod.title}' related=${nextVod.related.size} chapters=${nextVod.chapters.size} heatmap=${nextVod.heatmap.size} commentsTok=${nextVod.commentsEntry.token != null} top=${nextVod.commentsEntry.sortTop != null} timed=${nextVod.commentsEntry.sortTimed != null} new=${nextVod.commentsEntry.sortNew != null}")
        assertTrue("Expected related videos for dQw4w9WgXcQ", nextVod.related.isNotEmpty())
        val commentToken = nextVod.commentsEntry.sortTop ?: nextVod.commentsEntry.token
        if (commentToken != null) {
            val topPage = it.comments(commentToken)
            println("[LIVE] comments(Top) count=${topPage.comments.size} headerCount='${topPage.countText}' top=${topPage.sortTopToken != null} timed=${topPage.sortTimedToken != null} new=${topPage.sortNewToken != null} sample='${topPage.comments.firstOrNull()?.author}: ${topPage.comments.firstOrNull()?.text?.take(40)}'")
            assertTrue("Expected comments", topPage.comments.isNotEmpty())
            topPage.sortNewToken?.let { newTok ->
                val newPage = it.comments(newTok)
                println("[LIVE] comments(Newest) count=${newPage.comments.size}")
            }
            topPage.sortTimedToken?.let { timedTok ->
                val timedPage = it.comments(timedTok)
                println("[LIVE] comments(Timed) count=${timedPage.comments.size}")
            }
        } else {
            println("[LIVE] WARN: no comment token on dQw4w9WgXcQ")
        }

        // 4. Shorts feed
        val shorts = it.shortsFeed()
        println("[LIVE] shorts items=${shorts.items.size} sample=${shorts.items.firstOrNull()?.id} cont=${shorts.continuation != null}")
        assertTrue("Expected shorts", shorts.items.isNotEmpty())

        // 5. Channel
        val ch = it.browseChannel("UCsBjURrPoezykLs9EqgamOA")
        println("[LIVE] channel name='${ch.name}' handle=${ch.handle} subs=${ch.subscribers} tabs=${ch.tabs.map { t -> t.title }} items=${ch.items.size}")
        assertTrue("Expected channel name", ch.name.isNotBlank())

        // 6. Playlist
        val pl = it.browsePlaylist("PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf")
        println("[LIVE] playlist name='${pl.name}' count=${pl.count} items=${pl.items.size}")
        assertTrue("Expected playlist items", pl.items.isNotEmpty())

        // 7. End screen scrape
        val endScreens = it.fetchEndScreen("dQw4w9WgXcQ")
        println("[LIVE] endScreens(dQw4w9WgXcQ)=${endScreens.size}")

        // 8. Live Chat check on discovered live stream
        val liveChat = next?.liveChatTokens
        if (liveChat != null) {
            val batch = it.pollLiveChat(liveChat.topToken)
            println("[LIVE] liveChat batch=${batch.messages.size} timeoutMs=${batch.timeoutMs}")
        } else {
            println("[LIVE] liveChat tokens absent on ${liveVid?.id}")
        }
    }

    @Test
    fun liveStreamWaterfallEjsAndLocalProxy() = runTest(timeout = 3.minutes) {
        requireLive()
        val http = HttpClient()
        val innerTube = InnerTube(http, language = "en", region = "US")
        val ejs = EjsSolver(http)
        val newPipe = NewPipeFallbackExtractor(http)

        LocalStreamProxy(http).use { proxy ->
            val resolver = StreamResolver(
                innerTube = innerTube,
                ejsSolver = ejs,
                http = http,
                proxy = proxy,
                fallbackExtractor = newPipe,
                backendProvider = { StreamBackend.AUTO },
                codecPrefProvider = { CodecPref.AUTO },
            )

            // 1. Live TV player script + EjsSolver real execution!
            val player = ejs.fetchPlayer(forceRefresh = true)
            println("[LIVE] EjsSolver player id=${player.id} sts=${player.sts} jsLen=${player.js.length}")
            assertNotNull("Expected sts from tv-player-ias.js", player.sts)
            val t0 = System.currentTimeMillis()
            val solved = ejs.solve(player, listOf("Ah-_xXRqTGCumKp9a"), emptyList())
            val elapsed = System.currentTimeMillis() - t0
            println("[LIVE] EjsSolver quickjs-kt solved=${solved.n} in ${elapsed}ms")
            assertTrue("Expected solved n challenge", solved.n.isNotEmpty())

            // 2. Test 3 real videos through AUTO waterfall + real proxy byte fetches (live stream discovered dynamically!)
            val liveId = innerTube.search("live news", SearchFilters(live = true)).items
                .filterIsInstance<VideoItem>().firstOrNull { v -> v.isLive }?.id
                ?: "jfKfPfyJRdk"
            val targets = listOf(
                "dQw4w9WgXcQ" to "music/popular",
                "aqz-KE-bpKQ" to "standard HD/4K (Big Buck Bunny)",
                liveId to "active live stream",
            )
            for ((vid, desc) in targets) {
                val res = runCatching { resolver.resolve(vid, forceRefresh = true) }
                if (res.isFailure) {
                    println("[LIVE] FAIL stream($vid - $desc): ${res.exceptionOrNull()?.message}")
                    throw res.exceptionOrNull()!!
                }
                val info = res.getOrThrow()
                println(
                    "[LIVE] OK stream($vid - $desc): source=${info.source} live=${info.isLive} hlsOnly=${info.hlsOnly} " +
                        "hls=${info.hlsUrl != null} video=${info.video.size}(top=${info.video.firstOrNull()?.qualityLabel}/${info.video.firstOrNull()?.codec}) " +
                        "audio=${info.audio.size} muxed=${info.muxed.size} captions=${info.captions.size} sb=${info.storyboard != null}",
                )

                // Fetch real bytes through LocalStreamProxy!
                val hlsUrl = info.hlsUrl
                if (hlsUrl != null) {
                    val proxiedHls = proxy.localHlsUrl(hlsUrl, maxHeight = 1080)
                    val (code, ctype, bytes) = httpRangeGet(proxiedHls)
                    val text = bytes.toString(Charsets.UTF_8)
                    println("[LIVE] PROXY HLS($vid): HTTP $code type=$ctype bytes=${bytes.size} startsM3U=${text.startsWith("#EXTM3U")}")
                    assertTrue("HLS proxy expected 200, got $code", code == 200)
                    assertTrue("HLS proxy expected #EXTM3U", text.startsWith("#EXTM3U"))
                    // Also follow one rewritten media playlist / segment URL if present
                    val firstSub = text.lineSequence().firstOrNull { it.startsWith("http://127.0.0.1:") }
                    if (firstSub != null) {
                        val (sc, sct, sb) = httpRangeGet(firstSub)
                        val st = sb.toString(Charsets.UTF_8)
                        println("[LIVE] PROXY HLS sub($vid): HTTP $sc type=$sct bytes=${sb.size} startsM3U=${st.startsWith("#EXTM3U")}")
                        val segUrl = st.lineSequence().firstOrNull { it.startsWith("http://127.0.0.1:") }
                        if (segUrl != null) {
                            val (gc, gct, gb) = httpRangeGet(segUrl, "bytes=0-65535")
                            println("[LIVE] PROXY HLS seg($vid): HTTP $gc type=$gct bytes=${gb.size}")
                        }
                    }
                } else {
                    val streamUrl = (info.video.firstOrNull() ?: info.muxed.firstOrNull())?.url
                    assertNotNull("Expected playable stream URL for $vid", streamUrl)
                    val proxied = proxy.localStreamUrl(streamUrl!!, (info.video.firstOrNull() ?: info.muxed.firstOrNull())?.contentLength)
                    val (code, ctype, bytes) = httpRangeGet(proxied, "bytes=0-65535")
                    println("[LIVE] PROXY RANGE($vid): HTTP $code type=$ctype bytes=${bytes.size}")
                    assertTrue("Range proxy expected 200/206, got $code", code == 200 || code == 206)
                    assertTrue("Expected non-empty bytes", bytes.isNotEmpty())
                }

                // Fetch real caption VTT through LocalStreamProxy
                val cap = info.captions.firstOrNull()
                if (cap != null) {
                    val proxiedCap = proxy.localCaptionUrl(cap.url, cap.autoGenerated)
                    val (cc, cct, cb) = httpRangeGet(proxiedCap)
                    val ct = cb.toString(Charsets.UTF_8)
                    println("[LIVE] PROXY CAPTION($vid ${cap.language} auto=${cap.autoGenerated}): HTTP $cc type=$cct bytes=${cb.size} startsVTT=${ct.startsWith("WEBVTT")}")
                    assertTrue("Caption proxy expected 200, got $cc", cc == 200)
                    assertTrue("Caption proxy expected WEBVTT", ct.startsWith("WEBVTT"))
                } else {
                    println("[LIVE] PROXY CAPTION($vid): none available")
                }
            }

            // 3. Also explicitly probe TV v5 + EJS path (signed-out) and NewPipeExtractor fallback!
            val tvRes = runCatching { resolver.tv("dQw4w9WgXcQ", null) }
            println("[LIVE] EXPLICIT TV+EJS(dQw4w9WgXcQ): ok=${tvRes.isSuccess} ${tvRes.getOrNull()?.let { "v=${it.video.size} a=${it.audio.size} src=${it.source}" } ?: tvRes.exceptionOrNull()?.message}")

            val vrRes = runCatching { resolver.androidVr("aqz-KE-bpKQ") }
            println("[LIVE] EXPLICIT ANDROID_VR(aqz-KE-bpKQ): ok=${vrRes.isSuccess} ${vrRes.getOrNull()?.let { "v=${it.video.size} a=${it.audio.size}" } ?: vrRes.exceptionOrNull()?.message}")

            val npRes = runCatching { newPipe.extract("dQw4w9WgXcQ") }
            println("[LIVE] EXPLICIT NewPipe(dQw4w9WgXcQ): ok=${npRes.isSuccess} ${npRes.getOrNull()?.let { "v=${it.video.size} a=${it.audio.size} hls=${it.hlsUrl != null}" } ?: npRes.exceptionOrNull()?.message}")
        }
    }

    @Test
    fun liveThirdPartyServicesAndDeviceCode() = runTest(timeout = 2.minutes) {
        requireLive()
        val http = HttpClient()
        val sb = SponsorBlockClient(http).segments("O7W1UoDc1LA")
        println("[LIVE] SponsorBlock(O7W1UoDc1LA) segments=${sb.size} cats=${sb.map { it.category.key }.distinct()}")
        assertTrue("Expected live SponsorBlock segments for O7W1UoDc1LA", sb.isNotEmpty())

        val da = DeArrowClient(http).branding("dQw4w9WgXcQ")
        println("[LIVE] DeArrow(dQw4w9WgXcQ) title='${da.title}' thumb=${da.thumbnailUrl != null}")

        val ryd = ReturnYouTubeDislikeClient(http).votes("dQw4w9WgXcQ")
        println("[LIVE] RYD(dQw4w9WgXcQ) votes=$ryd")
        assertNotNull("Expected RYD votes for dQw4w9WgXcQ", ryd)

        val rssRes = runCatching { ChannelRssClient(http).fetch("UCsBjURrPoezykLs9EqgamOA") }
        println("[LIVE] RSS(Fireship) ok=${rssRes.isSuccess} ${rssRes.getOrNull()?.let { (ch, v) -> "ch='$ch' items=${v.size}" } ?: rssRes.exceptionOrNull()?.message}")

        // Verify FeedRepository fallback to InnerTube browseChannel recovers real uploads even if RSS returns 503
        val innerTube = InnerTube(http)
        val saved = ArrayList<VideoItem>()
        val feedRepo = com.mytube.tv.core.feed.FeedRepository(
            store = object : com.mytube.tv.core.feed.FeedStore {
                override suspend fun subscribedChannels() = listOf(
                    com.mytube.tv.core.model.ChannelItem("https://www.youtube.com/channel/UCsBjURrPoezykLs9EqgamOA", "UCsBjURrPoezykLs9EqgamOA", "Fireship", null),
                )
                override suspend fun upsertFeedVideos(channel: com.mytube.tv.core.model.ChannelItem, videos: List<VideoItem>) {
                    saved += videos
                }
                override suspend fun pruneOlderThan(cutoffMs: Long) {}
                override suspend fun pruneUnsubscribed() {}
            },
            rssClient = ChannelRssClient(http),
            channelFallback = { sub -> innerTube.browseChannel(sub.id).items.filterIsInstance<VideoItem>() },
        )
        val failedCount = feedRepo.refresh()
        println("[LIVE] FeedRepository.refresh(RSS + channelFallback) failed=$failedCount saved=${saved.size}")
        assertTrue("Expected FeedRepository to retrieve Fireship videos via RSS or fallback", failedCount == 0 && saved.isNotEmpty())

        val account = AccountRepository(memoryStore(), innerTube, http)
        val code = account.startTvSignIn()
        println("[LIVE] TV OAuth deviceCode len=${code.deviceCode.length} userCode=${code.userCode} url=${code.verificationUrl} interval=${code.intervalSec}s")
        assertTrue("Expected non-empty userCode", code.userCode.isNotBlank())
        assertTrue("Expected verificationUrl", code.verificationUrl.startsWith("https://"))
    }
}
