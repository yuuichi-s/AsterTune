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
import io.github.yuuichi_s.astertune.models.QueueState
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

/** Verifies that the queues read again after a scan keep playing and selecting the same songs. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class QueueControllerStoredQueuesTest {
    private lateinit var database: MusicDatabase
    private lateinit var host: FakeQueueBoardHost
    private lateinit var board: QueueBoard
    private lateinit var controller: QueueController

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
        host = FakeQueueBoardHost(database)
        board = QueueBoard(host, maxQueues = 5, random = Random(1))
        board.setAttachment(QueueState.Attachment.ATTACHED)
        controller = QueueController(board, {}, {})
    }

    @After
    fun tearDown() {
        runBlocking { board.flushDatabaseWrites() }
        database.close()
    }

    @Test
    fun songRemovedByScanKeepsPlayingSongOfQueueWithSameSongTwice() {
        val queue = board.addQueue("A", songs("a", "b", "a", "c"))!!
        board.setCurrQueue(queue.id)
        // The player plays the second "a".
        val playing = board.queue(queue.id)!!.playbackEntries()[2]
        host.setMediaItems(board.queue(queue.id)!!.playbackEntries(), 2, C.TIME_UNSET)
        controller.execute(
            QueueCommand.SongTransition(
                entryId = playing.entryId,
                hasSong = true,
                playerIndex = 2,
                playerSongCount = host.mediaItemCount,
                reason = Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
                repeatMode = Player.REPEAT_MODE_OFF,
                closed = false,
            )
        )

        // A scan deletes "b", which deletes its rows in every queue.
        runBlocking { board.flushDatabaseWrites() }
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
        assertEquals(playing.entryId, board.getCurrentQueue()?.currentEntryId)
        assertEquals(listOf("a", "a", "c"), host.songIds)
        assertEquals(playing.entryId, host.getQueueEntryAt(host.currentMediaItemIndex).entryId)
        assertEquals(emptyList<FakeQueueBoardHost.Call>(), host.calls.filter { it.name == "setMediaItems" })
    }

    private fun song(id: String) = MediaMetadata(
        id = id,
        title = id,
        artists = emptyList(),
        duration = 0,
        genre = null,
    )

    private fun songs(vararg ids: String) = ids.map(::song)
}
