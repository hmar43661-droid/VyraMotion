package com.vyra.motion.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.vyra.motion.R
import java.util.Locale

/**
 * Phase 1 timeline: a time ruler, one bar for the whole composition and a draggable playhead.
 *
 * Touch and drag anywhere to move the playhead. The view reports the chosen frame through
 * [onScrub]; the engine then seeks and the real position comes back through [setState].
 * (Multiple layers, trimming, zoom and snapping arrive in Phase 2.)
 */
class TimelineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** Called when the finger first touches the timeline (the editor pauses playback here). */
    var onScrubStart: (() -> Unit)? = null

    /** Called with the frame under the finger while dragging. */
    var onScrub: ((Long) -> Unit)? = null

    private var frame = 0L
    private var durationFrames = 1L
    private var fps = 30
    private var scrubbing = false

    private val density = resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density

    private val colorViolet = ContextCompat.getColor(context, R.color.vyra_violet)
    private val colorNeon = ContextCompat.getColor(context, R.color.vyra_neon)
    private val colorBlue = ContextCompat.getColor(context, R.color.vyra_blue)
    private val trackLabel = context.getString(R.string.timeline_track_label)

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
        textSize = dp(11f)
        typeface = Typeface.MONOSPACE
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.vyra_white)
        textSize = dp(13f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val playedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x33FFFFFF
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x558B5CF6
        strokeWidth = dp(8f)
    }
    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.vyra_white)
        strokeWidth = dp(2f)
    }

    private val sidePadding = dp(16f)
    private val rulerBaseline = dp(30f)
    private val trackRect = RectF()
    private val playedRect = RectF()

    private val stepCandidates = intArrayOf(1, 2, 5, 10, 15, 30, 60, 120, 300, 600)

    /** Updates what is drawn. Cheap to call every screen refresh: it only redraws when something changed. */
    fun setState(frame: Long, durationFrames: Long, fps: Int) {
        val safeDuration = if (durationFrames < 1L) 1L else durationFrames
        val safeFps = if (fps < 1) 1 else fps
        if (this.frame == frame && this.durationFrames == safeDuration && this.fps == safeFps) return
        // While the finger is down, the finger is the source of truth.
        if (!scrubbing) this.frame = frame
        this.durationFrames = safeDuration
        this.fps = safeFps
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        trackRect.set(sidePadding, dp(40f), w - sidePadding, dp(40f) + dp(52f))
        trackPaint.shader = LinearGradient(
            trackRect.left, 0f, trackRect.right, 0f,
            intArrayOf(colorViolet, colorNeon, colorBlue), null, Shader.TileMode.CLAMP
        )
    }

    private fun lastFrame(): Long = if (durationFrames > 1L) durationFrames - 1L else 1L

    private fun xForFrame(f: Long): Float {
        val width = trackRect.width()
        return trackRect.left + (f.toFloat() / lastFrame().toFloat()) * width
    }

    private fun pickStepSeconds(totalSeconds: Float): Int {
        val minSpacing = dp(56f)
        for (step in stepCandidates) {
            val spacing = if (totalSeconds <= 0f) minSpacing else step / totalSeconds * trackRect.width()
            if (spacing >= minSpacing) return step
        }
        return stepCandidates[stepCandidates.size - 1]
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (trackRect.width() <= 0f) return

        // ---- ruler ----
        canvas.drawLine(trackRect.left, rulerBaseline, trackRect.right, rulerBaseline, rulerPaint)
        val totalSeconds = lastFrame().toFloat() / fps
        val step = pickStepSeconds(totalSeconds)
        var t = 0
        while (t.toLong() * fps <= lastFrame()) {
            val x = xForFrame(t.toLong() * fps)
            canvas.drawLine(x, rulerBaseline - dp(7f), x, rulerBaseline, tickPaint)
            val label = String.format(Locale.US, "%d:%02d", t / 60, t % 60)
            canvas.drawText(label, x + dp(3f), rulerBaseline - dp(10f), labelPaint)
            t += step
        }

        // ---- composition bar ----
        val radius = dp(10f)
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint)
        val playheadX = xForFrame(frame)
        playedRect.set(trackRect.left, trackRect.top, playheadX, trackRect.bottom)
        canvas.save()
        canvas.clipRect(playedRect)
        canvas.drawRoundRect(trackRect, radius, radius, playedPaint)
        canvas.restore()
        canvas.drawText(trackLabel, trackRect.left + dp(12f), trackRect.centerY() + dp(5f), trackTextPaint)

        // ---- playhead ----
        val top = dp(14f)
        val bottom = height - dp(8f)
        canvas.drawLine(playheadX, top, playheadX, bottom, glowPaint)
        canvas.drawLine(playheadX, top, playheadX, bottom, headPaint)
        canvas.drawCircle(playheadX, top, dp(6f), headPaint)
    }

    private fun scrubTo(x: Float) {
        val width = trackRect.width()
        if (width <= 0f) return
        val fraction = ((x - trackRect.left) / width).coerceIn(0f, 1f)
        val target = Math.round(fraction * lastFrame().toFloat()).toLong()
        if (target != frame) {
            frame = target
            invalidate()
        }
        onScrub?.invoke(target)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                scrubbing = true
                onScrubStart?.invoke()
                scrubTo(event.x)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                scrubTo(event.x)
                return true
            }
            MotionEvent.ACTION_UP -> {
                scrubTo(event.x)
                scrubbing = false
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                scrubbing = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }
}
