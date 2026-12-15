package com.vyra.motion.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the Move & Transform tools write into the model: groups of channels, linking, keypad, keyframes. */
class TransformToolsTest {

    private val d = 1e-3f

    private fun setup(start: Long = 0L): Triple<TimelineModel, Int, Clip> {
        val m = TimelineModel(30, 1)
        val media = m.addMedia(MediaKind.IMAGE, "pic", 1920, 1080, 0L)
        val clip = m.addClip(media.id, start)!!
        return Triple(m, clip.id, clip)
    }

    private fun TimelineModel.clip(id: Int) = clipById(id)!!

    private fun Map<Channel, Float>.v(c: Channel) = getValue(c)

    // ------------------------------------------------------------------ tool table

    @Test
    fun every_tool_has_the_expected_channels() {
        assertEquals(listOf(Channel.POS_X, Channel.POS_Y), TransformTool.MOVE.channels)
        assertEquals(listOf(Channel.SCALE_X, Channel.SCALE_Y), TransformTool.SCALE.channels)
        assertEquals(listOf(Channel.ROTATION), TransformTool.ROTATE.channels) // turns + degrees = one channel
        assertEquals(listOf(Channel.PIVOT_X, Channel.PIVOT_Y), TransformTool.PIVOT.channels)
        assertEquals(listOf(Channel.OPACITY), TransformTool.OPACITY.channels)
    }

    @Test
    fun tools_have_the_right_touch_area() {
        assertEquals(TransformTool.Surface.PAD, TransformTool.MOVE.surface)
        assertEquals(TransformTool.Surface.PAD, TransformTool.PIVOT.surface)
        assertEquals(TransformTool.Surface.RULER, TransformTool.SCALE.surface)
        assertEquals(TransformTool.Surface.RULER, TransformTool.OPACITY.surface)
        assertEquals(TransformTool.Surface.DIAL, TransformTool.ROTATE.surface)
        // a ruler tool carries its ruler, the others do not
        assertNotNull(TransformTool.SCALE.ruler)
        assertNotNull(TransformTool.OPACITY.ruler)
        assertNull(TransformTool.MOVE.ruler)
        assertNull(TransformTool.ROTATE.ruler)
    }

    // ------------------------------------------------------------------ what a touch writes

    @Test
    fun move_is_relative_to_where_the_finger_went_down() {
        val start = ClipProps(posX = 100f, posY = -50f)
        val t = ToolEditor.moveFrom(start, 30f, 20f).toMap()
        assertEquals(130f, t.v(Channel.POS_X), d)
        assertEquals(-30f, t.v(Channel.POS_Y), d)
    }

    @Test
    fun pivot_pad_moves_in_percent_of_the_picture() {
        val start = ClipProps(pivotX = 0.5f, pivotY = 0.5f)
        val t = ToolEditor.pivotFrom(start, 25f, -50f).toMap()
        assertEquals(0.75f, t.v(Channel.PIVOT_X), d)
        assertEquals(0f, t.v(Channel.PIVOT_Y), d)
    }

    @Test
    fun rotation_and_opacity_targets() {
        assertEquals(listOf(Channel.ROTATION to 725f), ToolEditor.rotateTo(725f))
        assertEquals(listOf(Channel.OPACITY to 0.4f), ToolEditor.opacityTo(40f))
    }

    @Test
    fun unlinked_width_changes_only_the_width() {
        val start = ClipProps(scaleX = 100f, scaleY = 50f)
        assertEquals(listOf(Channel.SCALE_X to 150f), ToolEditor.scaleTo(ClipProperty.WIDTH, 150f, start, false))
        assertEquals(listOf(Channel.SCALE_Y to 80f), ToolEditor.scaleTo(ClipProperty.HEIGHT, 80f, start, false))
    }

    @Test
    fun linked_scale_keeps_the_shape_it_started_with() {
        val start = ClipProps(scaleX = 100f, scaleY = 50f) // ratio 2:1
        val w = ToolEditor.scaleTo(ClipProperty.WIDTH, 200f, start, true).toMap()
        assertEquals(200f, w.v(Channel.SCALE_X), d)
        assertEquals(100f, w.v(Channel.SCALE_Y), d)
        val h = ToolEditor.scaleTo(ClipProperty.HEIGHT, 25f, start, true).toMap()
        assertEquals(50f, h.v(Channel.SCALE_X), d)
        assertEquals(25f, h.v(Channel.SCALE_Y), d)
    }

