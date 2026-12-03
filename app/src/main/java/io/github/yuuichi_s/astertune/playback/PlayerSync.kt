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

/** Writes a queue's songs to the player. Main thread only. */
class PlayerSync(private val host: QueueControllerHost) {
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

    /** Does what [load] does, but writes only the differences while the player is on the entry at [queuePos]. */
    fun update(entries: List<QueueEntry>, queuePos: Int, startPositionMs: Long) {
        val currentEntry = if (host.mediaItemCount > 0) {
            host.getQueueEntryAt(host.currentMediaItemIndex)
        } else {
            null
        }

        if (currentEntry != null && currentEntry.entryId == entries.getOrNull(queuePos)?.entryId) {
            sync(entries)
        } else {
            load(entries, queuePos, startPositionMs)
        }
    }

    /**
     * Makes [entries] the player's playlist. Matches items to entries by entry ID and changes only
     * the items that differ. The current item stays current unless it is removed.
     *
     * @param entries Songs in playback order, each with a different entry ID
     */
    fun sync(entries: List<QueueEntry>) {
        val targetIndexOf = HashMap<Long, Int>(entries.size)
        entries.forEachIndexed { index, entry -> targetIndexOf[entry.entryId] = index }

        // The player's items, updated along with each change below.
        val items = MutableList(host.mediaItemCount) { host.getQueueEntryAt(it) }

        // Remove items whose entries are not in [entries], and repeated entries.
        val seen = HashSet<Long>()
        val keep = items.map { it != null && it.entryId in targetIndexOf && seen.add(it.entryId) }
        var end = items.size
        while (end > 0) {
            if (keep[end - 1]) {
                end--
                continue
            }
            var start = end - 1
            while (start > 0 && !keep[start - 1]) start--
            host.removeMediaItems(start, end)
            items.subList(start, end).clear()
            end = start
        }

        // Leave the most items that are already in order where they are. Move each other item to
        // just after the nearest earlier entry already placed.
        val placed = HashSet<Int>(longestIncreasingSubsequence(items.map { targetIndexOf.getValue(it!!.entryId) }))
        fun playerIndexOf(entryId: Long) = items.indexOfFirst { it!!.entryId == entryId }
        for ((target, entry) in entries.withIndex()) {
            if (target in placed) continue

            val from = playerIndexOf(entry.entryId)
            if (from < 0) continue

            val before = (target - 1 downTo 0).firstOrNull { it in placed }
            val to = when {
                before == null -> 0
                else -> playerIndexOf(entries[before].entryId).let { if (from < it) it else it + 1 }
            }

            if (from != to) {
                host.moveMediaItem(from, to)
                items.add(to, items.removeAt(from))
            }
            placed.add(target)
        }

        // Add the new entries, and replace items whose entry was updated. ExoPlayer updates a range
        // in place only if no item changes its song.
        val held = items.mapTo(HashSet()) { it!!.entryId }
        fun updatedWithSameSong(i: Int): Boolean {
            val item = items.getOrNull(i) ?: return false
            return item.entryId == entries[i].entryId && item != entries[i] && item.song.id == entries[i].song.id
        }
        var index = 0
        while (index < entries.size) {
            val entry = entries[index]
            val item = items.getOrNull(index)
            if (item != null && item.entryId == entry.entryId) {
                if (item == entry) {
                    index++
                    continue
                }
                var replaceEnd = index + 1
                if (updatedWithSameSong(index)) {
                    while (replaceEnd < entries.size && updatedWithSameSong(replaceEnd)) replaceEnd++
                }
                val replaced = entries.subList(index, replaceEnd)
                host.replaceMediaItems(index, replaceEnd, replaced)
                replaced.forEachIndexed { i, e -> items[index + i] = e }
                index = replaceEnd
            } else {
                var addEnd = index
                while (addEnd < entries.size && entries[addEnd].entryId !in held) addEnd++
                val added = entries.subList(index, addEnd)
                host.addMediaItems(index, added)
                items.addAll(index, added)
                index = addEnd
            }
        }
    }

    /** Returns the values in one longest strictly increasing subsequence of [values]. */
    private fun longestIncreasingSubsequence(values: List<Int>): Set<Int> {
        // tails[k] is the index of the smallest value that ends an increasing subsequence of length k + 1.
        val tails = ArrayList<Int>()
        val previous = IntArray(values.size) { -1 }
        for ((i, value) in values.withIndex()) {
            var low = 0
            var high = tails.size
            while (low < high) {
                val mid = (low + high) / 2
                if (values[tails[mid]] < value) low = mid + 1 else high = mid
            }
            if (low > 0) previous[i] = tails[low - 1]
            if (low == tails.size) tails.add(i) else tails[low] = i
        }
        val subsequence = HashSet<Int>(tails.size)
        var i = tails.lastOrNull() ?: -1
        while (i >= 0) {
            subsequence.add(values[i])
            i = previous[i]
        }
        return subsequence
    }
}
