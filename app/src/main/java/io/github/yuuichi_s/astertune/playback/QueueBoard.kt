/*
 * Copyright (C) 2025 O⁠ute⁠rTu⁠ne Project
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.playback

import android.util.Log
import androidx.media3.common.C
import io.github.yuuichi_s.astertune.constants.QUEUE_DEBUG
import io.github.yuuichi_s.astertune.db.entities.QueueEntity
import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.models.QueueSnapshot
import io.github.yuuichi_s.astertune.models.QueueState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.random.Random


/**
 * Multiple queues manager. Methods will not automatically (re)load queues into the player unless
 * otherwise explicitly stated.
 *
 * Opens at most [maxQueues] of the given queues, keeping the current queue and the newest
 * others. The current queue is the one with `currentQueueId`, or the last queue if none matches.
 *
 * Writes the open queues to [state] each time they change, or once at the end of a [batch], and
 * then calls [onStateChanged]. At the same point, saves the changes to the database with a
 * [QueueStore]. Creating a board saves nothing, and keeps the [QueueState.attachment] and
 * [QueueState.activeLoad] in [state].
 */
class QueueBoard(
    private val host: QueueBoardHost,
    queues: List<QueueSnapshot> = emptyList(),
    private var maxQueues: Int,
    minFirstQueueIndex: Int = 0,
    storedQueuesLoaded: Boolean = false,
    private val random: Random = Random,
    currentQueueId: Long? = null,
    private val state: MutableStateFlow<QueueState> = MutableStateFlow(QueueState()),
    private val onStateChanged: () -> Unit = {},
) {
    private val TAG = QueueBoard::class.simpleName.toString()

    private val playerSync = PlayerSync(host)

    /** Open queues, oldest first, and the current queue. Main thread only. */
    var queueState = QueueState(attachment = state.value.attachment, activeLoad = state.value.activeLoad)
        private set

    private val store = QueueStore(host, storedQueuesLoaded, queueState)

    // Whether saves retain other non-empty stored queues.
    val storedQueuesLoaded: Boolean
        get() = store.storedQueuesLoaded

    // Base index for renumbering and saving queues.
    var firstQueueIndex = 0
        private set

    // Main thread only.
    private var batchDepth = 0

    // Saves requested inside a batch. Main thread only.
    private val pendingSaves = mutableListOf<(QueueState) -> Unit>()

    init {
        openQueues(queues, maxQueues, minFirstQueueIndex, storedQueuesLoaded, currentQueueId)
    }

    /**
     * Replaces the open queues with at most [maxQueues] of [queues]. Songs of a queue that is
     * already open keep their entry IDs, as [QueueReducer.keepEntryIds] matches them.
     *
     * Writes nothing to the database, so changes made before this call inside a [batch] are not
     * saved. Main thread only.
     *
     * @param queues Queues, oldest first
     */
    fun openQueues(
        queues: List<QueueSnapshot>,
        maxQueues: Int,
        minFirstQueueIndex: Int,
        storedQueuesLoaded: Boolean,
        currentQueueId: Long?,
    ) {
        this.maxQueues = if (maxQueues < 0) 1 else maxQueues
        val kept = QueueReducer.keepEntryIds(queueState, queues)
        val opened = QueueReducer.openQueues(kept, this.maxQueues, minFirstQueueIndex, currentQueueId)
        firstQueueIndex = opened.firstQueueIndex
        store.assumeSaved(
            opened.state.copy(attachment = queueState.attachment, activeLoad = queueState.activeLoad),
            storedQueuesLoaded,
        )
        replace(opened.state)
    }

    /**
     * ========================
     * Data structure management
     * ========================
     */


    /**
     * Makes [new] the open queues and, outside a [batch], writes them to [state]. Each queue
     * equal to the one with its ID in [state] is replaced by that one. Keeps the
     * [QueueState.attachment] and [QueueState.activeLoad], which only [setAttachment] and
     * [setActiveLoad] change. Main thread only.
     */
    private fun replace(new: QueueState) {
        val previous = state.value.queues.associateBy { it.id }
        val queues = new.queues.map { q -> previous[q.id]?.takeIf { it == q } ?: q }
        queueState = QueueState(queues, new.currentQueueId, queueState.attachment, queueState.activeLoad)
        if (batchDepth == 0) {
            publish()
        }
    }

    /** Changes the [QueueState.attachment] as [replace] changes the open queues. Main thread only. */
    fun setAttachment(attachment: QueueState.Attachment) {
        if (queueState.attachment == attachment) return
        queueState = queueState.copy(attachment = attachment)
        if (batchDepth == 0) {
            publish()
        }
    }

    /** Changes the [QueueState.activeLoad] as [replace] changes the open queues. Main thread only. */
    fun setActiveLoad(load: QueueState.ActiveLoad?) {
        if (queueState.activeLoad == load) return
        queueState = queueState.copy(activeLoad = load)
        if (batchDepth == 0) {
            publish()
        }
    }

    /**
     * Runs [block] and writes the open queues to [state] once when the outermost call ends,
     * instead of at each change. Main thread only.
     */
    fun <T> batch(block: () -> T): T {
        batchDepth++
        try {
            return block()
        } finally {
            batchDepth--
            if (batchDepth == 0) {
                publish()
            }
        }
    }

    private fun publish() {
        state.value = queueState
        store.saveChanges(queueState)
        val saves = pendingSaves.toList()
        pendingSaves.clear()
        saves.forEach { it(queueState) }
        onStateChanged()
    }

    /**
     * Runs [save] with the open queues now. Inside a [batch], runs it when the outermost call
     * ends, after saving the changes.
     */
    private fun requestSave(save: (QueueState) -> Unit) {
        if (batchDepth == 0) {
            save(queueState)
        } else {
            pendingSaves += save
        }
    }

    /** Replaces the open queue with [id] by the result of [change]. Does nothing if none is open. */
    private inline fun update(id: Long, change: (QueueSnapshot) -> QueueSnapshot) {
        val q = queueState.queue(id) ?: return
        val changed = change(q)
        replace(queueState.copy(queues = queueState.queues.map { if (it.id == id) changed else it }))
    }

    private fun queueWithId(id: Long) = queueState.queues.first { it.id == id }

    /** Returns the open queue with [id], or null if none is open. */
    fun queue(id: Long): QueueSnapshot? = queueState.queue(id)

    fun moveQueueToEnd(queueId: Long) {
        val index = queueState.queues.indexOfFirst { it.id == queueId }
        if (index < 0) return
        move(index, queueState.queues.lastIndex)
    }

    fun makeCurrent(queueId: Long) {
        if (queueState.queue(queueId) == null || queueState.currentQueueId == queueId) {
            return
        }

        replace(queueState.copy(currentQueueId = queueId))
    }

    private fun bubbleUp(id: Long) {
        if (queueState.queue(id) == null) {
            Log.w(TAG, "Bubble up index out of bounds")
            return
        }

        replace(QueueReducer.selectQueue(queueState, id, firstQueueIndex))
        saveAllQueues()
        saveCurrentQueueId()
    }

    /**
     * Adds songs to a queue identified by [title].
     *
     * For a non-empty [mediaList], applies the first matching case of [QueueReducer.addQueueCase]:
     * 1. No matching queue: creates a queue with the supplied songs.
     * 2. [replace] is true: replaces the matching queue's contents and turns shuffle off
     *    unless [shuffled] is true.
     * 3. [forceInsert] is false, every input song ID exists, and the sizes match:
     *    keeps the songs and updates the selected song.
     * 4. [delta] is true: adds songs whose IDs are absent to the end of the playback order and
     *    updates the selected song.
     * 5. Otherwise: appends to the matching queue.
     *
     * Appending loads the matching queue into the player and preserves the selected song
     * unless [shuffled] is true.
     * Creating a queue at the queue limit removes the oldest queue other than the current one.
     * If the current queue is the only queue, it is removed and the new queue becomes current.
     *
     * @param title Title used to find an existing queue
     * @param mediaList Songs to add; null entries are omitted from inserted content
     * @param shuffled Whether to reshuffle the affected queue and select its first shuffled song
     * @param forceInsert Whether to bypass case 3; [delta] still controls whether existing
     *     song IDs are added again
     * @param replace Whether to replace the matching queue's contents, overriding [forceInsert]
     *     and [delta]
     * @param delta Whether to add only missing song IDs when neither replacement nor case 3 applies
     * @param continuationEndpoint Video ID used as the radio seed, or null for no continuation
     * @param startIndex Initial position when creating or replacing a queue. In cases 3 and 4,
     *     selects the song identified by [mediaList] at this index, if found. Ignored when
     *     appending; [shuffled] overrides the selection.
     * @return The new queue or the queue matching [title], or null for an empty [mediaList]
     */
    fun addQueue(
        title: String,
        mediaList: List<MediaMetadata?>,
        shuffled: Boolean = false,
        forceInsert: Boolean = false,
        replace: Boolean = false,
        delta: Boolean = true,
        continuationEndpoint: String? = null,
        startIndex: Int = 0
    ): QueueSnapshot? {
        if (QUEUE_DEBUG)
            Log.d(
                TAG,
                "Adding to queue \"$title\". medialist size = ${mediaList.size}. forceInsert/replace/delta/startIndex = $forceInsert/$replace/$delta/$startIndex"
            )

        val case = QueueReducer.addQueueCase(queueState, title, mediaList, forceInsert, replace, delta)
            ?: return null

        return when (case) {
            AddQueueCase.New -> addNewQueue(title, mediaList, shuffled, continuationEndpoint, startIndex)
            is AddQueueCase.Replace -> {
                if (QUEUE_DEBUG)
                    Log.d(TAG, "Adding to queue: Replacing all queue items")
                val match = case.queueId
                update(match) { QueueReducer.replaceSongs(it, mediaList, startIndex) }
                if (shuffled) {
                    shuffle(match, false)
                }
                update(match) { QueueReducer.withPlaylistId(it, continuationEndpoint) }
                queue(match)
            }
            is AddQueueCase.SelectOnly -> {
                if (QUEUE_DEBUG)
                    Log.d(TAG, "Adding to queue: jump only")
                val match = case.queueId
                update(match) { QueueReducer.selectListedSong(it, mediaList, startIndex) }
                if (shuffled) {
                    shuffle(match, false)
                }
                update(match) { QueueReducer.withPlaylistId(it, continuationEndpoint) }
                queue(match)
            }
            is AddQueueCase.AddMissing -> {
                if (QUEUE_DEBUG)
                    Log.d(TAG, "Adding to queue: delta additive")
                val match = case.queueId
                update(match) { QueueReducer.addMissingSongs(it, mediaList, startIndex) }
                if (shuffled) {
                    shuffle(match, false)
                }
                update(match) { QueueReducer.withPlaylistId(it, continuationEndpoint) }
                queue(match)
            }
            is AddQueueCase.Append -> {
                if (QUEUE_DEBUG)  Log.d(TAG, "Adding to queue: additive")

                val match = case.queueId
                addSongsToQueue(match, Int.MAX_VALUE, mediaList.filterNotNull())
                if (shuffled) {
                    shuffle(match, false)
                }
                update(match) { QueueReducer.withPlaylistId(it, continuationEndpoint) }
                queue(match)
            }
        }
    }

    /**
     * Case 1 of [addQueue]. Removes a queue first at the queue limit. If that was the current
     * queue, the new queue becomes current.
     */
    private fun addNewQueue(
        title: String,
        mediaList: List<MediaMetadata?>,
        shuffled: Boolean,
        continuationEndpoint: String?,
        startIndex: Int,
    ): QueueSnapshot {
        // Precondition(s): radio queues never include local songs
        val toRemove = QueueReducer.queueToRemoveAtLimit(queueState, maxQueues)
        val currentRemoved = toRemove != null && toRemove == queueState.currentQueueId
        if (toRemove != null) {
            deleteQueue(toRemove)
        }

        val id = QueueEntity.generateQueueId()
        replace(
            QueueReducer.newQueue(queueState, id, title, mediaList, startIndex, continuationEndpoint, firstQueueIndex)
        )
        if (shuffled) {
            shuffle(id, false)
        }

        if (currentRemoved) {
            replace(QueueReducer.selectIfNoCurrent(queueState, id))
        }
        return queueWithId(id)
    }


    /**
     * Add songs to end of current queue & update it in the player
     */
    fun enqueueEnd(mediaList: List<MediaMetadata>) {
        getCurrentQueue()?.let {
            addSongsToQueue(it.id, Int.MAX_VALUE, mediaList)
        }
    }

    /**
     * Add songs to a queue and load it into the player. Does nothing if the queue is not open.
     *
     * @param queueId ID of the queue to update
     * @param pos Insertion index in playback order, clamped to the queue bounds
     * @param mediaList Songs to insert
     */
    fun addSongsToQueue(
        queueId: Long,
        pos: Int,
        mediaList: List<MediaMetadata>,
    ) {
        val q = queue(queueId) ?: return
        Log.d(TAG, "Inserting at position: ${pos.coerceIn(0, q.size)}")
        update(queueId) { QueueReducer.addSongs(it, pos, mediaList) }

        setCurrQueue(queueId, false, writeDifferences = true)
    }

    /**
     * Removes song from the current queue
     *
     * @param index Song index in playback order
     */
    fun removeCurrentQueueSong(index: Int): Boolean {
        val q = getCurrentQueue()
        return q != null && removeSong(q.id, index)
    }


    /**
     * Removes song from the queue. Removing the last song deletes the queue as [deleteQueue] does.
     * Does nothing if the queue is not open.
     *
     * @param queueId ID of the queue
     * @param index Song index in playback order
     */
    fun removeSong(queueId: Long, index: Int): Boolean {
        val currentMediaItemIndex = host.currentMediaItemIndex
        if (queue(queueId) == null) return false

        repairPosition(queueId)
        val item = queueWithId(queueId)
        if (item.shuffled) {
            Log.d(TAG, "Trying remove song at index: $index")
        }

        val before = queueState
        val removal = QueueReducer.removeSong(before, item, index, currentMediaItemIndex)
        if (removal.queue.entries.isEmpty()) {
            commitDeletion(queueId, before, removal.state)
            return removal.removed
        }

        replace(removal.state)
        return removal.removed
    }

    /**
     * Deletes a queue. If it is the current queue, the queue above it becomes current, or no
     * queue if there is none above. Leaves the player unchanged.
     *
     * @param queueId ID of the queue to delete
     * @return Number of remaining queues
     */
    fun deleteQueue(queueId: Long): Int {
        val before = queueState
        commitDeletion(queueId, before, QueueReducer.deleteQueue(before, queueId))
        return queueState.queues.size
    }

    /** Makes the open queues [after], which is [before] without the queue with [id]. */
    private fun commitDeletion(id: Long, before: QueueState, after: QueueState) {
        val title = before.queue(id)?.title
        if (QUEUE_DEBUG)
            Log.d(TAG, "DELETING QUEUE $title")

        if (title == null) {
            Log.w(TAG, "Cannot find queue to delete: $id")
            return
        }
        replace(after)
    }


    /**
     * Un-shuffles current queue
     *
     * @return Selected song index in the underlying queue
     * @throws IllegalStateException if there is no current queue
     */
    fun unShuffleCurrent() = unShuffle(checkNotNull(queueState.currentQueueId))

    /**
     * Un-shuffles a queue
     *
     * @return Selected song index in the underlying queue
     * @throws NoSuchElementException if the queue is not open
     */
    fun unShuffle(queueId: Long): Int {
        val item = queueWithId(queueId)
        if (item.shuffled) {
            if (QUEUE_DEBUG)
                Log.d(TAG, "Un-shuffling queue ${item.title}")

            update(queueId) { QueueReducer.unShuffle(it) }
        }
        bubbleUp(queueId)
        return queueWithId(queueId).queuePos
    }

    fun shuffleCurrent(preserveCurrent: Boolean = true) =
        shuffle(queueState.currentQueueId, preserveCurrent)


    /**
     * Shuffles a queue and enables shuffle mode.
     *
     * @param queueId ID of the queue to shuffle
     * @param preserveCurrent Whether to keep the selected song first; false selects the first
     *     shuffled song and resets its saved playback position
     * @return Selected song index in the underlying queue, or zero if the queue is not open
     */
    fun shuffle(
        queueId: Long?,
        preserveCurrent: Boolean = true,
    ): Int {
        val item = queueId?.let { queue(it) } ?: return 0
        if (QUEUE_DEBUG)
            Log.d(TAG, "Shuffling queue ${item.title}")

        update(item.id) { QueueReducer.shuffle(it, preserveCurrent, random) }
        bubbleUp(item.id)
        return queueWithId(item.id).queuePos
    }

    /**
     * Move a queue in the queue list
     *
     * @param fromIndex Index of the queue to move
     * @param toIndex Destination queue index
     */
    fun move(fromIndex: Int, toIndex: Int) {
        replace(QueueReducer.moveQueue(queueState, fromIndex, toIndex, firstQueueIndex))
        saveAllQueues()
    }


    /**
     * Move a song in the current queue
     *
     * @param fromIndex Song index in playback order
     * @param toIndex Destination index in playback order
     * @return Updated current song index, or null if there is no current queue
     */
    fun moveSong(fromIndex: Int, toIndex: Int) =
        getCurrentQueue()?.let { moveSong(it.id, fromIndex, toIndex) }

    /**
     * Move a song, given a queue. The current entry stays current.
     *
     * @param queueId ID of the queue to operate on
     * @param fromIndex Song index in playback order
     * @param toIndex Destination index in playback order
     * @return Updated current song index
     */
    private fun moveSong(
        queueId: Long,
        fromIndex: Int,
        toIndex: Int,
    ): Int {
        // An invalid selection turns shuffle off before the move.
        repairPosition(queueId)
        update(queueId) { QueueReducer.moveSong(it, fromIndex, toIndex) }

        if (QUEUE_DEBUG)
            Log.d(TAG, "Moved item from $fromIndex to $toIndex")

        return queueWithId(queueId).queuePos
    }


    /**
     * =================
     * Player management
     * =================
     */

    fun getAllQueues(): List<QueueSnapshot> = queueState.queues


    /**
     * Selects an open queue matching all player song IDs in playback order.
     * Prefers the current queue. A changed selection moves the queue to the end.
     * Saves the order when persistence is enabled. Leaves the player's playlist unchanged.
     * Main thread only.
     *
     * @return Whether a matching queue was found
     */
    fun selectQueueInPlayer(): Boolean {
        val playerIds = playerSongIds()
        if (playerIds.isEmpty()) return false
        val selection = QueueReducer.selectQueueOfPlayer(queueState, playerIds, firstQueueIndex)
        if (selection.state != queueState) {
            replace(selection.state)
        }
        if (selection.moved) {
            saveAllQueues()
            saveCurrentQueueId()
        }
        return selection.found
    }

    private fun playerSongIds() = List(host.mediaItemCount) { host.getMediaItemIdAt(it) }

    /** Whether the player's songs are those of [q] in playback order, by song ID. */
    fun playerHasSongsOf(q: QueueSnapshot): Boolean = q.playbackEntries().map { it.song.id } == playerSongIds()

    /**
     * Applies [transition] as [QueueReducer.songTransition] does, and saves the changed queues.
     * Main thread only.
     */
    fun onSongTransition(transition: QueueCommand.SongTransition): QueueCommand.SongTransitionResult {
        val change = QueueReducer.songTransition(queueState, transition, ::playerSongIds, firstQueueIndex)
        if (change.state != queueState) {
            replace(change.state)
        }
        if (change.moved) {
            saveAllQueues()
            saveCurrentQueueId()
        }
        return change.result
    }

    /**
     * Returns the current queue. If there is none, makes the last queue current and returns null.
     */
    fun getCurrentQueue(): QueueSnapshot? {
        queueState.currentQueue?.let { return it }
        replace(queueState.copy(currentQueueId = queueState.queues.lastOrNull()?.id))
        return null
    }

    fun renameQueue(queueId: Long, newName: String) {
        val queue = queue(queueId) ?: return
        val oldTitle = queue.title
        replace(QueueReducer.renameQueue(queueState, queueId, newName))

        if (QUEUE_DEBUG)
            Log.d(TAG, "Renamed queue from \"$oldTitle\" to \"$newName\"")
    }

    /**
     * Loads the current queue into the player. Must be called on the main thread.
     *
     * A missing or empty queue clears the player.
     *
     * @param shouldResume Whether to use the saved position or the default start when reloading;
     *     an already-playing target keeps its position regardless of this flag
     * @return Current queue, or null if there is none
     */
    fun setCurrQueue(shouldResume: Boolean = true): QueueSnapshot? {
        val q = getCurrentQueue()
        setCurrQueue(q?.id, shouldResume)
        return q?.let { queue(it.id) }
    }

    /**
     * Loads a queue into the player. Must be called on the main thread. Inside
     * [writeToPlayerAfter], makes the queue current at once and loads it when that call ends.
     *
     * @param queueId ID of the queue to load; null, a queue that is not open, or an empty queue
     *     clears the player
     * @param shouldResume Whether to use the saved position or the default start when reloading;
     *     an already-playing target keeps its position regardless of this flag
     * @return Selected song index in playback order, or null when the player is cleared
     */
    fun setCurrQueue(queueId: Long?, shouldResume: Boolean = true): Int? =
        setCurrQueue(queueId, shouldResume, writeDifferences = false)

    /**
     * Does what [setCurrQueue] with two parameters does.
     *
     * @param writeDifferences Whether to write the songs with [PlayerSync.update] instead of [PlayerSync.load]
     */
    fun setCurrQueue(queueId: Long?, shouldResume: Boolean, writeDifferences: Boolean): Int? {
        val item = queueId?.let { queue(it) }
        if (QUEUE_DEBUG)
            Log.d(
                TAG,
                "Loading queue ${item?.title ?: "null"} into player. Shuffle state = ${item?.shuffled}"
            )

        if (item == null || item.entries.isEmpty()) {
            writeToPlayer(PlayerWrite.Clear)
            return null
        }

        repairPosition(item.id)
        val q = queueWithId(item.id)
        replace(queueState.copy(currentQueueId = q.id))
        writeToPlayer(PlayerWrite.Load(q.id, shouldResume, writeDifferences))

        return q.currentPlaybackPos ?: 0
    }

    /** A write to the player asked for by [setCurrQueue]. */
    private sealed interface PlayerWrite {
        data object Clear : PlayerWrite
        data class Load(val queueId: Long, val shouldResume: Boolean, val writeDifferences: Boolean) : PlayerWrite
    }

    // Main thread only.
    private var deferringPlayerWrites = false

    // Main thread only.
    private var pendingPlayerWrite: PlayerWrite? = null

    private fun writeToPlayer(write: PlayerWrite) {
        if (deferringPlayerWrites) {
            pendingPlayerWrite = write
        } else {
            write(write)
        }
    }

    private fun write(write: PlayerWrite) {
        when (write) {
            PlayerWrite.Clear -> playerSync.clear()
            is PlayerWrite.Load -> {
                val q = queue(write.queueId) ?: return
                val queuePos = q.currentPlaybackPos ?: 0
                val lastSongPos = if (write.shouldResume) q.lastSongPos else C.TIME_UNSET
                val mediaItems = q.playbackEntries()

                if (QUEUE_DEBUG)
                    Log.d(
                        TAG, "Setting current queue. in bounds: ${queuePos >= 0 && queuePos < mediaItems.size}, " +
                                "queuePos: $queuePos, real queuePos: ${q.queuePos}, lastSongPos: $lastSongPos" +
                                "ids: ${host.currentSongId}, ${mediaItems[queuePos].song.id}"
                    )

                if (write.writeDifferences) {
                    playerSync.update(mediaItems, queuePos, lastSongPos)
                } else {
                    playerSync.load(mediaItems, queuePos, lastSongPos)
                }

                bubbleUp(q.id)
                host.onQueueLoaded()
            }
        }
    }

    /**
     * Runs [block], then writes to the player once. Main thread only.
     * - If [setCurrQueue] was called in [block], writes as the last call asked.
     * - Otherwise, if the player held the entries of the current queue before [block] and that
     *   queue is still current, writes the changes to its entries as [PlayerSync.sync] does.
     *
     * A call made inside [block] only runs its own block.
     *
     * @param syncChanges Whether to write the changes in the second case
     */
    fun <T> writeToPlayerAfter(syncChanges: Boolean, block: () -> T): T {
        if (deferringPlayerWrites) return block()

        val currentBefore = queueState.currentQueue
        val playerHeldCurrent = syncChanges && currentBefore != null && playerHolds(currentBefore)
        val result: T
        val write: PlayerWrite?
        deferringPlayerWrites = true
        try {
            result = block()
        } finally {
            deferringPlayerWrites = false
            write = pendingPlayerWrite
            pendingPlayerWrite = null
        }

        if (write != null) {
            write(write)
        } else if (playerHeldCurrent) {
            queueState.currentQueue
                ?.takeIf { it.id == currentBefore.id }
                ?.let { playerSync.sync(it.playbackEntries()) }
        }
        return result
    }

    /** Whether the player holds the entries of [q] in playback order. */
    private fun playerHolds(q: QueueSnapshot): Boolean {
        val entries = q.playbackEntries()
        return host.mediaItemCount == entries.size &&
                entries.indices.all { host.getQueueEntryAt(it)?.entryId == entries[it].entryId }
    }

    /**
     * Update the current position index of the current queue. Selecting a different song clears
     * the saved playback position.
     *
     * @param index Song index in playback order
     */
    fun setCurrQueuePosIndex(index: Int) {
        getCurrentQueue()?.let { q ->
            update(q.id) { QueueReducer.selectSong(it, index, clearPositionOnChange = true) }
        }
    }

    /**
     * Selects the song at [index] of a queue without clearing its saved playback position.
     * Does not update the player. Main thread only.
     *
     * @param queueId ID of the queue
     * @param index Song index in playback order
     */
    fun selectSong(queueId: Long, index: Int) {
        update(queueId) { QueueReducer.selectSong(it, index, clearPositionOnChange = false) }
    }

    /**
     * If the position of a queue is outside the queue, selects the first song and turns shuffle
     * off. Main thread only.
     *
     * @return The queue, or null if it is not open
     */
    fun repairPosition(queueId: Long): QueueSnapshot? {
        update(queueId) { QueueReducer.repairPosition(it) }
        return queue(queueId)
    }

    /**
     * Stores [positionMs] as the resume position of the current queue, if its selected song is
     * [songId]. Main thread only.
     */
    fun recordSongPosition(songId: String?, positionMs: Long) {
        val q = getCurrentQueue() ?: return
        if (songId != null && q.entries.getOrNull(q.queuePos)?.song?.id == songId) {
            setLastSongPos(q.id, positionMs)
        }
    }

    /** Sets the saved playback position of a queue. Main thread only. */
    fun setLastSongPos(queueId: Long, positionMs: Long) {
        update(queueId) { QueueReducer.withLastSongPos(it, positionMs) }
    }

    /**
     * Sets the song ID to continue a queue from. Main thread only.
     *
     * @param playlistId Song ID, or null for no continuation
     */
    fun setPlaylistId(queueId: Long, playlistId: String?) {
        update(queueId) { QueueReducer.withPlaylistId(it, playlistId) }
    }


    /**
     * ========================
     * Database sync management
     * ========================
     */

    /** Waits until every database write requested so far has finished. */
    suspend fun flushDatabaseWrites() = QueueStore.flush()

    /**
     * Saves the songs and metadata of the open queues whose IDs are in [ids] when persistence
     * is enabled.
     */
    fun saveQueueSongs(ids: Set<Long>) = requestSave { store.saveQueueSongs(it, ids) }

    /** Saves the metadata of the current queue when persistence is enabled. */
    fun saveCurrentQueue() {
        getCurrentQueue()?.let { q -> requestSave { store.saveQueue(q) } }
    }

    /** Saves which queue is current when persistence is enabled. */
    fun saveCurrentQueueId() = requestSave { store.saveCurrentQueueId(it) }

    /** Saves that there is no current queue when persistence is enabled. */
    fun saveNoCurrentQueue() = requestSave { store.saveNoCurrentQueue() }

    /**
     * Saves the metadata of all open queues when persistence is enabled. Deletes other stored
     * queues, except non-empty queues when [storedQueuesLoaded] is true.
     */
    fun saveAllQueues() = requestSave { store.saveAllQueues(it, firstQueueIndex) }
}
