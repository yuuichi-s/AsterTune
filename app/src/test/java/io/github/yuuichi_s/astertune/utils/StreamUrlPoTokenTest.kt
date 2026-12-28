package io.github.yuuichi_s.astertune.utils

import com.zionhuang.innertube.models.YouTubeClient
import io.github.yuuichi_s.astertune.utils.potoken.PoTokenResult
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamUrlPoTokenTest {

    private val tokens = PoTokenResult(
        visitorData = "VISITOR",
        playerRequestPoToken = "VIDEO_TOKEN",
        streamingDataPoToken = "SESSION_TOKEN",
    )

    @Test
    fun `WEB_REMIX stream urls carry the video-bound token`() {
        assertEquals("VIDEO_TOKEN", YTPlayerUtils.streamUrlPoToken(YouTubeClient.WEB_REMIX, tokens))
    }
}
