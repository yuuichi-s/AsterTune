/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import androidx.media3.common.C
import androidx.media3.common.Player
import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.models.QueueEntry
import io.github.yuuichi_s.astertune.models.QueueSnapshot
import io.github.yuuichi_s.astertune.models.QueueState
import kotlin.random.Random

/** How adding songs to the queue with a title changes the queue list, as chosen by [QueueReducer.addQueueCase]. */
sealed interface AddQueueCase {
    /** No queue has the title. A new queue is created. */
    data object New : AddQueueCase

    /** The songs of [queueId] are replaced. */
    data class Replace(val queueId: Long) : AddQueueCase

    /** [queueId] already has the songs. Only the selected song changes. */
    data class SelectOnly(val queueId: Long) : AddQueueCase

    /** The songs missing from [queueId] are added. */
    data class AddMissing(val queueId: Long) : AddQueueCase

    /** The songs are appended to [queueId]. */
    data class Append(val queueId: Long) : AddQueueCase
}

/**
 * Operations on queues and the queue list. Each returns the changed value and does not touch the
 * player or the database.
 */
object QueueReducer {

    /**
     * Queues opened from [queues]: the current queue and the newest others, at most [maxQueues].
     *
     * @param queues Queues, oldest first
     * @param currentQueueId ID of the current queue. The last open queue becomes current if no
     *     open queue has it.
     */
    fun openQueues(
        queues: List<QueueSnapshot>,
        maxQueues: Int,
        minFirstQueueIndex: Int,
        currentQueueId: Long?,
    ): OpenQueues {
        val firstOpen = (queues.size - maxQueues).coerceAtLeast(0)
        val currentIndex = queues.indexOfFirst { it.id == currentQueueId }
        // The current queue takes the place of the oldest open queue.
        val open = if (maxQueues > 0 && currentIndex in 0 until firstOpen) {
            listOf(queues[currentIndex]) + queues.subList(firstOpen + 1, queues.size)
        } else {
            queues.subList(firstOpen, queues.size).toList()
        }

        val closed = queues.filter { q -> open.none { it === q } }
        val current = open.firstOrNull { it.id == currentQueueId } ?: open.lastOrNull()
        return OpenQueues(
            QueueState(open, current?.id),
            maxOf(minFirstQueueIndex, closed.maxOfOrNull { it.index + 1 } ?: 0),
        )
    }

    /**
     * Queues selected to remain open.
     *
     * @param firstQueueIndex Index saved for the first open queue. The other open queues follow it.
     */
    data class OpenQueues(val state: QueueState, val firstQueueIndex: Int)

    /**
     * Gives the songs of [queues] the entry IDs of the same songs in the open queues of [state], so
     * that the player keeps playing its items.
     *
     * - Songs are matched in order, so a song that appears twice keeps both entry IDs.
     * - A song without a match keeps its own entry ID.
     * - An unchanged song keeps the matched entry, so the player does not replace it.
     */
    fun keepEntryIds(state: QueueState, queues: List<QueueSnapshot>): List<QueueSnapshot> = queues.map { q ->
        val open = state.queue(q.id) ?: return@map q
        var from = 0
        val entries = q.entries.map { e ->
            val match = (from until open.entries.size).firstOrNull { open.entries[it].song.id == e.song.id }
            if (match == null) {
                e
            } else {
                from = match + 1
                val kept = open.entries[match]
                if (e.song.hasSameDetails(kept.song)) kept else QueueEntry(e.song, kept.entryId)
            }
        }
        q.copy(entries = entries, selectedEntryId = q.selectedEntryId?.let { entries.getOrNull(q.queuePos)?.entryId })
    }

    /**
     * Whether a result of the load [loadId] applies: the load is [QueueState.activeLoad], and the
     * queue the results go to, if any, is still current.
     */
    fun appliesLoadResult(state: QueueState, loadId: Long): Boolean {
        val load = state.activeLoad ?: return false
        return load.id == loadId && (load.queueId == null || load.queueId == state.currentQueueId)
    }

    /** Moves the queue with [id] to the end of the queue list and makes it current. */
    fun selectQueue(state: QueueState, id: Long, firstQueueIndex: Int): QueueState {
        val queue = state.queue(id) ?: return state
        val queues = state.queues.filter { it.id != id } + queue
        return QueueState(renumber(queues, firstQueueIndex), id)
    }

