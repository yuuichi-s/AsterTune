package io.github.yuuichi_s.astertune.playback

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MediaMetadata.MEDIA_TYPE_MUSIC
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.constants.AndroidAutoTab
import io.github.yuuichi_s.astertune.constants.AndroidAutoTabsKey
import io.github.yuuichi_s.astertune.constants.HidePlaylistVideosKey
import io.github.yuuichi_s.astertune.constants.MediaSessionConstants
import io.github.yuuichi_s.astertune.constants.SongSortType
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.entities.PlaylistEntity
import io.github.yuuichi_s.astertune.db.entities.Song
import io.github.yuuichi_s.astertune.extensions.metadata
import io.github.yuuichi_s.astertune.extensions.toMediaItem
import io.github.yuuichi_s.astertune.extensions.toggleRepeatMode
import io.github.yuuichi_s.astertune.extensions.toggleShuffleMode
import io.github.yuuichi_s.astertune.models.QueueSnapshot
import io.github.yuuichi_s.astertune.models.QueueState
import io.github.yuuichi_s.astertune.utils.PlaylistSongCounts
import io.github.yuuichi_s.astertune.utils.dataStore
import io.github.yuuichi_s.astertune.utils.hidesVideos
import io.github.yuuichi_s.astertune.utils.reportException
import io.github.yuuichi_s.astertune.utils.shownSongCount
import io.github.yuuichi_s.astertune.utils.visiblePlaylistSongs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.plus
import java.time.LocalDateTime
import javax.inject.Inject

