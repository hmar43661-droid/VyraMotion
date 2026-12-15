package com.vyra.motion.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pad, ruler, dial, keypad entry and the panel navigation of the Move & Transform screen. */
class GestureMathTest {

    private val d = 1e-3f

    // ------------------------------------------------------------------ pad

    @Test
    fun pad_units_follow_the_preview_scale() {
        // 1920x1080 shown in a 960x600 surface: width is the limit -> 2 project px per screen px
        assertEquals(2f, PadMath.unitsPerPixel(1920, 1080, 960, 600), d)
        // tall surface for a wide picture still uses the larger ratio
        assertEquals(3f, PadMath.unitsPerPixel(1920, 1080, 640, 1000), d)
        // portrait project in a wide surface: height is the limit
        assertEquals(2f, PadMath.unitsPerPixel(1080, 1920, 900, 960), d)
        assertEquals(1f, PadMath.unitsPerPixel(1920, 1080, 0, 0), d)
        assertEquals(1f, PadMath.unitsPerPixel(0, 0, 100, 100), d)
    }

    @Test
    fun pivot_pad_is_one_hundred_percent_across() {
        assertEquals(0.5f, PadMath.percentPerPixel(200), d)
        assertEquals(0f, PadMath.percentPerPixel(0), d)
    }

    // ------------------------------------------------------------------ ruler

    @Test
    fun ruler_moves_with_the_finger_like_a_tape() {
        // drag right by 30px at 3px/unit -> 10 units smaller; drag left -> larger
        assertEquals(90f, RulerMath.valueAfterDrag(100f, 30f, 3f), d)
        assertEquals(110f, RulerMath.valueAfterDrag(100f, -30f, 3f), d)
        assertEquals(100f, RulerMath.valueAfterDrag(100f, 50f, 0f), d)
    }

    @Test
    fun ruler_ticks_are_centred_on_the_value() {
        // 300px wide, 3px per unit, value 100: centre x=150 is the number 100
        val ticks = RulerMath.ticks(100f, 3f, 300f, 5, 2)
        val atCentre = ticks.first { it.value == 100 }
        assertEquals(150f, atCentre.x, d)
        assertTrue(atCentre.major) // 100 / 5 = 20, 20 % 2 == 0
        assertFalse(ticks.first { it.value == 105 }.major)
        assertEquals(165f, ticks.first { it.value == 105 }.x, d)
        // all inside the view, ordered left to right
        assertTrue(ticks.all { it.x in 0f..300f })
        assertEquals(ticks.map { it.x }.sorted(), ticks.map { it.x })
        // 50 units to each side at 3px/unit, a tick every 5 -> values 50..150 = 21 ticks
        assertEquals(21, ticks.size)
        assertEquals(50, ticks.first().value)
        assertEquals(150, ticks.last().value)
    }

    @Test
    fun ruler_ticks_slide_when_the_value_is_between_marks() {
        val ticks = RulerMath.ticks(102f, 3f, 300f, 5, 2)
        // the mark for 100 is 2 units (6px) left of the centre line
        assertEquals(144f, ticks.first { it.value == 100 }.x, d)
    }

    @Test
    fun ruler_handles_negative_values_and_bad_input() {
        val ticks = RulerMath.ticks(-3f, 3f, 300f, 5, 2)
        assertTrue(ticks.any { it.value == 0 && it.major })
        assertTrue(ticks.any { it.value == -5 && !it.major })
        assertTrue(RulerMath.ticks(0f, 0f, 300f, 5, 2).isEmpty())
        assertTrue(RulerMath.ticks(0f, 3f, 300f, 0, 2).isEmpty())
        assertTrue(RulerMath.ticks(0f, 3f, 0f, 5, 2).isEmpty())
    }

    // ------------------------------------------------------------------ dial