    @Test
    fun linked_scale_from_zero_has_no_ratio_so_both_get_the_value() {
        val start = ClipProps(scaleX = 0f, scaleY = 70f)
        val w = ToolEditor.scaleTo(ClipProperty.WIDTH, 40f, start, true).toMap()
        assertEquals(40f, w.v(Channel.SCALE_X), d)
        assertEquals(40f, w.v(Channel.SCALE_Y), d)
    }

    @Test
    fun linked_scale_respects_the_channel_limits() {
        val start = ClipProps(scaleX = 100f, scaleY = 100f)
        val w = ToolEditor.scaleTo(ClipProperty.WIDTH, 5000f, start, true).toMap()
        assertEquals(1000f, w.v(Channel.SCALE_X), d)
        assertEquals(1000f, w.v(Channel.SCALE_Y), d)
        val neg = ToolEditor.scaleTo(ClipProperty.WIDTH, -20f, start, true).toMap()
        assertEquals(0f, neg.v(Channel.SCALE_X), d)
        assertEquals(0f, neg.v(Channel.SCALE_Y), d)
    }

    @Test
    fun keypad_values_use_the_display_units_of_each_property() {
        val cur = ClipProps(rotation = 725f) // 2 turns + 5 degrees
        assertEquals(listOf(Channel.POS_X to 120f), ToolEditor.fromKeypad(ClipProperty.POSITION_X, 120f, cur, true))
        assertEquals(listOf(Channel.OPACITY to 0.25f), ToolEditor.fromKeypad(ClipProperty.OPACITY, 25f, cur, true))
        assertEquals(listOf(Channel.PIVOT_Y to 0.2f), ToolEditor.fromKeypad(ClipProperty.PIVOT_Y, 20f, cur, true))
        // typing the degrees keeps the turns, typing the turns keeps the degrees
        assertEquals(listOf(Channel.ROTATION to 740f), ToolEditor.fromKeypad(ClipProperty.DEGREES, 20f, cur, true))
        assertEquals(listOf(Channel.ROTATION to 1085f), ToolEditor.fromKeypad(ClipProperty.TURNS, 3f, cur, true))
        // width goes through the link
        val sq = ClipProps(scaleX = 100f, scaleY = 100f)
        assertEquals(listOf(Channel.SCALE_X to 50f, Channel.SCALE_Y to 50f), ToolEditor.fromKeypad(ClipProperty.WIDTH, 50f, sq, true))
        assertEquals(listOf(Channel.SCALE_X to 50f), ToolEditor.fromKeypad(ClipProperty.WIDTH, 50f, sq, false))
    }

    // ------------------------------------------------------------------ text

    @Test
    fun numbers_are_written_with_their_unit_marks() {
        val p = ClipProps(opacity = 0.756f, posX = 120.4f, posY = -80.6f, scaleX = 99.6f, scaleY = 50f, rotation = 725f, pivotX = 0.5f, pivotY = 0.25f)
        assertEquals("76%", FieldFormat.text(ClipProperty.OPACITY, p))
        assertEquals("120", FieldFormat.text(ClipProperty.POSITION_X, p))
        assertEquals("-81", FieldFormat.text(ClipProperty.POSITION_Y, p))
        assertEquals("100%", FieldFormat.text(ClipProperty.WIDTH, p))
        assertEquals("50%", FieldFormat.text(ClipProperty.HEIGHT, p))
        assertEquals("2", FieldFormat.text(ClipProperty.TURNS, p))
        assertEquals("5°", FieldFormat.text(ClipProperty.DEGREES, p))
        assertEquals("50%", FieldFormat.text(ClipProperty.PIVOT_X, p))
        assertEquals("25%", FieldFormat.text(ClipProperty.PIVOT_Y, p))
    }

