package com.vyra.motion.data

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What the "Move & Transform" and "Opacity" screens work with. A tool is a group of properties that are
 * edited together and animated together: one stopwatch, one diamond, one easing for the whole group.
 *
 * Pure Kotlin (no Android) so everything here is unit-tested. Labels and drawing live in the UI classes.
 */
enum class TransformTool(val fields: List<ClipProperty>, val surface: Surface, val ruler: RulerSpec?) {
    /** Position X and Y (project pixels). */
    MOVE(listOf(ClipProperty.POSITION_X, ClipProperty.POSITION_Y), Surface.PAD, null),

    /** Width and Height (percent), optionally linked. */
    SCALE(listOf(ClipProperty.WIDTH, ClipProperty.HEIGHT), Surface.RULER, RulerSpec(1.5f, 5, 4)),

    /** Turns and degrees of one rotation. */
    ROTATE(listOf(ClipProperty.TURNS, ClipProperty.DEGREES), Surface.DIAL, null),

    /** Pivot X and Y (percent of the picture). */
    PIVOT(listOf(ClipProperty.PIVOT_X, ClipProperty.PIVOT_Y), Surface.PAD, null),

    /** Opacity (percent). */
    OPACITY(listOf(ClipProperty.OPACITY), Surface.RULER, RulerSpec(3f, 5, 2));

    /** The engine channels the tool writes, each once. */
    val channels: List<Channel> = fields.flatMap { it.channels }.distinct()

    /** The kind of touch area the tool shows. */
    enum class Surface { PAD, RULER, DIAL }
}

/** Ruler look and feel: [dpPerUnit] of finger travel per unit, a tick every [stepUnits], a long tick every [majorEvery] ticks. */
data class RulerSpec(val dpPerUnit: Float, val stepUnits: Int, val majorEvery: Int)

/**
 * What the buttons of the Move & Transform screen do to the model. Frames are TIMELINE frames (the playhead);
 * the same rules as [ClipEditor] (which does the same for one property): animated properties are written as a
 * keyframe at the playhead and refuse (false) outside the clip.
 */
object ToolEditor {

    fun isAnimated(clip: Clip, tool: TransformTool): Boolean = tool.channels.any { clip.isAnimated(it) }

    fun hasKeyHere(clip: Clip, tool: TransformTool, timelineFrame: Long): Boolean {
        val local = ClipEditor.localFrame(clip, timelineFrame)
        return tool.channels.all { c -> clip.keysOf(c).any { it.frame == local } }
    }

    /** Writes [targets] (channel, engine-unit value) at the playhead. Call [TimelineModel.beginGesture] first. */
    fun apply(model: TimelineModel, clipId: Int, targets: List<Pair<Channel, Float>>, timelineFrame: Long): Boolean {
        val clip = model.clipById(clipId) ?: return false
        if (targets.any { clip.isAnimated(it.first) } && !ClipEditor.isInside(clip, timelineFrame)) return false
        val local = ClipEditor.localFrame(clip, timelineFrame)
        for ((channel, value) in targets) model.setChannelValue(clipId, channel, local, value, false)
        return true
    }

    fun toggleStopwatch(model: TimelineModel, clipId: Int, tool: TransformTool, timelineFrame: Long): Boolean {
        val clip = model.clipById(clipId) ?: return false
        val local = ClipEditor.localFrame(clip, timelineFrame)
        return if (isAnimated(clip, tool)) {
            model.stopAnimation(clipId, tool.channels, local)
        } else {
            model.startAnimation(clipId, tool.channels, local)
        }
    }

    fun toggleKey(model: TimelineModel, clipId: Int, tool: TransformTool, timelineFrame: Long): Boolean {
        val clip = model.clipById(clipId) ?: return false
        return model.toggleKey(clipId, tool.channels, ClipEditor.localFrame(clip, timelineFrame))
    }

    /** The TIMELINE frame of the previous/next keyframe of any channel of the tool, or null. */
    fun jumpTarget(model: TimelineModel, clipId: Int, tool: TransformTool, timelineFrame: Long, forward: Boolean): Long? {
        val clip = model.clipById(clipId) ?: return null
        val local = ClipEditor.localFrame(clip, timelineFrame)
        val target = if (forward) {
            model.nextKeyFrame(clipId, tool.channels, local)
        } else {
            model.previousKeyFrame(clipId, tool.channels, local)
        }
        return target?.let { clip.startFrame + it }
    }

    fun interpAt(clip: Clip, tool: TransformTool, timelineFrame: Long): Interp? {
        val local = ClipEditor.localFrame(clip, timelineFrame)
        for (channel in tool.channels) {
            val key = clip.keysOf(channel).lastOrNull { it.frame <= local }
            if (key != null) return key.interp
        }
        return null
    }

