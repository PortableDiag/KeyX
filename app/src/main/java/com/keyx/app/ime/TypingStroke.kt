package com.keyx.app.ime

/**
 * Tap or swipe? A fast typist's thumb slides as it lifts, often by more than half a
 * key, and a slid tap read as a swipe types a whole guessed word and a space in the
 * middle of the word being tapped. So, as AOSP's keyboard does after fast typing, a
 * stroke that starts soon after the last tap must travel much further to become a
 * swipe; and a stroke that ends quickly having gone barely a key, or that a second
 * finger lands on, is a tap of the key it started on.
 */
object TypingStroke {
    /** A stroke this soon after the last tap is typing, unless it travels far. */
    const val FAST_TYPING_MS = 350L
    private const val SWIPE_START_KEYS = 0.6f
    private const val SWIPE_START_FAST_KEYS = 1.5f

    /** Short and quick: a slid tap, not a swiped word. */
    private const val TAP_MAX_MS = 180L
    private const val TAP_MAX_PATH_KEYS = 1.5f

    /** A second finger lands mid-stroke: a swipe this short was a tap. */
    private const val ROLL_MAX_PATH_KEYS = 2.0f

    fun startsSwipe(distance: Float, sinceLastTapMs: Long, keyUnit: Float): Boolean {
        val keys = if (sinceLastTapMs in 0 until FAST_TYPING_MS) SWIPE_START_FAST_KEYS else SWIPE_START_KEYS
        return distance > keyUnit * keys
    }

    fun endsAsTap(path: Float, durationMs: Long, keyUnit: Float): Boolean =
        durationMs < TAP_MAX_MS && path < keyUnit * TAP_MAX_PATH_KEYS

    fun rollsAsTap(path: Float, keyUnit: Float): Boolean = path < keyUnit * ROLL_MAX_PATH_KEYS
}
