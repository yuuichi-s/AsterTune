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
import androidx.media3.common.Player
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.createEmptyTestDatabase
import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.models.QueueEntry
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
    private lateinit var host: FakeQueueBoardHost
    private lateinit var board: QueueBoard
    private lateinit var controller: QueueController

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
        host = FakeQueueBoardHost(database)
        board = QueueBoard(host, maxQueues = 5, random = Random(1))
        controller = QueueController({ board }, {}, {})
    }

    @After
    fun tearDown() {
        runBlocking { board.flushDatabaseWrites() }
        database.close()
    }

    @Test
    fun songTransitionSavesPlayersSongAsSelected() {
        val a = board.addQueue("A", songs("a", "b", "c"))!!
        board.setCurrQueue(a.id)

        val result = transition(playerIndex = 2, closed = false)

        assertFalse(result.endsClosed)
        val saved = savedQueues()
        assertEquals(a.id, saved.currentQueueId)
        assertEquals("c", saved.queues.single { it.id == a.id }.selectedId())
    }

    @Test
    fun songTransitionWhileClosedWithoutMatchingQueueKeepsSelectedSong() {
        val a = board.addQueue("A", songs("a", "b", "c"))!!
        val b = board.addQueue("B", songs("d", "e", "f"))!!
        board.setCurrQueue(b.id)
        // The player holds songs that no open queue has, such as part of the current queue.
        host.setMediaItems(board.queue(b.id)!!.playbackEntries().take(2), 1, C.TIME_UNSET)

        val result = transition(playerIndex = 1, closed = true)

        assertFalse(result.endsClosed)
        val saved = savedQueues()
        assertEquals(b.id, saved.currentQueueId)
        assertEquals("a", saved.queues.single { it.id == a.id }.selectedId())
        assertEquals("d", saved.queues.single { it.id == b.id }.selectedId())
    }

    @Test
    fun songTransitionWhileClosedWithMatchingQueueEndsClosedAndSavesPlayersSong() {
        val a = board.addQueue("A", songs("a", "b", "c"))!!
        val b = board.addQueue("B", songs("d", "e"))!!
        board.setCurrQueue(b.id)
        // The player holds the songs of A, as when A is resumed from the notification.
        host.setMediaItems(board.queue(a.id)!!.playbackEntries(), 2, C.TIME_UNSET)

        val result = transition(playerIndex = 2, closed = true)

        assertTrue(result.endsClosed)
        val saved = savedQueues()
        assertEquals(a.id, saved.currentQueueId)
        assertEquals("c", saved.queues.single { it.id == a.id }.selectedId())
    }

    /** Reports that the player moved to its song at [playerIndex], as the service does. */
    private fun transition(playerIndex: Int, closed: Boolean): QueueCommand.SongTransitionResult {
        val entry: QueueEntry = host.getQueueEntryAt(playerIndex)
        return controller.execute(
            QueueCommand.SongTransition(
                entryId = entry.entryId,
                hasSong = true,
                playerIndex = playerIndex,
                playerSongCount = host.mediaItemCount,
                reason = Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
                shuffleModeEnabled = false,
                repeatMode = Player.REPEAT_MODE_OFF,
                closed = closed,
            )
        )
    }

    /** Waits for the saves, then reads the queues as the service does at startup. */
    private fun savedQueues() = runBlocking {
        board.flushDatabaseWrites()
        database.readQueue()
    }

    private fun song(id: String) = MediaMetadata(
        id = id,
        title = id,
        artists = emptyList(),
        duration = 0,
        genre = null,
    )

    private fun songs(vararg ids: String) = ids.map(::song)

    private fun QueueSnapshot.selectedId() = currentSong()?.id
}
