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
import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.models.toMediaMetadata
import io.github.yuuichi_s.astertune.utils.LocalArtworkRevisions
import io.github.yuuichi_s.astertune.utils.scanners.LocalMediaScanner
import io.github.yuuichi_s.astertune.utils.scanners.LocalSongWriteLock
import io.github.yuuichi_s.astertune.utils.scanners.TagLibScanner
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
 * @param pictures Replacement pictures, or null to keep the existing ones.
 */
data class LocalTagEdit(
    val songId: String,
    val file: File,
    val properties: Map<String, List<String>>,
    val pictures: List<Picture>?,
)

sealed interface LocalTagSaveResult {
    /** Nothing was saved because a scan was running. */
    data object ScannerBusy : LocalTagSaveResult

    /**
     * Lists the songs that failed to save.
     *
     * Files may have changed even when the database was not updated.
     */
    data class Finished(val failedSongIds: List<String>) : LocalTagSaveResult
}

/**
 * Saves tag edits to local files and updates the database.
 *
 * [replaceInQueues] and [onFileWritten] run on the main thread.
 *
 * @param openForWrite Opens a file for writing, or returns null on failure.
 * @param replaceInQueues Updates the open queues after a successful save.
 * @param onFileWritten Receives the song ID as soon as writing to an opened file ends, before
 *     the database is updated. Also runs if the write fails.
 */
class LocalTagSaver(
    private val database: MusicDatabase,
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
     * @param onProgress Called after each edit, including failed ones.
     */
    suspend fun save(
        edits: List<LocalTagEdit>,
        onProgress: (tried: Int, total: Int) -> Unit = { _, _ -> },
    ): LocalTagSaveResult {
        if (LocalMediaScanner.scannerState.value > 0) return LocalTagSaveResult.ScannerBusy

        return LocalSongWriteLock.save.withLock {
            if (!LocalSongWriteLock.scanOrSave.tryLock()) return@withLock LocalTagSaveResult.ScannerBusy
            try {
                val failed = ArrayList<String>()
                edits.forEachIndexed { index, edit ->
                    currentCoroutineContext().ensureActive()
                    if (!withContext(NonCancellable) { save(edit) }) failed += edit.songId
                    onProgress(index + 1, edits.size)
                }
                LocalTagSaveResult.Finished(failed)
            } finally {
                LocalSongWriteLock.scanOrSave.unlock()
            }
        }
    }

    private suspend fun save(edit: LocalTagEdit): Boolean {
        var opened = false
        val written = try {
            withContext(Dispatchers.IO) {
                openForWrite(edit.file)?.use {
                    opened = true
                    LocalTagFile.write(it, edit.properties, edit.pictures)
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
                database.awaitTransaction { relinkEditedLocalSong(edit.songId, scanned) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not update the database for ${edit.file}", e)
            false
        }
        if (saved) {
            val song = database.song(edit.songId).first()?.toMediaMetadata()
            if (song != null && replaceInQueues != null) {
                withContext(Dispatchers.Main) { replaceInQueues(song) }
            }
        }
        return saved
    }

    private companion object {
        const val TAG = "LocalTagSaver"
    }
}
