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
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.system.Os
import android.system.OsConstants
import com.kyant.taglib.Picture
import com.kyant.taglib.TagLib
import io.github.yuuichi_s.astertune.utils.scanners.fileFromUri
import java.io.File

/**
 * Moves to the start of the file before another TagLib call.
 *
 * TagLib reads some formats from the current position, which duplicated descriptors share.
 */
internal fun ParcelFileDescriptor.rewind() {
    Os.lseek(fileDescriptor, 0, OsConstants.SEEK_SET)
}

/** Reads and writes the tags and embedded pictures of local song files with TagLib. */
object LocalTagFile {

    /** The tags of [file] by TagLib property name, or null if they cannot be read. */
    fun readProperties(file: File): Map<String, List<String>>? = readOnly(file) { fd ->
        TagLib.getMetadata(fd, false)?.propertyMap?.mapValues { it.value.toList() }
    }

    /** The embedded pictures of [file] that contain image data, or null if they cannot be read. */
    fun readPictures(file: File): List<Picture>? = readOnly(file) { fd ->
        // TagLib returns null for pictures without data.
        val pictures: Array<out Picture?> = TagLib.getPictures(fd)
        pictures.filterNotNull()
    }

    /**
     * Replaces all tags and embedded pictures.
     *
     * If [pictures] is null, existing pictures are preserved.
     * If writing the pictures fails, the tag changes remain.
     *
     * @return true if all writes succeeded
     */
    fun write(pfd: ParcelFileDescriptor, properties: Map<String, List<String>>, pictures: List<Picture>?): Boolean {
        // TagLib closes the descriptor it is given, so each call gets its own.
        val tagsSaved = TagLib.savePropertyMap(
            pfd.dup().detachFd(),
            HashMap(properties.mapValues { it.value.toTypedArray() })
        )
        if (!tagsSaved) return false
        if (pictures == null) return true
        pfd.rewind()
        return TagLib.savePictures(pfd.dup().detachFd(), pictures.toTypedArray())
    }

    /** Opens [file] using persistent folder write permissions, or returns null on failure. */
    fun openForWrite(context: Context, file: File): ParcelFileDescriptor? {
        val uri = documentUri(context, file) ?: return null
        return try {
            context.contentResolver.openFileDescriptor(uri, "rw")
        } catch (e: Exception) {
            null
        }
    }

    /** Returns the document URI of [file] if a persisted folder grant allows writing to it. */
    fun documentUri(context: Context, file: File): Uri? {
        val trees = context.contentResolver.persistedUriPermissions
            .filter { it.isWritePermission && DocumentsContract.isTreeUri(it.uri) }
            .map { it.uri }
        return documentUri(context, file, trees)
    }

    /** The document URI of [file] under the first of [trees] that contains it, or null if none does. */
    fun documentUri(context: Context, file: File, trees: List<Uri>): Uri? {
        val target = file.absoluteFile
        for (tree in trees) {
            val treeDocumentId = DocumentsContract.getTreeDocumentId(tree)
            val root = fileFromUri(context, DocumentsContract.buildDocumentUriUsingTree(tree, treeDocumentId))
                ?.absoluteFile ?: continue
            if (!target.path.startsWith(root.path.trimEnd('/') + "/")) continue

            val relative = target.path.removePrefix(root.path.trimEnd('/') + "/")
            val separator = if (treeDocumentId.endsWith(":") || treeDocumentId.endsWith("/")) "" else "/"
            return DocumentsContract.buildDocumentUriUsingTree(tree, treeDocumentId + separator + relative)
        }
        return null
    }

    private fun <T> readOnly(file: File, read: (Int) -> T?): T? = try {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { read(it.dup().detachFd()) }
    } catch (e: Exception) {
        null
    }
}
