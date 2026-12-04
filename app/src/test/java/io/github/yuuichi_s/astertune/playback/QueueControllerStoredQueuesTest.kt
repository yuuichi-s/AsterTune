/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import android.app.Application
import androidx.media3.common.C
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.createEmptyTestDatabase
import io.github.yuuichi_s.astertune.models.QueueState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

/**
 * Verifies that the queues read again after a scan keep playing and selecting the same songs, and
 * show the new details of the songs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class QueueControllerStoredQueuesTest {
    private lateinit var database: MusicDatabase
    private lateinit var host: FakeQueueControllerHost
    private lateinit var controller: QueueController

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
        host = FakeQueueControllerHost(database)
        controller = QueueController(
            host,
            maxQueues = 5,
            random = Random(1),
            state = MutableStateFlow(QueueState(attachment = QueueState.Attachment.ATTACHED)),
        )
    }

    @After
    fun tearDown() {
        runBlocking { QueueStore.flush() }
        database.close()
    }

    @Test
    fun songRemovedByScanKeepsPlayingSongOfQueueWithSameSongTwice() {
        val queue = controller.play("A", songs("a", "b", "a", "c"))!!
        // The player plays the second "a".
        val playing = controller.queue(queue.id)!!.playbackEntries()[2]
        host.setMediaItems(controller.queue(queue.id)!!.playbackEntries(), 2, C.TIME_UNSET)
        controller.transition(host, 2)

        // A scan deletes "b", which deletes its rows in every queue.
        runBlocking { QueueStore.flush() }
        database.openHelper.writableDatabase.apply {
            execSQL("DELETE FROM queue_song_map WHERE songId = 'b'")
            execSQL("DELETE FROM song WHERE id = 'b'")
        }
        val read = runBlocking { database.readQueue(5) }
        host.calls.clear()
        val result = controller.execute(
            QueueCommand.OpenStoredQueues(
                controller.startReload(),
                read.queues,
                read.repairedIds,
                read.currentQueueId,
                read.firstQueueIndex,
                maxQueues = 5,
                QueueCommand.PlayerPosition(songId = "a", positionMs = 0, index = 2),
            )
        )

        assertFalse(result.closePlayer)
        assertEquals(playing.entryId, controller.queueState.currentQueue?.currentEntryId)
        assertEquals(listOf("a", "a", "c"), host.songIds)
        assertEquals(playing.entryId, host.getQueueEntryAt(host.currentMediaItemIndex).entryId)
        assertEquals(emptyList<FakeQueueControllerHost.Call>(), host.calls.filter { it.name == "setMediaItems" })
    }

    @Test
    fun songChangedByScanShowsItsNewTitle() {
        controller.play("A", songs("a", "b", "c"))
        runBlocking { QueueStore.flush() }

        // A scan changes the title of "b".
        database.openHelper.writableDatabase.execSQL("UPDATE song SET title = 'b2' WHERE id = 'b'")
        openStoredQueues()

        assertEquals("b2", host.getQueueEntryAt(1).song.title)
        assertEquals("b2", controller.queueState.currentQueue?.entries?.get(1)?.song?.title)
    }

    /** Reads the stored queues and opens them, as the service does after a scan. */
    private fun openStoredQueues() {
        runBlocking { QueueStore.flush() }
        val read = runBlocking { database.readQueue(5) }
        controller.execute(
            QueueCommand.OpenStoredQueues(
                controller.startReload(),
                read.queues,
                read.repairedIds,
                read.currentQueueId,
                read.firstQueueIndex,
                maxQueues = 5,
                QueueCommand.PlayerPosition(host.currentSongId, positionMs = 0, index = host.currentMediaItemIndex),
            )
        )
    }
}
