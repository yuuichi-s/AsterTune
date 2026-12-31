package com.zionhuang.innertube

import com.zionhuang.innertube.models.MusicCardShelfRenderer
import com.zionhuang.innertube.models.MusicResponsiveListItemRenderer
import com.zionhuang.innertube.pages.SearchPage
import com.zionhuang.innertube.pages.SearchSummaryPage
import kotlinx.serialization.json.Json
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LiveSearchResultsHiddenTest {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    private val liveBadge = """[{"liveBadgeRenderer": {"label": {"runs": [{"text": "Live"}]}}}]"""
    private val thumbnail =
        """{"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "u", "width": 1, "height": 1}]}}}"""

    private fun column(text: String) =
        """{"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "$text"}]}}}"""

    private fun row(title: String, isLive: Boolean) = json.decodeFromString(
        MusicResponsiveListItemRenderer.serializer(),
        """
        {
            "flexColumns": [${column(title)}, ${column("Channel")}],
            "thumbnail": $thumbnail,
            "playlistItemData": {"videoId": "v"}
            ${if (isLive) """, "badges": $liveBadge""" else ""}
        }
        """,
    )

    private fun topResult(isLive: Boolean) = json.decodeFromString(
        MusicCardShelfRenderer.serializer(),
        """
        {
            "title": {"runs": [{"text": "Radio"}]},
            "subtitle": {"runs": [{"text": "Channel"}]},
            "thumbnail": $thumbnail,
            "buttons": [],
            "onTap": {"watchEndpoint": {"videoId": "v"}}
            ${if (isLive) """, "subtitleBadges": $liveBadge""" else ""}
        }
        """,
    )

    @Test
    fun onlyLiveStreamsAreLeftOut() {
        val live = row("Radio", isLive = true)
        assertNull(SearchPage.toYTItem(live))
        assertNull(SearchSummaryPage.fromMusicResponsiveListItemRenderer(live))
        assertNull(SearchSummaryPage.fromMusicCardShelfRenderer(topResult(isLive = true)))

        val video = row("Radio", isLive = false)
        assertNotNull(SearchPage.toYTItem(video))
        assertNotNull(SearchSummaryPage.fromMusicResponsiveListItemRenderer(video))
        assertNotNull(SearchSummaryPage.fromMusicCardShelfRenderer(topResult(isLive = false)))
    }
}
