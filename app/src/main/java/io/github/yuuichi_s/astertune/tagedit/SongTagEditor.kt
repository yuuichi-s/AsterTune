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
import java.io.File
import java.time.LocalDate

data class SongTagFields(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumArtist: String = "",
    val composer: String = "",
    val genres: List<String> = emptyList(),
    val date: String = "",
    val trackNumber: String = "",
    val discNumber: String = "",
    val comment: String = "",
)

enum class SongTagError { REQUIRED, DATE_FORMAT, DATE_NOT_FOUND, NUMBER }

data class SongTagErrors(
    val title: SongTagError? = null,
    val artist: SongTagError? = null,
    val date: SongTagError? = null,
    val trackNumber: SongTagError? = null,
    val discNumber: SongTagError? = null,
) {
    val isEmpty get() = this == SongTagErrors()
}

/** Maps file tags to editor fields, validates edits, and prepares tags and artwork for saving. */
object SongTagEditor {
    private val EDITABLE_EXTENSIONS = setOf("flac", "mp3", "m4a", "ogg", "opus")
    private const val SEPARATOR = "; "
    private const val FRONT_COVER = "Front Cover"
    private val YEAR = Regex("[0-9]{4}")
    private val FULL_DATE = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
    private val NUMBER = Regex("[0-9]+")

    // Downloaded YouTube songs also have a file path, so check isLocal.
    fun isEditable(isLocal: Boolean, path: String?): Boolean =
        isLocal && path != null && extension(File(path)) in EDITABLE_EXTENSIONS

    fun isEditable(song: SongEntity): Boolean = isEditable(song.isLocal, song.localPath)

    fun fields(file: File, properties: Map<String, List<String>>) = SongTagFields(
        title = properties.tag("TITLE").lastOrNull()?.trim().orEmpty().ifEmpty { file.nameWithoutExtension },
        artist = properties.joined("ARTIST").ifEmpty { properties.joined("ARTISTS") },
        album = properties.tag("ALBUM").lastOrNull().orEmpty(),
        albumArtist = properties.joined("ALBUMARTIST"),
        composer = properties.joined("COMPOSER"),
        genres = properties.tag("GENRE").flatMap(::splitGenres),
        date = properties.tag("DATE").firstOrNull().orEmpty(),
        trackNumber = shownNumber(properties.tag("TRACKNUMBER")),
        discNumber = shownNumber(properties.tag("DISCNUMBER")),
        comment = properties.tag("COMMENT").joinToString("\n"),
    )

    fun splitGenres(text: String): List<String> = text.split(';').map { it.trim() }.filter { it.isNotEmpty() }

    /** Always checks the title and artist, but checks dates and numbers only when edited. */
    fun errors(initial: SongTagFields, edited: SongTagFields) = SongTagErrors(
        title = SongTagError.REQUIRED.takeIf { edited.title.isBlank() },
        artist = SongTagError.REQUIRED.takeIf { edited.artist.isBlank() },
        date = if (edited.date == initial.date) null else dateError(edited.date.trim()),
        trackNumber = if (edited.trackNumber == initial.trackNumber) null else numberError(edited.trackNumber.trim()),
        discNumber = if (edited.discNumber == initial.discNumber) null else numberError(edited.discNumber.trim()),
    )

    /** Returns the original tags with changes from the editor applied. */
    fun properties(
        original: Map<String, List<String>>,
        initial: SongTagFields,
        edited: SongTagFields,
    ): Map<String, List<String>> {
        val result = LinkedHashMap(original)

        fun put(name: String, value: String) {
            result.keys.filter { it.equals(name, ignoreCase = true) }.forEach(result::remove)
            if (value.isNotBlank()) result[name] = listOf(value)
        }

        fun putIfChanged(name: String, value: (SongTagFields) -> String) {
            if (value(edited) != value(initial)) put(name, value(edited).trim())
        }

        fun putNumberIfChanged(name: String, value: (SongTagFields) -> String) {
            if (value(edited) == value(initial)) return
            val total = numberTotal(original.tag(name))
            val number = value(edited).trim()
            put(name, if (number.isEmpty() || total.isEmpty()) number else "$number/$total")
        }

        putIfChanged("TITLE") { it.title }
        putIfChanged("ARTIST") { it.artist }
        // The app reads both tags, so names removed from ARTIST must not remain in ARTISTS.
        if (edited.artist != initial.artist) put("ARTISTS", "")
        putIfChanged("ALBUM") { it.album }
        putIfChanged("ALBUMARTIST") { it.albumArtist }
        putIfChanged("COMPOSER") { it.composer }
        putIfChanged("GENRE") { it.genres.joinToString(SEPARATOR) }
        putIfChanged("DATE") { it.date }
        putNumberIfChanged("TRACKNUMBER") { it.trackNumber }
        putNumberIfChanged("DISCNUMBER") { it.discNumber }
        putIfChanged("COMMENT") { it.comment }
        return result
    }

    /** Returns the embedded picture to display in the song editor. */
    fun shownPicture(file: File, pictures: List<Picture>): Picture? = when (extension(file)) {
        "flac" -> pictures.lastOrNull()
        "ogg", "opus" -> pictures.firstOrNull { it.pictureType == FRONT_COVER } ?: pictures.firstOrNull()
        else -> pictures.firstOrNull()
    }

    /**
     * Returns the embedded pictures with [image] as the new cover.
     *
     * Replaces the first picture in M4A files and all front covers in other
     * formats. Preserves the remaining pictures.
     */
    fun picturesWithCover(file: File, pictures: List<Picture>, image: EmbeddableImage): List<Picture> {
        val cover = Picture(image.data, "", FRONT_COVER, image.mimeType)
        val others = pictures.filter { it.pictureType != FRONT_COVER }
        return when (extension(file)) {
            "flac" -> others + cover
            "m4a" -> listOf(cover) + pictures.drop(1)
            else -> listOf(cover) + others
        }
    }

    /** Removing all pictures from an M4A file can make it unreadable on Android. */
    fun canRemovePictures(file: File): Boolean = extension(file) != "m4a"

    private fun extension(file: File) = file.extension.lowercase()

    internal fun Map<String, List<String>>.tag(name: String): List<String> =
        filterKeys { it.equals(name, ignoreCase = true) }.values.flatten()

    private fun Map<String, List<String>>.joined(name: String): String =
        tag(name).filter { it.isNotBlank() }.joinToString(SEPARATOR)

    /** Uses the last valid number, as the scanner does, or the last entry if none is valid. */
    internal fun numberSource(values: List<String>): String? =
        values.lastOrNull { TagValues.number(it) != null } ?: values.lastOrNull()

    internal fun numberTotal(values: List<String>): String =
        numberSource(values)?.substringAfter('/', "")?.trim().orEmpty()

    private fun shownNumber(values: List<String>): String {
        val source = numberSource(values) ?: return ""
        return TagValues.number(source)?.toString() ?: source.substringBefore('/').trim()
    }

    internal fun dateError(value: String): SongTagError? = when {
        value.isEmpty() || YEAR.matches(value) -> null
        !FULL_DATE.matches(value) -> SongTagError.DATE_FORMAT
        runCatching { LocalDate.parse(value) }.isFailure -> SongTagError.DATE_NOT_FOUND
        else -> null
    }

    internal fun numberError(value: String): SongTagError? {
        if (value.isEmpty()) return null
        val number = if (NUMBER.matches(value)) value.toIntOrNull() else null
        return if (number != null && number >= 1) null else SongTagError.NUMBER
    }
}
