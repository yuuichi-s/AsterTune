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
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kyant.taglib.Picture
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.playback.MusicService
import io.github.yuuichi_s.astertune.tagedit.EmbeddableImage
import io.github.yuuichi_s.astertune.tagedit.LocalTagEdit
import io.github.yuuichi_s.astertune.tagedit.LocalTagFile
import io.github.yuuichi_s.astertune.tagedit.LocalTagSaveResult
import io.github.yuuichi_s.astertune.tagedit.LocalTagSaver
import io.github.yuuichi_s.astertune.tagedit.SongTagEditor
import io.github.yuuichi_s.astertune.tagedit.SongTagFields
import io.github.yuuichi_s.astertune.utils.reportException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@HiltViewModel
class SongEditorViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: MusicDatabase,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    enum class Status { LOADING, UNREADABLE, EDITING, SAVING, SAVED }
    enum class Message { IMAGE_UNUSABLE, SCANNER_BUSY, SAVE_FAILED }

    private sealed interface ArtworkEdit {
        data object Keep : ArtworkEdit
        data object Remove : ArtworkEdit
        class Replace(val image: EmbeddableImage) : ArtworkEdit
    }

    private val songId = savedStateHandle.get<String>("songId")!!
    private var originalProperties = emptyMap<String, List<String>>()
    private var originalPictures = emptyList<Picture>()
    private var initial by mutableStateOf(SongTagFields())
    private var artworkEdit by mutableStateOf<ArtworkEdit>(ArtworkEdit.Keep)

    var file by mutableStateOf<File?>(null)
        private set
    var status by mutableStateOf(Status.LOADING)
        private set
    var isLoadingImage by mutableStateOf(false)
        private set
    var message by mutableStateOf<Message?>(null)
    var fields by mutableStateOf(SongTagFields())

    /** Genre input not yet added to [fields]. */
    var genreInput by mutableStateOf("")

    private val edited by derivedStateOf {
        fields.copy(genres = (fields.genres + SongTagEditor.splitGenres(genreInput)).distinct())
            .takeIf { genreInput.isNotBlank() } ?: fields
    }
    val errors by derivedStateOf { SongTagEditor.errors(initial, edited) }
    val hasChanges by derivedStateOf { edited != initial || artworkEdit != ArtworkEdit.Keep }

    val artwork: ByteArray? by derivedStateOf {
        when (val edit = artworkEdit) {
            ArtworkEdit.Keep -> file?.let { SongTagEditor.shownPicture(it, originalPictures)?.data }
            ArtworkEdit.Remove -> null
            is ArtworkEdit.Replace -> edit.image.data
        }
    }
    val canRemoveArtwork by derivedStateOf {
        artwork != null && file?.let(SongTagEditor::canRemovePictures) == true
    }

    init {
        viewModelScope.launch {
            val path = database.song(songId).first()?.song?.localPath
            val source = path?.let(::File)
            val (properties, pictures) = withContext(Dispatchers.IO) {
                source?.let(LocalTagFile::readProperties) to source?.let(LocalTagFile::readPictures)
            }
            if (source == null || properties == null || pictures == null) {
                status = Status.UNREADABLE
                return@launch
            }
            originalProperties = properties
            originalPictures = pictures
            initial = SongTagEditor.fields(source, properties)
            fields = initial
            file = source
            status = Status.EDITING
        }
    }

    fun addGenreInput() {
        fields = edited
        genreInput = ""
    }

    fun pickerInitialUri(): Uri? = file?.let { LocalTagFile.documentUri(context, it) }

    fun changeArtwork(uri: Uri) {
        isLoadingImage = true
        viewModelScope.launch {
            val image = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let(EmbeddableImage::from)
                } catch (e: Exception) {
                    reportException(e)
                    null
                } catch (_: OutOfMemoryError) {
                    null
                }
            }
            if (image != null) artworkEdit = ArtworkEdit.Replace(image) else message = Message.IMAGE_UNUSABLE
            isLoadingImage = false
        }
    }

    fun removeArtwork() {
        artworkEdit = if (originalPictures.isEmpty()) ArtworkEdit.Keep else ArtworkEdit.Remove
    }

    fun save(service: MusicService) {
        val file = file ?: return
        if (status != Status.EDITING || isLoadingImage || !errors.isEmpty) return
        if (!hasChanges) {
            status = Status.SAVED
            return
        }
        val edit = LocalTagEdit(
            songId = songId,
            file = file,
            properties = SongTagEditor.properties(originalProperties, initial, edited),
            pictures = when (val edit = artworkEdit) {
                ArtworkEdit.Keep -> null
                ArtworkEdit.Remove -> emptyList()
                is ArtworkEdit.Replace -> SongTagEditor.picturesWithCover(file, originalPictures, edit.image)
            },
        )
        val saver = LocalTagSaver(
            database = database,
            openForWrite = { LocalTagFile.openForWrite(context, it) },
            replaceInQueues = { service.replaceEditedSong(it) },
            onFileWritten = service::reloadEditedSongFile,
        )
        status = Status.SAVING
        viewModelScope.launch {
            // Prevent cancellation when the ViewModel is cleared.
            val result = withContext(NonCancellable) { saver.save(listOf(edit)) }
            when (result) {
                LocalTagSaveResult.ScannerBusy -> {
                    message = Message.SCANNER_BUSY
                    status = Status.EDITING
                }

                is LocalTagSaveResult.Finished -> if (result.failedSongIds.isEmpty()) {
                    status = Status.SAVED
                } else {
                    message = Message.SAVE_FAILED
                    status = Status.EDITING
                }
            }
        }
    }
}
