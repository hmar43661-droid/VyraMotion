package com.vyra.motion.ui.views

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.ContextCompat
import com.vyra.motion.R
import com.vyra.motion.data.Channel
import com.vyra.motion.data.Clip
import com.vyra.motion.data.LayerKind
import com.vyra.motion.data.LayerTools
import com.vyra.motion.data.MediaKind
import com.vyra.motion.data.TimelineModel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The multi-track timeline.
 *
 *  - Top: a time ruler. Touch and drag on it to move the playhead.
 *  - Below: one lane per layer (the top lane is the top layer). A picture is a bar with a picture strip, a Null
 *    object is a rose bar and a camera a steel-blue bar. A hidden layer is drawn faded; a linked layer carries a
 *    small dot. With more lanes than fit, the lanes scroll up and down; the selected layer is always brought into view.
 *  - Tap a clip to select it. Drag a selected clip to move it (also to another lane); drag its left or
 *    right handle to trim it. Drag on empty space to pan (sideways in time, up and down through the lanes), pinch
 *    with two fingers to zoom, tap on empty space to deselect and jump there.
 *
 * The view only DRAWS the [model] and reports what the user did through the callbacks; the editor
 * applies the change to the model. Moves and trims are applied once, when the finger lifts, so each is
 * a single undo step; while dragging, a "ghost" shows where the clip will land (red = not allowed).
 */
class TimelineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var model: TimelineModel? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Small pictures for the clip strips, keyed by media id. */
    var thumbnails: Map<Int, Bitmap> = emptyMap()
        set(value) {
            field = value
            invalidate()
        }

    /** The finger went down on the ruler (the editor pauses playback here). */
    var onScrubStart: (() -> Unit)? = null
    /** Frame under the finger while scrubbing or after tapping empty space. */
    var onScrub: ((Long) -> Unit)? = null
    /** A clip was tapped (its id) or empty space was tapped (null). */
    var onSelect: ((Int?) -> Unit)? = null
    /** A drag finished: clip id, new start frame, new track. The editor decides whether it is allowed. */
    var onMoveClip: ((Int, Long, Int) -> Unit)? = null
    var onTrimStart: ((Int, Long) -> Unit)? = null
    var onTrimEnd: ((Int, Long) -> Unit)? = null

    private var frame = 0L
    private var durationFrames = 1L
    private var fps = 30

    // ---- view window onto the timeline
    private var pxPerFrame = 0f
    private var scrollPx = 0f
    private var scrollY = 0f
    private var revealedId = -1
    private var zoomInitialised = false

    // ---- touch state
    private enum class Mode { NONE, SCRUB, CLIP_DOWN, MOVE, TRIM_START, TRIM_END, EMPTY_DOWN, PAN, LANES, PINCH }

    private var mode = Mode.NONE
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var gestureClipId = -1
    private var gestureMoved = false        // the finger left the touch slop (a plain tap on a clip edge must not trim it)
    private var selectedAtDown = false      // the touched layer was already selected when the finger came down
    private var gestureClip: Clip? = null
    private var ghostStart = 0L
    private var ghostEnd = 0L
    private var ghostTrack = 0
    private var ghostOk = true
    private var snapPoints = LongArray(0)

    // ---- drawing helpers
    private val density = resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomAround(detector.focusX, detector.scaleFactor)
            return true
        }
    })

    private val colorViolet = ContextCompat.getColor(context, R.color.vyra_violet)
    private val colorDeep = ContextCompat.getColor(context, R.color.vyra_violet_deep)
    private val colorNeon = ContextCompat.getColor(context, R.color.vyra_mana_soft)
    private val colorBlue = ContextCompat.getColor(context, R.color.vyra_frost_deep)
    private val colorError = ContextCompat.getColor(context, R.color.vyra_error)
    private val colorNull = ContextCompat.getColor(context, R.color.vyra_layer_null)
    private val colorCamera = ContextCompat.getColor(context, R.color.vyra_layer_camera)
    private val emptyHint = context.getString(R.string.timeline_empty_hint)

    private val lanePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x14FFFFFF }
    private val rulerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.vyra_stroke)
        strokeWidth = dp(1f)
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.vyra_text_faint)
        strokeWidth = dp(1f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.vyra_text_dim)
        textSize = dp(10f)
        typeface = Typeface.MONOSPACE
    }
    private val clipPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.vyra_white)
        textSize = dp(11f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = dp(2f) }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.vyra_white) }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.vyra_text_faint)
        textSize = dp(13f)
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x55A58FFF
        strokeWidth = dp(7f)
    }
    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.vyra_white)
        strokeWidth = dp(2f)
    }
    private val endPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.vyra_text_faint)
        strokeWidth = dp(1f)
    }

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.vyra_text_faint) }
    private val linkDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.vyra_mana_soft) }
    private val keyFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.vyra_gold) }
    private val keyNowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.vyra_white) }
    private val keyOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.vyra_violet_deep)
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }
    private val keyPath = Path()
    private val allChannels = Channel.values().toList()

    private val gutter = dp(16f)
    private val rulerHeight = dp(28f)
    private val laneGap = dp(4f)
    private val handleWidth = dp(14f)
    private val clipRect = RectF()
    private val tmpRect = RectF()
    private val srcRect = Rect()
    private val dstRect = RectF()
    private val clipPath = Path()

    // ------------------------------------------------------------------------------ state from the editor

    /** Cheap to call on every screen refresh: only redraws when something changed. */
    fun setState(frame: Long, durationFrames: Long, fps: Int) {
        val safeDuration = if (durationFrames < 1L) 1L else durationFrames
        val safeFps = if (fps < 1) 1 else fps
        if (this.frame == frame && this.durationFrames == safeDuration && this.fps == safeFps) return
        val durationChanged = this.durationFrames != safeDuration
        if (mode != Mode.SCRUB) this.frame = frame
        this.durationFrames = safeDuration
        this.fps = safeFps
        if (durationChanged) clampScroll()
        if (mode == Mode.NONE) followPlayhead()
        invalidate()
    }

    // ------------------------------------------------------------------------------ geometry

    private fun lastFrame(): Long = max(1L, durationFrames - 1L)

    private fun contentFrames(): Long = max(durationFrames, model?.endFrame ?: 0L)

    private fun fitPxPerFrame(): Float {
        val usable = width - 2f * gutter
        return if (usable <= 0f) 1f else usable / max(1L, contentFrames()).toFloat()
    }

    private fun maxPxPerFrame(): Float = dp(28f)

    private fun xForFrame(f: Long): Float = gutter + f * pxPerFrame - scrollPx

    private fun frameAtX(x: Float): Long = ((x + scrollPx - gutter) / pxPerFrame).roundToInt().toLong()

    private fun laneCount(): Int {
        val used = model?.usedTracks ?: 0
        return min(TimelineModel.MAX_TRACKS, max(3, used + 1))
    }

    /** The lanes get the room below the ruler; with more lanes than fit they keep a comfortable height and scroll. */
    private fun laneHeight(): Float {
        val available = height - rulerHeight - dp(6f)
        val fitting = available / laneCount() - laneGap
        return if (fitting >= dp(21.5f)) fitting.coerceAtMost(dp(42f)) else dp(28f)
    }

    private fun lanesContentHeight(): Float = dp(4f) + laneCount() * (laneHeight() + laneGap)

    private fun maxScrollY(): Float = max(0f, lanesContentHeight() - (height - rulerHeight))

    private fun clampScrollY() {
        scrollY = scrollY.coerceIn(0f, maxScrollY())
    }

    /** Top lane = highest track number. Scrolled by [scrollY]. */
    private fun laneTop(track: Int): Float =
        rulerHeight + dp(4f) + (laneCount() - 1 - track) * (laneHeight() + laneGap) - scrollY

    private fun trackAtY(y: Float): Int {
        val row = floor((y - rulerHeight - dp(4f) + scrollY) / (laneHeight() + laneGap)).toInt()
        return (laneCount() - 1 - row).coerceIn(0, TimelineModel.MAX_TRACKS - 1)
    }

    /** Scrolls the lanes the least needed so that the lane of [track] is fully visible. */
    private fun revealTrack(track: Int) {
        val top = laneTop(track)
        val bottom = top + laneHeight()
        val viewTop = rulerHeight
        val viewBottom = height.toFloat()
        if (top < viewTop) scrollY += top - viewTop - dp(2f)
        else if (bottom > viewBottom) scrollY += bottom - viewBottom + dp(4f)
        clampScrollY()
    }

    private fun maxScroll(): Float = max(0f, 2f * gutter + contentFrames() * pxPerFrame - width)

    private fun clampScroll() {
        scrollPx = scrollPx.coerceIn(0f, maxScroll())
    }

    private fun zoomAround(focusX: Float, factor: Float) {
        if (pxPerFrame <= 0f) return
        val frameAtFocus = (focusX + scrollPx - gutter) / pxPerFrame
        pxPerFrame = (pxPerFrame * factor).coerceIn(min(fitPxPerFrame(), maxPxPerFrame()), maxPxPerFrame())
        scrollPx = gutter + frameAtFocus * pxPerFrame - focusX
        clampScroll()
        invalidate()
    }

    /** While playing, scroll so the playhead stays in view. */
    private fun followPlayhead() {
        val x = xForFrame(frame)
        if (x < gutter || x > width - gutter) {
            scrollPx = gutter + frame * pxPerFrame - width * 0.25f
            clampScroll()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!zoomInitialised && w > 0) {
            pxPerFrame = fitPxPerFrame()
            zoomInitialised = true
        }
        clampScroll()
        clampScrollY()
    }

    // ------------------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || pxPerFrame <= 0f) return
        val m = model

        // a layer that has just been selected (or added) scrolls into view once; a later manual scroll is left alone
        val selectedClip = m?.selectedClip()
        if (selectedClip == null) {
            revealedId = -1
        } else if (selectedClip.id != revealedId) {
            revealedId = selectedClip.id
            if (mode == Mode.NONE) revealTrack(selectedClip.track)
        }
        clampScrollY()

        drawRuler(canvas)

        // lanes (clipped, so scrolled-away lanes never paint over the ruler)
        canvas.save()
        tmpRect.set(0f, rulerHeight, width.toFloat(), height.toFloat())
        canvas.clipRect(tmpRect)
        val lanes = laneCount()
        val laneH = laneHeight()
        for (track in 0 until lanes) {
            val top = laneTop(track)
            tmpRect.set(gutter / 2f, top, width - gutter / 2f, top + laneH)
            canvas.drawRoundRect(tmpRect, dp(6f), dp(6f), lanePaint)
        }

        if (m == null || m.clips.isEmpty()) {
            canvas.drawText(emptyHint, gutter + dp(8f), laneTop(0) + laneH / 2f + dp(5f), hintPaint)
        } else {
            for (clip in m.clips) {
                if (mode == Mode.MOVE || mode == Mode.TRIM_START || mode == Mode.TRIM_END) {
                    if (clip.id == gestureClipId) continue   // drawn as ghost below
                }
                drawClip(canvas, clip, clip.startFrame, clip.endFrame, clip.track, clip.id == m.selectedId, 1f, false)
            }
            val dragged = gestureClip
            if (dragged != null && (mode == Mode.MOVE || mode == Mode.TRIM_START || mode == Mode.TRIM_END)) {
                drawClip(canvas, dragged, ghostStart, ghostEnd, ghostTrack, true, 0.85f, !ghostOk)
            }
        }

        canvas.restore()
        drawLaneScrollbar(canvas)

        // end of the composition
        val endX = xForFrame(durationFrames)
        if (endX < width) canvas.drawLine(endX, rulerHeight, endX, height.toFloat(), endPaint)

        // playhead
        val playheadX = xForFrame(frame)
        if (playheadX >= -dp(8f) && playheadX <= width + dp(8f)) {
            val top = dp(8f)
            val bottom = height - dp(4f)
            canvas.drawLine(playheadX, top, playheadX, bottom, glowPaint)
            canvas.drawLine(playheadX, top, playheadX, bottom, headPaint)
            canvas.drawCircle(playheadX, top, dp(5f), headPaint)
        }
    }

    /** A thin bar on the right edge, only while some lanes are out of view, so it is clear that the lanes scroll. */
    private fun drawLaneScrollbar(canvas: Canvas) {
        val overflow = maxScrollY()
        if (overflow <= 0f) return
        val viewport = height - rulerHeight
        val content = lanesContentHeight()
        val barHeight = max(dp(16f), viewport * viewport / content)
        val barTop = rulerHeight + (viewport - barHeight) * (scrollY / overflow)
        tmpRect.set(width - dp(5f), barTop, width - dp(2f), barTop + barHeight)
        barPaint.alpha = 150
        canvas.drawRoundRect(tmpRect, dp(1.5f), dp(1.5f), barPaint)
    }

    private fun drawRuler(canvas: Canvas) {
        val baseline = rulerHeight - dp(2f)
        canvas.drawLine(0f, baseline, width.toFloat(), baseline, rulerPaint)
        val step = pickStepFrames()
        val firstVisible = max(0L, frameAtX(0f) - step)
        val lastVisible = frameAtX(width.toFloat()) + step
        var f = (firstVisible / step) * step
        while (f <= lastVisible) {
            val x = xForFrame(f)
            canvas.drawLine(x, baseline - dp(6f), x, baseline, tickPaint)
            canvas.drawText(timeLabel(f), x + dp(3f), baseline - dp(9f), labelPaint)
            f += step
        }
    }

    /** Smallest "nice" distance between labels that still leaves 56 dp of room. */
    private fun pickStepFrames(): Long {
        val minSpacing = dp(56f)
        val f = fps.toLong()
        val candidates = longArrayOf(
            1, 2, 5, 10, f / 2, f, 2 * f, 5 * f, 10 * f, 15 * f, 30 * f, 60 * f, 120 * f, 300 * f, 600 * f, 1800 * f
        )
        for (c in candidates) {
            if (c >= 1L && c * pxPerFrame >= minSpacing) return c
        }
        return candidates[candidates.size - 1]
    }

    private fun timeLabel(f: Long): String {
        val totalSeconds = f / fps
        val rest = f % fps
        val base = String.format(Locale.US, "%d:%02d", totalSeconds / 60, totalSeconds % 60)
        return if (rest == 0L) base else base + String.format(Locale.US, "+%d", rest)
    }

    private fun drawClip(
        canvas: Canvas, clip: Clip, start: Long, end: Long, track: Int,
        selected: Boolean, alpha: Float, blocked: Boolean
    ) {
        val left = xForFrame(start)
        val right = xForFrame(end)
        if (right < 0f || left > width) return
        val top = laneTop(track)
        clipRect.set(left, top, max(right, left + dp(4f)), top + laneHeight())
        val isVideo = model?.mediaById(clip.mediaId)?.kind == MediaKind.VIDEO
        // a hidden layer is drawn faded: it is on the timeline but not in the picture
        val shown = if (clip.visible) alpha else alpha * 0.4f

        clipPaint.color = when {
            blocked -> colorError
            clip.kind == LayerKind.NULL -> colorNull
            clip.kind == LayerKind.CAMERA -> colorCamera
            isVideo -> colorBlue
            else -> colorDeep
        }
        clipPaint.alpha = (255 * shown).toInt()
        canvas.drawRoundRect(clipRect, dp(6f), dp(6f), clipPaint)

        // picture strip, clipped to the rounded bar
        val thumb = thumbnails[clip.mediaId]
        canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(clipRect, dp(6f), dp(6f), Path.Direction.CW)
        canvas.clipPath(clipPath)
        if (thumb != null && thumb.height > 0) {
            val tileW = max(dp(8f), thumb.width * clipRect.height() / thumb.height)
            bitmapPaint.alpha = (200 * shown).toInt()
            srcRect.set(0, 0, thumb.width, thumb.height)
            var x = clipRect.left
            val limit = min(clipRect.right, width.toFloat())
            if (x < 0f) x += ((-x) / tileW).toInt() * tileW
            while (x < limit) {
                dstRect.set(x, clipRect.top, x + tileW, clipRect.bottom)
                canvas.drawBitmap(thumb, srcRect, dstRect, bitmapPaint)
                x += tileW
            }
        }
        val label = model?.let { LayerTools.nameOf(it, clip) } ?: ""
        if (label.isNotEmpty() && clipRect.width() > dp(40f)) {
            val textX = max(clipRect.left, 0f) + dp(8f)
            clipTextPaint.alpha = (255 * shown).toInt()
            canvas.drawText(label, textX, clipRect.centerY() + dp(4f), clipTextPaint)
        }
        canvas.restore()
        if (clip.parentId != 0 && clipRect.width() > dp(14f)) {
            // linked to another layer: a small dot in the upper right corner of the bar
            linkDotPaint.alpha = (255 * shown).toInt()
            canvas.drawCircle(min(clipRect.right, width.toFloat()) - dp(7f), clipRect.top + dp(7f), dp(3f), linkDotPaint)
        }

        if (selected) {
            strokePaint.color = if (blocked) colorError else colorNeon
            canvas.drawRoundRect(clipRect, dp(6f), dp(6f), strokePaint)
            val handleH = clipRect.height() * 0.5f
            val cy = clipRect.centerY()
            tmpRect.set(clipRect.left + dp(2f), cy - handleH / 2f, clipRect.left + dp(6f), cy + handleH / 2f)
            canvas.drawRoundRect(tmpRect, dp(2f), dp(2f), handlePaint)
            tmpRect.set(clipRect.right - dp(6f), cy - handleH / 2f, clipRect.right - dp(2f), cy + handleH / 2f)
            canvas.drawRoundRect(tmpRect, dp(2f), dp(2f), handlePaint)
            if (alpha >= 1f) drawKeyframes(canvas, clip, start)
        }
    }

    /**
     * One diamond per keyframe of the clip (all properties together) along the lower edge of the bar. The one
     * under the playhead is drawn in the accent colour. Keys outside the clip (left over after a trim) are not shown.
     */
    private fun drawKeyframes(canvas: Canvas, clip: Clip, start: Long) {
        if (clip.keys.isEmpty()) return
        val localNow = frame - clip.startFrame
        val cy = clipRect.bottom - dp(9f)
        val r = dp(5f)
        for (kf in clip.keyFrames(allChannels)) {
            if (kf < 0L || kf >= clip.durationFrames) continue
            val x = xForFrame(start + kf)
            if (x < -r || x > width + r) continue
            keyPath.reset()
            keyPath.moveTo(x, cy - r)
            keyPath.lineTo(x + r, cy)
            keyPath.lineTo(x, cy + r)
            keyPath.lineTo(x - r, cy)
            keyPath.close()
            canvas.drawPath(keyPath, if (kf == localNow) keyNowPaint else keyFillPaint)
            canvas.drawPath(keyPath, keyOutlinePaint)
        }
    }

    // ------------------------------------------------------------------------------ touch

    private fun clipAt(x: Float, y: Float): Clip? {
        val m = model ?: return null
        val track = trackAtY(y)
        val top = laneTop(track)
        if (y < top || y > top + laneHeight()) return null
        // topmost first isn't needed: clips on one lane never overlap
        return m.clips.firstOrNull {
            it.track == track && x >= xForFrame(it.startFrame) - dp(6f) && x <= xForFrame(it.endFrame) + dp(6f)
        }
    }

    private fun buildSnapPoints(excludeId: Int) {
        val points = ArrayList<Long>()
        points.add(0L)
        points.add(frame)
        points.add(durationFrames)
        model?.clips?.forEach {
            if (it.id != excludeId) {
                points.add(it.startFrame)
                points.add(it.endFrame)
            }
        }
        snapPoints = points.toLongArray()
    }

    /** Moves [value] onto a nearby snap point (within 8 dp) if there is one. */
    private fun snapped(value: Long): Long {
        val threshold = max(1f, dp(8f) / pxPerFrame)
        var best = value
        var bestDistance = threshold
        for (p in snapPoints) {
            val d = abs(p - value).toFloat()
            if (d <= bestDistance) {
                bestDistance = d
                best = p
            }
        }
        return best
    }

    private fun updateGhost(x: Float, y: Float) {
        val clip = gestureClip ?: return
        val m = model ?: return
        when (mode) {
            Mode.MOVE -> {
                val deltaFrames = ((x - downX) / pxPerFrame).roundToInt().toLong()
                var start = max(0L, clip.startFrame + deltaFrames)
                val length = clip.durationFrames
                val a = snapped(start)
                val b = snapped(start + length) - length
                start = if (abs(a - start) <= abs(b - start)) a else b
                start = max(0L, start)
                ghostStart = start
                ghostEnd = start + length
                ghostTrack = trackAtY(y)
                ghostOk = m.canPlace(clip.id, ghostStart, ghostTrack)
            }
            Mode.TRIM_START -> {
                val range = m.trimStartRange(clip.id) ?: return
                val target = snapped(frameAtX(x))
                ghostStart = target.coerceIn(range.first, range.last)
                ghostEnd = clip.endFrame
                ghostTrack = clip.track
                ghostOk = true
            }
            Mode.TRIM_END -> {
                val range = m.trimEndRange(clip.id) ?: return
                val target = snapped(frameAtX(x))
                ghostEnd = target.coerceIn(range.first, range.last)
                ghostStart = clip.startFrame
                ghostTrack = clip.track
                ghostOk = true
            }
            else -> {}
        }
        invalidate()
    }

    private fun scrubTo(x: Float) {
        val target = frameAtX(x).coerceIn(0L, lastFrame())
        if (target != frame) {
            frame = target
            invalidate()
        }
        onScrub?.invoke(target)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        if (scaleDetector.isInProgress) {
            mode = Mode.PINCH
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                gestureClip = null
                gestureClipId = -1
                gestureMoved = false
                selectedAtDown = false
                if (downY < rulerHeight) {
                    mode = Mode.SCRUB
                    onScrubStart?.invoke()
                    scrubTo(downX)
                } else {
                    val clip = clipAt(downX, downY)
                    if (clip == null) {
                        mode = Mode.EMPTY_DOWN
                    } else {
                        gestureClip = clip
                        gestureClipId = clip.id
                        val selected = model?.selectedId == clip.id
                        selectedAtDown = selected
                        val nearLeft = abs(downX - xForFrame(clip.startFrame)) <= handleWidth
                        val nearRight = abs(downX - xForFrame(clip.endFrame)) <= handleWidth
                        mode = when {
                            selected && nearLeft && !nearRight -> Mode.TRIM_START
                            selected && nearRight -> Mode.TRIM_END
                            else -> Mode.CLIP_DOWN
                        }
                        if (!selected) onSelect?.invoke(clip.id)
                        if (mode != Mode.CLIP_DOWN) {
                            buildSnapPoints(clip.id)
                            updateGhost(downX, downY)
                        }
                    }
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val x = event.x
                val y = event.y
                when (mode) {
                    Mode.SCRUB -> scrubTo(x)
                    Mode.CLIP_DOWN -> if (abs(x - downX) > touchSlop || abs(y - downY) > touchSlop) {
                        if (!selectedAtDown && maxScrollY() > 0f && abs(y - downY) > 2f * abs(x - downX)) {
                            // more lanes than fit and the finger goes mostly up or down over a layer that was not selected yet:
                            // it scrolls the lanes (select the layer first to drag it to another lane)
                            mode = Mode.LANES
                        } else {
                            mode = Mode.MOVE
                            buildSnapPoints(gestureClipId)
                            updateGhost(x, y)
                        }
                    }
                    Mode.LANES -> {
                        scrollY -= y - lastY
                        clampScrollY()
                        invalidate()
                    }
                    Mode.MOVE -> updateGhost(x, y)
                    Mode.TRIM_START, Mode.TRIM_END -> {
                        if (abs(x - downX) > touchSlop) gestureMoved = true
                        updateGhost(x, y)
                    }
                    Mode.EMPTY_DOWN -> if (abs(x - downX) > touchSlop || abs(y - downY) > touchSlop) {
                        mode = Mode.PAN
                    }
                    Mode.PAN -> {
                        scrollPx -= x - lastX
                        scrollY -= y - lastY
                        clampScroll()
                        clampScrollY()
                        invalidate()
                    }
                    else -> {}
                }
                lastX = x
                lastY = y
                return true
            }
            MotionEvent.ACTION_UP -> {
                val x = event.x
                when (mode) {
                    Mode.SCRUB -> scrubTo(x)
                    Mode.EMPTY_DOWN -> {
                        onSelect?.invoke(null)
                        onScrubStart?.invoke()
                        onScrub?.invoke(frameAtX(x).coerceIn(0L, lastFrame()))
                        performClick()
                    }
                    Mode.MOVE -> if (ghostOk) onMoveClip?.invoke(gestureClipId, ghostStart, ghostTrack)
                    Mode.TRIM_START -> if (gestureMoved) onTrimStart?.invoke(gestureClipId, ghostStart)
                    Mode.TRIM_END -> if (gestureMoved) onTrimEnd?.invoke(gestureClipId, ghostEnd)
                    else -> {}
                }
                endGesture()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                endGesture()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun endGesture() {
        mode = Mode.NONE
        gestureClip = null
        gestureClipId = -1
        invalidate()
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }
}
