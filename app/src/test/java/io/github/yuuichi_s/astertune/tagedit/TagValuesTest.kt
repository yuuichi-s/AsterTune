package io.github.yuuichi_s.astertune.tagedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class TagValuesTest {

    @Test
    fun numberIsReadBeforeSlash() {
        assertEquals(3, TagValues.number("3/12"))
        assertEquals(3, TagValues.number("3"))
        assertEquals(3, TagValues.number(" 3 / 12"))
    }

    @Test
    fun unreadableNumberIsNull() {
        assertNull(TagValues.number(""))
        assertNull(TagValues.number("A/12"))
    }

    @Test
    fun yearOnlyGivesYear() {
        assertEquals(TagValues.ReleaseDate(2024, null), TagValues.releaseDate(listOf("2024")))
    }

    @Test
    fun fullDateGivesDateAndYear() {
        assertEquals(
            TagValues.ReleaseDate(2024, LocalDate.of(2024, 3, 15).atStartOfDay()),
            TagValues.releaseDate(listOf("2024-03-15"))
        )
    }

    @Test
    fun invalidDatesGiveNothing() {
        assertEquals(TagValues.ReleaseDate(null, null), TagValues.releaseDate(listOf("2024-02-30")))
        assertEquals(TagValues.ReleaseDate(null, null), TagValues.releaseDate(listOf("2024/03/15")))
    }

    @Test
    fun firstReadableValueWinsForEach() {
        assertEquals(
            TagValues.ReleaseDate(2023, LocalDate.of(2024, 3, 15).atStartOfDay()),
            TagValues.releaseDate(listOf("2023", "2024-03-15"))
        )
        assertEquals(
            TagValues.ReleaseDate(2024, LocalDate.of(2024, 3, 15).atStartOfDay()),
            TagValues.releaseDate(listOf("invalid", "2024-03-15", "2022", "2025-01-01"))
        )
    }
}
