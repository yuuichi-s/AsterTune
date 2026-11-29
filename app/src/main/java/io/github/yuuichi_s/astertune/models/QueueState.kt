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
 */
data class QueueState(
    val queues: List<QueueSnapshot> = emptyList(),
    val currentQueueId: Long? = null,
) {
    val currentQueue: QueueSnapshot?
        get() = currentQueueId?.let { queue(it) }

    /** Returns the open queue with [id], or null if none is open. */
    fun queue(id: Long): QueueSnapshot? = queues.firstOrNull { it.id == id }
}

/**
 * A queue at one point in time.
 *
 * @param entries Songs of the queue in their original order
 * @param playOrder Entry IDs of [entries] in playback order
 * @param currentEntryId Entry ID of the current song, or null when the queue points at no song
 * @param currentPlaybackPos Playback position recorded for the current song, or null when the
 *     queue points at no song
 * @param lastSongPos Saved playback position of the current song
 * @param playlistId Song ID to continue the queue from, or null for no continuation
 * @param index Position of the queue in the queue list, as saved
 */
data class QueueSnapshot(
    val id: Long,
    val title: String,
    val entries: List<QueueEntry>,
    val playOrder: List<Long>,
    val shuffled: Boolean,
    val currentEntryId: Long?,
    val currentPlaybackPos: Int?,
    val lastSongPos: Long,
    val playlistId: String?,
    val index: Int,
) {
    val size: Int
        get() = entries.size

    /** Total duration of the songs in seconds. */
    val duration: Int
        get() = entries.sumOf { it.song.duration }

    /** Returns [entries] in playback order. */
    fun playbackEntries(): List<QueueEntry> {
        val byId = entries.associateBy { it.entryId }
        return playOrder.map { byId.getValue(it) }
    }

    /** Returns the current song if it has [mediaId], or else the first song with [mediaId]. */
    fun findSong(mediaId: String): MediaMetadata? {
        val current = entries.firstOrNull { it.entryId == currentEntryId }?.song
        if (current?.id == mediaId) return current
        return entries.firstOrNull { it.song.id == mediaId }?.song
    }
}
