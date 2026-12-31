package com.zionhuang.innertube.models

import kotlinx.serialization.Serializable

@Serializable
data class Badges(
    val musicInlineBadgeRenderer: MusicInlineBadgeRenderer?,
    val liveBadgeRenderer: LiveBadgeRenderer? = null,
) {
    @Serializable
    data class MusicInlineBadgeRenderer(
        val icon: Icon,
    )

    @Serializable
    class LiveBadgeRenderer
}

internal val List<Badges>?.isLive: Boolean
    get() = this?.any { it.liveBadgeRenderer != null } == true
