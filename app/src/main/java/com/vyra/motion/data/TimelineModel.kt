package com.vyra.motion.data

import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToLong

enum class MediaKind(val token: String) { IMAGE("image"), VIDEO("video") }

/**
 * What a layer is. A picture layer shows media; a Null object is an invisible layer that other layers
 * follow (move it and its children move with it); a Camera is the point of view of the 3D layers.
 * [token] is the text of the engine (kind= in timeline/timeline.cpp).
 */
enum class LayerKind(val token: String) { MEDIA("media"), NULL("null"), CAMERA("cam") }

/** One imported file. [durationUs] is 0 for pictures. */
data class MediaItem(
    val id: Int,
    val kind: MediaKind,
    val name: String,
    val width: Int,
    val height: Int,
    val durationUs: Long
)

/**
 * One number of a clip. [token] is the name used in the engine text (see channelToken in
 * timeline/timeline.cpp). The units match the native renderer exactly. Channels with [animatable] = false
 * only have a plain value (no keyframes); the engine reads them from the clip line.
 */
enum class Channel(
    val token: String,
    val min: Float,
    val max: Float,
    val default: Float,
    val animatable: Boolean = true
) {
    /** 0..1 */
    OPACITY("opacity", 0f, 1f, 1f),

    /** Composition pixels from the centre, +x right. */
    POS_X("x", -20000f, 20000f, 0f),

    /** Composition pixels from the centre, +y DOWN. */
    POS_Y("y", -20000f, 20000f, 0f),

    /** Percent of the "fit inside the composition" size. */
    SCALE_X("sx", 0f, 1000f, 100f),
    SCALE_Y("sy", 0f, 1000f, 100f),

    /** Degrees clockwise. More than 360 means several turns. */
    ROTATION("rot", -3600f, 3600f, 0f),

    /** Centre of rotation and scaling inside the picture: 0..1 from the top-left, 0.5 = centre. */
    PIVOT_X("px", -10f, 10f, 0.5f),
    PIVOT_Y("py", -10f, 10f, 0.5f),

    /** Depth in composition pixels (3D layers). + goes away from the viewer. For a camera: + moves it toward the scene (dolly). */
    POS_Z("z", -20000f, 20000f, 0f),

    /** Degrees. + tips the top edge away from the viewer (3D layers). For a camera: tilt. */
    ROT_X("rx", -3600f, 3600f, 0f),

    /** Degrees. + turns the right edge away from the viewer (3D layers). For a camera: turn around the target. */
    ROT_Y("ry", -3600f, 3600f, 0f),

    /** Camera only: 1 = normal lens, 2 = zoomed in twice as far. */
    ZOOM("zoom", 0.05f, 50f, 1f),

    /** Motion blur shutter angle in degrees (0 = no blur, 180 = film standard, 360 = a whole frame). Not animatable. */
    SHUTTER("mb", 0f, 720f, 0f, animatable = false);

    fun clamp(value: Float): Float = if (value.isNaN()) default else value.coerceIn(min, max)
}

/**
 * The shape of a custom ease: the control points of a CSS-style cubic-bezier(x1, y1, x2, y2). x is kept in
 * 0..1 (time never runs backwards) and y in -2..3 (so a curve may overshoot). Values are rounded to four
 * decimals, exactly what is written to the engine text, so the app and the engine always evaluate the same curve.
 */
data class Bez(val x1: Float, val y1: Float, val x2: Float, val y2: Float) {
    /** The same curve with every number clamped and rounded the way the engine reads it. */
    fun normalized(): Bez = Bez(q(x1, 0f, 1f, 0.42f), q(y1, -2f, 3f, 0f), q(x2, 0f, 1f, 0.58f), q(y2, -2f, 3f, 1f))

    /** Progress 0..1 of time -> 0..1 of the value (can leave 0..1 when the curve overshoots). */
    fun progress(t: Double): Double {
        val n = normalized()
        return cubicBezierProgress(n.x1.toDouble(), n.y1.toDouble(), n.x2.toDouble(), n.y2.toDouble(), t.coerceIn(0.0, 1.0))
    }

    /** "0.42,0,0.58,1": the text after bz= in the engine text. */
    fun toText(): String {
        val n = normalized()
        return TimelineModel.num(n.x1) + "," + TimelineModel.num(n.y1) + "," + TimelineModel.num(n.x2) + "," + TimelineModel.num(n.y2)
    }

    companion object {
        /** CSS "ease-in-out": slow start, slow end. */
        val DEFAULT = Bez(0.42f, 0f, 0.58f, 1f)

        fun of(x1: Float, y1: Float, x2: Float, y2: Float): Bez = Bez(x1, y1, x2, y2).normalized()

        private fun q(v: Float, lo: Float, hi: Float, fallback: Float): Float {
            val clamped = if (v.isNaN()) fallback else v.coerceIn(lo, hi)
            return (Math.round(clamped.toDouble() * 10000.0) / 10000.0).toFloat()
        }
    }
}

/**
 * Time -> progress of a CSS-style cubic bezier through (0,0), (x1,y1), (x2,y2), (1,1). Must give the same numbers
 * as cubicBezierProgress in timeline.cpp: Newton's method first, bisection when the slope is too flat.
 */
