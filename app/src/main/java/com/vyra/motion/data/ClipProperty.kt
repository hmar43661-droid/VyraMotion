package com.vyra.motion.data

import java.util.Locale
import kotlin.math.roundToInt

/**
 * What the property strip under the timeline offers. One entry = one chip + one slider. Several entries can
 * drive the same [Channel] (turns and degrees are two sliders for one rotation), and one entry can drive two
 * channels (uniform scale writes both scale channels).
 *
 * Pure Kotlin (no Android) so the conversions are unit-tested. Labels live in ClipPanel.
 */
enum class ClipProperty(val channels: List<Channel>) {
    OPACITY(listOf(Channel.OPACITY)),
    POSITION_X(listOf(Channel.POS_X)),
    POSITION_Y(listOf(Channel.POS_Y)),

    /** Both scale channels together. */
    SCALE(listOf(Channel.SCALE_X, Channel.SCALE_Y)),
    WIDTH(listOf(Channel.SCALE_X)),
    HEIGHT(listOf(Channel.SCALE_Y)),

    /** Full turns of the rotation (the "3" in "3 × 15°"). */
    TURNS(listOf(Channel.ROTATION)),

    /** The part of the rotation below one turn (the "15" in "3 × 15°"). */
    DEGREES(listOf(Channel.ROTATION)),
    PIVOT_X(listOf(Channel.PIVOT_X)),
    PIVOT_Y(listOf(Channel.PIVOT_Y));

    /** Slider range in the property's display units (whole numbers). */
    fun min(projectWidth: Int, projectHeight: Int): Int = when (this) {
        OPACITY -> 0
        POSITION_X -> -projectWidth
        POSITION_Y -> -projectHeight
        SCALE, WIDTH, HEIGHT -> 0
        TURNS -> -MAX_TURNS
        DEGREES -> -359
        PIVOT_X, PIVOT_Y -> -100
    }

    fun max(projectWidth: Int, projectHeight: Int): Int = when (this) {
        OPACITY -> 100
        POSITION_X -> projectWidth
        POSITION_Y -> projectHeight
        SCALE, WIDTH, HEIGHT -> 400
        TURNS -> MAX_TURNS
        DEGREES -> 359
        PIVOT_X, PIVOT_Y -> 200
    }

    /** The value shown on the slider for the clip's values [p] (keyframes already applied). */
    fun read(p: ClipProps): Float = when (this) {
        OPACITY -> p.opacity * 100f
        POSITION_X -> p.posX
        POSITION_Y -> p.posY
        SCALE, WIDTH -> p.scaleX
        HEIGHT -> p.scaleY
        TURNS -> turnsOf(p.rotation).toFloat()
        DEGREES -> degreesOf(p.rotation)
        PIVOT_X -> p.pivotX * 100f
        PIVOT_Y -> p.pivotY * 100f
    }

    /** Which channel gets which value when the slider is moved to [display]; [current] is the clip's values now. */
    fun targets(display: Float, current: ClipProps): List<Pair<Channel, Float>> = when (this) {
        OPACITY -> listOf(Channel.OPACITY to display / 100f)
        POSITION_X -> listOf(Channel.POS_X to display)
        POSITION_Y -> listOf(Channel.POS_Y to display)
        SCALE -> listOf(Channel.SCALE_X to display, Channel.SCALE_Y to display)
        WIDTH -> listOf(Channel.SCALE_X to display)
        HEIGHT -> listOf(Channel.SCALE_Y to display)
        TURNS -> listOf(Channel.ROTATION to display.roundToInt() * 360f + degreesOf(current.rotation))
        DEGREES -> listOf(Channel.ROTATION to turnsOf(current.rotation) * 360f + display)
        PIVOT_X -> listOf(Channel.PIVOT_X to display / 100f)
        PIVOT_Y -> listOf(Channel.PIVOT_Y to display / 100f)
    }

    /** The text next to the slider. */
    fun format(p: ClipProps): String = when (this) {
        OPACITY -> String.format(Locale.US, "%d%%", read(p).roundToInt())
        POSITION_X, POSITION_Y -> String.format(Locale.US, "%d px", read(p).roundToInt())
        SCALE, WIDTH, HEIGHT -> String.format(Locale.US, "%d%%", read(p).roundToInt())
        TURNS, DEGREES -> String.format(Locale.US, "%d × %d°", turnsOf(p.rotation), degreesOf(p.rotation).roundToInt())
        PIVOT_X, PIVOT_Y -> String.format(Locale.US, "%.2f", read(p) / 100f)
    }

    companion object {
        const val MAX_TURNS = 10

        /** Whole turns in [totalDegrees], counted toward zero (-450° is -1 turn and -90°). */
        fun turnsOf(totalDegrees: Float): Int = (totalDegrees / 360f).toInt()

        /** What is left after the whole turns (same sign as the total). */
        fun degreesOf(totalDegrees: Float): Float = totalDegrees - turnsOf(totalDegrees) * 360f
    }
}

