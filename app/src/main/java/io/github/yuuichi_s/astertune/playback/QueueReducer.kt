/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import androidx.media3.common.C
import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.models.QueueEntry
import io.github.yuuichi_s.astertune.models.QueueSnapshot
import kotlin.random.Random

/**
 * Operations on the songs of a queue. Each returns the changed queue and does not touch the
 * player or the database.
 */
object QueueReducer {

    /** If the position of [q] is outside the queue, selects the first song and turns shuffle off. */
    fun repairPosition(q: QueueSnapshot): QueueSnapshot {
        if (q.queuePos in q.entries.indices) return q
        return q.copy(shuffleOrder = List(q.shuffleOrder.size) { it }, shuffled = false).withQueuePos(0)
    }

    /**
     * Inserts [songs].
     *
     * @param pos Insertion index in playback order, clamped to the queue bounds
     */
    fun addSongs(q: QueueSnapshot, pos: Int, songs: List<MediaMetadata>): QueueSnapshot {
        val listPos = pos.coerceIn(0, q.size)
        val shifted = if (q.shuffled) q.shiftShuffleOrderFrom(listPos, songs.size) else q
        val shufflePositions = List(songs.size) { listPos + it }
        val index = if (q.shuffled) q.size else listPos
        return shifted.copy(
            entries = shifted.entries.toMutableList().apply { addAll(index, songs.map { QueueEntry(it) }) },
            shuffleOrder = shifted.shuffleOrder.toMutableList().apply { addAll(index, shufflePositions) },
        )
    }

    /**
     * Removes a song, keeping the current song selected unless it or the playing song is removed.
     *
     * @param index Song index in playback order
     * @param playingIndex Index of the playing song in the player's playlist
     * @return The queue, empty if the last song was removed, and whether a song was removed
     */
    fun removeSong(q: QueueSnapshot, index: Int, playingIndex: Int): Pair<QueueSnapshot, Boolean> {
        var newQueuePos = q.queuePosShuffled()
        val currentEntry = q.entries.getOrNull(q.queuePos)

        var removed = false
        var s = q
        if (s.shuffled) {
            val pos = s.indexOfShufflePos(index)
            if (pos >= 0) {
                s = s.removeAt(pos)
                removed = true
            }
        } else {
            s = s.removeAt(index)
            removed = true
        }
        if (s.entries.isEmpty()) return s to removed
        s = s.renumberShuffleOrder()

        if (index == playingIndex || currentEntry !in s.entries) {
            if (index < playingIndex) {
                newQueuePos--
            } else if (index == playingIndex) {
                newQueuePos++
            }

            if (newQueuePos >= s.size) {
                newQueuePos = s.size - 1
            } else if (newQueuePos < 0) {
                newQueuePos = 0
            }
            s = s.withQueuePos(if (s.shuffled) s.indexOfShufflePos(newQueuePos) else newQueuePos)
        }
        return s to removed
    }

    /**
     * Moves a song, keeping the current song selected.
     *
     * @param fromIndex Song index in playback order
     * @param toIndex Destination index in playback order
     */
    fun moveSong(q: QueueSnapshot, fromIndex: Int, toIndex: Int): QueueSnapshot {
        val moved = if (q.shuffled) {
            val order = q.playbackOrder.toMutableList()
            order.add(toIndex, order.removeAt(fromIndex))
            q.withShuffleOrder(order)
        } else {
            q.copy(
                entries = q.entries.toMutableList().apply { add(toIndex, removeAt(fromIndex)) },
                shuffleOrder = q.shuffleOrder.toMutableList().apply { add(toIndex, removeAt(fromIndex)) },
            )
        }
        return moved.renumberShuffleOrder()
    }

    /**
     * Shuffles the songs and turns shuffle on.
     *
     * @param preserveCurrent Whether to keep the current song first; false selects the first
     *     shuffled song and clears the saved playback position
     * @throws IndexOutOfBoundsException if the position is outside the queue
     */
    fun shuffle(q: QueueSnapshot, preserveCurrent: Boolean, random: Random): QueueSnapshot {
        val currentPos = q.queuePos
        if (currentPos !in q.entries.indices) {
            throw IndexOutOfBoundsException("Index $currentPos out of bounds for length ${q.size}")
        }

        val order = (0..(q.size - 1)).shuffled(random).toMutableList()
        val shuffled = if (preserveCurrent) {
            val firstPos = order.indexOf(0)
            if (firstPos >= 0 && firstPos != currentPos) {
                order[firstPos] = order[currentPos]
                order[currentPos] = 0
            }
            q.copy(shuffleOrder = order).withQueuePos(currentPos)
        } else {
            q.copy(shuffleOrder = order, lastSongPos = C.TIME_UNSET).withQueuePos(order.indexOf(0))
        }
        return shuffled.copy(shuffled = true)
    }

    /** Turns shuffle off. Keeps the shuffle order. */
    fun unShuffle(q: QueueSnapshot): QueueSnapshot = if (q.shuffled) q.copy(shuffled = false) else q

    /**
     * Repairs the position as [repairPosition] does, then selects a song.
     *
     * @param index Song index in playback order
     * @param clearPositionOnChange Whether to clear the saved playback position when the selected
     *     song differs from the song selected before the repair
     */
    fun selectSong(q: QueueSnapshot, index: Int, clearPositionOnChange: Boolean): QueueSnapshot {
        val previousSongId = q.entries.getOrNull(q.queuePos)?.song?.id
        val repaired = repairPosition(q)
        val selected = if (repaired.queuePosShuffled() != index) {
            repaired.withQueuePos(if (repaired.shuffled) repaired.indexOfShufflePos(index) else index)
        } else {
            repaired
        }
        if (clearPositionOnChange && selected.entries.getOrNull(selected.queuePos)?.song?.id != previousSongId) {
            return selected.copy(lastSongPos = C.TIME_UNSET)
        }
        return selected
    }

    /** Index of the current song in playback order, or zero when the position is outside the queue. */
    private fun QueueSnapshot.queuePosShuffled(): Int {
        val pos = queuePos
        if (pos !in entries.indices) return 0
        return if (shuffled) shuffleOrder[pos] else pos
    }

    private fun QueueSnapshot.indexOfShufflePos(shufflePos: Int) = shuffleOrder.indexOf(shufflePos)

    /** Selects the song at [pos]. If [pos] is outside the queue, stores [pos] as the position. */
    private fun QueueSnapshot.withQueuePos(pos: Int) =
        copy(selectedEntryId = entries.getOrNull(pos)?.entryId, selectedIndex = pos)

    private fun QueueSnapshot.removeAt(index: Int) = copy(
        entries = entries.toMutableList().apply { removeAt(index) },
        shuffleOrder = shuffleOrder.toMutableList().apply { removeAt(index) },
    )

    /** Sets the shuffle order so that the playback order becomes [order], a list of indices of entries. */
    private fun QueueSnapshot.withShuffleOrder(order: List<Int>): QueueSnapshot {
        val positions = shuffleOrder.toMutableList()
        order.forEachIndexed { pos, i -> positions[i] = pos }
        return copy(shuffleOrder = positions)
    }

    private fun QueueSnapshot.renumberShuffleOrder() = withShuffleOrder(playbackOrder)

    private fun QueueSnapshot.shiftShuffleOrderFrom(from: Int, shift: Int): QueueSnapshot {
        val positions = shuffleOrder.toMutableList()
        playbackOrder.subList(from, playbackOrder.size).forEach { positions[it] += shift }
        return copy(shuffleOrder = positions)
    }
}