fun cubicBezierProgress(x1: Double, y1: Double, x2: Double, y2: Double, x: Double): Double {
    if (x <= 0.0) return 0.0
    if (x >= 1.0) return 1.0
    val cx = 3.0 * x1
    val bx = 3.0 * (x2 - x1) - cx
    val ax = 1.0 - cx - bx
    val cy = 3.0 * y1
    val by = 3.0 * (y2 - y1) - cy
    val ay = 1.0 - cy - by
    fun sampleX(t: Double) = ((ax * t + bx) * t + cx) * t
    fun sampleY(t: Double) = ((ay * t + by) * t + cy) * t
    fun slopeX(t: Double) = (3.0 * ax * t + 2.0 * bx) * t + cx

    var t = x
    var solved = false
    for (i in 0 until 8) {
        val err = sampleX(t) - x
        if (Math.abs(err) < 1e-7) {
            solved = true
            break
        }
        val d = slopeX(t)
        if (Math.abs(d) < 1e-6) break
        t -= err / d
    }
    if (!solved) {
        var lo = 0.0
        var hi = 1.0
        t = x
        for (i in 0 until 64) {
            val err = sampleX(t)
            if (Math.abs(err - x) < 1e-7) break
            if (x > err) lo = t else hi = t
            t = (hi - lo) * 0.5 + lo
        }
    }
    return sampleY(t)
}

/** How a value travels from one keyframe to the NEXT one (same curves as easeCurve in timeline.cpp). */
enum class Interp(val token: String) {
    LINEAR("lin"),
    HOLD("hold"),
    EASE("ease"),
    EASE_IN("in"),
    EASE_OUT("out"),

    /** A custom curve: the key carries its own [Bez]. */
    BEZIER("bez");

    /** Shape of one segment, 0..1 -> 0..1. HOLD is handled by the caller (the value does not move); BEZIER needs [Keyframe.progress]. */
    fun curve(t: Double): Double {
        val x = t.coerceIn(0.0, 1.0)
        return when (this) {
            EASE -> x * x * (3.0 - 2.0 * x)
            EASE_IN -> x * x
            EASE_OUT -> 1.0 - (1.0 - x) * (1.0 - x)
            LINEAR, HOLD, BEZIER -> x
        }
    }
}

/**
 * A value at a moment. [frame] counts timeline frames since the CLIP started, so keys move with the clip.
 * [bez] is only used when [interp] is [Interp.BEZIER]; it is kept otherwise so switching back to a custom curve
 * remembers the last shape.
 */
data class Keyframe(val frame: Long, val value: Float, val interp: Interp = Interp.LINEAR, val bez: Bez = Bez.DEFAULT) {
    /** The shape of the segment that starts at this key (0..1 -> 0..1; may overshoot with a custom curve). */
    fun progress(t: Double): Double = if (interp == Interp.BEZIER) bez.progress(t) else interp.curve(t)
}

/**
 * The value of an animated property at [frame] (may be fractional). [keys] must be sorted with one key
 * per frame and not empty. Before the first key the first value holds, after the last key the last.
 * Must give the same numbers as valueAtKeys in timeline.cpp.
 */
fun interpolateKeys(keys: List<Keyframe>, frame: Double): Float {
    val first = keys.first()
    val last = keys.last()
    if (frame <= first.frame.toDouble()) return first.value
    if (frame >= last.frame.toDouble()) return last.value
    var i = 0
    while (i + 1 < keys.size && keys[i + 1].frame.toDouble() <= frame) i++  // keys[i] is the last key at or before frame
    val a = keys[i]
    val b = keys[i + 1]
    if (a.interp == Interp.HOLD) return a.value
    val t = (frame - a.frame.toDouble()) / (b.frame - a.frame).toDouble()
    return (a.value + (b.value - a.value) * a.progress(t)).toFloat()
}

/**
 * The look of one clip when nothing is animated. Units match the native renderer exactly:
 * opacity 0..1, position in composition pixels from the centre (+x right, +y DOWN),
 * scale in percent of the "fit inside the composition" size, rotation in degrees clockwise,
 * pivot 0..1 across the picture. [posZ], [rotX], [rotY] place a 3D layer (or move a camera), [zoom] is the
 * camera lens and [shutter] the motion blur angle (0 = off).
 */
data class ClipProps(
    val opacity: Float = 1f,
    val posX: Float = 0f,
    val posY: Float = 0f,
    val scaleX: Float = 100f,
    val scaleY: Float = 100f,
    val rotation: Float = 0f,
    val pivotX: Float = 0.5f,
    val pivotY: Float = 0.5f,
    val posZ: Float = 0f,
    val rotX: Float = 0f,
    val rotY: Float = 0f,
    val zoom: Float = 1f,
    val shutter: Float = 0f
) {
    operator fun get(channel: Channel): Float = when (channel) {
        Channel.OPACITY -> opacity
        Channel.POS_X -> posX
        Channel.POS_Y -> posY
        Channel.SCALE_X -> scaleX
        Channel.SCALE_Y -> scaleY
        Channel.ROTATION -> rotation
        Channel.PIVOT_X -> pivotX
        Channel.PIVOT_Y -> pivotY
        Channel.POS_Z -> posZ
        Channel.ROT_X -> rotX
        Channel.ROT_Y -> rotY
        Channel.ZOOM -> zoom
        Channel.SHUTTER -> shutter
    }

    fun with(channel: Channel, value: Float): ClipProps = when (channel) {
        Channel.OPACITY -> copy(opacity = value)
        Channel.POS_X -> copy(posX = value)
        Channel.POS_Y -> copy(posY = value)
        Channel.SCALE_X -> copy(scaleX = value)
        Channel.SCALE_Y -> copy(scaleY = value)
        Channel.ROTATION -> copy(rotation = value)
        Channel.PIVOT_X -> copy(pivotX = value)
        Channel.PIVOT_Y -> copy(pivotY = value)
        Channel.POS_Z -> copy(posZ = value)
        Channel.ROT_X -> copy(rotX = value)
        Channel.ROT_Y -> copy(rotY = value)
        Channel.ZOOM -> copy(zoom = value)
        Channel.SHUTTER -> copy(shutter = value)
    }
}

