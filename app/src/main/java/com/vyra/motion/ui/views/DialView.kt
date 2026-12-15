package com.vyra.motion.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.vyra.motion.R
import com.vyra.motion.data.DialMath
import com.vyra.motion.data.DialTracker
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.cos

/**
 * A rotation dial. Put a finger anywhere outside the small centre and turn it round the centre: the
 * rotation follows the finger, turn after turn (a full circle adds 360 degrees, the other way takes it away).
 * [degrees] is the TOTAL rotation (several turns allowed); the white handle shows it modulo one turn.
 */
class DialView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    interface Listener {
        fun onDialStart()
        fun onDialRotate(totalDegrees: Float)
        fun onDialEnd()
    }

    var listener: Listener? = null

    var degrees: Float = 0f
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    private val density = resources.displayMetrics.density
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val majorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handleRim = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var tracker: DialTracker? = null

    init {
        setBackgroundResource(R.drawable.bg_inset)
        ringPaint.color = ContextCompat.getColor(context, R.color.vyra_stroke)
        ringPaint.style = Paint.Style.STROKE
        ringPaint.strokeWidth = 3f * density
        tickPaint.color = ContextCompat.getColor(context, R.color.vyra_text_faint)
        tickPaint.strokeWidth = density
        majorTickPaint.color = ContextCompat.getColor(context, R.color.vyra_text_dim)
        majorTickPaint.strokeWidth = 2f * density
        handlePaint.color = ContextCompat.getColor(context, R.color.vyra_white)
        handleRim.color = ContextCompat.getColor(context, R.color.vyra_mana_soft)
        handleRim.style = Paint.Style.STROKE
        handleRim.strokeWidth = 2f * density
        textPaint.color = ContextCompat.getColor(context, R.color.vyra_text)
        textPaint.textSize = 16f * density
        textPaint.textAlign = Paint.Align.CENTER
        boxPaint.color = ContextCompat.getColor(context, R.color.vyra_surface_2)
    }

    private fun radius(): Float = min(width, height) / 2f - 12f * density

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = radius()
        canvas.drawCircle(cx, cy, r, ringPaint)
        for (i in 0 until 24) {
            val a = Math.toRadians(i * 15.0)
            val major = i % 6 == 0
            val inner = r - (if (major) 11f else 6f) * density
            val p = if (major) majorTickPaint else tickPaint
            canvas.drawLine(
                cx + (sin(a) * inner).toFloat(), cy - (cos(a) * inner).toFloat(),
                cx + (sin(a) * (r - 2f * density)).toFloat(), cy - (cos(a) * (r - 2f * density)).toFloat(), p
            )
        }
        val ha = Math.toRadians(DialMath.handleAngle(degrees).toDouble())
        val hx = cx + (sin(ha) * r).toFloat()
        val hy = cy - (cos(ha) * r).toFloat()
        canvas.drawCircle(hx, hy, 9f * density, handlePaint)
        canvas.drawCircle(hx, hy, 9f * density, handleRim)

        val label = String.format(Locale.US, "%d°", degrees.roundToInt())
        val halfW = textPaint.measureText(label) / 2f + 12f * density
        val halfH = 16f * density
        canvas.drawRoundRect(cx - halfW, cy - halfH, cx + halfW, cy + halfH, 10f * density, 10f * density, boxPaint)
        canvas.drawText(label, cx, cy - (textPaint.ascent() + textPaint.descent()) / 2f, textPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        val cx = width / 2f
        val cy = height / 2f
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                // too close to the centre the angle jumps around: ignore those touches
                if (hypot(event.x - cx, event.y - cy) < 0.22f * radius()) return true
                listener?.onDialStart()
                tracker = DialTracker(degrees, DialMath.angleOf(cx, cy, event.x, event.y))
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val t = tracker ?: return true
                if (hypot(event.x - cx, event.y - cy) < 0.22f * radius()) return true
                val v = t.move(DialMath.angleOf(cx, cy, event.x, event.y))
                degrees = v
                listener?.onDialRotate(v)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (tracker != null) {
                    tracker = null
                    listener?.onDialEnd()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
