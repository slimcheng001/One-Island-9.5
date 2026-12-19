package com.oneisland.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandPillGestureTest {
    private fun gesture() = IslandPillGesture(
        pillWidthPx = { 300f },
        touchSlopPx = 8f,
        tapMovePx = 10f,
        minSwipeThresholdPx = 28f,
        maxDragPx = 18f
    )

    @Test fun tapExpands() {
        val gesture = gesture()
        gesture.onDown(100f, 20f, 1_000L)
        assertEquals(IslandPillGesture.Effect.TAP, gesture.onUp(101f, 20f, 1_080L, cardCount = 3))
    }

    @Test fun shortHorizontalPullSpringsBackButStillCountsAsTap() {
        val gesture = gesture()
        gesture.onDown(100f, 20f, 1_000L)
        assertEquals(IslandPillGesture.Effect.DRAG, gesture.onMove(60f, 20f))
        assertTrue(gesture.dragOffsetPx < 0f)
        assertTrue(kotlin.math.abs(gesture.dragOffsetPx) < 18f)
        assertEquals(IslandPillGesture.Effect.SPRING_BACK_TAP, gesture.onUp(60f, 20f, 1_100L, cardCount = 3))
        assertEquals(0f, gesture.dragOffsetPx, 0f)
    }

    @Test fun swipeLeftMovesToNextActivityAboveThreshold() {
        val gesture = gesture()
        gesture.onDown(150f, 20f, 1_000L)
        gesture.onMove(30f, 20f)
        assertEquals(IslandPillGesture.Effect.SWAP_NEXT, gesture.onUp(30f, 20f, 1_100L, cardCount = 2))
    }

    @Test fun swipeRightMovesToPreviousActivityAboveThreshold() {
        val gesture = gesture()
        gesture.onDown(150f, 20f, 1_000L)
        gesture.onMove(280f, 20f)
        assertEquals(IslandPillGesture.Effect.SWAP_PREVIOUS, gesture.onUp(280f, 20f, 1_100L, cardCount = 2))
    }

    @Test fun longSwipeWithSingleActivityOnlySpringsBack() {
        val gesture = gesture()
        gesture.onDown(150f, 20f, 1_000L)
        gesture.onMove(0f, 20f)
        assertEquals(IslandPillGesture.Effect.SPRING_BACK, gesture.onUp(0f, 20f, 1_100L, cardCount = 1))
    }

    @Test fun verticalMovementNeverSwipes() {
        val gesture = gesture()
        gesture.onDown(100f, 20f, 1_000L)
        assertEquals(IslandPillGesture.Effect.NONE, gesture.onMove(100f, 60f))
        assertEquals(IslandPillGesture.Effect.NONE, gesture.onUp(100f, 60f, 1_100L, cardCount = 2))
    }

    @Test fun rubberBandIsCappedBeforeTheAsymptote() {
        assertEquals(0f, IslandPillGesture.cappedResistedOffset(0f, 18f), 0f)
        val offset = IslandPillGesture.cappedResistedOffset(10_000f, 18f)
        assertTrue(offset > 0f)
        assertTrue(offset < 18f)
    }
}
