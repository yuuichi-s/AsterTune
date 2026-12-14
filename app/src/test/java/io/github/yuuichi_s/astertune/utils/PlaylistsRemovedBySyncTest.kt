/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.utils

import android.app.Application
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.createEmptyTestDatabase
import io.github.yuuichi_s.astertune.db.savePlaylistBookmark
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

/** Which saved YouTube playlists the library sync removes when YouTube no longer lists them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class PlaylistsRemovedBySyncTest {
    private lateinit var database: MusicDatabase

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
    }

    @After
    fun tearDown() = database.close()

    private suspend fun removedBySync(syncStartedAt: LocalDateTime, listedIds: List<String> = emptyList()) =
        playlistsRemovedBySync(
            database.playlistInLibraryAsc().first(),
            listedIds.map(::testPlaylistItem),
            pendingBookmarks = emptySet(),
            syncStartedAt,
        ).map { it.playlist.browseId }

    @Test
    fun savedPlaylistNoLongerListedOnYouTubeIsRemoved() = runBlocking {
        database.savePlaylistBookmark(testPlaylistItem("gone"), emptyList())
        database.savePlaylistBookmark(testPlaylistItem("listed"), emptyList())

        assertEquals(listOf("gone"), removedBySync(LocalDateTime.now().plusSeconds(1), listedIds = listOf("listed")))
    }

    @Test
    fun playlistSavedAfterTheSyncStartedIsKept() = runBlocking {
        val syncStartedAt = LocalDateTime.now()
        database.savePlaylistBookmark(testPlaylistItem("new"), emptyList())

        assertEquals(emptyList<String>(), removedBySync(syncStartedAt))
    }
}
