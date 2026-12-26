package io.github.yuuichi_s.astertune.utils.scanners

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.datastore.preferences.core.edit
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.kyant.taglib.Picture
import io.github.yuuichi_s.astertune.constants.LocalAlbumArtworkSelectedKey
import io.github.yuuichi_s.astertune.constants.SCANNER_OWNER_LM
import io.github.yuuichi_s.astertune.constants.ScanPathsKey
import io.github.yuuichi_s.astertune.constants.ScannerMatchCriteria
import io.github.yuuichi_s.astertune.db.InternalDatabase
import io.github.yuuichi_s.astertune.db.MusicDatabase
import io.github.yuuichi_s.astertune.db.entities.PlaylistEntity
import io.github.yuuichi_s.astertune.db.entities.PlaylistSongMap
import io.github.yuuichi_s.astertune.db.entities.Song
import io.github.yuuichi_s.astertune.tagedit.LocalTagFile
import io.github.yuuichi_s.astertune.utils.dataStore
import io.github.yuuichi_s.astertune.utils.get
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/** Exercises real file extraction and Room synchronization without opening an Activity or SAF UI. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30)
class LocalMediaScannerTest {
    private lateinit var context: Context
    private lateinit var directory: File
    private lateinit var database: MusicDatabase
    private lateinit var scanner: LocalMediaScanner
    private var scanPathsWasSaved = true
    private var artworkSelectedBefore: Boolean? = null
    private lateinit var archiveFile: File
    private var archiveBackup: ByteArray? = null

    @Before
    fun setUp() = runBlocking {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        // Missing songs are removed only after scan locations have been saved once.
        scanPathsWasSaved = context.dataStore[ScanPathsKey] != null
        if (!scanPathsWasSaved) {
            context.dataStore.edit { it[ScanPathsKey] = "" }
        }
        artworkSelectedBefore = context.dataStore[LocalAlbumArtworkSelectedKey]
        context.dataStore.edit { it[LocalAlbumArtworkSelectedKey] = true }

        archiveFile = File(context.filesDir, MissingSongArchive.FILENAME)
        archiveBackup = archiveFile.takeIf { it.exists() }?.readBytes()

        val external = requireNotNull(context.getExternalFilesDir(null))
        directory = File(external, "scanner-test-${java.util.UUID.randomUUID()}")
        check(directory.mkdirs())
        database = MusicDatabase(Room.inMemoryDatabaseBuilder(context, InternalDatabase::class.java).build())
        LocalMediaScanner.destroyScanner(SCANNER_OWNER_LM)
        scanner = LocalMediaScanner.getScanner(context, SCANNER_OWNER_LM)
    }

    @After
    fun tearDown() = runBlocking {
        try {
            LocalMediaScanner.destroyScanner(SCANNER_OWNER_LM)
        } finally {
            try {
                if (::database.isInitialized) database.close()
            } finally {
                if (!scanPathsWasSaved) context.dataStore.edit { it.remove(ScanPathsKey) }
                context.dataStore.edit { settings ->
                    artworkSelectedBefore?.let { settings[LocalAlbumArtworkSelectedKey] = it }
                        ?: settings.remove(LocalAlbumArtworkSelectedKey)
                }
                if (::archiveFile.isInitialized) {
                    archiveBackup?.let(archiveFile::writeBytes) ?: archiveFile.delete()
                }
                if (::directory.isInitialized) check(directory.deleteRecursively())
            }
        }
    }

    @Test
    fun quickScanRegistersTagsAndFormat() = runBlocking {
        val file = copyAudio("a-before.flac", "a.flac")
        quick(file)
        val song = database.allLocalDbSongs().single()
        assertTags(song, "Scanner Song A", "Original Artist", "Original Album")
        assertAlbumArtists(song, "Original Artist")
        assertEquals(file.absolutePath, song.song.localPath)
        assertNotNull(song.song.inLibrary)
        assertTrue(song.song.isLocal)
        val format = requireNotNull(database.format(song.id).first())
        assertEquals(song.id, format.id)
        assertEquals(44100, format.sampleRate)
        assertTrue(format.bitrate > 0)
        assertTrue(format.mimeType.isNotBlank())
        assertTrue(format.codecs.isNotBlank())
    }

    @Test
    fun quickScanKeepsExistingMetadata() = runBlocking {
        val file = copyAudio("a-before.flac", "a.flac")
        quick(file)
        val before = database.allLocalDbSongs().single()
        val formatBefore = database.format(before.id).first()
        copyAudio("a-after.flac", "a.flac")
        quick(file)
        val after = database.allLocalDbSongs().single()
        assertEquals(before.id, after.id)
        assertTags(after, "Scanner Song A", "Original Artist", "Original Album")
        assertEquals(formatBefore, database.format(after.id).first())
    }

    @Test
    fun fullScanRefreshesMatchedSongWithoutChangingId() = runBlocking {
        val file = copyAudio("a-before.flac", "a.flac")
        quick(file)
        val before = database.allLocalDbSongs().single()
        copyAudio("a-after.flac", "a.flac")
        full(file)
        val after = database.allLocalDbSongs().single()
        assertEquals(before.id, after.id)
        assertEquals(before.song.inLibrary, after.song.inLibrary)
        assertTags(after, "Scanner Song A", "Updated Artist", "Updated Album")
        assertAlbumArtists(after, "Updated Artist")
        assertNotNull(database.format(after.id).first())
    }

    @Test
    fun fullScanRefreshesTitleThatDoesNotContainOldTitleMatchingTitle() =
        assertFullScanRefreshesLongerTitle(ScannerMatchCriteria.LEVEL_1)

    @Test
    fun fullScanRefreshesTitleThatDoesNotContainOldTitleMatchingArtists() =
        assertFullScanRefreshesLongerTitle(ScannerMatchCriteria.LEVEL_2)

    @Test
    fun fullScanRefreshesTitleThatDoesNotContainOldTitleMatchingAlbum() =
        assertFullScanRefreshesLongerTitle(ScannerMatchCriteria.LEVEL_3)

    @Test
    fun renamedFileAndNewSongAtItsOldPathAreBothRegistered() = runBlocking {
        val old = copyAudio("a-before.flac", "a.flac")
        quick(old)
        val renamed = File(directory, "renamed.flac")
        check(old.renameTo(renamed))
        copyAudio("b.flac", "a.flac")

        for (files in listOf(arrayOf(renamed, old), arrayOf(old, renamed))) {
            full(*files)
            val titles = database.allLocalDbSongs().associate { it.song.localPath to it.song.title }
            assertEquals(mapOf(renamed.absolutePath to "Scanner Song A", old.absolutePath to "Scanner Song B"), titles)
        }
    }

    @Test
    fun songMissingDuringTitleChangeGetsItsLikeAndPlaylistBack() = runBlocking {
        val a = copyAudio("a-before.flac", "a.flac")
        val b = copyAudio("b.flac", "b.flac")
        quick(a, b)
        val song = database.allLocalDbSongs().single { it.song.localPath == a.absolutePath }
        database.awaitTransaction {
            update(song.song.copy(liked = true))
            insert(PlaylistEntity(id = "playlist", name = "Playlist"))
            insert(PlaylistSongMap(playlistId = "playlist", songId = song.id, position = 0))
        }
        check(a.delete())
        full(b)
        assertNull(database.allLocalDbSongs().singleOrNull { it.song.localPath == a.absolutePath })

        copyAudio("a-renamed.flac", "a.flac")
        full(a, b)
        val restored = database.allLocalDbSongs().single { it.song.localPath == a.absolutePath }
        assertEquals("Scanner Song A Renamed", restored.song.title)
        assertTrue(restored.song.liked)
        assertEquals(listOf("playlist"), database.songMapsToPlaylist(restored.id).map { it.playlistId })
    }

    @Test
    fun fullScanLinksOnlyArtistsAlbumsAndGenresWithTheSameName() = runBlocking {
        val c = copyAudio("c-jpop.flac", "c.flac")
        val d = copyAudio("d-before.flac", "d.flac")
        val e = copyAudio("e-before.flac", "e.flac")
        // Register J-Pop first to check that a search for Pop does not select it.
        quick(c)
        quick(c, d, e)
        copyAudio("d-after.flac", "d.flac")
        copyAudio("e-after.flac", "e.flac")
        full(c, d, e)

        val songs = database.allLocalDbSongs().associateBy { it.song.localPath }
        val songC = songs.getValue(c.absolutePath)
        val songD = songs.getValue(d.absolutePath)
        val songE = songs.getValue(e.absolutePath)
        assertTags(songD, "Scanner Song D", "Ado", "Adorable")
        assertEquals(listOf("Pop"), songD.genre?.map { it.title })
        assertEquals(songC.artists.map { it.id }, songE.artists.map { it.id })
        assertEquals(songC.song.albumId, songE.song.albumId)
        assertEquals(songC.genre?.map { it.id }, songE.genre?.map { it.id })
        assertTags(songC, "Scanner Song C", "Adorable", "Adorable Album")
        assertEquals(listOf("J-Pop"), songC.genre?.map { it.title })
    }

    @Test
    fun fullScanRemovesMissingSongWhenAnotherValidSongRemains() = runBlocking {
        val a = copyAudio("a-before.flac", "a.flac")
        val b = copyAudio("b.flac", "b.flac")
        quick(a, b)
        val before = database.allLocalDbSongs()
        assertEquals(2, before.size)
        val remainingId = before.single { it.song.localPath == b.absolutePath }.id
        full(b)
        assertEquals(listOf(remainingId), database.allLocalDbSongs().map { it.id })
    }

    private fun assertFullScanRefreshesLongerTitle(criteria: ScannerMatchCriteria) = runBlocking {
        val file = copyAudio("a-before.flac", "a.flac")
        quick(file)
        val before = database.allLocalDbSongs().single()
        copyAudio("a-renamed.flac", "a.flac")
        full(file, criteria = criteria)
        val after = database.allLocalDbSongs().single()
        assertEquals(before.id, after.id)
        assertEquals("Scanner Song A Renamed", after.song.title)
    }

    /** Uses the file name as the title so that copies of a file are not treated as the same song. */
    private fun setTitleAndPicture(file: File, hasPicture: Boolean) =
        setTitleAndPicture(file, if (hasPicture) png() else null)

    private fun setTitleAndPicture(file: File, image: ByteArray?, album: String? = null) {
        val pictures = listOfNotNull(image?.let { Picture(it, "", "Front Cover", "image/png") })
        val tags = requireNotNull(LocalTagFile.readProperties(file)) + mapOf("TITLE" to listOf(file.name)) +
                (album?.let { mapOf("ALBUM" to listOf(it)) } ?: emptyMap())
        val saved = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).use {
            LocalTagFile.write(it, tags, pictures)
        }
        check(saved)
    }

    private fun png() = ByteArrayOutputStream().also {
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    /** Replaces the database with one that calls [onInsert] before each song insertion. */
    private fun observeSongInsertions(onInsert: (count: Int) -> Unit) {
        database.close()
        var count = 0
        database = MusicDatabase(
            Room.inMemoryDatabaseBuilder(context, InternalDatabase::class.java)
                .setQueryCallback(
                    { sql, _ -> if (sql.startsWith("INSERT") && "INTO `song` " in sql) onInsert(++count) },
                    Runnable::run,
                )
                .build()
        )
    }

    /** Two songs of one album, of which only the second has a picture, and a song of another album. */
    private fun songsOfTwoAlbums(secondAlbum: String = "Album"): Array<File> {
        val files = listOf("1.flac", "2.flac", "3.flac").map { copyAudio("a-before.flac", it) }
        setTitleAndPicture(files[0], null, "Album")
        setTitleAndPicture(files[1], png(), secondAlbum)
        setTitleAndPicture(files[2], null, "Other")
        return files.toTypedArray()
    }

    private fun artworkOf(file: File): String? {
        val song = database.allLocalDbSongs().single { it.song.localPath == file.absolutePath }
        return database.albumById(requireNotNull(song.song.albumId))?.thumbnailUrl
    }

    @Test
    fun scanAfterCanceledScanSelectsSongWithPicture() = runBlocking {
        observeSongInsertions { if (it == 2) LocalMediaScanner.scannerRequestCancel = true }
        val files = songsOfTwoAlbums()
        assertTrue(runCatching { quick(*files) }.exceptionOrNull() is ScannerAbortException)
        assertEquals(2, database.allLocalDbSongs().size)

        restartScanner()
        quick(*files)
        assertEquals(files[1].absolutePath, artworkOf(files[0]))
    }

    @Test
    fun scanAfterFailedScanSelectsSongWithPicture() = runBlocking {
        database.close()
        val room = Room.inMemoryDatabaseBuilder(context, InternalDatabase::class.java).build()
        database = MusicDatabase(room)
        room.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_third BEFORE INSERT ON song WHEN (SELECT COUNT(*) FROM song) = 2 " +
                    "BEGIN SELECT RAISE(ABORT, 'test'); END"
        )
        val files = songsOfTwoAlbums()
        assertTrue(runCatching { quick(*files) }.isFailure)
        assertEquals(2, database.allLocalDbSongs().size)
        room.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_third")

        restartScanner()
        quick(*files)
        assertEquals(files[1].absolutePath, artworkOf(files[0]))
    }

    @Test
    fun albumsLeftByCanceledScanUseSongWithPictureAfterMerge() = runBlocking {
        observeSongInsertions { if (it == 2) LocalMediaScanner.scannerRequestCancel = true }
        val files = songsOfTwoAlbums(secondAlbum = "ALBUM")
        assertTrue(runCatching { quick(*files) }.exceptionOrNull() is ScannerAbortException)
        assertEquals(2, database.allLocalAlbums().size)

        restartScanner()
        quick(*files)
        assertEquals(2, database.allLocalAlbums().size)
        assertEquals(files[1].absolutePath, artworkOf(files[0]))
    }

    @Test
    fun firstScanAfterAppUpdateFixesArtworkWithoutReplacingUsableOne() = runBlocking {
        val files = listOf("1.flac", "2.flac", "3.flac").map { copyAudio("a-before.flac", it) }
        files.forEachIndexed { index, file -> setTitleAndPicture(file, hasPicture = index >= 1) }
        quick(*files.toTypedArray())
        val albumId = database.allLocalAlbums().single().id

        for ((before, after) in listOf(files[0] to files[1], files[2] to files[2])) {
            database.awaitTransaction { updateAlbumThumbnail(albumId, before.absolutePath) }
            context.dataStore.edit { it.remove(LocalAlbumArtworkSelectedKey) }
            quick(*files.toTypedArray())
            assertEquals(after.absolutePath, albumArtwork())
            assertEquals(true, context.dataStore[LocalAlbumArtworkSelectedKey])
        }
    }

    @Test
    fun songWhosePictureCannotBeShownIsNotSelected() = runBlocking {
        val files = listOf("1.flac", "2.flac").map { copyAudio("a-before.flac", it) }
        setTitleAndPicture(files[0], byteArrayOf(1, 2, 3))
        setTitleAndPicture(files[1], png())
        quick(*files.toTypedArray())
        assertEquals(files[1].absolutePath, albumArtwork())
    }

    private suspend fun restartScanner() {
        LocalMediaScanner.destroyScanner(SCANNER_OWNER_LM)
        scanner = LocalMediaScanner.getScanner(context, SCANNER_OWNER_LM)
    }

    private fun albumArtwork() = database.allLocalAlbums().single().thumbnailUrl

    @Test
    fun fullScanKeepsAlbumArtworkFromSongWithPicture() = runBlocking {
        val files = listOf("1.flac", "2.flac", "3.flac").map { copyAudio("a-before.flac", it) }
        files.forEachIndexed { index, file -> setTitleAndPicture(file, hasPicture = index >= 1) }

        quick(*files.toTypedArray())
        assertEquals(files[1].absolutePath, albumArtwork())
        full(*files.toTypedArray())
        assertEquals(files[1].absolutePath, albumArtwork())
    }

    @Test
    fun quickScanSelectsSongWithPictureWhenArtworkSongIsRemoved() = runBlocking {
        val files = listOf("1.flac", "2.flac", "3.flac").map { copyAudio("a-before.flac", it) }
        files.forEachIndexed { index, file -> setTitleAndPicture(file, hasPicture = index != 1) }
        quick(*files.toTypedArray())
        assertEquals(files[0].absolutePath, albumArtwork())

        check(files[0].delete())
        quick(files[1], files[2])
        assertEquals(files[2].absolutePath, albumArtwork())
    }

    @Test
    fun albumInfoIsUpdatedWhenScanIsCanceledAfterRemovingSongs() = runBlocking {
        database.close()
        var cancelOnRemoval = false
        database = MusicDatabase(
            Room.inMemoryDatabaseBuilder(context, InternalDatabase::class.java)
                .setQueryCallback(
                    { sql, _ ->
                        if (cancelOnRemoval && sql.startsWith("DELETE FROM `song`")) {
                            LocalMediaScanner.scannerRequestCancel = true
                        }
                    },
                    Runnable::run,
                )
                .build()
        )
        val files = listOf("1.flac", "2.flac").map { copyAudio("a-before.flac", it) }
        files.forEach { setTitleAndPicture(it, hasPicture = true) }
        quick(*files.toTypedArray())
        assertEquals(2, database.allLocalAlbums().single().songCount)

        check(files[0].delete())
        cancelOnRemoval = true
        quick(files[1])

        assertTrue(LocalMediaScanner.scannerRequestCancel)
        assertEquals(1, database.allLocalAlbums().single().songCount)
        assertEquals(files[1].absolutePath, albumArtwork())
    }

    private fun copyAudio(asset: String, name: String): File = File(directory, name).also { file ->
        InstrumentationRegistry.getInstrumentation().context.assets.open("scanner/$asset").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        check(file.canRead() && file.length() > 0)
    }

    private fun uri(file: File): Uri {
        val storage = context.getSystemService(StorageManager::class.java)
        val root = requireNotNull(storage.primaryStorageVolume.directory)
        val documentId = "primary:${file.relativeTo(root).invariantSeparatorsPath}"
        val tree = DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:")
        // fileFromUri only decodes this URI; it does not ask DocumentsProvider to open it.
        // Access comes from the target app owning getExternalFilesDir(), not a synthetic SAF grant.
        return DocumentsContract.buildDocumentUriUsingTree(tree, documentId).also {
            assertEquals(file.canonicalFile, fileFromUri(context, it)?.canonicalFile)
        }
    }

    private suspend fun quick(vararg files: File) = scanner.quickSync(
        database, files.map(::uri), ScannerMatchCriteria.LEVEL_2, false, false,
    )

    private suspend fun full(vararg files: File, criteria: ScannerMatchCriteria = ScannerMatchCriteria.LEVEL_2) =
        scanner.fullSync(database, files.map(::uri), criteria, false, false)

    private fun assertTags(song: Song, title: String, artist: String, album: String) {
        assertEquals(title, song.song.title)
        assertEquals(listOf(artist), song.artists.map { it.name })
        assertEquals(album, song.song.albumName)
        assertEquals(album, song.album?.title)
        assertNotNull(song.song.albumId)
        assertEquals(song.song.albumId, song.album?.id)
    }

    private suspend fun assertAlbumArtists(song: Song, vararg artists: String) {
        val album = database.album(requireNotNull(song.song.albumId)).first()
        assertEquals(artists.toList(), album?.artists?.map { it.name })
    }
}
