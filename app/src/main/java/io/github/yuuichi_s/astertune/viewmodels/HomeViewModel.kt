package io.github.yuuichi_s.astertune.viewmodels

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zionhuang.innertube.YouTube
import com.zionhuang.innertube.models.PlaylistItem
import com.zionhuang.innertube.models.YTItem
import com.zionhuang.innertube.pages.ExplorePage
import com.zionhuang.innertube.pages.HomePage
import com.zionhuang.innertube.utils.completed
import com.zionhuang.innertube.utils.parseCookieString
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.yuuichi_s.astertune.constants.InnerTubeCookieKey
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.entities.Album
import io.github.yuuichi_s.astertune.db.entities.LocalItem
import io.github.yuuichi_s.astertune.db.entities.RecentActivityEntity
import io.github.yuuichi_s.astertune.db.entities.RecentActivityType
import io.github.yuuichi_s.astertune.db.entities.Song
import io.github.yuuichi_s.astertune.db.withLocalItemUpdates
import io.github.yuuichi_s.astertune.models.SimilarRecommendation
import io.github.yuuichi_s.astertune.utils.HomePlaylistState
import io.github.yuuichi_s.astertune.utils.PlaylistSongChecks
import io.github.yuuichi_s.astertune.utils.PlaylistSongCounts
import io.github.yuuichi_s.astertune.utils.PlaylistVideoSettings
import io.github.yuuichi_s.astertune.utils.SyncUtils
import io.github.yuuichi_s.astertune.utils.dataStore
import io.github.yuuichi_s.astertune.utils.hiddenHomePlaylists
import io.github.yuuichi_s.astertune.utils.homePlaylistState
import io.github.yuuichi_s.astertune.utils.playlistShownOnHome
import io.github.yuuichi_s.astertune.utils.playlistVideoSettings
import io.github.yuuichi_s.astertune.utils.reportException
import io.github.yuuichi_s.astertune.utils.syncCoroutine
import io.github.yuuichi_s.astertune.utils.updateHiddenHomePlaylists
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

// Stays under the SQLite limit on bound parameters.
private const val SAVED_PLAYLISTS_QUERY_SIZE = 500

