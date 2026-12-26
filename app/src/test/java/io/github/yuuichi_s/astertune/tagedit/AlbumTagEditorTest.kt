/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.tagedit

import io.github.yuuichi_s.astertune.db.entities.AlbumEntity
import io.github.yuuichi_s.astertune.db.entities.Song
import io.github.yuuichi_s.astertune.db.entities.SongEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AlbumTagEditorTest {
    private fun song(id: String, disc: Int? = null, track: Int? = null, path: String = "/music/$id.flac") = Song(
        song = SongEntity(id = id, title = id, isLocal = true, localPath = path, discNumber = disc, trackNumber = track),
        artists = emptyList(),
    )

    private fun tags(id: String, vararg tags: Pair<String, String>) =
        SongFileTags(song(id), File("/music/$id.flac"), tags.associate { (name, value) -> name to listOf(value) })

    private fun save(songs: List<SongFileTags>, edit: (MultiSongTagFields) -> MultiSongTagFields): List<Map<String, List<String>>> {
        val initial = MultiSongTagEditor.fields(songs)
        return songs.map { AlbumTagEditor.properties(it, initial, edit(initial), null) }
    }

    private fun renumber(position: TrackPosition, vararg tags: Pair<String, String>): Map<String, List<String>> {
        val song = tags("a", *tags)
        val initial = MultiSongTagEditor.fields(listOf(song))
        return AlbumTagEditor.properties(song, initial, initial, position)
    }

    private val songs = listOf(
        tags("a", "ALBUM" to "Album", "DATE" to "2023", "GENRE" to "Rock", "ARTIST" to "One", "LYRICS" to "Words"),
        tags("b", "ALBUM" to "Album", "DATE" to "2024-03", "GENRE" to "Pop", "ARTIST" to "Two"),
    )

    @Test
    fun differentValuesAreCombinedAndKeptUnlessEdited() {
        val fields = MultiSongTagEditor.fields(songs)
        assertEquals("Album", fields.album)
        assertNull(fields.date)
        assertNull(fields.genres)

        val saved = save(songs) { it.copy(album = "New") }
        assertEquals(songs.map { it.properties + ("ALBUM" to listOf("New")) }, saved)
    }

    @Test
    fun editedValuesAreWrittenToEverySong() {
        val saved = save(songs) { it.copy(date = "2025", genres = listOf("Jazz", "Pop"), albumArtist = "Band") }
        assertEquals(listOf(listOf("2025"), listOf("2025")), saved.map { it["DATE"] })
        assertEquals(listOf(listOf("Jazz; Pop"), listOf("Jazz; Pop")), saved.map { it["GENRE"] })
        assertEquals(listOf(listOf("Band"), listOf("Band")), saved.map { it["ALBUMARTIST"] })
        assertEquals(listOf(listOf("One"), listOf("Two")), saved.map { it["ARTIST"] })
        assertEquals(listOf("Words"), saved[0]["LYRICS"])
    }

    @Test
    fun commonArtistIsChangedInEverySong() {
        val songs = listOf(
            tags("a", "ARTIST" to "One", "ARTISTS" to "One", "GENRE" to "Rock"),
            tags("b", "ARTISTS" to "One"),
        )
        assertEquals("One", MultiSongTagEditor.fields(songs).artist)

        val saved = save(songs) { it.copy(artist = "New") }
        assertEquals(
            listOf(mapOf("ARTIST" to listOf("New"), "GENRE" to listOf("Rock")), mapOf("ARTIST" to listOf("New"))),
            saved
        )
    }

    @Test
    fun differentArtistsAreKeptWhenOtherFieldsAreEdited() {
        val songs = listOf(
            tags("a", "ALBUM" to "Album", "ARTIST" to "One"),
            tags("b", "ALBUM" to "Album", "ARTIST" to "One feat. Two"),
            tags("c", "ALBUM" to "Album", "ARTIST" to "one"),
        )
        val initial = MultiSongTagEditor.fields(songs)
        assertNull(initial.artist)
        assertNull(MultiSongTagEditor.fields(listOf(songs[0], songs[2])).artist)
        assertNull(MultiSongTagEditor.fields(listOf(songs[0], tags("d"))).artist)

        assertTrue(AlbumTagEditor.errors(initial, initial.copy(genres = listOf("Jazz"))).isEmpty)
        val saved = save(songs) { it.copy(genres = listOf("Jazz")) }
        assertEquals(songs.map { it.properties + ("GENRE" to listOf("Jazz")) }, saved)
    }

    @Test
    fun artistCannotBeClearedButCanRemainMissing() {
        val initial = MultiSongTagEditor.fields(listOf(tags("a", "ARTIST" to "One"), tags("b", "ARTIST" to "One")))
        assertEquals(SongTagError.REQUIRED, AlbumTagEditor.errors(initial, initial.copy(artist = "")).artist)

        val songs = listOf(tags("a", "ALBUM" to "Album"), tags("b", "ALBUM" to "Album"))
        val missing = MultiSongTagEditor.fields(songs)
        assertEquals("", missing.artist)
        assertTrue(AlbumTagEditor.errors(missing, missing.copy(date = "2025")).isEmpty)
        assertEquals(songs.map { it.properties + ("DATE" to listOf("2025")) }, save(songs) { it.copy(date = "2025") })
    }

    @Test
    fun clearedValuesAreRemovedFromEverySong() {
        val saved = save(songs) { it.copy(date = "", genres = emptyList()) }
        assertTrue(saved.none { "DATE" in it || "GENRE" in it })
    }

    @Test
    fun tracksAreNumberedInAlbumScreenOrder() {
        val songs = listOf(
            song("d2 second", disc = 2, track = 5),
            song("d1 without number"),
            song("d2 first", disc = 2, track = 1),
            song("d1 fourth", track = 4),
            song("d1 second", disc = 1, track = 2),
        )
        assertEquals(
            mapOf(
                "d1 second" to TrackPosition(1, 1, 3),
                "d1 fourth" to TrackPosition(1, 2, 3),
                "d1 without number" to TrackPosition(1, 3, 3),
                "d2 first" to TrackPosition(2, 1, 2),
                "d2 second" to TrackPosition(2, 2, 2),
            ),
            AlbumTagEditor.trackPositions(songs, perDisc = true)
        )
        assertEquals(
            mapOf(
                "d1 second" to TrackPosition(1, 1, 5),
                "d1 fourth" to TrackPosition(1, 2, 5),
                "d1 without number" to TrackPosition(1, 3, 5),
                "d2 first" to TrackPosition(2, 4, 5),
                "d2 second" to TrackPosition(2, 5, 5),
            ),
            AlbumTagEditor.trackPositions(songs, perDisc = false)
        )
    }

    @Test
    fun totalsAreUpdatedOnlyWhereTheyExist() {
        val position = TrackPosition(1, 2, 10)
        assertEquals(mapOf("TRACKNUMBER" to listOf("2/10")), renumber(position, "TRACKNUMBER" to "3/12"))
        assertEquals(mapOf("TRACKNUMBER" to listOf("2/10")), renumber(position, "TRACKNUMBER" to "2/12"))
        assertEquals(
            mapOf("TRACKNUMBER" to listOf("2"), "TRACKTOTAL" to listOf("10")),
            renumber(position, "TRACKNUMBER" to "3", "TRACKTOTAL" to "12")
        )
        assertEquals(mapOf("TRACKNUMBER" to listOf("2")), renumber(position, "TRACKNUMBER" to "3"))
        assertEquals(mapOf("TRACKNUMBER" to listOf("2")), renumber(position))
    }

    @Test
    fun replacedTotalIsReportedOnlyWhenItChanges() {
        fun replaced(vararg tags: Pair<String, String>) =
            AlbumTagEditor.replacedTotal(tags("a", *tags).properties, TrackPosition(1, 2, 10))

        assertEquals("12", replaced("TRACKNUMBER" to "2/12"))
        assertEquals("12", replaced("TRACKNUMBER" to "2", "TRACKTOTAL" to "12"))
        assertEquals("12", replaced("TRACKNUMBER" to "2/10", "TRACKTOTAL" to "12"))
        assertNull(replaced("TRACKNUMBER" to "3/10", "TRACKTOTAL" to "10"))
        assertNull(replaced("TRACKNUMBER" to "3"))
        assertNull(replaced())
    }

    @Test
    fun tracksAreNotRenumberedWithoutPosition() {
        val song = tags("a", "TRACKNUMBER" to "3/12", "TRACKTOTAL" to "12")
        assertEquals(listOf(song.properties), save(listOf(song)) { it })
    }

    @Test
    fun albumNameIsRequiredAndEditedDateIsChecked() {
        val initial = MultiSongTagEditor.fields(songs)
        assertTrue(AlbumTagEditor.errors(initial, initial).isEmpty)
        assertEquals(SongTagError.REQUIRED, AlbumTagEditor.errors(initial, initial.copy(album = " ")).album)
        assertEquals(SongTagError.DATE_FORMAT, AlbumTagEditor.errors(initial, initial.copy(date = "2024-03")).date)

        val unusualDate = MultiSongTagEditor.fields(listOf(songs[1]))
        assertTrue(AlbumTagEditor.errors(unusualDate, unusualDate).isEmpty)
    }

    @Test
    fun onlyLocalAlbumsWithSupportedSongsAreEditable() {
        val local = AlbumEntity(id = "a", title = "a", songCount = 1, duration = 0, isLocal = true)
        assertTrue(AlbumTagEditor.isEditable(local, listOf(song("a"), song("b"))))
        assertFalse(AlbumTagEditor.isEditable(local, listOf(song("a"), song("b", path = "/music/b.wav"))))
        assertFalse(AlbumTagEditor.isEditable(local, emptyList()))
        assertFalse(AlbumTagEditor.isEditable(local.copy(isLocal = false), listOf(song("a"))))
    }
}
