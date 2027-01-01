/*
 * Copyright (C) 2027 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.db

import android.app.Application
import io.github.yuuichi_s.astertune.db.entities.AlbumArtistMap
import io.github.yuuichi_s.astertune.db.entities.AlbumEntity
import io.github.yuuichi_s.astertune.db.entities.ArtistEntity
import io.github.yuuichi_s.astertune.db.entities.GenreEntity
import io.github.yuuichi_s.astertune.db.entities.SongAlbumMap
import io.github.yuuichi_s.astertune.db.entities.SongArtistMap
import io.github.yuuichi_s.astertune.db.entities.SongEntity
import io.github.yuuichi_s.astertune.db.entities.SongGenreMap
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

/** Stored positions run opposite to both the ID order and the insertion order. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class StoredOrderTest {
    private lateinit var database: MusicDatabase
    private val ids = listOf("a", "b", "c")
    private val storedOrder = ids.reversed()

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
        ids.forEach { id ->
            database.insert(ArtistEntity(id = id, name = id))
            database.insert(SongEntity(id = id, title = id, localPath = null, inLibrary = LocalDateTime.of(2026, 1, 1, 0, 0)))
        }
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun songArtistsFollowStoredOrder() = runBlocking {
        ids.forEach { database.insert(SongArtistMap("a", it, storedOrder.indexOf(it))) }

        assertEquals(storedOrder, database.song("a").first()?.artists?.map { it.id })
    }

    @Test
    fun songGenresFollowStoredOrder() = runBlocking {
        ids.forEach {
            database.insert(GenreEntity(id = it, title = it))
            database.insert(SongGenreMap("a", it, storedOrder.indexOf(it)))
        }

        assertEquals(storedOrder, database.song("a").first()?.genre?.map { it.id })
    }

    @Test
    fun albumArtistsFollowStoredOrder() = runBlocking {
        database.insert(AlbumEntity(id = "album", title = "Album", songCount = 1, duration = 0))
        database.insert(SongAlbumMap("a", "album", 0))
        database.insert(SongArtistMap("a", "a", 0))
        ids.forEach { database.insert(AlbumArtistMap("album", it, storedOrder.indexOf(it))) }

        assertEquals(storedOrder, database.album("album").first()?.artists?.map { it.id })
        assertEquals(storedOrder, database.artistSongAlbums("a").first().single().artists.map { it.id })
    }
}
