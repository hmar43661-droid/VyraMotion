package com.vyra.motion.data

import kotlin.math.hypot

/**
 * The geometry of the curve editor: where a curve point is on the screen and which handle a finger is on.
 * Time (x) runs 0..1 left to right; the value (y) runs from [Y_BOTTOM] at the bottom edge to [Y_TOP] at the top
 * edge, so a curve may swing past the start and end value (overshoot) and still be fully visible.
 * No Android classes here, so it is unit-tested.
 */
object BezierPad {
    const val Y_TOP = 1.6f
    const val Y_BOTTOM = -0.6f

    /** The drawing area inside the view, in pixels. */
    data class Box(val left: Float, val top: Float, val width: Float, val height: Float)

    enum class Handle { NONE, FIRST, SECOND }

    fun pixelX(x: Float, box: Box): Float = box.left + x * box.width

    fun pixelY(y: Float, box: Box): Float = box.top + (Y_TOP - y) / (Y_TOP - Y_BOTTOM) * box.height

    fun curveX(pixelX: Float, box: Box): Float = ((pixelX - box.left) / box.width).coerceIn(0f, 1f)

    fun curveY(pixelY: Float, box: Box): Float =
        (Y_TOP - (pixelY - box.top) / box.height * (Y_TOP - Y_BOTTOM)).coerceIn(Y_BOTTOM, Y_TOP)

    /** The handle within [radius] pixels of the touch (the nearer one when both are), or NONE. */
    fun pick(touchX: Float, touchY: Float, bez: Bez, box: Box, radius: Float): Handle {
        val first = hypot(touchX - pixelX(bez.x1, box), touchY - pixelY(bez.y1, box))
        val second = hypot(touchX - pixelX(bez.x2, box), touchY - pixelY(bez.y2, box))
        return when {
            first > radius && second > radius -> Handle.NONE
            first <= second -> Handle.FIRST
            else -> Handle.SECOND
        }
    }

    /** The handle nearest to the touch, however far away. */
    fun nearest(touchX: Float, touchY: Float, bez: Bez, box: Box): Handle {
        val first = hypot(touchX - pixelX(bez.x1, box), touchY - pixelY(bez.y1, box))
        val second = hypot(touchX - pixelX(bez.x2, box), touchY - pixelY(bez.y2, box))
        return if (first <= second) Handle.FIRST else Handle.SECOND
    }

    /** The curve after [handle] has been dragged so that its dot is at the pixel ([pixelX], [pixelY]). Rounded like the engine reads it. */
    fun moved(bez: Bez, handle: Handle, pixelX: Float, pixelY: Float, box: Box): Bez {
        val x = curveX(pixelX, box)
        val y = curveY(pixelY, box)
        return when (handle) {
            Handle.FIRST -> Bez.of(x, y, bez.x2, bez.y2)
            Handle.SECOND -> Bez.of(bez.x1, bez.y1, x, y)
            Handle.NONE -> bez
        }
    }

    /** The text under the curve, in the notation designers know from CSS: cubic-bezier(0.42, 0, 0.58, 1). */
    fun readout(bez: Bez): String {
        val n = bez.normalized()
        return "cubic-bezier(" + TimelineModel.num(n.x1) + ", " + TimelineModel.num(n.y1) + ", " +
            TimelineModel.num(n.x2) + ", " + TimelineModel.num(n.y2) + ")"
    }
}