    /**
     * Moves a queue in the queue list. The current queue stays current.
     *
     * @param fromIndex Index of the queue to move
     * @param toIndex Destination queue index
     */
    fun moveQueue(state: QueueState, fromIndex: Int, toIndex: Int, firstQueueIndex: Int): QueueState {
        val queues = state.queues.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
        return state.copy(queues = renumber(queues, firstQueueIndex))
    }

    /**
     * Removes the queue with [id]. If it is the current queue, the queue above it becomes
     * current, or no queue if there is none above.
     */
    fun deleteQueue(state: QueueState, id: Long): QueueState {
        val index = state.queues.indexOfFirst { it.id == id }
        if (index < 0) return state
        val currentIndex = state.queues.indexOfFirst { it.id == state.currentQueueId }
        val queues = state.queues.toMutableList().apply { removeAt(index) }
        val newCurrentIndex = if (index <= currentIndex) currentIndex - 1 else currentIndex
        return QueueState(queues, queues.getOrNull(newCurrentIndex)?.id)
    }

    /**
     * Makes current the open queue whose songs in playback order match [playerSongIds], preferring
     * the current queue. Another queue is moved to the end of the queue list as [selectQueue] does.
     * Without a current queue, the last queue becomes current even if no queue matches.
     */
    fun selectQueueOfPlayer(state: QueueState, playerSongIds: List<String>, firstQueueIndex: Int): QueueOfPlayer {
        fun inPlayer(q: QueueSnapshot) = q.playbackEntries().map { it.song.id } == playerSongIds
        if (state.currentQueue?.let { inPlayer(it) } == true) return QueueOfPlayer(state, found = true, moved = false)
        val resolved = selectLastIfNoCurrent(state)
        val q = resolved.queues.lastOrNull { inPlayer(it) } ?: return QueueOfPlayer(resolved, found = false, moved = false)
        return QueueOfPlayer(selectQueue(resolved, q.id, firstQueueIndex), found = true, moved = true)
    }

    /**
     * Result of matching an open queue to the player's songs.
     *
     * @param found Whether a queue matches the player's songs
     * @param moved Whether that queue was moved to the end of the queue list
     */
    data class QueueOfPlayer(val state: QueueState, val found: Boolean, val moved: Boolean)

    /**
     * How the queues change when the player moves to another song.
     * 1. If the player is closed and has a song, the closed state ends if [selectQueueOfPlayer]
     *    finds a queue.
     * 2. Unless the player stays closed, the player's song is selected in the current queue, found
     *    by its entry ID. Selecting a different song clears the saved playback position. Without a
     *    current queue, the last queue becomes current and no song is selected.
     * 3. With the current queue shuffled and repeat all, the player never reaches its end, so
     *    moving to its last song automatically or by seeking asks for a reshuffle.
     *
     * @param playerSongIds Returns the song IDs of the player's songs. Called only in step 1.
     */
    fun songTransition(
        state: QueueState,
        transition: QueueCommand.SongTransition,
        playerSongIds: () -> List<String>,
        firstQueueIndex: Int,
    ): SongTransition {
        var s = state
        var moved = false
        var endsClosed = false
        if (transition.closed && transition.hasSong) {
            val selection = selectQueueOfPlayer(s, playerSongIds(), firstQueueIndex)
            s = selection.state
            moved = selection.moved
            endsClosed = selection.found
        }

        var selectedQueueId: Long? = null
        if (transition.hasSong && (!transition.closed || endsClosed)) {
            val q = s.currentQueue
            if (q == null) {
                s = selectLastIfNoCurrent(s)
            } else {
                val index = q.playbackEntries().indexOfFirst { it.entryId == transition.entryId }
                if (transition.entryId != null && index >= 0) {
                    val selected = selectSong(q, index)
                    s = s.copy(queues = s.queues.map { if (it.id == q.id) selected else it })
                    selectedQueueId = q.id
                }
            }
        }

        val reshuffle = transition.playerIndex == transition.playerSongCount - 1 &&
                (transition.reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                        transition.reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) &&
                s.currentQueue?.shuffled == true && transition.repeatMode == Player.REPEAT_MODE_ALL
        return SongTransition(s, moved, selectedQueueId, QueueCommand.SongTransitionResult(endsClosed, reshuffle))
    }

    /**
     * Queue changes and follow-up actions for a player's song transition.
     *
     * @param moved Whether the current queue was moved to the end of the queue list
     * @param selectedQueueId ID of the queue whose song was selected, or null if none was
     */
    data class SongTransition(
        val state: QueueState,
        val moved: Boolean,
        val selectedQueueId: Long?,
        val result: QueueCommand.SongTransitionResult,
    )

