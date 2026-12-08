package com.vyra.motion.data

import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToLong

enum class MediaKind(val token: String) { IMAGE("image"), VIDEO("video") }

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
 * The look of one clip. Units match the native renderer exactly:
 * opacity 0..1, position in composition pixels from the centre (+x right, +y DOWN),
 * scale in percent of the "fit inside the composition" size, rotation in degrees clockwise.
 */
data class ClipProps(
    val opacity: Float = 1f,
    val posX: Float = 0f,
    val posY: Float = 0f,
    val scaleX: Float = 100f,
    val scaleY: Float = 100f,
    val rotation: Float = 0f
)

data class Clip(
    val id: Int,
    val mediaId: Int,
    /** 0 = bottom layer. Higher tracks are drawn on top. */
    val track: Int,
    val startFrame: Long,
    val durationFrames: Long,
    /** Where in the source file this clip starts playing (microseconds). Only matters for video. */
    val srcInUs: Long = 0L,
    val speed: Float = 1f,
    val props: ClipProps = ClipProps()
) {
    val endFrame: Long get() = startFrame + durationFrames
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
        val clip = Clip(nextClipId++, mediaId, track, start, length)
        clipList = (clipList + clip).sortedWith(ORDER)
        selectedId = clip.id
        revision++
        return clip
    }

    // ------------------------------------------------------------------------------ edit operations

    /**
     * Cuts the clip in two at [frame] (must be strictly inside it). The left part keeps the id and
     * selection; the right part is new. Returns the right part or null.
     */
    fun split(clipId: Int, frame: Long): Clip? {
        val clip = clipById(clipId) ?: return null
        if (frame <= clip.startFrame || frame >= clip.endFrame) return null
        checkpoint()
        val leftLen = frame - clip.startFrame
        val left = clip.copy(durationFrames = leftLen)
        val right = clip.copy(
            id = nextClipId++,
            startFrame = frame,
            durationFrames = clip.durationFrames - leftLen,
            srcInUs = clip.srcInUs + framesToSourceUs(leftLen, clip.speed)
        )
        clipList = (clipList.filter { it.id != clipId } + left + right).sortedWith(ORDER)
        revision++
        return right
    }

    /** Copies the clip right after itself on the same track (or the first free spot after it). */
    fun duplicate(clipId: Int): Clip? {
        val clip = clipById(clipId) ?: return null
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
        clipList = clipList.filter { it.id != clipId }
        if (selectedId == clipId) selectedId = null
        revision++
        return true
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
        replace(clip.copy(startFrame = applied, durationFrames = clip.endFrame - applied, srcInUs = srcIn))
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
     * The text the native engine parses (format "VYRA-TL 1", see timeline/timeline.h): one `M` line
     * per media item and one `C` line per clip, `key=value` pairs, numbers always with a dot.
     */
    fun serialize(): String {
        val sb = StringBuilder("VYRA-TL 1\n")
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
                .append(" media=").append(c.mediaId)
                .append(" track=").append(c.track)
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
                .append('\n')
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
        rotation = rotation.coerceIn(-ROTATION_LIMIT, ROTATION_LIMIT)
    )

    companion object {
        const val MAX_TRACKS = 6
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
