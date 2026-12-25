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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavController
import io.github.yuuichi_s.astertune.LocalPlayerConnection
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.ui.dialog.DefaultDialog
import io.github.yuuichi_s.astertune.utils.scanners.LocalMediaScanner
import io.github.yuuichi_s.astertune.viewmodels.SongEditorViewModel
import io.github.yuuichi_s.astertune.viewmodels.SongEditorViewModel.Message
import io.github.yuuichi_s.astertune.viewmodels.SongEditorViewModel.Status

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongEditorScreen(
    navController: NavController,
    viewModel: SongEditorViewModel = hiltViewModel(),
) {
    val service = LocalPlayerConnection.current?.service
    val scannerState by LocalMediaScanner.scannerState.collectAsState()
    val isScanning = scannerState > 0
    val status = viewModel.status
    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }

    DialogSystemBarIcons()

    LaunchedEffect(status) {
        if (status == Status.SAVED) navController.popBackStack()
    }

    val goBack: () -> Unit = {
        when {
            status == Status.SAVING || status == Status.SAVED -> Unit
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
                title = { Text(stringResource(R.string.edit_song)) },
                navigationIcon = {
                    IconButton(onClick = goBack, enabled = status != Status.SAVING) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null)
                    }
                },
                actions = {
                    if (status == Status.SAVING) {
                        CircularProgressIndicator(Modifier.padding(end = 24.dp).size(24.dp))
                    } else {
                        Button(
                            onClick = { service?.let(viewModel::save) },
                            enabled = service != null && status == Status.EDITING && !viewModel.isLoadingImage &&
                                    !isScanning && viewModel.errors.isEmpty,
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
            when {
                status == Status.LOADING -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }

                status == Status.UNREADABLE -> Text(stringResource(R.string.tag_edit_unreadable))

                else -> TagEditorLayout(
                    artwork = { Artwork(viewModel.artwork) },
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
                    fields = { TagFields(viewModel) }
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
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (message) {
                    Message.IMAGE_UNUSABLE -> Text(stringResource(R.string.tag_edit_image_unusable))
                    Message.SCANNER_BUSY -> Text(stringResource(R.string.tag_edit_scanner_busy))
                    Message.SAVE_FAILED -> {
                        Text(
                            text = stringResource(R.string.tag_edit_save_failed),
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(stringResource(R.string.tag_edit_save_failed_description))
                    }
                }
            }
        }
    }
}

@Composable
private fun TagFields(viewModel: SongEditorViewModel) {
    val fields = viewModel.fields
    val errors = viewModel.errors
    val enabled = viewModel.status == Status.EDITING

    TagField(R.string.song_title, fields.title, enabled, errors.title) { viewModel.fields = fields.copy(title = it) }
    TagField(R.string.sort_by_artist, fields.artist, enabled, errors.artist) { viewModel.fields = fields.copy(artist = it) }
    TagField(R.string.tag_album, fields.album, enabled) { viewModel.fields = fields.copy(album = it) }
    TagField(R.string.tag_album_artist, fields.albumArtist, enabled) { viewModel.fields = fields.copy(albumArtist = it) }
    TagField(R.string.tag_composer, fields.composer, enabled) { viewModel.fields = fields.copy(composer = it) }
    GenreField(
        genres = fields.genres,
        input = viewModel.genreInput,
        enabled = enabled,
        onGenresChange = { viewModel.fields = fields.copy(genres = it) },
        onInputChange = { viewModel.genreInput = it },
        onAddInput = viewModel::addGenreInput
    )
    TagField(R.string.tag_date, fields.date, enabled, errors.date) { viewModel.fields = fields.copy(date = it) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TagField(
            R.string.track_number, fields.trackNumber, enabled, errors.trackNumber,
            Modifier.weight(1f), KeyboardType.Number
        ) { viewModel.fields = fields.copy(trackNumber = it) }
        TagField(
            R.string.disc_number, fields.discNumber, enabled, errors.discNumber,
            Modifier.weight(1f), KeyboardType.Number
        ) { viewModel.fields = fields.copy(discNumber = it) }
    }
    TagField(R.string.tag_comment, fields.comment, enabled, singleLine = false) { viewModel.fields = fields.copy(comment = it) }
    Text(
        text = viewModel.file?.path.orEmpty(),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
