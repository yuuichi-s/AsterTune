/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import android.os.Looper
import io.github.yuuichi_s.astertune.BuildConfig
import io.github.yuuichi_s.astertune.models.QueueSnapshot
import io.github.yuuichi_s.astertune.models.QueueState
import io.github.yuuichi_s.astertune.playback.QueueCommand.SongRemoval
import io.github.yuuichi_s.astertune.playback.QueueCommand.Start

/**
 * Applies each [QueueCommand] to the board as one [QueueBoard.batch] and returns its result.
 * Writes to the player once after each command, as [QueueBoard.writeToPlayerAfter] does.
 * Main thread only.
 *
 * @param board Board that holds the open queues
 * @param reportOffMainThread Called in debug builds with a message when a command is executed
 *     off the main thread
 * @param checkPlayer Called in debug builds after a command that leaves the player matching the
 *     current queue
 */
class QueueController(
    private val board: QueueBoard,
    private val reportOffMainThread: (String) -> Unit,
    private val checkPlayer: () -> Unit,
) {
    // ID of the last load started. Main thread only.
    private var lastLoadId = 0L

    private var lastReloadId = 0L

    // ID of the reload whose result applies, or 0 for none.
    private var latestReloadId = 0L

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
        val result = board.batch {
            board.writeToPlayerAfter(syncChanges) { handle(board, command) }
        }

        if (BuildConfig.DEBUG && leavesPlayerMatching(command, result)) {
            checkPlayer()
        }
        return result
    }

    /**
     * Whether the player matches the current queue after [command] returns [result]. It does not
     * when the session sets songs next, when [result] tells the caller to close the player, or
     * when the command did not write to the player.
     */
    private fun leavesPlayerMatching(command: QueueCommand<*>, result: Any?): Boolean = when (command) {
        is QueueCommand.AddControllerQueue, is QueueCommand.SelectQueueOfEntries -> false
        is QueueCommand.PlaybackStopped, is QueueCommand.SongTransition -> false
        is QueueCommand.StartLoad -> false
        is QueueCommand.PlayQueue -> (result as QueueCommand.PlayQueueResult).applied
        is QueueCommand.OpenStoredQueues -> (result as QueueCommand.StoredQueuesResult).playerLoaded
        is QueueCommand.ReopenQueues -> result == true
        is QueueCommand.AppendSongs, is QueueCommand.ContinueQueue -> result == true
        is QueueCommand.DeleteQueue -> result != true
        is QueueCommand.RemoveSong -> result != SongRemoval.CLOSE_PLAYER
        else -> true
    }

    @Suppress("UNCHECKED_CAST")
    private fun <R> handle(board: QueueBoard, command: QueueCommand<R>): R = when (command) {
        is QueueCommand.AddControllerQueue -> {
            val queue = board.addQueue(
                command.title,
                command.songs,
                shuffled = false,
                replace = true,
                delta = false,
                startIndex = command.startIndex
            )
            queue?.let { board.moveQueueToEnd(it.id) }
            queue
        }

        is QueueCommand.AddToCurrentQueue -> {
            val queue = board.getCurrentQueue()
            if (queue != null) {
                board.addSongsToQueue(queue.id, command.index, command.songs)
            }
            queue != null
        }

        is QueueCommand.AddToQueueByName -> {
            // Adding to an open queue already loads it.
            val open = board.queueState.queues.any { it.title == command.queueName }
            val queue = board.addQueue(command.queueName, command.songs, forceInsert = true, delta = false)
            if (!open) {
                queue?.let { board.setCurrQueue(it.id) }
            }
            Unit
        }

        is QueueCommand.AppendSongs -> {
            val queue = loadQueue(board, command.loadId)
            val knownIds = HashSet(command.knownIds)
            queue?.entries?.forEach { knownIds.add(it.song.id) }
            val newSongs = command.songs.filter { knownIds.add(it.id) }
            if (queue != null && newSongs.isNotEmpty()) {
                board.addSongsToQueue(queue.id, Int.MAX_VALUE, newSongs)
            }
            queue != null && newSongs.isNotEmpty()
        }

        is QueueCommand.Close -> saveForClosing(board, command.closing)

        is QueueCommand.ContinueQueue -> {
            val queue = loadQueue(board, command.loadId)
            if (queue != null) {
                board.setPlaylistId(queue.id, command.playlistId)
                command.songs?.let { board.addSongsToQueue(queue.id, Int.MAX_VALUE, it) }
            }
            queue != null
        }

        is QueueCommand.DeleteQueue -> {
            val before = board.queueState
            if (before.queue(command.queueId) == null) {
                false
            } else {
                board.deleteQueue(command.queueId)
                val currentRemoved = before.currentQueueId == command.queueId ||
                        board.queueState.queues.isEmpty()
                currentRemoved && loadNewCurrentQueue(board, command.closing, command.start)
            }
        }

        is QueueCommand.LoadCurrentQueue -> {
            board.setCurrQueue(command.start.shouldResume())
            Unit
        }

        is QueueCommand.LoadQueue -> {
            val open = board.queue(command.queueId) != null
            if (open) {
                board.setCurrQueue(command.queueId, command.start.shouldResume())
            }
            open
        }

        is QueueCommand.MoveQueue -> board.move(command.fromIndex, command.toIndex)

        is QueueCommand.OpenStoredQueues -> if (!isLatestReload(command.reloadId)) {
            QueueCommand.StoredQueuesResult(applied = false, closePlayer = false, playerLoaded = false)
        } else {
            val previousQueue = board.getCurrentQueue()
                ?.takeIf { board.queueState.attachment == QueueState.Attachment.ATTACHED }
            val playerQueueId = previousQueue?.takeIf { board.playerHasSongsOf(it) }?.id
            var playerLoaded = openQueues(
                board,
                command.queues,
                command.maxQueues,
                command.firstQueueIndex,
                storedQueuesLoaded = true,
                command.currentQueueId,
                command.player,
            )
            board.saveQueueSongs(command.repairedIds)
            var closePlayer = false
            if (previousQueue != null && previousQueue.id != command.currentQueueId) {
                if (command.currentQueueId == null) {
                    closePlayer = true
                } else if (playerQueueId != null) {
                    board.setCurrQueue()
                    playerLoaded = true
                } else {
                    board.saveCurrentQueueId()
                }
            } else if (playerQueueId != null) {
                val current = board.getCurrentQueue()
                if (current != null && current.id == playerQueueId) {
                    board.setCurrQueue(current.id, shouldResume = true, writeDifferences = true)
                    playerLoaded = true
                }
            }
            QueueCommand.StoredQueuesResult(applied = true, closePlayer, playerLoaded)
        }

        is QueueCommand.MoveSong -> {
            val index = board.getCurrentQueue()?.playbackIndexOf(command.entryId)
            if (index != null) {
                board.moveSong(index, command.toIndex)
            }
            index != null
        }

        is QueueCommand.PlayQueue -> {
            if (!QueueReducer.appliesLoadResult(board.queueState, command.loadId)) {
                QueueCommand.PlayQueueResult(applied = false, queue = null)
            } else {
                val loadQueueId = board.queueState.activeLoad?.queueId
                var queue: QueueSnapshot? = null
                if (command.songs.isNotEmpty()) {
                    queue = board.addQueue(
                        command.title,
                        command.songs,
                        shuffled = command.shuffled,
                        startIndex = command.startIndex,
                        replace = command.replace,
                        continuationEndpoint = command.continuationEndpoint
                    )
                    board.setCurrQueue(queue?.id, command.start.shouldResume())
                    if (queue != null) {
                        if (loadQueueId != null && loadQueueId != queue.id) {
                            board.deleteQueue(loadQueueId)
                        }
                        board.setActiveLoad(QueueState.ActiveLoad(command.loadId, queue.id))
                    }
                }
                QueueCommand.PlayQueueResult(applied = true, queue = queue)
            }
        }

        is QueueCommand.RemoveSong -> {
            val queue = board.getCurrentQueue()
            val index = queue?.playbackIndexOf(command.entryId)?.takeIf { command.playerHoldsEntry }
            when {
                queue == null || index == null -> SongRemoval.NOT_REMOVED
                !board.removeCurrentQueueSong(index) -> SongRemoval.NOT_REMOVED
                board.queue(queue.id) != null -> SongRemoval.REMOVED
                loadNewCurrentQueue(board, command.closing, command.start) -> SongRemoval.CLOSE_PLAYER
                else -> SongRemoval.QUEUE_REMOVED
            }
        }

        is QueueCommand.PlaybackStopped -> board.recordSongPosition(command.songId, command.positionMs)

        is QueueCommand.RenameQueue -> board.renameQueue(command.queueId, command.name)

        is QueueCommand.ReopenQueues -> if (!isLatestReload(command.reloadId)) {
            null
        } else {
            openQueues(
                board,
                board.queueState.queues,
                command.maxQueues,
                board.firstQueueIndex,
                board.storedQueuesLoaded,
                board.queueState.currentQueueId,
                command.player,
            )
        }

        is QueueCommand.RepairPosition -> board.repairPosition(command.queueId)

        is QueueCommand.Reshuffle -> {
            board.shuffleCurrent(command.preserveCurrent)
            board.setCurrQueue()
            Unit
        }

        is QueueCommand.SelectQueueOfEntries -> {
            val queue = board.queueState.queues.firstOrNull { q ->
                q.playbackEntries().map { it.entryId } == command.entryIds
            }
            queue?.let {
                board.makeCurrent(it.id)
                board.queue(it.id)
            }
        }

        is QueueCommand.SelectSong -> {
            if (board.queue(command.queueId) != null) {
                board.selectSong(command.queueId, command.index)
                board.setCurrQueue(command.queueId, command.start.shouldResume())
            }
            Unit
        }

        is QueueCommand.SongTransition -> board.onSongTransition(command)

        is QueueCommand.StartLoad -> {
            val id = ++lastLoadId
            board.setActiveLoad(QueueState.ActiveLoad(id, command.queueId))
            id
        }

        is QueueCommand.ToggleShuffle -> {
            board.setCurrQueuePosIndex(command.playerIndex)
            val queue = board.getCurrentQueue()
            if (queue != null) {
                if (!queue.shuffled) {
                    board.shuffleCurrent()
                } else {
                    board.unShuffleCurrent()
                }
                board.setCurrQueue(Start.KEEP_PLAYING.shouldResume())
            }
            queue != null
        }
    } as R

    /**
     * Call after the current queue has been removed. Loads the new current queue into the
     * player as [start] says, or does what [QueueCommand.Close] does if there is none.
     *
     * @return Whether the caller has to close the player
     */
    private fun loadNewCurrentQueue(board: QueueBoard, closing: QueueCommand.Closing, start: Start): Boolean {
        if (board.queueState.currentQueue != null) {
            board.setCurrQueue(start.shouldResume())
            return false
        }
        saveForClosing(board, closing)
        return true
    }

    /** Does what [QueueCommand.ReopenQueues] does with [queues] instead of the open queues. */
    private fun openQueues(
        board: QueueBoard,
        queues: List<QueueSnapshot>,
        maxQueues: Int,
        minFirstQueueIndex: Int,
        storedQueuesLoaded: Boolean,
        currentQueueId: Long?,
        player: QueueCommand.PlayerPosition,
    ): Boolean {
        board.openQueues(queues, maxQueues, minFirstQueueIndex, storedQueuesLoaded, currentQueueId)
        val closed = board.queueState.attachment == QueueState.Attachment.DISMISSED
        val playerHoldsOpenQueue = closed && board.selectQueueInPlayer()
        board.recordSongPosition(player.songId, player.positionMs)
        if (closed && !playerHoldsOpenQueue) return false

        board.setAttachment(QueueState.Attachment.ATTACHED)
        if (playerHoldsOpenQueue) {
            board.setCurrQueuePosIndex(player.index)
            board.setCurrQueue()
        }
        return playerHoldsOpenQueue
    }

    private fun Start.shouldResume() = this != Start.BEGINNING

    private fun QueueCommand<*>.isPlayerEvent() =
        this is QueueCommand.PlaybackStopped || this is QueueCommand.SongTransition

    /** The queue a result of the load [loadId] goes to, or null if the result does not apply. */
    private fun loadQueue(board: QueueBoard, loadId: Long): QueueSnapshot? {
        val state = board.queueState
        if (!QueueReducer.appliesLoadResult(state, loadId)) {
            return null
        }

        return state.activeLoad?.queueId?.let { state.queue(it) }
    }

    /** Index in playback order of the entry [entryId], or null if the queue has none. */
    private fun QueueSnapshot.playbackIndexOf(entryId: Long): Int? =
        playbackEntries().indexOfFirst { it.entryId == entryId }.takeIf { it >= 0 }

    private fun saveForClosing(board: QueueBoard, closing: QueueCommand.Closing) {
        board.setActiveLoad(null)
        board.recordSongPosition(closing.songId, closing.positionMs)
        if (closing.saveQueues) {
            board.saveAllQueues()
        }
    }
}
