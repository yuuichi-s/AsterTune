/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.tagedit

import com.kyant.taglib.Picture
import io.github.yuuichi_s.astertune.db.entities.SongEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SongTagEditorTest {
    private val original = mapOf(
        "TITLE" to listOf("Title"),
        "ARTIST" to listOf("Yamada feat. Sato"),
        "ARTISTS" to listOf("Yamada", "Sato"),
        "GENRE" to listOf("R&B; Pop"),
        "DATE" to listOf("2024-03"),
        "TRACKNUMBER" to listOf("3/12"),
        "TRACKTOTAL" to listOf("12"),
        "LYRICS" to listOf("Words"),
    )

    private fun fields(properties: Map<String, List<String>>) = SongTagEditor.fields(File("/music/03 Song.flac"), properties)

    private fun save(
        properties: Map<String, List<String>> = original,
        edit: (SongTagFields) -> SongTagFields,
    ): Map<String, List<String>> {
        val initial = fields(properties)
        return SongTagEditor.properties(properties, initial, edit(initial))
    }

    @Test
    fun fieldsShowTheTagsOfTheFile() {
        val fields = fields(original)
        assertEquals("Yamada feat. Sato", fields.artist)
        assertEquals(listOf("R&B", "Pop"), fields.genres)
        assertEquals("3", fields.trackNumber)
        assertEquals("2024-03", fields.date)
    }

    @Test
    fun missingTitleShowsTheFileName() {
        assertEquals("03 Song", fields(emptyMap()).title)
        assertEquals("03 Song", fields(mapOf("TITLE" to listOf(" "))).title)
        assertNull(save(emptyMap()) { it.copy(artist = "New") }["TITLE"])
    }

    @Test
    fun multipleArtistsAreJoined() {
        assertEquals("Yamada; Sato", fields(mapOf("ARTIST" to listOf("Yamada", "Sato"))).artist)
        assertEquals("Yamada; Sato", fields(mapOf("ARTISTS" to listOf("Yamada", "Sato"))).artist)
    }

    @Test
    fun unchangedFieldsKeepTheirOriginalTags() {
        assertEquals(original, save { it })
        assertEquals(original + ("TITLE" to listOf("New")), save { it.copy(title = "New") })
    }

    @Test
    fun changedArtistReplacesBothArtistTags() {
        assertEquals(
            original - "ARTISTS" + ("ARTIST" to listOf("Yamada feat. Suzuki")),
            save { it.copy(artist = "Yamada feat. Suzuki") }
        )
    }

    @Test
    fun changedGenresAreWrittenAsOneValue() {
        assertEquals(listOf("Rock; Pop"), save { it.copy(genres = listOf("Rock", "Pop")) }["GENRE"])
    }

    @Test
    fun changedNumberKeepsTheTotal() {
        val saved = save { it.copy(trackNumber = "5") }
        assertEquals(listOf("5/12"), saved["TRACKNUMBER"])
        assertEquals(listOf("12"), saved["TRACKTOTAL"])
        assertEquals(listOf("5"), save(mapOf("TRACKNUMBER" to listOf("3"))) { it.copy(trackNumber = "5") }["TRACKNUMBER"])
    }

    @Test
    fun emptiedFieldsAreRemovedAndOtherTagsStay() {
        assertEquals(
            original - setOf("GENRE", "DATE", "TRACKNUMBER"),
            save { it.copy(genres = emptyList(), date = "", trackNumber = "") }
        )
    }

    @Test
    fun changedTagReplacesItsLowercaseName() {
        assertEquals(mapOf("ALBUM" to listOf("New")), save(mapOf("album" to listOf("Old"))) { it.copy(album = "New") })
    }

    @Test
    fun invalidInputIsReported() {
        val initial = SongTagFields(title = "Title", artist = "Artist")
        fun date(value: String) = SongTagEditor.errors(initial, initial.copy(date = value)).date
        fun track(value: String) = SongTagEditor.errors(initial, initial.copy(trackNumber = value)).trackNumber
        fun disc(value: String) = SongTagEditor.errors(initial, initial.copy(discNumber = value)).discNumber

        assertTrue(SongTagEditor.errors(initial, initial).isEmpty)
        assertEquals(SongTagError.REQUIRED, SongTagEditor.errors(initial, initial.copy(title = " ")).title)
        assertEquals(SongTagError.REQUIRED, SongTagEditor.errors(initial, initial.copy(artist = "")).artist)

        listOf("", "2024", "2024-03-15").forEach { assertNull(it, date(it)) }
        assertEquals(SongTagError.DATE_NOT_FOUND, date("2024-02-30"))
        listOf("2024-03", "24", "2024/03/15").forEach { assertEquals(it, SongTagError.DATE_FORMAT, date(it)) }

        listOf("", "1", "12").forEach { assertNull(it, track(it)) }
        listOf("3a", "0", "-1", "99999999999").forEach { assertEquals(it, SongTagError.NUMBER, track(it)) }
        assertEquals(SongTagError.NUMBER, disc("0"))
    }

    @Test
    fun unchangedDatesAndNumbersAreNotChecked() {
        val initial = SongTagFields(title = "Title", artist = "Artist", date = "2024-03", trackNumber = "A1", discNumber = "0")
        assertTrue(SongTagEditor.errors(initial, initial.copy(title = "New")).isEmpty)
    }

    @Test
    fun newCoverIsShownAndOtherPicturesStay() {
        val front = Picture(byteArrayOf(1), "", "Front Cover", "image/png")
        val back = Picture(byteArrayOf(2), "", "Back Cover", "image/png")
        val image = EmbeddableImage(byteArrayOf(3), "image/jpeg")
        val new = Picture(byteArrayOf(3), "", "Front Cover", "image/jpeg")

        val expected = mapOf(
            "flac" to listOf(back, new),
            "mp3" to listOf(new, back),
            "ogg" to listOf(new, back),
            "opus" to listOf(new, back),
            "m4a" to listOf(new, back),
        )
        expected.forEach { (extension, pictures) ->
            val file = File("/music/a.$extension")
            assertEquals(extension, pictures, SongTagEditor.picturesWithCover(file, listOf(front, back), image))
            assertEquals(extension, new, SongTagEditor.shownPicture(file, pictures))
            assertEquals(extension, listOf(new), SongTagEditor.picturesWithCover(file, emptyList(), image))
        }
        // M4A and MKA do not record picture types, so their first picture is replaced.
        val untyped = listOf(front.copy(pictureType = ""), back.copy(pictureType = ""))
        listOf("m4a", "mka").forEach {
            assertEquals(it, listOf(new, untyped[1]), SongTagEditor.picturesWithCover(File("/music/a.$it"), untyped, image))
        }
    }

    @Test
    fun picturesOfM4aCannotBeRemoved() {
        assertFalse(SongTagEditor.canRemovePictures(File("/music/a.M4A")))
        listOf("flac", "mp3", "ogg", "opus").forEach { assertTrue(it, SongTagEditor.canRemovePictures(File("/music/a.$it"))) }
    }

    @Test
    fun onlyLocalSongsInSupportedFormatsAreEditable() {
        fun editable(path: String?, isLocal: Boolean = true) =
            SongTagEditor.isEditable(SongEntity(id = "id", title = "Title", isLocal = isLocal, localPath = path))

        listOf("flac", "mp3", "m4a", "ogg", "opus", "mka", "wav", "aac", "FLAC").forEach { assertTrue(it, editable("/music/a.$it")) }
        assertFalse(editable("/music/a.amr"))
        assertFalse(editable("/downloads/a.m4a", isLocal = false))
        assertFalse(editable(null))
    }
}