data class Clip(
    val id: Int,
    /** The picture (0 for a Null or a Camera, which show nothing). */
    val mediaId: Int,
    /** 0 = bottom layer. Higher tracks are drawn on top. */
    val track: Int,
    val startFrame: Long,
    val durationFrames: Long,
    /** Where in the source file this clip starts playing (microseconds). Only matters for video. */
    val srcInUs: Long = 0L,
    val speed: Float = 1f,
    /** The plain values, used for every property that has no keyframes. */
    val props: ClipProps = ClipProps(),
    /** Keyframes per property, each list sorted by frame with one key per frame. Empty = not animated. */
    val keys: Map<Channel, List<Keyframe>> = emptyMap(),
    val kind: LayerKind = LayerKind.MEDIA,
    /** The layer this one follows (a Null object or another layer), 0 = none. */
    val parentId: Int = 0,
    /** The eye: false hides the layer, but a hidden Null still moves its children. */
    val visible: Boolean = true,
    /** A 3D layer is placed in depth and seen through the camera. */
    val threeD: Boolean = false,
    /** Name shown for Null objects and cameras ("Null 1"); pictures use the file name. */
    val name: String = ""
) {
    val endFrame: Long get() = startFrame + durationFrames

    fun keysOf(channel: Channel): List<Keyframe> = keys[channel] ?: emptyList()

    fun isAnimated(channel: Channel): Boolean = !keys[channel].isNullOrEmpty()

    /** The value of [channel] [localFrame] frames after the clip started (keyframes applied). */
    fun valueAt(channel: Channel, localFrame: Double): Float {
        val list = keys[channel]
        if (list.isNullOrEmpty()) return props[channel]
        val value = interpolateKeys(list, localFrame)
        // Same limits as the engine: an overshooting curve may not push opacity past 100 %, scale below 0 or the lens out of range.
        return when (channel) {
            Channel.OPACITY, Channel.ZOOM -> channel.clamp(value)
            Channel.SCALE_X, Channel.SCALE_Y -> if (value.isNaN()) channel.default else maxOf(0f, value)
            else -> value
        }
    }

    /** Every property at [localFrame]. */
    fun propsAt(localFrame: Double): ClipProps {
        var p = props
        for (channel in Channel.values()) {
            if (isAnimated(channel)) p = p.with(channel, valueAt(channel, localFrame))
        }
        return p
    }

    /** Frames (since the clip started) that carry a keyframe of any of [channels], sorted, without repeats. */
    fun keyFrames(channels: Collection<Channel>): List<Long> =
        channels.flatMap { c -> keysOf(c).map { it.frame } }.distinct().sorted()
}

/**
 * The editing model: imported media + clips on tracks, with every edit operation and undo/redo.
 *
 * Pure Kotlin (no Android classes) so it is unit-tested on a normal JVM. It is the single source of
 * truth: after each change the editor serialises it with [serialize] and sends the text to the
 * native engine, which parses it with the same rules (see timeline/timeline.cpp).
 *
 * Clips on one track never overlap. Every operation that could break that either clamps its
 * result or refuses (returns false / null) and leaves the model untouched.
 */
class TimelineModel(val fpsNum: Int, val fpsDen: Int = 1) {

    private data class Snapshot(val media: Map<Int, MediaItem>, val clips: List<Clip>)

    private val mediaMap = LinkedHashMap<Int, MediaItem>()
    private var clipList: List<Clip> = emptyList()
    private var nextMediaId = 1
    private var nextClipId = 1
    private var nextNullNumber = 1
    private var nextCameraNumber = 1

    private val undoStack = ArrayList<Snapshot>()
    private val redoStack = ArrayList<Snapshot>()

    /** The clip being edited, or null. Selection is not part of undo history. */
    var selectedId: Int? = null
        private set

    /** Bumped on every change; lets the UI cheaply notice that something moved. */
    var revision: Long = 0L
        private set

    val clips: List<Clip> get() = clipList
    val media: Collection<MediaItem> get() = mediaMap.values
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** Last frame used by any clip + 1 (0 when empty). */
    val endFrame: Long get() = clipList.maxOfOrNull { it.endFrame } ?: 0L

    /** Number of track rows currently needed (highest used track + 1). */
    val usedTracks: Int get() = (clipList.maxOfOrNull { it.track } ?: -1) + 1

    fun mediaById(id: Int): MediaItem? = mediaMap[id]
    fun clipById(id: Int): Clip? = clipList.firstOrNull { it.id == id }
    fun selectedClip(): Clip? = selectedId?.let { clipById(it) }

    // ------------------------------------------------------------------------------ media

    /** Registers an imported file. Not an undoable step: the pool only grows during a session. */
    fun addMedia(kind: MediaKind, name: String, width: Int, height: Int, durationUs: Long): MediaItem {
        val item = MediaItem(nextMediaId++, kind, name, width, height, if (kind == MediaKind.IMAGE) 0L else durationUs)
        mediaMap[item.id] = item
        revision++
        return item
    }

    /** Default length of a new clip: 5 s for pictures, the whole file for video. */
    fun defaultDurationFrames(mediaId: Int): Long {
        val item = mediaMap[mediaId] ?: return 1L
        return if (item.kind == MediaKind.IMAGE) {
            IMAGE_SECONDS.toLong() * fpsNum / fpsDen
        } else {
            maxOf(1L, framesForSourceUs(item.durationUs, 1f))
        }
    }

    // ------------------------------------------------------------------------------ add / select

    fun select(clipId: Int?) {
        val target = if (clipId != null && clipById(clipId) != null) clipId else null
        if (target != selectedId) {
            selectedId = target
            revision++
        }
    }

    /**
     * Puts a clip of [mediaId] on the timeline at [atFrame], on the lowest track where it fits
     * (so adding over existing clips creates a new layer on top). Returns null when the media is
     * unknown or all [MAX_TRACKS] tracks are busy there. The new clip becomes selected.
     */
    fun addClip(mediaId: Int, atFrame: Long): Clip? {
        if (mediaMap[mediaId] == null) return null
        val start = maxOf(0L, atFrame)
        val length = defaultDurationFrames(mediaId)
        var track = 0
        while (track < MAX_TRACKS && !isFree(track, start, length, -1)) track++
        if (track >= MAX_TRACKS) return null
        checkpoint()
        val clip = Clip(nextClipId++, mediaId, track, start, length, threeD = hasCamera())
        clipList = (clipList + clip).sortedWith(ORDER)
        selectedId = clip.id
        revision++
        return clip
    }

