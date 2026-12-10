package com.zionhuang.innertube.models

/** The outcome of adding one video to a playlist. */
sealed interface PlaylistAddResult {
    /** [setVideoId] identifies the new playlist entry. */
    data class Added(val setVideoId: String) : PlaylistAddResult

    object Rejected : PlaylistAddResult
}
