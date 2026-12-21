/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import android.app.Application
import androidx.media3.common.MediaItem
import io.github.yuuichi_s.astertune.models.QueueEntry
import io.github.yuuichi_s.astertune.models.QueueSnapshot
import io.github.yuuichi_s.astertune.models.QueueState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class AndroidAutoQueueListTest {
    private val items = AndroidAutoBrowseItems(RuntimeEnvironment.getApplication())

    @Test
    fun queueListShowsNewestQueueFirstWithSongCounts() {
        val state = QueueState(
            queues = listOf(queue(1, "A", "a", "b"), queue(2, "B", "c"), queue(3, "C", "d")),
            currentQueueId = 2,
            attachment = QueueState.Attachment.ATTACHED,
        )

        val queues = items.queues(state)

        assertEquals(listOf("queue/3", "queue/2", "queue/1"), queues.map { it.mediaId })
        assertEquals(listOf("C", "B", "A"), queues.map { it.title() })
        assertEquals(
            listOf("1 song", "1 song · Now playing", "2 songs"),
            queues.map { it.mediaMetadata.subtitle.toString() }
        )
    }

    @Test
    fun queueListShowsNoQueueAsPlayingWhilePlayerIsClosed() {
        val state = QueueState(
            queues = listOf(queue(1, "A", "a")),
            currentQueueId = 1,
            attachment = QueueState.Attachment.DISMISSED,
        )

        assertEquals(listOf("1 song"), items.queues(state).map { it.mediaMetadata.subtitle.toString() })
    }

    private fun MediaItem.title() = mediaMetadata.title.toString()

    private fun queue(id: Long, title: String, vararg ids: String): QueueSnapshot {
        val entries = songs(*ids).map { QueueEntry(it) }
        return QueueSnapshot(
            id = id,
            title = title,
            entries = entries,
            shuffleOrder = ids.indices.toList(),
            shuffled = false,
            selectedEntryId = entries.firstOrNull()?.entryId,
            selectedIndex = 0,
            lastSongPos = 0,
            playlistId = null,
            index = id.toInt() - 1,
        )
    }
}
