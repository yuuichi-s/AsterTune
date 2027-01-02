/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.db

import java.time.LocalDateTime

/** A song linked to a local album. [artistIds] is comma-separated, or null if there are none. */
data class LocalAlbumSong(
    val songId: String,
    val albumId: String,
    val localPath: String?,
    val discNumber: Int?,
    val trackNumber: Int?,
    val inLibrary: LocalDateTime?,
    val artistIds: String?,
) {
    val artists: List<String> get() = artistIds?.split(',').orEmpty()
    val folder: String? get() = localPath?.substringBeforeLast('/')?.plus('/')

    /** The disc and track number, or null if the song has no track number. */
    val position: Pair<Int, Int>?
        get() = trackNumber?.takeIf { it > 0 }?.let { (discNumber?.takeIf { disc -> disc > 0 } ?: 1) to it }
}

private const val MIN_SHARED_POSITIONS = 2

/**
 * Divides local songs with the same album name into separate albums.
 *
 * Folders without a common artist are separate albums if any two of them have
 * [MIN_SHARED_POSITIONS] positions in common. Within each of these albums, songs without a common
 * artist are separate albums if the same is true and every two of them have a position in common.
 */
fun splitLocalAlbum(songs: List<LocalAlbumSong>): List<List<LocalAlbumSong>> {
    val byFolder = groupConnected(songs) { it.artists + listOfNotNull(it.folder) }
    val albums = if (sharedPositions(byFolder).any { it >= MIN_SHARED_POSITIONS }) byFolder else listOf(songs)
    return albums.flatMap { album ->
        val byArtist = groupConnected(album) { song -> song.artists.ifEmpty { listOf("") } }
        val shared = sharedPositions(byArtist)
        if (shared.all { it > 0 } && shared.any { it >= MIN_SHARED_POSITIONS }) byArtist else listOf(album)
    }
}

/** Groups songs that share a key directly or through other songs. */
private fun groupConnected(
    songs: List<LocalAlbumSong>,
    keys: (LocalAlbumSong) -> List<String>,
): List<List<LocalAlbumSong>> {
    val parents = IntArray(songs.size) { it }
    fun root(index: Int): Int {
        var current = index
        while (parents[current] != current) {
            parents[current] = parents[parents[current]]
            current = parents[current]
        }
        return current
    }

    val firstByKey = HashMap<String, Int>()
    songs.forEachIndexed { index, song ->
        keys(song).forEach { key -> parents[root(index)] = root(firstByKey.getOrPut(key) { index }) }
    }
    return songs.indices.groupBy(::root).values.map { group -> group.map(songs::get) }
}

/** The number of positions shared by each pair of [groups]. */
private fun sharedPositions(groups: List<List<LocalAlbumSong>>): Sequence<Int> {
    val positions = groups.map { group -> group.mapNotNullTo(HashSet()) { it.position } }
    return positions.indices.asSequence().flatMap { a ->
        (a + 1..positions.lastIndex).asSequence().map { b -> positions[a].count { it in positions[b] } }
    }
}