    /** True when the project has at least one camera layer. */
    fun hasCamera(): Boolean = clipList.any { it.kind == LayerKind.CAMERA }

    /**
     * Adds a Null object: an invisible layer that other layers can follow. It is placed from [startFrame] for
     * [lengthFrames] on the lowest track that is free there, selected, and is 3D when the project has a camera.
     * Returns null when all [MAX_TRACKS] tracks are busy there.
     */
    fun addNull(startFrame: Long, lengthFrames: Long): Clip? = addUtilityLayer(LayerKind.NULL, startFrame, lengthFrames)

    /**
     * Adds a camera. From then on every 3D layer is seen through it. The first camera also switches the existing
     * picture and Null layers to 3D (nothing moves on screen: at depth 0 a 3D layer looks like a flat one), so
     * the camera has something to show. One undo step. Returns null when all tracks are busy there.
     */
    fun addCamera(startFrame: Long, lengthFrames: Long): Clip? = addUtilityLayer(LayerKind.CAMERA, startFrame, lengthFrames)

    private fun addUtilityLayer(kind: LayerKind, startFrame: Long, lengthFrames: Long): Clip? {
        val start = maxOf(0L, startFrame)
        val length = maxOf(1L, lengthFrames)
        var track = 0
        while (track < MAX_TRACKS && !isFree(track, start, length, -1)) track++
        if (track >= MAX_TRACKS) return null
        checkpoint()
        val number = if (kind == LayerKind.NULL) nextNullNumber++ else nextCameraNumber++
        val title = if (kind == LayerKind.NULL) "Null $number" else "Camera $number"
        val firstCamera = kind == LayerKind.CAMERA && !hasCamera()
        val clip = Clip(nextClipId++, 0, track, start, length, kind = kind, name = title, threeD = kind == LayerKind.CAMERA || hasCamera())
        val others = if (firstCamera) clipList.map { if (it.threeD) it else it.copy(threeD = true) } else clipList
        clipList = (others + clip).sortedWith(ORDER)
        selectedId = clip.id
        revision++
        return clip
    }

    /**
     * A Null object or camera spans the whole project, so its copy cannot go after it: it goes on the first free lane
     * at the same time and gets the next number in its name (the project does not grow).
     */
    private fun duplicateUtility(clip: Clip): Clip? {
        var track = 0
        while (track < MAX_TRACKS && !isFree(track, clip.startFrame, clip.durationFrames, -1)) track++
        if (track >= MAX_TRACKS) return null
        checkpoint()
        val number = if (clip.kind == LayerKind.NULL) nextNullNumber++ else nextCameraNumber++
        val title = if (clip.kind == LayerKind.NULL) "Null $number" else "Camera $number"
        val copy = clip.copy(id = nextClipId++, track = track, name = title)
        clipList = (clipList + copy).sortedWith(ORDER)
        selectedId = copy.id
        revision++
        return copy
    }

    // ------------------------------------------------------------------------------ edit operations

    /**
     * Cuts the clip in two at [frame] (must be strictly inside it). The left part keeps the id and
     * selection; the right part is new. Returns the right part or null.
     */
    fun split(clipId: Int, frame: Long): Clip? {
        val clip = clipById(clipId) ?: return null
        if (frame <= clip.startFrame || frame >= clip.endFrame) return null
        if (hasChildren(clipId)) return null  // the children could not follow both halves: unlink them first
        checkpoint()
        val leftLen = frame - clip.startFrame
        val (leftKeys, rightKeys) = splitKeys(clip.keys, leftLen)
        val left = clip.copy(durationFrames = leftLen, keys = leftKeys)
        val right = clip.copy(
            id = nextClipId++,
            startFrame = frame,
            durationFrames = clip.durationFrames - leftLen,
            srcInUs = clip.srcInUs + framesToSourceUs(leftLen, clip.speed),
            keys = rightKeys
        )
        clipList = (clipList.filter { it.id != clipId } + left + right).sortedWith(ORDER)
        revision++
        return right
    }

    /** Copies the clip right after itself on the same track (or the first free spot after it). */
    fun duplicate(clipId: Int): Clip? {
        val clip = clipById(clipId) ?: return null
        if (clip.kind != LayerKind.MEDIA) return duplicateUtility(clip)
        var start = clip.endFrame
        while (true) {
            val blocker = clipList.firstOrNull {
                it.track == clip.track && it.startFrame < start + clip.durationFrames && it.endFrame > start
            } ?: break
            start = blocker.endFrame
        }
        checkpoint()
        val copy = clip.copy(id = nextClipId++, startFrame = start)
        clipList = (clipList + copy).sortedWith(ORDER)
        selectedId = copy.id
        revision++
        return copy
    }

    fun delete(clipId: Int): Boolean {
        if (clipById(clipId) == null) return false
        checkpoint()
        // layers that followed the deleted one simply stop following
        clipList = clipList.filter { it.id != clipId }.map { if (it.parentId == clipId) it.copy(parentId = 0) else it }
        if (selectedId == clipId) selectedId = null
        revision++
        return true
    }

    // ------------------------------------------------------------------------------ parenting, 3D, eye

    /** The layers that follow [clipId] directly. */
    fun children(clipId: Int): List<Clip> = clipList.filter { it.parentId == clipId }

    fun hasChildren(clipId: Int): Boolean = clipList.any { it.parentId == clipId }

    /** Why a layer cannot follow another one (or OK). */
    enum class LinkCheck { OK, NOT_FOUND, SELF, CAMERA_PARENT, LOOP, TOO_DEEP }

