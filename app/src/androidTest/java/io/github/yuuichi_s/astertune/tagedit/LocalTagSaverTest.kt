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
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.datastore.preferences.core.edit
import androidx.media3.session.CacheBitmapLoader
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.kyant.taglib.Picture
import io.github.yuuichi_s.astertune.constants.LocalAlbumArtworkSelectedKey
import io.github.yuuichi_s.astertune.constants.SCANNER_OWNER_LM
import io.github.yuuichi_s.astertune.constants.ScannerMatchCriteria
import io.github.yuuichi_s.astertune.db.InternalDatabase
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.entities.PlaylistEntity
import io.github.yuuichi_s.astertune.db.entities.PlaylistSongMap
import io.github.yuuichi_s.astertune.extensions.toMediaItem
import io.github.yuuichi_s.astertune.models.MediaMetadata
import io.github.yuuichi_s.astertune.models.toMediaMetadata
import io.github.yuuichi_s.astertune.utils.CoilBitmapLoader
import io.github.yuuichi_s.astertune.utils.dataStore
import io.github.yuuichi_s.astertune.utils.get
import io.github.yuuichi_s.astertune.utils.scanners.LocalAlbumArtworkStatus
import io.github.yuuichi_s.astertune.utils.scanners.LocalMediaScanner
import io.github.yuuichi_s.astertune.utils.scanners.TagLibScanner
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDateTime
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocalTagSaverTest {
    private lateinit var context: Context
    private lateinit var directory: File
    private lateinit var room: InternalDatabase
    private lateinit var database: MusicDatabase
    private lateinit var artworkStatus: LocalAlbumArtworkStatus
    private var artworkSelectedBefore: Boolean? = null
    private var scannerStateBefore = 0

    private val queueUpdates = mutableListOf<MediaMetadata>()
    private val writtenFiles = mutableListOf<String>()

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        directory = File(requireNotNull(context.getExternalFilesDir(null)), "tagsaver-test-${UUID.randomUUID()}")
        check(directory.mkdirs())
        room = Room.inMemoryDatabaseBuilder(context, InternalDatabase::class.java).build()
        database = MusicDatabase(room)
        artworkStatus = LocalAlbumArtworkStatus(context.dataStore)
        artworkSelectedBefore = context.dataStore[LocalAlbumArtworkSelectedKey]
        runBlocking { artworkStatus.setSelected(true) }
        scannerStateBefore = LocalMediaScanner.scannerState.value
        LocalMediaScanner.scannerState.value = 0
    }

    @After
    fun tearDown() {
        LocalMediaScanner.scannerState.value = scannerStateBefore
        runBlocking {
            context.dataStore.edit { settings ->
                artworkSelectedBefore?.let { settings[LocalAlbumArtworkSelectedKey] = it }
                    ?: settings.remove(LocalAlbumArtworkSelectedKey)
            }
        }
        database.close()
        check(directory.deleteRecursively())
    }

    private val saver
        get() = LocalTagSaver(
            database,
            artworkStatus,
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
            artworkStatus,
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
    fun canceledSaveFinishesTheCurrentSongAndSkipsTheRest() = runBlocking {
        val (firstId, firstFile) = addSong("first.flac")
        val (secondId, secondFile) = addSong("second.flac")
        lateinit var job: Job
        val cancelingSaver = LocalTagSaver(
            database,
            artworkStatus,
            openForWrite = {
                job.cancel()
                ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_WRITE)
            },
            replaceInQueues = { queueUpdates += it },
            onFileWritten = { writtenFiles += it },
        )
        job = launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
            cancelingSaver.save(listOf(edit(firstId, firstFile, "Saved Title"), edit(secondId, secondFile, "Not Saved")))
        }
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(listOf("Saved Title"), LocalTagFile.readProperties(firstFile)?.get("TITLE"))
        assertEquals("Saved Title", database.song(firstId).first()?.song?.title)
        assertEquals(listOf(firstId), writtenFiles)
        assertEquals(listOf(firstId to "Saved Title"), queueUpdates.map { it.id to it.title })

        assertEquals(listOf("Original Title"), LocalTagFile.readProperties(secondFile)?.get("TITLE"))
        assertEquals("Original Title", database.song(secondId).first()?.song?.title)
    }

    @Test
    fun savedArtworkReplacesTheOldOneInTheMediaSession() = runBlocking {
        val (songId, file) = addSong("#1 song.flac")
        val bitmapLoader = CacheBitmapLoader(CoilBitmapLoader(context))
        suspend fun sessionArtworkColor(): Int {
            val item = requireNotNull(database.song(songId).first()).toMediaMetadata().toMediaItem()
            val bitmap = requireNotNull(bitmapLoader.loadBitmapFromMetadata(item.mediaMetadata)).await()
            return bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
        }
        suspend fun saveArtwork(color: Int) {
            saver.save(listOf(edit(songId, file, "Saved Title").copy(pictures = { listOf(pngPicture(color)) })))
        }

        saveArtwork(Color.RED)
        assertEquals(Color.RED, sessionArtworkColor())
        // Wait for a distinct cache key on Android 8, where file timestamps have one-second precision.
        delay(1_100)
        saveArtwork(Color.BLUE)
        assertEquals(Color.BLUE, sessionArtworkColor())
    }

    private fun pngPicture(color: Int): Picture {
        val image = ByteArrayOutputStream().also {
            Bitmap.createBitmap(intArrayOf(color), 1, 1, Bitmap.Config.ARGB_8888)
                .compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        return Picture(image.toByteArray(), "", "Front Cover", "image/png")
    }

    private val picture = { listOf(pngPicture(Color.RED)) }

    @Test
    fun interruptedSaveLeavesAlbumArtworkToTheNextScan() = runBlocking {
        val (songId, file) = addSong("song.flac")
        var selectedWhileWriting = true
        val recordingSaver = LocalTagSaver(
            database,
            artworkStatus,
            openForWrite = {
                selectedWhileWriting = runBlocking { artworkStatus.isSelected() }
                ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_WRITE)
            },
            replaceInQueues = null,
            onFileWritten = null,
        )

        recordingSaver.save(listOf(edit(songId, file, "Saved Title")))
        assertFalse(selectedWhileWriting)
        assertTrue(artworkStatus.isSelected())
    }

    @Test
    fun genreCaseChangedForAllItsSongsIsShown() = runBlocking {
        val songs = listOf("1.flac", "2.flac").map { addSong(it) }
        suspend fun saveGenre(genre: String) = saver.save(songs.map { (id, file) ->
            LocalTagEdit(id, file, requireNotNull(LocalTagFile.readProperties(file)) + ("GENRE" to listOf(genre)), null)
        })

        saveGenre("tagsaver rock")
        saveGenre("Tagsaver Rock")

        for ((id, _) in songs) {
            assertEquals(listOf("Tagsaver Rock"), database.song(id).first()?.genre?.map { it.title })
        }
    }

    @Test
    fun namesWhoseCaseDiffersBetweenSongsStayWhenOtherTagsAreSaved() = runBlocking {
        val songs = listOf("1.flac", "2.flac").map { addSong(it) }
        suspend fun saveTags(tags: (index: Int) -> Map<String, String>) =
            saver.save(songs.mapIndexed { i, (id, file) ->
                val properties = requireNotNull(LocalTagFile.readProperties(file))
                LocalTagEdit(id, file, properties + tags(i).mapValues { listOf(it.value) }, null)
            })
        suspend fun names() = songs.map { (id, _) ->
            val song = requireNotNull(database.song(id).first())
            listOf(song.artists.single().name, song.album?.title, song.song.albumName, song.genre?.single()?.title)
        }

        saveTags { mapOf("ARTIST" to "Tagsaver Foo", "ALBUM" to "Tagsaver Foo", "GENRE" to "Tagsaver Foo") }
        val before = names()
        saveTags { i ->
            val name = if (i == 0) "Tagsaver Foo" else "TAGSAVER FOO"
            mapOf("ARTIST" to name, "ALBUM" to name, "GENRE" to name, "DATE" to "2024")
        }

        assertEquals(List(2) { List(4) { "Tagsaver Foo" } }, before)
        assertEquals(before, names())
        assertEquals("2024", LocalTagFile.readProperties(songs[1].second)?.get("DATE")?.single())
    }

    @Test
    fun saveAfterCanceledScanStillLeavesAlbumArtworkToTheNextScan() = runBlocking {
        val (songId, file) = addSong("song.flac")
        artworkStatus.setSelected(false)

        saver.save(listOf(edit(songId, file, "Saved Title")))

        assertFalse(artworkStatus.isSelected())
    }

    @Test
    fun songWithPictureIsSelectedWhenTheDatabaseUpdateFailsAfterWriting() = runBlocking {
        val songs = listOf("1.flac", "2.flac").map { addSong(it) }
        saver.save(songs.map { (id, file) ->
            LocalTagEdit(id, file, requireNotNull(LocalTagFile.readProperties(file)), picture)
        })
        val (songId, file) = songs[0]
        assertEquals(file.absolutePath, albumArtwork(songId))
        room.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_song BEFORE UPDATE ON song BEGIN SELECT RAISE(ABORT, 'test'); END"
        )

        val result = saver.save(
            listOf(LocalTagEdit(songId, file, requireNotNull(LocalTagFile.readProperties(file))) { emptyList() })
        )

        assertEquals(LocalTagSaveResult.Finished(listOf(songId)), result)
        assertEquals(songs[1].second.absolutePath, albumArtwork(songId))
    }

    private suspend fun albumArtwork(songId: String) =
        requireNotNull(database.song(songId).first()?.album).thumbnailUrl

    @Test
    fun albumRenameKeepsItsArtwork() = runBlocking {
        val songs = listOf("1.flac", "2.flac", "3.flac").map { addSong(it) }
        val albumId = requireNotNull(database.song(songs[0].first).first()?.album).id
        // Every song has a picture, so any of them could be selected.
        saver.save(songs.map { (id, file) ->
            LocalTagEdit(id, file, requireNotNull(LocalTagFile.readProperties(file)), picture)
        })
        database.awaitTransaction { updateAlbumThumbnail(albumId, songs[1].second.absolutePath) }

        saver.save(songs.map { (id, file) -> edit(id, file, "Saved Title") }, LocalAlbumRename(albumId, "Saved Album"))

        assertEquals(albumId, database.song(songs[0].first).first()?.album?.id)
        assertEquals(songs[1].second.absolutePath, albumArtwork(songs[0].first))
    }

    @Test
    fun retriedAlbumRenameKeepsItsArtwork() = runBlocking {
        val (firstId, firstFile) = addSong("first.flac")
        val (secondId, secondFile) = addSong("second.flac")
        saver.save(listOf(firstId to firstFile, secondId to secondFile).map { (id, file) ->
            LocalTagEdit(id, file, requireNotNull(LocalTagFile.readProperties(file)), picture)
        })
        assertEquals(firstFile.absolutePath, albumArtwork(firstId))
        val albumId = requireNotNull(database.song(firstId).first()?.album).id
        val edits = listOf(edit(firstId, firstFile, "First"), edit(secondId, secondFile, "Second"))
        val rename = LocalAlbumRename(albumId, "Saved Album")
        val hidden = File(directory, "hidden")
        check(secondFile.renameTo(hidden))
        assertEquals(LocalTagSaveResult.Finished(listOf(secondId)), saver.save(edits, rename))

        check(hidden.renameTo(secondFile))
        assertEquals(LocalTagSaveResult.Finished(emptyList()), saver.save(edits.drop(1), rename))

        assertEquals(albumId, database.song(firstId).first()?.album?.id)
        assertEquals(firstFile.absolutePath, albumArtwork(firstId))
    }

    @Test
    fun movingTheArtworkSongSelectsAnotherSongWithPicture() = runBlocking {
        val songs = listOf("1.flac", "2.flac", "3.flac").map { addSong(it) }
        saver.save(songs.mapIndexed { index, (id, file) ->
            val pictures = if (index == 1) ({ emptyList() }) else picture
            LocalTagEdit(id, file, requireNotNull(LocalTagFile.readProperties(file)), pictures)
        })
        assertEquals(songs[0].second.absolutePath, albumArtwork(songs[1].first))

        saver.save(listOf(edit(songs[0].first, songs[0].second, "Saved Title")))

        assertEquals(songs[2].second.absolutePath, albumArtwork(songs[1].first))
        assertEquals(songs[0].second.absolutePath, albumArtwork(songs[0].first))
    }

    @Test
    fun songWithPictureIsSelectedForAlbumsOfUneditedSongs() = runBlocking {
        val songs = listOf("1.flac", "2.flac", "3.flac").map { addSong(it) }
        saver.save(songs.mapIndexed { index, (id, file) ->
            val pictures = if (index == 0) ({ emptyList() }) else picture
            LocalTagEdit(id, file, requireNotNull(LocalTagFile.readProperties(file)), pictures)
        })
        val (editedId, editedFile) = songs[2]
        saver.save(listOf(edit(editedId, editedFile, "Moved")))

        val otherSongIds = songs.take(2).map { it.first }
        database.awaitTransaction { otherSongIds.forEach { toggleInLibrary(it, null) } }
        saver.save(listOf(edit(editedId, editedFile, "Edited While Removed")))
        database.awaitTransaction { otherSongIds.forEach { toggleInLibrary(it, LocalDateTime.now()) } }
        saver.save(listOf(edit(editedId, editedFile, "Edited After Adding Back")))

        assertEquals(songs[1].second.absolutePath, albumArtwork(songs[0].first))
    }

    @Test
    fun songWithPictureIsSelectedForUneditedSongsLeftByAnAlbumRename() = runBlocking {
        val songs = listOf("1.flac", "2.flac", "3.flac").map { addSong(it) }
        saver.save(songs.mapIndexed { index, (id, file) ->
            val pictures = if (index == 0) ({ emptyList() }) else picture
            LocalTagEdit(id, file, requireNotNull(LocalTagFile.readProperties(file)), pictures)
        })
        val albumId = requireNotNull(database.song(songs[0].first).first()?.album).id

        saver.save(listOf(edit(songs[2].first, songs[2].second, "Saved Title")), LocalAlbumRename(albumId, "Saved Album"))

        assertNotEquals(albumId, database.song(songs[0].first).first()?.album?.id)
        assertEquals(songs[1].second.absolutePath, albumArtwork(songs[0].first))
    }

    private suspend fun likeAlbum(albumId: String) =
        database.awaitTransaction { update(requireNotNull(albumById(albumId)).localToggleLike()) }

    private fun failAlbumRenames() = room.openHelper.writableDatabase.execSQL(
        "CREATE TRIGGER fail_rename BEFORE UPDATE OF title ON album BEGIN SELECT RAISE(ABORT, 'test'); END"
    )

    @Test
    fun retryAfterPartialFailureCompletesTheAlbumRename() = runBlocking {
        val (firstId, firstFile) = addSong("first.flac")
        val (secondId, secondFile) = addSong("second.flac")
        val albumId = requireNotNull(database.song(firstId).first()?.album).id
        likeAlbum(albumId)
        val edits = listOf(edit(firstId, firstFile, "First"), edit(secondId, secondFile, "Second"))
        val rename = LocalAlbumRename(albumId, "Saved Album")
        val hidden = File(directory, "hidden")
        check(secondFile.renameTo(hidden))

        assertEquals(LocalTagSaveResult.Finished(listOf(secondId)), saver.save(edits, rename))
        assertEquals(2, database.allLocalAlbums().size)
        assertEquals(albumId, database.allLocalAlbums().single { it.bookmarkedAt != null }.id)

        check(hidden.renameTo(secondFile))
        assertEquals(LocalTagSaveResult.Finished(emptyList()), saver.save(edits.drop(1), rename))

        val album = database.allLocalAlbums().single()
        assertEquals(albumId, album.id)
        assertEquals("Saved Album", album.title)
        assertNotNull(album.bookmarkedAt)
        assertEquals(setOf(firstId, secondId), database.albumSongs(albumId).first().map { it.id }.toSet())
        assertEquals(albumId, queueUpdates.last { it.id == firstId }.album?.id)
    }

    @Test
    fun albumRenameUpdatesQueuedSongsOutsideTheLibrary() = runBlocking {
        val (songId, file) = addSong("song.flac")
        val (outsideId, _) = addSong("outside.flac")
        val albumId = requireNotNull(database.song(songId).first()?.album).id
        database.awaitTransaction { inLibrary(outsideId, null) }

        saver.save(listOf(edit(songId, file, "Saved Title")), LocalAlbumRename(albumId, "Saved Album"))

        val queued = queueUpdates.last { it.id == outsideId }.album
        assertEquals("Original Album", queued?.title)
        assertEquals(database.song(outsideId).first()?.album?.id, queued?.id)
        assertEquals(albumId, queueUpdates.last { it.id == songId }.album?.id)
    }

    @Test
    fun nothingIsSavedWhenAlbumsCannotBeRead() = runBlocking {
        val (songId, file) = addSong("song.flac")
        val albumId = requireNotNull(database.song(songId).first()?.album).id
        val rename = LocalAlbumRename(albumId, "Saved Album")
        val edits = listOf(edit(songId, file, "Saved Title"))

        room.openHelper.writableDatabase.execSQL("ALTER TABLE album RENAME TO unreadable")
        assertEquals(LocalTagSaveResult.Finished(listOf(songId)), saver.save(edits, rename))
        assertEquals(listOf("Original Title"), LocalTagFile.readProperties(file)?.get("TITLE"))

        room.openHelper.writableDatabase.execSQL("ALTER TABLE unreadable RENAME TO album")
        assertEquals(LocalTagSaveResult.Finished(emptyList()), saver.save(edits, rename))
        assertEquals("Saved Album", database.albumById(albumId)?.title)
    }

    @Test
    fun songIsNotChangedWhenAlbumsCannotBeRead() = runBlocking {
        val (songId, file) = addSong("song.flac")
        room.openHelper.writableDatabase.execSQL("ALTER TABLE album RENAME TO unreadable")

        val result = saver.save(listOf(edit(songId, file, "Saved Title")))

        assertEquals(LocalTagSaveResult.Finished(listOf(songId)), result)
        assertEquals(listOf("Original Title"), LocalTagFile.readProperties(file)?.get("TITLE"))
        assertTrue(artworkStatus.isSelected())
    }

    @Test
    fun retriedRenameFailsWhenAlbumsCannotBeRead() = runBlocking {
        val (songId, file) = addSong("song.flac")
        val albumId = requireNotNull(database.song(songId).first()?.album).id
        likeAlbum(albumId)
        failAlbumRenames()
        val rename = LocalAlbumRename(albumId, "Saved Album")
        saver.save(listOf(edit(songId, file, "Saved Title")), rename)
        room.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_rename")

        room.openHelper.writableDatabase.execSQL("ALTER TABLE album RENAME TO unreadable")
        assertEquals(LocalTagSaveResult.Finished(emptyList(), renameFailed = true), saver.save(emptyList(), rename))

        room.openHelper.writableDatabase.execSQL("ALTER TABLE unreadable RENAME TO album")
        assertEquals(LocalTagSaveResult.Finished(emptyList()), saver.save(emptyList(), rename))
        assertEquals("Saved Album", database.albumById(albumId)?.title)
    }

    @Test
    fun albumIsDeletedWhenItsFailedSongIsGone() = runBlocking {
        val (songId, file) = addSong("song.flac")
        val (goneId, goneFile) = addSong("gone.flac")
        val albumId = requireNotNull(database.song(songId).first()?.album).id
        val edits = listOf(edit(songId, file, "Saved Title"), edit(goneId, goneFile, "Gone"))
        check(goneFile.delete())
        room.openHelper.writableDatabase.execSQL("DELETE FROM song WHERE id = ?", arrayOf(goneId))

        val result = saver.save(edits, LocalAlbumRename(albumId, "Saved Album"))

        assertEquals(LocalTagSaveResult.Finished(listOf(goneId)), result)
        assertEquals("Saved Album", database.allLocalAlbums().single().title)
    }

    @Test
    fun failedRenameOfLikedAlbumIsReportedAndCanBeRetried() = runBlocking {
        val (songId, file) = addSong("song.flac")
        val albumId = requireNotNull(database.song(songId).first()?.album).id
        likeAlbum(albumId)
        failAlbumRenames()
        val rename = LocalAlbumRename(albumId, "Saved Album")

        val result = saver.save(listOf(edit(songId, file, "Saved Title")), rename)

        assertEquals(LocalTagSaveResult.Finished(emptyList(), renameFailed = true), result)
        assertEquals("Saved Album", database.song(songId).first()?.album?.title)

        room.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_rename")
        assertEquals(LocalTagSaveResult.Finished(emptyList()), saver.save(emptyList(), rename))
        val album = database.allLocalAlbums().single()
        assertEquals(albumId, album.id)
        assertEquals("Saved Album", album.title)
        assertNotNull(album.bookmarkedAt)
        assertEquals(albumId, database.song(songId).first()?.album?.id)
    }

    @Test
    fun failedAlbumRenameLeavesNoEmptyAlbum() = runBlocking {
        val (firstId, firstFile) = addSong("first.flac")
        val (secondId, secondFile) = addSong("second.flac")
        val albumId = requireNotNull(database.song(firstId).first()?.album).id
        assertEquals(albumId, database.song(secondId).first()?.album?.id)
        failAlbumRenames()

        val result = saver.save(
            listOf(edit(firstId, firstFile, "First"), edit(secondId, secondFile, "Second")),
            LocalAlbumRename(albumId, "Saved Album"),
        )

        assertEquals(LocalTagSaveResult.Finished(emptyList()), result)
        val album = database.allLocalAlbums().single()
        assertNotEquals(albumId, album.id)
        assertEquals("Saved Album", album.title)
        assertEquals("Saved Album", database.song(firstId).first()?.album?.title)
        assertEquals("Saved Album", database.song(secondId).first()?.album?.title)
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
