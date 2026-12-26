package com.vyra.motion.ui

import com.vyra.motion.R
import com.vyra.motion.data.ClipProperty
import com.vyra.motion.data.Interp

/** The words for the easing button and the number boxes (shared by the property strip and the Move & Transform screen). */
internal fun easeLabelRes(interp: Interp): Int = when (interp) {
    Interp.LINEAR -> R.string.ease_linear
    Interp.EASE -> R.string.ease_smooth
    Interp.EASE_IN -> R.string.ease_in
    Interp.EASE_OUT -> R.string.ease_out
    Interp.HOLD -> R.string.ease_hold
    Interp.BEZIER -> R.string.ease_curve
}

/** Name of a property in a number box. */
internal fun fieldLabelRes(property: ClipProperty): Int = when (property) {
    ClipProperty.POSITION_X -> R.string.field_x
    ClipProperty.POSITION_Y -> R.string.field_y
    ClipProperty.WIDTH -> R.string.field_width
    ClipProperty.HEIGHT -> R.string.field_height
    ClipProperty.TURNS -> R.string.field_turns
    ClipProperty.DEGREES -> R.string.field_degrees
    ClipProperty.PIVOT_X -> R.string.field_pivot_x
    ClipProperty.PIVOT_Y -> R.string.field_pivot_y
    ClipProperty.OPACITY -> R.string.field_opacity
    else -> R.string.prop_opacity
}