    /**
     * Whether [childId] may follow [parentId] (0 = unlink, always fine). A layer cannot follow itself, a camera,
     * or one of the layers that follow it (a loop), and a chain of followers is at most [MAX_PARENT_CHAIN] layers long.
     */
    fun canSetParent(childId: Int, parentId: Int): LinkCheck {
        val child = clipById(childId) ?: return LinkCheck.NOT_FOUND
        if (parentId == 0) return LinkCheck.OK
        val parent = clipById(parentId) ?: return LinkCheck.NOT_FOUND
        if (parentId == childId) return LinkCheck.SELF
        if (parent.kind == LayerKind.CAMERA) return LinkCheck.CAMERA_PARENT
        // walking up from the new parent must never meet the child
        var up = 1
        var cursor: Clip? = parent
        while (cursor != null) {
            if (cursor.id == childId) return LinkCheck.LOOP
            cursor = if (cursor.parentId == 0) null else clipById(cursor.parentId)
            if (cursor != null) up++
        }
        if (up + subtreeHeight(child.id) > MAX_PARENT_CHAIN) return LinkCheck.TOO_DEEP
        return LinkCheck.OK
    }

    /** Layers in the longest chain that starts at [clipId] and goes down through its followers (1 = no followers). */
    private fun subtreeHeight(clipId: Int, guard: Int = 0): Int {
        if (guard > MAX_PARENT_CHAIN * 2) return 1
        var deepest = 0
        for (c in clipList) if (c.parentId == clipId) deepest = maxOf(deepest, subtreeHeight(c.id, guard + 1))
        return deepest + 1
    }

    /** Every layer [childId] could follow right now. */
    fun possibleParents(childId: Int): List<Clip> =
        clipList.filter { it.id != childId && canSetParent(childId, it.id) == LinkCheck.OK }

    /** Makes [childId] follow [parentId] (0 = stop following). One undo step. False if refused. */
    fun setParent(childId: Int, parentId: Int): Boolean {
        val child = clipById(childId) ?: return false
        if (canSetParent(childId, parentId) != LinkCheck.OK) return false
        if (child.parentId == parentId) return true
        checkpoint()
        replace(child.copy(parentId = parentId))
        return true
    }

    /** Turns the 3D switch of a layer on or off. One undo step. */
    fun setThreeD(clipId: Int, on: Boolean): Boolean {
        val clip = clipById(clipId) ?: return false
        if (clip.kind == LayerKind.CAMERA) return false  // a camera always lives in 3D
        if (clip.threeD == on) return true
        checkpoint()
        replace(clip.copy(threeD = on))
        return true
    }

    /** The eye of a layer. One undo step. */
    fun setVisible(clipId: Int, on: Boolean): Boolean {
        val clip = clipById(clipId) ?: return false
        if (clip.visible == on) return true
        checkpoint()
        replace(clip.copy(visible = on))
        return true
    }

    /** Sets the motion blur shutter angle (0 turns it off). One undo step. Only layers that show a picture can blur. */
    fun setShutter(clipId: Int, degrees: Float): Boolean {
        val clip = clipById(clipId) ?: return false
        if (clip.kind != LayerKind.MEDIA) return false
        return setChannelValue(clipId, Channel.SHUTTER, 0L, degrees, true)
    }

    /** Moves a clip to [newStart] on [newTrack]. Refused (false) if it would overlap another clip. */
    fun move(clipId: Int, newStart: Long, newTrack: Int): Boolean {
        val clip = clipById(clipId) ?: return false
        val start = maxOf(0L, newStart)
        val track = newTrack.coerceIn(0, MAX_TRACKS - 1)
        if (start == clip.startFrame && track == clip.track) return true
        if (!isFree(track, start, clip.durationFrames, clipId)) return false
        checkpoint()
        replace(clip.copy(startFrame = start, track = track))
        return true
    }

    /** Whether [clipId] could be placed at [start] on [track] without overlapping another clip. */
    fun canPlace(clipId: Int, start: Long, track: Int): Boolean {
        val clip = clipById(clipId) ?: return false
        return start >= 0L && track in 0 until MAX_TRACKS && isFree(track, start, clip.durationFrames, clipId)
    }

    /**
     * The first frames the clip may start at when its start is trimmed (the end stays): not before
     * the neighbour on the track, and for video not before the start of the source file. The upper
     * bound is the last frame of the clip.
     */
    fun trimStartRange(clipId: Int): LongRange? {
        val clip = clipById(clipId) ?: return null
        val previousEnd = clipList.filter { it.track == clip.track && it.id != clipId && it.endFrame <= clip.startFrame }
            .maxOfOrNull { it.endFrame } ?: 0L
        var lower = previousEnd
        if (isVideo(clip)) {
            val availableBefore = framesForSourceUs(clip.srcInUs, clip.speed)
            lower = maxOf(lower, clip.startFrame - availableBefore)
        }
        return lower..(clip.endFrame - 1)
    }

    /**
     * The frames the clip's exclusive end may be trimmed to: at least one frame long, not into the next
     * clip on the track and, for video, not beyond the end of the source file.
     */
    fun trimEndRange(clipId: Int): LongRange? {
        val clip = clipById(clipId) ?: return null
        val nextStart = clipList.filter { it.track == clip.track && it.id != clipId && it.startFrame >= clip.endFrame }
            .minOfOrNull { it.startFrame } ?: Long.MAX_VALUE
        var upper = nextStart
        val item = mediaMap[clip.mediaId]
        if (item != null && item.kind == MediaKind.VIDEO) {
            val remaining = framesForSourceUs(maxOf(0L, item.durationUs - clip.srcInUs), clip.speed)
            upper = minOf(upper, clip.startFrame + maxOf(1L, remaining))
        }
        return (clip.startFrame + 1)..maxOf(clip.startFrame + 1, upper)
    }

