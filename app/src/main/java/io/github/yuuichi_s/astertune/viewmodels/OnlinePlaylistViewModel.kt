package io.github.yuuichi_s.astertune.viewmodels

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zionhuang.innertube.YouTube
import com.zionhuang.innertube.models.PlaylistItem
import com.zionhuang.innertube.models.SongItem
import com.zionhuang.innertube.pages.PlaylistContinuationPage
import com.zionhuang.innertube.pages.PlaylistPage
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.utils.PlaylistSongCounts
import io.github.yuuichi_s.astertune.utils.isPlaylistVideo
import io.github.yuuichi_s.astertune.utils.reportException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.net.ConnectException
import java.net.UnknownHostException
import javax.inject.Inject

@HiltViewModel
class OnlinePlaylistViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    database: MusicDatabase,
    playlistSongCounts: PlaylistSongCounts,
) : ViewModel() {
    private val playlistId = savedStateHandle.get<String>("playlistId")!!

    private val pager: OnlinePlaylistPager = OnlinePlaylistPager(
        fetchFirstPage = { YouTube.playlist(playlistId) },
        fetchContinuation = { YouTube.playlistContinuation(it) },
        onError = ::reportException,
        onComplete = { songs -> pager.playlist.value?.let { playlistSongCounts.record(it, songs) } },
    )

    val playlist: StateFlow<PlaylistItem?> = pager.playlist
    val playlistSongs: StateFlow<List<SongItem>> = pager.songs
    val continuation: StateFlow<String?> = pager.continuation
    val isLoading: StateFlow<Boolean> = pager.isLoading
    val loadError: StateFlow<Throwable?> = pager.loadError

    val dbPlaylist = database.playlistByBrowseId(playlistId)
        .stateIn(viewModelScope, SharingStarted.Lazily, null)

    init {
        viewModelScope.launch(Dispatchers.IO) { pager.loadFirstPage() }
        viewModelScope.launch(Dispatchers.IO) {
            pager.playlist.mapNotNull { it?.songCount }.collect { database.updateRemoteSongCount(playlistId, it) }
        }
    }

    fun loadMoreSongs(hideVideos: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { pager.loadNextPage(hideVideos) }
    }

    fun loadRemainingSongs() {
        viewModelScope.launch(Dispatchers.IO) { pager.loadRemainingPages() }
    }

    fun retry() {
        viewModelScope.launch(Dispatchers.IO) { pager.retry() }
    }
}

/** Message shown when loading an online playlist fails with [error]. */
@StringRes
internal fun onlinePlaylistErrorMessage(error: Throwable): Int = when (error) {
    is ConnectException, is UnknownHostException -> R.string.error_no_internet
    else -> R.string.error_unknown
}

internal class OnlinePlaylistPager(
    private val fetchFirstPage: suspend () -> Result<PlaylistPage>,
    private val fetchContinuation: suspend (String) -> Result<PlaylistContinuationPage>,
    private val onError: (Throwable) -> Unit,
    private val onComplete: (List<SongItem>) -> Unit = {},
) {
    private val _playlist = MutableStateFlow<PlaylistItem?>(null)
    val playlist: StateFlow<PlaylistItem?> = _playlist.asStateFlow()

    private val _songs = MutableStateFlow<List<SongItem>>(emptyList())
    val songs: StateFlow<List<SongItem>> = _songs.asStateFlow()

    private val _continuation = MutableStateFlow<String?>(null)
    val continuation: StateFlow<String?> = _continuation.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _loadError = MutableStateFlow<Throwable?>(null)

    /** Failure of the last fetch, or null if it succeeded or a new fetch is running. */
    val loadError: StateFlow<Throwable?> = _loadError.asStateFlow()

    private val fetchedContinuations = mutableSetOf<String>()

    suspend fun loadFirstPage() = load {
        _loadError.value = null
        val page = fetchFirstPage().getOrElse { e ->
            handleFailure(e)
            return@load
        }
        _playlist.value = page.playlist
        _continuation.value = page.songsContinuation
        _songs.value = page.songs
        if (page.songsContinuation == null) onComplete(page.songs)
    }

    /** Scrolling cannot advance across pages containing only hidden rows. */
    suspend fun loadNextPage(hideVideos: Boolean = false) = load {
        if (_loadError.value != null) return@load

        do {
            val page = fetchNextPage() ?: break
        } while (hideVideos && page.songs.all { it.isPlaylistVideo })
    }

    /** Retry only the failed page. Scrolling can request further pages after it succeeds. */
    suspend fun retry() {
        if (_playlist.value == null) {
            loadFirstPage()
        } else {
            load { fetchNextPage() }
        }
    }

    /** Fetches pages until none remain or a fetch fails. */
    suspend fun loadRemainingPages() = load {
        while (_continuation.value != null) {
            if (fetchNextPage() == null) break
        }
    }

    private suspend fun load(block: suspend () -> Unit) {
        if (!_isLoading.compareAndSet(expect = false, update = true)) return

        try {
            block()
        } finally {
            _isLoading.value = false
        }
    }

    private suspend fun fetchNextPage(): PlaylistContinuationPage? {
        val continuation = _continuation.value ?: return null
        _loadError.value = null
        val page = fetchContinuation(continuation).getOrElse { e ->
            handleFailure(e)
            return null
        }

        fetchedContinuations += continuation
        val next = page.continuation
        if (next != null && next in fetchedContinuations) {
            onError(IllegalStateException("Playlist continuation points to a page already loaded"))
            _continuation.value = null
        } else {
            _continuation.value = next
        }

        _songs.value += page.songs
        if (next == null) onComplete(_songs.value)

        return page
    }

    private fun handleFailure(e: Throwable) {
        if (e is CancellationException) {
            throw e
        }

        onError(e)
        _loadError.value = e
    }
}
