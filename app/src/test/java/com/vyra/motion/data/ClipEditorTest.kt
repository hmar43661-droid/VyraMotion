package com.vyra.motion.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The property strip's behaviour: sliders, stopwatch, diamond, key jumps, easing button, rotation as turns x degrees. */
class ClipEditorTest {

    private val delta = 1e-3f

    private fun setup(start: Long = 0L): Triple<TimelineModel, Int, Clip> {
        val m = TimelineModel(30, 1)
        val media = m.addMedia(MediaKind.IMAGE, "pic", 1920, 1080, 0L)
        val clip = m.addClip(media.id, start)!!
        return Triple(m, clip.id, clip)
    }

    private fun TimelineModel.clip(id: Int) = clipById(id)!!

    // ------------------------------------------------------------------ rotation as turns x degrees

    @Test
    fun rotation_splits_into_turns_and_degrees_like_node_video() {
        assertEquals(3, ClipProperty.turnsOf(1080f))
        assertEquals(0f, ClipProperty.degreesOf(1080f), 0f)
        assertEquals(2, ClipProperty.turnsOf(1058f))
        assertEquals(338f, ClipProperty.degreesOf(1058f), 0f)
        assertEquals(-1, ClipProperty.turnsOf(-450f))
        assertEquals(-90f, ClipProperty.degreesOf(-450f), 0f)
        assertEquals(0, ClipProperty.turnsOf(359f))
        assertEquals(359f, ClipProperty.degreesOf(359f), 0f)
    }

    @Test
    fun the_turns_slider_keeps_the_degrees_and_the_degrees_slider_keeps_the_turns() {
        val (m, id, _) = setup()
        m.beginGesture()
        ClipEditor.setValue(m, id, ClipProperty.TURNS, 3f, 0L)
        assertEquals(1080f, m.clip(id).props.rotation, 0f)
        m.beginGesture()
        ClipEditor.setValue(m, id, ClipProperty.DEGREES, 15f, 0L)
        assertEquals(1095f, m.clip(id).props.rotation, 0f)
        assertEquals("3 × 15°", ClipProperty.TURNS.format(m.clip(id).props))
        assertEquals("3 × 15°", ClipProperty.DEGREES.format(m.clip(id).props))
        m.beginGesture()
        ClipEditor.setValue(m, id, ClipProperty.TURNS, 1f, 0L)
        assertEquals(375f, m.clip(id).props.rotation, 0f)   // 1 turn + the 15 degrees kept
    }

    @Test
    fun a_spin_of_three_turns_is_two_keys() {
        val (m, id, _) = setup()
        ClipEditor.toggleStopwatch(m, id, ClipProperty.TURNS, 0L)
        m.beginGesture()
        ClipEditor.setValue(m, id, ClipProperty.TURNS, 3f, 90L)
        assertEquals(listOf(0L, 90L), m.clip(id).keysOf(Channel.ROTATION).map { it.frame })
        assertEquals(540f, ClipEditor.valuesAt(m.clip(id), 45L).rotation, delta)      // halfway: 1.5 turns
        assertEquals("1 × 180°", ClipProperty.TURNS.format(ClipEditor.valuesAt(m.clip(id), 45L)))
    }

    // ------------------------------------------------------------------ units of the sliders

    @Test
    fun sliders_use_the_units_the_engine_expects() {
        val (m, id, _) = setup()
        m.beginGesture(); ClipEditor.setValue(m, id, ClipProperty.OPACITY, 40f, 0L)
        m.beginGesture(); ClipEditor.setValue(m, id, ClipProperty.PIVOT_X, 25f, 0L)
        m.beginGesture(); ClipEditor.setValue(m, id, ClipProperty.POSITION_Y, -120f, 0L)
        val p = m.clip(id).props
        assertEquals(0.4f, p.opacity, delta)
        assertEquals(0.25f, p.pivotX, delta)
        assertEquals(-120f, p.posY, 0f)
        assertEquals("40%", ClipProperty.OPACITY.format(p))
        assertEquals("0.25", ClipProperty.PIVOT_X.format(p))
        assertEquals("-120 px", ClipProperty.POSITION_Y.format(p))
    }

