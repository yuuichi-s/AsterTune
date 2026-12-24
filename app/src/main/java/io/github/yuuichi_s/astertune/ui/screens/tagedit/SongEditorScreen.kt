/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.ui.screens.tagedit

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import io.github.yuuichi_s.astertune.LocalPlayerConnection
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.constants.ThumbnailCornerRadius
import io.github.yuuichi_s.astertune.tagedit.SongTagError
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
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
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

                landscape -> Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                    ) {
                        Artwork(viewModel)
                        ArtworkButtons(viewModel)
                    }
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 16.dp)
                    ) {
                        TagFields(viewModel)
                    }
                }

                else -> Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Artwork(viewModel)
                        Column { ArtworkButtons(viewModel) }
                    }
                    TagFields(viewModel)
                }
            }
        }
    }

    if (showDiscardDialog) {
        DefaultDialog(
            onDismiss = { showDiscardDialog = false },
            buttons = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        navController.popBackStack()
                    }
                ) {
                    Text(stringResource(R.string.tag_edit_discard))
                }
            }
        ) {
            Text(
                text = stringResource(R.string.tag_edit_discard_confirm),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(16.dp)
            )
        }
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
private fun DialogSystemBarIcons() {
    val view = LocalView.current
    val lightBackground = MaterialTheme.colorScheme.background.luminance() > 0.5f
    // Dialog windows do not inherit the activity's system bar icon colors.
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = lightBackground
            isAppearanceLightNavigationBars = lightBackground
        }
    }
}

@Composable
private fun Artwork(viewModel: SongEditorViewModel) {
    val modifier = Modifier
        .size(120.dp)
        .clip(RoundedCornerShape(ThumbnailCornerRadius))
        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
    val artwork = viewModel.artwork
    if (artwork != null) {
        AsyncImage(
            model = artwork,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = modifier
        )
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.MusicNote, contentDescription = null)
        }
    }
}

@Composable
private fun ArtworkButtons(viewModel: SongEditorViewModel) {
    val enabled = viewModel.status == Status.EDITING && !viewModel.isLoadingImage
    val picker = rememberLauncherForActivityResult(remember { OpenImage() }) { uri ->
        if (uri != null) viewModel.changeArtwork(uri)
    }
    OutlinedButton(onClick = { picker.launch(viewModel.pickerInitialUri()) }, enabled = enabled) {
        Text(stringResource(R.string.tag_edit_change_image))
    }
    if (viewModel.canRemoveArtwork) {
        OutlinedButton(onClick = viewModel::removeArtwork, enabled = enabled) {
            Text(stringResource(R.string.tag_edit_remove_image))
        }
    }
}

/** Opens the image picker and requests the input document's parent folder when available. */
private class OpenImage : ActivityResultContract<Uri?, Uri?>() {
    override fun createIntent(context: Context, input: Uri?): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*")
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && input != null) {
                    putExtra(DocumentsContract.EXTRA_INITIAL_URI, input)
                }
            }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        intent?.data.takeIf { resultCode == Activity.RESULT_OK }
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
    GenreField(viewModel, enabled)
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

@Composable
private fun TagField(
    label: Int,
    value: String,
    enabled: Boolean,
    error: SongTagError? = null,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    onValueChange: (String) -> Unit,
) {
    val errorText = when (error) {
        SongTagError.DATE_FORMAT -> R.string.tag_edit_error_date_format
        SongTagError.DATE_NOT_FOUND -> R.string.tag_edit_error_date_not_found
        SongTagError.NUMBER -> R.string.tag_edit_error_number
        SongTagError.REQUIRED, null -> null
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(label)) },
        enabled = enabled,
        isError = error != null,
        supportingText = errorText?.let { { Text(stringResource(it)) } },
        singleLine = singleLine,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = if (singleLine) ImeAction.Next else ImeAction.Default
        ),
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
private fun GenreField(viewModel: SongEditorViewModel, enabled: Boolean) {
    val fields = viewModel.fields
    Column {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            fields.genres.forEachIndexed { index, genre ->
                InputChip(
                    selected = false,
                    onClick = {
                        viewModel.fields = fields.copy(genres = fields.genres.filterIndexed { i, _ -> i != index })
                    },
                    enabled = enabled,
                    label = { Text(genre) },
                    trailingIcon = {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.tag_edit_remove_genre),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
            }
        }
        OutlinedTextField(
            value = viewModel.genreInput,
            onValueChange = { viewModel.genreInput = it },
            label = { Text(stringResource(R.string.tag_genre)) },
            enabled = enabled,
            singleLine = true,
            trailingIcon = {
                IconButton(onClick = viewModel::addGenreInput, enabled = enabled && viewModel.genreInput.isNotBlank()) {
                    Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.tag_edit_add_genre))
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { viewModel.addGenreInput() }),
            modifier = Modifier.fillMaxWidth()
        )
    }
}
