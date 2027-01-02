/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.tagedit

import android.os.ParcelFileDescriptor
import android.util.Log
import com.kyant.taglib.Picture
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.entities.AlbumEntity
import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.models.toMediaMetadata
import io.github.yuuichi_s.astertune.utils.LocalArtworkRevisions
import io.github.yuuichi_s.astertune.utils.scanners.LocalAlbumArtworkStatus
import io.github.yuuichi_s.astertune.utils.scanners.LocalMediaScanner
import io.github.yuuichi_s.astertune.utils.scanners.LocalSongWriteLock
import io.github.yuuichi_s.astertune.utils.scanners.TagLibScanner
import io.github.yuuichi_s.astertune.utils.scanners.selectLocalAlbumArtwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Tag edits for a local song.
 *
 * @param properties Tags by TagLib property name. Omitted tags are removed.
 * @param pictures A function called just before writing. Pass null to keep existing pictures
 *     or supply a function that returns an empty list to remove them all.
 */
data class LocalTagEdit(
    val songId: String,
    val file: File,
    val properties: Map<String, List<String>>,
    val pictures: (() -> List<Picture>)?,
)

/** Songs saved together, and whether they all have the same artist, album, and genre tags. */
class EditedSongs(
    val ids: Set<String>,
    val haveSameArtist: Boolean = true,
    val haveSameAlbum: Boolean = true,
    val haveSameGenres: Boolean = true,
) {
    companion object {
        fun of(edits: List<LocalTagEdit>): EditedSongs {
            val fields = edits.map { SongTagEditor.fields(it.file, it.properties) }
            return EditedSongs(
                ids = edits.mapTo(HashSet()) { it.songId },
                haveSameArtist = fields.distinctBy { it.artist }.size <= 1,
                haveSameAlbum = fields.distinctBy { it.album }.size <= 1,
                haveSameGenres = fields.distinctBy { it.genres }.size <= 1,
            )
        }
    }
}

/**
 * A request to rename a local album to [title].
 *
 * Reuse this instance on retry to preserve the merge target identified before the first save.
 */
class LocalAlbumRename(val albumId: String, val title: String) {
    internal var isStarted = false

    /** The merge target's ID before the first save, or null if there was no match. */
    internal var mergeIntoId: String? = null

    /** The album's artwork before the first save. */
    internal var thumbnailUrl: String? = null

    /** The renamed album before the first save, by the ID of each of its songs. */
    internal var albumBySong: Map<String, AlbumEntity> = emptyMap()
}

sealed interface LocalTagSaveResult {
    /** Nothing was saved because a scan was running. */
    data object ScannerBusy : LocalTagSaveResult

    /**
     * The result of saving song tags and any requested album rename.
     *
     * Files may have changed even when the database was not updated.
     *
     * @param renameFailed True if all song edits succeeded but the album rename needs a retry.
     */
    data class Finished(val failedSongIds: List<String>, val renameFailed: Boolean = false) : LocalTagSaveResult
}

/**
 * Saves tag edits to local files and updates the database.
 *
 * [replaceInQueues] and [onFileWritten] run on the main thread.
 *
 * @param artworkStatus Records an interrupted save so that the next scan checks album artwork.
 * @param openForWrite Opens a file for writing, or returns null on failure.
 * @param replaceInQueues Updates the open queues after a successful save.
 * @param onFileWritten Receives the song ID as soon as writing to an opened file ends, before
 *     the database is updated. Also runs if the write fails.
 */
