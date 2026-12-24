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
    private lateinit var player: ExoPlayer

    @Before
    fun setUp() {
        context = instrumentation.targetContext
        file = File(context.cacheDir, "player-reload-${java.util.UUID.randomUUID()}.flac")
        copyAsset("playing.flac")
        onMain {
            player = ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.Builder().setMediaId(SONG_ID).setUri(Uri.fromFile(file)).build())
                volume = 0f
                prepare()
                play()
            }
        }
    }

    @After
    fun tearDown() {
        if (::player.isInitialized) onMain { player.release() }
        if (::file.isInitialized) file.delete()
    }

    @Test
    fun seekingAfterShorterTagsAndReloadKeepsPlaying() {
        waitUntil { player.isPlaying && player.currentPosition > 3500 }
        val sizeBefore = file.length()
        copyAsset("playing-short.flac")
        check(file.length() < sizeBefore) { "The tags did not get shorter" }
        val positionBefore = onMain { player.currentPosition }

        onMain { player.reloadIfCurrentSong(SONG_ID) }
        waitUntil { player.playbackState == Player.STATE_READY }
        val positionAfter = onMain { player.currentPosition }
        assertTrue("$positionBefore -> $positionAfter", positionAfter >= positionBefore)

        onMain { player.seekTo(0) }
        waitUntil { player.playerError != null || (player.isPlaying && player.currentPosition > 1000) }
        assertNull(onMain { player.playerError })
        assertEquals(Player.STATE_READY, onMain { player.playbackState })
    }

    private fun copyAsset(name: String) {
        instrumentation.context.assets.open("tagedit/$name").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
    }

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (!onMain(condition)) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out" }
            SystemClock.sleep(50)
        }
    }

    private companion object {
        const val SONG_ID = "song"
    }
}