    private fun selectLastIfNoCurrent(state: QueueState): QueueState =
        if (state.currentQueue == null) state.copy(currentQueueId = state.queues.lastOrNull()?.id) else state

    fun renameQueue(state: QueueState, id: Long, name: String): QueueState =
        state.copy(queues = state.queues.map { if (it.id == id) it.copy(title = name) else it })

    /**
     * Updates the metadata of all queue entries with the same song ID as [song].
     *
     * Preserves entry IDs and reuses unchanged entries and queues.
     * Returns [state] itself if nothing changes.
     */
    fun replaceSong(state: QueueState, song: MediaMetadata): QueueState {
        fun QueueEntry.outdated() = this.song.id == song.id && !this.song.hasSameDetails(song)
        if (state.queues.none { q -> q.entries.any { it.outdated() } }) return state

        return state.copy(queues = state.queues.map { q ->
            if (q.entries.none { it.outdated() }) {
                q
            } else {
                q.copy(entries = q.entries.map { if (it.outdated()) it.copy(song = song) else it })
            }
        })
    }

    /**
     * Removes a song as [removeSong] on a queue does. Removing the last song removes the queue as
     * [deleteQueue] does.
     *
     * @param q Queue to remove the song from
     * @return The queue list, the queue, and whether a song was removed
     */
    fun removeSong(state: QueueState, q: QueueSnapshot, index: Int, playingIndex: Int): SongRemoval {
        val (queue, removed) = removeSong(q, index, playingIndex)
        val queues = if (queue.entries.isEmpty()) {
            deleteQueue(state, q.id)
        } else {
            state.copy(queues = state.queues.map { if (it.id == q.id) queue else it })
        }
        return SongRemoval(queues, queue, removed)
    }

    /**
     * Queue changes and result of removing a song.
     *
     * @param queue The queue after the removal, empty if its last song was removed
     */
    data class SongRemoval(val state: QueueState, val queue: QueueSnapshot, val removed: Boolean)

    /**
     * ID of the queue to remove before adding a queue to [state] with [maxQueues] open queues at
     * most, or null below the limit. It is the oldest queue other than the current one, or the
     * current one if it is the only queue.
     *
     * @throws NoSuchElementException if [state] has no queue and [maxQueues] is zero
     */
    fun queueToRemoveAtLimit(state: QueueState, maxQueues: Int): Long? {
        if (state.queues.size < maxQueues) return null
        val currentId = state.currentQueueId
        return (state.queues.firstOrNull { it.id != currentId } ?: state.queues.first()).id
    }

    /** Makes the queue with [id] current if [state] has no current queue. */
    fun selectIfNoCurrent(state: QueueState, id: Long): QueueState =
        if (state.currentQueueId == null) state.copy(currentQueueId = id) else state

    /**
     * Chooses how adding [mediaList] to the queue titled [title] changes the queue list, or null for
     * an empty [mediaList]. The first matching case applies:
     * 1. No queue has [title]: [AddQueueCase.New].
     * 2. [replace] is true: [AddQueueCase.Replace].
     * 3. [forceInsert] is false, every song ID of [mediaList] is in the queue, and the sizes
     *    match: [AddQueueCase.SelectOnly].
     * 4. [delta] is true: [AddQueueCase.AddMissing].
     * 5. Otherwise: [AddQueueCase.Append].
     */
    fun addQueueCase(
        state: QueueState,
        title: String,
        mediaList: List<MediaMetadata?>,
        forceInsert: Boolean,
        replace: Boolean,
        delta: Boolean,
    ): AddQueueCase? {
        if (mediaList.isEmpty()) return null
        val match = state.queues.firstOrNull { it.title == title } ?: return AddQueueCase.New
        val containsAll = mediaList.all { s -> match.entries.any { s?.id == it.song.id } }
        return when {
            replace -> AddQueueCase.Replace(match.id)
            containsAll && match.size == mediaList.size && !forceInsert -> AddQueueCase.SelectOnly(match.id)
            delta -> AddQueueCase.AddMissing(match.id)
            else -> AddQueueCase.Append(match.id)
        }
    }

