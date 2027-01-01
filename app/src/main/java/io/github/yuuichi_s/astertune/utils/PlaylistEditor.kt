/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.utils

import android.content.Context
import com.zionhuang.innertube.YouTube
import com.zionhuang.innertube.models.PlaylistAddResult
import com.zionhuang.innertube.models.PlaylistItem
import com.zionhuang.innertube.models.SongItem
import com.zionhuang.innertube.utils.completed
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.constants.SyncMode
import io.github.yuuichi_s.astertune.constants.YtmSyncModeKey
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.entities.PlaylistEntity
import io.github.yuuichi_s.astertune.db.entities.PlaylistSongMap
import io.github.yuuichi_s.astertune.db.fillEmptyBookmarkedPlaylist
import io.github.yuuichi_s.astertune.db.insertPlaylistSongs
import io.github.yuuichi_s.astertune.db.savePlaylistBookmark
import io.github.yuuichi_s.astertune.extensions.isInternetConnected
import io.github.yuuichi_s.astertune.extensions.isUserLoggedIn
import io.github.yuuichi_s.astertune.extensions.toEnum
import io.github.yuuichi_s.astertune.models.MediaMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

data class PlaylistEditResult(
    val status: Status,
    val issue: Issue? = null,
) {
    enum class Status { COMPLETED, UNCHANGED, PARTIAL_FAILURE, FAILED }

    data class Issue(val cause: Exception, val messageRes: Int? = null)
}

/** Returns [rows] with [row] placed before [successor], or last if it is null, or null if the order is unchanged. */
private fun <T> movedBefore(rows: List<T>, row: T, successor: T?): List<T>? {
    val fromIndex = rows.indexOf(row)
    require(fromIndex >= 0)
    if (rows.getOrNull(fromIndex + 1) == successor) return null
    val reordered = rows.toMutableList()
    reordered.removeAt(fromIndex)
    val toIndex = if (successor == null) reordered.size else reordered.indexOf(successor)
    require(toIndex >= 0)
    reordered.add(toIndex, row)
    return reordered
}

/**
 * Edits playlists in the database and on YouTube.
 *
 * Saves to the database are ordered by a per-playlist save lock that is never held while
 * communicating with YouTube. Changes to YouTube are sent one at a time per playlist, in the
 * order they were saved. Additions are sent first and saved before the next change is sent.
 */
