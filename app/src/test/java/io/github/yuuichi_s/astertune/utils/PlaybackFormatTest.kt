package io.github.yuuichi_s.astertune.utils

import com.zionhuang.innertube.models.response.PlayerResponse
import io.github.yuuichi_s.astertune.constants.AudioQuality
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackFormatTest {

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private fun audio(itag: Int, bitrate: Int) =
        """{"itag": $itag, "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": $bitrate, "contentLength": "1000", "quality": "tiny"}"""

    private fun response(vararg formats: String): PlayerResponse =
        json.decodeFromString(
            PlayerResponse.serializer(),
            """
            {
                "responseContext": {},
                "playabilityStatus": {"status": "OK"},
                "streamingData": {"adaptiveFormats": [${formats.joinToString()}], "expiresInSeconds": "21540"},
                "videoDetails": {"videoId": "v"}
            }
            """,
        )

    private fun selectedItag(response: PlayerResponse, quality: AudioQuality) =
        YTPlayerUtils.findFormat(response, quality) { false }?.itag

    @Test
    fun `the requested quality is selected for a regular song`() {
        val song = response(audio(139, 48_000), audio(140, 128_000))

        assertEquals(140, selectedItag(song, AudioQuality.HIGH))
        assertEquals(139, selectedItag(song, AudioQuality.LOW))
    }
}