    @Test
    fun dial_angles_are_clockwise_from_twelve_oclock() {
        assertEquals(0f, DialMath.angleOf(100f, 100f, 100f, 50f), d)      // straight up
        assertEquals(90f, DialMath.angleOf(100f, 100f, 150f, 100f), d)    // right
        assertEquals(180f, Math.abs(DialMath.angleOf(100f, 100f, 100f, 150f)), d) // down
        assertEquals(-90f, DialMath.angleOf(100f, 100f, 50f, 100f), d)    // left
        assertEquals(45f, DialMath.angleOf(100f, 100f, 150f, 50f), d)     // up-right
    }

    @Test
    fun dial_takes_the_short_way_round() {
        assertEquals(20f, DialMath.shortest(20f), d)
        assertEquals(-20f, DialMath.shortest(340f), d)
        assertEquals(20f, DialMath.shortest(-340f), d)
        assertEquals(10f, DialMath.shortest(370f), d)
        assertEquals(-170f, DialMath.shortest(190f), d)
    }

    @Test
    fun dial_handle_stays_in_zero_to_360() {
        assertEquals(0f, DialMath.handleAngle(0f), d)
        assertEquals(90f, DialMath.handleAngle(450f), d)
        assertEquals(270f, DialMath.handleAngle(-90f), d)
        assertEquals(350f, DialMath.handleAngle(-730f), d)
    }

    @Test
    fun dial_tracker_counts_turns_across_the_top() {
        val t = DialTracker(0f, 170f)
        // finger goes 170 -> -170 (crossing the bottom): that is +20, not -340
        assertEquals(20f, t.move(-170f), d)
        // keeps going round: -170 -> -100 is +70
        assertEquals(90f, t.move(-100f), d)
    }

    @Test
    fun dial_tracker_adds_up_full_turns() {
        val t = DialTracker(0f, 0f)
        var angle = 0f
        var value = 0f
        for (i in 1..16) { // 16 steps of 45 degrees = 2 turns clockwise
            angle += 45f
            if (angle > 180f) angle -= 360f
            value = t.move(angle)
        }
        assertEquals(720f, value, d)
    }

    @Test
    fun dial_tracker_goes_backwards_and_keeps_the_range() {
        val back = DialTracker(10f, 0f)
        assertEquals(-35f, back.move(-45f), d)
        val big = DialTracker(3590f, 0f)
        assertEquals(3600f, big.move(90f), d) // clamped to the engine's range
        val small = DialTracker(-3590f, 0f)
        assertEquals(-3600f, small.move(-90f), d)
    }

    @Test
    fun dial_starts_from_the_current_rotation() {
        val t = DialTracker(1080f, 30f)
        assertEquals(1100f, t.move(50f), d)
    }

    // ------------------------------------------------------------------ keypad

    @Test
    fun first_digit_replaces_the_shown_value() {
        val e = NumberEntry("120")
        e.digit(7)
        assertEquals("7", e.text)
        e.digit(5)
        assertEquals("75", e.text)
        assertEquals(75f, e.value()!!, d)
    }

    @Test
    fun no_leading_zeros() {
        val e = NumberEntry("5")
        e.digit(0)
        e.digit(0)
        e.digit(4)
        assertEquals("4", e.text)
        val neg = NumberEntry("")
        neg.toggleSign()
        neg.digit(0)
        neg.digit(3)
        assertEquals("-3", neg.text)
    }

    @Test
    fun dot_rules() {
        val e = NumberEntry("50")
        e.dot() // replaces the shown value
        assertEquals("0.", e.text)
        e.digit(2)
        e.digit(5)
        e.dot() // second dot ignored
        assertEquals("0.25", e.text)
        assertEquals(0.25f, e.value()!!, d)
        val empty = NumberEntry("")
        empty.clear()
        empty.dot()
        assertEquals("0.", empty.text)
        val minus = NumberEntry("")
        minus.clear()
        minus.toggleSign()
        minus.dot()
        assertEquals("-0.", minus.text)
    }

    @Test
    fun sign_toggle_flips_the_shown_value_and_keeps_typing() {
        val e = NumberEntry("100")
        e.toggleSign()
        assertEquals("-100", e.text)
        e.digit(5) // the value is no longer "selected": digits append
        assertEquals("-1005", e.text)
        e.toggleSign()
        assertEquals("1005", e.text)
    }

