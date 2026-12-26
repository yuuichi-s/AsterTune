/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.viewmodels

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.playback.MusicService
import io.github.yuuichi_s.astertune.tagedit.AlbumSongTags
import io.github.yuuichi_s.astertune.tagedit.AlbumTagEditor
import io.github.yuuichi_s.astertune.tagedit.AlbumTagFields
import io.github.yuuichi_s.astertune.tagedit.ArtworkEdit
import io.github.yuuichi_s.astertune.tagedit.LocalAlbumRename
import io.github.yuuichi_s.astertune.tagedit.LocalTagEdit
import io.github.yuuichi_s.astertune.tagedit.LocalTagFile
import io.github.yuuichi_s.astertune.tagedit.LocalTagSaveResult
import io.github.yuuichi_s.astertune.tagedit.SongTagEditor
import io.github.yuuichi_s.astertune.tagedit.TrackPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@HiltViewModel
class AlbumEditorViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: MusicDatabase,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    enum class Status { LOADING, UNREADABLE, EDITING, CONFIRMING, SAVING, SAVED }
    enum class Message { IMAGE_UNUSABLE, SCANNER_BUSY }

    data class Progress(val tried: Int, val total: Int)
    data class Failure(val saved: Int, val total: Int, val titles: List<String>)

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
    private var songs by mutableStateOf(emptyList<AlbumSongTags>())

    var initial by mutableStateOf(AlbumTagFields())
        private set
    var fields by mutableStateOf(AlbumTagFields())

    /** Genre input not yet added to [fields]. */
    var genreInput by mutableStateOf("")
    var renumber by mutableStateOf(false)
    var renumberPerDisc by mutableStateOf(true)

    var status by mutableStateOf(Status.LOADING)
        private set
    var isLoadingImage by mutableStateOf(false)
        private set
    var message by mutableStateOf<Message?>(null)
    var progress by mutableStateOf(Progress(0, 0))
        private set
    var failure by mutableStateOf<Failure?>(null)
        private set

    var renameFailed by mutableStateOf(false)
        private set
    val hasSaveFailure get() = failure != null || renameFailed
    private var rename: LocalAlbumRename? = null
    var unreadableTitles by mutableStateOf(emptyList<String>())
        private set

    var remaining by mutableStateOf(emptyList<AlbumSongTags>())
        private set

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

    private var commonArtwork by mutableStateOf<ByteArray?>(null)
    private var hasDifferentArtwork by mutableStateOf(false)
    private var hasPictures = false
    var artworkEdit by mutableStateOf<ArtworkEdit>(ArtworkEdit.Keep)
        private set

    val artwork: ByteArray? by derivedStateOf {
        when (val edit = artworkEdit) {
            ArtworkEdit.Keep -> commonArtwork
            ArtworkEdit.Remove -> null
            is ArtworkEdit.Replace -> edit.image.data
        }
    }
    val showsDifferentArtwork by derivedStateOf { artworkEdit == ArtworkEdit.Keep && hasDifferentArtwork }
    val canUndoArtwork by derivedStateOf { artworkEdit != ArtworkEdit.Keep }
    val canRemoveArtwork by derivedStateOf {
        (artwork != null || showsDifferentArtwork) && songs.all { SongTagEditor.canRemovePictures(it.file) }
    }

    val edited by derivedStateOf {
        val added = SongTagEditor.splitGenres(genreInput)
        val genres = if (added.isEmpty()) fields.genres else (fields.genres.orEmpty() + added).distinct()
        AlbumTagFields(
            title = trimIfChanged(fields.title, initial.title),
            artist = trimIfChanged(fields.artist, initial.artist),
            albumArtist = trimIfChanged(fields.albumArtist, initial.albumArtist),
            date = trimIfChanged(fields.date, initial.date),
            genres = genres,
        )
    }
    val errors by derivedStateOf { AlbumTagEditor.errors(initial, edited) }
    val hasChanges by derivedStateOf { edited != initial || artworkEdit != ArtworkEdit.Keep || renumber }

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
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val album = database.album(albumId).first()?.album
        val albumSongs = database.albumSongs(albumId).first()
        if (album == null || !AlbumTagEditor.isEditable(album, albumSongs)) {
            status = Status.UNREADABLE
            return
        }
        val unreadable = ArrayList<String>()
        val loaded = ArrayList<AlbumSongTags>()
        var firstArtwork: ByteArray? = null
        var different = false
        withContext(Dispatchers.IO) {
            // Compare each image with the first to avoid keeping all artwork in memory.
            albumSongs.forEachIndexed { index, song ->
                val file = File(song.song.localPath!!)
                val properties = LocalTagFile.readProperties(file)
                val pictures = LocalTagFile.readPictures(file)
                if (properties == null || pictures == null) {
                    unreadable += song.title
                    return@forEachIndexed
                }
                val shown = SongTagEditor.shownPicture(file, pictures)?.data
                if (index == 0) firstArtwork = shown else if (!shown.contentEquals(firstArtwork)) different = true
                if (pictures.isNotEmpty()) hasPictures = true
                loaded += AlbumSongTags(song, file, properties)
            }
        }
        if (unreadable.isNotEmpty()) {
            unreadableTitles = unreadable
            status = Status.UNREADABLE
            return
        }
        songs = loaded
        remaining = loaded
        commonArtwork = firstArtwork.takeIf { !different }
        hasDifferentArtwork = different
        initial = AlbumTagEditor.fields(loaded)
        fields = initial
        status = Status.EDITING
    }

    fun addGenreInput() {
        fields = fields.copy(genres = edited.genres)
        genreInput = ""
    }

    fun pickerInitialUri(): Uri? = songs.firstOrNull()?.let { LocalTagFile.documentUri(context, it.file) }

    fun changeArtwork(uri: Uri) {
        isLoadingImage = true
        viewModelScope.launch {
            val image = withContext(Dispatchers.IO) { ArtworkEdit.readImage(context, uri) }
            if (image != null) artworkEdit = ArtworkEdit.Replace(image) else message = Message.IMAGE_UNUSABLE
            isLoadingImage = false
        }
    }

    fun removeArtwork() {
        artworkEdit = if (hasPictures) ArtworkEdit.Remove else ArtworkEdit.Keep
    }

    fun undoArtwork() {
        artworkEdit = ArtworkEdit.Keep
    }

    fun review() {
        if (status != Status.EDITING || isLoadingImage || !errors.isEmpty) return
        status = if (hasChanges) Status.CONFIRMING else Status.SAVED
    }

    /** Does nothing after a failed save, when some files may already have the new values. */
    fun returnToEditing() {
        if (status == Status.CONFIRMING && !hasSaveFailure) status = Status.EDITING
    }

    fun save(service: MusicService) {
        if (status != Status.CONFIRMING) return
        val targets = remaining
        val edits = targets.map {
            LocalTagEdit(
                songId = it.song.id,
                file = it.file,
                properties = AlbumTagEditor.properties(it, initial, edited, positions[it.song.id]),
                pictures = artworkEdit.picturesFor(it.file),
            )
        }
        if (!hasSaveFailure) {
            rename = edited.title?.takeIf { it != initial.title }?.let { LocalAlbumRename(albumId, it) }
        }
        val saver = createLocalTagSaver(context, database, service)
        progress = Progress(0, edits.size)
        status = Status.SAVING
        viewModelScope.launch {
            val result = withContext(NonCancellable) {
                saver.save(edits, rename) { tried, total -> progress = Progress(tried, total) }
            }
            when (result) {
                LocalTagSaveResult.ScannerBusy -> {
                    message = Message.SCANNER_BUSY
                    status = Status.CONFIRMING
                }

                is LocalTagSaveResult.Finished -> if (result.failedSongIds.isEmpty()) {
                    remaining = emptyList()
                    savedAlbumId = readSavedAlbumId()
                    failure = null
                    renameFailed = result.renameFailed
                    status = if (renameFailed) Status.CONFIRMING else Status.SAVED
                } else {
                    val failedIds = result.failedSongIds.toSet()
                    remaining = targets.filter { it.song.id in failedIds }
                    savedAlbumId = (if (rename != null) readSavedAlbumId() else null) ?: albumId
                    failure = Failure(targets.size - remaining.size, targets.size, remaining.map { it.song.title })
                    status = Status.CONFIRMING
                }
            }
        }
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

    private fun trimIfChanged(value: String?, initial: String?) = if (value == initial) value else value?.trim()

    private companion object {
        const val TAG = "AlbumEditorViewModel"
    }
}
