/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.utils

import com.zionhuang.innertube.YouTube
import com.zionhuang.innertube.models.PlaylistItem
import com.zionhuang.innertube.models.SongItem
import com.zionhuang.innertube.pages.PlaylistPage
import com.zionhuang.innertube.utils.completed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject
import javax.inject.Singleton

/** Whole playlists fetched at the same time. */
private const val MAX_CONCURRENT_FETCHES = 2

/**
 * Number of rows shown for YouTube playlists whose songs are not saved,
 * keyed by playlist ID. Counts are kept while the app process lives.
 */
@Singleton
class PlaylistSongCounts(
    private val fetchPlaylist: suspend (String) -> Result<PlaylistPage>,
    private val scope: CoroutineScope,
) {
    @Inject
    constructor() : this(
        fetchPlaylist = { YouTube.playlist(it).completed() },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private val _counts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val counts: StateFlow<Map<String, Int>> = _counts.asStateFlow()

    // Counts to fetch again the next time they are needed. They are shown until then.
    private val stale = MutableStateFlow<Set<String>>(emptySet())

    private val _refreshes = MutableStateFlow(0)

    /** Changes on every [refresh], so counts whose fetch failed are tried again too. */
    val refreshes: StateFlow<Int> = _refreshes.asStateFlow()

    private val mutex = Mutex()
    private val loading = mutableMapOf<String, Deferred<Int?>>()
    private val fetchPermits = Semaphore(MAX_CONCURRENT_FETCHES)

    /** Whether the count of [id] is unknown or due to be fetched again. */
    fun needsFetch(id: String): Flow<Boolean> =
        combine(_counts, stale) { counts, stale -> id !in counts || id in stale }.distinctUntilChanged()

    /** The count of [id], fetching the whole playlist when needed. Null if the fetch fails. */
    suspend fun get(id: String): Int? {
        val known = _counts.value[id]
        if (known != null && id !in stale.value) return known
        return load(id).await()
    }

    fun request(id: String) {
        scope.launch { get(id) }
    }

    /** Stores the count from [songs], which must be the whole [playlist] as YouTube returns it. */
    fun record(playlist: PlaylistItem, songs: List<SongItem>) {
        _counts.update {
            it + (playlist.id to songs.visibleRows(playlist.hidesVideos(PlaylistVideoSettings.All)).size)
        }
        stale.update { it - playlist.id }
    }

    /** Fetches every count again the next time it is needed. */
    fun refresh() {
        stale.value = _counts.value.keys
        _refreshes.update { it + 1 }
    }

    private suspend fun load(id: String): Deferred<Int?> = mutex.withLock {
        loading.getOrPut(id) {
            scope.async {
                try {
                    fetchPermits.withPermit { fetchPlaylist(id) }.getOrNull()?.let { page ->
                        record(page.playlist, page.songs)
                        _counts.value[id]
                    }
                } finally {
                    mutex.withLock { loading.remove(id) }
                }
            }
        }
    }
}