    @Test
    fun backspace_edits_the_shown_value_and_never_leaves_a_lone_minus() {
        val e = NumberEntry("-5")
        e.backspace()
        assertEquals("", e.text)
        assertNull(e.value())
        assertEquals("0", e.shown())
        e.backspace() // nothing left: harmless
        assertEquals("", e.text)
        val f = NumberEntry("12")
        f.backspace()
        f.digit(9)
        assertEquals("19", f.text)
    }

    @Test
    fun clear_and_value_of_incomplete_entries() {
        val e = NumberEntry("33")
        e.clear()
        assertNull(e.value())
        e.toggleSign()
        assertEquals("-", e.text)
        assertNull(e.value())
        e.digit(2)
        assertEquals(-2f, e.value()!!, d)
        val trailing = NumberEntry("")
        trailing.clear()
        trailing.digit(5)
        trailing.dot()
        assertEquals(5f, trailing.value()!!, d)
    }

    @Test
    fun entry_length_is_limited() {
        val e = NumberEntry("")
        e.clear()
        repeat(20) { e.digit(1) }
        assertEquals(9, e.text.length)
        val neg = NumberEntry("")
        neg.clear()
        neg.toggleSign()
        repeat(20) { neg.digit(1) }
        assertEquals("-11111111", neg.text) // the minus sign counts toward the 9 characters
    }

    // ------------------------------------------------------------------ navigation

    @Test
    fun selecting_a_layer_shows_its_tiles_and_deselecting_empties_the_panel() {
        val nav = EditorNav()
        assertEquals(Panel.EMPTY, nav.panel)
        nav.onSelection(true)
        assertEquals(Panel.TILES, nav.panel)
        nav.onSelection(false)
        assertEquals(Panel.EMPTY, nav.panel)
    }

    @Test
    fun panels_open_only_with_a_selection() {
        val nav = EditorNav()
        assertFalse(nav.open(Panel.TRANSFORM))
        assertEquals(Panel.EMPTY, nav.panel)
        nav.onSelection(true)
        assertTrue(nav.open(Panel.TRANSFORM, TransformTool.ROTATE))
        assertEquals(Panel.TRANSFORM, nav.panel)
        assertEquals(TransformTool.ROTATE, nav.activeTool())
        assertFalse(nav.open(Panel.EMPTY))
    }

    @Test
    fun back_walks_up_one_level_at_a_time() {
        val nav = EditorNav()
        assertEquals(BackResult.NOTHING, nav.back())
        nav.onSelection(true)
        nav.open(Panel.PROPERTIES)
        assertEquals(BackResult.CLOSED_PANEL, nav.back())
        assertEquals(Panel.TILES, nav.panel)
        assertEquals(BackResult.DESELECT, nav.back())
        // the caller deselects, which empties the panel
        nav.onSelection(false)
        assertEquals(Panel.EMPTY, nav.panel)
    }

    @Test
    fun a_sub_panel_stays_open_when_another_layer_is_selected_but_closes_when_none() {
        val nav = EditorNav()
        nav.onSelection(true)
        nav.open(Panel.TRANSFORM)
        nav.onSelection(true) // another layer selected
        assertEquals(Panel.TRANSFORM, nav.panel)
        nav.onSelection(false)
        assertEquals(Panel.EMPTY, nav.panel)
        nav.onSelection(true) // a new selection starts at the tiles again
        assertEquals(Panel.TILES, nav.panel)
    }

    @Test
    fun the_opacity_panel_always_edits_opacity_and_does_not_change_the_chosen_move_tool() {
        val nav = EditorNav()
        nav.onSelection(true)
        nav.open(Panel.TRANSFORM, TransformTool.SCALE)
        nav.back()
        nav.open(Panel.OPACITY)
        assertEquals(TransformTool.OPACITY, nav.activeTool())
        nav.selectTool(TransformTool.OPACITY) // ignored
        nav.back()
        nav.open(Panel.TRANSFORM)
        assertEquals(TransformTool.SCALE, nav.activeTool())
        nav.selectTool(TransformTool.PIVOT)
        assertEquals(TransformTool.PIVOT, nav.activeTool())
    }
}
