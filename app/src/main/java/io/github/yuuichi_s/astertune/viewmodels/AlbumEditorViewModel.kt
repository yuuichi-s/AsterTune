/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.viewmodels

import android.content.Context
import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.tagedit.AlbumTagEditor
import io.github.yuuichi_s.astertune.tagedit.LocalAlbumRename
import io.github.yuuichi_s.astertune.tagedit.LocalTagSaveResult
import io.github.yuuichi_s.astertune.tagedit.SongFileTags
import io.github.yuuichi_s.astertune.tagedit.TrackPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import javax.inject.Inject

@HiltViewModel
class AlbumEditorViewModel @Inject constructor(
    @ApplicationContext context: Context,
    database: MusicDatabase,
    savedStateHandle: SavedStateHandle,
) : MultiSongEditorViewModel(context, database) {
    /**
     * The original and proposed track numbers shown for a song, even if they are the same.
     *
     * @property oldNumber The original track number, or null if unavailable.
     * @property replacedTotal The previous track total, or null if absent or unchanged.
     */
    data class TrackChange(
        val songId: String,
        val title: String,
        val oldNumber: String?,
        val replacedTotal: String?,
        val position: TrackPosition,
    ) {
        val isChanged get() = oldNumber != position.track.toString() || replacedTotal != null
    }

    val albumId = savedStateHandle.get<String>("albumId")!!

    var renumber by mutableStateOf(false)
    var renumberPerDisc by mutableStateOf(true)

    var renameFailed by mutableStateOf(false)
        private set
    override val hasSaveFailure get() = super.hasSaveFailure || renameFailed
    private var rename: LocalAlbumRename? = null

    /**
     * The album ID used when closing the editor.
     *
     * Defaults to [albumId]. If the saved album cannot be identified, falls back to [albumId]
     * after a partial failure or null after all song edits succeed.
     */
    var savedAlbumId by mutableStateOf<String?>(albumId)
        private set

    /** Some songs failed to save, and the saved ones moved to the album with the new name. */
    val isSplit by derivedStateOf { failure != null && savedAlbumId != albumId }

    override val hasChanges get() = super.hasChanges || renumber

    private val positions by derivedStateOf {
        if (renumber) AlbumTagEditor.trackPositions(songs.map { it.song }, renumberPerDisc) else emptyMap()
    }

    /**
     * Proposed track numbers for unsaved songs in album order.
     *
     * Includes unchanged numbers. Retries preserve the numbering of the full album.
     */
    val trackChanges by derivedStateOf {
        remaining.mapNotNull { song ->
            positions[song.song.id]?.let {
                TrackChange(
                    songId = song.song.id,
                    title = song.song.title,
                    oldNumber = song.fields.trackNumber.ifEmpty { null },
                    replacedTotal = AlbumTagEditor.replacedTotal(song.properties, it),
                    position = it,
                )
            }
        }
    }

    init {
        load {
            val album = database.album(albumId).first()?.album
            val songs = database.albumSongs(albumId).first()
            songs.takeIf { album != null && AlbumTagEditor.isEditable(album, it) }
        }
    }

    override fun findErrors() = AlbumTagEditor.errors(initial, edited)

    override fun editedProperties(song: SongFileTags) =
        AlbumTagEditor.properties(song, initial, edited, positions[song.song.id])

    override fun albumRename(): LocalAlbumRename? {
        if (!hasSaveFailure) {
            rename = edited.album?.takeIf { it != initial.album }?.let { LocalAlbumRename(albumId, it) }
        }
        return rename
    }

    override suspend fun onSaveFinished(result: LocalTagSaveResult.Finished) {
        savedAlbumId = when {
            remaining.isEmpty() -> readSavedAlbumId()
            rename != null -> readSavedAlbumId() ?: albumId
            else -> albumId
        }
        renameFailed = result.renameFailed
    }

    private suspend fun readSavedAlbumId(): String? {
        val saved = songs.firstOrNull { it !in remaining } ?: return null
        return try {
            database.song(saved.song.id).first()?.song?.albumId
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the album of ${saved.song.id}", e)
            null
        }
    }

    private companion object {
        const val TAG = "AlbumEditorViewModel"
    }
}
