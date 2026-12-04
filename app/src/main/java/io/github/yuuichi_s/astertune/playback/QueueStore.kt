/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.entities.QueueEntity
import io.github.yuuichi_s.astertune.db.entities.QueueSongMap
import io.github.yuuichi_s.astertune.models.QueueSnapshot
import io.github.yuuichi_s.astertune.models.QueueState
import io.github.yuuichi_s.astertune.utils.reportException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Saves the open queues of one [QueueController] to the database, and whether the player is closed.
 * Writes run one at a time, in request order, using a dispatcher shared by all stores.
 * Call instance methods on the main thread.
 *
 * The save methods other than [saveChanges] write even what has not changed.
 * When [QueueControllerHost.persistQueues] is false, queue writes are limited to deletions.
 * Changes to whether the player is closed are still saved.
 *
 * @param saved State already in the database
 */
class QueueStore(
    private val host: QueueControllerHost,
    storedQueuesLoaded: Boolean,
    saved: QueueState,
) {
    var storedQueuesLoaded = storedQueuesLoaded
        private set

    private var saved = saved

    /**
     * Records [state] as what the database holds, so that [saveChanges] saves only later
     * changes.
     */
    fun assumeSaved(state: QueueState, storedQueuesLoaded: Boolean) {
        saved = state
        this.storedQueuesLoaded = storedQueuesLoaded
    }

    /**
     * Saves what changed since the state last given.
     * - A queue that is no longer open is deleted.
     * - A new queue, or one whose songs or shuffle order changed, is saved with its songs.
     * - A queue with other changes is saved without its songs.
     * - A changed current queue ID is saved.
     * - Whether the player is closed is saved when it changes, even if queues are not persisted.
     */
    fun saveChanges(state: QueueState) {
        val before = saved
        saved = state
        if (before == state) return

        val dismissed = state.attachment == QueueState.Attachment.DISMISSED
        if ((before.attachment == QueueState.Attachment.DISMISSED) != dismissed) {
            databaseScope.launch { host.savePlayerDismissed(dismissed) }
        }

        val persist = host.persistQueues()
        var currentSaved = false
        for (q in before.queues) {
            if (state.queue(q.id) != null) continue
            if (q.id == before.currentQueueId && persist) {
                val currentId = state.currentQueueId
                write { deleteQueueAndSaveCurrent(q.id, currentId) }
                currentSaved = true
            } else {
                write { deleteQueue(q.id) }
            }
        }
        if (!persist) return

        for (q in state.queues) {
            val old = before.queue(q.id)
            when {
                old == null || old.entries != q.entries || old.shuffleOrder != q.shuffleOrder -> writeSongs(q)
                old != q -> {
                    val entity = q.toQueueEntity()
                    if (entity != old.toQueueEntity()) write { update(entity) }
                }
            }
        }
        if (!currentSaved && before.currentQueueId != state.currentQueueId) {
            writeCurrentQueueId(state.currentQueueId)
        }
    }

    /** Saves the songs and metadata of the queues of [state] whose IDs are in [ids]. */
    fun saveQueueSongs(state: QueueState, ids: Set<Long>) {
        if (!host.persistQueues()) return
        state.queues.filter { it.id in ids }.forEach { writeSongs(it) }
    }

    /** Saves the metadata of [queue]. */
    fun saveQueue(queue: QueueSnapshot) {
        if (!host.persistQueues()) return
        val entity = queue.toQueueEntity()
        write { update(entity) }
    }

    fun saveCurrentQueueId(state: QueueState) {
        if (!host.persistQueues()) return
        writeCurrentQueueId(state.currentQueueId)
    }

    fun saveNoCurrentQueue() {
        if (!host.persistQueues()) return
        writeCurrentQueueId(null)
    }

    /**
     * Saves the metadata of the queues of [state], numbering them from [firstQueueIndex] in
     * list order. Deletes other stored queues, keeping those with songs when
     * [storedQueuesLoaded] is true.
     */
    fun saveAllQueues(state: QueueState, firstQueueIndex: Int) {
        if (!host.persistQueues()) return
        val queues = state.queues.mapIndexed { index, q -> q.toQueueEntity().copy(index = firstQueueIndex + index) }
        val keepOtherQueues = storedQueuesLoaded
        write { updateAllQueues(queues, keepOtherQueues) }
        storedQueuesLoaded = true
    }

    private fun writeSongs(q: QueueSnapshot) {
        val queue = q.toQueueEntity()
        val songs = q.entries.map { it.song }
        val songMaps = songs.mapIndexed { index, song ->
            QueueSongMap(
                queueId = q.id,
                songId = song.id,
                index = index.toLong(),
                shuffledIndex = q.shuffleOrder[index].toLong()
            )
        }
        write { saveQueue(queue, songs, songMaps) }
    }

    private fun writeCurrentQueueId(id: Long?) {
        write { saveCurrentQueue(id) }
    }

    private fun write(block: MusicDatabase.() -> Unit) {
        writeCount++
        val database = host.database
        databaseScope.launch { database.block() }
    }

    companion object {
        /** Number of database writes requested so far. Main thread only. */
        var writeCount = 0L
            private set

        private val databaseWriter = Dispatchers.IO.limitedParallelism(1)
        private val databaseScope = CoroutineScope(
            SupervisorJob() + databaseWriter + CoroutineExceptionHandler { _, e -> reportException(e) }
        )

        /** Waits until every write requested so far has finished. */
        suspend fun flush() = withContext(databaseWriter) {}
    }
}

private fun QueueSnapshot.toQueueEntity() = QueueEntity(
    id = id,
    title = title,
    shuffled = shuffled,
    queuePos = queuePos,
    lastSongPos = lastSongPos,
    index = index,
    playlistId = playlistId
)
