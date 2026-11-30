/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.google.common.util.concurrent.ListenableFuture
import io.github.yuuichi_s.astertune.extensions.queueEntry

/**
 * The player that the media session controls. Forwards to [player], except that songs the
 * session sets from queue entries first go to [onSetQueueEntries].
 *
 * @param onSetQueueEntries Called with the entry IDs, in order, before songs that all carry a
 *     queue entry are set on [player]
 */
class SessionPlayer(
    player: Player,
    private val onSetQueueEntries: (entryIds: List<Long>) -> Unit,
) : ForwardingSimpleBasePlayer(player) {
    override fun handleSetMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<*> {
        val entryIds = mediaItems.mapNotNull { it.queueEntry?.entryId }
        if (entryIds.isNotEmpty() && entryIds.size == mediaItems.size) {
            onSetQueueEntries(entryIds)
        }
        return super.handleSetMediaItems(mediaItems, startIndex, startPositionMs)
    }
}
