package io.github.yuuichi_s.astertune.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LocalArtworkRevisionsTest {
    @Test
    fun `each artwork change gives a new URL that leads back to the same file`() {
        val path = "/storage/emulated/0/Music/#1 Who? 100%.flac"
        assertEquals(path, LocalArtworkRevisions.addTo(path))

        LocalArtworkRevisions.increase(path)
        val first = LocalArtworkRevisions.addTo(path)
        LocalArtworkRevisions.increase(path)
        val second = LocalArtworkRevisions.addTo(path)

        assertNotEquals(path, first)
        assertNotEquals(first, second)
        assertEquals(path, LocalArtworkRevisions.removeFrom(first))
        assertEquals(path, LocalArtworkRevisions.removeFrom(second))
        assertEquals(path, LocalArtworkRevisions.removeFrom(path))
    }

    @Test
    fun `artwork URLs of other songs stay the same`() {
        LocalArtworkRevisions.increase("/storage/emulated/0/Music/changed.mp3")

        for (url in listOf("/storage/emulated/0/Music/other.mp3", "https://example.com/image=w544-h544")) {
            assertEquals(url, LocalArtworkRevisions.addTo(url))
            assertEquals(url, LocalArtworkRevisions.removeFrom(url))
        }
    }
}
