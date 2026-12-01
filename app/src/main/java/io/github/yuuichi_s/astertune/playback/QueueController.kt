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
import io.github.yuuichi_s.astertune.playback.QueueCommand.Load
import io.github.yuuichi_s.astertune.playback.QueueCommand.SongRemoval
import io.github.yuuichi_s.astertune.playback.QueueCommand.Start

/**
 * Applies each [QueueCommand] to the board as one [QueueBoard.batch] and returns its result.
 * Writes to the player once after each command, as [QueueBoard.writeToPlayerAfter] does.
 * Main thread only.
 *
 * @param board Returns the board that holds the open queues
 * @param reportOffMainThread Called in debug builds with a message when a command is executed
 *     off the main thread
 * @param checkPlayer Called in debug builds after a command that leaves the player matching the
 *     current queue
 */
class QueueController(
    private val board: () -> QueueBoard,
    private val reportOffMainThread: (String) -> Unit,
    private val checkPlayer: () -> Unit,
) {
    fun <R> execute(command: QueueCommand<R>): R {
        if (BuildConfig.DEBUG && Looper.myLooper() != Looper.getMainLooper()) {
            reportOffMainThread("${command::class.simpleName} on ${Thread.currentThread().name}")
        }
        val board = board()

        // The session sets the songs of a controller queue on the player after the command.
        // A player event can arrive during another command's write to the player, so it does not write.
        val syncChanges = command !is QueueCommand.AddControllerQueue && !command.isPlayerEvent()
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
     * when the session sets songs next, or when [result] tells the caller to close the player.
     */
    private fun leavesPlayerMatching(command: QueueCommand<*>, result: Any?): Boolean = when (command) {
        is QueueCommand.AddControllerQueue, is QueueCommand.SelectQueueOfEntries -> false
        is QueueCommand.PlaybackStopped, is QueueCommand.SongTransition -> false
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

        is QueueCommand.AppendSongs ->
            board.addSongsToQueue(command.queueId, Int.MAX_VALUE, command.songs)

        is QueueCommand.Close -> saveForClosing(board, command.closing)

        is QueueCommand.ContinueQueue -> {
            board.setPlaylistId(command.queueId, command.playlistId)
            command.songs?.let { board.enqueueEnd(it) }
            Unit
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

        is QueueCommand.MoveSong -> {
            val index = board.getCurrentQueue()?.playbackIndexOf(command.entryId)
            if (index != null) {
                board.moveSong(index, command.toIndex)
            }
            index != null
        }

        is QueueCommand.PlayQueue -> {
            val queue = board.addQueue(
                command.title,
                command.songs,
                shuffled = command.shuffled,
                startIndex = command.startIndex,
                replace = command.replace,
                continuationEndpoint = command.continuationEndpoint
            )
            val load = when (command.load) {
                Load.ALWAYS -> true
                Load.IF_CURRENT -> board.getCurrentQueue()?.id == queue?.id
                Load.NEVER -> false
            }
            if (load) {
                board.setCurrQueue(queue?.id, command.start.shouldResume())
            }
            queue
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
                board.setPlayerShuffleMode(it.shuffled)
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

    private fun Start.shouldResume() = this != Start.BEGINNING

    private fun QueueCommand<*>.isPlayerEvent() =
        this is QueueCommand.PlaybackStopped || this is QueueCommand.SongTransition

    /** Index in playback order of the entry [entryId], or null if the queue has none. */
    private fun QueueSnapshot.playbackIndexOf(entryId: Long): Int? =
        playbackEntries().indexOfFirst { it.entryId == entryId }.takeIf { it >= 0 }

    private fun saveForClosing(board: QueueBoard, closing: QueueCommand.Closing) {
        board.recordSongPosition(closing.songId, closing.positionMs)
        if (closing.saveQueues) {
            board.saveAllQueues()
        }
    }
}
