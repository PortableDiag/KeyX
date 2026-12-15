package com.keyx.app

import com.keyx.app.ime.TypingStroke
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TypingStrokeTest {
    private val kw = 100f

    @Test
    fun aSlidTapWhileTypingFastIsNoSwipe() {
        // 0.9 key of slide, 120 ms after the last letter: typing.
        assertFalse(TypingStroke.startsSwipe(90f, 120, kw))
        // The same slide from rest starts a swipe, as before.
        assertTrue(TypingStroke.startsSwipe(90f, 2_000, kw))
    }

    @Test
    fun aLongStrokeIsASwipeEvenRightAfterTyping() {
        assertTrue(TypingStroke.startsSwipe(160f, 120, kw))
    }

    @Test
    fun aQuickShortStrokeEndsAsATap() {
        assertTrue(TypingStroke.endsAsTap(80f, 90, kw))
        assertFalse(TypingStroke.endsAsTap(80f, 400, kw)) // a slow two-letter swipe
        assertFalse(TypingStroke.endsAsTap(300f, 90, kw)) // a fast long swipe
    }

    @Test
    fun aSecondFingerOnAShortStrokeMakesItATap() {
        assertTrue(TypingStroke.rollsAsTap(120f, kw))
        assertFalse(TypingStroke.rollsAsTap(400f, kw))
    }
}
