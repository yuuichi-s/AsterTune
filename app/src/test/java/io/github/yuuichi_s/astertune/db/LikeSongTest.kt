/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.db

import android.app.Application
import io.github.yuuichi_s.astertune.db.entities.SongEntity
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

/** Tests that liking and unliking songs keeps their other data. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class LikeSongTest {
    private lateinit var database: MusicDatabase

    private val addedAt = LocalDateTime.of(2025, 1, 2, 3, 4)
    private val downloadedAt = LocalDateTime.of(2025, 2, 3, 4, 5)
    private val likedAt = LocalDateTime.of(2025, 3, 4, 5, 6)
    private val now = LocalDateTime.of(2026, 1, 1, 0, 0)

    private val localSong = SongEntity(
        id = "LSsong", title = "Local", isLocal = true, localPath = "/storage/emulated/0/Music/s.flac",
        inLibrary = addedAt,
    )
    private val downloadedSong = SongEntity(
        id = "downloaded", title = "Downloaded", localPath = "/storage/emulated/0/Download/d.mka",
        inLibrary = addedAt, dateDownload = downloadedAt,
    )
    private val songOutsideLibrary = SongEntity(id = "outside", title = "Outside", localPath = null)

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun likingLocalSongKeepsDateAdded() =
        checkLike(localSong, localSong.copy(liked = true, likedDate = now))

    @Test
    fun likingLocalSongOutsideLibraryDoesNotAddIt() {
        val removed = localSong.copy(inLibrary = null, localPath = null)
        checkLike(removed, removed.copy(liked = true, likedDate = now))
    }

    @Test
    fun likingDownloadedSongKeepsDateAddedAndDownload() =
        checkLike(downloadedSong, downloadedSong.copy(liked = true, likedDate = now))

    @Test
    fun likingYouTubeSongAddsItToLibrary() =
        checkLike(songOutsideLibrary, songOutsideLibrary.copy(liked = true, likedDate = now, inLibrary = now))

    @Test
    fun likingLikedSongKeepsLikeDateAndAddsItToLibrary() {
        val liked = songOutsideLibrary.copy(liked = true, likedDate = likedAt)
        checkLike(liked, liked.copy(inLibrary = now))
    }

    @Test
    fun likingTheSameSongTwiceKeepsItLiked() {
        database.insert(localSong)
        database.likeSong(localSong.id, now)
        database.likeSong(localSong.id, now.plusSeconds(1))
        assertEquals(localSong.copy(liked = true, likedDate = now), storedSong(localSong.id))
    }

    @Test
    fun removingLikeKeepsOtherData() {
        for (song in listOf(localSong, downloadedSong)) {
            database.insert(song.copy(liked = true, likedDate = likedAt))
            database.removeLike(song.id)
            assertEquals(song, storedSong(song.id))
        }
    }

    private fun checkLike(before: SongEntity, expected: SongEntity) {
        database.insert(before)
        database.likeSong(before.id, now)
        assertEquals(expected, storedSong(before.id))
    }

    private fun storedSong(id: String) = runBlocking { database.song(id).first()?.song }
}