    /**
     * Moves the clip's first frame to [newStart]; the end stays where it is. The value is clamped to
     * [trimStartRange]. Returns the start actually applied.
     */
    fun trimStart(clipId: Int, newStart: Long): Long? {
        val clip = clipById(clipId) ?: return null
        val range = trimStartRange(clipId) ?: return null
        val applied = newStart.coerceIn(range.first, range.last)
        if (applied == clip.startFrame) return applied
        checkpoint()
        val delta = applied - clip.startFrame
        val srcIn = if (isVideo(clip)) maxOf(0L, clip.srcInUs + framesToSourceUs(delta, clip.speed)) else clip.srcInUs
        // key frames are counted from the clip start, so they shift the other way to stay on the same moments
        val shifted = clip.keys.mapValues { (_, list) -> list.map { it.copy(frame = it.frame - delta) } }
        replace(clip.copy(startFrame = applied, durationFrames = clip.endFrame - applied, srcInUs = srcIn, keys = shifted))
        return applied
    }

    /** Moves the clip's end to [newEnd] (exclusive), clamped to [trimEndRange]. Returns the end applied. */
    fun trimEnd(clipId: Int, newEnd: Long): Long? {
        val clip = clipById(clipId) ?: return null
        val range = trimEndRange(clipId) ?: return null
        val applied = newEnd.coerceIn(range.first, range.last)
        if (applied == clip.endFrame) return applied
        checkpoint()
        replace(clip.copy(durationFrames = applied - clip.startFrame))
        return applied
    }

    /**
     * Changes the look of a clip. Pass `checkpoint = true` for the first change of a gesture (a slider
     * touch) and false for the following live updates, so one drag is one undo step.
     */
    fun updateProps(clipId: Int, checkpoint: Boolean, change: (ClipProps) -> ClipProps): Boolean {
        val clip = clipById(clipId) ?: return false
        val next = change(clip.props).sanitized()
        if (next == clip.props) return true
        if (checkpoint) checkpoint()
        replace(clip.copy(props = next))
        return true
    }

    /** Starts an undo step for a gesture that then applies live changes. Safe to call repeatedly per gesture only once. */
    fun beginGesture() = checkpoint()

    // ------------------------------------------------------------------------------ keyframes

    /**
     * Writes [value] into [channel] of the clip at [localFrame] (frames since the clip started).
     *  - If the property is animated, this sets (or creates) the keyframe at that frame: the slider
     *    "auto-keys" while the stopwatch is on. It is refused (false) when [localFrame] is outside the clip.
     *  - If it is not animated, this changes the plain value and [localFrame] is ignored.
     * Pass `checkpoint = true` for a single change and false for the live updates of a drag that was
     * started with [beginGesture].
     */
    fun setChannelValue(clipId: Int, channel: Channel, localFrame: Long, value: Float, checkpoint: Boolean): Boolean {
        val clip = clipById(clipId) ?: return false
        val v = channel.clamp(value)
        if (!channel.animatable || !clip.isAnimated(channel)) {
            if (clip.props[channel] == v) return true
            if (checkpoint) checkpoint()
            replace(clip.copy(props = clip.props.with(channel, v)))
            return true
        }
        if (localFrame < 0L || localFrame >= clip.durationFrames) return false
        val list = clip.keysOf(channel)
        val existing = list.firstOrNull { it.frame == localFrame }
        if (existing != null && existing.value == v) return true
        if (checkpoint) checkpoint()
        replace(clip.copy(keys = clip.keys + (channel to withKey(list, localFrame, v))))
        return true
    }

    /** Sets the interpolation of the key at or just before [localFrame] (the segment that starts there). */
    fun setInterp(clipId: Int, channel: Channel, localFrame: Long, interp: Interp): Boolean =
        setInterp(clipId, listOf(channel), localFrame, interp)

    /** Same for several channels at once (one undo step). False if none of them has a key at or before [localFrame]. */
    fun setInterp(clipId: Int, channels: Collection<Channel>, localFrame: Long, interp: Interp): Boolean {
        val clip = clipById(clipId) ?: return false
        var keys = clip.keys
        var changed = false
        var applicable = false
        for (channel in channels) {
            val list = clip.keysOf(channel)
            val key = list.lastOrNull { it.frame <= localFrame } ?: continue
            applicable = true
            if (key.interp == interp) continue
            changed = true
            keys = keys + (channel to list.map { if (it.frame == key.frame) it.copy(interp = interp) else it })
        }
        if (changed) {
            checkpoint()
            replace(clip.copy(keys = keys))
        }
        return applicable
    }

    /**
     * Gives the segment that starts at the key at or just before [localFrame] a custom ease curve, on every channel
     * in [channels] that has such a key (one undo step). False if none of them has one.
     */
    fun setBezier(clipId: Int, channels: Collection<Channel>, localFrame: Long, bez: Bez): Boolean {
        val clip = clipById(clipId) ?: return false
        val curve = bez.normalized()
        var keys = clip.keys
        var changed = false
        var applicable = false
        for (channel in channels) {
            val list = clip.keysOf(channel)
            val key = list.lastOrNull { it.frame <= localFrame } ?: continue
            applicable = true
            if (key.interp == Interp.BEZIER && key.bez == curve) continue
            changed = true
            keys = keys + (channel to list.map { if (it.frame == key.frame) it.copy(interp = Interp.BEZIER, bez = curve) else it })
        }
        if (changed) {
            checkpoint()
            replace(clip.copy(keys = keys))
        }
        return applicable
    }

