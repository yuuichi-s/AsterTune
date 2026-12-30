/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.utils

import com.zionhuang.innertube.models.SongItem
import com.zionhuang.innertube.pages.PlaylistPage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Counts of rows shown for YouTube playlists whose songs are not saved. */
class PlaylistSongCountsTest {
    private val playlist = testPlaylistItem()

    private val songs = listOf(
        testSongItem("song", "MUSIC_VIDEO_TYPE_ATV"),
        testSongItem("video", "MUSIC_VIDEO_TYPE_OMV"),
        testSongItem("unplayable", null).copy(isUnplayable = true),
        testSongItem("unknown", null),
    )

    private fun page(songs: List<SongItem>) = Result.success(PlaylistPage(playlist, songs, null, null))

    @Test
    fun ownPlaylistCountsTheRowsShownWithoutVideos() = runBlocking {
        val own = playlist.copy(isEditable = true)
        val counts = PlaylistSongCounts({ Result.success(PlaylistPage(own, songs, null, null)) }, this)

        // Counts are used only while the playlist hides its videos.
        assertEquals(2, counts.get("PL"))
    }

    @Test
    fun wholePlaylistLoadedElsewhereNeedsNoFetch() = runBlocking {
        var fetches = 0
        val counts = PlaylistSongCounts({ fetches++; page(emptyList()) }, this)

        counts.record(playlist, songs)

        assertEquals(2, counts.get("PL"))
        assertEquals(0, fetches)
    }
}
