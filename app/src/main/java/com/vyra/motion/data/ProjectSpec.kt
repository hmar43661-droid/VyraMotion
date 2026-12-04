package com.vyra.motion.data

import android.content.Context
import android.content.Intent

/** The resolutions offered when creating a project (named by their short side, like YouTube does). */
enum class ResolutionPreset(val label: String, val shortSide: Int) {
    P720("720p", 720),
    P1080("1080p", 1080),
    P1440("1440p", 1440),
    P2160("4K", 2160)
}

enum class AspectPreset(val label: String) {
    LANDSCAPE("16:9"),
    PORTRAIT("9:16"),
    SQUARE("1:1"),
    TALL("4:5")
}

/**
 * Everything the New Project screen decides. It is handed to the editor inside an Intent.
 * (Saving projects to storage arrives in Phase 2 together with the real project format.)
 */
data class ProjectSpec(
    val name: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val durationSec: Int
) {
    val durationFrames: Long
        get() = durationSec.toLong() * fps

    fun toIntent(context: Context, target: Class<*>): Intent =
        Intent(context, target)
            .putExtra(EXTRA_NAME, name)
            .putExtra(EXTRA_WIDTH, width)
            .putExtra(EXTRA_HEIGHT, height)
            .putExtra(EXTRA_FPS, fps)
            .putExtra(EXTRA_DURATION_SEC, durationSec)

    companion object {
        private const val EXTRA_NAME = "vyra.project.name"
        private const val EXTRA_WIDTH = "vyra.project.width"
        private const val EXTRA_HEIGHT = "vyra.project.height"
        private const val EXTRA_FPS = "vyra.project.fps"
        private const val EXTRA_DURATION_SEC = "vyra.project.durationSec"

        /** Pixel size for a resolution + aspect ratio. Both sides are always even (video encoders need that). */
        fun dimensions(resolution: ResolutionPreset, aspect: AspectPreset): Pair<Int, Int> {
            val shortSide = resolution.shortSide
            val longSide = even(shortSide * 16 / 9)
            return when (aspect) {
                AspectPreset.LANDSCAPE -> Pair(longSide, shortSide)
                AspectPreset.PORTRAIT -> Pair(shortSide, longSide)
                AspectPreset.SQUARE -> Pair(shortSide, shortSide)
                AspectPreset.TALL -> Pair(shortSide, even(shortSide * 5 / 4))
            }
        }

        private fun even(value: Int): Int = value - (value % 2)

        fun fromIntent(intent: Intent): ProjectSpec? {
            val width = intent.getIntExtra(EXTRA_WIDTH, 0)
            val height = intent.getIntExtra(EXTRA_HEIGHT, 0)
            val fps = intent.getIntExtra(EXTRA_FPS, 0)
            val seconds = intent.getIntExtra(EXTRA_DURATION_SEC, 0)
            if (width <= 0 || height <= 0 || fps <= 0 || seconds <= 0) return null
            val name = intent.getStringExtra(EXTRA_NAME) ?: "Untitled Project"
            return ProjectSpec(name, width, height, fps, seconds)
        }
    }
}
