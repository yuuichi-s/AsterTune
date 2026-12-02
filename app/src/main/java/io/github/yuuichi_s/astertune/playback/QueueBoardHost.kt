/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.models.QueueEntry

/**
 * Player, settings, and database used by [QueueBoard].
 *
 * Player members follow the semantics of the same-named
 * [androidx.media3.common.Player] members, with songs given as [QueueEntry].
 */
interface QueueBoardHost {
    val mediaItemCount: Int
    val currentMediaItemIndex: Int

    /** Song ID of the player item at [index]. */
    fun getMediaItemIdAt(index: Int): String

    /** Song ID of the current player item, or null if there is none. */
    val currentSongId: String?

    /** Queue entry of the player item at [index], or null if the item was not made from one. */
    fun getQueueEntryAt(index: Int): QueueEntry?

    fun setMediaItems(entries: List<QueueEntry>)
    fun setMediaItems(entries: List<QueueEntry>, startIndex: Int, startPositionMs: Long)
    fun addMediaItems(entries: List<QueueEntry>)
    fun addMediaItems(index: Int, entries: List<QueueEntry>)
    fun moveMediaItem(currentIndex: Int, newIndex: Int)
    fun removeMediaItems(fromIndex: Int, toIndex: Int)
    fun replaceMediaItems(fromIndex: Int, toIndex: Int, entries: List<QueueEntry>)

    /** Called after a queue has been loaded into the player. Main thread only. */
    fun onQueueLoaded()

    /** Whether the "persistent queue" setting is enabled. */
    fun persistQueues(): Boolean

    /** Saves whether the player is closed, and returns once it is saved. Called off the main thread. */
    fun savePlayerDismissed(dismissed: Boolean)

    val database: MusicDatabase
}