    @Test
    fun uniform_scale_writes_both_channels_and_width_height_one_each() {
        val (m, id, _) = setup()
        m.beginGesture(); ClipEditor.setValue(m, id, ClipProperty.SCALE, 150f, 0L)
        assertEquals(150f, m.clip(id).props.scaleX, 0f)
        assertEquals(150f, m.clip(id).props.scaleY, 0f)
        m.beginGesture(); ClipEditor.setValue(m, id, ClipProperty.WIDTH, 50f, 0L)
        assertEquals(50f, m.clip(id).props.scaleX, 0f)
        assertEquals(150f, m.clip(id).props.scaleY, 0f)
        m.beginGesture(); ClipEditor.setValue(m, id, ClipProperty.HEIGHT, 80f, 0L)
        assertEquals(80f, m.clip(id).props.scaleY, 0f)
    }

    @Test
    fun a_drag_over_uniform_scale_is_one_undo_step() {
        val (m, id, _) = setup()
        m.beginGesture()
        for (v in listOf(110f, 120f, 130f)) ClipEditor.setValue(m, id, ClipProperty.SCALE, v, 0L)
        assertEquals(130f, m.clip(id).props.scaleY, 0f)
        m.undo()
        assertEquals(100f, m.clip(id).props.scaleX, 0f)
        assertEquals(100f, m.clip(id).props.scaleY, 0f)
    }

    @Test
    fun slider_ranges_cover_the_defaults() {
        for (property in ClipProperty.values()) {
            val p = ClipProps()
            val v = property.read(p).toInt()
            assertTrue(property.name, v >= property.min(1920, 1080) && v <= property.max(1920, 1080))
        }
    }

    // ------------------------------------------------------------------ stopwatch, diamond, jumps

    @Test
    fun stopwatch_toggles_animation_for_a_linked_property() {
        val (m, id, _) = setup(start = 30L)
        assertTrue(ClipEditor.toggleStopwatch(m, id, ClipProperty.SCALE, 40L))
        assertTrue(ClipEditor.isAnimated(m.clip(id), ClipProperty.SCALE))
        assertTrue(m.clip(id).isAnimated(Channel.SCALE_X) && m.clip(id).isAnimated(Channel.SCALE_Y))
        assertEquals(listOf(10L), m.clip(id).keysOf(Channel.SCALE_X).map { it.frame })   // playhead 40 = local 10
        assertTrue(ClipEditor.toggleStopwatch(m, id, ClipProperty.SCALE, 40L))
        assertFalse(ClipEditor.isAnimated(m.clip(id), ClipProperty.SCALE))
    }

    @Test
    fun stopwatch_outside_the_clip_does_nothing() {
        val (m, id, _) = setup(start = 30L)
        assertFalse(ClipEditor.toggleStopwatch(m, id, ClipProperty.OPACITY, 5L))
        assertFalse(ClipEditor.toggleStopwatch(m, id, ClipProperty.OPACITY, 500L))
        assertTrue(m.clip(id).keys.isEmpty())
    }

    @Test
    fun slider_on_an_animated_property_outside_the_clip_is_refused() {
        val (m, id, _) = setup(start = 30L)
        ClipEditor.toggleStopwatch(m, id, ClipProperty.POSITION_X, 30L)
        val before = m.clip(id)
        m.beginGesture()
        assertFalse(ClipEditor.setValue(m, id, ClipProperty.POSITION_X, 99f, 5L))
        assertEquals(before, m.clip(id))
        // a plain property can still be changed anywhere
        assertTrue(ClipEditor.setValue(m, id, ClipProperty.POSITION_Y, 99f, 5L))
        assertEquals(99f, m.clip(id).props.posY, 0f)
    }

