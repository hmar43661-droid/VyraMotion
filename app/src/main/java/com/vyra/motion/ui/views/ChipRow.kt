package com.vyra.motion.ui.views

import android.content.Context
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.vyra.motion.R

/**
 * A row of equally wide option chips where exactly one is selected
 * (used for resolution, aspect ratio, frame rate and duration).
 */
class ChipRow @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private val chips = ArrayList<TextView>()

    /** Called with the index of the chip the user tapped. */
    var onSelected: ((Int) -> Unit)? = null

    var selectedIndex: Int = -1
        private set

    /** Height of each chip. Set before [setOptions]. */
    var chipHeightDp: Int = 44

    /**
     * When true the chips keep their natural width (the row is meant to sit inside a HorizontalScrollView)
     * instead of sharing the width equally. Set before [setOptions].
     */
    var scrollable: Boolean = false

    init {
        orientation = HORIZONTAL
    }

    fun setOptions(labels: List<String>, selected: Int) {
        removeAllViews()
        chips.clear()
        val density = resources.displayMetrics.density
        val gap = (3 * density).toInt()
        val chipHeight = (chipHeightDp * density).toInt()
        for ((index, label) in labels.withIndex()) {
            val chip = TextView(context)
            chip.text = label
            chip.gravity = Gravity.CENTER
            chip.textSize = 14f
            chip.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            chip.setTextColor(resources.getColorStateList(R.color.chip_text, context.theme))
            chip.setBackgroundResource(R.drawable.bg_chip)
            chip.isClickable = true
            chip.isFocusable = true
            val params = if (scrollable) {
                chip.setPadding((14 * density).toInt(), 0, (14 * density).toInt(), 0)
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, chipHeight)
            } else {
                LinearLayout.LayoutParams(0, chipHeight, 1f)
            }
            params.marginStart = if (index == 0) 0 else gap
            params.marginEnd = if (index == labels.size - 1) 0 else gap
            chip.layoutParams = params
            chip.setOnClickListener { select(index, true) }
            addView(chip)
            chips.add(chip)
        }
        select(selected, false)
    }

    /** No chip is selected (the options act like buttons; none is the current one). */
    fun clearSelection() {
        selectedIndex = -1
        for (chip in chips) chip.isSelected = false
    }

    fun select(index: Int, notify: Boolean) {
        if (index < 0 || index >= chips.size) return
        selectedIndex = index
        for ((i, chip) in chips.withIndex()) chip.isSelected = (i == index)
        if (notify) onSelected?.invoke(index)
    }
}
