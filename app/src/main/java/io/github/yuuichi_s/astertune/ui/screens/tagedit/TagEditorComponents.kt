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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import coil3.compose.AsyncImage
import io.github.yuuichi_s.astertune.R
import io.github.yuuichi_s.astertune.constants.ThumbnailCornerRadius
import io.github.yuuichi_s.astertune.tagedit.SongTagError
import io.github.yuuichi_s.astertune.ui.dialog.DefaultDialog

@Composable
internal fun DialogSystemBarIcons() {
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

/** Places the artwork above the fields in portrait and beside them in landscape. */
@Composable
internal fun TagEditorLayout(
    artwork: @Composable () -> Unit,
    artworkButtons: @Composable () -> Unit,
    fields: @Composable () -> Unit,
) {
    if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
            ) {
                artwork()
                artworkButtons()
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 16.dp)
            ) {
                fields()
            }
        }
    } else {
        Column(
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
                artwork()
                Column { artworkButtons() }
            }
            fields()
        }
    }
}

@Composable
internal fun DiscardChangesDialog(onDismiss: () -> Unit, onDiscard: () -> Unit) {
    DefaultDialog(
        onDismiss = onDismiss,
        buttons = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
            TextButton(onClick = onDiscard) { Text(stringResource(R.string.tag_edit_discard)) }
        }
    ) {
        Text(
            text = stringResource(R.string.tag_edit_discard_confirm),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(16.dp)
        )
    }
}

/** Shows [note] when no artwork is available. */
@Composable
internal fun Artwork(artwork: ByteArray?, note: String? = null) {
    val modifier = Modifier
        .size(120.dp)
        .clip(RoundedCornerShape(ThumbnailCornerRadius))
        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
    if (artwork != null) {
        AsyncImage(
            model = artwork,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = modifier
        )
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            if (note != null) {
                Text(note, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            } else {
                Icon(Icons.Rounded.MusicNote, contentDescription = null)
            }
        }
    }
}

@Composable
internal fun ArtworkButtons(
    enabled: Boolean,
    canRemove: Boolean,
    canUndo: Boolean,
    initialUri: () -> Uri?,
    onChange: (Uri) -> Unit,
    onRemove: () -> Unit,
    onUndo: () -> Unit,
) {
    val picker = rememberLauncherForActivityResult(remember { OpenImage() }) { uri ->
        if (uri != null) onChange(uri)
    }
    OutlinedButton(onClick = { picker.launch(initialUri()) }, enabled = enabled) {
        Text(stringResource(R.string.tag_edit_change_image))
    }
    if (canRemove) {
        OutlinedButton(onClick = onRemove, enabled = enabled) {
            Text(stringResource(R.string.tag_edit_remove_image))
        }
    }
    if (canUndo) {
        OutlinedButton(onClick = onUndo, enabled = enabled) {
            Text(stringResource(R.string.undo))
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

/** Shows an undo button when [onUndo] is provided. */
@Composable
internal fun TagField(
    label: Int,
    value: String,
    enabled: Boolean,
    error: SongTagError? = null,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    note: String? = null,
    placeholder: String? = null,
    onUndo: (() -> Unit)? = null,
    onValueChange: (String) -> Unit,
) {
    val errorText = when (error) {
        SongTagError.DATE_FORMAT -> R.string.tag_edit_error_date_format
        SongTagError.DATE_NOT_FOUND -> R.string.tag_edit_error_date_not_found
        SongTagError.NUMBER -> R.string.tag_edit_error_number
        SongTagError.REQUIRED, null -> null
    }?.let { stringResource(it) } ?: note
    // Keep the note readable when the field is disabled.
    val supportingColor = if (error == null) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(label)) },
        enabled = enabled,
        isError = error != null,
        supportingText = errorText?.let { { Text(it, color = supportingColor) } },
        singleLine = singleLine,
        visualTransformation = placeholderTransformation(placeholder),
        trailingIcon = onUndo?.let { { UndoButton(enabled, it) } },
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = if (singleLine) ImeAction.Next else ImeAction.Default
        ),
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
private fun UndoButton(enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) { Text(stringResource(R.string.undo)) }
}

/** Shows [text] in an empty field even when the field is not focused. */
@Composable
private fun placeholderTransformation(text: String?): VisualTransformation {
    if (text == null) return VisualTransformation.None
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    return remember(text, color) {
        VisualTransformation { value ->
            if (value.isEmpty()) {
                TransformedText(AnnotatedString(text, SpanStyle(color = color)), object : OffsetMapping {
                    override fun originalToTransformed(offset: Int) = 0
                    override fun transformedToOriginal(offset: Int) = 0
                })
            } else {
                TransformedText(value, OffsetMapping.Identity)
            }
        }
    }
}

/** Shows an undo button when [onUndo] is provided. */
@Composable
internal fun GenreField(
    genres: List<String>,
    input: String,
    enabled: Boolean,
    onGenresChange: (List<String>) -> Unit,
    onInputChange: (String) -> Unit,
    onAddInput: () -> Unit,
    placeholder: String? = null,
    onUndo: (() -> Unit)? = null,
) {
    Column {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            genres.forEachIndexed { index, genre ->
                InputChip(
                    selected = false,
                    onClick = {
                        onGenresChange(genres.filterIndexed { i, _ -> i != index })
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
            value = input,
            onValueChange = onInputChange,
            label = { Text(stringResource(R.string.tag_genre)) },
            enabled = enabled,
            singleLine = true,
            visualTransformation = placeholderTransformation(placeholder),
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onUndo != null) UndoButton(enabled, onUndo)
                    IconButton(onClick = onAddInput, enabled = enabled && input.isNotBlank()) {
                        Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.tag_edit_add_genre))
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onAddInput() }),
            modifier = Modifier.fillMaxWidth()
        )
    }
}
