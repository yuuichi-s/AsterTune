/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.zionhuang.innertube.models.PlaylistItem
import io.github.yuuichi_s.astertune.LocalDatabase
import io.github.yuuichi_s.astertune.constants.HideOwnPlaylistVideosKey
import io.github.yuuichi_s.astertune.constants.HidePlaylistVideosKey
import io.github.yuuichi_s.astertune.utils.PlaylistVideoSettings
import io.github.yuuichi_s.astertune.utils.hidesVideos
import io.github.yuuichi_s.astertune.utils.rememberPreference

@Composable
fun rememberPlaylistVideoSettings(): PlaylistVideoSettings {
    val othersPlaylists by rememberPreference(HidePlaylistVideosKey, false)
    val ownPlaylists by rememberPreference(HideOwnPlaylistVideosKey, false)
    return remember(othersPlaylists, ownPlaylists) { PlaylistVideoSettings(othersPlaylists, ownPlaylists) }
}

/**
 * Whether [item] hides its videos under [settings]. Some YouTube responses do not tell whether a
 * playlist is the user's own, so the saved playlist decides when there is one.
 */
@Composable
fun rememberHidesVideos(item: PlaylistItem, settings: PlaylistVideoSettings): Boolean {
    if (settings == PlaylistVideoSettings.None) return false

    val database = LocalDatabase.current
    val saved by remember(database, item.id) { database.playlistByBrowseId(item.id) }
        .collectAsState(initial = null)
    return saved?.playlist?.hidesVideos(settings) ?: item.hidesVideos(settings)
}
