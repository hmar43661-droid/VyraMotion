package com.vyra.motion.data

/**
 * How many moments of a frame the motion blur looks at, while playing and while paused. More moments = smoother
 * streaks and more GPU work. The engine never goes above 32. Playing is cheaper than paused so playback keeps its speed.
 */
enum class BlurQuality(val playingSamples: Int, val stillSamples: Int) {
    FAST(6, 16),
    BALANCED(12, 32),
    BEST(24, 32);

    companion object {
        val DEFAULT = BALANCED

        /** The saved number back to a quality; anything unknown becomes the default. */
        fun fromIndex(index: Int): BlurQuality = values().getOrNull(index) ?: DEFAULT
    }
}
