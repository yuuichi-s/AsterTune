/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.utils

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import com.zionhuang.innertube.models.PlaylistItem
import com.zionhuang.innertube.models.SongItem
import com.zionhuang.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_ATV
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.constants.HiddenHomePlaylistsKey
import io.github.yuuichi_s.astertune.constants.HideOwnPlaylistVideosKey
import io.github.yuuichi_s.astertune.constants.HidePlaylistVideosKey
import io.github.yuuichi_s.astertune.db.entities.Playlist
import io.github.yuuichi_s.astertune.db.entities.PlaylistEntity
import io.github.yuuichi_s.astertune.db.entities.PlaylistSong

/** IDs of the user's Liked Music and Episodes for Later playlists. */
private val USER_AUTO_PLAYLIST_IDS = setOf("LM", "SE")

/** Values of the settings that show only songs in playlists. */
@Immutable
data class PlaylistVideoSettings(val othersPlaylists: Boolean, val ownPlaylists: Boolean) {
    companion object {
        val None = PlaylistVideoSettings(othersPlaylists = false, ownPlaylists = false)

        /** For counts kept only for playlists that hide their videos. */
        val All = PlaylistVideoSettings(othersPlaylists = true, ownPlaylists = true)
    }
}

internal fun Preferences.playlistVideoSettings() = PlaylistVideoSettings(
    othersPlaylists = this[HidePlaylistVideosKey] == true,
    ownPlaylists = this[HideOwnPlaylistVideosKey] == true,
)

// Editability comes from YouTube, independently of the user's sync mode, and marks the user's own playlists.
private fun PlaylistVideoSettings.hidesVideos(id: String?, editable: Boolean): Boolean =
    !id.isNullOrBlank() && id !in USER_AUTO_PLAYLIST_IDS && if (editable) ownPlaylists else othersPlaylists

/** Whether this playlist hides its videos under [settings]. */
internal fun PlaylistItem.hidesVideos(settings: PlaylistVideoSettings): Boolean =
    settings.hidesVideos(id, isEditable)

/** Whether this playlist hides its videos under [settings]. */
internal fun PlaylistEntity.hidesVideos(settings: PlaylistVideoSettings): Boolean =
    !isLocal && settings.hidesVideos(browseId, isEditable)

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

internal fun Playlist.visibleSongCount(settings: PlaylistVideoSettings): Int =
    if (playlist.hidesVideos(settings)) songCount - videoCount else songCount

internal fun Playlist.visibleDownloadCount(settings: PlaylistVideoSettings): Int =
    if (playlist.hidesVideos(settings)) downloadCount - videoDownloadCount else downloadCount

/** Whether the count comes from the whole YouTube playlist, because its songs are not saved. */
internal fun Playlist.needsFetchedSongCount(settings: PlaylistVideoSettings): Boolean =
    songCount == 0 && playlist.hidesVideos(settings)

/** Count shown for the playlist, null if unknown. [fetchedCount] is the count from the whole YouTube playlist. */
internal fun Playlist.shownSongCount(settings: PlaylistVideoSettings, fetchedCount: Int?): Int? = when {
    needsFetchedSongCount(settings) -> fetchedCount
    songCount == 0 && !playlist.isLocal -> playlist.remoteSongCount
    else -> visibleSongCount(settings)
}

/** Sorts by the count shown, with unknown counts as 0. [fetchedCounts] is keyed by YouTube playlist ID. */
internal fun List<Playlist>.sortedByShownSongCount(
    settings: PlaylistVideoSettings,
    fetchedCounts: Map<String, Int>,
    descending: Boolean,
): List<Playlist> =
    sortedBy { it.shownSongCount(settings, it.playlist.browseId?.let(fetchedCounts::get)) ?: 0 }
        .let { if (descending) it.asReversed() else it }

enum class HomePlaylistState {
    SHOWN,

    /** No row is left once its videos are hidden. */
    HIDDEN,

    /** Not known until its first page is checked. */
    UNCHECKED,
}

/**
 * State of the YouTube playlist [id] shown on Home. [isEditable] is what YouTube returned with the
 * item, used when the playlist is not saved. [fetchedCounts] and [firstPageHasSongs] are keyed by
 * YouTube playlist ID.
 */
internal fun homePlaylistState(
    id: String,
    isEditable: Boolean,
    saved: Playlist?,
    settings: PlaylistVideoSettings,
    fetchedCounts: Map<String, Int>,
    firstPageHasSongs: Map<String, Boolean>,
): HomePlaylistState {
    val hidesVideos = saved?.playlist?.hidesVideos(settings) ?: settings.hidesVideos(id, isEditable)
    val hasSongs = when {
        !hidesVideos -> true
        saved != null && saved.songCount > 0 -> saved.visibleSongCount(settings) > 0
        else -> firstPageHasSongs[id] ?: fetchedCounts[id]?.let { it > 0 }
    }

    return when (hasSongs) {
        true -> HomePlaylistState.SHOWN
        false -> HomePlaylistState.HIDDEN
        null -> HomePlaylistState.UNCHECKED
    }
}

/**
 * Whether the YouTube playlist [id] on Home is shown, as [homePlaylistState] decides. When the
 * values do not tell, [check] fetches its first page and the current values are read again.
 */
internal suspend fun playlistShownOnHome(
    id: String,
    isEditable: Boolean,
    saved: Playlist?,
    settings: PlaylistVideoSettings,
    fetchedCounts: () -> Map<String, Int>,
    firstPageHasSongs: () -> Map<String, Boolean>,
    check: suspend () -> Unit,
): Boolean {
    fun state() = homePlaylistState(id, isEditable, saved, settings, fetchedCounts(), firstPageHasSongs())
    if (state() == HomePlaylistState.UNCHECKED) check()
    return state() != HomePlaylistState.HIDDEN
}

private const val MAX_HIDDEN_HOME_PLAYLISTS = 200

// The first line holds the settings the IDs were hidden under, and each following line holds one ID.
private fun PlaylistVideoSettings.hiddenHomePlaylistsHeader() = "$othersPlaylists,$ownPlaylists"

/** YouTube playlist IDs last hidden on Home under the current settings, oldest first. */
internal fun Preferences.hiddenHomePlaylists(): Set<String> {
    val lines = this[HiddenHomePlaylistsKey]?.lines().orEmpty()
    if (lines.firstOrNull() != playlistVideoSettings().hiddenHomePlaylistsHeader()) return emptySet()
    return lines.drop(1).filterTo(LinkedHashSet()) { it.isNotBlank() }
}

/** Saves which playlists are hidden, given the [states] under [settings] of the playlists now on Home. */
internal fun MutablePreferences.updateHiddenHomePlaylists(
    settings: PlaylistVideoSettings,
    states: Map<String, HomePlaylistState>,
) {
    if (playlistVideoSettings() != settings) return
    val before = hiddenHomePlaylists()
    val hidden = states.filterValues { it == HomePlaylistState.HIDDEN }.keys
    val after = (before - states.keys + hidden).toList().takeLast(MAX_HIDDEN_HOME_PLAYLISTS)

    val header = settings.hiddenHomePlaylistsHeader()
    if (after.toSet() == before && this[HiddenHomePlaylistsKey]?.lines()?.first() == header) return
    this[HiddenHomePlaylistsKey] = (listOf(header) + after).joinToString("\n")
}

/** Confirmation text for removing a playlist's downloads. */
@StringRes
internal fun removeDownloadsConfirmText(hideVideos: Boolean): Int =
    if (hideVideos) R.string.remove_visible_downloads_confirm else R.string.remove_download_playlist_confirm