@HiltViewModel
class HomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    val database: MusicDatabase,
    val syncUtils: SyncUtils,
    private val playlistSongCounts: PlaylistSongCounts,
    private val playlistSongChecks: PlaylistSongChecks,
) : ViewModel() {
    val isRefreshing = MutableStateFlow(false)
    val isLoading = MutableStateFlow(false)

    private val loadedQuickPicks = MutableStateFlow<List<Song>?>(null)
    val quickPicks = loadedQuickPicks.withLocalItemUpdates()
    private val loadedForgottenFavorites = MutableStateFlow<List<Song>?>(null)
    val forgottenFavorites = loadedForgottenFavorites.withLocalItemUpdates()
    private val loadedKeepListening = MutableStateFlow<List<LocalItem>?>(null)
    val keepListening = loadedKeepListening.withLocalItemUpdates()
    val similarRecommendations = MutableStateFlow<List<SimilarRecommendation>?>(null)
    val accountPlaylists = MutableStateFlow<List<PlaylistItem>?>(null)
    val homePage = MutableStateFlow<HomePage?>(null)
    val selectedChip = MutableStateFlow<HomePage.Chip?>(null)
    private val previousHomePage = MutableStateFlow<HomePage?>(null)
    val explorePage = MutableStateFlow<ExplorePage?>(null)
    val recentActivity = database.recentActivity()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val allLocalItems = combine(quickPicks, forgottenFavorites, keepListening) { picks, favorites, listening ->
        (picks.orEmpty() + favorites.orEmpty() + listening.orEmpty()).filter { it is Song || it is Album }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    /** Items from similar recommendations and home sections used for random playback. */
    val allYtItems = combine(similarRecommendations, homePage) { recommendations, page ->
        recommendations?.flatMap { it.items }.orEmpty() +
                page?.sections?.flatMap { it.items }.orEmpty()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val homePlaylists = combine(
        recentActivity,
        accountPlaylists,
        similarRecommendations,
        homePage,
        ::homePlaylistEditability,
    ).distinctUntilChanged()

    /**
     * State of each playlist on Home and of those saved as hidden, keyed by YouTube playlist ID.
     * Playlists not in the map are shown.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val homePlaylistStates: StateFlow<Map<String, HomePlaylistState>> = combine(
        homePlaylists,
        context.dataStore.data.map { it.playlistVideoSettings() }.distinctUntilChanged(),
        ::Pair,
    )
        .flatMapLatest { (editable, settings) ->
            if (settings == PlaylistVideoSettings.None) return@flatMapLatest flowOf(emptyMap())
            val hiddenBefore = context.dataStore.data.first().hiddenHomePlaylists()
            val hiddenStates = hiddenBefore.associateWith { HomePlaylistState.HIDDEN }
            if (editable.isEmpty()) return@flatMapLatest flowOf(hiddenStates)

            // Hidden playlists are not drawn, so they are checked again here.
            hiddenBefore.filter { it in editable }.forEach(playlistSongChecks::request)
            val saved = combine(
                editable.keys.chunked(SAVED_PLAYLISTS_QUERY_SIZE)
                    .map(database::playlistsByBrowseIds)
            ) {
                it.flatMap { chunk -> chunk }.groupBy { playlist -> playlist.playlist.browseId }
                    .mapValues { (_, playlists) -> playlists.maxBy { playlist -> playlist.songCount } }
            }

            combine(
                saved,
                playlistSongCounts.counts,
                playlistSongChecks.firstPageHasSongs,
            ) { savedById, counts, firstPageHasSongs ->
                editable.mapValues { (id, isEditable) ->
                    val state = homePlaylistState(
                        id,
                        isEditable,
                        savedById[id],
                        settings,
                        counts,
                        firstPageHasSongs
                    )
                    if (state == HomePlaylistState.UNCHECKED && id in hiddenBefore) HomePlaylistState.HIDDEN else state
                }
            }.transform { states ->
                emit(hiddenStates + states)
                try {
                    context.dataStore.edit { it.updateHiddenHomePlaylists(settings, states) }
                } catch (e: IOException) {
                    reportException(e)
                }
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            runBlocking(Dispatchers.IO) { context.dataStore.data.first() }.savedHomePlaylistStates()
        )

    private fun Preferences.savedHomePlaylistStates(): Map<String, HomePlaylistState> =
        if (playlistVideoSettings() == PlaylistVideoSettings.None) emptyMap()
        else hiddenHomePlaylists().associateWith { HomePlaylistState.HIDDEN }

    /** Checks the first page of the playlist [id] shown on Home. */
    fun checkPlaylist(id: String) = playlistSongChecks.request(id)

    /** Whether [playlist] on Home is shown under the current settings, after checking its first page when needed. */
    suspend fun isShownOnHome(playlist: PlaylistItem): Boolean {
        val editable = homePlaylistEditability(
            recentActivity.value,
            accountPlaylists.value,
            similarRecommendations.value,
            homePage.value,
        )[playlist.id] ?: playlist.isEditable
        val saved = database.playlistsByBrowseIds(listOf(playlist.id)).first().maxByOrNull { it.songCount }
        return playlistShownOnHome(
            id = playlist.id,
            isEditable = editable,
            saved = saved,
            settings = context.dataStore.data.first().playlistVideoSettings(),
            fetchedCounts = { playlistSongCounts.counts.value },
            firstPageHasSongs = { playlistSongChecks.firstPageHasSongs.value },
            check = { playlistSongChecks.check(playlist.id) },
        )
    }

    /** Whether YouTube marked each playlist on Home as the user's own, keyed by YouTube playlist ID. */
    private fun homePlaylistEditability(
        recent: List<RecentActivityEntity>?,
        account: List<PlaylistItem>?,
        similar: List<SimilarRecommendation>?,
        page: HomePage?,
    ): Map<String, Boolean> = buildMap {
        recent?.filter { it.type == RecentActivityType.PLAYLIST }?.forEach { put(it.id, false) }
        (account.orEmpty() + similar?.flatMap { it.items }.orEmpty() + page?.sections?.flatMap { it.items }.orEmpty())
            .filterIsInstance<PlaylistItem>()
            .forEach { put(it.id, it.isEditable || this[it.id] == true) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T : LocalItem> Flow<List<T>?>.withLocalItemUpdates(): StateFlow<List<T>?> =
        flatMapLatest { items -> items?.let { database.withLocalItemUpdates(it) } ?: flowOf(null) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private suspend fun load(manual: Boolean) =
        try {
            isLoading.value = true

            loadedQuickPicks.value = database.quickPicks()
                .first().shuffled().take(20)

            loadedForgottenFavorites.value = database.forgottenFavorites()
                .first().shuffled().take(20)

            val fromTimeStamp = System.currentTimeMillis() - 86400000 * 7 * 2
            val keepListeningSongs = database.mostPlayedSongs(fromTimeStamp, limit = 15, offset = 5)
                .first().shuffled().take(10)
            val keepListeningAlbums = database.mostPlayedAlbums(fromTimeStamp, limit = 8, offset = 2)
                .first().filter { it.album.thumbnailUrl != null }.shuffled().take(5)
            val keepListeningArtists = database.mostPlayedArtists(0, 1)
                .first().filter { it.artist.isYouTubeArtist && it.artist.thumbnailUrl != null }.shuffled().take(5)
            loadedKeepListening.value = (keepListeningSongs + keepListeningAlbums + keepListeningArtists).shuffled()

            // The three groups below do not depend on each other, so they run at the same time.
            coroutineScope {
                launch {
                    if (YouTube.cookie != null) {
                        YouTube.library("FEmusic_liked_playlists").completed().onSuccess {
                            accountPlaylists.value = it.items.filterIsInstance<PlaylistItem>()
                        }.onFailure {
                            reportException(it)
                        }
                    }

                    syncUtils.syncRecentActivity(manual)
                }

                launch {
                    // Similar to artists
                    val artistRecommendations =
                        database.mostPlayedArtists(0, 1, limit = 10).first()
                            .filter { it.artist.isYouTubeArtist }
                            .shuffled().take(2)
                            .mapNotNull {
                                val items = mutableListOf<YTItem>()
                                YouTube.artist(it.id).onSuccess { page ->
                                    items += page.sections.getOrNull(page.sections.size - 2)?.items.orEmpty()
                                    items += page.sections.lastOrNull()?.items.orEmpty()
                                }
                                SimilarRecommendation(
                                    title = it,
                                    items = items
                                        .shuffled()
                                        .ifEmpty { return@mapNotNull null }
                                )
                            }
                    // Similar to songs
//                    val songCandidates = database.mostPlayedSongs(fromTimeStamp, limit = 10).first()
//                        .filter { it.album != null }
//                        .shuffled().take(2)
//                    val songRecommendations =
//                        songCandidates
//                            .mapNotNull { song ->
//                                val endpoint = YouTube.next(WatchEndpoint(videoId = song.id))
//                                    .getOrNull()?.relatedEndpoint
//                                if (endpoint == null) return@mapNotNull null
//                                val page = YouTube.related(endpoint).getOrNull() ?: return@mapNotNull null
//                                SimilarRecommendation(
//                                    title = song,
//                                    items = (page.songs.shuffled().take(8) +
//                                            page.albums.shuffled().take(4) +
//                                            page.artists.shuffled().take(4) +
//                                            page.playlists.shuffled().take(4))
//                                        .shuffled()
//                                        .ifEmpty { return@mapNotNull null }
//                                )
//                            }
//                    similarRecommendations.value =
//                        (artistRecommendations + songRecommendations).shuffled()
                    similarRecommendations.value = artistRecommendations.shuffled()
                }

                launch {
                    YouTube.home().onSuccess { page ->
                        homePage.value = page
                    }.onFailure {
                        reportException(it)
                    }

                    YouTube.explore().onSuccess { page ->
                        explorePage.value = page
                    }.onFailure {
                        reportException(it)
                    }
                }
            }
        } finally {
            isLoading.value = false
        }

    private val _isLoadingMore = MutableStateFlow(false)
    fun loadMoreYouTubeItems(continuation: String?) {
        if (continuation == null) return
        val requestedHomePage = homePage.value?.takeIf { it.continuation == continuation } ?: return

        viewModelScope.launch(Dispatchers.IO) {
            if (!_isLoadingMore.compareAndSet(false, true)) return@launch

            try {
                if (homePage.value !== requestedHomePage) return@launch

                val nextSections = YouTube.home(continuation).getOrNull() ?: return@launch
                homePage.update { currentHomePage ->
                    if (currentHomePage !== requestedHomePage) {
                        currentHomePage
                    } else {
                        nextSections.copy(
                            chips = currentHomePage.chips,
                            sections = currentHomePage.sections + nextSections.sections
                        )
                    }
                }
            } finally {
                _isLoadingMore.value = false
            }
        }
    }

    /**
     * Returns the ID of a non-empty library playlist matching [browseId],
     * or null to open it online.
     */
    suspend fun localPlaylistIdToOpen(browseId: String): String? =
        try {
            database.libraryPlaylistByBrowseId(browseId).first()
                ?.takeIf { it.songCount != 0 }
                ?.id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            reportException(e)
            null
        }

    /**
     * Loads Home content for [chip], or clears the selection when [chip] is null.
     * Selecting the current chip again restores the saved Home page when available.
     */
    fun toggleChip(chip: HomePage.Chip?) {
        if (chip == null || chip == selectedChip.value && previousHomePage.value != null) {
            clearChipSelection()
            return
        }

        if (selectedChip.value == null) {
            // store the actual homepage for deselecting chips
            previousHomePage.value = homePage.value
        }
        val generation = chipSelectionGeneration
        viewModelScope.launch {
            val nextSections = withContext(Dispatchers.IO) {
                YouTube.home(params = chip.endpoint?.params).getOrNull()
            } ?: return@launch

            if (generation != chipSelectionGeneration) {
                return@launch
            }
            homePage.value = nextSections.copy(
                chips = homePage.value?.chips,
                sections = nextSections.sections,
                continuation = nextSections.continuation
            )
            selectedChip.value = chip
        }
    }

    /** Bumped on every deselection so that chip responses requested before it are dropped. */
    private var chipSelectionGeneration = 0

    /**
     * Clears the selected chip and ignores results from chip requests already in progress.
     * Restores the saved home page, or keeps the current page if none was saved.
     */
    fun clearChipSelection() {
        chipSelectionGeneration++
        previousHomePage.value?.let { homePage.value = it }
        previousHomePage.value = null
        selectedChip.value = null
    }

    /**
     * Refreshes the home content.
     *
     * When [manual] is `true`, recent activity synchronization ignores the
     * auto-sync setting and cooldown, and playlist song counts are fetched again.
     */
    fun refresh(manual: Boolean = false) {
        if (isRefreshing.value) return
        if (manual) playlistSongCounts.refresh()
        viewModelScope.launch(syncCoroutine) {
            isRefreshing.value = true
            try {
                load(manual)
            } finally {
                isRefreshing.value = false
            }
        }
    }

    init {
        refresh()
        viewModelScope.launch(syncCoroutine) {
            syncUtils.tryAutoSync()
        }
        // Reload when the sign-in state changes so the home reflects login without a manual refresh.
        viewModelScope.launch {
            context.dataStore.data
                .map { "SAPISID" in parseCookieString(it[InnerTubeCookieKey] ?: "") }
                .distinctUntilChanged()
                .drop(1) // skip the current state already loaded by refresh() above
                .collect { refresh() }
        }
    }
}
