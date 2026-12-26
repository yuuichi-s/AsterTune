/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.tagedit

import io.github.yuuichi_s.astertune.db.entities.Song
import io.github.yuuichi_s.astertune.db.entities.SongEntity
import io.github.yuuichi_s.astertune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MultiSongTagEditorTest {
    private fun tags(id: String, vararg tags: Pair<String, String>) = SongFileTags(
        song = Song(
            song = SongEntity(id = id, title = id, isLocal = true, localPath = "/music/$id.flac"),
            artists = emptyList(),
        ),
        file = File("/music/$id.flac"),
        properties = tags.associate { (name, value) -> name to listOf(value) },
    )

    private fun save(edit: (MultiSongTagFields) -> MultiSongTagFields): List<Map<String, List<String>>> {
        val initial = MultiSongTagEditor.fields(songs)
        return songs.map { MultiSongTagEditor.properties(it, initial, edit(initial)) }
    }

    private val songs = listOf(
        tags(
            "a", "TITLE" to "First", "ARTIST" to "One", "ALBUM" to "Red", "COMPOSER" to "Sato",
            "TRACKNUMBER" to "1/10", "DISCNUMBER" to "1/3", "COMMENT" to "Note",
        ),
        tags(
            "b", "TITLE" to "Second", "ARTIST" to "Two", "ALBUM" to "Blue", "COMPOSER" to "Suzuki",
            "TRACKNUMBER" to "5", "DISCNUMBER" to "2",
        ),
    )

    @Test
    fun differentValuesAreKeptUnlessEdited() {
        val fields = MultiSongTagEditor.fields(songs)
        assertNull(fields.album)
        assertNull(fields.composer)
        assertNull(fields.discNumber)

        assertEquals(songs.map { it.properties + ("GENRE" to listOf("Jazz")) }, save { it.copy(genres = listOf("Jazz")) })
    }

    @Test
    fun differentValuesAreReplacedInEverySong() {
        val saved = save { it.copy(artist = "New", album = "Best", composer = "Mori") }
        assertEquals(
            songs.map {
                it.properties + mapOf("ARTIST" to listOf("New"), "ALBUM" to listOf("Best"), "COMPOSER" to listOf("Mori"))
            },
            saved
        )
    }

    @Test
    fun discTotalIsKeptWhenDiscNumberIsEdited() {
        assertEquals(listOf(listOf("4/3"), listOf("4")), save { it.copy(discNumber = "4") }.map { it["DISCNUMBER"] })
    }

    @Test
    fun albumCanBeClearedAndEditedDiscNumberIsChecked() {
        val initial = MultiSongTagEditor.fields(songs)
        assertTrue(MultiSongTagEditor.errors(initial, initial.copy(album = "")).isEmpty)
        assertTrue(save { it.copy(album = "") }.none { "ALBUM" in it })

        assertTrue(MultiSongTagEditor.errors(initial, initial.copy(discNumber = "")).isEmpty)
        assertEquals(SongTagError.NUMBER, MultiSongTagEditor.errors(initial, initial.copy(discNumber = "0")).discNumber)
    }

    @Test
    fun onlySelectionsOfSupportedLocalSongsAreEditable() {
        fun song(path: String?, isLocal: Boolean = true) = MediaMetadata(
            id = path.orEmpty(), title = "", artists = emptyList(), duration = 0, genre = null,
            isLocal = isLocal, localPath = path,
        )

        val flac = song("/music/a.flac")
        assertTrue(MultiSongTagEditor.isEditable(listOf(flac, song("/music/b.MP3"))))
        assertFalse(MultiSongTagEditor.isEditable(listOf(flac, song("/music/b.wav"))))
        assertFalse(MultiSongTagEditor.isEditable(listOf(flac, song("/downloads/b.m4a", isLocal = false))))
        assertFalse(MultiSongTagEditor.isEditable(emptyList()))
    }
}
