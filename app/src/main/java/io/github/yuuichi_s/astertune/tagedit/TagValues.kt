/*
 * Copyright (C) 2026 AsterTune Project
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * For any other attributions, refer to the git commit history
 */

package io.github.yuuichi_s.astertune.tagedit

import java.lang.Integer.parseInt
import java.time.LocalDate
import java.time.LocalDateTime

/** Shared rules for parsing tags and matching names in the local music library. */
object TagValues {

    /** The number before "/" in a TRACKNUMBER or DISCNUMBER value, such as 3 for "3/12". */
    fun number(value: String): Int? = try {
        parseInt(value.substringBefore('/').trim())
    } catch (e: NumberFormatException) {
        null
    }

    data class ReleaseDate(val year: Int?, val date: LocalDateTime?)

    /**
     * Parses the first valid year and full date independently.
     *
     * For example, `2023` followed by `2024-03-15` keeps 2023 as the year.
     */
    fun releaseDate(values: List<String>): ReleaseDate {
        var year: Int? = null
        var date: LocalDateTime? = null
        for (value in values) {
            val parsed = try {
                LocalDate.parse(value.trim())
            } catch (e: Exception) {
                null
            }
            if (parsed != null) {
                if (date == null) date = parsed.atStartOfDay()
                if (year == null) year = parsed.year
            } else if (year == null) {
                year = try {
                    parseInt(value.trim())
                } catch (e: NumberFormatException) {
                    null
                }
            }
        }
        return ReleaseDate(year, date)
    }

    fun splitGenres(text: String): List<String> = text.split(';').map { it.trim() }.filter { it.isNotEmpty() }

    /** A comparison key for local artist, album, and genre names. */
    fun localNameKey(name: String): String = name.lowercase()
}
