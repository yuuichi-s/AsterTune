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
import io.github.yuuichi_s.astertune.tagedit.SongTagEditor.tag
import io.github.yuuichi_s.astertune.utils.sortLocalAlbumSongs
import java.io.File

/** A null field indicates that its value differs across songs. */
data class AlbumTagFields(
    val title: String? = "",
    val artist: String? = "",
    val albumArtist: String? = "",
    val date: String? = "",
    val genres: List<String>? = emptyList(),
)

data class AlbumTagErrors(
    val title: SongTagError? = null,
    val artist: SongTagError? = null,
    val date: SongTagError? = null,
) {
    val isEmpty get() = this == AlbumTagErrors()
}

class AlbumSongTags(val song: Song, val file: File, val properties: Map<String, List<String>>) {
    val fields = SongTagEditor.fields(file, properties)
}

data class TrackPosition(val disc: Int, val track: Int, val total: Int)

object AlbumTagEditor {
    private const val TRACK_NUMBER = "TRACKNUMBER"
    private const val TRACK_TOTAL = "TRACKTOTAL"

    fun isEditable(album: AlbumEntity, songs: List<Song>): Boolean =
        album.isLocal && songs.isNotEmpty() && songs.all { SongTagEditor.isEditable(it.song) }

    fun fields(songs: List<AlbumSongTags>) = AlbumTagFields(
        title = songs.common { it.album },
        artist = songs.common { it.artist },
        albumArtist = songs.common { it.albumArtist },
        date = songs.common { it.date },
        genres = songs.common { it.genres },
    )

    fun errors(initial: AlbumTagFields, edited: AlbumTagFields) = AlbumTagErrors(
        title = SongTagError.REQUIRED.takeIf { edited.title?.isBlank() == true },
        artist = SongTagError.REQUIRED.takeIf { edited.artist != initial.artist && edited.artist?.isBlank() == true },
        date = if (edited.date == null || edited.date == initial.date) null else SongTagEditor.dateError(edited.date.trim()),
    )

    /**
     * Assigns track numbers starting at 1 in album display order.
     *
     * @param perDisc If true, number tracks and calculate totals separately for each disc.
     *     Otherwise, use the entire album.
     */
    fun trackPositions(songs: List<Song>, perDisc: Boolean): Map<String, TrackPosition> {
        val sorted = sortLocalAlbumSongs(songs)
        val groups = if (perDisc) sorted.groupBy(::disc).values else listOf(sorted)
        return groups.flatMap { group ->
            group.mapIndexed { index, song -> song.id to TrackPosition(disc(song), index + 1, group.size) }
        }.toMap()
    }

    fun disc(song: Song): Int = song.song.discNumber?.takeIf { it > 0 } ?: 1

    /**
     * Applies album edits and an optional track number to [song]'s tags.
     *
     * Preserves each song's own values for fields that were not edited.
     */
    fun properties(
        song: AlbumSongTags,
        initial: AlbumTagFields,
        edited: AlbumTagFields,
        position: TrackPosition?,
    ): Map<String, List<String>> {
        fun <T> changed(own: T, value: (AlbumTagFields) -> T?): T =
            value(edited)?.takeIf { it != value(initial) } ?: own

        val fields = song.fields
        val properties = SongTagEditor.properties(
            original = song.properties,
            initial = fields,
            edited = fields.copy(
                artist = changed(fields.artist) { it.artist },
                album = changed(fields.album) { it.title },
                albumArtist = changed(fields.albumArtist) { it.albumArtist },
                date = changed(fields.date) { it.date },
                genres = changed(fields.genres) { it.genres },
            ),
        )
        return if (position == null) properties else numbered(properties, position)
    }

    /**
     * Returns the first track total that differs from [position]'s total, or null if none does.
     *
     * Checks the total in TRACKNUMBER before the values in TRACKTOTAL.
     */
    fun replacedTotal(properties: Map<String, List<String>>, position: TrackPosition): String? =
        (listOf(SongTagEditor.numberTotal(properties.tag(TRACK_NUMBER))) + properties.tag(TRACK_TOTAL))
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && it.toIntOrNull() != position.total }

    /** Updates the total only in tags that already have one. */
    private fun numbered(properties: Map<String, List<String>>, position: TrackPosition): Map<String, List<String>> {
        val numbers = properties.tag(TRACK_NUMBER)
        val source = SongTagEditor.numberSource(numbers)
        val oldTotal = SongTagEditor.numberTotal(numbers)
        val isNumbered = source != null && TagValues.number(source) == position.track &&
                (oldTotal.isEmpty() || oldTotal.toIntOrNull() == position.total)

        val result = LinkedHashMap<String, List<String>>()
        properties.forEach { (name, values) ->
            when {
                name.equals(TRACK_NUMBER, true) -> if (isNumbered) result[name] = values
                name.equals(TRACK_TOTAL, true) && values.any { it.isNotBlank() } ->
                    result[name] = listOf(position.total.toString())
                else -> result[name] = values
            }
        }
        if (!isNumbered) {
            result[TRACK_NUMBER] = listOf(if (oldTotal.isEmpty()) "${position.track}" else "${position.track}/${position.total}")
        }
        return result
    }

    private fun <T> List<AlbumSongTags>.common(value: (SongTagFields) -> T): T? =
        map { value(it.fields) }.distinct().singleOrNull()
}
