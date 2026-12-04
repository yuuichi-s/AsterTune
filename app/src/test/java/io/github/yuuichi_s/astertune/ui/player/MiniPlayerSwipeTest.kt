package io.github.yuuichi_s.astertune.ui.player

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Thresholds of [resolveMiniPlayerSwipeDirection] and the target guard [canSeekToMiniPlayerSwipeTarget].
 *
 * Every value is a pixel value at a density of 1.
 */
class MiniPlayerSwipeTest {

    private fun resolve(
        distancePx: Float,
        velocityPxPerSecond: Float,
    ) = resolveMiniPlayerSwipeDirection(
        distancePx = distancePx,
        velocityPxPerSecond = velocityPxPerSecond,
        normalDistanceThresholdPx = 64f,
        minimumFlingDistancePx = 24f,
        velocityThresholdPxPerSecond = 1000f,
    )

    @Test
    fun leftBeyondDistanceThreshold_isNext() {
        assertEquals(MiniPlayerSwipeDirection.NEXT, resolve(distancePx = -120f, velocityPxPerSecond = 0f))
    }

    @Test
    fun rightBeyondDistanceThreshold_isPrevious() {
        assertEquals(MiniPlayerSwipeDirection.PREVIOUS, resolve(distancePx = 120f, velocityPxPerSecond = 0f))
    }

    @Test
    fun exactlyDistanceThreshold_completes() {
        assertEquals(MiniPlayerSwipeDirection.NEXT, resolve(distancePx = -64f, velocityPxPerSecond = 0f))
        assertEquals(MiniPlayerSwipeDirection.PREVIOUS, resolve(distancePx = 64f, velocityPxPerSecond = 0f))
    }

    @Test
    fun shortSlowDrag_doesNotComplete() {
        assertNull(resolve(distancePx = -63f, velocityPxPerSecond = -100f))
    }

    @Test
    fun zeroDistance_doesNotComplete() {
        assertNull(resolve(distancePx = 0f, velocityPxPerSecond = -5000f))
    }

    @Test
    fun flingShorterThanMinimumDistance_doesNotComplete() {
        assertNull(resolve(distancePx = -23f, velocityPxPerSecond = -5000f))
    }

    @Test
    fun flingAtMinimumDistanceAndVelocity_completes() {
        assertEquals(MiniPlayerSwipeDirection.NEXT, resolve(distancePx = -24f, velocityPxPerSecond = -1000f))
        assertEquals(MiniPlayerSwipeDirection.PREVIOUS, resolve(distancePx = 24f, velocityPxPerSecond = 1000f))
    }

    @Test
    fun flingBelowVelocityThreshold_doesNotComplete() {
        assertNull(resolve(distancePx = -30f, velocityPxPerSecond = -999f))
    }

    @Test
    fun flingWithOppositeVelocity_doesNotComplete() {
        assertNull(resolve(distancePx = -30f, velocityPxPerSecond = 5000f))
        assertNull(resolve(distancePx = 30f, velocityPxPerSecond = -5000f))
    }

    @Test
    fun longDragWithOppositeVelocity_completesByDistance() {
        assertEquals(MiniPlayerSwipeDirection.NEXT, resolve(distancePx = -80f, velocityPxPerSecond = 5000f))
    }

    @Test
    fun unsetTargetIndex_cannotSeek() {
        assertFalse(canSeekToMiniPlayerSwipeTarget(targetIndex = C.INDEX_UNSET, currentIndex = 0))
    }

    @Test
    fun targetIndexEqualToCurrent_cannotSeek() {
        assertFalse(canSeekToMiniPlayerSwipeTarget(targetIndex = 2, currentIndex = 2))
    }

    @Test
    fun differentTargetIndex_canSeek() {
        assertTrue(canSeekToMiniPlayerSwipeTarget(targetIndex = 3, currentIndex = 2))
        assertTrue(canSeekToMiniPlayerSwipeTarget(targetIndex = 0, currentIndex = 4))
    }
}
