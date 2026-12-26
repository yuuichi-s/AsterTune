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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavController
import io.github.yuuichi_s.astertune.LocalPlayerConnection
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.tagedit.ArtworkEdit
import io.github.yuuichi_s.astertune.ui.dialog.DefaultDialog
import io.github.yuuichi_s.astertune.utils.scanners.LocalMediaScanner
import io.github.yuuichi_s.astertune.viewmodels.AlbumEditorViewModel
import io.github.yuuichi_s.astertune.viewmodels.AlbumEditorViewModel.Message
import io.github.yuuichi_s.astertune.viewmodels.AlbumEditorViewModel.Status

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumEditorScreen(
    navController: NavController,
    viewModel: AlbumEditorViewModel = hiltViewModel(),
) {
    val service = LocalPlayerConnection.current?.service
    val scannerState by LocalMediaScanner.scannerState.collectAsState()
    val isScanning = scannerState > 0
    val status = viewModel.status
    val confirming = status == Status.CONFIRMING || status == Status.SAVING
    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }

    DialogSystemBarIcons()

    LaunchedEffect(status) {
        if (status == Status.SAVED) navController.closeAlbumEditor(viewModel.albumId, viewModel.savedAlbumId)
    }

    val goBack: () -> Unit = {
        when {
            status == Status.SAVING || status == Status.SAVED -> Unit
            viewModel.hasSaveFailure ->
                navController.closeAlbumEditor(viewModel.albumId, viewModel.savedAlbumId)
            status == Status.CONFIRMING -> viewModel.returnToEditing()
            viewModel.hasChanges -> showDiscardDialog = true
            else -> navController.popBackStack()
        }
    }
    BackHandler(onBack = goBack)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (confirming) R.string.tag_edit_confirm_title else R.string.edit_album)) },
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
                    onSave = { service?.let(viewModel::save) }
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
                    fields = { AlbumFields(viewModel) }
                )
            }
        }
    }

    if (showDiscardDialog) {
        DiscardChangesDialog(
            onDismiss = { showDiscardDialog = false },
            onDiscard = {
                showDiscardDialog = false
                navController.popBackStack()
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

/**
 * Closes the editor and returns to the saved album when possible.
 *
 * If [savedAlbumId] differs from [albumId] or is null, also closes the original album
 * screen if it is directly below the editor. Opens the new album only if its ID is known.
 */
private fun NavController.closeAlbumEditor(albumId: String, savedAlbumId: String?) {
    popBackStack()
    if (savedAlbumId == albumId) return
    val current = currentBackStackEntry
    if (current?.destination?.route == "album/{albumId}" && current.arguments?.getString("albumId") == albumId) {
        popBackStack()
    }
    if (savedAlbumId != null) navigate("album/$savedAlbumId")
}

@Composable
private fun AlbumFields(viewModel: AlbumEditorViewModel) {
    val initial = viewModel.initial
    val fields = viewModel.fields
    val errors = viewModel.errors
    val enabled = viewModel.status == Status.EDITING
    val multipleValues = stringResource(R.string.tag_edit_multiple_values)

    TagField(
        R.string.tag_album_name, fields.title.orEmpty(), enabled, errors.title,
        placeholder = multipleValues.takeIf { fields.title == null },
        onUndo = { viewModel.fields = fields.copy(title = null) }.takeIf { initial.title == null && fields.title != null }
    ) { viewModel.fields = fields.copy(title = it) }
    TagField(
        R.string.sort_by_artist, fields.artist.orEmpty(), enabled && initial.artist != null, errors.artist,
        note = stringResource(R.string.tag_edit_artist_differs_note).takeIf { initial.artist == null },
        placeholder = multipleValues.takeIf { initial.artist == null }
    ) { viewModel.fields = fields.copy(artist = it) }
    TagField(
        R.string.tag_album_artist, fields.albumArtist.orEmpty(), enabled,
        note = stringResource(R.string.tag_album_artist_note),
        placeholder = multipleValues.takeIf { fields.albumArtist == null },
        onUndo = { viewModel.fields = fields.copy(albumArtist = null) }
            .takeIf { initial.albumArtist == null && fields.albumArtist != null }
    ) { viewModel.fields = fields.copy(albumArtist = it) }
    TagField(
        R.string.tag_date, fields.date.orEmpty(), enabled, errors.date,
        note = stringResource(R.string.tag_date_note),
        placeholder = multipleValues.takeIf { fields.date == null },
        onUndo = { viewModel.fields = fields.copy(date = null) }.takeIf { initial.date == null && fields.date != null }
    ) { viewModel.fields = fields.copy(date = it) }
    GenreField(
        genres = fields.genres.orEmpty(),
        input = viewModel.genreInput,
        enabled = enabled,
        onGenresChange = { viewModel.fields = fields.copy(genres = it) },
        onInputChange = { viewModel.genreInput = it },
        onAddInput = viewModel::addGenreInput,
        placeholder = multipleValues.takeIf { fields.genres == null },
        onUndo = {
            viewModel.fields = fields.copy(genres = null)
            viewModel.genreInput = ""
        }.takeIf { initial.genres == null && (fields.genres != null || viewModel.genreInput.isNotEmpty()) }
    )
    CheckboxRow(
        title = R.string.tag_edit_renumber,
        description = R.string.tag_edit_renumber_description,
        checked = viewModel.renumber,
        enabled = enabled
    ) { viewModel.renumber = it }
    CheckboxRow(
        title = R.string.tag_edit_renumber_per_disc,
        description = R.string.tag_edit_renumber_per_disc_description,
        checked = viewModel.renumberPerDisc,
        enabled = enabled && viewModel.renumber
    ) { viewModel.renumberPerDisc = it }
}

@Composable
private fun CheckboxRow(
    title: Int,
    description: Int,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val alpha = if (enabled) 1f else 0.38f
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(checked, enabled, Role.Checkbox, onValueChange = onCheckedChange)
            .padding(vertical = 8.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Column {
            Text(
                text = stringResource(title),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha)
            )
            Text(
                text = stringResource(description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)
            )
        }
    }
}

@Composable
private fun ColumnScope.Confirmation(viewModel: AlbumEditorViewModel, canSave: Boolean, onBack: () -> Unit, onSave: () -> Unit) {
    val saving = viewModel.status == Status.SAVING
    val trackChanges = viewModel.trackChanges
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
                    if (viewModel.isSplit) Text(stringResource(R.string.tag_edit_album_split_description))
                }
            }
        }
        if (viewModel.renameFailed) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.tag_edit_rename_failed),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(stringResource(R.string.tag_edit_rename_failed_description))
                }
            }
        } else {
            item {
                val count = viewModel.remaining.size
                Text(pluralStringResource(R.plurals.tag_edit_confirm_count, count, count))
            }
            item { CommonChanges(viewModel) }
        }
        if (trackChanges.isNotEmpty()) {
            item {
                HorizontalDivider(Modifier.padding(bottom = 12.dp))
                Text(stringResource(R.string.tag_edit_track_numbers), style = MaterialTheme.typography.titleMedium)
            }
            items(trackChanges, key = { it.songId }) { change ->
                val disc = change.position.disc
                val oldTotal = change.replacedTotal?.let { "/$it" }.orEmpty()
                val newTotal = if (change.replacedTotal != null) "/${change.position.total}" else ""
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(change.title, Modifier.weight(1f))
                    Text(
                        text = "$disc-${change.oldNumber ?: "—"}$oldTotal → $disc-${change.position.track}$newTotal",
                        color = if (change.isChanged) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (change.isChanged) FontWeight.Bold else null
                    )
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
private fun CommonChanges(viewModel: AlbumEditorViewModel) {
    val initial = viewModel.initial
    val edited = viewModel.edited
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (viewModel.artworkEdit) {
            ArtworkEdit.Keep -> Unit
            ArtworkEdit.Remove -> ChangeText(R.string.tag_image, stringResource(R.string.tag_edit_removed))
            is ArtworkEdit.Replace -> ChangeText(R.string.tag_image, stringResource(R.string.tag_edit_new_image))
        }
        ValueChange(R.string.tag_album_name, initial.title, edited.title)
        ValueChange(R.string.sort_by_artist, initial.artist, edited.artist)
        ValueChange(R.string.tag_album_artist, initial.albumArtist, edited.albumArtist)
        ValueChange(R.string.tag_date, initial.date, edited.date)
        ValueChange(R.string.tag_genre, initial.genres?.joinToString("; "), edited.genres?.joinToString("; "))
    }
}

@Composable
private fun ValueChange(label: Int, old: String?, new: String?) {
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
