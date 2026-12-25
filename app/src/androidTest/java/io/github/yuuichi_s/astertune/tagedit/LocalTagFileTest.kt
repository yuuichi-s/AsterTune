/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.tagedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyant.taglib.Picture
import com.kyant.taglib.TagLib
import io.github.yuuichi_s.astertune.utils.scanners.TagLibScanner
import io.github.yuuichi_s.astertune.utils.scanners.fileFromUri
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocalTagFileTest {
    private lateinit var context: Context
    private lateinit var directory: File

    private val formats = listOf("flac", "mp3", "m4a", "ogg", "opus")

    private val edits = mapOf(
        "TITLE" to listOf("Edited Title"),
        "ARTIST" to listOf("Edited Artist"),
        "ALBUM" to listOf("Edited Album"),
        "DATE" to listOf("2023-01-02"),
        "TRACKNUMBER" to listOf("5/12"),
    )

    private val picture = Picture(png(Color.GREEN), "", "Front Cover", "image/png")

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        directory = File(requireNotNull(context.getExternalFilesDir(null)), "tagedit-test-${UUID.randomUUID()}")
        check(directory.mkdirs())
    }

    @After
    fun tearDown() {
        check(directory.deleteRecursively())
    }

    @Test
    fun writtenTagsAndPictureAreReadBack() = formats.forEach { format ->
        val file = copyAudio(format)
        val original = requireNotNull(LocalTagFile.readProperties(file)) { format }

        assertTrue(format, write(file, original + edits, listOf(picture)))

        val properties = requireNotNull(LocalTagFile.readProperties(file)) { format }
        edits.forEach { (key, value) -> assertEquals("$format $key", value, properties[key]) }
        assertEquals(format, listOf("Original Composer"), properties["COMPOSER"])
        val pictures = requireNotNull(LocalTagFile.readPictures(file)) { format }
        assertEquals(format, 1, pictures.size)
        assertArrayEquals(format, picture.data, pictures.single().data)
        assertEquals(format, "image/png", pictures.single().mimeType)
    }

    @Test
    fun scannerReadsWrittenTags() = formats.forEach { format ->
        val file = copyAudio(format)
        write(file, requireNotNull(LocalTagFile.readProperties(file)) + edits, null)

        val song = runBlocking { TagLibScanner().getAllMetadataFromFile(file) }.song
        assertEquals(format, "Edited Title", song.song.title)
        assertEquals(format, listOf("Edited Artist"), song.artists.map { it.name })
        assertEquals(format, "Edited Album", song.song.albumName)
        assertEquals(format, 5, song.song.trackNumber)
        assertEquals(format, 2023, song.song.year)
        assertEquals(format, LocalDate.of(2023, 1, 2).atStartOfDay(), song.song.date)
    }

    @Test
    fun picturesStayWhenOnlyTagsAreWritten() = formats.forEach { format ->
        val file = copyAudio(format)
        val original = requireNotNull(LocalTagFile.readProperties(file))
        write(file, original, listOf(picture))

        assertTrue(format, write(file, original + edits, null))

        assertArrayEquals(format, picture.data, requireNotNull(LocalTagFile.readPictures(file)).single().data)
    }

    @Test
    fun emptyPicturesAreNotRead() = listOf("flac", "ogg", "opus").forEach { format ->
        val file = copyAudio(format)
        val empty = Picture(ByteArray(0), "", "Front Cover", "image/png")
        assertTrue(format, write(file, requireNotNull(LocalTagFile.readProperties(file)), listOf(empty, picture)))

        val pictures = requireNotNull(LocalTagFile.readPictures(file)) { format }
        assertEquals(format, 1, pictures.size)
        assertArrayEquals(format, picture.data, pictures.single().data)
    }

    /**
     * Tests writing to all folders with persistent write permission.
     *
     * Skipped if none are available. Grant access in local media settings first.
     */
    @Test
    fun writesThroughDocumentUriOfGrantedFolder() {
        val resolver = context.contentResolver
        val trees = resolver.persistedUriPermissions
            .filter { it.isWritePermission && DocumentsContract.isTreeUri(it.uri) }
            .map { it.uri }
        assumeTrue("No folder with write access", trees.isNotEmpty())

        trees.forEach { tree ->
            val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val created = requireNotNull(
                DocumentsContract.createDocument(resolver, folder, "application/octet-stream", "tagedit-test-${UUID.randomUUID()}.flac")
            ) { "$tree" }
            try {
                resolver.openOutputStream(created).use { output ->
                    assets.open("tagedit/a.flac").use { it.copyTo(requireNotNull(output)) }
                }
                val file = requireNotNull(fileFromUri(context, created)) { "$created" }

                val written = requireNotNull(LocalTagFile.openForWrite(context, file)) { "$file" }.use {
                    LocalTagFile.write(it, mapOf("TITLE" to listOf("Written Through Folder")), null)
                }
                assertTrue("$tree", written)

                val title = resolver.openFileDescriptor(created, "r")!!.use {
                    TagLib.getMetadata(it.dup().detachFd(), false)?.propertyMap?.get("TITLE")?.toList()
                }
                assertEquals("$tree", listOf("Written Through Folder"), title)
            } finally {
                DocumentsContract.deleteDocument(resolver, created)
            }
        }
    }

    @Test
    fun documentUriPointsIntoTheGrantedFolderThatContainsTheFile() {
        val root = Environment.getExternalStorageDirectory()
        val music = tree("primary:Music")
        val storage = tree("primary:")

        assertEquals(
            DocumentsContract.buildDocumentUriUsingTree(music, "primary:Music/Album/a.flac"),
            LocalTagFile.documentUri(context, File(root, "Music/Album/a.flac"), listOf(tree("primary:Podcasts"), music))
        )
        assertEquals(
            DocumentsContract.buildDocumentUriUsingTree(storage, "primary:Download/a.flac"),
            LocalTagFile.documentUri(context, File(root, "Download/a.flac"), listOf(storage))
        )
        assertNull(LocalTagFile.documentUri(context, File(root, "Download/a.flac"), listOf(music)))
        assertNull(LocalTagFile.documentUri(context, File(root, "MusicVideos/a.flac"), listOf(music)))
    }

    private fun tree(documentId: String): Uri =
        DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", documentId)

    private fun write(file: File, properties: Map<String, List<String>>, pictures: List<Picture>?): Boolean =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use {
            LocalTagFile.write(it, properties, pictures)
        }

    private val assets get() = InstrumentationRegistry.getInstrumentation().context.assets

    private fun copyAudio(format: String): File = File(directory, "a.$format").also { file ->
        assets.open("tagedit/a.$format").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
    }

    private fun png(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}
