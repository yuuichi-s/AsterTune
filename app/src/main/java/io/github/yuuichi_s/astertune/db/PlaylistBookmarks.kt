/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.db

import com.zionhuang.innertube.models.PlaylistItem
import com.zionhuang.innertube.models.SongItem
import com.zionhuang.innertube.pages.PlaylistPage
import io.github.yuuichi_s.astertune.db.entities.PlaylistEntity
import io.github.yuuichi_s.astertune.db.entities.PlaylistSongMap
import io.github.yuuichi_s.astertune.models.toMediaMetadata
import io.github.yuuichi_s.astertune.utils.playlistRowType

/** Saves [page] into the bookmarked playlist [playlistId], only while it is still bookmarked and has no songs. */
internal suspend fun MusicDatabase.fillEmptyBookmarkedPlaylist(playlistId: String, page: PlaylistPage) = awaitTransaction {
    val current = playlistEntityByBrowseId(page.playlist.id) ?: return@awaitTransaction
    if (current.id != playlistId || current.bookmarkedAt == null || current.isLocal) return@awaitTransaction
    if (playlistSongCount(playlistId) != 0) return@awaitTransaction

    update(current, page.playlist)
    insertPlaylistSongs(playlistId, page.songs)
}

internal data class PlaylistBookmark(val id: String, val added: Boolean)

internal suspend fun MusicDatabase.savePlaylistBookmark(
    playlist: PlaylistItem,
    songs: List<SongItem>,
): PlaylistBookmark = awaitTransaction {
    val thumbnail = playlist.thumbnail?.takeIf { it.isNotBlank() }
    val existing = playlistEntityByBrowseId(playlist.id)
    if (existing != null) {
        if (!existing.isLocal && songs.isNotEmpty() && playlistSongCount(existing.id) == 0) {
            insertPlaylistSongs(existing.id, songs)
        }

        if (existing.bookmarkedAt != null) {
            val merged = existing.copy(
                name = existing.name.ifBlank { playlist.title },
                thumbnailUrl = existing.thumbnailUrl?.takeIf { it.isNotBlank() } ?: thumbnail,
                radioEndpointParams = existing.radioEndpointParams ?: playlist.radioEndpoint?.params,
            )
            if (merged != existing) update(merged)
            return@awaitTransaction PlaylistBookmark(existing.id, added = false)
        }

        update(existing.localToggleLike(), playlist)
        return@awaitTransaction PlaylistBookmark(existing.id, added = true)
    }

    val entity = PlaylistEntity(
        name = playlist.title,
        browseId = playlist.id,
        isEditable = playlist.isEditable,
        thumbnailUrl = thumbnail,
        remoteSongCount = playlist.songCountText?.let { Regex("""\d+""").find(it)?.value?.toIntOrNull() },
        playEndpointParams = playlist.playEndpoint?.params,
        shuffleEndpointParams = playlist.shuffleEndpoint?.params,
        radioEndpointParams = playlist.radioEndpoint?.params,
    ).localToggleLike()
    insert(entity)
    insertPlaylistSongs(entity.id, songs)
    PlaylistBookmark(entity.id, added = true)
}

internal fun MusicDatabase.insertPlaylistSongs(playlistId: String, songs: List<SongItem>) {
    songs.forEachIndexed { position, song ->
        insert(song.toMediaMetadata())
        insert(
            PlaylistSongMap(
                playlistId = playlistId,
                songId = song.id,
                position = position,
                setVideoId = song.setVideoId,
                musicVideoType = song.playlistRowType,
            )
        )
    }
}
