/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import io.github.yuuichi_s.astertune.models.MediaMetadata

/**
 * A change to the open queues, applied by [QueueController]. Indexes are in playback order.
 */
sealed interface QueueCommand<R> {
    /**
     * Adds [songs] at [index] of the current queue and loads that queue into the player.
     * The result is whether there was a current queue to add to.
     */
    data class AddToCurrentQueue(val index: Int, val songs: List<MediaMetadata>) : QueueCommand<Boolean>

    /**
     * Adds [songs] to the queue named [queueName], creating it if none matches, and loads that
     * queue into the player.
     */
    data class AddToQueueByName(val queueName: String, val songs: List<MediaMetadata>) : QueueCommand<Unit>

    /** Adds [songs] to the end of the queue with [queueId] and loads it into the player. */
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
     * Deletes the queue with [queueId]. If it was the current queue or the only one, loads the
     * queue above it into the player, or does what [Close] does if there is none. The result is
     * whether the caller has to close the player.
     */
    data class DeleteQueue(val queueId: Long, val closing: Closing) : QueueCommand<Boolean>

    /** Moves a queue in the queue list. The current queue stays current. */
    data class MoveQueue(val fromIndex: Int, val toIndex: Int) : QueueCommand<Unit>

    /** Moves a song of the current queue. */
    data class MoveSong(val fromIndex: Int, val toIndex: Int) : QueueCommand<Unit>

    /**
     * Removes the song at [index] of the current queue. Removes nothing when [index] is null or
     * the current queue does not have [playerSongCount] songs. Removing the last song deletes
     * the queue as [DeleteQueue] does.
     */
    data class RemoveSong(
        val index: Int?,
        val playerSongCount: Int,
        val closing: Closing,
    ) : QueueCommand<SongRemoval>

    /** Renames the queue with [queueId]. Does nothing if the queue is not open. */
    data class RenameQueue(val queueId: Long, val name: String) : QueueCommand<Unit>

    /**
     * Selects the song at [index] of the queue with [queueId] and loads the queue into the
     * player from the beginning of that song. Does nothing if the queue is not open.
     */
    data class SelectSong(val queueId: Long, val index: Int) : QueueCommand<Unit>

    /**
     * Selects the song at [playerIndex], then shuffles or un-shuffles the current queue and
     * loads it into the player. The result is whether there was a current queue.
     */
    data class ToggleShuffle(val playerIndex: Int) : QueueCommand<Boolean>

    enum class SongRemoval {
        /** Nothing was removed. */
        NOT_REMOVED,

        /** The song was removed and its queue remains. */
        REMOVED,

        /** The song was the last one, so its queue was removed and another queue was loaded. */
        QUEUE_REMOVED,

        /** The song was the last one, so its queue was removed, and the caller has to close the player. */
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
