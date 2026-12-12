package com.vyra.motion.ui

import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import com.vyra.motion.R
import com.vyra.motion.data.Clip
import com.vyra.motion.data.ClipEditor
import com.vyra.motion.data.ClipProperty
import com.vyra.motion.data.Interp
import com.vyra.motion.ui.views.ChipRow
import kotlin.math.roundToInt

/**
 * The strip under the timeline that appears while a clip is selected:
 *  - one chip per property (scrolls sideways) and one slider for the chosen property,
 *  - the keyframe row: stopwatch (animate on/off), previous key, diamond (key at the playhead on/off),
 *    next key, and the easing of the segment that starts at the playhead.
 *
 * The panel only shows what the model says and reports what the user pressed; [Host] changes the model.
 * Call [bind] again after every change of the model, of the selection or of the playhead.
 */
class ClipPanel(
    private val root: View,
    private val chips: ChipRow,
    private val seek: SeekBar,
    private val valueText: TextView,
    private val resetButton: View,
    private val stopwatch: View,
    private val keyPrev: View,
    private val keyToggle: View,
    private val keyNext: View,
    private val keyEase: TextView,
    private val projectWidth: Int,
    private val projectHeight: Int,
    private val host: Host
) {
    interface Host {
        /** The first real movement of a slider drag: start one undo step (the whole drag is one step). */
        fun onGestureStart(clipId: Int, property: ClipProperty)

        /** The slider moved: apply [value] (display units) to the property, live. */
        fun onValue(clipId: Int, property: ClipProperty, value: Float)

        /** The Reset button: no keyframes, default value, one undo step. */
        fun onReset(clipId: Int, property: ClipProperty)

        /** The stopwatch: animate this property on or off. */
        fun onStopwatch(clipId: Int, property: ClipProperty)

        /** The diamond: a keyframe at the playhead on or off. */
        fun onKey(clipId: Int, property: ClipProperty)

        /** The arrows: move the playhead to the previous or next keyframe of this property. */
        fun onJump(clipId: Int, property: ClipProperty, forward: Boolean)

        /** The easing button: next easing for the segment that starts at the playhead. */
        fun onEase(clipId: Int, property: ClipProperty)
    }

    private val properties = ClipProperty.values()
    private var property = ClipProperty.OPACITY
    private var clip: Clip? = null
    private var frame = 0L
    private var dragging = false
    private var gestureStarted = false
    private var startProgress = 0

    init {
        chips.chipHeightDp = 36
        chips.scrollable = true
        chips.setOptions(properties.map { root.context.getString(labelRes(it)) }, 0)
        chips.onSelected = { index ->
            property = properties[index]
            configureSlider()
            clip?.let { refreshViews(it) }
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val c = clip ?: return
                if (!gestureStarted) {
                    // a touch that has not moved the value yet must not leave an empty undo step behind
                    if (progress == startProgress) return
                    gestureStarted = true
                    host.onGestureStart(c.id, property)
                }
                host.onValue(c.id, property, (progress + property.min(projectWidth, projectHeight)).toFloat())
            }

            override fun onStartTrackingTouch(bar: SeekBar) {
                dragging = true
                gestureStarted = false
                startProgress = bar.progress
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                dragging = false
                gestureStarted = false
                clip?.let { refreshViews(it) }
            }
        })
        resetButton.setOnClickListener { act { host.onReset(it, property) } }
        stopwatch.setOnClickListener { act { host.onStopwatch(it, property) } }
        keyToggle.setOnClickListener { act { host.onKey(it, property) } }
        keyPrev.setOnClickListener { act { host.onJump(it, property, false) } }
        keyNext.setOnClickListener { act { host.onJump(it, property, true) } }
        keyEase.setOnClickListener { act { host.onEase(it, property) } }
        configureSlider()
    }

    /**
     * Shows the panel for [selected] with the playhead at [frame] (a timeline frame), or hides it when
     * nothing is selected. Cheap enough to call on every frame of playback.
     */
    fun bind(selected: Clip?, frame: Long) {
        clip = selected
        this.frame = frame
        root.visibility = if (selected == null) View.GONE else View.VISIBLE
        if (selected != null) refreshViews(selected)
    }

    private fun act(action: (clipId: Int) -> Unit) {
        val c = clip ?: return
        action(c.id)
    }

    private fun labelRes(p: ClipProperty): Int = when (p) {
        ClipProperty.OPACITY -> R.string.prop_opacity
        ClipProperty.POSITION_X -> R.string.prop_pos_x
        ClipProperty.POSITION_Y -> R.string.prop_pos_y
        ClipProperty.SCALE -> R.string.prop_scale
        ClipProperty.WIDTH -> R.string.prop_width
        ClipProperty.HEIGHT -> R.string.prop_height
        ClipProperty.TURNS -> R.string.prop_turns
        ClipProperty.DEGREES -> R.string.prop_degrees
        ClipProperty.PIVOT_X -> R.string.prop_pivot_x
        ClipProperty.PIVOT_Y -> R.string.prop_pivot_y
    }

    private fun easeLabel(interp: Interp): Int = when (interp) {
        Interp.LINEAR -> R.string.ease_linear
        Interp.EASE -> R.string.ease_smooth
        Interp.EASE_IN -> R.string.ease_in
        Interp.EASE_OUT -> R.string.ease_out
        Interp.HOLD -> R.string.ease_hold
    }

    private fun configureSlider() {
        seek.max = property.max(projectWidth, projectHeight) - property.min(projectWidth, projectHeight)
    }

    private fun refreshViews(c: Clip) {
        val values = ClipEditor.valuesAt(c, frame)
        valueText.text = property.format(values)
        // the thumb is left alone while the finger is on it
        if (!dragging) {
            val min = property.min(projectWidth, projectHeight)
            seek.progress = (property.read(values).roundToInt() - min).coerceIn(0, seek.max)
        }

        val animated = ClipEditor.isAnimated(c, property)
        // an animated value can only be edited where a keyframe can be written: inside the clip
        val editable = !animated || ClipEditor.isInside(c, frame)
        seek.isEnabled = editable
        seek.alpha = if (editable) 1f else 0.4f

        stopwatch.isSelected = animated
        keyToggle.isSelected = animated && ClipEditor.hasKeyHere(c, property, frame)

        val local = ClipEditor.localFrame(c, frame)
        val keyFrames = c.keyFrames(property.channels)
        setEnabled(keyPrev, keyFrames.any { it < local })
        setEnabled(keyNext, keyFrames.any { it > local })

        val interp = ClipEditor.interpAt(c, property, frame)
        keyEase.setText(if (interp == null) R.string.ease_none else easeLabel(interp))
        setEnabled(keyEase, interp != null)
    }

    private fun setEnabled(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else 0.35f
    }
}
