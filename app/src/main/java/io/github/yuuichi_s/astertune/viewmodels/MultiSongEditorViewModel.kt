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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.entities.Song
import io.github.yuuichi_s.astertune.playback.MusicService
import io.github.yuuichi_s.astertune.tagedit.ArtworkEdit
import io.github.yuuichi_s.astertune.tagedit.LocalAlbumRename
import io.github.yuuichi_s.astertune.tagedit.LocalTagEdit
import io.github.yuuichi_s.astertune.tagedit.LocalTagFile
import io.github.yuuichi_s.astertune.tagedit.LocalTagSaveResult
import io.github.yuuichi_s.astertune.tagedit.MultiSongTagEditor
import io.github.yuuichi_s.astertune.tagedit.MultiSongTagErrors
import io.github.yuuichi_s.astertune.tagedit.MultiSongTagFields
import io.github.yuuichi_s.astertune.tagedit.SongFileTags
import io.github.yuuichi_s.astertune.tagedit.SongTagEditor
import io.github.yuuichi_s.astertune.tagedit.TagValues
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

abstract class MultiSongEditorViewModel(
    private val context: Context,
    protected val database: MusicDatabase,
) : ViewModel() {
    enum class Status { LOADING, UNREADABLE, EDITING, CONFIRMING, SAVING, SAVED }
    enum class Message { IMAGE_UNUSABLE, SCANNER_BUSY }

    data class Progress(val tried: Int, val total: Int)
    data class Failure(val saved: Int, val total: Int, val titles: List<String>)

    protected var songs by mutableStateOf(emptyList<SongFileTags>())
        private set

    var initial by mutableStateOf(MultiSongTagFields())
        private set
    var fields by mutableStateOf(MultiSongTagFields())

    /** Genre input not yet added to [fields]. */
    var genreInput by mutableStateOf("")

    var status by mutableStateOf(Status.LOADING)
        private set
    var isLoadingImage by mutableStateOf(false)
        private set
    var message by mutableStateOf<Message?>(null)
    var progress by mutableStateOf(Progress(0, 0))
        private set
    var failure by mutableStateOf<Failure?>(null)
        private set
    open val hasSaveFailure get() = failure != null
    var unreadableTitles by mutableStateOf(emptyList<String>())
        private set

    var remaining by mutableStateOf(emptyList<SongFileTags>())
        private set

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
        val added = TagValues.splitGenres(genreInput)
        val genres = if (added.isEmpty()) fields.genres else (fields.genres.orEmpty() + added).distinct()
        MultiSongTagFields(
            artist = trimIfChanged(fields.artist, initial.artist),
            album = trimIfChanged(fields.album, initial.album),
            albumArtist = trimIfChanged(fields.albumArtist, initial.albumArtist),
            composer = trimIfChanged(fields.composer, initial.composer),
            genres = genres,
            date = trimIfChanged(fields.date, initial.date),
            discNumber = trimIfChanged(fields.discNumber, initial.discNumber),
        )
    }
    val errors by derivedStateOf { findErrors() }
    open val hasChanges get() = edited != initial || artworkEdit != ArtworkEdit.Keep

    protected open fun findErrors(): MultiSongTagErrors = MultiSongTagEditor.errors(initial, edited)

    protected open fun editedProperties(song: SongFileTags): Map<String, List<String>> =
        MultiSongTagEditor.properties(song, initial, edited)

    /**
     * Returns the requested album rename, or null if none was requested.
     *
     * Reuse the same [LocalAlbumRename] instance on retry to preserve the original merge target.
     */
    protected open fun albumRename(): LocalAlbumRename? = null

    /** Called after [remaining] is updated and before the result is shown. */
    protected open suspend fun onSaveFinished(result: LocalTagSaveResult.Finished) = Unit

    /** [readSongs] must return null if the songs cannot be edited. */
    protected fun load(readSongs: suspend () -> List<Song>?) {
        viewModelScope.launch {
            val source = readSongs()
            if (source == null) {
                status = Status.UNREADABLE
                return@launch
            }
            val unreadable = ArrayList<String>()
            val loaded = ArrayList<SongFileTags>()
            var firstArtwork: ByteArray? = null
            var different = false
            withContext(Dispatchers.IO) {
                // Compare each image with the first to avoid keeping all artwork in memory.
                source.forEachIndexed { index, song ->
                    ensureActive()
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
                    loaded += SongFileTags(song, file, properties)
                }
            }
            if (unreadable.isNotEmpty()) {
                unreadableTitles = unreadable
                status = Status.UNREADABLE
                return@launch
            }
            songs = loaded
            remaining = loaded
            commonArtwork = firstArtwork.takeIf { !different }
            hasDifferentArtwork = different
            initial = MultiSongTagEditor.fields(loaded)
            fields = initial
            status = Status.EDITING
        }
    }

    fun addGenreInput() {
        fields = fields.copy(genres = edited.genres)
        genreInput = ""
    }

    fun undoGenres() {
        fields = fields.copy(genres = initial.genres)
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
                properties = editedProperties(it),
                pictures = artworkEdit.picturesFor(it.file),
            )
        }
        val rename = albumRename()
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

                is LocalTagSaveResult.Finished -> {
                    val failedIds = result.failedSongIds.toSet()
                    remaining = targets.filter { it.song.id in failedIds }
                    onSaveFinished(result)
                    failure = if (remaining.isEmpty()) {
                        null
                    } else {
                        Failure(targets.size - remaining.size, targets.size, remaining.map { it.song.title })
                    }
                    status = if (hasSaveFailure) Status.CONFIRMING else Status.SAVED
                }
            }
        }
    }

    private fun trimIfChanged(value: String?, initial: String?) = if (value == initial) value else value?.trim()
}