/** The order the "easing" button cycles through. */
internal val INTERP_CYCLE = listOf(Interp.LINEAR, Interp.EASE, Interp.EASE_IN, Interp.EASE_OUT, Interp.HOLD)

/**
 * What the buttons of the property strip do to the model. Frames given here are TIMELINE frames (the
 * playhead); they are converted to "frames since the clip started" in one place.
 */
object ClipEditor {

    fun localFrame(clip: Clip, timelineFrame: Long): Long = timelineFrame - clip.startFrame

    fun isInside(clip: Clip, timelineFrame: Long): Boolean = localFrame(clip, timelineFrame) in 0L until clip.durationFrames

    fun isAnimated(clip: Clip, property: ClipProperty): Boolean = property.channels.any { clip.isAnimated(it) }

    /** True when every channel of the property has a keyframe exactly at the playhead (the diamond is filled). */
    fun hasKeyHere(clip: Clip, property: ClipProperty, timelineFrame: Long): Boolean {
        val local = localFrame(clip, timelineFrame)
        return property.channels.all { c -> clip.keysOf(c).any { it.frame == local } }
    }

    /** The clip's values at the playhead, keyframes applied. */
    fun valuesAt(clip: Clip, timelineFrame: Long): ClipProps = clip.propsAt(localFrame(clip, timelineFrame).toDouble())

    /**
     * Moves the slider of [property] to [display]. Animated properties get a keyframe at the playhead (so the
     * playhead must be inside the clip, otherwise nothing changes and false is returned). Call
     * [TimelineModel.beginGesture] first so the whole drag is one undo step.
     */
    fun setValue(model: TimelineModel, clipId: Int, property: ClipProperty, display: Float, timelineFrame: Long): Boolean {
        val clip = model.clipById(clipId) ?: return false
        if (isAnimated(clip, property) && !isInside(clip, timelineFrame)) return false
        val local = localFrame(clip, timelineFrame)
        val current = clip.propsAt(local.toDouble())
        for ((channel, value) in property.targets(display, current)) {
            model.setChannelValue(clipId, channel, local, value, false)
        }
        return true
    }

    /** The stopwatch: starts animating the property at the playhead, or stops it (keeping the value shown now). */
    fun toggleStopwatch(model: TimelineModel, clipId: Int, property: ClipProperty, timelineFrame: Long): Boolean {
        val clip = model.clipById(clipId) ?: return false
        val local = localFrame(clip, timelineFrame)
        return if (isAnimated(clip, property)) {
            model.stopAnimation(clipId, property.channels, local)
        } else {
            model.startAnimation(clipId, property.channels, local)
        }
    }

    /** The diamond: a keyframe at the playhead on or off. */
    fun toggleKey(model: TimelineModel, clipId: Int, property: ClipProperty, timelineFrame: Long): Boolean {
        val clip = model.clipById(clipId) ?: return false
        return model.toggleKey(clipId, property.channels, localFrame(clip, timelineFrame))
    }

    /** The TIMELINE frame of the previous/next keyframe of the property, or null if there is none. */
    fun jumpTarget(model: TimelineModel, clipId: Int, property: ClipProperty, timelineFrame: Long, forward: Boolean): Long? {
        val clip = model.clipById(clipId) ?: return null
        val local = localFrame(clip, timelineFrame)
        val target = if (forward) {
            model.nextKeyFrame(clipId, property.channels, local)
        } else {
            model.previousKeyFrame(clipId, property.channels, local)
        }
        return target?.let { clip.startFrame + it }
    }

    /** How the value travels from the keyframe at/before the playhead to the next one, or null if not animated there. */
    fun interpAt(clip: Clip, property: ClipProperty, timelineFrame: Long): Interp? {
        val local = localFrame(clip, timelineFrame)
        for (channel in property.channels) {
            val key = clip.keysOf(channel).lastOrNull { it.frame <= local }
            if (key != null) return key.interp
        }
        return null
    }

    /** Switches the segment at the playhead to the next interpolation in the cycle. Returns the new one, or null. */
    fun cycleInterp(model: TimelineModel, clipId: Int, property: ClipProperty, timelineFrame: Long): Interp? {
        val clip = model.clipById(clipId) ?: return null
        val current = interpAt(clip, property, timelineFrame) ?: return null
        val next = INTERP_CYCLE[(INTERP_CYCLE.indexOf(current) + 1) % INTERP_CYCLE.size]
        return if (model.setInterp(clipId, property.channels, localFrame(clip, timelineFrame), next)) next else null
    }

    /** Reset button: no keyframes, default value. */
    fun reset(model: TimelineModel, clipId: Int, property: ClipProperty): Boolean = model.resetChannels(clipId, property.channels)
}
