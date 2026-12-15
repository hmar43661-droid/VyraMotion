package com.vyra.motion.ui

import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.vyra.motion.R
import com.vyra.motion.data.Channel
import com.vyra.motion.data.Clip
import com.vyra.motion.data.ClipEditor
import com.vyra.motion.data.ClipProperty
import com.vyra.motion.data.ClipProps
import com.vyra.motion.data.FieldFormat
import com.vyra.motion.data.PadMath
import com.vyra.motion.data.RulerMath
import com.vyra.motion.data.ToolEditor
import com.vyra.motion.data.TransformTool
import com.vyra.motion.ui.views.DialView
import com.vyra.motion.ui.views.PadView
import com.vyra.motion.ui.views.RulerView

/**
 * The Move & Transform screen (and, with the Opacity tool, the Opacity screen).
 *
 * Left column: back, stopwatch, diamond, easing. Top row: previous key, the number boxes (tap one to type
 * a number), next key, reset. Centre: the touch area of the chosen tool. Right column: the tools.
 *
 * All the arithmetic is in [ToolEditor] / [PadMath] / [RulerMath] (pure Kotlin, unit-tested); this class
 * wires fingers to it and shows the result. One finger drag = one undo step, written lazily on the first
 * change so a plain tap never leaves an empty undo step.
 */
