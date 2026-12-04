/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import android.app.Application
import androidx.media3.common.Player
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.createEmptyTestDatabase
import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.models.QueueSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

/**
 * Verifies the song order, the selected song, and the player's playlist after the commands that
 * play lists of songs, and add, move, remove, and shuffle songs within queues.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class QueueControllerSongOperationsTest {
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

    // Playing a list of songs

    @Test
    fun playingNewTitleCreatesQueue() {
        val q = controller.play("A", songs("a", "b", "a"), startIndex = 1)!!

        assertEquals(listOf("A"), controller.titles())
        assertEquals(listOf("a", "b", "a"), q.ids())
        assertEquals("b", q.selectedId())
    }

    @Test
    fun playingNewTitleAtLimitRemovesOldestQueue() {
        controller = QueueController(host, maxQueues = 2, random = Random(1))
        controller.play("A", songs("a"))
        controller.play("B", songs("b"))

        controller.play("C", songs("c"))

        assertEquals(listOf("B", "C"), controller.titles())
    }

    @Test
    fun radioAtLimitRemovesOnlyQueueRemovedForItsFirstSong() {
        controller = QueueController(host, maxQueues = 3, random = Random(1))
        controller.play("A", songs("a"))
        controller.play("B", songs("b"))
        controller.play("C", songs("c"))

        startRadio("X Mix", songs("x", "y", "z"))

        assertEquals(listOf("B", "C", "X Mix"), controller.titles())
        assertEquals(listOf("x", "y", "z"), controller.queueTitled("X Mix").ids())
    }

    @Test
    fun radioWithTitleOfOpenQueueReplacesItAndRemovesQueueOfFirstSong() {
        controller.play("X Mix", songs("a", "b"))
        controller.play("A", songs("c"))

        startRadio("X Mix", songs("x", "y", "z"))

        assertEquals(listOf("A", "X Mix"), controller.titles())
        assertEquals(listOf("x", "y", "z"), controller.queueTitled("X Mix").ids())
    }

    @Test
    fun playingWithReplaceReplacesContents() {
        val q = controller.play("A", songs("a", "b", "c"))!!

        val result = controller.play("A", songs("d", "e", "f"), startIndex = 2, replace = true)

        assertEquals(q.id, result?.id)
        assertEquals(listOf("A"), controller.titles())
        assertEquals(listOf("d", "e", "f"), q.ids())
        assertEquals("f", q.selectedId())
    }

    @Test
    fun playingSameSongsOnlySelectsSong() {
        val q = controller.play("A", songs("a", "b", "a", "c"))!!

        val result = controller.play("A", songs("c", "a", "b", "a"), startIndex = 0)

        assertEquals(q.id, result?.id)
        assertEquals(listOf("a", "b", "a", "c"), q.ids())
        assertEquals("c", q.selectedId())
    }

    @Test
    fun playingOtherSongsAddsMissingSongs() {
        val q = controller.play("A", songs("a", "b", "c"))!!

        val result = controller.play("A", songs("b", "d", "e"), startIndex = 2)

        assertEquals(q.id, result?.id)
        assertEquals(listOf("a", "b", "c", "d", "e"), q.ids())
        assertEquals("e", q.selectedId())
    }

    @Test
    fun addingToQueueByNameAppendsToQueue() {
        val q = controller.play("A", songs("a", "b"))!!

        controller.execute(QueueCommand.AddToQueueByName("A", songs("b", "c")))

        assertEquals(listOf("A"), controller.titles())
        assertEquals(listOf("a", "b", "b", "c"), q.ids())
        assertEquals("a", q.selectedId())
        assertEquals(listOf("a", "b", "b", "c"), host.songIds)
    }

    // Adding to the current queue

    @Test
    fun addNextInsertsAfterSelectedSong() {
        val q = loadQueue("a", "b", "c", "d", startIndex = 1)

        addNext("e", "a")

        assertEquals(listOf("a", "b", "e", "a", "c", "d"), q.ids())
        assertEquals("b", q.selectedId())
        assertEquals(q.ids(), host.songIds)
        assertEquals(1, host.currentMediaItemIndex)
    }

    @Test
    fun addEndAppendsSongs() {
        val q = loadQueue("a", "b", "c", startIndex = 1)

        addEnd("d", "a")

        assertEquals(listOf("a", "b", "c", "d", "a"), q.ids())
        assertEquals("b", q.selectedId())
        assertEquals(q.ids(), host.songIds)
        assertEquals(1, host.currentMediaItemIndex)
    }

    @Test
    fun addNextWhileShuffledInsertsAfterSelectedSong() {
        val q = loadQueue("a", "b", "c", "d", "e", startIndex = 2)
        toggleShuffle()
        val before = q.ids()
        val pos = host.currentMediaItemIndex

        addNext("f", "a")

        assertEquals(before.take(pos + 1) + listOf("f", "a") + before.drop(pos + 1), q.ids())
        assertEquals("c", q.selectedId())
        assertEquals(q.ids(), host.songIds)
        assertEquals(pos, host.currentMediaItemIndex)
    }

    @Test
    fun addEndWhileShuffledAppendsSongs() {
        val q = loadQueue("a", "b", "c", "d", "e", startIndex = 2)
        toggleShuffle()
        val before = q.ids()
        val pos = host.currentMediaItemIndex

        addEnd("f", "a")

        assertEquals(before + listOf("f", "a"), q.ids())
        assertEquals("c", q.selectedId())
        assertEquals(q.ids(), host.songIds)
        assertEquals(pos, host.currentMediaItemIndex)
    }

    // Swiping a song away

    @Test
    fun removeSongBeforeSelectedKeepsSelection() {
        val q = loadQueue("a", "b", "c", "d", "b", startIndex = 2)

        swipeRemove(1)

        assertEquals(listOf("a", "c", "d", "b"), q.ids())
        assertEquals("c", q.selectedId())
    }

    @Test
    fun removeSongAfterSelectedKeepsSelection() {
        val q = loadQueue("a", "b", "c", "d", "b", startIndex = 2)

        swipeRemove(4)

        assertEquals(listOf("a", "b", "c", "d"), q.ids())
        assertEquals("c", q.selectedId())
    }

    @Test
    fun removeSelectedSongSelectsNextSong() {
        val q = loadQueue("a", "b", "c", "d", "b", startIndex = 2)

        swipeRemove(2)

        assertEquals(listOf("a", "b", "d", "b"), q.ids())
        assertEquals("d", q.selectedId())
    }

    @Test
    fun removeSongWhileShuffledKeepsSelection() {
        val q = loadQueue(*SHUFFLE_IDS, startIndex = 2)
        toggleShuffle()
        val before = q.ids()

        swipeRemove(1)

        assertEquals(before.filterIndexed { i, _ -> i != 1 }, q.ids())
        assertEquals("c", q.selectedId())
    }

    // Moving a song

    @Test
    fun moveSelectedSongKeepsSelection() {
        val q = loadQueue("a", "b", "c", "d", "b", startIndex = 2)

        moveSong(2, 0)

        assertEquals(listOf("c", "a", "b", "d", "b"), q.ids())
        assertEquals("c", q.selectedId())
    }

    @Test
    fun moveSongWhileShuffledKeepsSelection() {
        val q = loadQueue(*SHUFFLE_IDS, startIndex = 2)
        toggleShuffle()
        val before = q.ids()

        moveSong(1, 4)

        assertEquals(before.toMutableList().apply { add(4, removeAt(1)) }, q.ids())
        assertEquals("c", q.selectedId())
    }

    // Shuffle button

    @Test
    fun shuffleMovesSelectedSongFirst() {
        val q = loadQueue(*SHUFFLE_IDS, startIndex = 2)

        toggleShuffle()

        assertEquals("c", q.ids().first())
        assertEquals(SHUFFLE_IDS.sorted(), q.ids().sorted())
        assertEquals("c", q.selectedId())
        assertEquals(q.ids(), host.songIds)
        assertEquals(0, host.currentMediaItemIndex)
    }

    @Test
    fun unShuffleRestoresOrder() {
        val q = loadQueue(*SHUFFLE_IDS, startIndex = 2)
        toggleShuffle()
        assertNotEquals(SHUFFLE_IDS.toList(), q.ids())

        toggleShuffle()

        assertEquals(SHUFFLE_IDS.toList(), q.ids())
        assertEquals("c", q.selectedId())
        assertEquals(SHUFFLE_IDS.toList(), host.songIds)
        assertEquals(2, host.currentMediaItemIndex)
    }

    /** Song IDs of this queue as the controller holds it now, in playback order. */
    private fun QueueSnapshot.ids() = controller.queue(id)!!.playbackEntries().map { it.song.id }

    /** ID of the selected song of this queue as the controller holds it now. */
    private fun QueueSnapshot.selectedId() = controller.queue(id)!!.currentSong()?.id

    /** Creates a queue and loads it into the player, as playing a list of songs does. */
    private fun loadQueue(vararg ids: String, startIndex: Int): QueueSnapshot =
        controller.play("A", songs(*ids), startIndex = startIndex)!!

    /** Adds songs as "Play next" does. */
    private fun addNext(vararg ids: String) =
        controller.execute(QueueCommand.AddToCurrentQueue(host.currentMediaItemIndex + 1, songs(*ids)))

    /** Adds songs as "Add to queue" does. */
    private fun addEnd(vararg ids: String) =
        controller.execute(QueueCommand.AddToCurrentQueue(Int.MAX_VALUE, songs(*ids)))

    private fun entryIdAt(index: Int) = controller.queueState.currentQueue!!.playbackEntries()[index].entryId

    /**
     * Removes a song as swiping it away on the queue screen does. If the player's song changes,
     * reports it as the player does.
     */
    private fun swipeRemove(index: Int) {
        val playingBefore = host.getQueueEntryAt(host.currentMediaItemIndex).entryId
        assertEquals(
            QueueCommand.SongRemoval.REMOVED,
            controller.execute(
                QueueCommand.RemoveSong(entryIdAt(index), true, host.closing(), QueueCommand.Start.SAVED_POSITION)
            )
        )
        if (host.getQueueEntryAt(host.currentMediaItemIndex).entryId != playingBefore) {
            controller.transition(host, host.currentMediaItemIndex, reason = Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        }
    }

    /** Starts a radio titled [title] as MusicService.playQueue() does. */
    private fun startRadio(title: String, songs: List<MediaMetadata>) {
        val loadId = controller.execute(QueueCommand.StartLoad(null))
        val steps = listOf(
            Triple("Radio⁠temp", songs.take(1), QueueCommand.Start.SAVED_POSITION),
            Triple(title, songs, QueueCommand.Start.BEGINNING),
        )
        for ((queueTitle, queueSongs, start) in steps) {
            controller.execute(
                QueueCommand.PlayQueue(
                    loadId,
                    queueTitle,
                    queueSongs,
                    shuffled = false,
                    replace = true,
                    startIndex = 0,
                    continuationEndpoint = null,
                    start = start,
                )
            )
        }
    }

    /** Moves a song as dragging it on the queue screen does. */
    private fun moveSong(fromIndex: Int, toIndex: Int) {
        controller.execute(QueueCommand.MoveSong(entryIdAt(fromIndex), toIndex))
    }

    /** Toggles shuffle on the current queue as the shuffle button does. */
    private fun toggleShuffle() {
        controller.execute(QueueCommand.ToggleShuffle(host.currentMediaItemIndex))
    }

    private companion object {
        val SHUFFLE_IDS = arrayOf("a", "b", "c", "d", "e", "f", "g", "b")
    }
}