    @Test
    fun the_keypad_starts_with_the_plain_number() {
        val p = ClipProps(posX = 12.34f, posY = -7f, scaleX = 100f, rotation = -450f)
        assertEquals("12.3", FieldFormat.entry(ClipProperty.POSITION_X, p))
        assertEquals("-7", FieldFormat.entry(ClipProperty.POSITION_Y, p))
        assertEquals("100", FieldFormat.entry(ClipProperty.WIDTH, p))
        assertEquals("-1", FieldFormat.entry(ClipProperty.TURNS, p))
        assertEquals("-90", FieldFormat.entry(ClipProperty.DEGREES, p))
        assertEquals("0", FieldFormat.plain(-0.04f))
    }

    // ------------------------------------------------------------------ keyframes of a whole tool

    @Test
    fun applying_values_to_a_plain_tool_changes_the_plain_values() {
        val (m, id, _) = setup()
        m.beginGesture()
        assertTrue(ToolEditor.apply(m, id, ToolEditor.moveFrom(ClipProps(), 40f, -10f), 12L))
        val p = m.clip(id).props
        assertEquals(40f, p.posX, d)
        assertEquals(-10f, p.posY, d)
        assertTrue(m.clip(id).keys.isEmpty())
    }

    @Test
    fun one_stopwatch_animates_both_move_channels_and_a_drag_writes_keys_for_both() {
        val (m, id, clip) = setup()
        assertFalse(ToolEditor.isAnimated(clip, TransformTool.MOVE))
        assertTrue(ToolEditor.toggleStopwatch(m, id, TransformTool.MOVE, 0L))
        assertTrue(ToolEditor.isAnimated(m.clip(id), TransformTool.MOVE))
        assertTrue(m.clip(id).isAnimated(Channel.POS_X))
        assertTrue(m.clip(id).isAnimated(Channel.POS_Y))
        assertFalse(m.clip(id).isAnimated(Channel.SCALE_X)) // other tools untouched

        m.beginGesture()
        assertTrue(ToolEditor.apply(m, id, ToolEditor.moveFrom(ClipProps(), 300f, 100f), 30L))
        assertEquals(listOf(0L, 30L), m.clip(id).keysOf(Channel.POS_X).map { it.frame })
        assertEquals(listOf(0L, 30L), m.clip(id).keysOf(Channel.POS_Y).map { it.frame })
        assertEquals(150f, m.clip(id).valueAt(Channel.POS_X, 15.0), 0.01f)
        assertTrue(ToolEditor.hasKeyHere(m.clip(id), TransformTool.MOVE, 30L))
        assertFalse(ToolEditor.hasKeyHere(m.clip(id), TransformTool.MOVE, 20L))
    }

    @Test
    fun animated_values_are_refused_outside_the_clip() {
        val (m, id, _) = setup()
        ToolEditor.toggleStopwatch(m, id, TransformTool.MOVE, 0L)
        val end = m.clip(id).endFrame
        m.beginGesture()
        assertFalse(ToolEditor.apply(m, id, ToolEditor.moveFrom(ClipProps(), 5f, 5f), end + 3L))
        assertFalse(ToolEditor.apply(m, id, ToolEditor.moveFrom(ClipProps(), 5f, 5f), -1L))
    }

    @Test
    fun the_diamond_toggles_keys_on_every_channel_of_the_tool_together() {
        val (m, id, _) = setup()
        ToolEditor.toggleStopwatch(m, id, TransformTool.SCALE, 0L)
        assertTrue(ToolEditor.toggleKey(m, id, TransformTool.SCALE, 20L))
        assertEquals(listOf(0L, 20L), m.clip(id).keysOf(Channel.SCALE_X).map { it.frame })
        assertEquals(listOf(0L, 20L), m.clip(id).keysOf(Channel.SCALE_Y).map { it.frame })
        assertTrue(ToolEditor.toggleKey(m, id, TransformTool.SCALE, 20L)) // off again
        assertEquals(listOf(0L), m.clip(id).keysOf(Channel.SCALE_X).map { it.frame })
        assertEquals(listOf(0L), m.clip(id).keysOf(Channel.SCALE_Y).map { it.frame })
    }

