/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.yuuichi_s.astertune.extensions.queueEntry

/**
 * The player that the media session controls. Forwards to [player], except that changes to the
 * playlist and the shuffle mode go to [queue], which changes the current queue and the player
 * together. Reports the shuffle mode of the current queue.
 */
class SessionPlayer(
    player: Player,
    private val queue: QueueRequests,
) : ForwardingSimpleBasePlayer(player) {
    /**
     * Changes to the current queue that the session asks for. Each one also changes the player.
     * Indexes are those of the player's songs. Main thread only.
     */
    interface QueueRequests {
        /** Whether the current queue is shuffled. */
        val shuffled: Boolean

        fun setShuffled(shuffled: Boolean)

        /** Called before songs that all carry a queue entry are set on the player. */
        fun selectQueueOfEntries(entryIds: List<Long>)

        fun moveSong(entryId: Long, toIndex: Int)

        fun removeSong(entryId: Long)

        /** Called instead of removing every song of the player. */
        fun close()

        fun addSongs(index: Int, mediaItems: List<MediaItem>): ListenableFuture<*>

        /** Adds the songs at [index], then removes the songs of [entryIds]. */
        fun replaceSongs(entryIds: List<Long>, index: Int, mediaItems: List<MediaItem>): ListenableFuture<*>
    }

    // Main thread only.
    private var selectingQueue = false

    /**
     * Call after the current queue changes. Main thread only. While the session sets songs, the
     * new state is reported after they are set.
     */
    fun onQueueChanged() {
        if (!selectingQueue) invalidateState()
    }

    override fun getState(): SimpleBasePlayer.State =
        super.getState().buildUpon().setShuffleModeEnabled(queue.shuffled).build()

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        queue.setShuffled(shuffleModeEnabled)
        return Futures.immediateVoidFuture()
    }

    override fun handleSetMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<*> {
        val entryIds = mediaItems.mapNotNull { it.queueEntry?.entryId }
        if (entryIds.isNotEmpty() && entryIds.size == mediaItems.size) {
            // Setting the same media items again would restart the current song.
            if (startPositionMs == C.TIME_UNSET &&
                startIndex == player.currentMediaItemIndex &&
                entryIds == entryIdsBetween(0, player.mediaItemCount)
            ) {
                return Futures.immediateVoidFuture()
            }
            selectingQueue = true
            try {
                queue.selectQueueOfEntries(entryIds)
            } finally {
                selectingQueue = false
            }
        }
        return super.handleSetMediaItems(mediaItems, startIndex, startPositionMs)
    }

    /** Moves the songs one at a time, which gives the same order as moving them together. */
    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> {
        val entryIds = entryIdsBetween(fromIndex, toIndex)
        if (entryIds != null && newIndex != fromIndex) {
            entryIds.forEachIndexed { i, entryId ->
                // Moving back, each song leaves fromIndex and goes behind the ones already moved.
                val to = if (newIndex > fromIndex) newIndex + entryIds.size - 1 else newIndex + i
                queue.moveSong(entryId, to)
            }
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
        if (fromIndex >= toIndex) {
            // Nothing to remove.
        } else if (fromIndex == 0 && toIndex >= player.mediaItemCount) {
            queue.close()
        } else {
            entryIdsBetween(fromIndex, toIndex)?.forEach { queue.removeSong(it) }
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleAddMediaItems(index: Int, mediaItems: List<MediaItem>): ListenableFuture<*> =
        queue.addSongs(index, mediaItems)

    override fun handleReplaceMediaItems(
        fromIndex: Int,
        toIndex: Int,
        mediaItems: List<MediaItem>,
    ): ListenableFuture<*> {
        if (mediaItems.isEmpty()) {
            return handleRemoveMediaItems(fromIndex, toIndex)
        }
        val entryIds = entryIdsBetween(fromIndex, toIndex) ?: return Futures.immediateVoidFuture()
        return queue.replaceSongs(entryIds, toIndex, mediaItems)
    }

    /** Entry IDs of the player's songs from [fromIndex] until [toIndex], or null if one has none. */
    private fun entryIdsBetween(fromIndex: Int, toIndex: Int): List<Long>? =
        (fromIndex until toIndex).map { player.getMediaItemAt(it).queueEntry?.entryId ?: return null }
}
