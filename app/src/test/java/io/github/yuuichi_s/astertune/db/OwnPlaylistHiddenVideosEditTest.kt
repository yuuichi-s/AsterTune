/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.db

import android.app.Application
import io.github.yuuichi_s.astertune.db.entities.PlaylistEntity
import io.github.yuuichi_s.astertune.db.entities.PlaylistSong
import io.github.yuuichi_s.astertune.utils.PlaylistEditor
import io.github.yuuichi_s.astertune.utils.PlaylistVideoSettings
import io.github.yuuichi_s.astertune.utils.hidesVideos
import io.github.yuuichi_s.astertune.utils.testSongItem
import io.github.yuuichi_s.astertune.utils.visiblePlaylistSongs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Reordering and removing the shown songs of the user's own playlist while its videos are hidden. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class OwnPlaylistHiddenVideosEditTest {
    private lateinit var database: MusicDatabase
    private lateinit var editor: PlaylistEditor
    private val playlist = PlaylistEntity(id = "own", name = "Own", browseId = "PLown", isEditable = true)
    private val ownOnly = PlaylistVideoSettings(othersPlaylists = false, ownPlaylists = true)

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
        editor = PlaylistEditor(database, RuntimeEnvironment.getApplication())
        database.insert(playlist)
        // Each row is named by its set video ID. "a2" is a second row of the song "a".
        database.insertPlaylistSongs(
            playlist.id,
            listOf(
                testSongItem("a", "MUSIC_VIDEO_TYPE_ATV").copy(setVideoId = "a"),
                testSongItem("v1", "MUSIC_VIDEO_TYPE_OMV").copy(setVideoId = "v1"),
                testSongItem("b", "MUSIC_VIDEO_TYPE_ATV").copy(setVideoId = "b"),
                testSongItem("v2", "MUSIC_VIDEO_TYPE_OMV").copy(setVideoId = "v2"),
                testSongItem("c", "MUSIC_VIDEO_TYPE_ATV").copy(setVideoId = "c"),
                testSongItem("a", "MUSIC_VIDEO_TYPE_ATV").copy(setVideoId = "a2"),
            ),
        )
    }

    @After
    fun tearDown() = database.close()

    private suspend fun allRows(): List<PlaylistSong> = database.playlistSongs(playlist.id).first()

    private suspend fun shownRows(): List<PlaylistSong> =
        allRows().visiblePlaylistSongs(playlist.hidesVideos(ownOnly))

    private suspend fun order(): List<String?> = allRows().map { it.map.setVideoId }

    /** Drags the shown row at [from] to [to], as the playlist screen does. */
    private suspend fun drag(from: Int, to: Int) {
        val shown = shownRows().toMutableList()
        val row = shown.removeAt(from)
        shown.add(to, row)
        editor.move(playlist.id, row.map, shown.getOrNull(to + 1)?.map).await()
    }

    @Test
    fun movedSongIsPlacedBeforeTheShownSongThatFollowsIt() = runBlocking {
        assertEquals(listOf("a", "b", "c", "a2"), shownRows().map { it.map.setVideoId })

        drag(from = 2, to = 1)
        assertEquals(listOf("a", "v1", "c", "b", "v2", "a2"), order())

        drag(from = 0, to = 3)
        assertEquals(listOf("v1", "c", "b", "v2", "a2", "a"), order())
        assertEquals(listOf("c", "b", "a2", "a"), shownRows().map { it.map.setVideoId })
    }

    @Test
    fun removingASongRemovesOnlyThatRowAndKeepsTheVideos() = runBlocking {
        editor.remove(playlist.id, shownRows().last().map)
        assertEquals(listOf("a", "v1", "b", "v2", "c"), order())

        editor.remove(playlist.id, shownRows()[1].map)
        assertEquals(listOf("a", "v1", "v2", "c"), order())
        assertEquals(listOf(0, 1, 2, 3), allRows().map { it.map.position })
    }
}
