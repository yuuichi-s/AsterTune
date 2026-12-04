/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.models

/**
 * Open queues, oldest first.
 *
 * @param currentQueueId ID of the current queue, or null if there is none
 * @param activeLoad The last load of songs started, or null if none was started or the player
 *     was closed after it
 */
data class QueueState(
    val queues: List<QueueSnapshot> = emptyList(),
    val currentQueueId: Long? = null,
    val attachment: Attachment = Attachment.UNLOADED,
    val activeLoad: ActiveLoad? = null,
) {
    /**
     * A load of songs that runs in the background.
     *
     * @param id ID that the results of the load carry
     * @param queueId ID of the queue the results go to, or null until a result creates it
     */
    data class ActiveLoad(val id: Long, val queueId: Long?)

    enum class Attachment {
        /** The queues are not loaded, and the player is not closed. */
        UNLOADED,

        /** The queues are loaded, and the player is open. */
        ATTACHED,

        /** The player is closed. */
        DISMISSED,
    }

    val currentQueue: QueueSnapshot?
        get() = currentQueueId?.let { queue(it) }

    /** Returns the open queue with [id], or null if none is open. */
    fun queue(id: Long): QueueSnapshot? = queues.firstOrNull { it.id == id }
}

/**
 * A queue at one point in time.
 *
 * @param entries Songs of the queue in their original order
 * @param shuffleOrder Position of each entry of [entries] in the shuffled order. Values can
 *     repeat or have gaps. Entries with the same value play in their original order.
 * @param selectedEntryId Entry ID of the selected song. Null means the selection is stored as
 *     the index [selectedIndex].
 * @param selectedIndex Index of the song when it was selected. It is the position while
 *     [selectedEntryId] is null, and can be outside [entries].
 * @param lastSongPos Saved playback position of the current song. Selecting another song clears it.
 * @param playlistId Song ID to continue the queue from, or null for no continuation
 * @param index Position of the queue in the queue list, as saved
 */
data class QueueSnapshot(
    val id: Long,
    val title: String,
    val entries: List<QueueEntry>,
    val shuffleOrder: List<Int>,
    val shuffled: Boolean,
    val selectedEntryId: Long?,
    val selectedIndex: Int,
    val lastSongPos: Long,
    val playlistId: String?,
    val index: Int,
) {
    val size: Int
        get() = entries.size

    /** Index of the current song in [entries]. Can be outside [entries]. */
    val queuePos: Int by lazy {
        if (selectedEntryId == null) selectedIndex else entries.indexOfFirst { it.entryId == selectedEntryId }
    }

    /** Indices of [entries] in playback order. */
    val playbackOrder: List<Int> by lazy {
        if (shuffled) entries.indices.sortedBy { shuffleOrder[it] } else entries.indices.toList()
    }

    /** Entry IDs of [entries] in playback order. */
    val playOrder: List<Long> by lazy { playbackOrder.map { entries[it].entryId } }

    /** Entry ID of the current song, or null when [queuePos] is outside [entries]. */
    val currentEntryId: Long?
        get() = entries.getOrNull(queuePos)?.entryId

    /** Position of the current song in playback order, or null when [queuePos] is outside [entries]. */
    val currentPlaybackPos: Int?
        get() = queuePos.takeIf { it in entries.indices }?.let { if (shuffled) shuffleOrder[it] else it }

    /** Total duration of the songs in seconds. */
    val duration: Int
        get() = entries.sumOf { it.song.duration }

    /** Returns [entries] in playback order. */
    fun playbackEntries(): List<QueueEntry> = playbackOrder.map { entries[it] }

    /** Returns the current song, or the first song when [queuePos] is outside [entries]. */
    fun currentSong(): MediaMetadata? = entries.getOrNull(queuePos.takeIf { it in entries.indices } ?: 0)?.song

    /** Returns the current song if it has [mediaId], or else the first song with [mediaId]. */
    fun findSong(mediaId: String): MediaMetadata? {
        val current = entries.getOrNull(queuePos)?.song
        if (current?.id == mediaId) return current
        return entries.firstOrNull { it.song.id == mediaId }?.song
    }
}