class LocalTagSaver(
    private val database: MusicDatabase,
    private val artworkStatus: LocalAlbumArtworkStatus,
    private val openForWrite: (File) -> ParcelFileDescriptor?,
    private val replaceInQueues: ((MediaMetadata) -> Unit)?,
    private val onFileWritten: ((songId: String) -> Unit)?,
) {
    /**
     * Saves [edits] one song at a time.
     *
     * Waits for other saves to finish but returns [LocalTagSaveResult.ScannerBusy]
     * if a scan is in progress. Updates the database only after successfully
     * writing and rereading each file. If canceled, finishes the current song and
     * leaves the remaining songs unchanged.
     *
     * @param rename The album rename to complete after all edits succeed. Saved songs may
     *     move to another album even if other edits fail. Pass an empty list of edits to
     *     retry only the rename.
     * @param onProgress Called after each edit, including failed ones.
     */
    suspend fun save(
        edits: List<LocalTagEdit>,
        rename: LocalAlbumRename? = null,
        onProgress: (tried: Int, total: Int) -> Unit = { _, _ -> },
    ): LocalTagSaveResult {
        if (LocalMediaScanner.scannerState.value > 0) return LocalTagSaveResult.ScannerBusy

        return LocalSongWriteLock.save.withLock {
            if (!LocalSongWriteLock.scanOrSave.tryLock()) return@withLock LocalTagSaveResult.ScannerBusy
            try {
                val (albums, albumBySong) = try {
                    withContext(Dispatchers.IO) { database.allLocalAlbums() to database.localAlbumBySong() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Could not read albums", e)
                    return@withLock LocalTagSaveResult.Finished(
                        failedSongIds = edits.map { it.songId },
                        renameFailed = rename != null && edits.isEmpty(),
                    )
                }
                val artworkBefore = albums.associate { it.id to it.thumbnailUrl }
                if (rename != null && !rename.isStarted) {
                    rename.mergeIntoId = database.localAlbumToMergeInto(albums, rename.albumId, rename.title)?.id
                    rename.thumbnailUrl = artworkBefore[rename.albumId]
                    rename.albumBySong = albumBySong.filterValues { it.id == rename.albumId }
                        .mapValues { it.value.copy(title = rename.title) }
                    rename.isStarted = true
                }
                val wasArtworkSelected = artworkStatus.isSelected()
                artworkStatus.setSelected(false)
                val changedAlbumIds = LinkedHashSet<String>()
                try {
                    val failed = ArrayList<String>()
                    val editedSongs = EditedSongs.of(edits)
                    edits.forEachIndexed { index, edit ->
                        currentCoroutineContext().ensureActive()
                        if (!withContext(NonCancellable) { save(edit, rename?.albumId, editedSongs, changedAlbumIds) }) {
                            failed += edit.songId
                        }
                        onProgress(index + 1, edits.size)
                    }
                    val renameFailed = withContext(NonCancellable) {
                        if (rename == null || failed.isNotEmpty()) {
                            finishAlbums(editedSongs.ids, albumBySong, null, changedAlbumIds)
                            if (rename != null) deleteIfEmpty(rename.albumId)
                            false
                        } else {
                            !finishAlbums(editedSongs.ids, albumBySong, rename, changedAlbumIds) &&
                                    !deleteIfEmpty(rename.albumId)
                        }
                    }
                    LocalTagSaveResult.Finished(failed, renameFailed)
                } finally {
                    withContext(NonCancellable) {
                        val selected = selectArtwork(changedAlbumIds, artworkBefore, rename)
                        if (selected && wasArtworkSelected) artworkStatus.setSelected(true)
                    }
                }
            } finally {
                LocalSongWriteLock.scanOrSave.unlock()
            }
        }
    }

    /**
     * Completes [rename] and regroups the albums of the edited songs.
     *
     * Adds the albums that received songs to [changedAlbumIds]. Returns false on failure.
     */
    private suspend fun finishAlbums(
        editedSongIds: Set<String>,
        albumBySong: Map<String, AlbumEntity>,
        rename: LocalAlbumRename?,
        changedAlbumIds: MutableSet<String>,
    ): Boolean {
        val changedSongIds = try {
            database.awaitTransaction {
                val renamed = rename?.let { finishLocalAlbumRename(it.albumId, it.title, it.mergeIntoId) }.orEmpty()
                val renamedFrom = rename?.albumBySong.orEmpty()
                val before = albumBySong + renamedFrom
                val songIds = editedSongIds + renamedFrom.keys
                val names = listOf(before, localAlbumBySong()).flatMap { albums -> songIds.mapNotNull { albums[it]?.title } }
                val moved = regroupLocalAlbums(names, before)
                if (moved.isNotEmpty()) refreshLocalAlbums()
                moved.mapNotNullTo(changedAlbumIds) { localSongEntity(it)?.albumId }
                (renamed + moved).distinct()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not update albums", e)
            return false
        }
        changedSongIds.forEach { updateQueues(it) }
        return true
    }

    /**
     * Deletes all empty, unbookmarked local albums.
     *
     * Returns true only if [albumId] is confirmed to be absent after cleanup.
     */
    private suspend fun deleteIfEmpty(albumId: String): Boolean = try {
        database.awaitTransaction {
            deleteUnbookmarkedLocalAlbumsWithoutSongs()
            albumById(albumId) == null
        }
    } catch (e: Exception) {
        Log.w(TAG, "Could not delete empty albums", e)
        false
    }

    private suspend fun updateQueues(songId: String) {
        val song = try {
            database.song(songId).first()?.toMediaMetadata()
        } catch (e: Exception) {
            Log.w(TAG, "Could not read $songId to update the queues", e)
            null
        }
        if (song != null && replaceInQueues != null) {
            withContext(Dispatchers.Main) { replaceInQueues(song) }
        }
    }

    /**
     * Selects artwork for [albumIds] and for local albums whose artwork differs from [artworkBefore].
     *
     * Restores the renamed album's artwork if its song is still in the album. Returns false on failure.
     */
    private suspend fun selectArtwork(
        albumIds: Set<String>,
        artworkBefore: Map<String, String?>,
        rename: LocalAlbumRename?,
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val thumbnailUrl = rename?.thumbnailUrl
            if (thumbnailUrl != null && thumbnailUrl in database.localAlbumSongPaths(rename.albumId)) {
                database.updateAlbumThumbnail(rename.albumId, thumbnailUrl)
            }
            val updatedAlbumIds = database.allLocalAlbums()
                .filter { it.thumbnailUrl != artworkBefore[it.id] }
                .map { it.id }
            (albumIds + setOfNotNull(rename?.albumId) + updatedAlbumIds).forEach { database.selectLocalAlbumArtwork(it) }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Could not select album artwork", e)
            false
        }
    }

    /** Adds the albums the song was in before and after the save to [changedAlbumIds]. */
    private suspend fun save(
        edit: LocalTagEdit,
        keepAlbumId: String?,
        editedSongs: EditedSongs,
        changedAlbumIds: MutableSet<String>,
    ): Boolean {
        var opened = false
        val written = try {
            withContext(Dispatchers.IO) {
                val pictures = edit.pictures?.invoke()
                // A failed save can still change the pictures in the file.
                database.localSongEntity(edit.songId)?.albumId?.let { changedAlbumIds += it }
                openForWrite(edit.file)?.use {
                    opened = true
                    LocalTagFile.write(it, edit.properties, pictures)
                } == true
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not write tags of ${edit.file}", e)
            false
        } finally {
            if (opened && edit.pictures != null) LocalArtworkRevisions.increase(edit.file.path)
            // Even a failed write can invalidate the player's cached file offsets.
            if (opened && onFileWritten != null) {
                withContext(Dispatchers.Main) { onFileWritten(edit.songId) }
            }
        }
        if (!written) return false

        val saved = try {
            withContext(Dispatchers.IO) {
                val scanned = TagLibScanner().getAllMetadataFromFile(edit.file)
                database.awaitTransaction {
                    relinkEditedLocalSong(edit.songId, scanned, keepAlbumId, editedSongs).also {
                        localSongEntity(edit.songId)?.albumId?.let { changedAlbumIds += it }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not update the database for ${edit.file}", e)
            false
        }
        if (saved) updateQueues(edit.songId)
        return saved
    }

    private companion object {
        const val TAG = "LocalTagSaver"
    }
}
