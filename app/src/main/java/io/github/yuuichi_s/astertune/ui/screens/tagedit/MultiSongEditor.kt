/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.ui.screens.tagedit

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.yuuichi_s.astertune.LocalPlayerConnection
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.tagedit.ArtworkEdit
import io.github.yuuichi_s.astertune.tagedit.SongTagError
import io.github.yuuichi_s.astertune.ui.dialog.DefaultDialog
import io.github.yuuichi_s.astertune.utils.scanners.LocalMediaScanner
import io.github.yuuichi_s.astertune.viewmodels.MultiSongEditorViewModel
import io.github.yuuichi_s.astertune.viewmodels.MultiSongEditorViewModel.Message
import io.github.yuuichi_s.astertune.viewmodels.MultiSongEditorViewModel.Status

/**
 * Edits tags and artwork for multiple songs and lets the user review changes before saving.
 *
 * @param onCancel Called when the user cancels or discards changes.
 * @param onClose Called after a successful save, when there are no changes to save,
 *     or when the user closes the editor after a failed save.
 * @param failureNote Additional text shown when some songs fail to save.
 * @param changes Displays the tag changes using [ValueChange].
 * @param confirmation Defines the review screen and controls whether and where to show the changes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MultiSongEditor(
    viewModel: MultiSongEditorViewModel,
    title: Int,
    onCancel: () -> Unit,
    onClose: () -> Unit,
    fields: @Composable () -> Unit,
    changes: @Composable () -> Unit,
    failureNote: String? = null,
    confirmation: LazyListScope.(changes: LazyListScope.() -> Unit) -> Unit = { it() },
) {
    val service = LocalPlayerConnection.current?.service
    val scannerState by LocalMediaScanner.scannerState.collectAsState()
    val isScanning = scannerState > 0
    val status = viewModel.status
    val confirming = status == Status.CONFIRMING || status == Status.SAVING
    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }

    DialogSystemBarIcons()

    LaunchedEffect(status) {
        if (status == Status.SAVED) onClose()
    }

    val goBack: () -> Unit = {
        when {
            status == Status.SAVING || status == Status.SAVED -> Unit
            viewModel.hasSaveFailure -> onClose()
            status == Status.CONFIRMING -> viewModel.returnToEditing()
            viewModel.hasChanges -> showDiscardDialog = true
            else -> onCancel()
        }
    }
    BackHandler(onBack = goBack)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (confirming) R.string.tag_edit_confirm_title else title)) },
                navigationIcon = {
                    IconButton(onClick = goBack, enabled = status != Status.SAVING) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null)
                    }
                },
                actions = {
                    if (!confirming) {
                        Button(
                            onClick = viewModel::review,
                            enabled = status == Status.EDITING && !viewModel.isLoadingImage && !isScanning &&
                                    viewModel.errors.isEmpty,
                            modifier = Modifier.padding(end = 12.dp)
                        ) {
                            Text(stringResource(R.string.save))
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            if (isScanning) {
                Text(
                    text = stringResource(R.string.tag_edit_scanner_busy),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            when (status) {
                Status.LOADING -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }

                Status.UNREADABLE -> LazyColumn(Modifier.fillMaxSize()) {
                    item { Text(stringResource(R.string.tag_edit_unreadable)) }
                    items(viewModel.unreadableTitles) { Text(it) }
                }

                Status.CONFIRMING, Status.SAVING -> Confirmation(
                    viewModel = viewModel,
                    canSave = service != null && !isScanning,
                    onBack = goBack,
                    onSave = { service?.let(viewModel::save) },
                    failureNote = failureNote,
                    changes = changes,
                    content = confirmation
                )

                Status.EDITING, Status.SAVED -> TagEditorLayout(
                    artwork = {
                        Artwork(
                            artwork = viewModel.artwork,
                            note = stringResource(R.string.tag_edit_multiple_values).takeIf { viewModel.showsDifferentArtwork }
                        )
                    },
                    artworkButtons = {
                        ArtworkButtons(
                            enabled = status == Status.EDITING && !viewModel.isLoadingImage,
                            canRemove = viewModel.canRemoveArtwork,
                            canUndo = viewModel.canUndoArtwork,
                            initialUri = viewModel::pickerInitialUri,
                            onChange = viewModel::changeArtwork,
                            onRemove = viewModel::removeArtwork,
                            onUndo = viewModel::undoArtwork
                        )
                    },
                    fields = fields
                )
            }
        }
    }

    if (showDiscardDialog) {
        DiscardChangesDialog(
            onDismiss = { showDiscardDialog = false },
            onDiscard = {
                showDiscardDialog = false
                onCancel()
            }
        )
    }

    viewModel.message?.let { message ->
        val dismiss = { viewModel.message = null }
        DefaultDialog(
            onDismiss = dismiss,
            buttons = {
                TextButton(onClick = dismiss) { Text(stringResource(android.R.string.ok)) }
            }
        ) {
            Text(
                text = stringResource(
                    when (message) {
                        Message.IMAGE_UNUSABLE -> R.string.tag_edit_image_unusable
                        Message.SCANNER_BUSY -> R.string.tag_edit_scanner_busy
                    }
                ),
                modifier = Modifier.padding(16.dp)
            )
        }
    }
}

/** Shows "Multiple values" for mixed values and offers Undo once the user edits the field. */
@Composable
internal fun MultiSongTagField(
    label: Int,
    value: String?,
    initial: String?,
    enabled: Boolean,
    error: SongTagError? = null,
    note: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    onValueChange: (String?) -> Unit,
) {
    TagField(
        label, value.orEmpty(), enabled, error,
        keyboardType = keyboardType,
        note = note,
        placeholder = stringResource(R.string.tag_edit_multiple_values).takeIf { value == null },
        onUndo = { onValueChange(null) }.takeIf { initial == null && value != null },
        onValueChange = onValueChange
    )
}

