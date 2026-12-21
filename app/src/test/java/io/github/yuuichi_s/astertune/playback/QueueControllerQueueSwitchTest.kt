/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import android.app.Application
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.createEmptyTestDatabase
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
 * Verifies the player's playlist, the selected queue, and the saved queues after the commands
 * that load queues into the player, select, delete, and move queues, and after the player
 * reports its songs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class QueueControllerQueueSwitchTest {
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

    // Loading a queue into the player

    @Test
    fun switchToQueueStartingWithPlayingSongKeepsPlayingItem() {
        val a = controller.play("A", songs("a", "b", "c"), startIndex = 1)!!
        val b = controller.play("B", songs("b", "d", "e"), startIndex = 0)!!
        load(a.id)
        host.calls.clear()

        load(b.id)

        assertNoPlaylistReset()
        assertEquals(listOf("b", "d", "e"), host.songIds)
        assertEquals(0, host.currentMediaItemIndex)
        assertEquals("B", controller.queueState.currentQueue?.title)
    }

    @Test
    fun switchToQueueWithPlayingSongInMiddleKeepsPlayingItem() {
        val a = controller.play("A", songs("a", "b", "c"), startIndex = 1)!!
        val b = controller.play("B", songs("d", "e", "b", "f"), startIndex = 2)!!
        load(a.id)
        host.calls.clear()

        load(b.id)

        assertNoPlaylistReset()
        assertEquals(listOf("d", "e", "b", "f"), host.songIds)
        assertEquals(2, host.currentMediaItemIndex)
        assertEquals("B", controller.queueState.currentQueue?.title)
    }

    @Test
    fun playingQueueFromListResumesSavedPosition() {
        controller = storedController(storedQueue(1, "B", "x", "y"), storedQueue(2, "A", "a", "b", "c", queuePos = 1))
        load(controller.queueTitled("B").id)
        host.calls.clear()

        load(controller.queueTitled("A").id)

        assertEquals(
            listOf(FakeQueueControllerHost.Call("setMediaItems", listOf(listOf("a", "b", "c"), 1, SAVED_POSITION_MS))),
            host.calls.filter { it.name == "setMediaItems" }
        )
        assertEquals("A", controller.queueState.currentQueue?.title)
    }

    @Test
    fun pressingSongOfOtherQueueStartsFromBeginningOfSong() {
        controller = storedController(storedQueue(1, "B", "x", "y"), storedQueue(2, "A", "a", "b", "c", queuePos = 1))
        load(controller.queueTitled("B").id)
        host.calls.clear()

        controller.execute(QueueCommand.SelectSong(controller.queueTitled("A").id, 1, QueueCommand.Start.BEGINNING))

        assertEquals(
            listOf(FakeQueueControllerHost.Call("setMediaItems", listOf(listOf("a", "b", "c"), 1, C.TIME_UNSET))),
            host.calls.filter { it.name == "setMediaItems" }
        )
        assertEquals("A", controller.queueState.currentQueue?.title)
    }

    @Test
    fun controllerQueueReplacesSongsOfQueueWithSameTitleAndMovesItToEnd() {
        controller.play("A", songs("a", "b"))
        controller.play("B", songs("c"))

        val added = controller.execute(QueueCommand.AddControllerQueue("A", songs("x", "y", "z"), startIndex = 1))!!

        assertEquals(listOf("B", "A"), controller.titles())
        assertEquals(listOf("x", "y", "z"), added.playbackEntries().map { it.song.id })
        assertEquals(1, added.currentPlaybackPos)
    }

    @Test
    fun deletingOnlyQueueClearsPlayer() {
        val a = controller.play("A", songs("a", "b"))!!

        assertTrue(controller.execute(QueueCommand.DeleteQueue(a.id, host.closing(), QueueCommand.Start.SAVED_POSITION)))

        assertEquals(emptyList<String>(), host.songIds)
    }

    @Test
    fun removingOnlySongOfOnlyQueueClearsPlayer() {
        val a = controller.play("A", songs("a"))!!

        val removal = controller.execute(
            QueueCommand.RemoveSong(
                a.entries.single().entryId, true, host.closing(), QueueCommand.Start.SAVED_POSITION
            )
        )

        assertEquals(QueueCommand.SongRemoval.CLOSE_PLAYER, removal)
        assertEquals(emptyList<String>(), host.songIds)
    }

    @Test
    fun loadingQueueSetsItsShuffleState() {
        val sessionPlayer = SessionPlayer(EmptyPlayer(), ControllerShuffle())
        controller = QueueController(host, maxQueues = 5, random = Random(1), onStateChanged = sessionPlayer::onQueueChanged)
        val a = controller.play("A", songs("a", "b", "c"))!!
        val b = controller.play("B", songs(*SHUFFLE_IDS), shuffled = true)!!

        load(b.id)
        assertTrue(controller.queueState.currentQueue!!.shuffled)
        assertTrue(sessionPlayer.shuffleModeEnabled)

        load(a.id)
        assertFalse(controller.queueState.currentQueue!!.shuffled)
        assertFalse(sessionPlayer.shuffleModeEnabled)
    }

    // The player reports its songs while closed, as when playback is resumed from a notification

    @Test
    fun resumingWhileClosedSelectsQueueHoldingPlayerSongs() {
        controller = storedController(storedQueue(1, "A", "a", "b"), storedQueue(2, "B", "c", "d"))
        host.setMediaItems(songs("a", "b").map { QueueEntry(it) })
        host.calls.clear()

        assertTrue(controller.transition(host, 0, closed = true).endsClosed)

        assertEquals("A", controller.queueState.currentQueue?.title)
        assertEquals(listOf("B", "A"), controller.titles())
        assertEquals(emptyList<FakeQueueControllerHost.Call>(), host.calls)
    }

    @Test
    fun resumingWhileClosedPrefersCurrentQueue() {
        controller = storedController(storedQueue(1, "A", "a", "b"), storedQueue(2, "B", "a", "b"))
        controller.execute(QueueCommand.MoveQueue(1, 0))
        host.setMediaItems(songs("a", "b").map { QueueEntry(it) })

        assertTrue(controller.transition(host, 0, closed = true).endsClosed)

        assertEquals("B", controller.queueState.currentQueue?.title)
        assertEquals(listOf("B", "A"), controller.titles())
    }

    @Test
    fun resumingWhileClosedKeepsSelectionWithoutMatch() {
        controller = storedController(storedQueue(1, "A", "a", "b"), storedQueue(2, "B", "c", "d"))
        host.setMediaItems(songs("a", "c").map { QueueEntry(it) })

        assertFalse(controller.transition(host, 0, closed = true).endsClosed)

        assertEquals("B", controller.queueState.currentQueue?.title)
        assertEquals(listOf("A", "B"), controller.titles())
    }

    // Deleting a queue

    @Test
    fun deleteQueueAboveSelectedKeepsSelection() {
        selectMiddleOfThreeQueues()

        deleteQueue("A")

        assertEquals(listOf("B", "C"), controller.titles())
        assertEquals("B", controller.queueState.currentQueue?.title)
    }

    @Test
    fun deleteQueueBelowSelectedKeepsSelection() {
        selectMiddleOfThreeQueues()

        deleteQueue("C")

        assertEquals(listOf("A", "B"), controller.titles())
        assertEquals("B", controller.queueState.currentQueue?.title)
    }

    @Test
    fun deleteSelectedQueueLoadsQueueAbove() {
        selectMiddleOfThreeQueues()

        deleteQueue("B")

        // Loading A moves it to the end of the list.
        assertEquals(listOf("C", "A"), controller.titles())
        assertEquals("A", controller.queueState.currentQueue?.title)
        assertEquals(listOf("a"), host.songIds)
    }

    // Moving a queue

    @Test
    fun moveSelectedQueueKeepsSelection() {
        selectLastOfThreeQueues()

        controller.execute(QueueCommand.MoveQueue(2, 0))

        assertEquals(listOf("B", "A", "C"), controller.titles())
        assertEquals("B", controller.queueState.currentQueue?.title)
    }

    // The saved playback position when another song is selected

    @Test
    fun movingToSameSongKeepsSavedPosition() {
        playWithSavedPosition()

        controller.transition(host, 0, reason = Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)

        assertEquals(SAVED_POSITION_MS, readBack().queueTitled("A").lastSongPos)
    }

    @Test
    fun movingToOtherSongClearsSavedPosition() {
        playWithSavedPosition()
        host.setMediaItems(controller.queueTitled("A").playbackEntries(), 2, C.TIME_UNSET)

        controller.transition(host, 2)

        assertEquals(C.TIME_UNSET, readBack().queueTitled("A").lastSongPos)
    }

    @Test
    fun playingQueueWithSameTitleFromOtherSongStartsAtBeginning() {
        controller = storedController(storedQueue(1, "B", "x", "y"), storedQueue(2, "A", "a", "b", "c"))
        load(controller.queueTitled("B").id)
        host.calls.clear()

        // As tapping a song on an artist's screen plays it in the queue titled with the artist.
        val loadId = controller.execute(QueueCommand.StartLoad(null))
        controller.execute(
            QueueCommand.PlayQueue(
                loadId, "A", songs("d"), shuffled = false, replace = true, startIndex = 0,
                continuationEndpoint = null, start = QueueCommand.Start.SAVED_POSITION,
            )
        )

        assertEquals(
            listOf(FakeQueueControllerHost.Call("setMediaItems", listOf(listOf("d"), 0, C.TIME_UNSET))),
            host.calls.filter { it.name == "setMediaItems" }
        )
    }

    @Test
    fun removingSelectedSongClearsSavedPosition() {
        playWithSavedPosition()

        controller.execute(
            QueueCommand.RemoveSong(entryIdAt(0), true, host.closing(), QueueCommand.Start.SAVED_POSITION)
        )

        assertEquals(C.TIME_UNSET, readBack().queueTitled("A").lastSongPos)
    }

    // Saving and reading back

    @Test
    fun savedQueuesReadBackUnchanged() {
        val a = controller.play("A", songs("a", "b", "a", "c"), startIndex = 1)!!
        controller.play("B", songs("d", "e"), startIndex = 1)
        load(a.id)
        controller.execute(QueueCommand.MoveSong(entryIdAt(0), 3))
        controller.execute(QueueCommand.AddToCurrentQueue(Int.MAX_VALUE, songs("f")))
        controller.execute(QueueCommand.SelectSong(a.id, 3, QueueCommand.Start.BEGINNING))

        val restored = readBack()

        assertEquals(listOf("B", "A"), restored.queues.map { it.title })
        assertSameQueue(controller.queueTitled("A"), restored.queueTitled("A"))
        assertSameQueue(controller.queueTitled("B"), restored.queueTitled("B"))
        assertEquals(listOf("b", "a", "c", "a", "f"), restored.queueTitled("A").ids())
        assertEquals(3, restored.queueTitled("A").queuePosShuffled())
    }

    @Test
    fun savedShuffledQueueReadsBackUnchanged() {
        val a = controller.play("A", songs(*SHUFFLE_IDS), startIndex = 2)!!
        controller.execute(QueueCommand.ToggleShuffle(host.currentMediaItemIndex))
        controller.execute(QueueCommand.AddToCurrentQueue(host.currentMediaItemIndex + 1, songs("h")))
        controller.execute(QueueCommand.SelectSong(a.id, 4, QueueCommand.Start.BEGINNING))

        val restoredA = readBack().queueTitled("A")

        assertTrue(restoredA.shuffled)
        assertSameQueue(controller.queueTitled("A"), restoredA)

        // The original order comes back after unshuffling.
        val unShuffled = QueueReducer.unShuffle(controller.queueTitled("A"))
        val restoredUnShuffled = QueueReducer.unShuffle(restoredA)
        assertEquals(unShuffled.ids(), restoredUnShuffled.ids())
        assertEquals(unShuffled.selectedId(), restoredUnShuffled.selectedId())
    }

    @Test
    fun currentQueueMovedInListIsCurrentAfterRestart() {
        controller.play("A", songs("a"))
        controller.play("B", songs("b"))

        controller.execute(QueueCommand.MoveQueue(1, 0))

        val restored = readBack()
        assertEquals(listOf("B", "A"), restored.queues.map { it.title })
        assertEquals(restored.queueTitled("B").id, restored.currentQueueId)
    }

    @Test
    fun pausingSavesPlaybackPosition() {
        controller.play("A", songs("a", "b"))

        controller.execute(QueueCommand.PlaybackStopped("a", 42_000))

        assertEquals(42_000L, readBack().queueTitled("A").lastSongPos)
    }

    private fun QueueSnapshot.ids() = playbackEntries().map { it.song.id }

    private fun QueueSnapshot.selectedId() = currentSong()?.id

    private fun QueueSnapshot.queuePosShuffled() = currentPlaybackPos ?: 0

    private fun io.github.yuuichi_s.astertune.db.daos.OpenQueues.queueTitled(title: String) =
        queues.single { it.title == title }

    /** Loads a queue as playing it from the queue list does. */
    private fun load(queueId: Long) {
        controller.execute(QueueCommand.LoadQueue(queueId, QueueCommand.Start.SAVED_POSITION))
    }

    private fun deleteQueue(title: String) {
        controller.execute(
            QueueCommand.DeleteQueue(controller.queueTitled(title).id, host.closing(), QueueCommand.Start.SAVED_POSITION)
        )
    }

    private fun entryIdAt(index: Int) = controller.queueState.currentQueue!!.playbackEntries()[index].entryId

    /** A queue as [io.github.yuuichi_s.astertune.db.MusicDatabase.readQueue] returns it. */
    private fun storedQueue(id: Long, title: String, vararg ids: String, queuePos: Int = 0): QueueSnapshot {
        val entries = songs(*ids).map { QueueEntry(it) }
        return QueueSnapshot(
            id = id,
            title = title,
            entries = entries,
            shuffleOrder = ids.indices.toList(),
            shuffled = false,
            selectedEntryId = entries.getOrNull(queuePos)?.entryId,
            selectedIndex = queuePos,
            lastSongPos = SAVED_POSITION_MS,
            playlistId = null,
            index = id.toInt() - 1,
        )
    }

    /** Creates a controller with stored queues, as the service does at startup. */
    private fun storedController(vararg queues: QueueSnapshot) =
        QueueController(host, queues = queues.toList(), maxQueues = 5, storedQueuesLoaded = true, random = Random(1))

    /** Plays queue A from its first song, and stops it at [SAVED_POSITION_MS]. */
    private fun playWithSavedPosition() {
        controller.play("A", songs("a", "b", "c"))
        controller.execute(QueueCommand.PlaybackStopped("a", SAVED_POSITION_MS))
    }

    private class EmptyPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        override fun getState() = SimpleBasePlayer.State.Builder().build()
    }

    private inner class ControllerShuffle : SessionPlayer.QueueRequests {
        override val shuffled get() = controller.queueState.currentQueue?.shuffled == true
        override fun setShuffled(shuffled: Boolean) = throw UnsupportedOperationException()
        override fun selectQueueOfEntries(entryIds: List<Long>) = throw UnsupportedOperationException()
        override fun moveSong(entryId: Long, toIndex: Int) = throw UnsupportedOperationException()
        override fun removeSong(entryId: Long) = throw UnsupportedOperationException()
        override fun close() = throw UnsupportedOperationException()
        override fun addSongs(index: Int, mediaItems: List<MediaItem>) = throw UnsupportedOperationException()
        override fun replaceSongs(entryIds: List<Long>, index: Int, mediaItems: List<MediaItem>) =
            throw UnsupportedOperationException()
    }

    /** Makes A, C, B the queue order with B selected. */
    private fun selectLastOfThreeQueues() {
        controller.play("A", songs("a"))
        controller.play("B", songs("b"))
        controller.play("C", songs("c"))
        load(controller.queueTitled("B").id)
        assertEquals(listOf("A", "C", "B"), controller.titles())
    }

    /** Makes A, B, C the queue order with B selected. */
    private fun selectMiddleOfThreeQueues() {
        selectLastOfThreeQueues()
        controller.execute(QueueCommand.MoveQueue(2, 1))
        assertEquals(listOf("A", "B", "C"), controller.titles())
        assertEquals("B", controller.queueState.currentQueue?.title)
    }

    private fun assertNoPlaylistReset() =
        assertEquals(emptyList<FakeQueueControllerHost.Call>(), host.calls.filter { it.name == "setMediaItems" })

    /** Waits for the saves, then reads the queues as the service does at startup. */
    private fun readBack() = runBlocking {
        QueueStore.flush()
        database.readQueue()
    }

    private fun assertSameQueue(expected: QueueSnapshot, actual: QueueSnapshot) {
        assertEquals(expected.ids(), actual.ids())
        assertEquals(expected.shuffled, actual.shuffled)
        assertEquals(expected.queuePosShuffled(), actual.queuePosShuffled())
        assertEquals(expected.selectedId(), actual.selectedId())
    }

    private companion object {
        const val SAVED_POSITION_MS = 30_000L
        val SHUFFLE_IDS = arrayOf("a", "b", "c", "d", "e", "f", "g", "b")
    }
}
