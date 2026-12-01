/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import android.util.Log
import io.github.yuuichi_s.astertune.constants.QUEUE_DEBUG
import io.github.yuuichi_s.astertune.models.QueueEntry

/** Writes a queue's songs and shuffle mode to the player. Main thread only. */
class PlayerSync(private val host: QueueBoardHost) {
    private val TAG = PlayerSync::class.simpleName.toString()

    fun clear() {
        host.setMediaItems(emptyList())
    }

    /**
     * Makes [entries] the player's playlist with the entry at [queuePos] current. Keeps the
     * current player item if it has the same song as that entry, and otherwise replaces the whole
     * playlist.
     *
     * @param entries Songs in playback order
     * @param startPositionMs Start position used when the whole playlist is replaced, or
     *     [androidx.media3.common.C.TIME_UNSET] for the default position
     */
    fun load(entries: List<QueueEntry>, queuePos: Int, startPositionMs: Long) {
        val keepPlayingItem = (queuePos < entries.size) && host.currentSongId == entries[queuePos].song.id

        if (keepPlayingItem) {
            if (QUEUE_DEBUG) Log.d(TAG, "Trying seamless queue switch. Is first song?: ${queuePos == 0}")

            val playerIndex = host.currentMediaItemIndex

            if (queuePos == 0) {
                val playerItemCount = host.mediaItemCount
                if (playerIndex < playerItemCount - 1) {
                    host.removeMediaItems(playerIndex + 1, playerItemCount)
                }
                if (playerIndex > 0) {
                    host.removeMediaItems(0, playerIndex)
                }

                host.addMediaItems(entries.drop(1))
            } else {
                host.replaceMediaItems(
                    0, playerIndex,
                    entries.subList(0, queuePos))
                host.replaceMediaItems(
                    queuePos + 1, Int.MAX_VALUE,
                    entries.subList(queuePos + 1, entries.size))
            }

            // The kept item may hold another queue's entry. ExoPlayer updates an item with the same
            // URI without interrupting playback.
            host.replaceMediaItems(queuePos, queuePos + 1, entries.subList(queuePos, queuePos + 1))
        } else {
            if (QUEUE_DEBUG) Log.d(TAG, "Seamless is not supported. Loading songs in directly")

            host.setMediaItems(entries, queuePos, startPositionMs)
        }
    }

    fun setShuffleModeEnabled(shuffled: Boolean) {
        if (host.shuffleModeEnabled != shuffled) {
            host.shuffleModeEnabled = shuffled
        }
    }
}
