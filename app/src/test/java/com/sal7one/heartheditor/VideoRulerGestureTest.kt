package com.sal7one.heartheditor

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoRulerGestureTest {
    @Test
    fun verticalDragIsGivenBackToPortraitScrollerAndHorizontalDragScrubs() {
        assertEquals(RulerGestureIntent.WAIT, rulerGestureIntent(2f, 3f, 0f, 1, 8f))
        assertEquals(RulerGestureIntent.SCROLL, rulerGestureIntent(3f, -20f, 0f, 1, 8f))
        assertEquals(RulerGestureIntent.SCRUB, rulerGestureIntent(-20f, 3f, 0f, 1, 8f))
    }

    @Test
    fun realTwoFingerPinchCanCaptureButSingleFingerCannotPretendToPinch() {
        assertEquals(RulerGestureIntent.SCRUB, rulerGestureIntent(0f, 20f, 12f, 2, 8f))
        assertEquals(RulerGestureIntent.SCROLL, rulerGestureIntent(0f, 20f, 12f, 1, 8f))
    }
}