    /**
     * Adds a queue of the songs of [mediaList] to the end of the queue list. The current queue
     * does not change.
     *
     * @param mediaList Songs of the queue; null entries are omitted
     * @param startIndex Index of the song to select
     */
    fun newQueue(
        state: QueueState,
        id: Long,
        title: String,
        mediaList: List<MediaMetadata?>,
        startIndex: Int,
        playlistId: String?,
        firstQueueIndex: Int,
    ): QueueState {
        val entries = mediaList.filterNotNull().map { QueueEntry(it) }
        val queue = QueueSnapshot(
            id = id,
            title = title,
            entries = entries,
            shuffleOrder = List(entries.size) { it },
            shuffled = false,
            selectedEntryId = null,
            selectedIndex = -1,
            lastSongPos = C.TIME_UNSET,
            playlistId = playlistId,
            index = maxOf(firstQueueIndex, (state.queues.maxOfOrNull { it.index } ?: -1) + 1),
        ).withQueuePos(startIndex)
        return state.copy(queues = state.queues + queue)
    }

    /**
     * Replaces the songs with those of [mediaList] and turns shuffle off.
     *
     * @param mediaList Songs; null entries are omitted
     * @param startIndex Index of the song to select
     */
    fun replaceSongs(q: QueueSnapshot, mediaList: List<MediaMetadata?>, startIndex: Int): QueueSnapshot {
        val songs = mediaList.withIndex().filter { it.value != null }
        return q.copy(
            entries = songs.map { QueueEntry(it.value!!) },
            shuffleOrder = songs.map { it.index },
            shuffled = false,
        ).withQueuePos(startIndex, previousSongId = q.entries.getOrNull(q.queuePos)?.song?.id)
    }

    /**
     * Selects the first song with the ID of the song of [mediaList] at [startIndex], if any.
     *
     * @throws IndexOutOfBoundsException if [startIndex] is outside [mediaList]
     */
    fun selectListedSong(q: QueueSnapshot, mediaList: List<MediaMetadata?>, startIndex: Int): QueueSnapshot {
        val id = mediaList[startIndex]?.id
        val index = q.entries.indexOfFirst { it.song.id == id }
        return if (index >= 0) q.withQueuePos(index) else q
    }

    /**
     * Adds the songs of [mediaList] whose IDs are not in the queue to the end of the playback
     * order, then selects a song as [selectListedSong] does.
     */
    fun addMissingSongs(q: QueueSnapshot, mediaList: List<MediaMetadata?>, startIndex: Int): QueueSnapshot {
        val missing = mediaList.filterNotNull().filter { s -> q.entries.none { s.id == it.song.id } }
        return selectListedSong(addSongs(q, q.size, missing), mediaList, startIndex)
    }

    /**
     * Sets the song ID used to continue the queue, or clears it when [playlistId] is null.
     */
    fun withPlaylistId(q: QueueSnapshot, playlistId: String?): QueueSnapshot = q.copy(playlistId = playlistId)

    fun withLastSongPos(q: QueueSnapshot, positionMs: Long): QueueSnapshot = q.copy(lastSongPos = positionMs)

    /** Sets the index of each of [queues] to its position after [firstQueueIndex]. */
    private fun renumber(queues: List<QueueSnapshot>, firstQueueIndex: Int) =
        queues.mapIndexed { i, q -> if (q.index == firstQueueIndex + i) q else q.copy(index = firstQueueIndex + i) }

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
            s = s.withQueuePos(
                if (s.shuffled) s.indexOfShufflePos(newQueuePos) else newQueuePos,
                previousSongId = currentEntry?.song?.id,
            )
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
     */
    fun selectSong(q: QueueSnapshot, index: Int): QueueSnapshot {
        val repaired = repairPosition(q)
        if (repaired.queuePosShuffled() == index) return repaired

        return repaired.withQueuePos(
            if (repaired.shuffled) repaired.indexOfShufflePos(index) else index,
            previousSongId = q.entries.getOrNull(q.queuePos)?.song?.id,
        )
    }

    /** Index of the current song in playback order, or zero when the position is outside the queue. */
    private fun QueueSnapshot.queuePosShuffled(): Int {
        val pos = queuePos
        if (pos !in entries.indices) return 0
        return if (shuffled) shuffleOrder[pos] else pos
    }

    private fun QueueSnapshot.indexOfShufflePos(shufflePos: Int) = shuffleOrder.indexOf(shufflePos)

    /** Selects the song at [pos]. If [pos] is outside the queue, stores [pos] as the position. */
    private fun QueueSnapshot.withQueuePos(
        pos: Int,
        previousSongId: String? = entries.getOrNull(queuePos)?.song?.id,
    ): QueueSnapshot {
        val songId = entries.getOrNull(pos)?.song?.id
        val selected = copy(selectedEntryId = entries.getOrNull(pos)?.entryId, selectedIndex = pos)
        return if (songId != null && songId == previousSongId) selected else selected.copy(lastSongPos = C.TIME_UNSET)
    }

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