@Singleton
class PlaylistEditor @Inject constructor(
    private val database: MusicDatabase,
    @ApplicationContext private val context: Context,
) {
    private val saveLocks = ConcurrentHashMap<String, Mutex>()
    private val lastSends = ConcurrentHashMap<String, Job>()
    private val additions = ConcurrentHashMap<String, Additions>()
    private val sendScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun bookmark(
        playlist: PlaylistItem,
        songs: List<SongItem>?,
    ): PlaylistEditResult = withContext(Dispatchers.IO) {
        perform {
            val bookmark = database.savePlaylistBookmark(playlist, songs.orEmpty())
            if (bookmark.added) launch { YouTube.likePlaylist(playlist.id, true) }
            if (songs == null) {
                requireNetwork()
                attempt(R.string.playlist_sync_failed) {
                    val page = YouTube.playlist(playlist.id).completed().getOrThrow()
                    database.fillEmptyBookmarkedPlaylist(bookmark.id, page)
                }
            }
            if (bookmark.added) completed() else unchanged()
        }
    }

    suspend fun add(
        playlistId: String,
        songs: List<MediaMetadata>,
        skipDuplicates: Boolean,
    ): PlaylistEditResult = perform {
        withContext(Dispatchers.IO) {
            val playlist = playlistEntity(playlistId)
            val songIds = songs.map { it.id }
            if (playlist.isLocal) {
                return@withContext locally(playlistId) {
                    save {
                        check(playlistExists(playlistId))
                        val duplicates = if (skipDuplicates) playlistDuplicates(playlistId, songIds) else emptySet()
                        val pending = songs.filterNot { it.id in duplicates }
                        if (pending.isEmpty()) return@save unchanged()

                        pending.distinctBy { it.id }.forEach { insert(it) }
                        val addedIds = addSongToPlaylist(playlistId, pending.map { it.id })
                        if (addedIds.size == pending.size) {
                            completed()
                        } else {
                            val issue = PlaylistEditResult.Issue(
                                IllegalStateException("Some source songs are no longer in the database"),
                            )
                            val status = if (addedIds.isEmpty()) {
                                PlaylistEditResult.Status.FAILED
                            } else {
                                PlaylistEditResult.Status.PARTIAL_FAILURE
                            }
                            PlaylistEditResult(status, issue)
                        }
                    }
                }
            }

            val duplicates = if (skipDuplicates) database.playlistDuplicates(playlistId, songIds) else emptySet()
            val pending = songs.filterNot { it.id in duplicates }
            if (pending.isEmpty()) return@withContext unchanged()

            val remoteSongs = pending.filterNot { it.isLocal }
            if (remoteSongs.isEmpty()) {
                fail(R.string.playlist_add_local_to_synced_note, "Local songs cannot be added to a synced playlist")
            }
            val result = addToYouTube(playlistId, writableBrowseId(playlist), remoteSongs)
            if (remoteSongs.size < pending.size && result.status == PlaylistEditResult.Status.COMPLETED) {
                result.copy(status = PlaylistEditResult.Status.PARTIAL_FAILURE)
            } else {
                result
            }
        }
    }

    suspend fun remove(playlistId: String, row: PlaylistSongMap): PlaylistEditResult = perform {
        val edit = locally(playlistId) {
            val playlist = playlistEntity(playlistId)
            val removed = save {
                val rows = songMapsToPlaylist(playlistId, 0)
                val current = rows.currentRow(playlist, row)
                delete(current)
                updatePlaylistPositions(rows.filterNot { it.id == current.id })
                if (!playlist.isLocal && playlist.isEditable) {
                    playlist.browseId?.let { updateRemoteSongCount(it, rows.size - 1) }
                }
                current
            }

            val setVideoId = removed.setVideoId
            if (playlist.isLocal || !playlist.isEditable || setVideoId == null) {
                LocalEdit(completed())
            } else {
                LocalEdit(completed(), enqueueSend(playlistId) {
                    YouTube.removeFromPlaylist(writableBrowseId(playlist), removed.songId, setVideoId).getOrThrow()
                })
            }
        }
        finish(edit)
    }

    /**
     * Saves the move to the database and returns. The returned result completes when YouTube
     * has also been updated.
     */
    suspend fun move(
        playlistId: String,
        row: PlaylistSongMap,
        successor: PlaylistSongMap?,
    ): Deferred<PlaylistEditResult> {
        val edit = try {
            attempt {
                locally(playlistId) {
                    val playlist = playlistEntity(playlistId)
                    val move = save {
                        val rows = songMapsToPlaylist(playlistId, 0)
                        val current = rows.currentRow(playlist, row)
                        val following = successor?.let { rows.currentRow(playlist, it) }
                        val reordered = movedBefore(rows, current, following) ?: return@save null
                        updatePlaylistPositions(reordered)
                        SongMove(current, following, rows.last())
                    }

                    when {
                        move == null -> LocalEdit(unchanged())
                        playlist.isLocal -> LocalEdit(completed())
                        else -> LocalEdit(completed(), enqueueSend(playlistId) { sendMove(playlist, move) })
                    }
                }
            }
        } catch (failure: EditFailure) {
            return CompletableDeferred(PlaylistEditResult(PlaylistEditResult.Status.FAILED, failure.issue))
        }
        return sendScope.async { finish(edit) }
    }

    suspend fun clear(playlistId: String): PlaylistEditResult = perform {
        locally(playlistId) {
            save {
                if (playlistSongCount(playlistId) == 0) return@save unchanged()
                clearPlaylist(playlistId)
                completed()
            }
        }
    }

    /**
     * Replaces the playlist's songs with those on YouTube. Fails without saving when an addition
     * to the playlist is being sent, or starts while the songs are fetched.
     */
    suspend fun refresh(playlistId: String, fromLibrarySync: Boolean = false): PlaylistEditResult = perform {
        withContext(Dispatchers.IO) {
            val playlist = playlistEntity(playlistId)
            val browseId = checkNotNull(playlist.browseId?.takeIf { it.isNotBlank() })
            if (fromLibrarySync && !playlist.isEditable && database.playlistSongCount(playlistId) == 0) {
                return@withContext unchanged()
            }
            val additions = additionsFor(playlistId)
            val startedBeforeFetch = lockFor(playlistId).withLock {
                if (additions.active.get() > 0) null else additions.started.get()
            } ?: return@withContext additionOverlapped()
            val songs = fetchSongs(browseId)
            val saved = locally(playlistId) {
                save {
                    if (additions.started.get() != startedBeforeFetch) return@save false
                    replacePlaylistSongs(playlistId, songs)
                    updateRemoteSongCount(browseId, songs.size)
                    true
                }
            }
            if (saved) completed() else additionOverlapped()
        }
    }

    /**
     * Sends the additions after the playlist's earlier sends, and saves the songs YouTube added
     * before its later sends start.
     */
    private suspend fun addToYouTube(
        playlistId: String,
        browseId: String,
        songs: List<MediaMetadata>,
    ): PlaylistEditResult {
        val additions = additionsFor(playlistId)
        val sending = lockFor(playlistId).withLock {
            additions.started.incrementAndGet()
            additions.active.incrementAndGet()
            enqueueSend(playlistId) {
                try {
                    val (sent, failure) = sendAdditions(browseId, songs.map { it.id })
                    val entries = songs.zip(sent).mapNotNull { (song, result) ->
                        (result as? PlaylistAddResult.Added)?.let { song to it.setVideoId }
                    }
                    if (entries.isNotEmpty()) {
                        locally(playlistId) {
                            save(R.string.playlist_add_failed) { appendPlaylistSongs(playlistId, entries) }
                        }
                    }
                    entries.size to failure
                } finally {
                    additions.active.decrementAndGet()
                }
            }
        }
        val (added, failure) = sending.await()
        if (added == songs.size) return completed()

        val issue = failure ?: PlaylistEditResult.Issue(
            IllegalStateException("YouTube did not add some of the songs"),
            R.string.playlist_add_rejected,
        )
        val status = if (added == 0) PlaylistEditResult.Status.FAILED else PlaylistEditResult.Status.PARTIAL_FAILURE
        return PlaylistEditResult(status, issue)
    }

    /** Stops at the first failed request and returns the results so far with that failure. */
    private suspend fun sendAdditions(
        browseId: String,
        songIds: List<String>,
    ): Pair<List<PlaylistAddResult>, PlaylistEditResult.Issue?> {
        val sent = mutableListOf<PlaylistAddResult>()
        for (id in songIds) {
            try {
                sent += attempt(R.string.playlist_add_rejected) {
                    YouTube.addToPlaylist(browseId, id).getOrThrow()
                }
            } catch (failure: EditFailure) {
                return sent to failure.issue
            }
        }
        return sent to null
    }

    private suspend fun sendMove(playlist: PlaylistEntity, move: SongMove) {
        val browseId = writableBrowseId(playlist)
        val movingId = checkNotNull(move.row.setVideoId)
        if (move.successor != null) {
            val successorId = checkNotNull(move.successor.setVideoId)
            YouTube.moveSongPlaylist(browseId, movingId, successorId).getOrThrow()
        } else {
            // YouTube needs a successor. Move before the last row, then swap the two.
            val lastId = checkNotNull(move.last.setVideoId)
            YouTube.moveSongPlaylist(browseId, movingId, lastId).getOrThrow()
            YouTube.moveSongPlaylist(browseId, lastId, movingId).getOrThrow()
        }
    }

    private fun MusicDatabase.appendPlaylistSongs(
        playlistId: String,
        entries: List<Pair<MediaMetadata, String>>,
    ) {
        check(playlistExists(playlistId))
        var position = nextPlaylistPosition(playlistId)
        entries.forEach { (song, setVideoId) ->
            insert(song)
            insert(
                PlaylistSongMap(
                    playlistId = playlistId,
                    songId = song.id,
                    position = position++,
                    setVideoId = setVideoId,
                )
            )
        }
    }

    private fun MusicDatabase.replacePlaylistSongs(playlistId: String, songs: List<SongItem>) {
        check(playlistExists(playlistId))
        clearPlaylist(playlistId)
        insertPlaylistSongs(playlistId, songs)
    }

    private suspend fun fetchSongs(browseId: String): List<SongItem> = attempt {
        requireNetwork()
        YouTube.playlist(browseId).completed().getOrThrow().songs
    }

    private fun List<PlaylistSongMap>.currentRow(playlist: PlaylistEntity, row: PlaylistSongMap): PlaylistSongMap {
        val setVideoId = row.setVideoId
        return checkNotNull(firstOrNull {
            if (!playlist.isLocal && setVideoId != null) it.setVideoId == setVideoId else it.id == row.id
        }) { "Playlist row no longer exists" }
    }

    private suspend fun playlistEntity(playlistId: String): PlaylistEntity =
        checkNotNull(database.playlist(playlistId).first()?.playlist) { "Playlist no longer exists" }

    private fun writableBrowseId(playlist: PlaylistEntity): String {
        check(playlist.isEditable && context.isUserLoggedIn() &&
            context.dataStore[YtmSyncModeKey].toEnum(SyncMode.RW) == SyncMode.RW
        ) { "Playlist is not writable on YouTube" }
        requireNetwork()
        return checkNotNull(playlist.browseId?.takeIf { it.isNotBlank() })
    }

    private fun requireNetwork() {
        if (!context.isInternetConnected()) fail(R.string.error_no_internet, "No network connection")
    }

    private fun fail(messageRes: Int, message: String): Nothing =
        throw EditFailure(PlaylistEditResult.Issue(IllegalStateException(message), messageRes))

    private suspend fun <T> save(messageRes: Int? = null, block: MusicDatabase.() -> T): T =
        attempt(messageRes) { database.awaitTransaction(block) }

    private fun lockFor(playlistId: String): Mutex = saveLocks.computeIfAbsent(playlistId) { Mutex() }

    private fun additionsFor(playlistId: String): Additions = additions.computeIfAbsent(playlistId) { Additions() }

    /** Runs [block] on the IO dispatcher under the playlist's save lock. */
    private suspend fun <T> locally(playlistId: String, block: suspend () -> T): T =
        lockFor(playlistId).withLock { withContext(Dispatchers.IO) { block() } }

    /** Starts [send] after the playlist's previous send has ended. Call it under the playlist's save lock. */
    private fun <T> enqueueSend(playlistId: String, send: suspend () -> T): Deferred<T> {
        val previous = lastSends[playlistId]
        val sending = sendScope.async(start = CoroutineStart.LAZY) {
            previous?.join()
            send()
        }
        lastSends[playlistId] = sending
        sending.invokeOnCompletion { lastSends.remove(playlistId, sending) }
        sending.start()
        return sending
    }

    private suspend fun finish(edit: LocalEdit): PlaylistEditResult {
        val sending = edit.sending ?: return edit.result
        return try {
            attempt { sending.await() }
            edit.result
        } catch (failure: EditFailure) {
            PlaylistEditResult(PlaylistEditResult.Status.PARTIAL_FAILURE, failure.issue)
        }
    }

    private suspend fun perform(action: suspend () -> PlaylistEditResult): PlaylistEditResult = try {
        attempt(action = action)
    } catch (failure: EditFailure) {
        PlaylistEditResult(PlaylistEditResult.Status.FAILED, failure.issue)
    }

    /** Runs [action] and rethrows a failure other than an [EditFailure] as one that shows [messageRes]. */
    private suspend fun <T> attempt(messageRes: Int? = null, action: suspend () -> T): T = try {
        action()
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: EditFailure) {
        throw failure
    } catch (failure: Exception) {
        throw EditFailure(PlaylistEditResult.Issue(failure, messageRes))
    }

    private fun completed() = PlaylistEditResult(PlaylistEditResult.Status.COMPLETED)

    private fun unchanged() = PlaylistEditResult(PlaylistEditResult.Status.UNCHANGED)

    private fun additionOverlapped() = PlaylistEditResult(
        PlaylistEditResult.Status.FAILED,
        PlaylistEditResult.Issue(IllegalStateException("An addition to the playlist overlapped the sync")),
    )

    private class EditFailure(val issue: PlaylistEditResult.Issue) : Exception(issue.cause)

    /** Additions to one playlist being sent, and the number started so far. */
    private class Additions {
        val active = AtomicInteger()
        val started = AtomicLong()
    }

    /** A saved edit and, when YouTube must also change, its queued send. */
    private class LocalEdit(val result: PlaylistEditResult, val sending: Deferred<Unit>? = null)

    private data class SongMove(
        val row: PlaylistSongMap,
        val successor: PlaylistSongMap?,
        val last: PlaylistSongMap,
    )
}
