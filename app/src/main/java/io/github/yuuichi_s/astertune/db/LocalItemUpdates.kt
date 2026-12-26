/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.db

import io.github.yuuichi_s.astertune.db.entities.Album
import io.github.yuuichi_s.astertune.db.entities.LocalItem
import io.github.yuuichi_s.astertune.db.entities.Song
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf

/**
 * Observes [items], updating local songs and albums from the database and dropping deleted ones.
 *
 * Keeps the order of [items]. YouTube items and artists are not updated.
 */
fun <T : LocalItem> MusicDatabase.withLocalItemUpdates(items: List<T>): Flow<List<T>> {
    val songIds = items.filter { it is Song && it.song.isLocal }.map { it.id }
    val albumIds = items.filter { it is Album && it.album.isLocal }.map { it.id }
    if (songIds.isEmpty() && albumIds.isEmpty()) return flowOf(items)

    return combine(localSongsByIds(songIds), localAlbumsByIds(albumIds)) { songs, albums ->
        val songsById = songs.associateBy { it.id }
        val albumsById = albums.associateBy { it.id }
        items.mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            when {
                item is Song && item.song.isLocal -> songsById[item.id] as T?
                item is Album && item.album.isLocal -> albumsById[item.id] as T?
                else -> item
            }
        }
    }.distinctUntilChanged()
}
