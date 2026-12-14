/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.utils

import androidx.annotation.StringRes
import com.zionhuang.innertube.models.PlaylistItem
import com.zionhuang.innertube.models.SongItem
import com.zionhuang.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_ATV
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.db.entities.Playlist
import io.github.yuuichi_s.astertune.db.entities.PlaylistEntity
import io.github.yuuichi_s.astertune.db.entities.PlaylistSong

/** IDs of the user's Liked Music and Episodes for Later playlists. */
private val USER_AUTO_PLAYLIST_IDS = setOf("LM", "SE")

// Editability comes from YouTube, independently of the user's sync mode.
private fun isOthersOrOfficialPlaylist(id: String?, editable: Boolean): Boolean =
    !id.isNullOrBlank() && !editable && id !in USER_AUTO_PLAYLIST_IDS

/** Whether this playlist hides its videos, given the value of the hide playlist videos setting. */
internal fun PlaylistItem.hidesVideos(hidePlaylistVideos: Boolean): Boolean =
    hidePlaylistVideos && isOthersOrOfficialPlaylist(id, isEditable)

/** Whether this playlist hides its videos, given the value of the hide playlist videos setting. */
internal fun PlaylistEntity.hidesVideos(hidePlaylistVideos: Boolean): Boolean =
    hidePlaylistVideos && !isLocal && isOthersOrOfficialPlaylist(browseId, isEditable)

internal val SongItem.musicVideoType: String?
    get() = endpoint?.watchEndpointMusicSupportedConfigs?.watchEndpointMusicConfig?.musicVideoType

// Unplayable items carry no video type, so they are saved with this value to be hidden like videos.
private const val UNPLAYABLE_TYPE = "UNPLAYABLE"

/** The value saved as the row's video type. */
internal val SongItem.playlistRowType: String?
    get() = if (isUnplayable) UNPLAYABLE_TYPE else musicVideoType

// Older saved playlists have no type until their next successful sync.
// Must match IS_VIDEO in PlaylistsDao.kt.
private fun isVideo(type: String?): Boolean = !type.isNullOrBlank() && type != MUSIC_VIDEO_TYPE_ATV

/** Whether the item is hidden when videos are hidden, which includes unplayable items. */
internal val SongItem.isPlaylistVideo: Boolean
    get() = isVideo(playlistRowType)

internal fun List<SongItem>.visibleRows(hideVideos: Boolean): List<IndexedValue<SongItem>> =
    withIndex().filterNot { hideVideos && it.value.isPlaylistVideo }

internal fun List<SongItem>.visibleSongItems(hideVideos: Boolean): List<SongItem> =
    if (hideVideos) filterNot { it.isPlaylistVideo } else this

internal fun List<PlaylistSong>.visiblePlaylistSongs(hideVideos: Boolean): List<PlaylistSong> =
    if (hideVideos) filterNot { isVideo(it.map.musicVideoType) } else this

internal fun Playlist.visibleSongCount(hidePlaylistVideos: Boolean): Int =
    if (playlist.hidesVideos(hidePlaylistVideos)) songCount - videoCount else songCount

internal fun Playlist.visibleDownloadCount(hidePlaylistVideos: Boolean): Int =
    if (playlist.hidesVideos(hidePlaylistVideos)) downloadCount - videoDownloadCount else downloadCount

/** Whether the count comes from the whole YouTube playlist, because its songs are not saved. */
internal fun Playlist.needsFetchedSongCount(hidePlaylistVideos: Boolean): Boolean =
    songCount == 0 && playlist.hidesVideos(hidePlaylistVideos)

/** Count shown for the playlist. [fetchedCount] is the count from the whole YouTube playlist. */
internal fun Playlist.shownSongCount(hidePlaylistVideos: Boolean, fetchedCount: Int?): Int? = when {
    needsFetchedSongCount(hidePlaylistVideos) -> fetchedCount
    songCount == 0 -> playlist.remoteSongCount ?: 0
    else -> visibleSongCount(hidePlaylistVideos)
}

/** Sorts by the count shown, with unknown counts as 0. [fetchedCounts] is keyed by YouTube playlist ID. */
internal fun List<Playlist>.sortedByShownSongCount(
    hidePlaylistVideos: Boolean,
    fetchedCounts: Map<String, Int>,
    descending: Boolean,
): List<Playlist> =
    sortedBy { it.shownSongCount(hidePlaylistVideos, it.playlist.browseId?.let(fetchedCounts::get)) ?: 0 }
        .let { if (descending) it.asReversed() else it }

/** Confirmation text for removing a playlist's downloads. */
@StringRes
internal fun removeDownloadsConfirmText(hideVideos: Boolean): Int =
    if (hideVideos) R.string.remove_visible_downloads_confirm else R.string.remove_download_playlist_confirm