class MediaLibrarySessionCallback internal constructor(
    val context: Context,
    val database: MusicDatabase,
    private val downloads: StateFlow<Map<String, LocalDateTime>>,
    private val playlistSongCounts: PlaylistSongCounts,
) : MediaLibrarySession.Callback {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        database: MusicDatabase,
        downloadUtil: DownloadUtil,
        playlistSongCounts: PlaylistSongCounts,
    ) : this(context, database, downloadUtil.downloads, playlistSongCounts)

    private val TAG = MediaLibrarySessionCallback::class.simpleName.toString()
    private val scope = CoroutineScope(Dispatchers.Main) + SupervisorJob()
    private val browseItems = AndroidAutoBrowseItems(context)
    lateinit var service: MusicService
    lateinit var queues: SessionQueues
    var toggleLike: () -> Unit = {}
    var toggleStartRadio: () -> Unit = {}
    var toggleLibrary: () -> Unit = {}

    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo
    ): MediaSession.ConnectionResult {
        val connectionResult = super.onConnect(session, controller)
        return MediaSession.ConnectionResult.accept(
            connectionResult.availableSessionCommands.buildUpon()
                .add(MediaSessionConstants.CommandToggleLibrary)
                .add(MediaSessionConstants.CommandToggleLike)
                .add(MediaSessionConstants.CommandToggleStartRadio)
                .add(MediaSessionConstants.CommandToggleShuffle)
                .add(MediaSessionConstants.CommandToggleRepeatMode)
                .add(SessionCommand(MusicService.COMMAND_GET_BINDER, Bundle.EMPTY))
                .build(),
            connectionResult.availablePlayerCommands
        )
    }

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        when (customCommand.customAction) {
            MediaSessionConstants.ACTION_TOGGLE_LIKE -> toggleLike()
            MediaSessionConstants.ACTION_TOGGLE_START_RADIO -> toggleStartRadio()
            MediaSessionConstants.ACTION_TOGGLE_LIBRARY -> toggleLibrary()
            MediaSessionConstants.ACTION_TOGGLE_SHUFFLE -> session.player.toggleShuffleMode()
            MediaSessionConstants.ACTION_TOGGLE_REPEAT_MODE -> session.player.toggleRepeatMode()
            MusicService.COMMAND_GET_BINDER -> return Futures.immediateFuture(
                SessionResult(SessionResult.RESULT_SUCCESS).apply {
                    extras.putBinder("music_binder", service.MusicBinder())
                }
            )
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    override fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        isForPlayback: Boolean,
    ): ListenableFuture<MediaItemsWithStartPosition> = scope.future(Dispatchers.IO) {
        // TODO: when this is stable, change to debug
        Log.i(TAG, "onPlaybackResumption() called. isForPlayback = $isForPlayback")
        val resume = queues.queueToResume(isForPlayback)
        if (resume == null) {
            Log.w(TAG, "No resumption queue data. Loading empty list")
            return@future MediaItemsWithStartPosition(emptyList(), C.INDEX_UNSET, C.TIME_UNSET)
        }
        val q = resume.queue
        val queuePosShuffled = q.currentPlaybackPos ?: 0
        Log.i(TAG, "Resumption queue found. Loading queue: size = ${q.size}, queue name = ${q.title}, " +
                "queuePosShuffled = $queuePosShuffled, lastSongPos = ${q.lastSongPos},")

        val items = when {
            !isForPlayback -> listOf(q.currentSong()!!.toMediaItem())
            resume.open -> q.toMediaItems()
            else -> q.playbackEntries().map { it.song.toMediaItem() }
        }

        MediaItemsWithStartPosition(items, queuePosShuffled, q.lastSongPos)
    }

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(
        LibraryResult.ofItem(
            MediaItem.Builder()
                .setMediaId(MusicService.ROOT)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setIsPlayable(false)
                        .setIsBrowsable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        .build()
                )
                .build(),
            params
        )
    )

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future(Dispatchers.IO) {
        LibraryResult.ofItemList(
            when (parentId) {
                MusicService.ROOT -> browseItems.tabs(context.dataStore.data.first()[AndroidAutoTabsKey])

                MusicService.QUEUE -> browseItems.queues(queues.loadedQueueState())

                MusicService.SONG, MusicService.ARTIST, MusicService.ALBUM, MusicService.PLAYLIST ->
                    tabListItems(parentId)!!.first()

                else -> when {
                    parentId.startsWith("${MusicService.ARTIST}/") ->
                        database.artistSongsByCreateDateAsc(parentId.removePrefix("${MusicService.ARTIST}/"))
                            .first()
                            .map {
                                it.toMediaItem(parentId)
                            }

                    parentId.startsWith("${MusicService.ALBUM}/") ->
                        database.albumSongs(parentId.removePrefix("${MusicService.ALBUM}/")).first()
                            .map {
                                it.toMediaItem(parentId)
                            }

                    parentId.startsWith("${MusicService.PLAYLIST}/") ->
                        playlistSongs(parentId.removePrefix("${MusicService.PLAYLIST}/")).map {
                            it.toMediaItem(parentId)
                        }

                    else -> emptyList()
                }
            },
            params
        )
    }

    private fun tabListItems(parentId: String): Flow<List<MediaItem>>? = when (parentId) {
        MusicService.SONG -> database.songsByCreateDateAsc().map { songs -> songs.map { it.toMediaItem(parentId) } }

        MusicService.ARTIST -> database.artistsInLibraryAsc().map { artists ->
            artists.map { artist ->
                browsableMediaItem(
                    "${MusicService.ARTIST}/${artist.id}",
                    artist.artist.name,
                    context.resources.getQuantityString(R.plurals.n_song, artist.songCount, artist.songCount),
                    artist.artist.thumbnailUrl?.toUri(),
                    MediaMetadata.MEDIA_TYPE_ARTIST
                )
            }
        }

        MusicService.ALBUM -> database.albumsInLibraryAsc().map { albums ->
            albums.map { album ->
                browsableMediaItem(
                    "${MusicService.ALBUM}/${album.id}",
                    album.album.title,
                    album.artists.joinToString { it.name },
                    album.album.thumbnailUrl?.toUri(),
                    MediaMetadata.MEDIA_TYPE_ALBUM
                )
            }
        }

        MusicService.PLAYLIST -> combine(
            database.likedSongsCount(),
            downloads,
            context.dataStore.data.map { it[HidePlaylistVideosKey] == true },
            database.playlistInLibraryAsc(),
            playlistSongCounts.counts,
        ) { likedSongCount, downloads, hidePlaylistVideos, playlists, fetchedCounts ->
            listOf(
                browsableMediaItem(
                    "${MusicService.PLAYLIST}/${PlaylistEntity.LIKED_PLAYLIST_ID}",
                    context.getString(R.string.liked_songs),
                    context.resources.getQuantityString(R.plurals.n_song, likedSongCount, likedSongCount),
                    drawableUri(R.drawable.favorite),
                    MediaMetadata.MEDIA_TYPE_PLAYLIST
                ),
                browsableMediaItem(
                    "${MusicService.PLAYLIST}/${PlaylistEntity.DOWNLOADED_PLAYLIST_ID}",
                    context.getString(R.string.downloaded_songs),
                    context.resources.getQuantityString(R.plurals.n_song, downloads.size, downloads.size),
                    drawableUri(R.drawable.download),
                    MediaMetadata.MEDIA_TYPE_PLAYLIST
                )
            ) + playlists.map { playlist ->
                val fetchedCount = playlist.playlist.browseId?.let { fetchedCounts[it] }
                val songCount = playlist.shownSongCount(hidePlaylistVideos, fetchedCount)
                browsableMediaItem(
                    "${MusicService.PLAYLIST}/${playlist.id}",
                    playlist.playlist.name,
                    songCount?.let { context.resources.getQuantityString(R.plurals.n_song, it, it) },
                    drawableUri(R.drawable.queue_music),
                    MediaMetadata.MEDIA_TYPE_PLAYLIST
                )
            }
        }

        else -> null
    }?.flowOn(Dispatchers.Default)

    private val subscriptions = MutableStateFlow<Map<MediaSession.ControllerInfo, Set<String>>>(emptyMap())

    /**
     * Emits the parent ID and item count when a subscribed tab changes.
     *
     * Monitors tabs only while Android Auto is connected because legacy browsers
     * can disconnect without notifying the session.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun tabListChanges(androidAuto: AndroidAutoConnection): Flow<Pair<String, Int>> {
        val subscribed = subscriptions.map { it.values.flatten().toSet() }.distinctUntilChanged()
            .flatMapLatest { ids ->
                if (ids.isEmpty()) {
                    flowOf(ids)
                } else {
                    androidAuto.connected.map { connected -> if (connected) ids else emptySet() }
                }
            }
            .distinctUntilChanged()

        return listOf(MusicService.SONG, MusicService.ARTIST, MusicService.ALBUM, MusicService.PLAYLIST)
            .map { parentId ->
                subscribed.map { parentId in it }.distinctUntilChanged().flatMapLatest { shown ->
                    if (shown) {
                        tabListItems(parentId)!!
                            .onEach { androidAuto.recheck() }
                            // The initial list is not a change.
                            .distinctUntilChanged().drop(1).map { parentId to it.size }
                    } else {
                        emptyFlow()
                    }
                }
            }
            .merge()
    }

    /** Accepts subscriptions to every parent ID, including tabs that [onGetItem] does not return. */
    override fun onSubscribe(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> {
        subscriptions.update { it + (browser to it[browser].orEmpty() + parentId) }
        if (browser.controllerVersion != MediaSession.ControllerInfo.LEGACY_CONTROLLER_VERSION) {
            session.notifyChildrenChanged(browser, parentId, Int.MAX_VALUE, params)
        }
        return Futures.immediateFuture(LibraryResult.ofVoid())
    }

    override fun onUnsubscribe(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
    ): ListenableFuture<LibraryResult<Void>> {
        subscriptions.update { all -> all[browser]?.let { all + (browser to it - parentId) } ?: all }
        return Futures.immediateFuture(LibraryResult.ofVoid())
    }

    override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
        subscriptions.update { it - controller }
    }

    private suspend fun readHidePlaylistVideos(): Boolean =
        context.dataStore.data.first()[HidePlaylistVideosKey] == true

    private suspend fun playlistSongs(playlistId: String): List<Song> = when (playlistId) {
        PlaylistEntity.LIKED_PLAYLIST_ID -> database.likedSongs(SongSortType.CREATE_DATE, true).first()
        PlaylistEntity.DOWNLOADED_PLAYLIST_ID -> database.downloadNoLocalSongs().first()
        else -> {
            val hidePlaylistVideos = readHidePlaylistVideos()
            val hideVideos = database.playlist(playlistId).first()?.playlist?.hidesVideos(hidePlaylistVideos) == true
            database.playlistSongs(playlistId).first().visiblePlaylistSongs(hideVideos).map { it.song }
        }
    }

    override fun onGetItem(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> = scope.future(Dispatchers.IO) {
        database.song(mediaId).first()?.toMediaItem()?.let {
            LibraryResult.ofItem(it, null)
        } ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
    }

    /**
     * Resolves the songs that a controller adds to the player to songs of the database, and
     * leaves out the others. Songs that controllers got from this app carry no URI.
     */
    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> = scope.future(Dispatchers.IO) {
        mediaItems.mapNotNull { item ->
            val ids = listOfNotNull(
                item.mediaId.takeIf { it.isNotEmpty() },
                // Library items carry the path of the song, which ends with its ID.
                item.mediaId.substringAfterLast('/').takeIf { it.isNotEmpty() },
                item.localConfiguration?.customCacheKey,
            ).distinct()
            ids.firstNotNullOfOrNull { database.song(it).first() }?.toMediaItem()
        }.toMutableList()
    }

    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaItemsWithStartPosition> = scope.future {
        // Play from Android Auto
        Log.d(TAG, "MediaLibrarySessionCallback.onSetMediaItems")
        val defaultResult = MediaItemsWithStartPosition(emptyList(), startIndex, startPositionMs)
        // Voice requests arrive with an empty media ID and the spoken query.
        val searchQuery = mediaItems.firstOrNull()
            ?.takeIf { it.mediaId.isEmpty() }
            ?.requestMetadata?.searchQuery
        if (searchQuery != null) {
            return@future playFromSearch(searchQuery, startPositionMs)
        }
        val path = mediaItems.firstOrNull()?.mediaId?.split("/")
            ?: return@future defaultResult
        Log.d(TAG, "Path: " + path.joinToString(";"))

        val queue: ControllerQueue = when (path.firstOrNull()) {
            MusicService.QUEUE -> {
                val queueId = path.getOrNull(1)?.toLongOrNull()
                    ?: throw IgnoredRequestException("Invalid queue ID")
                return@future queues.loadOpenQueue(queueId)
                    ?: throw IgnoredRequestException("The queue is not open")
            }

            MusicService.SONG -> {
                val songId = path.getOrNull(1) ?: return@future defaultResult
                val allSongs = database.songsByCreateDateAsc().first()
                ControllerQueue(
                    context.getString(R.string.queue_all_songs),
                    allSongs.map { it.toMediaItem() },
                    allSongs.indexOfFirst { it.id == songId }.takeIf { it != -1 } ?: 0,
                    startPositionMs
                )
            }

            MusicService.ARTIST -> {
                val songId = path.getOrNull(2) ?: return@future defaultResult
                val artistId = path.getOrNull(1) ?: return@future defaultResult
                val artist = database.artist(artistId).first() ?: return@future defaultResult
                val songs = database.artistSongsByCreateDateAsc(artistId).first()
                ControllerQueue(
                    artist.artist.name,
                    songs.map { it.toMediaItem() },
                    songs.indexOfFirst { it.id == songId }.takeIf { it != -1 } ?: 0,
                    startPositionMs
                )
            }

            MusicService.ALBUM -> {
                val songId = path.getOrNull(2) ?: return@future defaultResult
                val albumId = path.getOrNull(1) ?: return@future defaultResult
                val albumWithSongs = database.albumWithSongs(albumId).first() ?: return@future defaultResult
                ControllerQueue(
                    albumWithSongs.album.title,
                    albumWithSongs.songs.map { it.toMediaItem() },
                    albumWithSongs.songs.indexOfFirst { it.id == songId }.takeIf { it != -1 } ?: 0,
                    startPositionMs
                )
            }

            MusicService.PLAYLIST -> {
                val songId = path.getOrNull(2) ?: return@future defaultResult
                val playlistId = path.getOrNull(1) ?: return@future defaultResult
                val title = playlistTitle(playlistId)
                    ?: throw CancellationException("Playlist is no longer in the library")
                val songs = playlistSongs(playlistId)
                val index = songs.indexOfFirst { it.id == songId }
                if (index < 0) {
                    throw CancellationException("Playlist item is no longer visible")
                }
                ControllerQueue(title, songs.map { it.toMediaItem() }, index, startPositionMs)
            }

            MusicService.SEARCH -> {
                val queryAndSongId = mediaItems.first().mediaId.removePrefix("${MusicService.SEARCH}/")
                val searchQuery = queryAndSongId.substringBeforeLast('/', "")
                val songId = queryAndSongId.substringAfterLast('/', "")
                if (searchQuery.isEmpty() || songId.isEmpty()) return@future defaultResult
                val items = searchSongs(searchQuery).map { it.toMediaItem() }
                val index = items.indexOfFirst { it.mediaId == songId }
                ControllerQueue(searchQueueTitle(searchQuery), items, if (index > 0) index else 0, C.TIME_UNSET)
            }

            else -> return@future defaultResult
        }

        val added = queues.addControllerQueue(queue.title, queue.items.map { it.metadata }, queue.startIndex)
        MediaItemsWithStartPosition(added?.toMediaItems() ?: queue.items, queue.startIndex, queue.startPositionMs)
    }

    private class ControllerQueue(
        val title: String,
        val items: List<MediaItem>,
        val startIndex: Int,
        val startPositionMs: Long,
    )

    private suspend fun playlistTitle(playlistId: String): String? = when (playlistId) {
        PlaylistEntity.LIKED_PLAYLIST_ID -> context.getString(R.string.liked_songs)
        PlaylistEntity.DOWNLOADED_PLAYLIST_ID -> context.getString(R.string.downloaded_songs)
        else -> database.playlist(playlistId).first()?.playlist?.name
    }

    private fun searchQueueTitle(query: String) = "${context.getString(R.string.queue_searched_songs_ot)} $query"

    private fun QueueSnapshot.toMediaItems() = playbackEntries().map { it.toMediaItem() }

    private suspend fun playFromSearch(query: String, startPositionMs: Long): MediaItemsWithStartPosition {
        Log.d(TAG, "Play from search: \"$query\"")
        if (query.isBlank()) {
            return queues.loadCurrentQueue() ?: throw IgnoredRequestException("No current queue")
        }
        val items = searchSongs(query).map { it.toMediaItem() }
        if (items.isEmpty()) {
            throw IgnoredRequestException("No songs found")
        }
        val added = queues.addControllerQueue(searchQueueTitle(query), items.map { it.metadata }, 0)
        return MediaItemsWithStartPosition(added?.toMediaItems() ?: items, 0, startPositionMs)
    }

    /** Songs whose title or artist matches [query], as the search of media controllers shows. */
    private suspend fun searchSongs(query: String): List<Song> = combine(
        database.searchSongs(query),
        database.searchArtistSongs(query),
    ) { songs, artistSongs ->
        (songs + artistSongs).distinctBy { it.id }
    }.first()

    private class IgnoredRequestException(message: String) : Exception(message)

    override fun onSearch(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<Void>> {
        Log.d(TAG, "MediaLibrarySessionCallback.onSearch: $query")
        session.notifySearchResultChanged(browser, query, 1, params)
        return Futures.immediateFuture(LibraryResult.ofVoid())
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        Log.d(TAG, "MediaLibrarySessionCallback.onGetSearchResult: $query")
        return scope.future {
            if (query.isEmpty()) {
                return@future LibraryResult.ofItemList(emptyList(), params)
            }

            try {
                val items = searchSongs(query)
                    .map {
                        it.toMediaItem(
                            path = "${MusicService.SEARCH}/$query",
                            isPlayable = true,
                            isBrowsable = true
                        )
                    }
                LibraryResult.ofItemList(items, params)
            } catch (e: Exception) {
                Log.d(TAG, "Could not get search results")
                reportException(e)
                LibraryResult.ofItemList(emptyList(), params)
            }
        }
    }

    private fun drawableUri(@DrawableRes id: Int) = context.drawableUri(id)

    private fun Song.toMediaItem(path: String, isPlayable: Boolean = true, isBrowsable: Boolean = false) =
        MediaItem.Builder()
            .setMediaId("$path/$id")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setSubtitle(artists.joinToString { it.name })
                    .setArtist(artists.joinToString { it.name })
                    .setArtworkUri(song.thumbnailUrl?.toUri())
                    .setIsPlayable(isPlayable)
                    .setIsBrowsable(isBrowsable)
                    .setMediaType(MEDIA_TYPE_MUSIC)
                    .build()
            )
            .build()

    private fun io.github.yuuichi_s.astertune.models.MediaMetadata.toMediaItem(isPlayable: Boolean = true, isBrowsable: Boolean = false) = MediaItem.Builder()
        .setMediaId(id)
        .setUri(id)
        .setCustomCacheKey(id)
        .setTag(this)
        .setMediaMetadata(
           MediaMetadata.Builder()
                .setTitle(title)
                .setSubtitle(artists.joinToString { it.name })
                .setArtist(artists.joinToString { it.name })
                .setArtworkUri(thumbnailUrl?.toUri())
                .setAlbumTitle(album?.title)
                .setIsPlayable(isPlayable)
                .setIsBrowsable(isBrowsable)
                .setMediaType(MEDIA_TYPE_MUSIC)
                .build()
        )
        .build()
}

