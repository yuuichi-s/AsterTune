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

    /** Adds [songs] to the end of the queue with [queueId] and loads it into the player. */
    data class AppendSongs(val queueId: Long, val songs: List<MediaMetadata>) : QueueCommand<Unit>

    /**
     * Sets the song ID to continue the queue with [queueId] from. Then, unless [songs] is null,
     * adds them to the end of the current queue and loads it into the player.
     */
    data class ContinueQueue(
        val queueId: Long,
        val playlistId: String,
        val songs: List<MediaMetadata>?,
    ) : QueueCommand<Unit>

    /** Moves a song of the current queue. */
    data class MoveSong(val fromIndex: Int, val toIndex: Int) : QueueCommand<Unit>

    /**
     * Removes the song at [index] of the current queue. Removes nothing when [index] is null or
     * the current queue does not have [playerSongCount] songs.
     */
    data class RemoveSong(val index: Int?, val playerSongCount: Int) : QueueCommand<SongRemoval>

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

        /** The song was the last one, so its queue was removed. */
        QUEUE_REMOVED,
    }
}
