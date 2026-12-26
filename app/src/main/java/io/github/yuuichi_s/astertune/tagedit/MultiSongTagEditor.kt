/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.tagedit

import io.github.yuuichi_s.astertune.db.entities.Song
import io.github.yuuichi_s.astertune.models.MediaMetadata
import java.io.File

/** A null field indicates that its value differs across songs. */
data class MultiSongTagFields(
    val artist: String? = "",
    val album: String? = "",
    val albumArtist: String? = "",
    val composer: String? = "",
    val genres: List<String>? = emptyList(),
    val date: String? = "",
    val discNumber: String? = "",
)

data class MultiSongTagErrors(
    val artist: SongTagError? = null,
    val album: SongTagError? = null,
    val date: SongTagError? = null,
    val discNumber: SongTagError? = null,
) {
    val isEmpty get() = this == MultiSongTagErrors()
}

class SongFileTags(val song: Song, val file: File, val properties: Map<String, List<String>>) {
    val fields = SongTagEditor.fields(file, properties)
}

object MultiSongTagEditor {
    fun isEditable(selection: List<MediaMetadata>): Boolean =
        selection.isNotEmpty() && selection.all { SongTagEditor.isEditable(it.isLocal, it.localPath) }

    fun fields(songs: List<SongFileTags>) = MultiSongTagFields(
        artist = songs.common { it.artist },
        album = songs.common { it.album },
        albumArtist = songs.common { it.albumArtist },
        composer = songs.common { it.composer },
        genres = songs.common { it.genres },
        date = songs.common { it.date },
        discNumber = songs.common { it.discNumber },
    )

    /** Checks only edited fields. */
    fun errors(initial: MultiSongTagFields, edited: MultiSongTagFields) = MultiSongTagErrors(
        artist = SongTagError.REQUIRED.takeIf { edited.artist != initial.artist && edited.artist?.isBlank() == true },
        date = if (edited.date == null || edited.date == initial.date) null else SongTagEditor.dateError(edited.date.trim()),
        discNumber = if (edited.discNumber == null || edited.discNumber == initial.discNumber) {
            null
        } else {
            SongTagEditor.numberError(edited.discNumber.trim())
        },
    )

    /** Returns [song]'s tags with only the edited fields changed. */
    fun properties(
        song: SongFileTags,
        initial: MultiSongTagFields,
        edited: MultiSongTagFields,
    ): Map<String, List<String>> {
        fun <T> changed(own: T, value: (MultiSongTagFields) -> T?): T =
            value(edited)?.takeIf { it != value(initial) } ?: own

        val fields = song.fields
        return SongTagEditor.properties(
            original = song.properties,
            initial = fields,
            edited = fields.copy(
                artist = changed(fields.artist) { it.artist },
                album = changed(fields.album) { it.album },
                albumArtist = changed(fields.albumArtist) { it.albumArtist },
                composer = changed(fields.composer) { it.composer },
                genres = changed(fields.genres) { it.genres },
                date = changed(fields.date) { it.date },
                discNumber = changed(fields.discNumber) { it.discNumber },
            ),
        )
    }

    private fun <T> List<SongFileTags>.common(value: (SongTagFields) -> T): T? =
        map { value(it.fields) }.distinct().singleOrNull()
}
