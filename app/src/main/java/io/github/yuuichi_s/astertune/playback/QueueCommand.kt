/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.models.QueueSnapshot

/**
 * A change to the open queues, applied by [QueueController]. Indexes are in playback order.
 */
sealed interface QueueCommand<R> {
    /** Also loads the queue into the player. The result is whether there was a current queue. */
    data class AddToCurrentQueue(val index: Int, val songs: List<MediaMetadata>) : QueueCommand<Boolean>

    /**
     * Replaces the songs of the queue named [title], creating it if none matches, and makes it
     * current without loading it into the player.
     */
    data class AddControllerQueue(
        val title: String,
        val songs: List<MediaMetadata?>,
        val startIndex: Int,
    ) : QueueCommand<QueueSnapshot?>

    /** Creates the queue if none matches, and loads the queue into the player. */
    data class AddToQueueByName(val queueName: String, val songs: List<MediaMetadata>) : QueueCommand<Unit>

    /** Also loads the queue into the player. */
    data class AppendSongs(val queueId: Long, val songs: List<MediaMetadata>) : QueueCommand<Unit>

    /** Saves what [closing] holds before the player is closed. */
    data class Close(val closing: Closing) : QueueCommand<Unit>

    /**
     * Sets the song ID to continue the queue with [queueId] from. Then, unless [songs] is null,
     * adds them to the end of the current queue and loads it into the player.
     */
    data class ContinueQueue(
        val queueId: Long,
        val playlistId: String,
        val songs: List<MediaMetadata>?,
    ) : QueueCommand<Unit>

    /**
     * If the deleted queue was the current queue or the only one, loads the queue above it into
     * the player, or does what [Close] does if there is none. The result is whether the caller
     * has to close the player.
     */
    data class DeleteQueue(val queueId: Long, val closing: Closing, val start: Start) : QueueCommand<Boolean>

    data class LoadCurrentQueue(val start: Start) : QueueCommand<Unit>

    /** Also makes the queue current. The result is false if the queue is not open. */
    data class LoadQueue(val queueId: Long, val start: Start) : QueueCommand<Boolean>

    data class MoveQueue(val fromIndex: Int, val toIndex: Int) : QueueCommand<Unit>

    /** Moves a song of the current queue. */
    data class MoveSong(val fromIndex: Int, val toIndex: Int) : QueueCommand<Unit>

    /**
     * Adds [songs] to the queue named [title] as [QueueBoard.addQueue] does, then loads that
     * queue into the player if [load] allows.
     */
    data class PlayQueue(
        val title: String,
        val songs: List<MediaMetadata>,
        val shuffled: Boolean,
        val replace: Boolean,
        val startIndex: Int,
        val continuationEndpoint: String?,
        val load: Load,
        val start: Start,
    ) : QueueCommand<QueueSnapshot?>

    /**
     * Removes the song at [index] of the current queue. Removes nothing when [index] is null or
     * the current queue does not have [playerSongCount] songs. Removing the last song deletes
     * the queue as [DeleteQueue] does.
     */
    data class RemoveSong(
        val index: Int?,
        val playerSongCount: Int,
        val closing: Closing,
        val start: Start,
    ) : QueueCommand<SongRemoval>

    data class RenameQueue(val queueId: Long, val name: String) : QueueCommand<Unit>

    /** Does what [QueueBoard.repairPosition] does. */
    data class RepairPosition(val queueId: Long) : QueueCommand<QueueSnapshot?>

    /** Also makes the queue current and loads it into the player. */
    data class SelectSong(val queueId: Long, val index: Int, val start: Start) : QueueCommand<Unit>

    /**
     * Selects the song at [playerIndex] before toggling, and loads the queue into the player
     * after. The result is whether there was a current queue.
     */
    data class ToggleShuffle(val playerIndex: Int) : QueueCommand<Boolean>

    /**
     * Where the player starts a queue that a command loads into it. If the player is already
     * playing the selected song of the queue, the song keeps playing in each case.
     */
    enum class Start {
        SAVED_POSITION,
        BEGINNING,

        /** For a queue whose selected song the player is already playing. */
        KEEP_PLAYING,
    }

    /** Whether [PlayQueue] loads the queue into the player. */
    enum class Load {
        ALWAYS,

        /** Only if the queue is the current queue after it is added. */
        IF_CURRENT,

        NEVER,
    }

    enum class SongRemoval {
        NOT_REMOVED,
        REMOVED,

        /** The last song was removed with its queue, and another queue was loaded. */
        QUEUE_REMOVED,

        /** The last song was removed with its queue, and the caller has to close the player. */
        CLOSE_PLAYER,
    }

    /**
     * What to save when the player is closed.
     *
     * @param songId ID of the player's current song, or null if there is none
     * @param positionMs Playback position of that song
     * @param saveQueues Whether to save all open queues
     */
    data class Closing(val songId: String?, val positionMs: Long, val saveQueues: Boolean)
}
