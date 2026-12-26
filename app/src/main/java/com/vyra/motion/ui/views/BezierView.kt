package com.vyra.motion.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.vyra.motion.R
import com.vyra.motion.data.Bez
import com.vyra.motion.data.BezPresets
import com.vyra.motion.data.BezierPad

/**
 * The ease-curve editor: the curve of one segment between two keyframes, with a dot on each of its two control
 * points. Drag a dot and the curve follows. The curve is drawn with the same maths the engine uses
 * ([Bez.progress]), so what you see is what the animation does. The faint diagonal is a straight (linear) move;
 * the two light lines mark the start (0) and the end (1) value.
 */
class BezierView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** Called with the new curve after every movement of a dot. */
    var onChanged: ((Bez) -> Unit)? = null

    var bez: Bez = BezPresets.EASE
        set(value) {
            val clean = value.normalized()
            if (field != clean) {
                field = clean
                invalidate()
            }
        }

    private val density = resources.displayMetrics.density
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val diagonalPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotRim = Paint(Paint.ANTI_ALIAS_FLAG)
    private val endPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    private var grabbed = BezierPad.Handle.NONE
    private var grabDx = 0f
    private var grabDy = 0f

    init {
        setBackgroundResource(R.drawable.bg_inset)
        gridPaint.color = ContextCompat.getColor(context, R.color.vyra_stroke_dim)
        gridPaint.strokeWidth = density
        edgePaint.color = ContextCompat.getColor(context, R.color.vyra_stroke)
        edgePaint.strokeWidth = 1.5f * density
        diagonalPaint.color = ContextCompat.getColor(context, R.color.vyra_text_faint)
        diagonalPaint.strokeWidth = density
        curvePaint.color = ContextCompat.getColor(context, R.color.vyra_violet)
        curvePaint.style = Paint.Style.STROKE
        curvePaint.strokeWidth = 3f * density
        curvePaint.strokeCap = Paint.Cap.ROUND
        curvePaint.strokeJoin = Paint.Join.ROUND
        stemPaint.color = ContextCompat.getColor(context, R.color.vyra_mana_soft)
        stemPaint.strokeWidth = 1.5f * density
        dotPaint.color = ContextCompat.getColor(context, R.color.vyra_white)
        dotRim.color = ContextCompat.getColor(context, R.color.vyra_violet)
        dotRim.style = Paint.Style.STROKE
        dotRim.strokeWidth = 2.5f * density
        endPaint.color = ContextCompat.getColor(context, R.color.vyra_gold)
    }

    private fun box(): BezierPad.Box {
        val pad = 22f * density
        return BezierPad.Box(pad, 14f * density, width - 2f * pad, height - 28f * density)
    }

    override fun onDraw(canvas: Canvas) {
        val box = box()
        val left = box.left
        val right = box.left + box.width
        // grid: quarters of time, the start value (0) and the end value (1)
        for (i in 0..4) {
            val x = BezierPad.pixelX(i / 4f, box)
            canvas.drawLine(x, box.top, x, box.top + box.height, gridPaint)
        }
        val y0 = BezierPad.pixelY(0f, box)
        val y1 = BezierPad.pixelY(1f, box)
        canvas.drawLine(left, y0, right, y0, edgePaint)
        canvas.drawLine(left, y1, right, y1, edgePaint)
        canvas.drawLine(left, y0, right, y1, diagonalPaint)

        // the control lines
        val p1x = BezierPad.pixelX(bez.x1, box)
        val p1y = BezierPad.pixelY(bez.y1, box)
        val p2x = BezierPad.pixelX(bez.x2, box)
        val p2y = BezierPad.pixelY(bez.y2, box)
        canvas.drawLine(left, y0, p1x, p1y, stemPaint)
        canvas.drawLine(right, y1, p2x, p2y, stemPaint)

        // the curve, sampled with the engine's own maths
        path.reset()
        val steps = 64
        for (i in 0..steps) {
            val t = i.toDouble() / steps
            val x = BezierPad.pixelX(t.toFloat(), box)
            val y = BezierPad.pixelY(bez.progress(t).toFloat(), box)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, curvePaint)

        // the two keyframes at the ends, then the two dots
        canvas.drawCircle(left, y0, 5f * density, endPaint)
        canvas.drawCircle(right, y1, 5f * density, endPaint)
        canvas.drawCircle(p1x, p1y, 10f * density, dotPaint)
        canvas.drawCircle(p1x, p1y, 10f * density, dotRim)
        canvas.drawCircle(p2x, p2y, 10f * density, dotPaint)
        canvas.drawCircle(p2x, p2y, 10f * density, dotRim)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val box = box()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val hit = BezierPad.pick(event.x, event.y, bez, box, 30f * density)
                if (hit != BezierPad.Handle.NONE) {
                    // grab the dot where it is: it does not jump under the finger
                    grabbed = hit
                    grabDx = handleX(hit, box) - event.x
                    grabDy = handleY(hit, box) - event.y
                } else {
                    // a touch away from both dots pulls the nearer one to the finger
                    grabbed = BezierPad.nearest(event.x, event.y, bez, box)
                    grabDx = 0f
                    grabDy = 0f
                    move(event.x, event.y, box)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (grabbed != BezierPad.Handle.NONE) move(event.x, event.y, box)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                grabbed = BezierPad.Handle.NONE
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handleX(handle: BezierPad.Handle, box: BezierPad.Box): Float =
        BezierPad.pixelX(if (handle == BezierPad.Handle.FIRST) bez.x1 else bez.x2, box)

    private fun handleY(handle: BezierPad.Handle, box: BezierPad.Box): Float =
        BezierPad.pixelY(if (handle == BezierPad.Handle.FIRST) bez.y1 else bez.y2, box)

    private fun move(touchX: Float, touchY: Float, box: BezierPad.Box) {
        val next = BezierPad.moved(bez, grabbed, touchX + grabDx, touchY + grabDy, box)
        if (next != bez) {
            bez = next
            onChanged?.invoke(next)
        }
    }
}
