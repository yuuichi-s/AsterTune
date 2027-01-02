/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.db

import android.app.Application
import io.github.yuuichi_s.astertune.db.entities.AlbumEntity
import io.github.yuuichi_s.astertune.db.entities.ArtistEntity
import io.github.yuuichi_s.astertune.db.entities.Song
import io.github.yuuichi_s.astertune.db.entities.SongAlbumMap
import io.github.yuuichi_s.astertune.db.entities.SongArtistMap
import io.github.yuuichi_s.astertune.db.entities.SongEntity
import io.github.yuuichi_s.astertune.models.SongTempData
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class LocalAlbumRenameTest {
    private lateinit var database: MusicDatabase

    private val addedAt = LocalDateTime.of(2025, 1, 2, 3, 4)
    private val earlier = LocalDateTime.of(2025, 2, 1, 0, 0)
    private val later = LocalDateTime.of(2025, 3, 1, 0, 0)

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
        database.insert(ArtistEntity(id = "artist", name = "Artist", isLocal = true))
        database.insert(AlbumEntity(id = "old", title = "Old", songCount = 2, duration = 0, isLocal = true, bookmarkedAt = earlier))
        addSong("a", "old")
        addSong("b", "old")
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun addSong(id: String, albumId: String, inLibrary: LocalDateTime? = addedAt) {
        database.insert(
            SongEntity(id = id, title = id, isLocal = true, inLibrary = inLibrary, localPath = "/storage/$id.flac", albumId = albumId)
        )
        database.insert(SongArtistMap(id, "artist", 0))
        database.insert(SongAlbumMap(id, albumId, 0))
    }

    private fun addOtherAlbum(bookmarkedAt: LocalDateTime?) {
        database.insert(AlbumEntity(id = "other", title = "Other", songCount = 1, duration = 0, isLocal = true, bookmarkedAt = bookmarkedAt))
        addSong("o", "other")
    }

    private fun relink(songId: String, title: String, keepAlbumId: String? = "old") {
        val path = "/storage/$songId.flac"
        val scanned = SongTempData(
            Song(
                song = SongEntity(id = "scan", title = songId, isLocal = true, localPath = path, inLibrary = addedAt),
                artists = listOf(ArtistEntity(id = "scanArtist", name = "Artist", isLocal = true)),
                album = AlbumEntity(id = "scanAlbum $songId", title = title, thumbnailUrl = path, songCount = 1, duration = 0, isLocal = true),
            ),
            null,
        )
        runBlocking { database.awaitTransaction { relinkEditedLocalSong(songId, scanned, keepAlbumId) } }
    }

    private fun rename(title: String, songIds: List<String> = listOf("a", "b")) {
        val mergeIntoId = database.localAlbumToMergeInto(database.allLocalAlbums(), "old", title)?.id
        val albumBySong = database.localAlbumBySong().mapValues { if (it.value.id == "old") it.value.copy(title = title) else it.value }
        songIds.forEach { relink(it, title) }

        fun albums() = runBlocking {
            listOf("a", "b", "o", "outside").associateWith { id ->
                database.song(id).first()?.album?.let { it.id to it.title }
            }
        }
        val before = albums()
        val returned = database.finishLocalAlbumRename("old", title, mergeIntoId) +
                database.regroupLocalAlbums(listOf(title), albumBySong)
        val changed = albums().filter { (id, album) -> album != before[id] }.keys
        assertEquals(emptySet<String>(), changed - returned.toSet())
    }

    private fun songIds(albumId: String) = runBlocking { database.albumSongs(albumId).first().map { it.id } }

    @Test
    fun newNameKeepsIdAndBookmark() {
        rename("New")

        val album = database.allLocalAlbums().single()
        assertEquals("old", album.id)
        assertEquals("New", album.title)
        assertEquals(earlier, album.bookmarkedAt)
        assertEquals(2, album.songCount)
        assertEquals(listOf("a", "b"), songIds("old"))
        val song = runBlocking { requireNotNull(database.song("a").first()) }
        assertEquals("old", song.song.albumId)
        assertEquals("New", song.song.albumName)
        assertEquals("old", song.album?.id)
    }

    @Test
    fun unbookmarkedAlbumAlsoKeepsId() {
        database.update(database.albumById("old")!!.copy(bookmarkedAt = null))
        rename("New")

        val album = database.allLocalAlbums().single()
        assertEquals("old", album.id)
        assertEquals("New", album.title)
        assertNull(album.bookmarkedAt)
    }

    @Test
    fun nameDifferingOnlyInCaseIsChanged() {
        rename("OLD")

        val album = database.allLocalAlbums().single()
        assertEquals("old", album.id)
        assertEquals("OLD", album.title)
        assertEquals("OLD", runBlocking { database.song("a").first() }?.song?.albumName)
    }

    @Test
    fun existingAlbumTakesSongsAndEarlierBookmark() {
        addOtherAlbum(bookmarkedAt = later)
        rename("other")

        val album = database.allLocalAlbums().single()
        assertEquals("other", album.id)
        assertEquals("Other", album.title)
        assertEquals(earlier, album.bookmarkedAt)
        assertEquals(3, album.songCount)
        assertEquals(listOf("a", "b", "o"), songIds("other"))
    }

    @Test
    fun existingAlbumKeepsItsOwnEarlierBookmark() {
        addOtherAlbum(bookmarkedAt = addedAt)
        rename("Other")
        assertEquals(addedAt, database.albumById("other")?.bookmarkedAt)
    }

    @Test
    fun songOutsideLibraryStaysInAlbumWithOldName() {
        addSong("outside", "old", inLibrary = null)
        rename("New")

        val renamed = requireNotNull(database.albumById("old"))
        assertEquals("New", renamed.title)
        assertEquals(earlier, renamed.bookmarkedAt)
        assertEquals(listOf("a", "b"), songIds("old"))
        val song = runBlocking { requireNotNull(database.song("outside").first()) }
        assertEquals("Old", song.album?.title)
        assertEquals(song.album?.id, song.song.albumId)
        assertNull(song.album?.bookmarkedAt)
        assertEquals(2, database.allLocalAlbums().size)
    }

    @Test
    fun songOutsideLibraryIsNotMovedToExistingAlbum() {
        addSong("outside", "old", inLibrary = null)
        addOtherAlbum(bookmarkedAt = later)
        rename("Other")

        val other = requireNotNull(database.albumById("other"))
        assertEquals(earlier, other.bookmarkedAt)
        assertEquals(3, other.songCount)
        val song = runBlocking { requireNotNull(database.song("outside").first()) }
        assertEquals("Old", song.album?.title)
        assertEquals(song.album?.id, song.song.albumId)
        assertNull(song.album?.bookmarkedAt)
    }

    @Test
    fun songOutsideLibraryStaysWhenOnlyCaseChanges() {
        addSong("outside", "old", inLibrary = null)
        rename("OLD")

        assertEquals("old", database.allLocalAlbums().single().id)
        assertEquals("old", runBlocking { database.song("outside").first() }?.album?.id)
    }

    @Test
    fun partialFailureLeavesFailedSongAndBookmarkInOldAlbum() {
        relink("a", "New")

        val old = requireNotNull(database.albumById("old"))
        assertEquals("Old", old.title)
        assertEquals(earlier, old.bookmarkedAt)
        assertEquals(listOf("b"), songIds("old"))
        val new = database.allLocalAlbums().single { it.title == "New" }
        assertNull(new.bookmarkedAt)
        assertEquals(listOf("a"), songIds(new.id))
    }

    @Test
    fun renamingAlbumWithFailedSongAgainMovesItAndBookmark() {
        relink("a", "New")
        rename("New", songIds = listOf("b"))

        val album = database.allLocalAlbums().single()
        assertEquals("New", album.title)
        assertEquals(earlier, album.bookmarkedAt)
        assertEquals(listOf("a", "b"), songIds(album.id))
    }
}
