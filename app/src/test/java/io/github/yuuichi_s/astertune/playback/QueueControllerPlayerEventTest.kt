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
import io.github.yuuichi_s.astertune.models.QueueSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

/**
 * Verifies that a song transition of the player saves the player's song as the song to show after
 * a restart, and that a closed player stays closed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class QueueControllerPlayerEventTest {
    private lateinit var database: MusicDatabase
    private lateinit var host: FakeQueueControllerHost
    private lateinit var controller: QueueController

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
        host = FakeQueueControllerHost(database)
        controller = QueueController(host, maxQueues = 5, random = Random(1))
    }

    @After
    fun tearDown() {
        runBlocking { QueueStore.flush() }
        database.close()
    }

    @Test
    fun songTransitionSavesPlayersSongAsSelected() {
        val a = controller.play("A", songs("a", "b", "c"))!!

        val result = transition(playerIndex = 2, closed = false)

        assertFalse(result.endsClosed)
        val saved = savedQueues()
        assertEquals(a.id, saved.currentQueueId)
        assertEquals("c", saved.queues.single { it.id == a.id }.selectedId())
    }

    @Test
    fun songTransitionWhileClosedWithoutMatchingQueueKeepsSelectedSong() {
        val a = controller.play("A", songs("a", "b", "c"))!!
        val b = controller.play("B", songs("d", "e", "f"))!!
        // The player holds songs that no open queue has, such as part of the current queue.
        host.setMediaItems(controller.queue(b.id)!!.playbackEntries().take(2), 1, C.TIME_UNSET)

        val result = transition(playerIndex = 1, closed = true)

        assertFalse(result.endsClosed)
        val saved = savedQueues()
        assertEquals(b.id, saved.currentQueueId)
        assertEquals("a", saved.queues.single { it.id == a.id }.selectedId())
        assertEquals("d", saved.queues.single { it.id == b.id }.selectedId())
    }

    @Test
    fun songTransitionWhileClosedWithMatchingQueueEndsClosedAndSavesPlayersSong() {
        val a = controller.play("A", songs("a", "b", "c"))!!
        controller.play("B", songs("d", "e"))
        // The player holds the songs of A, as when A is resumed from the notification.
        host.setMediaItems(controller.queue(a.id)!!.playbackEntries(), 2, C.TIME_UNSET)

        val result = transition(playerIndex = 2, closed = true)

        assertTrue(result.endsClosed)
        val saved = savedQueues()
        assertEquals(a.id, saved.currentQueueId)
        assertEquals("c", saved.queues.single { it.id == a.id }.selectedId())
    }

    private fun transition(playerIndex: Int, closed: Boolean) =
        controller.transition(host, playerIndex, closed)

    /** Waits for the saves, then reads the queues as the service does at startup. */
    private fun savedQueues() = runBlocking {
        QueueStore.flush()
        database.readQueue()
    }

    private fun QueueSnapshot.selectedId() = currentSong()?.id
}
