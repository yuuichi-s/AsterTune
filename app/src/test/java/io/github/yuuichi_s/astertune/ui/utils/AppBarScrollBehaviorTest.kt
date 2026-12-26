package io.github.yuuichi_s.astertune.ui.utils

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalMaterial3Api::class)
class AppBarScrollBehaviorTest {

    @Test
    fun hiddenBar_staysHidden_whenLimitChanges() {
        val state = TopAppBarState(-150f, -150f, 0f)

        state.updateHeightOffsetLimit(-200f)

        assertEquals(-200f, state.heightOffset)
    }

    @Test
    fun partlyShownBar_keepsItsOffset_whenLimitChanges() {
        val state = TopAppBarState(-200f, -50f, 0f)

        state.updateHeightOffsetLimit(-150f)

        assertEquals(-50f, state.heightOffset)
    }

    @Test
    fun pullingDownContentThatCannotScroll_revealsBar() {
        val state = TopAppBarState(-200f, -100f, 0f)

        postScroll(state, consumedY = 0f, availableY = 30f)

        assertEquals(-70f, state.heightOffset)
    }

    @Test
    fun noMovement_leavesBarInPlace() {
        val state = TopAppBarState(-200f, -100f, 0f)

        postScroll(state, consumedY = 0f, availableY = 0f)

        assertEquals(-100f, state.heightOffset)
    }

    private fun postScroll(state: TopAppBarState, consumedY: Float, availableY: Float) {
        AppBarScrollBehavior(state = state, snapAnimationSpec = null, flingAnimationSpec = null)
            .nestedScrollConnection
            .onPostScroll(Offset(0f, consumedY), Offset(0f, availableY), NestedScrollSource.UserInput)
    }
}
