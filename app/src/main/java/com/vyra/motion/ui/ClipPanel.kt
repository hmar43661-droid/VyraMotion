package com.vyra.motion.ui

import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import com.vyra.motion.R
import com.vyra.motion.data.Clip
import com.vyra.motion.data.ClipProps
import com.vyra.motion.ui.views.ChipRow
import java.util.Locale
import kotlin.math.roundToInt

/** The numbers a clip can be given with the slider. Each one knows its range and how it maps onto [ClipProps]. */
enum class ClipProperty(val labelRes: Int) {
    OPACITY(R.string.prop_opacity),
    POSITION_X(R.string.prop_pos_x),
    POSITION_Y(R.string.prop_pos_y),
    SCALE(R.string.prop_scale),
    ROTATION(R.string.prop_rotation);

    /** Slider range in display units. Position limits depend on the project size. */
    fun min(projectWidth: Int, projectHeight: Int): Int = when (this) {
        OPACITY -> 0
        POSITION_X -> -projectWidth
        POSITION_Y -> -projectHeight
        SCALE -> 1
        ROTATION -> -360
    }

    fun max(projectWidth: Int, projectHeight: Int): Int = when (this) {
        OPACITY -> 100
        POSITION_X -> projectWidth
        POSITION_Y -> projectHeight
        SCALE -> 400
        ROTATION -> 360
    }

    fun defaultValue(): Float = when (this) {
        OPACITY -> 100f
        POSITION_X, POSITION_Y, ROTATION -> 0f
        SCALE -> 100f
    }

    /** The property's value in display units. */
    fun read(p: ClipProps): Float = when (this) {
        OPACITY -> p.opacity * 100f
        POSITION_X -> p.posX
        POSITION_Y -> p.posY
        SCALE -> p.scaleX
        ROTATION -> p.rotation
    }

    fun write(p: ClipProps, value: Float): ClipProps = when (this) {
        OPACITY -> p.copy(opacity = value / 100f)
        POSITION_X -> p.copy(posX = value)
        POSITION_Y -> p.copy(posY = value)
        SCALE -> p.copy(scaleX = value, scaleY = value)
        ROTATION -> p.copy(rotation = value)
    }

    fun format(value: Float): String = when (this) {
        OPACITY, SCALE -> String.format(Locale.US, "%d%%", value.roundToInt())
        POSITION_X, POSITION_Y -> String.format(Locale.US, "%d px", value.roundToInt())
        ROTATION -> String.format(Locale.US, "%d°", value.roundToInt())
    }
}

/**
 * The strip under the timeline that appears while a clip is selected: one chip per property and one
 * slider for the chosen property. Dragging the slider changes the clip live; one drag is one undo step.
 */
class ClipPanel(
    private val root: View,
    private val chips: ChipRow,
    private val seek: SeekBar,
    private val valueText: TextView,
    private val resetButton: View,
    private val projectWidth: Int,
    private val projectHeight: Int,
    private val host: Host
) {
    interface Host {
        /** The finger touched the slider: start one undo step. */
        fun onGestureStart(clipId: Int)

        /** The slider moved: apply [value] (display units) to the property of the clip, live. */
        fun onValue(clipId: Int, property: ClipProperty, value: Float)

        /** The Reset button: put the property back to its default as one undo step. */
        fun onReset(clipId: Int, property: ClipProperty)
    }

    private val properties = ClipProperty.values()
    private var property = ClipProperty.OPACITY
    private var clip: Clip? = null
    private var dragging = false

    init {
        chips.chipHeightDp = 36
        chips.setOptions(properties.map { root.context.getString(it.labelRes) }, 0)
        chips.onSelected = { index ->
            property = properties[index]
            configureSlider()
            refreshFromClip()
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val c = clip ?: return
                val value = (progress + property.min(projectWidth, projectHeight)).toFloat()
                valueText.text = property.format(value)
                host.onValue(c.id, property, value)
            }

            override fun onStartTrackingTouch(bar: SeekBar) {
                val c = clip ?: return
                dragging = true
                host.onGestureStart(c.id)
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                dragging = false
            }
        })
        resetButton.setOnClickListener {
            val c = clip ?: return@setOnClickListener
            host.onReset(c.id, property)
        }
        configureSlider()
    }

    /** Shows the panel for [selected], or hides it when nothing is selected. */
    fun bind(selected: Clip?) {
        clip = selected
        root.visibility = if (selected == null) View.GONE else View.VISIBLE
        if (selected != null && !dragging) refreshFromClip()
    }

    private fun configureSlider() {
        val min = property.min(projectWidth, projectHeight)
        val max = property.max(projectWidth, projectHeight)
        seek.max = max - min
    }

    private fun refreshFromClip() {
        val c = clip ?: return
        val value = property.read(c.props)
        val min = property.min(projectWidth, projectHeight)
        seek.progress = (value.roundToInt() - min).coerceIn(0, seek.max)
        valueText.text = property.format(value)
    }
}
