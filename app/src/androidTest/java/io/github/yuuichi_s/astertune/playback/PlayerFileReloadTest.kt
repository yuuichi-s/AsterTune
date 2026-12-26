package io.github.yuuichi_s.astertune.playback

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PlayerFileReloadTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var context: Context
    private lateinit var file: File
    private lateinit var nextFile: File
    private lateinit var player: ExoPlayer
    private lateinit var reloader: EditedFileReloader

    @Before
    fun setUp() {
        context = instrumentation.targetContext
        file = File(context.cacheDir, "player-reload-${java.util.UUID.randomUUID()}.flac")
        nextFile = File(context.cacheDir, "player-reload-${java.util.UUID.randomUUID()}.flac")
        copyAsset("playing.flac", file)
        copyAsset("playing.flac", nextFile)
        onMain {
            player = ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.Builder().setMediaId(SONG_ID).setUri(Uri.fromFile(file)).build())
                volume = 0f
                reloader = EditedFileReloader(this)
                addListener(reloader)
                prepare()
                play()
            }
        }
    }

    @After
    fun tearDown() {
        if (::player.isInitialized) onMain { player.release() }
        if (::file.isInitialized) file.delete()
        if (::nextFile.isInitialized) nextFile.delete()
    }

    @Test
    fun seekingAfterShorterTagsAndReloadKeepsPlaying() {
        waitUntil { player.isPlaying && player.currentPosition > 3500 }
        val sizeBefore = file.length()
        copyAsset("playing-short.flac", file)
        check(file.length() < sizeBefore) { "The tags did not get shorter" }
        val positionBefore = onMain { player.currentPosition }

        onMain { reloader.onFileWritten(SONG_ID) }
        waitUntil { player.playbackState == Player.STATE_READY }
        val positionAfter = onMain { player.currentPosition }
        assertTrue("$positionBefore -> $positionAfter", positionAfter >= positionBefore)

        onMain { player.seekTo(0) }
        waitUntil { player.playerError != null || (player.isPlaying && player.currentPosition > 1000) }
        assertNull(onMain { player.playerError })
        assertEquals(Player.STATE_READY, onMain { player.playbackState })
    }

    @Test
    fun nextSongEditedAfterItWasLoadedAheadKeepsPlaying() {
        onMain { player.addMediaItem(MediaItem.Builder().setMediaId(NEXT_SONG_ID).setUri(Uri.fromFile(nextFile)).build()) }
        waitUntil { player.isPlaying && player.totalBufferedDuration > player.duration - player.currentPosition + 1000 }
        copyAsset("playing-short.flac", nextFile)
        val states = ArrayList<Int>()
        onMain {
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    // Android 8 may buffer briefly when the song changes, even without an edit.
                    if (player.currentMediaItem?.mediaId == SONG_ID && player.currentPosition < player.duration - 500) {
                        states += playbackState
                    }
                }
            })
            reloader.onFileWritten(NEXT_SONG_ID)
            assertEquals(listOf(SONG_ID, NEXT_SONG_ID), List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId })
        }
        waitUntil(30_000) { player.currentMediaItem?.mediaId == NEXT_SONG_ID && player.currentPosition > 1500 }
        assertEquals("The current song was interrupted", emptyList<Int>(), onMain { states.toList() })

        assertSeekingToStartKeepsPlaying()
    }

    @Test
    fun endedSongPlaysAgainAfterEdit() {
        waitUntil { player.isPlaying }
        onMain { player.seekTo(player.duration - 500) }
        waitUntil { player.playbackState == Player.STATE_ENDED }
        copyAsset("playing-short.flac", file)
        var endings = 0
        onMain {
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) endings++
                }
            })
            reloader.onFileWritten(SONG_ID)
        }
        SystemClock.sleep(500)
        assertEquals(Player.STATE_ENDED, onMain { player.playbackState })

        assertSeekingToStartKeepsPlaying()
        assertEquals(0, onMain { endings })
    }

    private fun assertSeekingToStartKeepsPlaying() {
        onMain { player.seekTo(0) }
        waitUntil { player.playerError != null || (player.isPlaying && player.currentPosition in 1000..5000) }
        assertNull(onMain { player.playerError })
    }

    private fun copyAsset(name: String, file: File) {
        instrumentation.context.assets.open("tagedit/$name").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
    }

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    private fun waitUntil(timeoutMs: Long = 10_000, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (!onMain(condition)) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out" }
            SystemClock.sleep(50)
        }
    }

    private companion object {
        const val SONG_ID = "song"
        const val NEXT_SONG_ID = "next"
    }
}
