/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.db

import android.app.Application
import com.zionhuang.innertube.models.PlaylistItem
import com.zionhuang.innertube.models.SongItem
import com.zionhuang.innertube.pages.PlaylistPage
import io.github.yuuichi_s.astertune.constants.PlaylistFilter
import io.github.yuuichi_s.astertune.constants.PlaylistSortType
import io.github.yuuichi_s.astertune.db.entities.PlaylistEntity
import io.github.yuuichi_s.astertune.utils.PlaylistSongCounts
import io.github.yuuichi_s.astertune.utils.hidesVideos
import io.github.yuuichi_s.astertune.utils.testPlaylistItem
import io.github.yuuichi_s.astertune.utils.testSongItem
import io.github.yuuichi_s.astertune.utils.visibleDownloadCount
import io.github.yuuichi_s.astertune.utils.visiblePlaylistSongs
import io.github.yuuichi_s.astertune.utils.visibleRows
import io.github.yuuichi_s.astertune.utils.visibleSongCount
import io.github.yuuichi_s.astertune.viewmodels.libraryPlaylists
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/** Which playlist rows are hidden when playlist videos are hidden, and the counts and order that follow from them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class PlaylistVideosTest {
    private lateinit var database: MusicDatabase
    private val playlist = testPlaylistItem()

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun publicAndSavedPlaylistsKeepTheSameRowsWhenFilteringChanges() = runBlocking {
        val saved = PlaylistEntity(id = "saved", name = playlist.title, browseId = playlist.id, isEditable = false)
        val source = listOf(
            testSongItem("a", "MUSIC_VIDEO_TYPE_ATV"),
            testSongItem("video", "MUSIC_VIDEO_TYPE_OMV"),
            testSongItem("unknown", null),
            testSongItem("episode", "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"),
            testSongItem("b", "MUSIC_VIDEO_TYPE_ATV"),
            testSongItem("video", "MUSIC_VIDEO_TYPE_OMV"),
            testSongItem("a", "MUSIC_VIDEO_TYPE_ATV"),
        )
        database.insert(saved)
        database.insertPlaylistSongs(saved.id, source)
        val rows = database.playlistSongs(saved.id).first()

        val all = source.map { it.id }
        val visible = listOf("a", "unknown", "b", "a")
        fun checkRows(publicList: PlaylistItem, savedList: PlaylistEntity, enabled: Boolean, expected: List<String>) {
            assertEquals(expected, source.visibleRows(publicList.hidesVideos(enabled)).map { it.value.id })
            assertEquals(expected, rows.visiblePlaylistSongs(savedList.hidesVideos(enabled)).map { it.song.id })
        }

        checkRows(playlist, saved, true, visible)
        checkRows(playlist, saved, false, all)
        checkRows(playlist.copy(isEditable = true), saved.copy(isEditable = true), true, all)
        for (id in listOf("LM", "SE")) {
            checkRows(playlist.copy(id = id), saved.copy(browseId = id), true, all)
        }
        val local = saved.copy(isLocal = true, browseId = null)
        assertEquals(all, rows.visiblePlaylistSongs(local.hidesVideos(true)).map { it.song.id })
    }

    @Test
    fun savedPlaylistCountsMatchTheShownRows() = runBlocking {
        val saved = PlaylistEntity(
            id = "saved", name = playlist.title, browseId = playlist.id, isEditable = false,
            bookmarkedAt = LocalDateTime.now(),
        )
        val source = listOf(
            testSongItem("a", "MUSIC_VIDEO_TYPE_ATV"),
            testSongItem("video", "MUSIC_VIDEO_TYPE_OMV"),
            testSongItem("unknown", null),
            testSongItem("blank", ""),
            testSongItem("episode", "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"),
            testSongItem("video", "MUSIC_VIDEO_TYPE_OMV"),
        )
        database.insert(saved)
        database.insertPlaylistSongs(saved.id, source)
        for (id in listOf("a", "video", "blank")) database.updateDownloadStatus(id, LocalDateTime.now())
        val rows = database.playlistSongs(saved.id).first()

        for (enabled in listOf(true, false)) {
            val shown = rows.visiblePlaylistSongs(saved.hidesVideos(enabled))
            for (counted in listOf(database.playlist(saved.id).first()!!, database.playlistInLibraryAsc().first().single())) {
                assertEquals(shown.size, counted.visibleSongCount(enabled))
                assertEquals(shown.count { it.song.song.dateDownload != null }, counted.visibleDownloadCount(enabled))
            }
        }
    }

    @Test
    fun unplayableItemsAreHiddenWithVideos() = runBlocking {
        val saved = PlaylistEntity(
            id = "saved", name = playlist.title, browseId = playlist.id, isEditable = false,
            bookmarkedAt = LocalDateTime.now(),
        )
        val source = listOf(
            testSongItem("a", "MUSIC_VIDEO_TYPE_ATV"),
            testSongItem("unplayable", null).copy(isUnplayable = true),
            testSongItem("video", "MUSIC_VIDEO_TYPE_OMV"),
            testSongItem("unknown", null),
        )
        database.insert(saved)
        database.insertPlaylistSongs(saved.id, source)
        val rows = database.playlistSongs(saved.id).first()

        assertEquals(listOf("a", "unknown"), source.visibleRows(playlist.hidesVideos(true)).map { it.value.id })
        assertEquals(listOf("a", "unknown"), rows.visiblePlaylistSongs(saved.hidesVideos(true)).map { it.song.id })
        assertEquals(2, database.playlist(saved.id).first()!!.visibleSongCount(true))

        val all = source.map { it.id }
        assertEquals(all, source.visibleRows(playlist.hidesVideos(false)).map { it.value.id })
        assertEquals(all, rows.visiblePlaylistSongs(saved.hidesVideos(false)).map { it.song.id })
        assertEquals(4, database.playlist(saved.id).first()!!.visibleSongCount(false))
    }

    /** Saves the playlists for the library tests and returns the rows YouTube returns for the unsaved one. */
    private fun saveLibraryPlaylists(): List<SongItem> {
        fun saved(id: String) = PlaylistEntity(
            id = id, name = id, browseId = "PL$id", isEditable = false, bookmarkedAt = LocalDateTime.now(),
        )
        database.insert(saved("mostlyVideos"))
        database.insertPlaylistSongs(
            "mostlyVideos",
            listOf(
                testSongItem("video1", "MUSIC_VIDEO_TYPE_OMV"),
                testSongItem("video2", "MUSIC_VIDEO_TYPE_OMV"),
                testSongItem("song1", "MUSIC_VIDEO_TYPE_ATV"),
            ),
        )
        database.insert(saved("songs"))
        database.insertPlaylistSongs(
            "songs",
            listOf(testSongItem("song2", "MUSIC_VIDEO_TYPE_ATV"), testSongItem("song3", "MUSIC_VIDEO_TYPE_ATV")),
        )
        database.updateDownloadStatus("video1", LocalDateTime.now())
        // Songs not saved: YouTube reports 5 rows, of which 3 are shown when videos are hidden.
        database.insert(saved("unsaved").copy(remoteSongCount = 5))
        return listOf("s1", "v1", "s2", "v2", "s3").map { testSongItem(it, if (it.startsWith("v")) "MUSIC_VIDEO_TYPE_OMV" else null) }
    }

    @Test
    fun librarySortedBySongCountFetchesUnknownCountsAndSortsAgain() = runBlocking {
        val unsavedRows = saveLibraryPlaylists()
        val gate = CompletableDeferred<Unit>()
        val fetched = mutableListOf<String>()
        val counts = PlaylistSongCounts(
            { id -> fetched += id; gate.await(); Result.success(PlaylistPage(testPlaylistItem(id), unsavedRows, null, null)) },
            this,
        )
        fun ids(descending: Boolean) = database
            .libraryPlaylists(PlaylistFilter.LIBRARY, PlaylistSortType.SONG_COUNT, descending, hidePlaylistVideos = true, counts)

        // An unknown count is sorted as 0 until it is fetched.
        assertEquals(listOf("unsaved", "mostlyVideos", "songs"), ids(false).first().map { it.id })

        gate.complete(Unit)
        val sorted = listOf("mostlyVideos", "songs", "unsaved")
        withTimeout(5_000) { ids(false).first { list -> list.map { it.id } == sorted } }
        assertEquals(listOf("PLunsaved"), fetched)
        assertEquals(sorted.reversed(), ids(true).first().map { it.id })
    }

    @Test
    fun librarySortedBySongCountWithVideosShownCountsEveryRow() = runBlocking {
        saveLibraryPlaylists()
        val fetched = mutableListOf<String>()
        val counts = PlaylistSongCounts({ id -> fetched += id; Result.failure(IllegalStateException()) }, this)

        val ids = database
            .libraryPlaylists(PlaylistFilter.LIBRARY, PlaylistSortType.SONG_COUNT, false, hidePlaylistVideos = false, counts)
            .first().map { it.id }

        assertEquals(listOf("songs", "mostlyVideos", "unsaved"), ids)
        assertEquals(emptyList<String>(), fetched)
    }

    @Test
    fun downloadedFilterIgnoresDownloadsOfHiddenVideos() = runBlocking {
        saveLibraryPlaylists()
        val counts = PlaylistSongCounts({ Result.failure(IllegalStateException()) }, this)
        suspend fun ids(hidePlaylistVideos: Boolean) = database
            .libraryPlaylists(PlaylistFilter.DOWNLOADED, PlaylistSortType.NAME, false, hidePlaylistVideos, counts)
            .first().map { it.id }

        assertEquals(emptyList<String>(), ids(hidePlaylistVideos = true))
        assertEquals(listOf("mostlyVideos"), ids(hidePlaylistVideos = false))
    }
}