    /**
     * Turns the stopwatch on: every channel in [channels] that has no keyframes gets one at [localFrame]
     * holding its current value. One undo step. False if nothing changed (outside the clip, or all animated).
     */
    fun startAnimation(clipId: Int, channels: Collection<Channel>, localFrame: Long): Boolean {
        val clip = clipById(clipId) ?: return false
        if (localFrame < 0L || localFrame >= clip.durationFrames) return false
        val todo = channels.filter { it.animatable && !clip.isAnimated(it) }
        if (todo.isEmpty()) return false
        checkpoint()
        var keys = clip.keys
        for (c in todo) keys = keys + (c to listOf(Keyframe(localFrame, clip.props[c])))
        replace(clip.copy(keys = keys))
        return true
    }

    /**
     * Turns the stopwatch off: removes all keyframes of [channels]; each keeps the value it has at
     * [localFrame] as its plain value (so the picture does not jump). One undo step.
     */
    fun stopAnimation(clipId: Int, channels: Collection<Channel>, localFrame: Long): Boolean {
        val clip = clipById(clipId) ?: return false
        val todo = channels.filter { clip.isAnimated(it) }
        if (todo.isEmpty()) return false
        checkpoint()
        var props = clip.props
        for (c in todo) props = props.with(c, clip.valueAt(c, localFrame.toDouble()))
        replace(clip.copy(props = props, keys = clip.keys - todo.toSet()))
        return true
    }

    /**
     * The diamond button: adds a keyframe at [localFrame] on every channel in [channels] (value = what the
     * property shows there), or removes them if all of them already have one. Refused outside the clip.
     * Returns true if the model changed.
     */
    fun toggleKey(clipId: Int, channels: Collection<Channel>, localFrame: Long): Boolean {
        val clip = clipById(clipId) ?: return false
        if (localFrame < 0L || localFrame >= clip.durationFrames) return false
        if (channels.none { it.animatable }) return false
        val allHaveKey = channels.all { c -> clip.keysOf(c).any { it.frame == localFrame } }
        checkpoint()
        var keys = clip.keys
        for (c in channels) {
            val list = clip.keysOf(c)
            val next = if (allHaveKey) {
                list.filter { it.frame != localFrame }
            } else if (list.any { it.frame == localFrame }) {
                list
            } else {
                withKey(list, localFrame, clip.valueAt(c, localFrame.toDouble()))
            }
            keys = if (next.isEmpty()) keys - c else keys + (c to next)
        }
        // removing the LAST key of a property would silently drop the animation: bake its value instead
        var props = clip.props
        if (allHaveKey) {
            for (c in channels) {
                if (clip.isAnimated(c) && c !in keys) props = props.with(c, clip.valueAt(c, localFrame.toDouble()))
            }
        }
        replace(clip.copy(props = props, keys = keys))
        return true
    }

    /** Puts [channels] back to their defaults: no keyframes, default value. One undo step. */
    fun resetChannels(clipId: Int, channels: Collection<Channel>): Boolean {
        val clip = clipById(clipId) ?: return false
        var props = clip.props
        for (c in channels) props = props.with(c, c.default)
        val keys = clip.keys - channels.toSet()
        if (props == clip.props && keys == clip.keys) return true
        checkpoint()
        replace(clip.copy(props = props, keys = keys))
        return true
    }

    /** The keyframe frame (since the clip started) before [localFrame] on any of [channels], or null. */
    fun previousKeyFrame(clipId: Int, channels: Collection<Channel>, localFrame: Long): Long? =
        clipById(clipId)?.keyFrames(channels)?.lastOrNull { it < localFrame }

    /** The keyframe frame after [localFrame] on any of [channels], or null. */
    fun nextKeyFrame(clipId: Int, channels: Collection<Channel>, localFrame: Long): Long? =
        clipById(clipId)?.keyFrames(channels)?.firstOrNull { it > localFrame }

    /**
     * Adds or replaces the key at [frame]; it keeps the ease of the key it replaces, and a NEW key between two
     * others inherits the ease (and custom curve) of the one before.
     */
    private fun withKey(list: List<Keyframe>, frame: Long, value: Float): List<Keyframe> {
        val source = list.firstOrNull { it.frame == frame } ?: list.lastOrNull { it.frame < frame }
        val key = Keyframe(frame, value, source?.interp ?: Interp.LINEAR, source?.bez ?: Bez.DEFAULT)
        return (list.filter { it.frame != frame } + key).sortedBy { it.frame }
    }

    /**
     * Cuts keyframes where a clip is split [cut] frames after its start. Both halves get a key at the cut
     * holding the value there, so the animation is continuous across it. Linear and hold segments are
     * exact; an eased segment that crosses the cut keeps its end values but is re-eased on each side.
     */
    private fun splitKeys(
        keys: Map<Channel, List<Keyframe>>, cut: Long
    ): Pair<Map<Channel, List<Keyframe>>, Map<Channel, List<Keyframe>>> {
        val left = LinkedHashMap<Channel, List<Keyframe>>()
        val right = LinkedHashMap<Channel, List<Keyframe>>()
        for ((channel, list) in keys) {
            if (list.isEmpty()) continue
            val atCut = interpolateKeys(list, cut.toDouble())
            val segmentKey = list.lastOrNull { it.frame <= cut }
            left[channel] = list.filter { it.frame < cut } + Keyframe(cut, atCut, Interp.LINEAR)
            right[channel] = listOf(Keyframe(0L, atCut, segmentKey?.interp ?: Interp.LINEAR, segmentKey?.bez ?: Bez.DEFAULT)) +
                list.filter { it.frame > cut }.map { it.copy(frame = it.frame - cut) }
        }
        return left to right
    }

