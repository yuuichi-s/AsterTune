/*
 * Copyright (C) 2025 O⁠ute⁠rTu⁠ne Project
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import android.os.Looper
import android.util.Log
import androidx.media3.common.C
import io.github.yuuichi_s.astertune.BuildConfig
import io.github.yuuichi_s.astertune.constants.QUEUE_DEBUG
import io.github.yuuichi_s.astertune.db.entities.QueueEntity
import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.models.QueueSnapshot
import io.github.yuuichi_s.astertune.models.QueueState
import io.github.yuuichi_s.astertune.playback.QueueCommand.SongRemoval
import io.github.yuuichi_s.astertune.playback.QueueCommand.Start
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.random.Random

/**
 * Holds the open queues and applies each [QueueCommand] to them. Main thread only.
 *
 * Opens at most [maxQueues] of the given queues, keeping the current queue and the newest
 * others. The current queue is the one with `currentQueueId`, or the last queue if none matches.
 *
 * Batches queue changes and player synchronization before publishing to [state], requesting
 * saves through [QueueStore], and calling [onStateChanged]. Closing or unloading can publish
 * further attachment changes afterwards.
 *
 * Creating a controller saves nothing and preserves the [QueueState.attachment] and
 * [QueueState.activeLoad] already in [state].
 *
 * Closing calls [onClosing], marks the player closed, clears the player, and calls [onClosed],
 * in this order.
 *
 * @param reportOffMainThread Called in debug builds with a message when a command is executed
 *     off the main thread
 * @param checkPlayer Called in debug builds after a command that leaves the player matching the
 *     current queue
 */
