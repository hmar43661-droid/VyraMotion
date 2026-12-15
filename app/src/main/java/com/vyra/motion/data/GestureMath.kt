package com.vyra.motion.data

import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * The numbers behind the touch areas of the Move & Transform screen (pad, ruler, dial) and the keypad.
 * Pure Kotlin so they are unit-tested; the views only forward finger positions and draw what these return.
 */
object PadMath {
    /**
     * Project pixels per screen pixel of the preview. The preview shows the whole picture "fit inside" the
     * surface, so dragging a finger over the pad by N pixels moves the layer by exactly what it would travel
     * under that finger on the preview.
     */
    fun unitsPerPixel(projectWidth: Int, projectHeight: Int, surfaceWidth: Int, surfaceHeight: Int): Float {
        if (surfaceWidth <= 0 || surfaceHeight <= 0 || projectWidth <= 0 || projectHeight <= 0) return 1f
        return max(projectWidth.toFloat() / surfaceWidth, projectHeight.toFloat() / surfaceHeight)
    }

    /** The pivot pad: a drag across the whole pad changes the pivot by 100 percent of the picture. */
    fun percentPerPixel(padWidth: Int): Float = if (padWidth <= 0) 0f else 100f / padWidth
}

/** One mark of the ruler: where it is drawn, which number it stands for, whether it is a long mark. */
data class Tick(val x: Float, val value: Int, val major: Boolean)

object RulerMath {
    /**
     * The ruler moves with the finger like a real tape: dragging right pulls smaller numbers under the
     * centre line, so the value goes DOWN by the dragged distance (and up when dragged left).
     */
    fun valueAfterDrag(startValue: Float, dragPx: Float, pxPerUnit: Float): Float =
        if (pxPerUnit <= 0f) startValue else startValue - dragPx / pxPerUnit

    /**
     * The marks to draw for a ruler [widthPx] wide whose centre line sits on [value]: one every [stepUnits]
     * units, every [majorEvery]-th one long. Marks beyond the edges are left out.
     */
    fun ticks(value: Float, pxPerUnit: Float, widthPx: Float, stepUnits: Int, majorEvery: Int): List<Tick> {
        if (pxPerUnit <= 0f || stepUnits <= 0 || widthPx <= 0f) return emptyList()
        val centre = widthPx / 2f
        val half = centre / pxPerUnit
        val first = ceil((value - half) / stepUnits).toInt()
        val last = floor((value + half) / stepUnits).toInt()
        val result = ArrayList<Tick>()
        for (i in first..last) {
            val units = i * stepUnits
            val x = centre + (units - value) * pxPerUnit
            if (x < 0f || x > widthPx) continue
            result.add(Tick(x, units, majorEvery > 0 && Math.floorMod(i, majorEvery) == 0))
        }
        return result
    }
}

object DialMath {
    /** Angle of the point ([x], [y]) around ([cx], [cy]) in degrees, clockwise from 12 o'clock, -180..180. */
    fun angleOf(cx: Float, cy: Float, x: Float, y: Float): Float =
        Math.toDegrees(atan2((x - cx).toDouble(), -(y - cy).toDouble())).toFloat()

    /** [delta] brought into -180..180 (the short way round). */
    fun shortest(delta: Float): Float {
        var d = delta % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    /** Where a turn handle at [totalDegrees] is drawn: 0..360 clockwise from 12 o'clock. */
    fun handleAngle(totalDegrees: Float): Float {
        val a = totalDegrees % 360f
        return if (a < 0f) a + 360f else a
    }
}

/**
 * Follows a finger going round the dial and adds up every step the short way, so crossing the top
 * counts as a few degrees and not as a jump of 360, and turning several times keeps counting turns.
 */
class DialTracker(startValue: Float, startAngle: Float) {
    var value: Float = startValue
        private set
    private var lastAngle: Float = startAngle

