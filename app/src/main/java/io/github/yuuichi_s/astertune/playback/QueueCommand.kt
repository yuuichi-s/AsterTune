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
import io.github.yuuichi_s.astertune.models.QueueState

/**
 * A change to the open queues, applied by [QueueController]. Indexes are in playback order.
 * A command with a `loadId` is a result of that load, and applies only if
 * [QueueReducer.appliesLoadResult] allows.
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

    /**
     * Appends the songs whose IDs are neither in [knownIds] nor in the load's queue to that
     * queue, and loads it into the player. The result is whether songs were appended.
     */
    data class AppendSongs(
        val loadId: Long,
        val songs: List<MediaMetadata>,
        val knownIds: Set<String>,
    ) : QueueCommand<Boolean>

    /**
     * Closes the player. Saves what [closing] says, and ends the [QueueState.activeLoad]. The
     * current queue stays current, so that playback can resume it.
     */
    data class ClosePlayer(val closing: Closing) : QueueCommand<Unit>

    /**
     * Loads the current queue into the player when the player holds no song and is not closed,
     * with its selected song at the beginning. The result is the ID of the loaded queue, or null
     * if nothing was loaded.
     */
    data object LoadIntoEmptyPlayer : QueueCommand<Long?>

    /**
     * The player stopped playing. Stores [positionMs] as the resume position of the current
     * queue, if its selected song is [songId].
     */
    data class PlaybackStopped(val songId: String?, val positionMs: Long) : QueueCommand<Unit>

    /** Marks the player closed, as it was when the service last ended. */
    data object RestoreClosed : QueueCommand<Unit>

    /**
     * Before the queues are read again from the database, stores the player's position as
     * [PlaybackStopped] does and saves the current queue. Does nothing unless the queues are
     * loaded and the player is not closed.
     */
    data class SaveBeforeReload(val songId: String?, val positionMs: Long) : QueueCommand<Unit>

    /**
     * The service ends. Saves what [closing] says, ends the [QueueState.activeLoad], ignores the
     * results of reloads in progress, and marks the queues unloaded unless the player is closed.
     * Leaves the player unchanged.
     */
    data class Unload(val closing: Closing) : QueueCommand<Unit>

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
        val repeatMode: Int,
        val closed: Boolean,
    ) : QueueCommand<SongTransitionResult>

    /**
     * Result of a player's song transition.
     *
     * @param endsClosed Whether the closed state of the player ended
     * @param reshuffle Whether to reshuffle the current queue with [Reshuffle]
     */
    data class SongTransitionResult(val endsClosed: Boolean, val reshuffle: Boolean)

    /**
     * Sets the song ID to continue the load's queue from. Then, unless [songs] is null, adds them
     * to the end of that queue and loads it into the player. The result is whether it applied.
     */
    data class ContinueQueue(
        val loadId: Long,
        val playlistId: String,
        val songs: List<MediaMetadata>?,
    ) : QueueCommand<Boolean>

    /**
     * If the deleted queue was the current queue or the only one, loads the queue above it into
     * the player. If there is none above, closes the player as [ClosePlayer] does, and no queue
     * is current. The result is whether the player was closed.
     */
    data class DeleteQueue(val queueId: Long, val closing: Closing, val start: Start) : QueueCommand<Boolean>

    data class LoadCurrentQueue(val start: Start) : QueueCommand<Unit>

    /** Also makes the queue current. The result is false if the queue is not open. */
    data class LoadQueue(val queueId: Long, val start: Start) : QueueCommand<Boolean>

    data class MoveQueue(val fromIndex: Int, val toIndex: Int) : QueueCommand<Unit>

    /**
     * Does what [ReopenQueues] does with the queues read from the database instead of the open
     * queues, and saves the queues with [repairedIds]. After that, if the queues were loaded
     * before, one of these applies.
     * - If the current queue lost all its songs, makes [currentQueueId] current. If the player
     *   held the songs of the queue that lost them, loads the new current queue into it. Without
     *   a current queue, closes the player as [ClosePlayer] does and saves that no queue is
     *   current.
     * - Otherwise, if the player held the songs of the current queue, writes the changes of that
     *   queue to the player as [PlayerSync.update] does.
     *
     * The fields other than [reloadId], [maxQueues] and [player] are the result of
     * QueueDao.readQueue(). Does nothing unless [QueueController.isLatestReload] is true for
     * [reloadId].
     */
    data class OpenStoredQueues(
        val reloadId: Long,
        val queues: List<QueueSnapshot>,
        val repairedIds: Set<Long>,
        val currentQueueId: Long?,
        val firstQueueIndex: Int,
        val maxQueues: Int,
        val player: PlayerPosition,
    ) : QueueCommand<StoredQueuesResult>

    /**
     * Result of opening stored queues.
     *
     * @param applied False if nothing changed because [OpenStoredQueues.reloadId] was not the
     *     latest reload
     * @param closePlayer Whether the player was closed
     * @param playerLoaded Whether a queue was loaded into the player
     */
    data class StoredQueuesResult(val applied: Boolean, val closePlayer: Boolean, val playerLoaded: Boolean)

    /**
     * Applies the queue limit [maxQueues] to the open queues, keeping the current queue and the
     * newest others, and records the player's position as [PlaybackStopped] does. Then marks the queues
     * loaded, except while the player is closed. A closed player whose songs match an open queue
     * stops being closed, and that queue is loaded into it with the player's song selected.
     * The result is whether a queue was loaded into the player, or null if nothing changed
     * because [QueueController.isLatestReload] is false for [reloadId].
     */
    data class ReopenQueues(val reloadId: Long, val maxQueues: Int, val player: PlayerPosition) : QueueCommand<Boolean?>

    /**
     * Player's current song ID, playback position in milliseconds, and playlist index.
     * [songId] is null when there is no current song.
     */
    data class PlayerPosition(val songId: String?, val positionMs: Long, val index: Int)

    /**
     * Moves the song of the entry [entryId] in the current queue to [toIndex] in playback order.
     * The result is false if the current queue has no such entry.
     */
    data class MoveSong(val entryId: Long, val toIndex: Int) : QueueCommand<Boolean>

    /**
     * Unless [songs] is empty, adds them to the queue named [title], or to a new queue with that
     * name, loads that queue into the player, and makes it the load's queue. If no other queue is
     * named [title], the load's queue is renamed to [title] first. If the load had another queue,
     * that queue is deleted.
     */
    data class PlayQueue(
        val loadId: Long,
        val title: String,
        val songs: List<MediaMetadata>,
        val shuffled: Boolean,
        val replace: Boolean,
        val startIndex: Int,
        val continuationEndpoint: String?,
        val start: Start,
    ) : QueueCommand<PlayQueueResult>

    /** Result of a queue load. [queue] is null if no songs were added. */
    data class PlayQueueResult(val applied: Boolean, val queue: QueueSnapshot?)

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

    data class ReplaceEditedSong(val song: MediaMetadata) : QueueCommand<Unit>

    /**
     * If the position of the queue is outside the queue, selects the first song and turns
     * shuffle off. The result is the queue, or null if it is not open.
     */
    data class RepairPosition(val queueId: Long) : QueueCommand<QueueSnapshot?>

    data class SelectQueueOfEntries(val entryIds: List<Long>) : QueueCommand<QueueSnapshot?>

    /** Also makes the queue current and loads it into the player. */
    data class SelectSong(val queueId: Long, val index: Int, val start: Start) : QueueCommand<Unit>

    /**
     * Records a new load of songs as the [QueueState.activeLoad], whose results go to the queue
     * with [queueId], or to the queue a result creates if it is null. Results of the previous
     * load no longer apply. The result is the ID of the load.
     */
    data class StartLoad(val queueId: Long?) : QueueCommand<Long>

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

    enum class SongRemoval {
        NOT_REMOVED,
        REMOVED,

        /** The last song was removed with its queue, and another queue was loaded. */
        QUEUE_REMOVED,

        /** The last song was removed with its queue, and the player was closed. */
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
