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

    data class AddControllerQueue(
        val title: String,
        val songs: List<MediaMetadata?>,
        val startIndex: Int,
    ) : QueueCommand<QueueSnapshot?>

    /**
     * Adds [songs] to the end of the queue named [queueName], or to a new queue with that name if
     * none is open, and loads that queue into the player.
     */
    data class AddToQueueByName(val queueName: String, val songs: List<MediaMetadata>) : QueueCommand<Unit>

    data class AppendSongs(val queueId: Long, val songs: List<MediaMetadata>) : QueueCommand<Unit>

    data class Close(val closing: Closing) : QueueCommand<Unit>

    /** The player stopped playing. Stores the position as [QueueBoard.recordSongPosition] does. */
    data class PlaybackStopped(val songId: String?, val positionMs: Long) : QueueCommand<Unit>

    /** Shuffles the current queue again and loads it into the player. */
    data class Reshuffle(val preserveCurrent: Boolean) : QueueCommand<Unit>

    /**
     * The player moved to another song. Changes the queues as [QueueReducer.songTransition] does.
     *
     * @param entryId Entry ID of the player's song, or null if there is no song or it has no entry
     * @param reason One of the `Player.MEDIA_ITEM_TRANSITION_REASON_` values
     */
    data class SongTransition(
        val entryId: Long?,
        val hasSong: Boolean,
        val playerIndex: Int,
        val playerSongCount: Int,
        val reason: Int,
        val shuffleModeEnabled: Boolean,
        val repeatMode: Int,
        val closed: Boolean,
    ) : QueueCommand<SongTransitionResult>

    /**
     * @param endsClosed Whether the closed state of the player ended
     * @param reshuffle Whether to reshuffle the current queue with [Reshuffle]
     */
    data class SongTransitionResult(val endsClosed: Boolean, val reshuffle: Boolean)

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

    /**
     * Moves the song of the entry [entryId] in the current queue to [toIndex] in playback order.
     * The result is false if the current queue has no such entry.
     */
    data class MoveSong(val entryId: Long, val toIndex: Int) : QueueCommand<Boolean>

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
     * Removes the song of the entry [entryId] from the current queue. Removing the last song
     * deletes the queue as [DeleteQueue] does.
     *
     * @param playerHoldsEntry Whether the player has an item of the entry. Nothing is removed if not.
     */
    data class RemoveSong(
        val entryId: Long,
        val playerHoldsEntry: Boolean,
        val closing: Closing,
        val start: Start,
    ) : QueueCommand<SongRemoval>

    data class RenameQueue(val queueId: Long, val name: String) : QueueCommand<Unit>

    /** Does what [QueueBoard.repairPosition] does. */
    data class RepairPosition(val queueId: Long) : QueueCommand<QueueSnapshot?>

    data class SelectQueueOfEntries(val entryIds: List<Long>) : QueueCommand<QueueSnapshot?>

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