/** Provides playback queues to the media session. */
interface SessionQueues {
    /** Returns the queues once they have been loaded. */
    suspend fun loadedQueueState(): QueueState

    /**
     * Loads the open queue identified by [queueId] without starting playback.
     *
     * Keeps the current position if the selected song matches the current song,
     * and otherwise uses the saved position. Main thread only.
     *
     * @return The player's songs, or null if the queue is not open or has no songs
     */
    suspend fun loadOpenQueue(queueId: Long): MediaItemsWithStartPosition?

    /**
     * Loads the current queue without starting playback if the player is empty.
     *
     * Main thread only.
     *
     * @return The player's songs, or null if the player is closed or has no songs
     */
    suspend fun loadCurrentQueue(): MediaItemsWithStartPosition?

    /**
     * Creates a queue named [title] or replaces the songs in an existing queue of that name.
     *
     * Moves the queue to the end of the list. It becomes current when the session
     * sets the songs on the player. Main thread only.
     *
     * @param startIndex Index of the song to select
     * @return The queue, or null if [songs] is empty
     */
    suspend fun addControllerQueue(
        title: String,
        songs: List<io.github.yuuichi_s.astertune.models.MediaMetadata?>,
        startIndex: Int,
    ): QueueSnapshot?

    /**
     * Returns the queue to resume, or null if none is available.
     *
     * @param forPlayback Whether to also correct an invalid song index in the open queue
     */
    suspend fun queueToResume(forPlayback: Boolean): MusicService.QueueToResume?
}

