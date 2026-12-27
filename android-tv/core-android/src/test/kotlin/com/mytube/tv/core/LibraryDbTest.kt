package com.mytube.tv.core

import androidx.test.core.app.ApplicationProvider
import com.mytube.tv.core.db.AppDatabase
import com.mytube.tv.core.db.BlockedChannel
import com.mytube.tv.core.db.DownloadEntity
import com.mytube.tv.core.db.FeedVideo
import com.mytube.tv.core.db.HistoryEntry
import com.mytube.tv.core.db.PlaylistEntity
import com.mytube.tv.core.db.SavedPlaylist
import com.mytube.tv.core.db.SearchQuery
import com.mytube.tv.core.db.Subscription
import com.mytube.tv.core.model.VideoItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryDbTest {
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = AppDatabase.build(ApplicationProvider.getApplicationContext(), inMemory = true)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun verifiesAll9EntitiesSeededPlaylistsAndDaos() = runTest {
        // Seeded system playlists: Watch later, Liked videos, Favorites.
        val seeded = db.playlists().summaries().first()
        assertEquals(3, seeded.size)

        // History
        db.history().upsert(
            HistoryEntry("v1", "Title 1", "Chan", "https://youtube.com/channel/UC1", "https://img/1", 120, 1000L, positionMs = 45_000L),
        )
        assertEquals(45_000L, db.history().get("v1")?.positionMs)
        db.history().setPosition("v1", 60_000L)
        assertEquals(60_000L, db.history().get("v1")?.positionMs)

        // Subscriptions + Feed
        val chUrl = "https://www.youtube.com/channel/UC1234567890123456789012"
        db.subscriptions().upsert(Subscription(chUrl, "UC1234567890123456789012", "MyChan", null))
        db.feed().upsert(
            listOf(
                FeedVideo("fv1", chUrl, "MyChan", "New Upload", "https://img/f", 300, 1000, System.currentTimeMillis(), false),
                FeedVideo("fv2", "https://unsub", "Old", "Old", "https://img/o", 100, 50, System.currentTimeMillis(), false),
            ),
        )
        db.feed().pruneUnsubscribed()
        assertEquals(1, db.feed().latest(10).size)

        // Custom playlist + reorder + add
        val pid = db.playlists().insert(PlaylistEntity(name = "TV Queue"))
        db.playlists().add(pid, VideoItem("v1", "One"))
        db.playlists().add(pid, VideoItem("v2", "Two"))
        db.playlists().reorder(pid, listOf("v2", "v1"))
        val ordered = db.playlists().videosList(pid)
        assertEquals(listOf("v2", "v1"), ordered.map { it.videoId })

        // Saved playlists, Search history, Blocked channels, Downloads
        db.playlists().save(SavedPlaylist("https://youtube.com/playlist?list=PL1", "Saved PL", null, "Owner", 10))
        assertTrue(db.playlists().isSaved("https://youtube.com/playlist?list=PL1").first())

        db.misc().addSearch(SearchQuery("ambient 4k hdr"))
        assertEquals("ambient 4k hdr", db.misc().recentSearches(5).single().query)

        db.misc().block(BlockedChannel("https://youtube.com/channel/UCbad", "BadChan"))
        assertEquals(1, db.misc().blocked().first().size)

        val dlId = db.downloads().insert(
            DownloadEntity(videoId = "v1", title = "One", channelName = "Chan", thumbnail = "", durationSec = 120, audioOnly = false, qualityLabel = "1080p", status = DownloadEntity.DONE),
        )
        assertNotNull(db.downloads().completedFor("v1"))
        assertEquals(dlId, db.downloads().get(dlId)?.id)
    }
}
