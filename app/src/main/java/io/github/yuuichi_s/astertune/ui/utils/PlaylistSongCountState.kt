/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import io.github.yuuichi_s.astertune.LocalDatabase
import io.github.yuuichi_s.astertune.LocalPlaylistSongCounts
import io.github.yuuichi_s.astertune.utils.PlaylistVideoSettings
import io.github.yuuichi_s.astertune.utils.visibleSongCount
import kotlinx.coroutines.flow.map

/** Count of rows shown for the YouTube playlist [id] whose songs are not saved. Null while unknown. */
@Composable
fun rememberFetchedSongCount(id: String): Int? {
    val counts = LocalPlaylistSongCounts.current
    val needsFetch by remember(counts, id) { counts.needsFetch(id) }.collectAsState(initial = false)
    val refreshes by counts.refreshes.collectAsState()
    LaunchedEffect(counts, id, needsFetch, refreshes) {
        if (needsFetch) counts.request(id)
    }
    val fetchedCounts by counts.counts.collectAsState()
    return fetchedCounts[id]
}

/** Count of rows shown for the YouTube playlist [id] when videos are hidden. Null while unknown. */
@Composable
fun rememberHiddenVideosSongCount(id: String): Int? {
    val database = LocalDatabase.current
    // Null until the database is read.
    val saved by remember(database, id) { database.playlistByBrowseId(id).map { listOfNotNull(it) } }
        .collectAsState(initial = null)
    val rows = saved ?: return null
    val savedPlaylist = rows.firstOrNull()?.takeIf { it.songCount > 0 }
    return savedPlaylist?.visibleSongCount(PlaylistVideoSettings.All) ?: rememberFetchedSongCount(id)
}
