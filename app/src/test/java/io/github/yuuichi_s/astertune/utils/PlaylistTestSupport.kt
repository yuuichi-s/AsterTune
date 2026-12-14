/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.utils

import com.zionhuang.innertube.models.PlaylistItem
import com.zionhuang.innertube.models.SongItem
import com.zionhuang.innertube.models.WatchEndpoint
import com.zionhuang.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs
import com.zionhuang.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig

/** A YouTube playlist that is neither the user's own nor Liked Music, so its videos can be hidden. */
internal fun testPlaylistItem(id: String = "PL", title: String = "Playlist") = PlaylistItem(
    id = id, title = title, author = null, songCountText = null, thumbnail = null,
    playEndpoint = null, shuffleEndpoint = null, radioEndpoint = null,
)

/** A playlist row whose YouTube Music video type is [musicVideoType]. */
internal fun testSongItem(id: String, musicVideoType: String? = null) = SongItem(
    id = id, title = id, artists = emptyList(), thumbnail = "",
    endpoint = musicVideoType?.let {
        WatchEndpoint(watchEndpointMusicSupportedConfigs = WatchEndpointMusicSupportedConfigs(WatchEndpointMusicConfig(it)))
    },
)