    @Test
    fun key_jumps_find_the_previous_and_next_key_of_any_channel_of_the_tool_in_timeline_frames() {
        val (m, id, _) = setup(start = 100L)
        ToolEditor.toggleStopwatch(m, id, TransformTool.MOVE, 100L) // key at local 0
        m.toggleKey(id, listOf(Channel.POS_X), 20L)
        m.toggleKey(id, listOf(Channel.POS_Y), 40L)
        assertEquals(120L, ToolEditor.jumpTarget(m, id, TransformTool.MOVE, 100L, true))
        assertEquals(140L, ToolEditor.jumpTarget(m, id, TransformTool.MOVE, 120L, true))
        assertNull(ToolEditor.jumpTarget(m, id, TransformTool.MOVE, 140L, true))
        assertEquals(120L, ToolEditor.jumpTarget(m, id, TransformTool.MOVE, 140L, false))
        assertEquals(100L, ToolEditor.jumpTarget(m, id, TransformTool.MOVE, 120L, false))
        assertNull(ToolEditor.jumpTarget(m, id, TransformTool.MOVE, 100L, false))
    }

    @Test
    fun easing_button_cycles_the_segment_of_all_channels_of_the_tool() {
        val (m, id, _) = setup()
        ToolEditor.toggleStopwatch(m, id, TransformTool.MOVE, 0L)
        ToolEditor.toggleKey(m, id, TransformTool.MOVE, 30L)
        assertEquals(Interp.LINEAR, ToolEditor.interpAt(m.clip(id), TransformTool.MOVE, 5L))
        assertEquals(Interp.EASE, ToolEditor.cycleInterp(m, id, TransformTool.MOVE, 5L))
        assertEquals(Interp.EASE, m.clip(id).keysOf(Channel.POS_X)[0].interp)
        assertEquals(Interp.EASE, m.clip(id).keysOf(Channel.POS_Y)[0].interp)
        // a tool that is not animated has no easing
        assertNull(ToolEditor.interpAt(m.clip(id), TransformTool.ROTATE, 5L))
        assertNull(ToolEditor.cycleInterp(m, id, TransformTool.ROTATE, 5L))
    }

    @Test
    fun stopping_the_stopwatch_keeps_the_value_shown_and_reset_goes_back_to_defaults() {
        val (m, id, _) = setup()
        ToolEditor.toggleStopwatch(m, id, TransformTool.OPACITY, 0L)
        m.beginGesture()
        ToolEditor.apply(m, id, ToolEditor.opacityTo(0f), 30L)
        assertEquals(0.5f, m.clip(id).valueAt(Channel.OPACITY, 15.0), 0.01f)
        assertTrue(ToolEditor.toggleStopwatch(m, id, TransformTool.OPACITY, 15L)) // off at the middle
        assertFalse(m.clip(id).isAnimated(Channel.OPACITY))
        assertEquals(0.5f, m.clip(id).props.opacity, 0.01f)
        assertTrue(ToolEditor.reset(m, id, TransformTool.OPACITY))
        assertEquals(1f, m.clip(id).props.opacity, d)
    }

    @Test
    fun a_whole_pad_drag_is_one_undo_step() {
        val (m, id, _) = setup()
        val before = m.clip(id)
        m.beginGesture()
        val start = m.clip(id).props
        for (i in 1..20) ToolEditor.apply(m, id, ToolEditor.moveFrom(start, i * 5f, i * 2f), 0L)
        assertEquals(100f, m.clip(id).props.posX, d)
        assertTrue(m.undo())
        assertEquals(before.props, m.clip(id).props)
    }

    @Test
    fun a_keypad_entry_is_one_undo_step_for_all_its_channels() {
        val (m, id, _) = setup()
        val before = m.clip(id).props
        m.beginGesture()
        ToolEditor.apply(m, id, ToolEditor.fromKeypad(ClipProperty.WIDTH, 50f, m.clip(id).props, true), 0L)
        assertEquals(50f, m.clip(id).props.scaleX, d)
        assertEquals(50f, m.clip(id).props.scaleY, d)
        m.undo()
        assertEquals(before, m.clip(id).props)
    }