class TransformPanel(
    private val root: View,
    private val keypad: KeypadPanel,
    private val host: Host
) : PadView.Listener, RulerView.Listener, DialView.Listener {

    interface Host {
        fun playhead(): Long

        /** Project pixels per screen pixel of the preview (for the move pad). */
        fun unitsPerPixel(): Float
        fun scaleLinked(): Boolean
        fun setScaleLinked(linked: Boolean)
        fun onBack()
        fun onToolChosen(tool: TransformTool)

        /** A finger went down on an animated tool: stop playback so the playhead stands still. */
        fun onHold(clipId: Int, tool: TransformTool)

        /** The first change of a drag or typed number: start one undo step. */
        fun onGestureStart(clipId: Int, tool: TransformTool)
        fun onApply(clipId: Int, targets: List<Pair<Channel, Float>>)
        fun onReset(clipId: Int, tool: TransformTool)
        fun onStopwatch(clipId: Int, tool: TransformTool)
        fun onKey(clipId: Int, tool: TransformTool)
        fun onJump(clipId: Int, tool: TransformTool, forward: Boolean)
        fun onEase(clipId: Int, tool: TransformTool)
        fun onOutsideClip()
    }

    private val back: View = root.findViewById(R.id.tfBack)
    private val stopwatch: View = root.findViewById(R.id.tfStopwatch)
    private val keyToggle: View = root.findViewById(R.id.tfKey)
    private val ease: View = root.findViewById(R.id.tfEase)
    private val easeLabel: TextView = root.findViewById(R.id.tfEaseLabel)
    private val prev: View = root.findViewById(R.id.tfPrev)
    private val next: View = root.findViewById(R.id.tfNext)
    private val reset: View = root.findViewById(R.id.tfReset)
    private val link: ImageView = root.findViewById(R.id.tfLink)
    private val fieldA: View = root.findViewById(R.id.tfFieldA)
    private val fieldB: View = root.findViewById(R.id.tfFieldB)
    private val labelA: TextView = root.findViewById(R.id.tfLabelA)
    private val labelB: TextView = root.findViewById(R.id.tfLabelB)
    private val valueA: TextView = root.findViewById(R.id.tfValueA)
    private val valueB: TextView = root.findViewById(R.id.tfValueB)
    private val toolsColumn: View = root.findViewById(R.id.tfTools)
    private val pad: PadView = root.findViewById(R.id.tfPad)
    private val ruler: RulerView = root.findViewById(R.id.tfRuler)
    private val dial: DialView = root.findViewById(R.id.tfDial)
    private val toolButtons = mapOf(
        TransformTool.MOVE to root.findViewById<View>(R.id.toolMove),
        TransformTool.SCALE to root.findViewById<View>(R.id.toolScale),
        TransformTool.ROTATE to root.findViewById<View>(R.id.toolRotate),
        TransformTool.PIVOT to root.findViewById<View>(R.id.toolPivot)
    )

    private var tool = TransformTool.MOVE
    private var clip: Clip? = null

    /** Which of the two boxes the ruler changes when Width and Height are not linked (0 = A, 1 = B). */
    private var activeField = 0

    // the state of the finger that is down
    private var startProps: ClipProps? = null
    private var startValue = 0f
    private var begun = false

    init {
        pad.listener = this
        ruler.listener = this
        dial.listener = this
        back.setOnClickListener { host.onBack() }
        for ((t, button) in toolButtons) button.setOnClickListener { host.onToolChosen(t) }
        stopwatch.setOnClickListener { act { host.onStopwatch(it, tool) } }
        keyToggle.setOnClickListener { act { host.onKey(it, tool) } }
        prev.setOnClickListener { act { host.onJump(it, tool, false) } }
        next.setOnClickListener { act { host.onJump(it, tool, true) } }
        ease.setOnClickListener { act { host.onEase(it, tool) } }
        reset.setOnClickListener { act { host.onReset(it, tool) } }
        link.setOnClickListener {
            host.setScaleLinked(!host.scaleLinked())
            refreshLink()
        }
        fieldA.setOnClickListener { openKeypad(0) }
        fieldB.setOnClickListener { openKeypad(1) }
    }

    private fun act(action: (Int) -> Unit) {
        clip?.let { action(it.id) }
    }

    // ------------------------------------------------------------------ showing

    /** Shows [tool] for [clip] at the timeline frame [frame]. Cheap; called again after every change. */
    fun bind(tool: TransformTool, clip: Clip, frame: Long) {
        this.tool = tool
        this.clip = clip
        if (tool != TransformTool.SCALE) activeField = 0
        val props = ClipEditor.valuesAt(clip, frame)
        val animated = ToolEditor.isAnimated(clip, tool)
        val outside = animated && !ClipEditor.isInside(clip, frame)

        toolsColumn.visibility = if (tool == TransformTool.OPACITY) View.GONE else View.VISIBLE
        for ((t, button) in toolButtons) button.isSelected = t == tool

        val fields = tool.fields
        showField(fieldA, labelA, valueA, fields[0], props)
        if (fields.size > 1) {
            fieldB.visibility = View.VISIBLE
            showField(fieldB, labelB, valueB, fields[1], props)
        } else {
            fieldB.visibility = View.GONE
        }
        val scaling = tool == TransformTool.SCALE
        fieldA.isSelected = scaling && activeField == 0
        fieldB.isSelected = scaling && activeField == 1
        link.visibility = if (scaling) View.VISIBLE else View.GONE
        refreshLink()

        pad.visibility = if (tool.surface == TransformTool.Surface.PAD) View.VISIBLE else View.GONE
        ruler.visibility = if (tool.surface == TransformTool.Surface.RULER) View.VISIBLE else View.GONE
        dial.visibility = if (tool.surface == TransformTool.Surface.DIAL) View.VISIBLE else View.GONE
        when (tool.surface) {
            TransformTool.Surface.PAD -> {
                pad.hint = root.context.getString(if (tool == TransformTool.PIVOT) R.string.pad_hint_pivot else R.string.pad_hint_move)
                setTouchable(pad, !outside)
            }
            TransformTool.Surface.RULER -> {
                val spec = tool.ruler
                if (spec != null) ruler.spec = spec
                ruler.hint = root.context.getString(if (tool == TransformTool.OPACITY) R.string.ruler_hint_opacity else R.string.ruler_hint_scale)
                ruler.value = fields[if (scaling) activeField else 0].read(props)
                setTouchable(ruler, !outside)
            }
            TransformTool.Surface.DIAL -> {
                dial.degrees = props.rotation
                setTouchable(dial, !outside)
            }
        }
        setTouchable(fieldA, !outside)
        setTouchable(fieldB, !outside)

        val local = ClipEditor.localFrame(clip, frame)
        val keyFrames = clip.keyFrames(tool.channels)
        stopwatch.isSelected = animated
        keyToggle.isSelected = animated && ToolEditor.hasKeyHere(clip, tool, frame)
        enable(keyToggle, animated)
        enable(prev, keyFrames.any { it < local })
        enable(next, keyFrames.any { it > local })
        val interp = ToolEditor.interpAt(clip, tool, frame)
        easeLabel.setText(if (interp == null) R.string.ease_none else easeLabelRes(interp))
        enable(ease, interp != null)
    }

    private fun showField(box: View, label: TextView, value: TextView, property: ClipProperty, props: ClipProps) {
        label.setText(fieldLabelRes(property))
        value.text = FieldFormat.text(property, props)
        box.contentDescription = label.text
    }

    private fun refreshLink() {
        val linked = host.scaleLinked()
        link.isSelected = linked
        link.setImageResource(if (linked) R.drawable.ic_link else R.drawable.ic_link_off)
    }

    private fun enable(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else 0.4f
    }

    /** The surfaces and boxes of an animated tool are locked while the playhead is outside the clip. */
    private fun setTouchable(view: View, touchable: Boolean) {
        view.isEnabled = touchable
        view.alpha = if (touchable) 1f else 0.4f
    }

    // ------------------------------------------------------------------ a finger goes down

    /** Called when a finger touches a touch area or a number box starts an edit: remember where we started from. */
    private fun hold() {
        val c = clip ?: return
        host.onHold(c.id, tool)
        val frame = host.playhead()
        val props = ClipEditor.valuesAt(c, frame)
        startProps = props
        startValue = when (tool) {
            TransformTool.SCALE -> tool.fields[activeField].read(props)
            TransformTool.OPACITY -> ClipProperty.OPACITY.read(props)
            else -> 0f
        }
        begun = false
    }

    private fun write(targets: List<Pair<Channel, Float>>) {
        val c = clip ?: return
        if (!begun) {
            host.onGestureStart(c.id, tool)
            begun = true
        }
        host.onApply(c.id, targets)
    }

    // ---- pad
    override fun onPadStart() = hold()

    override fun onPadMove(dxPx: Float, dyPx: Float) {
        val start = startProps ?: return
        if (tool == TransformTool.PIVOT) {
            val perPx = PadMath.percentPerPixel(pad.width)
            write(ToolEditor.pivotFrom(start, dxPx * perPx, dyPx * perPx))
        } else {
            val units = host.unitsPerPixel()
            write(ToolEditor.moveFrom(start, dxPx * units, dyPx * units))
        }
    }

    override fun onPadEnd() {
        startProps = null
    }

    // ---- ruler
    override fun onRulerStart() = hold()

    override fun onRulerDrag(dragPx: Float) {
        val start = startProps ?: return
        val value = RulerMath.valueAfterDrag(startValue, dragPx, ruler.pxPerUnit)
        if (tool == TransformTool.OPACITY) {
            write(ToolEditor.opacityTo(value.coerceIn(0f, 100f)))
        } else {
            write(ToolEditor.scaleTo(tool.fields[activeField], value, start, host.scaleLinked()))
        }
    }

    override fun onRulerEnd() {
        startProps = null
    }

    // ---- dial
    override fun onDialStart() = hold()

    override fun onDialRotate(totalDegrees: Float) {
        write(ToolEditor.rotateTo(totalDegrees))
    }

    override fun onDialEnd() {
        startProps = null
    }

    // ------------------------------------------------------------------ typed numbers

    private fun openKeypad(index: Int) {
        val c = clip ?: return
        val property = tool.fields.getOrNull(index) ?: return
        val frame = host.playhead()
        if (ToolEditor.isAnimated(c, tool) && !ClipEditor.isInside(c, frame)) {
            host.onOutsideClip()
            return
        }
        if (tool == TransformTool.SCALE) {
            activeField = index
            fieldA.isSelected = index == 0
            fieldB.isSelected = index == 1
        }
        val props = ClipEditor.valuesAt(c, frame)
        keypad.open(root.context.getString(fieldLabelRes(property)), FieldFormat.entry(property, props)) { typed ->
            hold()
            val current = startProps ?: props
            write(ToolEditor.fromKeypad(property, typed, current, host.scaleLinked()))
            startProps = null
        }
    }
}
