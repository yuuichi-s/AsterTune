/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.utils.scanners

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import io.github.yuuichi_s.astertune.constants.LocalAlbumArtworkSelectedKey
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.tagedit.LocalTagFile
import io.github.yuuichi_s.astertune.utils.canShowEmbeddedArtwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

private const val TAG = "LocalAlbumArtwork"

// Each check loads a whole embedded picture, so the limit also bounds memory use.
private const val MAX_ARTWORK_CHECKS = 3

/**
 * Records whether the last scan or tag save finished selecting local album artwork.
 *
 * If it did not, the next scan has to check every local album.
 */
class LocalAlbumArtworkStatus(private val dataStore: DataStore<Preferences>) {
    /** False if nothing has been recorded or the record cannot be read. */
    suspend fun isSelected(): Boolean = try {
        dataStore.data.first()[LocalAlbumArtworkSelectedKey] == true
    } catch (e: IOException) {
        Log.w(TAG, "Could not read the artwork status", e)
        false
    }

    suspend fun setSelected(selected: Boolean) {
        try {
            dataStore.edit { it[LocalAlbumArtworkSelectedKey] = selected }
        } catch (e: IOException) {
            Log.w(TAG, "Could not save the artwork status", e)
        }
    }
}

/**
 * Sets a local album's artwork to a library song of the album whose embedded picture
 * can be shown.
 *
 * Keeps the current artwork if its song qualifies. Otherwise uses the first qualifying song in path
 * order, or leaves the artwork unchanged if there is none.
 */
fun MusicDatabase.selectLocalAlbumArtwork(
    albumId: String,
    hasPicture: (path: String) -> Boolean = {
        // TagLib quickly skips files without pictures.
        !LocalTagFile.readPictures(File(it)).isNullOrEmpty() && canShowEmbeddedArtwork(it)
    },
) {
    val album = albumById(albumId)?.takeIf { it.isLocal } ?: return
    val current = album.thumbnailUrl
    if (current != null && !current.startsWith("/")) return

    val paths = localAlbumSongPaths(albumId)
    val selected = current?.takeIf { it in paths && hasPicture(it) }
        ?: paths.firstOrNull { it != current && hasPicture(it) }
        ?: return
    if (selected != current) updateAlbumThumbnail(albumId, selected)
}

/** Runs [selectLocalAlbumArtwork] for each of [albumIds], several albums at a time. */
suspend fun MusicDatabase.selectLocalAlbumArtworks(albumIds: Collection<String>) = coroutineScope {
    val dispatcher = Dispatchers.IO.limitedParallelism(MAX_ARTWORK_CHECKS)
    albumIds.forEach { albumId ->
        launch(dispatcher) { selectLocalAlbumArtwork(albumId) }
    }
}