    /** The finger is now at [angle] (see [DialMath.angleOf]); returns the new total, kept inside the rotation range. */
    fun move(angle: Float): Float {
        value = (value + DialMath.shortest(angle - lastAngle)).coerceIn(Channel.ROTATION.min, Channel.ROTATION.max)
        lastAngle = angle
        return value
    }
}

/**
 * The number being typed on the keypad. It starts with the current value shown; the first digit typed
 * replaces it (like a selected text), the backspace edits it.
 */
class NumberEntry(initial: String, private val maxLength: Int = 9) {
    var text: String = initial
        private set
    private var replaceOnType = true

    fun digit(d: Int) {
        if (d !in 0..9) return
        if (replaceOnType) {
            text = ""
            replaceOnType = false
        }
        val negative = text.startsWith("-")
        val body = if (negative) text.substring(1) else text
        val next = (if (negative) "-" else "") + (if (body == "0") d.toString() else body + d)
        if (next.length <= maxLength) text = next
    }

    fun dot() {
        if (replaceOnType) {
            text = "0."
            replaceOnType = false
            return
        }
        if (text.contains('.') || text.length >= maxLength) return
        text = when (text) {
            "" -> "0."
            "-" -> "-0."
            else -> "$text."
        }
    }

    fun toggleSign() {
        replaceOnType = false
        text = if (text.startsWith("-")) text.substring(1) else "-$text"
    }

    fun backspace() {
        replaceOnType = false
        if (text.isNotEmpty()) text = text.substring(0, text.length - 1)
        if (text == "-") text = ""
    }

    fun clear() {
        replaceOnType = false
        text = ""
    }

    /** The typed number, or null when there is none yet (empty, or only a minus sign). */
    fun value(): Float? {
        val v = text.toFloatOrNull() ?: return null
        return if (v.isNaN() || v.isInfinite()) null else v
    }

    /** What to show: "0" instead of nothing so the box is never blank. */
    fun shown(): String = if (text.isEmpty()) "0" else text
}

/** Which bottom panel the editor shows. Only one is visible at a time. */
enum class Panel { EMPTY, TILES, TRANSFORM, OPACITY, PROPERTIES }

/** What pressing "back" did (or asks the caller to do). */
enum class BackResult { CLOSED_PANEL, DESELECT, NOTHING }

/**
 * Which panel is open. Nothing selected = EMPTY; selecting a layer shows its tiles; the tiles open the
 * sub-panels; "back" goes sub-panel -> tiles -> nothing selected.
 */
class EditorNav {
    var panel: Panel = Panel.EMPTY
        private set
    var tool: TransformTool = TransformTool.MOVE
        private set
    private var hasSelection = false

    /** Call whenever the selection may have changed. A sub-panel stays open when another layer is selected. */
    fun onSelection(selected: Boolean) {
        hasSelection = selected
        panel = when {
            !selected -> Panel.EMPTY
            panel == Panel.EMPTY -> Panel.TILES
            else -> panel
        }
    }

    /** Opens a sub-panel (or the tiles); refused while nothing is selected. */
    fun open(target: Panel, withTool: TransformTool? = null): Boolean {
        if (!hasSelection || target == Panel.EMPTY) return false
        panel = target
        if (withTool != null) tool = withTool
        return true
    }

    /** Switches the tool of the Transform panel (the Opacity panel always uses the opacity tool). */
    fun selectTool(newTool: TransformTool) {
        if (newTool != TransformTool.OPACITY) tool = newTool
    }

    fun back(): BackResult = when (panel) {
        Panel.EMPTY -> BackResult.NOTHING
        Panel.TILES -> BackResult.DESELECT
        else -> {
            panel = Panel.TILES
            BackResult.CLOSED_PANEL
        }
    }

    /** The tool the visible panel edits: the opacity tool on the Opacity panel, the chosen one on Transform. */
    fun activeTool(): TransformTool = if (panel == Panel.OPACITY) TransformTool.OPACITY else tool
}

