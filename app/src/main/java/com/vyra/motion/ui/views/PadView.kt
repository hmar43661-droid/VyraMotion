package com.vyra.motion.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.vyra.motion.R

/**
 * A touch pad: put a finger down and drag; the view reports how far the finger is from where it went down.
 * Used by the Move tool (the layer follows the finger) and the Pivot tool. It only reports distances in
 * pixels; the editor turns them into project units (see PadMath).
 */
class PadView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    interface Listener {
        fun onPadStart()
        fun onPadMove(dxPx: Float, dyPx: Float)
        fun onPadEnd()
    }

    var listener: Listener? = null

    /** The line of text in the middle ("Swipe here to move the layer"). */
    var hint: String = ""
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var downX = 0f
    private var downY = 0f
    private var nowX = 0f
    private var nowY = 0f
    private var touching = false

    init {
        setBackgroundResource(R.drawable.bg_inset)
        gridPaint.color = ContextCompat.getColor(context, R.color.vyra_stroke)
        gridPaint.strokeWidth = density
        axisPaint.color = ContextCompat.getColor(context, R.color.vyra_text_faint)
        axisPaint.strokeWidth = density * 1.5f
        hintPaint.color = ContextCompat.getColor(context, R.color.vyra_text_dim)
        hintPaint.textSize = 13f * density
        hintPaint.textAlign = Paint.Align.CENTER
        trailPaint.color = ContextCompat.getColor(context, R.color.vyra_violet)
        trailPaint.strokeWidth = 2f * density
        dotPaint.color = ContextCompat.getColor(context, R.color.vyra_mana_soft)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val step = 24f * density
        var x = w / 2f % step
        while (x < w) {
            canvas.drawLine(x, 0f, x, h, gridPaint)
            x += step
        }
        var y = h / 2f % step
        while (y < h) {
            canvas.drawLine(0f, y, w, y, gridPaint)
            y += step
        }
        canvas.drawLine(w / 2f, 0f, w / 2f, h, axisPaint)
        canvas.drawLine(0f, h / 2f, w, h / 2f, axisPaint)
        if (!touching && hint.isNotEmpty()) {
            canvas.drawText(hint, w / 2f, h / 2f - (hintPaint.ascent() + hintPaint.descent()) / 2f - 14f * density, hintPaint)
        }
        if (touching) {
            canvas.drawLine(downX, downY, nowX, nowY, trailPaint)
            canvas.drawCircle(downX, downY, 4f * density, trailPaint)
            canvas.drawCircle(nowX, nowY, 9f * density, dotPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = event.x
                downY = event.y
                nowX = downX
                nowY = downY
                touching = true
                listener?.onPadStart()
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!touching) return true
                nowX = event.x
                nowY = event.y
                listener?.onPadMove(nowX - downX, nowY - downY)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (touching) {
                    touching = false
                    listener?.onPadEnd()
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