class QueueController(
    private val host: QueueControllerHost,
    queues: List<QueueSnapshot> = emptyList(),
    private var maxQueues: Int,
    minFirstQueueIndex: Int = 0,
    storedQueuesLoaded: Boolean = false,
    private val random: Random = Random,
    currentQueueId: Long? = null,
    private val state: MutableStateFlow<QueueState> = MutableStateFlow(QueueState()),
    private val onStateChanged: () -> Unit = {},
    private val reportOffMainThread: (String) -> Unit = {},
    private val checkPlayer: () -> Unit = {},
    private val onClosing: () -> Unit = {},
    private val onClosed: () -> Unit = {},
) {
    private val TAG = QueueController::class.simpleName.toString()

    private val playerSync = PlayerSync(host)

    /** Open queues, oldest first, and the current queue, including changes of a command in progress. */
    var queueState = QueueState(attachment = state.value.attachment, activeLoad = state.value.activeLoad)
        private set

    private val store = QueueStore(host, storedQueuesLoaded, queueState)

    // Base index for renumbering and saving queues.
    private var firstQueueIndex = 0

    private var batchDepth = 0

    // Saves requested inside a batch.
    private val pendingSaves = mutableListOf<(QueueState) -> Unit>()

    private var lastLoadId = 0L

    private var lastReloadId = 0L

    // ID of the reload whose result applies, or 0 for none.
    private var latestReloadId = 0L

    init {
        openQueues(queues, maxQueues, minFirstQueueIndex, storedQueuesLoaded, currentQueueId)
    }

    fun queue(id: Long): QueueSnapshot? = queueState.queue(id)

    /** Starts a reload of the open queues and returns its ID. */
    fun startReload(): Long {
        latestReloadId = ++lastReloadId
        return latestReloadId
    }

    /** Whether [reloadId] is the last reload started, and [endReloads] was not called after it. */
    fun isLatestReload(reloadId: Long) = reloadId == latestReloadId

    /** Ignores the results of the reloads started so far. */
    fun endReloads() {
        latestReloadId = 0L
    }

    fun <R> execute(command: QueueCommand<R>): R {
        if (BuildConfig.DEBUG && Looper.myLooper() != Looper.getMainLooper()) {
            reportOffMainThread("${command::class.simpleName} on ${Thread.currentThread().name}")
        }

        // The session sets the songs of a controller queue on the player after the command.
        // A player event, and a load started while handling one, can arrive during another
        // command's write to the player, so they do not write.
        val syncChanges = command !is QueueCommand.AddControllerQueue &&
                command !is QueueCommand.StartLoad &&
                !command.isPlayerEvent()
        val result = batch {
            writeToPlayerAfter(syncChanges) { handle(command) }
        }

        if (BuildConfig.DEBUG && leavesPlayerMatching(command, result)) {
            checkPlayer()
        }
        afterCommand(command, result)
        return result
    }

    /**
     * Whether the player matches the current queue after [command] returns [result]. It does not
     * when the session sets songs next, when the command closes the player, or when the command
     * did not write to the player.
     */
    private fun leavesPlayerMatching(command: QueueCommand<*>, result: Any?): Boolean = when (command) {
        is QueueCommand.AddControllerQueue, is QueueCommand.SelectQueueOfEntries -> false
        is QueueCommand.PlaybackStopped, is QueueCommand.SongTransition -> false
        is QueueCommand.StartLoad -> false
        is QueueCommand.ClosePlayer, is QueueCommand.Unload, is QueueCommand.RestoreClosed -> false
        is QueueCommand.SaveBeforeReload -> false
        is QueueCommand.LoadIntoEmptyPlayer -> result != null
        is QueueCommand.PlayQueue -> (result as QueueCommand.PlayQueueResult).applied
        is QueueCommand.OpenStoredQueues -> (result as QueueCommand.StoredQueuesResult).playerLoaded
        is QueueCommand.ReopenQueues -> result == true
        is QueueCommand.AppendSongs, is QueueCommand.ContinueQueue -> result == true
        is QueueCommand.DeleteQueue -> result != true
        is QueueCommand.RemoveSong -> result != SongRemoval.CLOSE_PLAYER
        else -> true
    }

    /** After the state of [command] is written, closes the player or ends its closed state if [command] needs it. */
    private fun afterCommand(command: QueueCommand<*>, result: Any?) {
        when (command) {
            is QueueCommand.ClosePlayer -> finishClosing()
            is QueueCommand.DeleteQueue -> if (result == true) finishClosing()
            is QueueCommand.RemoveSong -> if (result == SongRemoval.CLOSE_PLAYER) finishClosing()
            is QueueCommand.OpenStoredQueues -> if ((result as QueueCommand.StoredQueuesResult).closePlayer) {
                val closing = QueueCommand.Closing(
                    songId = command.player.songId,
                    positionMs = command.player.positionMs,
                    saveQueues = queueState.attachment == QueueState.Attachment.ATTACHED,
                )
                execute(QueueCommand.ClosePlayer(closing))
                saveNoCurrentQueue()
            }

            is QueueCommand.SongTransition -> if ((result as QueueCommand.SongTransitionResult).endsClosed) {
                endClosed()
            }

            is QueueCommand.Unload -> {
                endReloads()
                if (queueState.attachment == QueueState.Attachment.ATTACHED) {
                    setAttachment(QueueState.Attachment.UNLOADED)
                }
            }

            else -> {}
        }
    }

    private fun finishClosing() {
        onClosing()
        setAttachment(QueueState.Attachment.DISMISSED)
        host.clearMediaItems()
        onClosed()
    }

    private fun endClosed() {
        if (queueState.attachment == QueueState.Attachment.DISMISSED) {
            setAttachment(QueueState.Attachment.ATTACHED)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <R> handle(command: QueueCommand<R>): R = when (command) {
        is QueueCommand.AddControllerQueue -> {
            val queue = addQueue(
                command.title,
                command.songs,
                shuffled = false,
                replace = true,
                delta = false,
                startIndex = command.startIndex
            )
            queue?.let { moveQueueToEnd(it.id) }
            queue
        }

        is QueueCommand.AddToCurrentQueue -> {
            val queue = queueState.currentQueue
            if (queue != null) {
                addSongsToQueue(queue.id, command.index, command.songs)
            }
            queue != null
        }

        is QueueCommand.AddToQueueByName -> {
            // Adding to an open queue already loads it.
            val open = queueState.queues.any { it.title == command.queueName }
            val queue = addQueue(command.queueName, command.songs, forceInsert = true, delta = false)
            if (!open) {
                queue?.let { setCurrQueue(it.id) }
            }
            Unit
        }

        is QueueCommand.AppendSongs -> {
            val queue = loadQueue(command.loadId)
            val knownIds = HashSet(command.knownIds)
            queue?.entries?.forEach { knownIds.add(it.song.id) }
            val newSongs = command.songs.filter { knownIds.add(it.id) }
            if (queue != null && newSongs.isNotEmpty()) {
                addSongsToQueue(queue.id, Int.MAX_VALUE, newSongs)
            }
            queue != null && newSongs.isNotEmpty()
        }

        is QueueCommand.ClosePlayer -> saveForClosing(command.closing)

        is QueueCommand.ContinueQueue -> {
            val queue = loadQueue(command.loadId)
            if (queue != null) {
                setPlaylistId(queue.id, command.playlistId)
                command.songs?.let { addSongsToQueue(queue.id, Int.MAX_VALUE, it) }
            }
            queue != null
        }

        is QueueCommand.DeleteQueue -> {
            val before = queueState
            if (before.queue(command.queueId) == null) {
                false
            } else {
                deleteQueue(command.queueId)
                val currentRemoved = before.currentQueueId == command.queueId ||
                        queueState.queues.isEmpty()
                currentRemoved && loadNewCurrentQueue(command.closing, command.start)
            }
        }

        is QueueCommand.LoadCurrentQueue -> {
            setCurrQueue(command.start.shouldResume())
            Unit
        }

        is QueueCommand.LoadIntoEmptyPlayer -> {
            val queue = queueState.currentQueue
            if (queueState.attachment != QueueState.Attachment.ATTACHED || host.mediaItemCount > 0 ||
                queue == null || queue.entries.isEmpty()
            ) {
                null
            } else {
                setCurrQueue(queue.id, shouldResume = false)
                queue.id
            }
        }

        is QueueCommand.LoadQueue -> {
            val open = queue(command.queueId) != null
            if (open) {
                setCurrQueue(command.queueId, command.start.shouldResume())
            }
            open
        }

        is QueueCommand.MoveQueue -> move(command.fromIndex, command.toIndex)

        is QueueCommand.OpenStoredQueues -> if (!isLatestReload(command.reloadId)) {
            QueueCommand.StoredQueuesResult(applied = false, closePlayer = false, playerLoaded = false)
        } else {
            val previousQueue = queueState.currentQueue
                ?.takeIf { queueState.attachment == QueueState.Attachment.ATTACHED }
            val playerQueueId = previousQueue?.takeIf { playerHasSongsOf(it) }?.id
            var playerLoaded = openQueues(
                command.queues,
                command.maxQueues,
                command.firstQueueIndex,
                storedQueuesLoaded = true,
                command.currentQueueId,
                command.player,
            )
            saveQueueSongs(command.repairedIds)
            var closePlayer = false
            if (previousQueue != null && previousQueue.id != command.currentQueueId) {
                if (command.currentQueueId == null) {
                    closePlayer = true
                } else if (playerQueueId != null) {
                    setCurrQueue()
                    playerLoaded = true
                } else {
                    saveCurrentQueueId()
                }
            } else if (playerQueueId != null) {
                val current = queueState.currentQueue
                if (current != null && current.id == playerQueueId) {
                    setCurrQueue(current.id, shouldResume = true, writeDifferences = true)
                    playerLoaded = true
                }
            }
            QueueCommand.StoredQueuesResult(applied = true, closePlayer, playerLoaded)
        }

        is QueueCommand.MoveSong -> {
            val index = queueState.currentQueue?.playbackIndexOf(command.entryId)
            if (index != null) {
                moveSong(index, command.toIndex)
            }
            index != null
        }

        is QueueCommand.PlayQueue -> {
            if (!QueueReducer.appliesLoadResult(queueState, command.loadId)) {
                QueueCommand.PlayQueueResult(applied = false, queue = null)
            } else {
                val loadQueueId = queueState.activeLoad?.queueId
                var queue: QueueSnapshot? = null
                if (command.songs.isNotEmpty()) {
                    if (loadQueueId != null &&
                        queueState.queues.none { it.id != loadQueueId && it.title == command.title }) {

                        renameQueue(loadQueueId, command.title)
                    }

                    queue = addQueue(
                        command.title,
                        command.songs,
                        shuffled = command.shuffled,
                        startIndex = command.startIndex,
                        replace = command.replace,
                        continuationEndpoint = command.continuationEndpoint
                    )
                    setCurrQueue(queue?.id, command.start.shouldResume())
                    if (queue != null) {
                        if (loadQueueId != null && loadQueueId != queue.id) {
                            deleteQueue(loadQueueId)
                        }
                        setActiveLoad(QueueState.ActiveLoad(command.loadId, queue.id))
                    }
                }
                QueueCommand.PlayQueueResult(applied = true, queue = queue)
            }
        }

        is QueueCommand.RemoveSong -> {
            val queue = queueState.currentQueue
            val index = queue?.playbackIndexOf(command.entryId)?.takeIf { command.playerHoldsEntry }
            when {
                queue == null || index == null -> SongRemoval.NOT_REMOVED
                !removeSong(queue.id, index) -> SongRemoval.NOT_REMOVED
                queue(queue.id) != null -> SongRemoval.REMOVED
                loadNewCurrentQueue(command.closing, command.start) -> SongRemoval.CLOSE_PLAYER
                else -> SongRemoval.QUEUE_REMOVED
            }
        }

        is QueueCommand.PlaybackStopped -> recordSongPosition(command.songId, command.positionMs)

        is QueueCommand.RenameQueue -> renameQueue(command.queueId, command.name)

        is QueueCommand.ReplaceEditedSong -> {
            val changed = QueueReducer.replaceSong(queueState, command.song)
            if (changed != queueState) {
                replace(changed)
            }
            Unit
        }

        is QueueCommand.ReopenQueues -> if (!isLatestReload(command.reloadId)) {
            null
        } else {
            openQueues(
                queueState.queues,
                command.maxQueues,
                firstQueueIndex,
                store.storedQueuesLoaded,
                queueState.currentQueueId,
                command.player,
            )
        }

        is QueueCommand.RepairPosition -> repairPosition(command.queueId)

        is QueueCommand.Reshuffle -> {
            shuffle(queueState.currentQueueId, command.preserveCurrent)
            setCurrQueue()
            Unit
        }

        is QueueCommand.RestoreClosed -> setAttachment(QueueState.Attachment.DISMISSED)

        is QueueCommand.SaveBeforeReload -> {
            if (queueState.attachment == QueueState.Attachment.ATTACHED) {
                recordSongPosition(command.songId, command.positionMs)
                saveCurrentQueue()
            }
            Unit
        }

        is QueueCommand.SelectQueueOfEntries -> {
            val queue = queueState.queues.firstOrNull { q ->
                q.playbackEntries().map { it.entryId } == command.entryIds
            }
            queue?.let {
                makeCurrent(it.id)
                queue(it.id)
            }
        }

        is QueueCommand.SelectSong -> {
            if (queue(command.queueId) != null) {
                selectSong(command.queueId, command.index)
                setCurrQueue(command.queueId, command.start.shouldResume())
            }
            Unit
        }

        is QueueCommand.SongTransition -> onSongTransition(command)

        is QueueCommand.StartLoad -> {
            val id = ++lastLoadId
            setActiveLoad(QueueState.ActiveLoad(id, command.queueId))
            id
        }

        is QueueCommand.ToggleShuffle -> {
            setCurrQueuePosIndex(command.playerIndex)
            val queue = queueState.currentQueue
            if (queue != null) {
                if (!queue.shuffled) {
                    shuffle(queue.id)
                } else {
                    unShuffle(queue.id)
                }
                setCurrQueue(Start.KEEP_PLAYING.shouldResume())
            }
            queue != null
        }

        is QueueCommand.Unload -> saveForClosing(command.closing)
    } as R

    /**
     * Call after the current queue has been removed. Loads the new current queue into the
     * player as [start] says, or saves what [closing] says if there is none.
     *
     * @return Whether the player has to be closed
     */
    private fun loadNewCurrentQueue(closing: QueueCommand.Closing, start: Start): Boolean {
        if (queueState.currentQueue != null) {
            setCurrQueue(start.shouldResume())
            return false
        }
        saveForClosing(closing)
        return true
    }

    /**
     * Does what [QueueCommand.ReopenQueues] does with [queues] instead of the open queues.
     *
     * @return Whether a queue was loaded into the player
     */
    private fun openQueues(
        queues: List<QueueSnapshot>,
        maxQueues: Int,
        minFirstQueueIndex: Int,
        storedQueuesLoaded: Boolean,
        currentQueueId: Long?,
        player: QueueCommand.PlayerPosition,
    ): Boolean {
        openQueues(queues, maxQueues, minFirstQueueIndex, storedQueuesLoaded, currentQueueId)
        val closed = queueState.attachment == QueueState.Attachment.DISMISSED
        val playerHoldsOpenQueue = closed && selectQueueInPlayer()
        recordSongPosition(player.songId, player.positionMs)
        if (closed && !playerHoldsOpenQueue) return false

        setAttachment(QueueState.Attachment.ATTACHED)
        if (playerHoldsOpenQueue) {
            setCurrQueuePosIndex(player.index)
            setCurrQueue()
        }
        return playerHoldsOpenQueue
    }

    private fun Start.shouldResume() = this != Start.BEGINNING

    private fun QueueCommand<*>.isPlayerEvent() =
        this is QueueCommand.PlaybackStopped || this is QueueCommand.SongTransition

    /** The queue a result of the load [loadId] goes to, or null if the result does not apply. */
    private fun loadQueue(loadId: Long): QueueSnapshot? {
        val state = queueState
        if (!QueueReducer.appliesLoadResult(state, loadId)) {
            return null
        }

        return state.activeLoad?.queueId?.let { state.queue(it) }
    }

    private fun QueueSnapshot.playbackIndexOf(entryId: Long): Int? =
        playbackEntries().indexOfFirst { it.entryId == entryId }.takeIf { it >= 0 }

    private fun saveForClosing(closing: QueueCommand.Closing) {
        setActiveLoad(null)
        recordSongPosition(closing.songId, closing.positionMs)
        if (closing.saveQueues) {
            saveAllQueues()
        }
    }

    /**
     * Replaces the open queues with at most [maxQueues] of [queues]. Songs of a queue that is
     * already open keep their entry IDs, as [QueueReducer.keepEntryIds] matches them.
     *
     * Writes nothing to the database, so changes made before this call inside a [batch] are not
     * saved.
     *
     * @param queues Queues, oldest first
     */
    private fun openQueues(
        queues: List<QueueSnapshot>,
        maxQueues: Int,
        minFirstQueueIndex: Int,
        storedQueuesLoaded: Boolean,
        currentQueueId: Long?,
    ) {
        this.maxQueues = if (maxQueues < 0) 1 else maxQueues
        val kept = QueueReducer.keepEntryIds(queueState, queues)
        val opened = QueueReducer.openQueues(kept, this.maxQueues, minFirstQueueIndex, currentQueueId)
        firstQueueIndex = opened.firstQueueIndex
        store.assumeSaved(
            opened.state.copy(attachment = queueState.attachment, activeLoad = queueState.activeLoad),
            storedQueuesLoaded,
        )
        replace(opened.state)
    }

    /**
     * Makes [new] the open queues and, outside a [batch], writes them to [state]. Each queue
     * equal to the one with its ID in [state] is replaced by that one. Keeps the
     * [QueueState.attachment] and [QueueState.activeLoad], which only [setAttachment] and
     * [setActiveLoad] change.
     */
    private fun replace(new: QueueState) {
        val previous = state.value.queues.associateBy { it.id }
        val queues = new.queues.map { q -> previous[q.id]?.takeIf { it == q } ?: q }
        queueState = QueueState(queues, new.currentQueueId, queueState.attachment, queueState.activeLoad)
        if (batchDepth == 0) {
            publish()
        }
    }

    /** Changes the [QueueState.attachment] as [replace] changes the open queues. */
    private fun setAttachment(attachment: QueueState.Attachment) {
        if (queueState.attachment == attachment) return
        queueState = queueState.copy(attachment = attachment)
        if (batchDepth == 0) {
            publish()
        }
    }

    /** Changes the [QueueState.activeLoad] as [replace] changes the open queues. */
    private fun setActiveLoad(load: QueueState.ActiveLoad?) {
        if (queueState.activeLoad == load) return
        queueState = queueState.copy(activeLoad = load)
        if (batchDepth == 0) {
            publish()
        }
    }

    /**
     * Runs [block] and writes the open queues to [state] once when the outermost call ends,
     * instead of at each change.
     */
    private fun <T> batch(block: () -> T): T {
        batchDepth++
        try {
            return block()
        } finally {
            batchDepth--
            if (batchDepth == 0) {
                publish()
            }
        }
    }

    private fun publish() {
        state.value = queueState
        store.saveChanges(queueState)
        val saves = pendingSaves.toList()
        pendingSaves.clear()
        saves.forEach { it(queueState) }
        onStateChanged()
    }

    /**
     * Runs [save] with the open queues now. Inside a [batch], runs it when the outermost call
     * ends, after saving the changes.
     */
    private fun requestSave(save: (QueueState) -> Unit) {
        if (batchDepth == 0) {
            save(queueState)
        } else {
            pendingSaves += save
        }
    }

    private inline fun update(id: Long, change: (QueueSnapshot) -> QueueSnapshot) {
        val q = queueState.queue(id) ?: return
        val changed = change(q)
        replace(queueState.copy(queues = queueState.queues.map { if (it.id == id) changed else it }))
    }

    private fun queueWithId(id: Long) = queueState.queues.first { it.id == id }

    private fun moveQueueToEnd(queueId: Long) {
        val index = queueState.queues.indexOfFirst { it.id == queueId }
        if (index < 0) return
        move(index, queueState.queues.lastIndex)
    }

    private fun makeCurrent(queueId: Long) {
        if (queueState.queue(queueId) == null || queueState.currentQueueId == queueId) {
            return
        }

        replace(queueState.copy(currentQueueId = queueId))
    }

    private fun bubbleUp(id: Long) {
        if (queueState.queue(id) == null) {
            Log.w(TAG, "Bubble up index out of bounds")
            return
        }

        replace(QueueReducer.selectQueue(queueState, id, firstQueueIndex))
        saveAllQueues()
        saveCurrentQueueId()
    }

    /**
     * Adds songs to a queue identified by [title].
     *
     * For a non-empty [mediaList], applies the first matching case of [QueueReducer.addQueueCase]:
     * 1. No matching queue: creates a queue with the supplied songs.
     * 2. [replace] is true: replaces the matching queue's contents and turns shuffle off
     *    unless [shuffled] is true.
     * 3. [forceInsert] is false, every input song ID exists, and the sizes match:
     *    keeps the songs and updates the selected song.
     * 4. [delta] is true: adds songs whose IDs are absent to the end of the playback order and
     *    updates the selected song.
     * 5. Otherwise: appends to the matching queue.
     *
     * Appending loads the matching queue into the player and preserves the selected song
     * unless [shuffled] is true.
     * Creating a queue at the queue limit removes the oldest queue other than the current one.
     * If the current queue is the only queue, it is removed and the new queue becomes current.
     *
     * @param title Title used to find an existing queue
     * @param mediaList Songs to add. Null entries are not added.
     * @param shuffled Whether to reshuffle the affected queue and select its first shuffled song
     * @param forceInsert Whether to bypass case 3. [delta] still controls whether existing
     *     song IDs are added again.
     * @param replace Whether to replace the matching queue's contents, overriding [forceInsert]
     *     and [delta]
     * @param delta Whether to add only missing song IDs when neither replacement nor case 3 applies
     * @param continuationEndpoint Video ID used as the radio seed, or null for no continuation
     * @param startIndex Initial position when creating or replacing a queue. In cases 3 and 4,
     *     selects the song identified by [mediaList] at this index, if found. Ignored when
     *     appending. [shuffled] overrides the selection.
     * @return The new queue or the queue matching [title], or null for an empty [mediaList]
     */
    private fun addQueue(
        title: String,
        mediaList: List<MediaMetadata?>,
        shuffled: Boolean = false,
        forceInsert: Boolean = false,
        replace: Boolean = false,
        delta: Boolean = true,
        continuationEndpoint: String? = null,
        startIndex: Int = 0
    ): QueueSnapshot? {
        if (QUEUE_DEBUG)
            Log.d(
                TAG,
                "Adding to queue \"$title\". medialist size = ${mediaList.size}. forceInsert/replace/delta/startIndex = $forceInsert/$replace/$delta/$startIndex"
            )

        val case = QueueReducer.addQueueCase(queueState, title, mediaList, forceInsert, replace, delta)
            ?: return null

        return when (case) {
            AddQueueCase.New -> addNewQueue(title, mediaList, shuffled, continuationEndpoint, startIndex)
            is AddQueueCase.Replace -> {
                if (QUEUE_DEBUG)
                    Log.d(TAG, "Adding to queue: Replacing all queue items")
                val match = case.queueId
                update(match) { QueueReducer.replaceSongs(it, mediaList, startIndex) }
                if (shuffled) {
                    shuffle(match, false)
                }
                update(match) { QueueReducer.withPlaylistId(it, continuationEndpoint) }
                queue(match)
            }
            is AddQueueCase.SelectOnly -> {
                if (QUEUE_DEBUG)
                    Log.d(TAG, "Adding to queue: jump only")
                val match = case.queueId
                update(match) { QueueReducer.selectListedSong(it, mediaList, startIndex) }
                if (shuffled) {
                    shuffle(match, false)
                }
                update(match) { QueueReducer.withPlaylistId(it, continuationEndpoint) }
                queue(match)
            }
            is AddQueueCase.AddMissing -> {
                if (QUEUE_DEBUG)
                    Log.d(TAG, "Adding to queue: delta additive")
                val match = case.queueId
                update(match) { QueueReducer.addMissingSongs(it, mediaList, startIndex) }
                if (shuffled) {
                    shuffle(match, false)
                }
                update(match) { QueueReducer.withPlaylistId(it, continuationEndpoint) }
                queue(match)
            }
            is AddQueueCase.Append -> {
                if (QUEUE_DEBUG)  Log.d(TAG, "Adding to queue: additive")

                val match = case.queueId
                addSongsToQueue(match, Int.MAX_VALUE, mediaList.filterNotNull())
                if (shuffled) {
                    shuffle(match, false)
                }
                update(match) { QueueReducer.withPlaylistId(it, continuationEndpoint) }
                queue(match)
            }
        }
    }

    /**
     * Case 1 of [addQueue]. Removes a queue first at the queue limit. If that was the current
     * queue, the new queue becomes current.
     */
    private fun addNewQueue(
        title: String,
        mediaList: List<MediaMetadata?>,
        shuffled: Boolean,
        continuationEndpoint: String?,
        startIndex: Int,
    ): QueueSnapshot {
        val toRemove = QueueReducer.queueToRemoveAtLimit(queueState, maxQueues)
        val currentRemoved = toRemove != null && toRemove == queueState.currentQueueId
        if (toRemove != null) {
            deleteQueue(toRemove)
        }

        val id = QueueEntity.generateQueueId()
        replace(
            QueueReducer.newQueue(queueState, id, title, mediaList, startIndex, continuationEndpoint, firstQueueIndex)
        )
        if (shuffled) {
            shuffle(id, false)
        }

        if (currentRemoved) {
            replace(QueueReducer.selectIfNoCurrent(queueState, id))
        }
        return queueWithId(id)
    }

    /**
     * Adds songs to a queue and loads it into the player. Does nothing if the queue is not open.
     *
     * @param pos Insertion index in playback order, clamped to the queue bounds
     */
    private fun addSongsToQueue(
        queueId: Long,
        pos: Int,
        mediaList: List<MediaMetadata>,
    ) {
        val q = queue(queueId) ?: return
        if (QUEUE_DEBUG) Log.d(TAG, "Inserting at position: ${pos.coerceIn(0, q.size)}")
        update(queueId) { QueueReducer.addSongs(it, pos, mediaList) }

        setCurrQueue(queueId, false, writeDifferences = true)
    }

    /**
     * Removes a song from a queue. Removing the last song deletes the queue as [deleteQueue] does.
     * Does nothing if the queue is not open.
     *
     * @param index Song index in playback order
     */
    private fun removeSong(queueId: Long, index: Int): Boolean {
        val currentMediaItemIndex = host.currentMediaItemIndex
        if (queue(queueId) == null) return false

        repairPosition(queueId)
        val item = queueWithId(queueId)
        if (QUEUE_DEBUG && item.shuffled) {
            Log.d(TAG, "Trying remove song at index: $index")
        }

        val before = queueState
        val removal = QueueReducer.removeSong(before, item, index, currentMediaItemIndex)
        if (removal.queue.entries.isEmpty()) {
            commitDeletion(queueId, before, removal.state)
            return removal.removed
        }

        replace(removal.state)
        return removal.removed
    }

    /**
     * Deletes a queue. If it is the current queue, the queue above it becomes current, or no
     * queue if there is none above. Leaves the player unchanged.
     */
    private fun deleteQueue(queueId: Long) {
        val before = queueState
        commitDeletion(queueId, before, QueueReducer.deleteQueue(before, queueId))
    }

    /** Makes the open queues [after], which is [before] without the queue with [id]. */
    private fun commitDeletion(id: Long, before: QueueState, after: QueueState) {
        val title = before.queue(id)?.title
        if (QUEUE_DEBUG)
            Log.d(TAG, "DELETING QUEUE $title")

        if (title == null) {
            Log.w(TAG, "Cannot find queue to delete: $id")
            return
        }
        replace(after)
    }

    /**
     * Un-shuffles a queue and moves it to the end of the queue list.
     *
     * @throws NoSuchElementException if the queue is not open
     */
    private fun unShuffle(queueId: Long) {
        val item = queueWithId(queueId)
        if (item.shuffled) {
            if (QUEUE_DEBUG)
                Log.d(TAG, "Un-shuffling queue ${item.title}")

            update(queueId) { QueueReducer.unShuffle(it) }
        }
        bubbleUp(queueId)
    }

    /**
     * Shuffles a queue, enables shuffle mode, and moves the queue to the end of the queue list.
     * Does nothing if the queue is not open.
     *
     * @param preserveCurrent Whether to keep the selected song first. False selects the first
     *     shuffled song and resets its saved playback position.
     */
    private fun shuffle(
        queueId: Long?,
        preserveCurrent: Boolean = true,
    ) {
        val item = queueId?.let { queue(it) } ?: return
        if (QUEUE_DEBUG)
            Log.d(TAG, "Shuffling queue ${item.title}")

        update(item.id) { QueueReducer.shuffle(it, preserveCurrent, random) }
        bubbleUp(item.id)
    }

    /** Moves a queue in the queue list and saves the order. */
    private fun move(fromIndex: Int, toIndex: Int) {
        replace(QueueReducer.moveQueue(queueState, fromIndex, toIndex, firstQueueIndex))
        saveAllQueues()
    }

    /**
     * Moves a song in the current queue. The selected entry stays selected.
     *
     * @param fromIndex Song index in playback order
     * @param toIndex Destination index in playback order
     */
    private fun moveSong(fromIndex: Int, toIndex: Int) {
        val queueId = queueState.currentQueueId ?: return
        // An invalid selection turns shuffle off before the move.
        repairPosition(queueId)
        update(queueId) { QueueReducer.moveSong(it, fromIndex, toIndex) }

        if (QUEUE_DEBUG)
            Log.d(TAG, "Moved item from $fromIndex to $toIndex")
    }

    /**
     * Selects an open queue matching all player song IDs in playback order.
     * Prefers the current queue. A changed selection moves the queue to the end.
     * Saves the order when persistence is enabled. Leaves the player's playlist unchanged.
     *
     * @return Whether a matching queue was found
     */
    private fun selectQueueInPlayer(): Boolean {
        val playerIds = playerSongIds()
        if (playerIds.isEmpty()) return false
        val selection = QueueReducer.selectQueueOfPlayer(queueState, playerIds, firstQueueIndex)
        if (selection.state != queueState) {
            replace(selection.state)
        }
        if (selection.moved) {
            saveAllQueues()
            saveCurrentQueueId()
        }
        return selection.found
    }

    private fun playerSongIds() = List(host.mediaItemCount) { host.getMediaItemIdAt(it) }

    /** Whether the player's songs are those of [q] in playback order, by song ID. */
    private fun playerHasSongsOf(q: QueueSnapshot): Boolean = q.playbackEntries().map { it.song.id } == playerSongIds()

    /**
     * Applies [transition] as [QueueReducer.songTransition] does, and saves the changed queues.
     */
    private fun onSongTransition(transition: QueueCommand.SongTransition): QueueCommand.SongTransitionResult {
        val change = QueueReducer.songTransition(queueState, transition, ::playerSongIds, firstQueueIndex)
        if (change.state != queueState) {
            replace(change.state)
        }
        if (change.moved) {
            saveAllQueues()
            saveCurrentQueueId()
        }
        return change.result
    }

    private fun renameQueue(queueId: Long, newName: String) {
        val queue = queue(queueId) ?: return
        val oldTitle = queue.title
        replace(QueueReducer.renameQueue(queueState, queueId, newName))

        if (QUEUE_DEBUG)
            Log.d(TAG, "Renamed queue from \"$oldTitle\" to \"$newName\"")
    }

    /** Loads the current queue into the player as the other [setCurrQueue] does. */
    private fun setCurrQueue(shouldResume: Boolean = true) {
        setCurrQueue(queueState.currentQueueId, shouldResume)
    }

    /**
     * Loads a queue into the player. Inside [writeToPlayerAfter], makes the queue current at
     * once and loads it when that call ends.
     *
     * @param queueId ID of the queue to load. Null, a queue that is not open, or an empty queue
     *     clears the player.
     * @param shouldResume Whether to start from the saved position instead of the beginning of
     *     the selected song. A song the player is already playing keeps its position either way.
     * @param writeDifferences Whether to write the songs with [PlayerSync.update] instead of [PlayerSync.load]
     */
    private fun setCurrQueue(queueId: Long?, shouldResume: Boolean = true, writeDifferences: Boolean = false) {
        val item = queueId?.let { queue(it) }
        if (QUEUE_DEBUG)
            Log.d(
                TAG,
                "Loading queue ${item?.title ?: "null"} into player. Shuffle state = ${item?.shuffled}"
            )

        if (item == null || item.entries.isEmpty()) {
            writeToPlayer(PlayerWrite.Clear)
            return
        }

        repairPosition(item.id)
        val q = queueWithId(item.id)
        replace(queueState.copy(currentQueueId = q.id))
        writeToPlayer(PlayerWrite.Load(q.id, shouldResume, writeDifferences))
    }

    /** A write to the player asked for by [setCurrQueue]. */
    private sealed interface PlayerWrite {
        data object Clear : PlayerWrite
        data class Load(val queueId: Long, val shouldResume: Boolean, val writeDifferences: Boolean) : PlayerWrite
    }

    private var deferringPlayerWrites = false

    private var pendingPlayerWrite: PlayerWrite? = null

    private fun writeToPlayer(write: PlayerWrite) {
        if (deferringPlayerWrites) {
            pendingPlayerWrite = write
        } else {
            write(write)
        }
    }

    private fun write(write: PlayerWrite) {
        when (write) {
            PlayerWrite.Clear -> playerSync.clear()
            is PlayerWrite.Load -> {
                val q = queue(write.queueId) ?: return
                val queuePos = q.currentPlaybackPos ?: 0
                val lastSongPos = if (write.shouldResume) q.lastSongPos else C.TIME_UNSET
                val mediaItems = q.playbackEntries()

                if (QUEUE_DEBUG)
                    Log.d(
                        TAG, "Setting current queue. in bounds: ${queuePos >= 0 && queuePos < mediaItems.size}, " +
                                "queuePos: $queuePos, real queuePos: ${q.queuePos}, lastSongPos: $lastSongPos" +
                                "ids: ${host.currentSongId}, ${mediaItems[queuePos].song.id}"
                    )

                if (write.writeDifferences) {
                    playerSync.update(mediaItems, queuePos, lastSongPos)
                } else {
                    playerSync.load(mediaItems, queuePos, lastSongPos)
                }

                bubbleUp(q.id)
                endClosed()
            }
        }
    }

    /**
     * Runs [block], then applies a deferred player write or synchronizes changes when needed.
     * - If [setCurrQueue] was called in [block], writes as the last call asked.
     * - Otherwise, if the player held the entries of the current queue before [block] and that
     *   queue is still current, writes the changes to its entries as [PlayerSync.sync] does.
     *
     * A call made inside [block] only runs its own block.
     *
     * @param syncChanges Whether to write the changes in the second case
     */
    private fun <T> writeToPlayerAfter(syncChanges: Boolean, block: () -> T): T {
        if (deferringPlayerWrites) return block()

        val currentBefore = queueState.currentQueue
        val playerHeldCurrent = syncChanges && currentBefore != null && playerHolds(currentBefore)
        val result: T
        val write: PlayerWrite?
        deferringPlayerWrites = true
        try {
            result = block()
        } finally {
            deferringPlayerWrites = false
            write = pendingPlayerWrite
            pendingPlayerWrite = null
        }

        if (write != null) {
            write(write)
        } else if (playerHeldCurrent) {
            queueState.currentQueue
                ?.takeIf { it.id == currentBefore.id }
                ?.let { playerSync.sync(it.playbackEntries()) }
        }
        return result
    }

    /** Whether the player holds the entries of [q] in playback order. */
    private fun playerHolds(q: QueueSnapshot): Boolean {
        val entries = q.playbackEntries()
        return host.mediaItemCount == entries.size &&
                entries.indices.all { host.getQueueEntryAt(it)?.entryId == entries[it].entryId }
    }

    /** Selects the song at [index] of the current queue. */
    private fun setCurrQueuePosIndex(index: Int) {
        queueState.currentQueueId?.let { selectSong(it, index) }
    }

    /**
     * Selects the song at [index] of a queue. Does not update the player.
     *
     * @param queueId ID of the queue
     * @param index Song index in playback order
     */
    private fun selectSong(queueId: Long, index: Int) {
        update(queueId) { QueueReducer.selectSong(it, index) }
    }

    /**
     * If the position of a queue is outside the queue, selects the first song and turns shuffle
     * off.
     *
     * @return The queue, or null if it is not open
     */
    private fun repairPosition(queueId: Long): QueueSnapshot? {
        update(queueId) { QueueReducer.repairPosition(it) }
        return queue(queueId)
    }

    /**
     * Stores [positionMs] as the resume position of the current queue, if its selected song is
     * [songId].
     */
    private fun recordSongPosition(songId: String?, positionMs: Long) {
        val q = queueState.currentQueue ?: return
        if (songId != null && q.entries.getOrNull(q.queuePos)?.song?.id == songId) {
            update(q.id) { QueueReducer.withLastSongPos(it, positionMs) }
        }
    }

    /**
     * Sets the song ID to continue a queue from.
     *
     * @param playlistId Song ID, or null for no continuation
     */
    private fun setPlaylistId(queueId: Long, playlistId: String?) {
        update(queueId) { QueueReducer.withPlaylistId(it, playlistId) }
    }

    /**
     * Saves the songs and metadata of the open queues whose IDs are in [ids] when persistence
     * is enabled.
     */
    private fun saveQueueSongs(ids: Set<Long>) = requestSave { store.saveQueueSongs(it, ids) }

    /** Saves the metadata of the current queue when persistence is enabled. */
    private fun saveCurrentQueue() {
        queueState.currentQueue?.let { q -> requestSave { store.saveQueue(q) } }
    }

    /** Saves which queue is current when persistence is enabled. */
    private fun saveCurrentQueueId() = requestSave { store.saveCurrentQueueId(it) }

    /** Saves that there is no current queue when persistence is enabled. */
    private fun saveNoCurrentQueue() = requestSave { store.saveNoCurrentQueue() }

    /**
     * Saves the metadata of all open queues when persistence is enabled. Deletes other stored
     * queues, except non-empty queues when the stored queues were loaded.
     */
    private fun saveAllQueues() = requestSave { store.saveAllQueues(it, firstQueueIndex) }
}