    @Test
    fun a_rotation_drag_beyond_one_turn_is_stored_as_total_degrees() {
        val (m, id, _) = setup()
        m.beginGesture()
        ToolEditor.apply(m, id, ToolEditor.rotateTo(745f), 0L)
        assertEquals(745f, m.clip(id).props.rotation, d)
        assertEquals(2, ClipProperty.turnsOf(m.clip(id).props.rotation))
        assertEquals(25f, ClipProperty.degreesOf(m.clip(id).props.rotation), d)
    }
}

/** When the tiles of the layer panel are usable. */
class TileRulesTest {

    private fun setup(): Triple<TimelineModel, Clip, Clip> {
        val m = TimelineModel(30, 1)
        val media = m.addMedia(MediaKind.IMAGE, "pic", 1920, 1080, 0L)
        val a = m.addClip(media.id, 0L)!!             // frames 0 until a.endFrame
        val b = m.addClip(media.id, a.endFrame + 60L)!! // a gap of 60 frames, same track
        return Triple(m, m.clipById(a.id)!!, m.clipById(b.id)!!)
    }

    @org.junit.Test
    fun split_needs_the_playhead_strictly_inside() {
        val (_, a, _) = setup()
        org.junit.Assert.assertFalse(TileRules.canSplit(a, a.startFrame))
        org.junit.Assert.assertTrue(TileRules.canSplit(a, a.startFrame + 1))
        org.junit.Assert.assertTrue(TileRules.canSplit(a, a.endFrame - 1))
        org.junit.Assert.assertFalse(TileRules.canSplit(a, a.endFrame))
        org.junit.Assert.assertFalse(TileRules.canSplit(a, -5L))
    }

    @org.junit.Test
    fun trim_start_works_inside_and_while_extending_into_a_free_gap_but_not_into_the_neighbour() {
        val (m, a, b) = setup()
        org.junit.Assert.assertFalse(TileRules.canTrimStart(m, a, a.startFrame)) // nothing would change
        org.junit.Assert.assertTrue(TileRules.canTrimStart(m, a, a.startFrame + 10))
        org.junit.Assert.assertFalse(TileRules.canTrimStart(m, a, a.endFrame)) // would leave no frames
        // b may start earlier, into the free gap, but not into a
        org.junit.Assert.assertTrue(TileRules.canTrimStart(m, b, b.startFrame - 30))
        org.junit.Assert.assertTrue(TileRules.canTrimStart(m, b, a.endFrame))
        org.junit.Assert.assertFalse(TileRules.canTrimStart(m, b, a.endFrame - 1))
    }

    @org.junit.Test
    fun trim_end_works_inside_and_extends_into_a_free_gap_but_not_into_the_neighbour() {
        val (m, a, b) = setup()
        org.junit.Assert.assertFalse(TileRules.canTrimEnd(m, a, a.endFrame))
        org.junit.Assert.assertTrue(TileRules.canTrimEnd(m, a, a.endFrame - 10))
        org.junit.Assert.assertFalse(TileRules.canTrimEnd(m, a, a.startFrame)) // would leave no frames
        org.junit.Assert.assertTrue(TileRules.canTrimEnd(m, a, a.endFrame + 30))
        org.junit.Assert.assertTrue(TileRules.canTrimEnd(m, a, b.startFrame))
        org.junit.Assert.assertFalse(TileRules.canTrimEnd(m, a, b.startFrame + 1))
        // the last clip on the track can grow without limit
        org.junit.Assert.assertTrue(TileRules.canTrimEnd(m, b, b.endFrame + 1000))
    }

    @org.junit.Test
    fun rules_agree_with_what_the_model_really_does() {
        val (m, a, _) = setup()
        val frame = a.startFrame + 20
        org.junit.Assert.assertTrue(TileRules.canTrimStart(m, a, frame))
        org.junit.Assert.assertEquals(frame, m.trimStart(a.id, frame))
        org.junit.Assert.assertEquals(frame, m.clipById(a.id)!!.startFrame)
        val c = m.clipById(a.id)!!
        val target = c.endFrame - 15
        org.junit.Assert.assertTrue(TileRules.canTrimEnd(m, c, target))
        org.junit.Assert.assertEquals(target, m.trimEnd(a.id, target))
    }
}