    fun cycleInterp(model: TimelineModel, clipId: Int, tool: TransformTool, timelineFrame: Long): Interp? {
        val clip = model.clipById(clipId) ?: return null
        val current = interpAt(clip, tool, timelineFrame) ?: return null
        val next = INTERP_CYCLE[(INTERP_CYCLE.indexOf(current) + 1) % INTERP_CYCLE.size]
        return if (model.setInterp(clipId, tool.channels, ClipEditor.localFrame(clip, timelineFrame), next)) next else null
    }

    fun reset(model: TimelineModel, clipId: Int, tool: TransformTool): Boolean = model.resetChannels(clipId, tool.channels)

    // ------------------------------------------------------------------ what a touch means

    /** Move pad: the picture is [dx], [dy] project pixels away from where it was when the finger went down. */
    fun moveFrom(start: ClipProps, dx: Float, dy: Float): List<Pair<Channel, Float>> =
        listOf(Channel.POS_X to start.posX + dx, Channel.POS_Y to start.posY + dy)

    /** Pivot pad: the pivot is [dxPercent], [dyPercent] (of the picture) away from where it was. */
    fun pivotFrom(start: ClipProps, dxPercent: Float, dyPercent: Float): List<Pair<Channel, Float>> =
        listOf(Channel.PIVOT_X to start.pivotX + dxPercent / 100f, Channel.PIVOT_Y to start.pivotY + dyPercent / 100f)

    /** Dial: the whole rotation in degrees (turns included). */
    fun rotateTo(totalDegrees: Float): List<Pair<Channel, Float>> = listOf(Channel.ROTATION to totalDegrees)

    /** Opacity ruler or keypad: [percent] 0..100. */
    fun opacityTo(percent: Float): List<Pair<Channel, Float>> = listOf(Channel.OPACITY to percent / 100f)

    /**
     * Width or Height set to [value] percent. When [linked] the other side keeps the ratio it had in [start]
     * (so a whole drag scales from one fixed starting shape and nothing drifts); when the starting side is 0
     * there is no ratio and both become [value].
     */
    fun scaleTo(field: ClipProperty, value: Float, start: ClipProps, linked: Boolean): List<Pair<Channel, Float>> {
        val v = Channel.SCALE_X.clamp(value)
        if (!linked) {
            return when (field) {
                ClipProperty.HEIGHT -> listOf(Channel.SCALE_Y to v)
                else -> listOf(Channel.SCALE_X to v)
            }
        }
        val changedStart = if (field == ClipProperty.HEIGHT) start.scaleY else start.scaleX
        val otherStart = if (field == ClipProperty.HEIGHT) start.scaleX else start.scaleY
        val other = if (changedStart <= 0f) v else Channel.SCALE_X.clamp(otherStart * (v / changedStart))
        return if (field == ClipProperty.HEIGHT) {
            listOf(Channel.SCALE_X to other, Channel.SCALE_Y to v)
        } else {
            listOf(Channel.SCALE_X to v, Channel.SCALE_Y to other)
        }
    }

    /** A number typed on the keypad for [property] (display units) -> what to write. */
    fun fromKeypad(property: ClipProperty, value: Float, current: ClipProps, linked: Boolean): List<Pair<Channel, Float>> = when (property) {
        ClipProperty.WIDTH, ClipProperty.HEIGHT -> scaleTo(property, value, current, linked)
        else -> property.targets(value, current)
    }
}

/** How the numbers of the Move & Transform screen are written and read (display units, see [ClipProperty]). */
object FieldFormat {

    /** The number in its box: percent signs and degree marks included, no "px". */
    fun text(property: ClipProperty, p: ClipProps): String {
        val v = property.read(p)
        return when (property) {
            ClipProperty.OPACITY, ClipProperty.SCALE, ClipProperty.WIDTH, ClipProperty.HEIGHT,
            ClipProperty.PIVOT_X, ClipProperty.PIVOT_Y -> String.format(Locale.US, "%d%%", v.roundToInt())
            ClipProperty.DEGREES -> String.format(Locale.US, "%d°", v.roundToInt())
            else -> String.format(Locale.US, "%d", v.roundToInt())
        }
    }

    /** What the keypad starts with: the plain number, one decimal only when it matters. */
    fun entry(property: ClipProperty, p: ClipProps): String = plain(property.read(p))

    fun plain(v: Float): String {
        val rounded = (v * 10f).roundToInt() / 10f
        return if (abs(rounded - rounded.roundToInt()) < 1e-4f) rounded.roundToInt().toString() else String.format(Locale.US, "%.1f", rounded)
    }
}
