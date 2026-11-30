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
import io.github.yuuichi_s.astertune.playback.QueueCommand.SongRemoval

/**
 * Applies each [QueueCommand] to the board as one [QueueBoard.batch] and returns its result.
 * Main thread only.
 *
 * @param board Returns the board that holds the open queues
 * @param reportOffMainThread Called in debug builds with a message when a command is executed
 *     off the main thread
 */
class QueueController(
    private val board: () -> QueueBoard,
    private val reportOffMainThread: (String) -> Unit,
) {
    fun <R> execute(command: QueueCommand<R>): R {
        if (BuildConfig.DEBUG && Looper.myLooper() != Looper.getMainLooper()) {
            reportOffMainThread("${command::class.simpleName} on ${Thread.currentThread().name}")
        }
        val board = board()
        return board.batch { handle(board, command) }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <R> handle(board: QueueBoard, command: QueueCommand<R>): R = when (command) {
        is QueueCommand.AddToCurrentQueue -> {
            val queue = board.getCurrentQueue()
            if (queue != null) {
                board.addSongsToQueue(queue.id, command.index, command.songs)
            }
            queue != null
        }

        is QueueCommand.AddToQueueByName -> {
            val queue = board.addQueue(command.queueName, command.songs, forceInsert = true, delta = false)
            queue?.let { board.setCurrQueue(it.id) }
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
                currentRemoved && loadNewCurrentQueue(board, command.closing)
            }
        }

        is QueueCommand.MoveQueue -> board.move(command.fromIndex, command.toIndex)

        is QueueCommand.MoveSong -> {
            board.moveSong(command.fromIndex, command.toIndex)
            Unit
        }

        is QueueCommand.RemoveSong -> {
            val queue = board.getCurrentQueue()
            val index = command.index
            when {
                queue == null || queue.size != command.playerSongCount || index == null -> SongRemoval.NOT_REMOVED
                !board.removeCurrentQueueSong(index) -> SongRemoval.NOT_REMOVED
                board.queue(queue.id) != null -> SongRemoval.REMOVED
                loadNewCurrentQueue(board, command.closing) -> SongRemoval.CLOSE_PLAYER
                else -> SongRemoval.QUEUE_REMOVED
            }
        }

        is QueueCommand.RenameQueue -> board.renameQueue(command.queueId, command.name)

        is QueueCommand.SelectSong -> {
            if (board.queue(command.queueId) != null) {
                board.selectSong(command.queueId, command.index)
                board.setCurrQueue(command.queueId, false)
            }
            Unit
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
                board.setCurrQueue()
            }
            queue != null
        }
    } as R

    /**
     * Call after the current queue has been removed. Loads the new current queue into the
     * player, or does what [QueueCommand.Close] does if there is none.
     *
     * @return Whether the caller has to close the player
     */
    private fun loadNewCurrentQueue(board: QueueBoard, closing: QueueCommand.Closing): Boolean {
        if (board.queueState.currentQueue != null) {
            board.setCurrQueue()
            return false
        }
        saveForClosing(board, closing)
        return true
    }

    private fun saveForClosing(board: QueueBoard, closing: QueueCommand.Closing) {
        board.recordSongPosition(closing.songId, closing.positionMs)
        if (closing.saveQueues) {
            board.saveAllQueues()
        }
    }
}
