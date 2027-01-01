/*
 * Copyright (C) 2024 z-huang/InnerTune
 * Copyright (C) 2025 O​u​t​er​Tu​ne Project
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import android.util.Log
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM
import androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
import androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.common.Player.STATE_ENDED
import androidx.media3.common.Timeline
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.entities.LyricsEntity
import io.github.yuuichi_s.astertune.db.entities.LyricsEntity.Companion.LYRICS_NOT_FOUND
import io.github.yuuichi_s.astertune.db.entities.LyricsEntity.Companion.uninitializedLyric
import io.github.yuuichi_s.astertune.extensions.currentMetadata
import io.github.yuuichi_s.astertune.extensions.getCurrentQueueIndex
import io.github.yuuichi_s.astertune.extensions.getQueueWindows
import io.github.yuuichi_s.astertune.extensions.metadata
import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.models.QueueState
import io.github.yuuichi_s.astertune.playback.queues.Queue
import io.github.yuuichi_s.astertune.utils.reportException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.akanework.gramophone.logic.utils.LrcUtils
import org.akanework.gramophone.logic.utils.SemanticLyrics

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerConnection(
    binder: MediaControllerViewModel,
    val database: MusicDatabase,
) : Player.Listener {
    val TAG = PlayerConnection::class.simpleName.toString()

    val service = binder.getService()!!
    val queueState = service.queueState
    val player = service.player
    val scope = binder.viewModelScope

    val playbackState = MutableStateFlow(player.playbackState)
    private val playWhenReady = MutableStateFlow(player.playWhenReady)
    val isPlaying = combine(playbackState, playWhenReady) { playbackState, playWhenReady ->
        playWhenReady && playbackState != STATE_ENDED
    }.stateIn(scope, SharingStarted.Lazily, player.playWhenReady && player.playbackState != STATE_ENDED)
    val waitingForNetworkConnection: StateFlow<Boolean> = service.waitingForNetworkConnection.asStateFlow()
    val mediaMetadata = MutableStateFlow(player.currentMetadata)
    val currentSong = mediaMetadata.flatMapLatest {
        database.song(it?.id)
    }
    // Fetching is Service-driven (see MusicService); this only watches the DB row so every
    // collector shares one query and one parse instead of triggering its own fetch.
    val currentLyrics: Flow<SemanticLyrics?> = mediaMetadata.flatMapLatest { mediaMetadata ->
        if (mediaMetadata != null) {
            database.lyrics(mediaMetadata.id).map { dbLyrics -> resolveLyrics(mediaMetadata, dbLyrics) }
        } else {
            flowOf(null)
        }
    }.stateIn(scope, SharingStarted.Lazily, null)

    /**
     * Resolve the display lyrics for a song from its DB row and, when applicable, its local
     * lyric file. Local lyrics win when the local source is preferred; otherwise the stored
     * remote lyrics win and the local file is used only when the row says LYRICS_NOT_FOUND.
     * Parsing runs off the main thread since LRC parsing can be non-trivial for long synced lyrics.
     */
    private suspend fun resolveLyrics(
        mediaMetadata: MediaMetadata,
        dbLyrics: LyricsEntity?
    ): SemanticLyrics? = withContext(Dispatchers.Default) {
        val lyricsHelper = service.lyricsHelper
        val parserOptions = lyricsHelper.getParserOptions()
        val prefLocal = lyricsHelper.isLocalPreferred()
        val localLyrics =
            if (prefLocal || dbLyrics?.lyrics == LYRICS_NOT_FOUND) {
                lyricsHelper.getLocalLyrics(mediaMetadata, parserOptions)
            } else {
                null
            }

        when {
            prefLocal && localLyrics != null -> localLyrics
            dbLyrics == null -> null
            dbLyrics.lyrics == LYRICS_NOT_FOUND -> localLyrics ?: uninitializedLyric
            else -> LrcUtils.parseLyrics(dbLyrics.lyrics, null, parserOptions, null)
        }
    }

    private val currentMediaItemIndex = MutableStateFlow(-1)

    val queueWindows = MutableStateFlow<List<Timeline.Window>>(emptyList())

    var queuePlaylistId = MutableStateFlow<String?>(null)
    val currentWindowIndex = MutableStateFlow(-1)

    /** Whether the current queue is shuffled. */
    val shuffleModeEnabled: StateFlow<Boolean> = queueState
        .map { it.currentQueue?.shuffled == true }
        .stateIn(scope, SharingStarted.Lazily, queueState.value.currentQueue?.shuffled == true)
    val repeatMode = MutableStateFlow(REPEAT_MODE_OFF)

    val canSkipPrevious = MutableStateFlow(true)
    val canSkipNext = MutableStateFlow(true)

    val error = MutableStateFlow<PlaybackException?>(null)

    init {
        player.addListener(this)

        playbackState.value = player.playbackState
        playWhenReady.value = player.playWhenReady
        queuePlaylistId.value = service.queuePlaylistId
        queueWindows.value = player.getQueueWindows()
        currentWindowIndex.value = player.getCurrentQueueIndex()
        currentMediaItemIndex.value = player.currentMediaItemIndex
        repeatMode.value = player.repeatMode

        scope.launch {
            val resumeSong = service.songToShowInEmptyPlayer()
            mediaMetadata.value = player.currentMetadata ?: resumeSong
        }
    }

    /**
     * Requests playback of a queue, with optional [appendLater] loading after the initial queue is set.
     *
     * @see MusicService.playQueue
     */
    fun playQueue(
        queue: Queue,
        shouldResume: Boolean = false,
        replace: Boolean = true,
        isRadio: Boolean = false,
        title: String? = null,
        appendLater: (suspend () -> List<MediaMetadata>)? = null
    ) {
        service.playQueue(
            queue = queue,
            shouldResume = shouldResume,
            replace = replace,
            title = title,
            isRadio = isRadio,
            appendLater = appendLater
        )
    }

    /**
     * Adds the item after the current song, or requests a new queue if none is open.
     *
     * @return a deferred result indicating whether playback in a new queue was requested
     */
    fun enqueueNext(item: MediaItem) = enqueueNext(listOf(item))

    /**
     * Adds items after the current song, or requests a new queue if none is open.
     *
     * @return a deferred result indicating whether playback in a new queue was requested
     */
    fun enqueueNext(items: List<MediaItem>) = service.enqueueNext(items)

    /**
     * Adds the item to the end of the queue, or requests a new queue if none is open.
     *
     * @return a deferred result indicating whether playback in a new queue was requested
     */
    fun enqueueEnd(item: MediaItem) = enqueueEnd(listOf(item))

    /**
     * Adds items to the end of the queue, or requests a new queue if none is open.
     *
     * @return a deferred result indicating whether playback in a new queue was requested
     */
    fun enqueueEnd(items: List<MediaItem>) = service.enqueueEnd(items)

    fun toggleLike() {
        service.toggleLike()
    }

    fun toggleLibrary() {
        service.toggleLibrary()
    }

    override fun onPlaybackStateChanged(state: Int) {
        playbackState.value = state
        error.value = player.playerError
    }

    override fun onPlayWhenReadyChanged(newPlayWhenReady: Boolean, reason: Int) {
        playWhenReady.value = newPlayWhenReady
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        mediaMetadata.value = mediaItem?.metadata
        currentMediaItemIndex.value = player.currentMediaItemIndex
        currentWindowIndex.value = player.getCurrentQueueIndex()
        updateCanSkipPreviousAndNext()
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        val current = player.currentMetadata
        val shown = mediaMetadata.value
        if (current != null && shown != null && current.id == shown.id && !current.hasSameDetails(shown)) {
            mediaMetadata.value = current
        }
        queueWindows.value = player.getQueueWindows()
        queuePlaylistId.value = service.queuePlaylistId
        currentMediaItemIndex.value = player.currentMediaItemIndex
        currentWindowIndex.value = player.getCurrentQueueIndex()
        updateCanSkipPreviousAndNext()
    }

    /**
     * Shuffles the queue
     */
    fun triggerShuffle() {
        service.triggerShuffle()
        updateCanSkipPreviousAndNext()
    }

    override fun onRepeatModeChanged(mode: Int) {
        repeatMode.value = mode
        updateCanSkipPreviousAndNext()
    }

    override fun onPlayerErrorChanged(playbackError: PlaybackException?) {
        if (playbackError != null) {
            reportException(playbackError)
        }
        error.value = playbackError
    }

    private fun updateCanSkipPreviousAndNext() {
        if (!player.currentTimeline.isEmpty) {
            val window = player.currentTimeline.getWindow(player.currentMediaItemIndex, Timeline.Window())
            canSkipPrevious.value = player.isCommandAvailable(COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                    || !window.isLive()
                    || player.isCommandAvailable(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            canSkipNext.value = window.isLive() && window.isDynamic
                    || player.isCommandAvailable(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        } else {
            canSkipPrevious.value = false
            canSkipNext.value = false
        }
    }

    fun dispose() {
        player.removeListener(this)
    }

    fun softKillPlayer() {
        Log.i(TAG, "Stopping player and uninitializing queue")
        service.closePlayer()
    }
}

internal suspend fun SessionQueues.songToShowInEmptyPlayer(): MediaMetadata? {
    val song = queueToResume(forPlayback = false)?.queue?.currentSong()
    return song.takeIf { loadedQueueState().attachment != QueueState.Attachment.DISMISSED }
}
