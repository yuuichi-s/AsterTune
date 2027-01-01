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
import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.models.QueueState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

/**
 * Verifies the player, the closed state, and the queue saved as current after the player is
 * closed, and what the player shows when the queues are first loaded.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class QueueControllerClosingTest {
    private lateinit var database: MusicDatabase
    private lateinit var host: FakeQueueControllerHost
    private lateinit var controller: QueueController
    private var closedCount = 0

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
        host = FakeQueueControllerHost(database)
        controller = QueueController(
            host,
            maxQueues = 5,
            random = Random(1),
            state = MutableStateFlow(QueueState(attachment = QueueState.Attachment.ATTACHED)),
            onClosed = { closedCount++ },
        )
    }

    @After
    fun tearDown() {
        runBlocking { QueueStore.flush() }
        database.close()
    }

    @Test
    fun closingPlayerKeepsQueueToResume() {
        controller.play("A", songs("a"))
        val b = controller.play("B", songs("b", "c"))!!

        controller.execute(QueueCommand.ClosePlayer(host.closing(positionMs = 12_000)))

        assertClosed()
        val saved = readBack()
        assertEquals(b.id, saved.currentQueueId)
        assertEquals(12_000L, saved.queues.single { it.id == b.id }.lastSongPos)
    }

    @Test
    fun deletingCurrentQueueWithNoQueueAboveClosesWithoutCurrentQueue() {
        controller.play("A", songs("a"))
        val b = controller.play("B", songs("b"))!!
        controller.execute(QueueCommand.MoveQueue(1, 0))

        assertTrue(controller.execute(QueueCommand.DeleteQueue(b.id, host.closing(), QueueCommand.Start.SAVED_POSITION)))

        assertClosed()
        assertNull(controller.queueState.currentQueueId)
        val saved = readBack()
        assertEquals(listOf("A"), saved.queues.map { it.title })
        assertNull(saved.currentQueueId)
    }

    @Test
    fun scanEmptyingCurrentQueueWithNoQueueAboveClosesPlayer() {
        val a = controller.play("A", songs("a", "b"))!!
        controller.play("B", songs("c"))
        controller.execute(QueueCommand.LoadQueue(a.id, QueueCommand.Start.SAVED_POSITION))
        controller.execute(QueueCommand.MoveQueue(1, 0))

        // A scan deletes the songs of A, which deletes their rows in every queue.
        runBlocking { QueueStore.flush() }
        database.openHelper.writableDatabase.apply {
            execSQL("DELETE FROM queue_song_map WHERE songId IN ('a', 'b')")
            execSQL("DELETE FROM song WHERE id IN ('a', 'b')")
        }
        val read = runBlocking { database.readQueue(5) }
        val result = controller.execute(
            QueueCommand.OpenStoredQueues(
                controller.startReload(),
                read.queues,
                read.repairedIds,
                read.currentQueueId,
                read.firstQueueIndex,
                maxQueues = 5,
                QueueCommand.PlayerPosition(songId = host.currentSongId, positionMs = 0, index = host.currentMediaItemIndex),
            )
        )

        assertTrue(result.closePlayer)
        assertClosed()
        assertNull(readBack().currentQueueId)
    }

    @Test
    fun firstLoadShowsSelectedSongAtBeginning() {
        saveQueueStoppedOnSecondSong()
        host = FakeQueueControllerHost(database)
        controller = QueueController(host, maxQueues = 5, random = Random(1))

        openStoredQueues()
        controller.execute(QueueCommand.LoadIntoEmptyPlayer)

        assertEquals(
            listOf(FakeQueueControllerHost.Call("setMediaItems", listOf(listOf("a", "b", "c"), 1, C.TIME_UNSET))),
            host.calls.filter { it.name == "setMediaItems" }
        )
    }

    @Test
    fun firstLoadKeepsClosedPlayerEmpty() {
        saveQueueStoppedOnSecondSong()
        host = FakeQueueControllerHost(database)
        controller = QueueController(host, maxQueues = 5, random = Random(1))

        controller.execute(QueueCommand.RestoreClosed)
        openStoredQueues()
        controller.execute(QueueCommand.LoadIntoEmptyPlayer)

        assertEquals(emptyList<String>(), host.songIds)
        assertEquals(QueueState.Attachment.DISMISSED, controller.queueState.attachment)
    }

    @Test
    fun reopenedAppShowsPreviousSongUnlessPlayerWasClosed() {
        saveQueueStoppedOnSecondSong()

        assertEquals("b", songShownAfterRestart(closed = false))
        assertNull(songShownAfterRestart(closed = true))
    }

    private fun songShownAfterRestart(closed: Boolean): String? {
        host = FakeQueueControllerHost(database)
        controller = QueueController(host, maxQueues = 5, random = Random(1))
        if (closed) controller.execute(QueueCommand.RestoreClosed)
        openStoredQueues()
        return runBlocking { OpenQueues(controller).songToShowInEmptyPlayer() }?.id
    }

    private class OpenQueues(private val controller: QueueController) : SessionQueues {
        override suspend fun loadedQueueState() = controller.queueState
        override suspend fun queueToResume(forPlayback: Boolean) =
            controller.queueState.currentQueue?.let { MusicService.QueueToResume(it, open = true) }

        override suspend fun loadOpenQueue(queueId: Long) = null
        override suspend fun loadCurrentQueue() = null
        override suspend fun addControllerQueue(title: String, songs: List<MediaMetadata?>, startIndex: Int) = null
    }

    private fun assertClosed() {
        assertEquals(emptyList<String>(), host.songIds)
        assertEquals(QueueState.Attachment.DISMISSED, controller.queueState.attachment)
        assertEquals(1, closedCount)
    }

    /** Saves queue A with its second song selected and stopped partway. */
    private fun saveQueueStoppedOnSecondSong() {
        controller.play("A", songs("a", "b", "c"), startIndex = 1)
        controller.execute(QueueCommand.PlaybackStopped("b", 30_000))
        runBlocking { QueueStore.flush() }
    }

    /** Opens the saved queues as the service does when it starts. */
    private fun openStoredQueues() {
        val read = runBlocking { database.readQueue(5) }
        controller.execute(
            QueueCommand.OpenStoredQueues(
                controller.startReload(),
                read.queues,
                read.repairedIds,
                read.currentQueueId,
                read.firstQueueIndex,
                maxQueues = 5,
                QueueCommand.PlayerPosition(songId = null, positionMs = 0, index = 0),
            )
        )
    }

    /** Waits for the saves, then reads the queues as the service does at startup. */
    private fun readBack() = runBlocking {
        QueueStore.flush()
        database.readQueue()
    }
}
