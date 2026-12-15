package com.vyra.motion.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.vyra.motion.R
import com.vyra.motion.data.RulerMath
import com.vyra.motion.data.RulerSpec
import kotlin.math.roundToInt

/**
 * A tape-measure ruler: the number under the centre line is the value. Dragging moves the tape with the
 * finger. The view draws [value] and reports the horizontal drag in pixels; the editor decides the new
 * value (see RulerMath) and calls [value] again with what the model now holds.
 */
class RulerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    interface Listener {
        fun onRulerStart()
        fun onRulerDrag(dragPx: Float)
        fun onRulerEnd()
    }

    var listener: Listener? = null

    /** The number under the centre line (display units, e.g. percent). */
    var value: Float = 0f
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    var spec: RulerSpec = RulerSpec(3f, 5, 2)
        set(v) {
            field = v
            invalidate()
        }

    var hint: String = ""
        set(v) {
            field = v
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val minorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val majorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val centrePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var downX = 0f
    private var touching = false

    /** Finger travel (pixels) per unit of value. */
    val pxPerUnit: Float get() = spec.dpPerUnit * density

    init {
        setBackgroundResource(R.drawable.bg_inset)
        minorPaint.color = ContextCompat.getColor(context, R.color.vyra_text_faint)
        minorPaint.strokeWidth = density
        majorPaint.color = ContextCompat.getColor(context, R.color.vyra_text_dim)
        majorPaint.strokeWidth = 1.5f * density
        labelPaint.color = ContextCompat.getColor(context, R.color.vyra_text_dim)
        labelPaint.textSize = 10f * density
        labelPaint.textAlign = Paint.Align.CENTER
        centrePaint.color = ContextCompat.getColor(context, R.color.vyra_mana_soft)
        centrePaint.strokeWidth = 2.5f * density
        hintPaint.color = ContextCompat.getColor(context, R.color.vyra_text_dim)
        hintPaint.textSize = 12f * density
        hintPaint.textAlign = Paint.Align.CENTER
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val mid = h * 0.52f
        for (tick in RulerMath.ticks(value, pxPerUnit, w, spec.stepUnits, spec.majorEvery)) {
            if (tick.major) {
                canvas.drawLine(tick.x, mid - 22f * density, tick.x, mid + 22f * density, majorPaint)
                canvas.drawText(tick.value.toString(), tick.x, mid + 38f * density, labelPaint)
            } else {
                canvas.drawLine(tick.x, mid - 12f * density, tick.x, mid + 12f * density, minorPaint)
            }
        }
        canvas.drawLine(w / 2f, 6f * density, w / 2f, h - 6f * density, centrePaint)
        if (!touching && hint.isNotEmpty()) canvas.drawText(hint, w / 2f, 20f * density, hintPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = event.x
                touching = true
                listener?.onRulerStart()
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (touching) listener?.onRulerDrag(event.x - downX)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (touching) {
                    touching = false
                    listener?.onRulerEnd()
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** The value as the centre label would read it (for tests and accessibility). */
    fun valueLabel(): String = value.roundToInt().toString()
}
