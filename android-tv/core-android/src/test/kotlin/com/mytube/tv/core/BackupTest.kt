package com.mytube.tv.core

import androidx.test.core.app.ApplicationProvider
import com.mytube.tv.core.backup.BackupChannel
import com.mytube.tv.core.backup.BackupFile
import com.mytube.tv.core.backup.BackupPlaylist
import com.mytube.tv.core.backup.BackupVideo
import com.mytube.tv.core.backup.FullBackup
import com.mytube.tv.core.backup.SubscriptionFormats
import com.mytube.tv.core.db.AppDatabase
import com.mytube.tv.core.db.Subscription
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupTest {
    private val chId = "UC1234567890123456789012"
    private val subs = listOf(Subscription("https://www.youtube.com/channel/$chId", chId, "Tech, & \"Stuff\"", null))
    private val compactJson = Json { encodeDefaults = true }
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
    fun roundTripsNewPipeOpmlTakeoutCsvAndJsonAndFreeTube() {
        val np = SubscriptionFormats.toNewPipe(subs)
        assertEquals(SubscriptionFormats.Format.NEWPIPE, SubscriptionFormats.detect(np))
        assertEquals(chId, SubscriptionFormats.parse(np, SubscriptionFormats.Format.NEWPIPE).single().channelId)

        val opml = SubscriptionFormats.toOpml(subs)
        assertEquals(SubscriptionFormats.Format.OPML, SubscriptionFormats.detect(opml))
        val opmlParsed = SubscriptionFormats.parse(opml, SubscriptionFormats.Format.OPML).single()
        assertEquals(chId, opmlParsed.channelId)
        assertEquals("Tech, & \"Stuff\"", opmlParsed.name)

        val csv = SubscriptionFormats.toTakeoutCsv(subs)
        assertEquals(SubscriptionFormats.Format.TAKEOUT, SubscriptionFormats.detect(csv))
        val csvParsed = SubscriptionFormats.parse(csv, SubscriptionFormats.Format.TAKEOUT).single()
        assertEquals("Tech, & \"Stuff\"", csvParsed.name)

        val takeoutJson = """[{"snippet":{"title":"Takeout Chan","resourceId":{"channelId":"$chId"}}}]"""
        assertEquals(SubscriptionFormats.Format.TAKEOUT, SubscriptionFormats.detect(takeoutJson))
        assertEquals("Takeout Chan", SubscriptionFormats.parseTakeout(takeoutJson).single().name)

        val freeTube = """{"name":"Main","subscriptions":[{"id":"$chId","name":"FT Chan","thumbnail":"https://img/a.jpg"}]}"""
        assertEquals(SubscriptionFormats.Format.FREETUBE, SubscriptionFormats.detect(freeTube))
        assertEquals("FT Chan", SubscriptionFormats.parseFreeTube(freeTube).single().name)
    }

    @Test
    fun encodesAndDecodesMyTubeAndLegacyFullBackupSettings() {
        val encoded = FullBackup.encodeSettings(
            mapOf(
                "incognito" to true,
                "qualityMaxHeight" to 2160,
                "defaultSpeed" to 1.5f,
                "language" to "vi",
                "blockedKeywords" to setOf("clickbait"),
            ),
        )
        val decoded = FullBackup.decodeSettings(encoded)
        assertEquals(true, decoded["incognito"])
        assertEquals(2160, decoded["qualityMaxHeight"])
        assertEquals(1.5f, decoded["defaultSpeed"])
        assertEquals("vi", decoded["language"])
        assertEquals(setOf("clickbait"), decoded["blockedKeywords"])

        val file = BackupFile(
            settings = encoded,
            subscriptions = listOf(BackupChannel("https://www.youtube.com/channel/$chId", chId, "Demo")),
        )
        val raw = compactJson.encodeToString(BackupFile.serializer(), file)
        assertEquals(SubscriptionFormats.Format.MYTUBE, SubscriptionFormats.detect(raw))
        assertEquals(1, FullBackup.parse(raw).subscriptions.size)

        val legacy = raw.replace("\"mytube_backup\"", "\"streamtube_backup\"")
        assertEquals(SubscriptionFormats.Format.MYTUBE, SubscriptionFormats.detect(legacy))
        assertTrue(FullBackup.parse(legacy).subscriptions.isNotEmpty())
    }

    @Test
    fun a14_doubleRestoreDeduplicatesPlaylistsAndMidFailureRollsBackAtomically() = runTest {
        val backup = BackupFile(
            subscriptions = listOf(BackupChannel("https://www.youtube.com/channel/$chId", chId, "Alpha")),
            playlists = listOf(
                BackupPlaylist(
                    id = 99L,
                    name = "TV Favorites",
                    system = 0,
                    videos = listOf(
                        BackupVideo("vid00000001", "One"),
                        BackupVideo("vid00000002", "Two"),
                    ),
                ),
            ),
        )
        val raw = compactJson.encodeToString(BackupFile.serializer(), backup)

        // First restore inserts 1 playlist + 2 videos + 1 subscription.
        val first = FullBackup.restoreInternal(raw, db)
        assertEquals(1, first.subscriptions)
        assertEquals(1, first.playlists)
        assertEquals(1, db.playlists().userPlaylists().size)

        // Second restore creates 0 duplicate playlists and 0 duplicate videos!
        val second = FullBackup.restoreInternal(raw, db)
        assertEquals(0, second.subscriptions)
        assertEquals(0, second.playlists)
        assertEquals(1, db.playlists().userPlaylists().size)
        val pid = db.playlists().userPlaylists().single().id
        assertEquals(2, db.playlists().videosList(pid).size)

        // Mid-restore failure rolls back ALL DB changes atomically.
        val failingBackup = BackupFile(
            subscriptions = listOf(BackupChannel("https://www.youtube.com/channel/UC9999999999999999999999", "UC9999999999999999999999", "ShouldRollback")),
            playlists = listOf(BackupPlaylist(id = 100L, name = "Ghost Playlist", system = 0)),
        )
        val failingRaw = compactJson.encodeToString(BackupFile.serializer(), failingBackup)
        val err = runCatching {
            FullBackup.restoreInternal(failingRaw, db, beforeCommitHook = { error("simulated mid-restore crash") })
        }
        assertTrue(err.isFailure)
        assertEquals(1, db.subscriptions().list().size)
        assertEquals(1, db.playlists().userPlaylists().size)
    }
}
