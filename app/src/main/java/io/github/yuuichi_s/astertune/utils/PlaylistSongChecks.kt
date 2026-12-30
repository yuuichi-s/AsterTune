/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.utils

import com.zionhuang.innertube.YouTube
import com.zionhuang.innertube.pages.PlaylistPage
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.entities.Playlist
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject
import javax.inject.Singleton

/** Playlists whose first page is fetched at the same time. */
private const val MAX_CONCURRENT_CHECKS = 4

/**
 * Whether the first page YouTube returns for a playlist has a song, for playlists on Home whose
 * songs are not saved and whose count is unknown. Results are kept while the app process lives.
 */
@Singleton
class PlaylistSongChecks(
    private val fetchFirstPage: suspend (String) -> Result<PlaylistPage>,
    private val savedPlaylist: suspend (String) -> Playlist?,
    private val playlistSongCounts: PlaylistSongCounts,
    private val scope: CoroutineScope,
) {
    @Inject
    constructor(database: MusicDatabase, playlistSongCounts: PlaylistSongCounts) : this(
        fetchFirstPage = { YouTube.playlist(it) },
        savedPlaylist = { database.playlistByBrowseId(it).first() },
        playlistSongCounts = playlistSongCounts,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private val _firstPageHasSongs = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /** Keyed by YouTube playlist ID. */
    val firstPageHasSongs: StateFlow<Map<String, Boolean>> = _firstPageHasSongs.asStateFlow()

    private val checks = HashMap<String, Deferred<Unit>>()
    private val fetchPermits = Semaphore(MAX_CONCURRENT_CHECKS)

    /** Checks the playlist [id] unless its saved songs, its count or an earlier check already tell. */
    fun request(id: String) {
        scope.launch { check(id) }
    }

    /** Same as [request], and waits until the check ends. */
    suspend fun check(id: String) {
        val check = synchronized(checks) {
            if (id in _firstPageHasSongs.value) return
            checks.getOrPut(id) { scope.async { fetch(id) } }
        }
        try {
            check.await()
        } finally {
            // A failed check is retried on the next request.
            synchronized(checks) { if (check.isCompleted && checks[id] === check) checks.remove(id) }
        }
    }

    private suspend fun fetch(id: String) {
        if (id in playlistSongCounts.counts.value) return
        if ((savedPlaylist(id)?.songCount ?: 0) > 0) return

        val page = fetchPermits.withPermit { fetchFirstPage(id) }.getOrNull() ?: return
        _firstPageHasSongs.update { it + (id to page.songs.any { song -> !song.isPlaylistVideo }) }
        // The first page is the whole playlist, so its count is known without another fetch.
        if (page.songsContinuation == null) playlistSongCounts.record(page.playlist, page.songs)
    }
}
