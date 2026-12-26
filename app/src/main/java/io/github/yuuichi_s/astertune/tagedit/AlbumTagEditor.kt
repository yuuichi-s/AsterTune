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

data class TrackPosition(val disc: Int, val track: Int, val total: Int)

object AlbumTagEditor {
    private const val TRACK_NUMBER = "TRACKNUMBER"
    private const val TRACK_TOTAL = "TRACKTOTAL"

    fun isEditable(album: AlbumEntity, songs: List<Song>): Boolean =
        album.isLocal && songs.isNotEmpty() && songs.all { SongTagEditor.isEditable(it.song) }

    /** Rejects blank album names even if the album name was not edited. */
    fun errors(initial: MultiSongTagFields, edited: MultiSongTagFields) =
        MultiSongTagEditor.errors(initial, edited)
            .copy(album = SongTagError.REQUIRED.takeIf { edited.album?.isBlank() == true })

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
        song: SongFileTags,
        initial: MultiSongTagFields,
        edited: MultiSongTagFields,
        position: TrackPosition?,
    ): Map<String, List<String>> {
        val properties = MultiSongTagEditor.properties(song, initial, edited)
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
}
