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
import io.github.yuuichi_s.astertune.db.entities.FormatEntity
import io.github.yuuichi_s.astertune.db.entities.GenreEntity
import io.github.yuuichi_s.astertune.db.entities.PlayCountEntity
import io.github.yuuichi_s.astertune.db.entities.PlaylistEntity
import io.github.yuuichi_s.astertune.db.entities.PlaylistSongMap
import io.github.yuuichi_s.astertune.db.entities.Song
import io.github.yuuichi_s.astertune.db.entities.SongAlbumMap
import io.github.yuuichi_s.astertune.db.entities.SongArtistMap
import io.github.yuuichi_s.astertune.db.entities.SongEntity
import io.github.yuuichi_s.astertune.db.entities.SongGenreMap
import io.github.yuuichi_s.astertune.models.SongTempData
import io.github.yuuichi_s.astertune.tagedit.EditedSongs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class RelinkEditedLocalSongTest {
    private lateinit var database: MusicDatabase

    private val path = "/storage/emulated/0/Music/s.flac"
    private val otherPath = "/storage/emulated/0/Music/o.flac"
    private val addedAt = LocalDateTime.of(2025, 1, 2, 3, 4)
    private val likedAt = LocalDateTime.of(2025, 5, 6, 7, 8)

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
        database.insert(ArtistEntity(id = "artistOld", name = "Old Artist", isLocal = true))
        database.insert(AlbumEntity(id = "albumOld", title = "Old Album", thumbnailUrl = path, songCount = 1, duration = 100, isLocal = true))
        database.insert(AlbumEntity(id = "albumABC", title = "ABC", thumbnailUrl = otherPath, songCount = 1, duration = 200, isLocal = true))
        database.insert(AlbumEntity(id = "albumE", title = "École", thumbnailUrl = null, songCount = 0, duration = 0, isLocal = true, bookmarkedAt = addedAt))

        database.insert(
            SongEntity(
                id = "s", title = "Old Title", duration = 100, thumbnailUrl = path, inLibrary = addedAt,
                isLocal = true, localPath = path, liked = true, likedDate = likedAt,
                albumId = "albumOld", albumName = "Old Album",
            )
        )
        database.insert(SongArtistMap("s", "artistOld", 0))
        database.insert(SongAlbumMap("s", "albumOld", 0))
        database.upsert(FormatEntity(id = "s", itag = -1, mimeType = "audio/flac", codecs = "flac", bitrate = 1, sampleRate = 44100, contentLength = 100, loudnessDb = -7.5))

        database.insert(
            SongEntity(
                id = "o", title = "Other", duration = 200, thumbnailUrl = otherPath, inLibrary = addedAt,
                isLocal = true, localPath = otherPath, albumId = "albumABC", albumName = "ABC",
            )
        )
        database.insert(SongArtistMap("o", "artistOld", 0))
        database.insert(SongAlbumMap("o", "albumABC", 0))

        database.insert(PlaylistEntity(id = "playlist", name = "Playlist"))
        database.insert(PlaylistSongMap(playlistId = "playlist", songId = "s", position = 0))
        database.insert(PlayCountEntity("s", 2025, 6, 12))
    }

    @After
    fun tearDown() {
        database.close()
    }

    /** Uses new IDs to simulate a fresh scan. */
    private fun scanned(
        title: String,
        album: String?,
        artists: List<String>,
        genres: List<String> = emptyList(),
    ) = SongTempData(
        Song(
            song = SongEntity(
                id = "scan", title = title, duration = 100, thumbnailUrl = path, inLibrary = LocalDateTime.now(),
                isLocal = true, localPath = path, albumId = album?.let { "scanAlbum" }, albumName = album,
            ),
            artists = artists.mapIndexed { i, name -> ArtistEntity(id = "scanArtist$i", name = name, isLocal = true) },
            album = album?.let { AlbumEntity(id = "scanAlbum", title = it, thumbnailUrl = path, songCount = 1, duration = 100, isLocal = true) },
            genre = genres.mapIndexed { i, name -> GenreEntity(id = "scanGenre$i", title = name, isLocal = true) },
        ),
        FormatEntity(id = "scan", itag = -1, mimeType = "audio/flac", codecs = "flac", bitrate = 2, sampleRate = 48000, contentLength = 100),
    )

    private fun relink(data: SongTempData, editedSongs: EditedSongs = EditedSongs(setOf("s"))) =
        runBlocking { database.awaitTransaction { relinkEditedLocalSong("s", data, editedSongs = editedSongs) } }

    private fun song() = runBlocking { requireNotNull(database.song("s").first()) }

    private fun linkedIds(sql: String): List<String> =
        database.openHelper.readableDatabase.query(sql).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }

    @Test
    fun keepsIdUserDataPlaylistsAndPlayCounts() {
        assertTrue(relink(scanned("New Title", "Old Album", listOf("Old Artist"))))

        val song = song()
        assertEquals("New Title", song.song.title)
        assertEquals(addedAt, song.song.inLibrary)
        assertTrue(song.song.liked)
        assertEquals(likedAt, song.song.likedDate)
        assertEquals(listOf("playlist"), database.songMapsToPlaylist("s").map { it.playlistId })
        assertEquals(12, database.getLifetimePlayCount("s"))
        val format = runBlocking { requireNotNull(database.format("s").first()) }
        assertEquals(48000, format.sampleRate)
        assertEquals(-7.5, requireNotNull(format.loudnessDb), 0.0)
    }

    @Test
    fun joinsExistingAlbumWhoseNameDiffersOnlyInCase() {
        relink(scanned("Old Title", "abc", listOf("Old Artist")))

        val song = song()
        assertEquals("albumABC", song.song.albumId)
        assertEquals("ABC", song.song.albumName)
        assertEquals("albumABC", song.album?.id)
        assertEquals(1, database.allLocalAlbums().count { it.title.equals("abc", ignoreCase = true) })
    }

    @Test
    fun joinsExistingAlbumWhoseNameDiffersOnlyInCaseOfAccentedLetter() {
        relink(scanned("Old Title", "école", listOf("Old Artist")))

        assertEquals("albumE", song().song.albumId)
        assertEquals("École", song().song.albumName)
    }

    @Test
    fun createsArtistAlbumAndGenreThatDoNotExist() {
        relink(scanned("Old Title", "Brand New", listOf("New Artist", "old artist"), listOf("Jazz")))

        val song = song()
        val artistIds = linkedIds("SELECT artistId FROM song_artist_map WHERE songId = 's' ORDER BY position")
        assertEquals(listOf("New Artist", "Old Artist"), artistIds.map { database.artistById(it)?.name })
        assertEquals("artistOld", artistIds[1])
        assertEquals("Brand New", song.album?.title)
        assertEquals(song.album?.id, song.song.albumId)
        assertEquals(listOf("Jazz"), song.genre?.map { it.title })
    }

    @Test
    fun songOutsideLibraryStaysOutside() {
        database.inLibrary("s", null)
        relink(scanned("New Title", "Old Album", listOf("Old Artist")))

        assertEquals("New Title", song().song.title)
        assertNull(song().song.inLibrary)
    }

    @Test
    fun caseChangeRenamesArtistAndGenreOnlyIfNoOtherSongHasThem() {
        relink(scanned("Old Title", null, listOf("Solo", "Old Artist"), listOf("Jazz", "Rock")))
        val before = song()
        database.insert(SongGenreMap("o", requireNotNull(before.genre).single { it.title == "Rock" }.id, 0))

        relink(scanned("Old Title", null, listOf("SOLO", "OLD ARTIST"), listOf("JAZZ", "ROCK")))

        val after = song()
        assertEquals(setOf("SOLO", "Old Artist"), after.artists.map { it.name }.toSet())
        assertEquals(before.artists.map { it.id }.toSet(), after.artists.map { it.id }.toSet())
        assertEquals(setOf("JAZZ", "Rock"), after.genre?.map { it.title }?.toSet())
        assertEquals(before.genre?.map { it.id }?.toSet(), after.genre?.map { it.id }?.toSet())
    }

    @Test
    fun caseChangeRenamesAlbumOnlyIfNoOtherSongIsInIt() {
        relink(scanned("Old Title", "OLD ALBUM", listOf("Old Artist")))
        assertEquals("albumOld", song().album?.id)
        assertEquals("OLD ALBUM", song().album?.title)
        assertEquals("OLD ALBUM", song().song.albumName)

        relink(scanned("Old Title", "ABC", listOf("Old Artist")))
        relink(scanned("Old Title", "abc", listOf("Old Artist")))
        assertEquals("ABC", song().album?.title)
        assertEquals("ABC", song().song.albumName)
    }

    @Test
    fun caseChangeRenamesArtistSharedOnlyByEditedSongs() {
        relink(scanned("Old Title", null, listOf("OLD ARTIST")), editedSongs = EditedSongs(setOf("s", "o")))

        assertEquals("OLD ARTIST", database.artistById("artistOld")?.name)
    }

    @Test
    fun deletesUnbookmarkedItemsLeftWithoutSongsAndKeepsBookmarkedOnes() {
        relink(scanned("Old Title", "école", listOf("New Artist")))
        assertNull(database.albumById("albumOld"))
        // The other song still has the old artist.
        assertNotNull(database.artistById("artistOld"))

        relink(scanned("Old Title", "ABC", listOf("New Artist")))
        assertNotNull(database.albumById("albumE"))
    }

    @Test
    fun recountsAlbumsTheSongLeavesAndJoins() {
        relink(scanned("Old Title", "ABC", listOf("Old Artist")))
        assertEquals(2, database.albumById("albumABC")?.songCount)
        assertEquals(300, database.albumById("albumABC")?.duration)

        relink(scanned("Old Title", "École", listOf("Old Artist")))
        assertEquals(1, database.albumById("albumABC")?.songCount)
        assertEquals(1, database.albumById("albumE")?.songCount)
    }

    @Test
    fun songWithoutAlbumTagLeavesItsAlbum() {
        relink(scanned("Old Title", null, listOf("Old Artist")))

        val song = song()
        assertNull(song.song.albumId)
        assertNull(song.album)
    }

    @Test
    fun unknownSongChangesNothing() {
        assertFalse(runBlocking { database.awaitTransaction { relinkEditedLocalSong("missing", scanned("X", "Y", listOf("Z"))) } })
        assertEquals("Old Title", song().song.title)
        assertNull(database.allLocalAlbums().firstOrNull { it.title == "Y" })
    }
}
