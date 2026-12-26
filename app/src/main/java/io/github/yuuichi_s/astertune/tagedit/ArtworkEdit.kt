/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.tagedit

import android.content.Context
import android.net.Uri
import com.kyant.taglib.Picture
import io.github.yuuichi_s.astertune.utils.reportException
import java.io.File
import java.io.IOException

sealed interface ArtworkEdit {
    data object Keep : ArtworkEdit
    data object Remove : ArtworkEdit
    class Replace(val image: EmbeddableImage) : ArtworkEdit

    /**
     * Returns a function that supplies the pictures to write, or null to keep existing pictures.
     *
     * For [Replace], the returned function reads the existing pictures from [file] and throws
     * [IOException] if they cannot be read or the image cannot be made small enough for the file.
     */
    fun picturesFor(file: File): (() -> List<Picture>)? = when (this) {
        Keep -> null
        Remove -> ({ emptyList() })
        is Replace -> ({
            val pictures = LocalTagFile.readPictures(file) ?: throw IOException("Could not read pictures of $file")
            val cover = if (file.extension.equals("flac", ignoreCase = true)) image.forFlac() else image
            SongTagEditor.picturesWithCover(file, pictures, cover ?: throw IOException("Image is too large for $file"))
        })
    }

    companion object {
        /** Reads the image at [uri], or returns null if it cannot be embedded. */
        fun readImage(context: Context, uri: Uri): EmbeddableImage? = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let(EmbeddableImage::from)
        } catch (e: Exception) {
            reportException(e)
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}
