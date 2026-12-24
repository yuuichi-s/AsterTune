/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import android.app.Application
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.createEmptyTestDatabase
import io.github.yuuichi_s.astertune.models.QueueSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class QueueControllerEditedSongTest {
    private lateinit var database: MusicDatabase
    private lateinit var host: FakeQueueControllerHost
    private lateinit var controller: QueueController

    private val edited = song("a").copy(title = "Edited")

    @Before
    fun setUp() {
        database = createEmptyTestDatabase()
        host = FakeQueueControllerHost(database)
        controller = QueueController(host, maxQueues = 5, random = Random(1))
        controller.play("Other", songs("a", "b", "a"), startIndex = 1)
        controller.play("Playing", songs("c", "a", "d", "e"), startIndex = 2, shuffled = true)
    }

    @After
    fun tearDown() {
        runBlocking { QueueStore.flush() }
        database.close()
    }

    @Test
    fun keepsEntriesOrderSelectionAndShuffleOfEveryQueue() {
        val before = controller.queueState

        controller.execute(QueueCommand.ReplaceEditedSong(edited))

        val after = controller.queueState
        assertEquals(before.currentQueueId, after.currentQueueId)
        assertEquals(before.queues.map { it.id }, after.queues.map { it.id })
        before.queues.zip(after.queues).forEach { (old, new) ->
            assertEquals(old.entries.map { it.entryId }, new.entries.map { it.entryId })
            assertEquals(old.ids(), new.ids())
            assertEquals(old.shuffleOrder, new.shuffleOrder)
            assertEquals(old.shuffled, new.shuffled)
            assertEquals(old.selectedEntryId, new.selectedEntryId)
            assertEquals(old.queuePos, new.queuePos)
        }
    }

    @Test
    fun replacesTheSongInEveryQueueAndLeavesOtherSongs() {
        val before = controller.queueState

        controller.execute(QueueCommand.ReplaceEditedSong(edited))

        before.queues.zip(controller.queueState.queues).forEach { (old, new) ->
            old.entries.zip(new.entries).forEach { (oldEntry, newEntry) ->
                if (oldEntry.song.id == "a") {
                    assertEquals("Edited", newEntry.song.title)
                } else {
                    assertEquals(oldEntry, newEntry)
                }
            }
        }
        assertEquals(2, controller.queueTitled("Other").entries.count { it.song.title == "Edited" })
    }

    @Test
    fun playerItemsOfTheCurrentQueueGetTheNewDetailsInPlace() {
        val playing = controller.queueTitled("Playing")
        val entryIdsBefore = List(host.mediaItemCount) { host.getQueueEntryAt(it).entryId }
        val currentIndexBefore = host.currentMediaItemIndex
        host.calls.clear()

        controller.execute(QueueCommand.ReplaceEditedSong(edited))

        assertEquals(entryIdsBefore, List(host.mediaItemCount) { host.getQueueEntryAt(it).entryId })
        assertEquals(currentIndexBefore, host.currentMediaItemIndex)
        val playerIndex = playing.playbackEntries().indexOfFirst { it.song.id == "a" }
        assertEquals("Edited", host.getQueueEntryAt(playerIndex).song.title)
        assertTrue(host.calls.none { it.name == "setMediaItems" || it.name == "removeMediaItems" })
    }

    private fun QueueSnapshot.ids() = entries.map { it.song.id }
}
