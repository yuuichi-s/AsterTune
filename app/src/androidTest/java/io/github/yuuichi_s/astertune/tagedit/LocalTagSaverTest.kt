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
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import io.github.yuuichi_s.astertune.constants.SCANNER_OWNER_LM
import io.github.yuuichi_s.astertune.constants.ScannerMatchCriteria
import io.github.yuuichi_s.astertune.db.InternalDatabase
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.entities.PlaylistEntity
import io.github.yuuichi_s.astertune.db.entities.PlaylistSongMap
import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.models.toMediaMetadata
import io.github.yuuichi_s.astertune.utils.scanners.LocalMediaScanner
import io.github.yuuichi_s.astertune.utils.scanners.TagLibScanner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocalTagSaverTest {
    private lateinit var context: Context
    private lateinit var directory: File
    private lateinit var database: MusicDatabase
    private var scannerStateBefore = 0

    private val queueUpdates = mutableListOf<MediaMetadata>()
    private val writtenFiles = mutableListOf<String>()

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        directory = File(requireNotNull(context.getExternalFilesDir(null)), "tagsaver-test-${UUID.randomUUID()}")
        check(directory.mkdirs())
        database = MusicDatabase(Room.inMemoryDatabaseBuilder(context, InternalDatabase::class.java).build())
        scannerStateBefore = LocalMediaScanner.scannerState.value
        LocalMediaScanner.scannerState.value = 0
    }

    @After
    fun tearDown() {
        LocalMediaScanner.scannerState.value = scannerStateBefore
        database.close()
        check(directory.deleteRecursively())
    }

    private val saver
        get() = LocalTagSaver(
            database,
            openForWrite = { ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_WRITE) },
            replaceInQueues = { queueUpdates += it },
            onFileWritten = { writtenFiles += it },
        )

    private fun addSong(name: String): Pair<String, File> = runBlocking {
        val file = File(directory, name)
        InstrumentationRegistry.getInstrumentation().context.assets.open("tagedit/a.flac").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        val scanned = TagLibScanner().getAllMetadataFromFile(file)
        database.awaitTransaction {
            insertLocalSong(scanned.song.toMediaMetadata())
            scanned.format?.let { upsert(it.copy(id = scanned.song.id)) }
        }
        scanned.song.id to file
    }

    private fun edit(songId: String, file: File, title: String) = LocalTagEdit(
        songId,
        file,
        requireNotNull(LocalTagFile.readProperties(file)) + mapOf("TITLE" to listOf(title), "ALBUM" to listOf("Saved Album")),
        pictures = null,
    )

    @Test
    fun savedSongKeepsUserDataAndFailedSongIsReported() = runBlocking {
        val (savedId, savedFile) = addSong("saved.flac")
        val (failedId, failedFile) = addSong("failed.flac")
        database.awaitTransaction {
            setLike(savedId, true, null)
            insert(PlaylistEntity(id = "playlist", name = "Playlist"))
            insert(PlaylistSongMap(playlistId = "playlist", songId = savedId, position = 0))
        }
        val failedEdit = edit(failedId, failedFile, "Not Saved")
        check(failedFile.delete())
        val progress = mutableListOf<Pair<Int, Int>>()

        val result = saver.save(listOf(edit(savedId, savedFile, "Saved Title"), failedEdit)) { tried, total ->
            progress += tried to total
        }

        assertEquals(LocalTagSaveResult.Finished(listOf(failedId)), result)
        assertEquals(listOf(1 to 2, 2 to 2), progress)

        assertEquals(listOf("Saved Title"), LocalTagFile.readProperties(savedFile)?.get("TITLE"))
        val saved = requireNotNull(database.song(savedId).first())
        assertEquals("Saved Title", saved.song.title)
        assertEquals("Saved Album", saved.album?.title)
        assertTrue(saved.song.liked)
        assertEquals(listOf("playlist"), database.songMapsToPlaylist(savedId).map { it.playlistId })

        assertEquals("Original Title", database.song(failedId).first()?.song?.title)
        assertEquals(listOf(savedId to "Saved Title"), queueUpdates.map { it.id to it.title })
        assertEquals(listOf(savedId), writtenFiles)
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun scanStartedDuringSaveFinishesAfterTheSave() = runBlocking {
        val (songId, file) = addSong("song.flac")
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blockingSaver = LocalTagSaver(
            database,
            openForWrite = {
                writing.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_WRITE)
            },
            replaceInQueues = null,
            onFileWritten = null,
        )
        LocalMediaScanner.destroyScanner(SCANNER_OWNER_LM)
        val scanner = LocalMediaScanner.getScanner(context, SCANNER_OWNER_LM)
        try {
            val save = async(Dispatchers.Default) { blockingSaver.save(listOf(edit(songId, file, "Saved Title"))) }
            check(writing.await(10, TimeUnit.SECONDS))
            val scan = launch(Dispatchers.Default) {
                scanner.fullSync(database, listOf(uri(file)), ScannerMatchCriteria.LEVEL_2, false, false)
            }

            delay(2000)
            assertTrue(scan.isActive)
            assertEquals("Original Title", database.song(songId).first()?.song?.title)

            release.countDown()
            assertEquals(LocalTagSaveResult.Finished(emptyList()), save.await())
            withTimeout(10_000) { scan.join() }

            val songs = database.allLocalDbSongs()
            assertEquals(listOf(songId), songs.map { it.id })
            assertEquals("Saved Title", songs.single().song.title)
        } finally {
            release.countDown()
            LocalMediaScanner.destroyScanner(SCANNER_OWNER_LM)
        }
    }

    private fun uri(file: File): Uri {
        val storage = context.getSystemService(StorageManager::class.java)
        val root = requireNotNull(storage.primaryStorageVolume.directory)
        val documentId = "primary:${file.relativeTo(root).invariantSeparatorsPath}"
        val tree = DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:")
        return DocumentsContract.buildDocumentUriUsingTree(tree, documentId)
    }

    @Test
    fun songWrittenBeforeTheSaveIsCanceledIsReported() = runBlocking {
        val (songId, file) = addSong("song.flac")
        val reported = CompletableDeferred<String>()
        lateinit var job: Job
        val cancelingSaver = LocalTagSaver(
            database,
            openForWrite = {
                job.cancel()
                ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_WRITE)
            },
            replaceInQueues = null,
            onFileWritten = { reported.complete(it) },
        )
        job = launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
            cancelingSaver.save(listOf(edit(songId, file, "Saved Title")))
        }
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(listOf("Saved Title"), LocalTagFile.readProperties(file)?.get("TITLE"))
        assertEquals(songId, withTimeout(5_000) { reported.await() })
    }

    @Test
    fun nothingIsSavedWhileScanning() = runBlocking {
        val (songId, file) = addSong("song.flac")
        LocalMediaScanner.scannerState.value = 3

        val result = saver.save(listOf(edit(songId, file, "Saved Title")))

        assertEquals(LocalTagSaveResult.ScannerBusy, result)
        assertEquals(listOf("Original Title"), LocalTagFile.readProperties(file)?.get("TITLE"))
        assertEquals("Original Title", database.song(songId).first()?.song?.title)
        assertTrue(queueUpdates.isEmpty())
        assertTrue(writtenFiles.isEmpty())
    }
}
