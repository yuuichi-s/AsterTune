/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback.queues

import io.github.yuuichi_s.astertune.models.MediaMetadata

/** A list of songs that [fetch] returns when the queue loads. */
class FetchingListQueue(
    override val playlistId: String? = null,
    private val title: String? = null,
    override val startShuffled: Boolean = false,
    private val fetch: suspend () -> List<MediaMetadata>,
) : Queue {
    override val preloadItem: MediaMetadata? = null
    override suspend fun getInitialStatus() = Queue.Status(title, fetch(), 0)
    override fun hasNextPage(): Boolean = false
    override suspend fun nextPage() = throw UnsupportedOperationException()
}
