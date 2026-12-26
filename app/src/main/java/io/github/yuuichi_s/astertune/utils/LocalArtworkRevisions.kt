/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.utils

import androidx.compose.runtime.mutableStateMapOf

/**
 * Tracks artwork revisions for local audio files.
 *
 * Coil and Media3 requests include the revision so they can distinguish
 * artwork requests for the same file after an edit. The revision increases
 * even if the write fails, since the file may have changed.
 */
object LocalArtworkRevisions {
    private const val MARKER = "#astertune-artwork-"

    private val revisions = mutableStateMapOf<String, Int>()

    fun of(path: String?): Int = path?.let { revisions[it] } ?: 0

    @Synchronized
    fun increase(path: String) {
        revisions[path] = of(path) + 1
    }

    /** Appends the revision to [url] if one is recorded for that path. */
    fun addTo(url: String): String = when (val revision = of(url)) {
        0 -> url
        else -> "$url$MARKER$revision"
    }

    /** Removes the revision suffix only if the file has a recorded revision. */
    fun removeFrom(url: String): String {
        val path = url.substringBeforeLast(MARKER)
        val isRevision = url.substringAfterLast(MARKER, "").toIntOrNull() != null
        return if (isRevision && of(path) > 0) path else url
    }
}