    // ------------------------------------------------------------------------------ undo / redo

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        redoStack.add(snapshot())
        restore(undoStack.removeAt(undoStack.size - 1))
        return true
    }

    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        undoStack.add(snapshot())
        restore(redoStack.removeAt(redoStack.size - 1))
        return true
    }

    // ------------------------------------------------------------------------------ serialisation

    /**
     * The text the native engine parses (format "VYRA-TL 3", see timeline/timeline.h): one `M` line per
     * media item, one `C` line per layer and one `K` line per keyframe, `key=value` pairs, numbers always
     * with a dot. Values that are at their default are left out of the `C` line.
     */
    fun serialize(): String {
        val sb = StringBuilder("VYRA-TL 3\n")
        for (m in mediaMap.values) {
            sb.append("M id=").append(m.id)
                .append(" type=").append(m.kind.token)
                .append(" w=").append(m.width)
                .append(" h=").append(m.height)
                .append(" dur=").append(m.durationUs)
                .append('\n')
        }
        for (c in clipList) {
            sb.append("C id=").append(c.id)
            if (c.kind == LayerKind.MEDIA) sb.append(" media=").append(c.mediaId) else sb.append(" kind=").append(c.kind.token)
            sb.append(" track=").append(c.track)
                .append(" start=").append(c.startFrame)
                .append(" len=").append(c.durationFrames)
                .append(" in=").append(c.srcInUs)
                .append(" speed=").append(num(c.speed))
                .append(" opacity=").append(num(c.props.opacity))
                .append(" x=").append(num(c.props.posX))
                .append(" y=").append(num(c.props.posY))
                .append(" sx=").append(num(c.props.scaleX))
                .append(" sy=").append(num(c.props.scaleY))
                .append(" rot=").append(num(c.props.rotation))
                .append(" px=").append(num(c.props.pivotX))
                .append(" py=").append(num(c.props.pivotY))
            if (c.props.posZ != 0f) sb.append(" z=").append(num(c.props.posZ))
            if (c.props.rotX != 0f) sb.append(" rx=").append(num(c.props.rotX))
            if (c.props.rotY != 0f) sb.append(" ry=").append(num(c.props.rotY))
            if (c.props.zoom != 1f) sb.append(" zoom=").append(num(c.props.zoom))
            if (c.props.shutter != 0f) sb.append(" mb=").append(num(c.props.shutter))
            if (c.threeD) sb.append(" td=1")
            if (!c.visible) sb.append(" vis=0")
            if (c.parentId != 0) sb.append(" parent=").append(c.parentId)
            sb.append('\n')
            for (channel in Channel.values()) {
                if (!channel.animatable) continue
                for (k in c.keysOf(channel)) {
                    sb.append("K clip=").append(c.id)
                        .append(" ch=").append(channel.token)
                        .append(" f=").append(k.frame)
                        .append(" v=").append(num(k.value))
                        .append(" i=").append(k.interp.token)
                    if (k.interp == Interp.BEZIER) sb.append(" bz=").append(k.bez.toText())
                    sb.append('\n')
                }
            }
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------------------ helpers

    private fun isVideo(clip: Clip): Boolean = mediaMap[clip.mediaId]?.kind == MediaKind.VIDEO

    private fun isFree(track: Int, start: Long, length: Long, ignoreId: Int): Boolean =
        clipList.none { it.id != ignoreId && it.track == track && it.startFrame < start + length && it.endFrame > start }

    private fun replace(updated: Clip) {
        clipList = clipList.map { if (it.id == updated.id) updated else it }.sortedWith(ORDER)
        revision++
    }

    private fun framesToSourceUs(frames: Long, speed: Float): Long =
        (frames.toDouble() * fpsDen / fpsNum * speed * 1_000_000.0).roundToLong()

    private fun framesForSourceUs(us: Long, speed: Float): Long =
        floor(us / 1_000_000.0 * fpsNum / fpsDen / speed).toLong()

    private fun snapshot() = Snapshot(LinkedHashMap(mediaMap), clipList)

    private fun checkpoint() {
        undoStack.add(snapshot())
        if (undoStack.size > MAX_UNDO) undoStack.removeAt(0)
        redoStack.clear()
    }

    private fun restore(s: Snapshot) {
        mediaMap.clear()
        mediaMap.putAll(s.media)
        clipList = s.clips
        if (selectedId != null && clipById(selectedId!!) == null) selectedId = null
        revision++
    }

    private fun ClipProps.sanitized() = ClipProps(
        opacity = opacity.coerceIn(0f, 1f),
        posX = posX.coerceIn(-POS_LIMIT, POS_LIMIT),
        posY = posY.coerceIn(-POS_LIMIT, POS_LIMIT),
        scaleX = scaleX.coerceIn(0f, SCALE_LIMIT),
        scaleY = scaleY.coerceIn(0f, SCALE_LIMIT),
        rotation = rotation.coerceIn(-ROTATION_LIMIT, ROTATION_LIMIT),
        pivotX = Channel.PIVOT_X.clamp(pivotX),
        pivotY = Channel.PIVOT_Y.clamp(pivotY),
        posZ = Channel.POS_Z.clamp(posZ),
        rotX = Channel.ROT_X.clamp(rotX),
        rotY = Channel.ROT_Y.clamp(rotY),
        zoom = Channel.ZOOM.clamp(zoom),
        shutter = Channel.SHUTTER.clamp(shutter)
    )

    companion object {
        const val MAX_TRACKS = 12

        /** Longest chain of layers that follow each other, counting the last follower itself (same limit as the engine). */
        const val MAX_PARENT_CHAIN = 8
        const val MAX_UNDO = 100
        const val IMAGE_SECONDS = 5
        private const val POS_LIMIT = 20000f
        private const val SCALE_LIMIT = 1000f
        private const val ROTATION_LIMIT = 3600f

        private val ORDER = compareBy<Clip>({ it.track }, { it.startFrame }, { it.id })

        /** Plain decimal text (never 1.0E-4 and always a dot), with trailing zeros removed. */
        fun num(value: Float): String {
            val text = String.format(Locale.US, "%.4f", value.toDouble())
            return text.trimEnd('0').trimEnd('.').ifEmpty { "0" }.let { if (it == "-0") "0" else it }
        }
    }
}
