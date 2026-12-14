/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.db

import android.app.Application
import com.zionhuang.innertube.models.WatchEndpoint
import com.zionhuang.innertube.pages.PlaylistPage
import io.github.yuuichi_s.astertune.db.entities.PlaylistEntity
import io.github.yuuichi_s.astertune.utils.testPlaylistItem
import io.github.yuuichi_s.astertune.utils.testSongItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * Saving a YouTube playlist to the library: from the playlist screen, from the menu of a playlist in a list
 * (whose songs are fetched afterwards), and by the library sync.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class PlaylistBookmarksTest {
    private lateinit var database: MusicDatabase
    private val playlist = testPlaylistItem()
    private val songs = listOf(testSongItem("a"), testSongItem("video", "MUSIC_VIDEO_TYPE_OMV"), testSongItem("a"))

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
    }

    @After
    fun tearDown() = database.close()

    private suspend fun libraryPlaylists() = database.playlistInLibraryAsc().first()

    private suspend fun savedRowIds(playlistId: String) = database.playlistSongs(playlistId).first().map { it.song.id }

    @Test
    fun blankTitleFromYouTubeKeepsTheSavedTitle() = runBlocking {
        val bookmark = database.savePlaylistBookmark(playlist, emptyList())
        database.fillEmptyBookmarkedPlaylist(bookmark.id, PlaylistPage(playlist.copy(title = ""), songs, null, null))
        val saved = libraryPlaylists().single().playlist
        assertEquals(playlist.title, saved.name)

        database.update(saved, playlist.copy(title = "  "))
        assertEquals(playlist.title, libraryPlaylists().single().playlist.name)
    }

    @Test
    fun blankTitleAtTheFirstSyncIsReplacedByTheNextTitle() = runBlocking {
        database.savePlaylistBookmark(playlist.copy(title = ""), emptyList())
        database.savePlaylistBookmark(playlist, emptyList())

        assertEquals(playlist.title, libraryPlaylists().single().playlist.name)
    }

    @Test
    fun songsFetchedAfterSavingFromTheMenuAreSavedWithTheirTitle() = runBlocking {
        val bookmark = database.savePlaylistBookmark(playlist, emptyList())
        database.fillEmptyBookmarkedPlaylist(bookmark.id, PlaylistPage(playlist.copy(title = "Updated"), songs, null, null))

        assertEquals("Updated", libraryPlaylists().single().playlist.name)
        assertEquals(listOf("a", "video", "a"), savedRowIds(bookmark.id))
    }

    @Test
    fun savingTheSamePlaylistAgainKeepsOnePlaylistAndItsFirstRows() = runBlocking {
        val bookmark = database.savePlaylistBookmark(playlist, songs)
        val other = listOf(testSongItem("other"))

        database.savePlaylistBookmark(playlist, emptyList())
        database.savePlaylistBookmark(playlist, other)
        database.fillEmptyBookmarkedPlaylist(bookmark.id, PlaylistPage(playlist, other, null, null))

        assertEquals(listOf(playlist.id), libraryPlaylists().map { it.playlist.browseId })
        assertEquals(listOf("a", "video", "a"), savedRowIds(bookmark.id))
    }

    @Test
    fun emptyThumbnailAndRadioFromYouTubeKeepTheSavedValues() = runBlocking {
        val saved = PlaylistEntity(
            id = "saved", name = playlist.title, browseId = playlist.id, bookmarkedAt = LocalDateTime.now(),
            thumbnailUrl = "saved-thumbnail", radioEndpointParams = "saved-radio",
        )
        database.insert(saved)
        fun current() = database.playlistEntityById(saved.id)!!

        database.update(current(), playlist.copy(thumbnail = null, radioEndpoint = null))
        assertEquals("saved-thumbnail" to "saved-radio", current().thumbnailUrl to current().radioEndpointParams)

        database.update(current(), playlist.copy(thumbnail = "", radioEndpoint = WatchEndpoint(params = "")))
        assertEquals("saved-thumbnail" to "saved-radio", current().thumbnailUrl to current().radioEndpointParams)

        database.update(current(), playlist.copy(thumbnail = "new-thumbnail", radioEndpoint = WatchEndpoint(params = "new-radio")))
        assertEquals("new-thumbnail" to "new-radio", current().thumbnailUrl to current().radioEndpointParams)
    }
}