    @Test
    fun the_diamond_state_follows_the_playhead() {
        val (m, id, _) = setup()
        ClipEditor.toggleStopwatch(m, id, ClipProperty.OPACITY, 10L)
        assertTrue(ClipEditor.hasKeyHere(m.clip(id), ClipProperty.OPACITY, 10L))
        assertFalse(ClipEditor.hasKeyHere(m.clip(id), ClipProperty.OPACITY, 11L))
        assertTrue(ClipEditor.toggleKey(m, id, ClipProperty.OPACITY, 20L))
        assertTrue(ClipEditor.hasKeyHere(m.clip(id), ClipProperty.OPACITY, 20L))
    }

    @Test
    fun key_jumps_return_timeline_frames() {
        val (m, id, _) = setup(start = 100L)
        ClipEditor.toggleStopwatch(m, id, ClipProperty.OPACITY, 110L)   // local 10
        ClipEditor.toggleKey(m, id, ClipProperty.OPACITY, 150L)         // local 50
        assertEquals(150L, ClipEditor.jumpTarget(m, id, ClipProperty.OPACITY, 110L, true))
        assertEquals(110L, ClipEditor.jumpTarget(m, id, ClipProperty.OPACITY, 150L, false))
        assertNull(ClipEditor.jumpTarget(m, id, ClipProperty.OPACITY, 150L, true))
        assertNull(ClipEditor.jumpTarget(m, id, ClipProperty.OPACITY, 110L, false))
        assertEquals(110L, ClipEditor.jumpTarget(m, id, ClipProperty.OPACITY, 90L, true))   // from before the clip: the first key
    }

    // ------------------------------------------------------------------ easing button

    @Test
    fun the_easing_button_cycles_through_all_five_curves() {
        val (m, id, _) = setup()
        ClipEditor.toggleStopwatch(m, id, ClipProperty.SCALE, 0L)
        ClipEditor.toggleKey(m, id, ClipProperty.SCALE, 100L)
        assertEquals(Interp.LINEAR, ClipEditor.interpAt(m.clip(id), ClipProperty.SCALE, 30L))
        val seen = ArrayList<Interp>()
        repeat(5) { seen += ClipEditor.cycleInterp(m, id, ClipProperty.SCALE, 30L)!! }
        assertEquals(listOf(Interp.EASE, Interp.EASE_IN, Interp.EASE_OUT, Interp.HOLD, Interp.LINEAR), seen)
        // both linked channels changed together, in one undo step per press
        ClipEditor.cycleInterp(m, id, ClipProperty.SCALE, 30L)
        assertEquals(Interp.EASE, m.clip(id).keysOf(Channel.SCALE_X)[0].interp)
        assertEquals(Interp.EASE, m.clip(id).keysOf(Channel.SCALE_Y)[0].interp)
        m.undo()
        assertEquals(Interp.LINEAR, m.clip(id).keysOf(Channel.SCALE_X)[0].interp)
        assertEquals(Interp.LINEAR, m.clip(id).keysOf(Channel.SCALE_Y)[0].interp)
    }

    @Test
    fun the_easing_button_does_nothing_without_keys() {
        val (m, id, _) = setup()
        assertNull(ClipEditor.interpAt(m.clip(id), ClipProperty.OPACITY, 10L))
        assertNull(ClipEditor.cycleInterp(m, id, ClipProperty.OPACITY, 10L))
    }

    // ------------------------------------------------------------------ reset

    @Test
    fun reset_of_rotation_clears_turns_degrees_and_keys() {
        val (m, id, _) = setup()
        ClipEditor.toggleStopwatch(m, id, ClipProperty.TURNS, 0L)
        m.beginGesture(); ClipEditor.setValue(m, id, ClipProperty.TURNS, 2f, 60L)
        assertTrue(ClipEditor.reset(m, id, ClipProperty.TURNS))
        assertTrue(m.clip(id).keys.isEmpty())
        assertEquals(0f, m.clip(id).props.rotation, 0f)
    }
}
