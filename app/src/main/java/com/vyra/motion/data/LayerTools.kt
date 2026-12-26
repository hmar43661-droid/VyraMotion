package com.vyra.motion.data

import kotlin.math.max

/**
 * Ready-made ease curves for the curve editor, and the curve that matches each of the five simple easings.
 * The simple easings are exact cubic beziers (x² is cubic-bezier(1/3, 0, 2/3, 1/3), smoothstep is
 * cubic-bezier(1/3, 0, 2/3, 1)), so opening the editor on a key that uses "Ease in" shows the very same curve.
 */
object BezPresets {
    val LINEAR = Bez.of(0f, 0f, 1f, 1f)
    val EASE = Bez.of(1f / 3f, 0f, 2f / 3f, 1f)
    val SLOW_START = Bez.of(1f / 3f, 0f, 2f / 3f, 1f / 3f)
    val SLOW_END = Bez.of(1f / 3f, 2f / 3f, 2f / 3f, 1f)
    val SNAP = Bez.of(0.8f, 0f, 0.2f, 1f)
    val OVERSHOOT = Bez.of(0.34f, 1.56f, 0.64f, 1f)

    /** The curve that draws the same speed as [interp]; a custom curve is [bez] itself. Hold has no curve: it starts as linear. */
    fun forInterp(interp: Interp, bez: Bez): Bez = when (interp) {
        Interp.BEZIER -> bez
        Interp.EASE -> EASE
        Interp.EASE_IN -> SLOW_START
        Interp.EASE_OUT -> SLOW_END
        Interp.LINEAR, Interp.HOLD -> LINEAR
    }
}

/** What the curve editor works on: the curve of the segment that starts at the playhead. */
data class CurveTarget(val keyFrame: Long, val bez: Bez)

/**
 * The curve editor's side of [ClipEditor]. Kept apart so the editor file stays readable; the model does the work.
 */
object CurveEditor {

    /**
     * The curve of the segment the playhead is in: the key at or before the playhead must have a key after it
     * (the last key starts no segment, so there is nothing to shape). Null when the property has no such segment.
     */
    fun targetAt(clip: Clip, property: ClipProperty, timelineFrame: Long): CurveTarget? {
        val local = ClipEditor.localFrame(clip, timelineFrame)
        for (channel in property.channels) {
            val keys = clip.keysOf(channel)
            val index = keys.indexOfLast { it.frame <= local }
            if (index < 0 || index + 1 >= keys.size) continue
            val key = keys[index]
            return CurveTarget(key.frame, BezPresets.forInterp(key.interp, key.bez))
        }
        return null
    }

    /** Applies [bez] to the segment at the playhead (one undo step). False when there is no segment there. */
    fun apply(model: TimelineModel, clipId: Int, property: ClipProperty, timelineFrame: Long, bez: Bez): Boolean {
        val clip = model.clipById(clipId) ?: return false
        if (targetAt(clip, property, timelineFrame) == null) return false
        return model.setBezier(clipId, property.channels, ClipEditor.localFrame(clip, timelineFrame), bez)
    }
}

/** Names and sizes used when layers are added and linked. */
object LayerTools {

    /** What a layer is called in lists: its own name (Null 1, Camera 2) or the name of its picture. */
    fun nameOf(model: TimelineModel, clip: Clip): String =
        clip.name.ifEmpty { model.mediaById(clip.mediaId)?.name ?: "" }

    /**
     * How long a new Null object or camera is: the whole project, so it works wherever the playhead is
     * (at least as long as everything already on the timeline).
     */
    fun utilityLength(projectFrames: Long, model: TimelineModel): Long = max(1L, max(projectFrames, model.endFrame))

    /** One row of the "follow which layer?" list. [parentId] 0 is the "Nothing" row. */
    data class LinkChoice(val parentId: Int, val label: String, val current: Boolean)

    /**
     * The rows of the link list for [clipId]: first "nothing" (shown only while the layer follows something),
     * then every layer it may follow, the current parent marked. Empty when the layer cannot follow anything and
     * follows nothing. [noneLabel] is the words for the "nothing" row.
     */
    fun linkChoices(model: TimelineModel, clipId: Int, noneLabel: String): List<LinkChoice> {
        val clip = model.clipById(clipId) ?: return emptyList()
        val rows = ArrayList<LinkChoice>()
        if (clip.parentId != 0) rows.add(LinkChoice(0, noneLabel, false))
        val candidates = model.possibleParents(clipId)
        val names = candidates.map { nameOf(model, it) }
        // two layers with the same name (the same picture twice) are told apart by their lane ...
        val byLane = candidates.mapIndexed { index, candidate ->
            if (names.count { it == names[index] } > 1) names[index] + " #" + (candidate.track + 1) else names[index]
        }
        // ... and, still identical (the two halves of a split on one lane), by where each one starts
        val labels = candidates.mapIndexed { index, candidate ->
            if (byLane.count { it == byLane[index] } > 1) byLane[index] + " · " + startLabel(model, candidate) else byLane[index]
        }
        for ((index, candidate) in candidates.withIndex()) {
            rows.add(LinkChoice(candidate.id, labels[index], candidate.id == clip.parentId))
        }
        return rows
    }

    /** Where a layer starts, as seconds with one decimal ("12.5s"), for telling equal names apart. */
    private fun startLabel(model: TimelineModel, clip: Clip): String {
        val seconds = clip.startFrame.toDouble() * model.fpsDen / model.fpsNum
        return java.lang.String.format(java.util.Locale.US, "%.1fs", seconds)
    }

    /** The shutter angle the Motion blur tile switches on: the film standard. */
    const val DEFAULT_SHUTTER = 180f
}