internal data class AndroidAutoQueueRow(val id: Long, val title: String, val songCount: Int, val playing: Boolean)

/**
 * Lists open queues newest first, marking the current queue as playing while
 * the player is open.
 */
internal fun androidAutoQueueRows(state: QueueState): List<AndroidAutoQueueRow> = state.queues.asReversed().map { q ->
    AndroidAutoQueueRow(
        id = q.id,
        title = q.title,
        songCount = q.size,
        playing = state.attachment == QueueState.Attachment.ATTACHED && q.id == state.currentQueueId,
    )
}

/** Items that Android Auto shows for the tabs and the queue list. */
class AndroidAutoBrowseItems(private val context: Context) {
    fun tabs(encoded: String?): List<MediaItem> = AndroidAutoTab.decode(encoded).map { tab ->
        val (id, icon, mediaType) = when (tab) {
            AndroidAutoTab.QUEUES -> Triple(MusicService.QUEUE, R.drawable.playlist_play, MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
            AndroidAutoTab.SONGS -> Triple(MusicService.SONG, R.drawable.music_note, MediaMetadata.MEDIA_TYPE_PLAYLIST)
            AndroidAutoTab.ARTISTS -> Triple(MusicService.ARTIST, R.drawable.artist, MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS)
            AndroidAutoTab.ALBUMS -> Triple(MusicService.ALBUM, R.drawable.album, MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS)
            AndroidAutoTab.PLAYLISTS -> Triple(MusicService.PLAYLIST, R.drawable.queue_music, MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
        }
        browsableMediaItem(id, context.getString(tab.titleId), null, context.drawableUri(icon), mediaType)
    }

    fun queues(state: QueueState): List<MediaItem> = androidAutoQueueRows(state).map { row ->
        val songCount = context.resources.getQuantityString(R.plurals.n_song, row.songCount, row.songCount)
        MediaItem.Builder()
            .setMediaId("${MusicService.QUEUE}/${row.id}")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(row.title)
                    .setSubtitle(
                        if (row.playing) context.getString(R.string.android_auto_queue_playing, songCount) else songCount
                    )
                    .setArtworkUri(context.drawableUri(R.drawable.playlist_play))
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST)
                    .build()
            )
            .build()
    }
}

private fun Context.drawableUri(@DrawableRes id: Int) = Uri.Builder()
    .scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
    .authority(resources.getResourcePackageName(id))
    .appendPath(resources.getResourceTypeName(id))
    .appendPath(resources.getResourceEntryName(id))
    .build()

private fun browsableMediaItem(
    id: String,
    title: String,
    subtitle: String?,
    iconUri: Uri?,
    mediaType: Int = MediaMetadata.MEDIA_TYPE_MUSIC
) =
    MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setArtist(subtitle)
                .setArtworkUri(iconUri)
                .setIsPlayable(false)
                .setIsBrowsable(true)
                .setMediaType(mediaType)
                .build()
        )
        .build()