@Composable
internal fun MultiSongGenreField(viewModel: MultiSongEditorViewModel, enabled: Boolean) {
    val fields = viewModel.fields
    GenreField(
        genres = fields.genres.orEmpty(),
        input = viewModel.genreInput,
        enabled = enabled,
        onGenresChange = { viewModel.fields = fields.copy(genres = it) },
        onInputChange = { viewModel.genreInput = it },
        onAddInput = viewModel::addGenreInput,
        placeholder = stringResource(R.string.tag_edit_multiple_values).takeIf { fields.genres == null },
        onUndo = viewModel::undoGenres.takeIf {
            viewModel.initial.genres == null && (fields.genres != null || viewModel.genreInput.isNotEmpty())
        }
    )
}

@Composable
private fun ColumnScope.Confirmation(
    viewModel: MultiSongEditorViewModel,
    canSave: Boolean,
    onBack: () -> Unit,
    onSave: () -> Unit,
    failureNote: String?,
    changes: @Composable () -> Unit,
    content: LazyListScope.(changes: LazyListScope.() -> Unit) -> Unit,
) {
    val saving = viewModel.status == Status.SAVING
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
    ) {
        viewModel.failure?.let { failure ->
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.tag_edit_partly_saved, failure.saved, failure.total),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(stringResource(R.string.tag_edit_failed_songs))
                    failure.titles.forEach { Text("• $it") }
                    Text(
                        text = stringResource(R.string.tag_edit_save_failed_description),
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (failureNote != null) Text(failureNote)
                }
            }
        }
        content {
            item {
                val count = viewModel.remaining.size
                Text(pluralStringResource(R.plurals.tag_edit_confirm_count, count, count))
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ArtworkChange(viewModel.artworkEdit)
                    changes()
                }
            }
        }
    }
    if (saving) {
        val (tried, total) = viewModel.progress
        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (total > 0) Text(stringResource(R.string.tag_edit_progress, tried, total))
            LinearProgressIndicator(
                progress = { if (total == 0) 0f else tried.toFloat() / total },
                modifier = Modifier.fillMaxWidth()
            )
        }
    } else {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
        ) {
            val failed = viewModel.hasSaveFailure
            OutlinedButton(onClick = onBack) {
                Text(stringResource(if (failed) R.string.action_close else R.string.action_back))
            }
            Button(onClick = onSave, enabled = canSave) {
                Text(stringResource(if (failed) R.string.retry else R.string.save))
            }
        }
    }
}

@Composable
private fun ArtworkChange(edit: ArtworkEdit) {
    when (edit) {
        ArtworkEdit.Keep -> Unit
        ArtworkEdit.Remove -> ChangeText(R.string.tag_image, stringResource(R.string.tag_edit_removed))
        is ArtworkEdit.Replace -> ChangeText(R.string.tag_image, stringResource(R.string.tag_edit_new_image))
    }
}

@Composable
internal fun ValueChange(label: Int, old: String?, new: String?) {
    if (old == new) return
    val oldText = when {
        old == null -> stringResource(R.string.tag_edit_multiple_values)
        old.isBlank() -> stringResource(R.string.tag_edit_no_value)
        else -> old
    }
    ChangeText(label, "$oldText → ${new?.ifBlank { null } ?: stringResource(R.string.tag_edit_removed)}")
}

@Composable
private fun ChangeText(label: Int, change: String) {
    Column {
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(change)
    }
}
