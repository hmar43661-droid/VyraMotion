package com.vyra.motion.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Keyframe animation: interpolation maths, the stopwatch/diamond operations, and how split/trim/duplicate treat keys. */
class KeyframeTest {

    private val delta = 1e-3f

    private fun model() = TimelineModel(30, 1)

    /** A model with one 150-frame picture clip starting at [start]. */
    private fun withClip(start: Long = 0L): Pair<TimelineModel, Clip> {
        val m = model()
        val media = m.addMedia(MediaKind.IMAGE, "pic", 1920, 1080, 0L)
        return m to m.addClip(media.id, start)!!
    }

    private fun TimelineModel.clip(id: Int) = clipById(id)!!

    // ------------------------------------------------------------------ interpolation maths

    @Test
    fun defaults_of_channels_match_a_fresh_clip() {
        val p = ClipProps()
        for (c in Channel.values()) assertEquals(c.name, c.default, p[c], 0f)
    }

    @Test
    fun interpolation_matches_the_values_the_engine_tests_expect() {
        // the same numbers as keyframes_interpolate_in_local_time in native-tests/timeline_test.cpp
        val x = listOf(
            Keyframe(0, -300f, Interp.LINEAR),
            Keyframe(40, 300f, Interp.HOLD),
            Keyframe(50, 0f, Interp.LINEAR)
        )
        assertEquals(-300f, interpolateKeys(x, 0.0), delta)
        assertEquals(-150f, interpolateKeys(x, 10.0), delta)
        assertEquals(0f, interpolateKeys(x, 20.0), delta)
        assertEquals(285f, interpolateKeys(x, 39.0), delta)
        assertEquals(300f, interpolateKeys(x, 40.0), delta)
        assertEquals(300f, interpolateKeys(x, 49.0), delta)   // hold: stays until the next key
        assertEquals(0f, interpolateKeys(x, 50.0), delta)
        assertEquals(0f, interpolateKeys(x, 99.0), delta)     // after the last key: held
        assertEquals(-300f, interpolateKeys(x, -5.0), delta)  // before the first key: held
        assertEquals(-300f + 600f * (10.5f / 40f), interpolateKeys(x, 10.5), delta)

        val o = listOf(Keyframe(10, 0f, Interp.EASE), Keyframe(20, 1f, Interp.LINEAR))
        assertEquals(0.5f, interpolateKeys(o, 15.0), delta)
        assertEquals(0.216f, interpolateKeys(o, 13.0), delta)
    }

    @Test
    fun ease_curves_have_the_right_shape() {
        assertEquals(0.25, Interp.LINEAR.curve(0.25), 1e-9)
        assertEquals(0.5, Interp.EASE.curve(0.5), 1e-9)
        assertTrue(Interp.EASE.curve(0.25) < 0.25)
        assertTrue(Interp.EASE_IN.curve(0.5) < 0.5)
        assertTrue(Interp.EASE_OUT.curve(0.5) > 0.5)
        assertEquals(1.0, Interp.EASE_IN.curve(5.0), 1e-9)   // clamped
        assertEquals(0.0, Interp.EASE_OUT.curve(-5.0), 1e-9)
    }

    // ------------------------------------------------------------------ plain values through the same door

    @Test
    fun a_property_without_keys_just_changes_its_plain_value_and_undoes() {
        val (m, clip) = withClip()
        assertTrue(m.setChannelValue(clip.id, Channel.POS_X, 40L, 120f, true))
        assertEquals(120f, m.clip(clip.id).props.posX, 0f)
        assertTrue(m.undo())
        assertEquals(0f, m.clip(clip.id).props.posX, 0f)
    }

    @Test
    fun values_are_clamped_to_the_channel_range() {
        val (m, clip) = withClip()
        m.setChannelValue(clip.id, Channel.OPACITY, 0L, 7f, true)
        m.setChannelValue(clip.id, Channel.SCALE_X, 0L, -50f, true)
        m.setChannelValue(clip.id, Channel.PIVOT_X, 0L, 99f, true)
        assertEquals(1f, m.clip(clip.id).props.opacity, 0f)
        assertEquals(0f, m.clip(clip.id).props.scaleX, 0f)
        assertEquals(10f, m.clip(clip.id).props.pivotX, 0f)
    }

    // ------------------------------------------------------------------ stopwatch

    @Test
    fun stopwatch_on_creates_a_key_with_the_current_value() {
        val (m, clip) = withClip()
        m.setChannelValue(clip.id, Channel.POS_X, 0L, 55f, true)
        assertTrue(m.startAnimation(clip.id, listOf(Channel.POS_X), 20L))
        val keys = m.clip(clip.id).keysOf(Channel.POS_X)
        assertEquals(listOf(Keyframe(20L, 55f, Interp.LINEAR)), keys)
        assertTrue(m.clip(clip.id).isAnimated(Channel.POS_X))
        assertFalse(m.startAnimation(clip.id, listOf(Channel.POS_X), 30L))   // already animated: nothing to do
    }

    @Test
    fun stopwatch_on_is_refused_outside_the_clip() {
        val (m, clip) = withClip(start = 100L)
        assertFalse(m.startAnimation(clip.id, listOf(Channel.OPACITY), -5L))
        assertFalse(m.startAnimation(clip.id, listOf(Channel.OPACITY), clip.durationFrames))
        assertTrue(m.clip(clip.id).keys.isEmpty())
    }

    @Test
    fun stopwatch_off_keeps_the_value_at_the_playhead_and_removes_the_keys() {
        val (m, clip) = withClip()
        m.startAnimation(clip.id, listOf(Channel.POS_X), 0L)
        m.setChannelValue(clip.id, Channel.POS_X, 100L, 300f, true)   // second key: 0 -> 300 over 100 frames
        assertTrue(m.stopAnimation(clip.id, listOf(Channel.POS_X), 50L))
        assertTrue(m.clip(clip.id).keys.isEmpty())
        assertEquals(150f, m.clip(clip.id).props.posX, delta)         // the picture does not jump
        assertTrue(m.undo())
        assertEquals(2, m.clip(clip.id).keysOf(Channel.POS_X).size)   // one undo step brings the animation back
    }

    @Test
    fun auto_key_when_the_slider_moves_an_animated_property() {
        val (m, clip) = withClip()
        m.startAnimation(clip.id, listOf(Channel.OPACITY), 0L)
        assertTrue(m.setChannelValue(clip.id, Channel.OPACITY, 60L, 0.25f, true))
        val keys = m.clip(clip.id).keysOf(Channel.OPACITY)
        assertEquals(listOf(0L, 60L), keys.map { it.frame })
        assertEquals(0.25f, keys[1].value, 0f)
        // moving it again at the same frame replaces that key instead of adding one
        assertTrue(m.setChannelValue(clip.id, Channel.OPACITY, 60L, 0.5f, true))
        assertEquals(2, m.clip(clip.id).keysOf(Channel.OPACITY).size)
        assertEquals(0.5f, m.clip(clip.id).keysOf(Channel.OPACITY)[1].value, 0f)
        // and the value in between follows the keys
        assertEquals(0.75f, m.clip(clip.id).valueAt(Channel.OPACITY, 30.0), delta)
    }

    @Test
    fun auto_key_is_refused_outside_the_clip_and_changes_nothing() {
        val (m, clip) = withClip()
        m.startAnimation(clip.id, listOf(Channel.OPACITY), 0L)
        val before = m.clip(clip.id)
        assertFalse(m.setChannelValue(clip.id, Channel.OPACITY, -1L, 0.2f, true))
        assertFalse(m.setChannelValue(clip.id, Channel.OPACITY, clip.durationFrames, 0.2f, true))
        assertEquals(before, m.clip(clip.id))
    }

    @Test
    fun one_slider_drag_over_an_animated_property_is_one_undo_step() {
        val (m, clip) = withClip()
        m.startAnimation(clip.id, listOf(Channel.POS_Y), 0L)
        m.beginGesture()
        for (v in 10..100 step 10) m.setChannelValue(clip.id, Channel.POS_Y, 50L, v.toFloat(), false)
        assertEquals(100f, m.clip(clip.id).keysOf(Channel.POS_Y).first { it.frame == 50L }.value, 0f)
        m.undo()  // the whole drag
        assertEquals(listOf(0L), m.clip(clip.id).keysOf(Channel.POS_Y).map { it.frame })
    }

    // ------------------------------------------------------------------ diamond

    @Test
    fun diamond_adds_then_removes_a_key_and_bakes_the_last_value() {
        val (m, clip) = withClip()
        m.setChannelValue(clip.id, Channel.SCALE_X, 0L, 80f, true)
        assertTrue(m.toggleKey(clip.id, listOf(Channel.SCALE_X), 10L))
        assertEquals(listOf(Keyframe(10L, 80f)), m.clip(clip.id).keysOf(Channel.SCALE_X))
        assertTrue(m.toggleKey(clip.id, listOf(Channel.SCALE_X), 40L))
        assertEquals(listOf(10L, 40L), m.clip(clip.id).keysOf(Channel.SCALE_X).map { it.frame })
        // remove both again: the last removal leaves the property un-animated with its value kept
        assertTrue(m.toggleKey(clip.id, listOf(Channel.SCALE_X), 40L))
        assertTrue(m.toggleKey(clip.id, listOf(Channel.SCALE_X), 10L))
        assertFalse(m.clip(clip.id).isAnimated(Channel.SCALE_X))
        assertEquals(80f, m.clip(clip.id).props.scaleX, 0f)
    }

    @Test
    fun diamond_on_a_linked_pair_keys_both_channels() {
        val (m, clip) = withClip()
        val both = listOf(Channel.SCALE_X, Channel.SCALE_Y)
        m.toggleKey(clip.id, both, 5L)
        assertEquals(listOf(5L), m.clip(clip.id).keysOf(Channel.SCALE_X).map { it.frame })
        assertEquals(listOf(5L), m.clip(clip.id).keysOf(Channel.SCALE_Y).map { it.frame })
        m.toggleKey(clip.id, both, 5L)
        assertTrue(m.clip(clip.id).keys.isEmpty())
    }

    @Test
    fun diamond_outside_the_clip_is_refused() {
        val (m, clip) = withClip(start = 50L)
        assertFalse(m.toggleKey(clip.id, listOf(Channel.OPACITY), -1L))
        assertFalse(m.toggleKey(clip.id, listOf(Channel.OPACITY), 150L))
        assertTrue(m.clip(clip.id).keys.isEmpty())
    }

    @Test
    fun undo_and_redo_bring_keys_back_and_forth() {
        val (m, clip) = withClip()
        m.toggleKey(clip.id, listOf(Channel.ROTATION), 0L)
        m.setChannelValue(clip.id, Channel.ROTATION, 90L, 1080f, true)   // three turns
        assertEquals(1080f, m.clip(clip.id).valueAt(Channel.ROTATION, 90.0), 0f)
        assertEquals(540f, m.clip(clip.id).valueAt(Channel.ROTATION, 45.0), delta)
        m.undo()
        assertEquals(1, m.clip(clip.id).keysOf(Channel.ROTATION).size)
        m.undo()
        assertTrue(m.clip(clip.id).keys.isEmpty())
        m.redo()
        m.redo()
        assertEquals(2, m.clip(clip.id).keysOf(Channel.ROTATION).size)
    }

    // ------------------------------------------------------------------ interpolation setting + navigation

    @Test
    fun interpolation_applies_to_the_segment_after_the_key_at_or_before_the_playhead() {
        val (m, clip) = withClip()
        m.toggleKey(clip.id, listOf(Channel.POS_X), 0L)
        m.setChannelValue(clip.id, Channel.POS_X, 100L, 200f, true)
        assertTrue(m.setInterp(clip.id, Channel.POS_X, 30L, Interp.EASE))   // playhead inside the segment 0..100
        assertEquals(Interp.EASE, m.clip(clip.id).keysOf(Channel.POS_X)[0].interp)
        assertEquals(Interp.LINEAR, m.clip(clip.id).keysOf(Channel.POS_X)[1].interp)
        assertEquals(100f, m.clip(clip.id).valueAt(Channel.POS_X, 50.0), delta)   // ease is symmetric
        assertTrue(m.clip(clip.id).valueAt(Channel.POS_X, 25.0) < 50f)           // and slow at the start
        assertTrue(m.undo())
        assertEquals(Interp.LINEAR, m.clip(clip.id).keysOf(Channel.POS_X)[0].interp)
    }

    @Test
    fun interpolation_cannot_be_set_before_the_first_key() {
        val (m, clip) = withClip()
        m.toggleKey(clip.id, listOf(Channel.POS_X), 50L)
        assertFalse(m.setInterp(clip.id, Channel.POS_X, 10L, Interp.HOLD))
        assertFalse(m.setInterp(clip.id, Channel.POS_Y, 60L, Interp.HOLD))   // not animated at all
    }

    @Test
    fun a_new_key_between_two_others_inherits_the_curve_of_the_segment() {
        val (m, clip) = withClip()
        m.toggleKey(clip.id, listOf(Channel.POS_X), 0L)
        m.setChannelValue(clip.id, Channel.POS_X, 100L, 100f, true)
        m.setInterp(clip.id, Channel.POS_X, 0L, Interp.EASE_OUT)
        m.setChannelValue(clip.id, Channel.POS_X, 50L, 90f, true)
        assertEquals(Interp.EASE_OUT, m.clip(clip.id).keysOf(Channel.POS_X)[1].interp)
    }

    @Test
    fun previous_and_next_key_navigation_uses_the_union_of_the_channels() {
        val (m, clip) = withClip()
        val both = listOf(Channel.SCALE_X, Channel.SCALE_Y)
        m.toggleKey(clip.id, listOf(Channel.SCALE_X), 10L)
        m.toggleKey(clip.id, listOf(Channel.SCALE_Y), 20L)
        m.toggleKey(clip.id, listOf(Channel.SCALE_X), 40L)
        assertEquals(listOf(10L, 20L, 40L), m.clip(clip.id).keyFrames(both))
        assertNull(m.previousKeyFrame(clip.id, both, 10L))
        assertEquals(10L, m.previousKeyFrame(clip.id, both, 15L))
        assertEquals(20L, m.nextKeyFrame(clip.id, both, 10L))
        assertEquals(40L, m.nextKeyFrame(clip.id, both, 20L))
        assertNull(m.nextKeyFrame(clip.id, both, 40L))
    }

    @Test
    fun reset_removes_keys_and_restores_the_default() {
        val (m, clip) = withClip()
        m.setChannelValue(clip.id, Channel.PIVOT_X, 0L, 0.9f, true)
        m.toggleKey(clip.id, listOf(Channel.PIVOT_X), 5L)
        assertTrue(m.resetChannels(clip.id, listOf(Channel.PIVOT_X)))
        assertTrue(m.clip(clip.id).keys.isEmpty())
        assertEquals(0.5f, m.clip(clip.id).props.pivotX, 0f)
        assertTrue(m.undo())
        assertTrue(m.clip(clip.id).isAnimated(Channel.PIVOT_X))
    }

    // ------------------------------------------------------------------ editing a clip that has keys

    @Test
    fun split_keeps_the_animation_continuous_across_the_cut() {
        val (m, clip) = withClip()
        m.toggleKey(clip.id, listOf(Channel.POS_X), 0L)
        m.setChannelValue(clip.id, Channel.POS_X, 100L, 300f, true)   // 0 -> 300 over 100 frames (3 px / frame)
        m.toggleKey(clip.id, listOf(Channel.OPACITY), 20L)             // only a different channel is animated here too
        val right = m.split(clip.id, 40L)!!
        val left = m.clip(clip.id)
        assertEquals(40L, left.durationFrames)
        assertEquals(117f, left.valueAt(Channel.POS_X, 39.0), delta)   // timeline frame 39
        assertEquals(120f, right.valueAt(Channel.POS_X, 0.0), delta)   // timeline frame 40, the first frame of the right half
        assertEquals(123f, right.valueAt(Channel.POS_X, 1.0), delta)
        assertEquals(300f, right.valueAt(Channel.POS_X, 60.0), delta)  // the original key at 100 is now at 60
        // a channel whose keys are all before the cut: both halves keep that value
        assertEquals(1f, left.valueAt(Channel.OPACITY, 10.0), 0f)
        assertEquals(1f, right.valueAt(Channel.OPACITY, 0.0), 0f)
        assertTrue(right.isAnimated(Channel.OPACITY))
        // channels that were never animated stay plain
        assertFalse(left.isAnimated(Channel.POS_Y))
        assertFalse(right.isAnimated(Channel.POS_Y))
    }

    @Test
    fun split_before_the_first_key_holds_the_first_value_in_the_left_half() {
        val (m, clip) = withClip()
        m.toggleKey(clip.id, listOf(Channel.POS_X), 80L)
        m.setChannelValue(clip.id, Channel.POS_X, 120L, 50f, true)
        val right = m.split(clip.id, 40L)!!
        assertEquals(0f, m.clip(clip.id).valueAt(Channel.POS_X, 10.0), 0f)   // value of the first key (0) held
        assertEquals(0f, right.valueAt(Channel.POS_X, 0.0), 0f)
        assertEquals(0f, right.valueAt(Channel.POS_X, 40.0), delta)          // the key at 80 became 40
        assertEquals(50f, right.valueAt(Channel.POS_X, 80.0), delta)
    }

    @Test
    fun split_keeps_a_hold_segment_exact() {
        val (m, clip) = withClip()
        m.toggleKey(clip.id, listOf(Channel.POS_X), 0L)
        m.setChannelValue(clip.id, Channel.POS_X, 100L, 80f, true)
        m.setInterp(clip.id, Channel.POS_X, 0L, Interp.HOLD)
        val right = m.split(clip.id, 40L)!!
        assertEquals(0f, right.valueAt(Channel.POS_X, 30.0), 0f)   // still held at the first value
        assertEquals(80f, right.valueAt(Channel.POS_X, 60.0), 0f)  // jumps at the original key (frame 100)
    }

    @Test
    fun trimming_the_start_keeps_keys_on_the_same_timeline_moments() {
        val (m, clip) = withClip(start = 0L)
        m.toggleKey(clip.id, listOf(Channel.POS_X), 10L)
        m.setChannelValue(clip.id, Channel.POS_X, 110L, 200f, true)    // 100 px at frame 10 ... 200 px at 110
        m.setChannelValue(clip.id, Channel.POS_X, 10L, 100f, true)
        val atTimeline60Before = m.clip(clip.id).valueAt(Channel.POS_X, 60.0)
        assertEquals(25, m.trimStart(clip.id, 25L)!!.toInt())
        val trimmed = m.clip(clip.id)
        assertEquals(listOf(-15L, 85L), trimmed.keysOf(Channel.POS_X).map { it.frame })
        // timeline frame 60 is now local frame 35
        assertEquals(atTimeline60Before, trimmed.valueAt(Channel.POS_X, 35.0), delta)
    }

    @Test
    fun trimming_the_end_and_moving_leave_keys_alone() {
        val (m, clip) = withClip(start = 0L)
        m.toggleKey(clip.id, listOf(Channel.OPACITY), 30L)
        val keys = m.clip(clip.id).keys
        m.trimEnd(clip.id, 100L)
        assertEquals(keys, m.clip(clip.id).keys)
        assertTrue(m.move(clip.id, 200L, 0))
        assertEquals(keys, m.clip(clip.id).keys)
    }

    @Test
    fun duplicate_copies_the_animation() {
        val (m, clip) = withClip()
        m.toggleKey(clip.id, listOf(Channel.ROTATION), 5L)
        val copy = m.duplicate(clip.id)!!
        assertEquals(m.clip(clip.id).keys, copy.keys)
    }

    // ------------------------------------------------------------------ text for the engine

    @Test
    fun serialize_writes_keyframe_lines_after_their_clip() {
        val (m, clip) = withClip(start = 30L)
        m.setChannelValue(clip.id, Channel.PIVOT_X, 0L, 0.25f, true)
        m.toggleKey(clip.id, listOf(Channel.POS_X), 0L)
        m.setChannelValue(clip.id, Channel.POS_X, 45L, 300f, true)
        m.setInterp(clip.id, Channel.POS_X, 0L, Interp.EASE)
        m.toggleKey(clip.id, listOf(Channel.OPACITY), 10L)
        val lines = m.serialize().trimEnd().split("\n")
        assertEquals("VYRA-TL 2", lines[0])
        assertEquals("C id=1 media=1 track=0 start=30 len=150 in=0 speed=1 opacity=1 x=0 y=0 sx=100 sy=100 rot=0 px=0.25 py=0.5", lines[2])
        assertEquals(
            listOf(
                "K clip=1 ch=opacity f=10 v=1 i=lin",
                "K clip=1 ch=x f=0 v=0 i=ease",
                "K clip=1 ch=x f=45 v=300 i=lin"
            ),
            lines.drop(3)
        )
    }

    @Test
    fun propsAt_combines_plain_and_animated_values() {
        val (m, clip) = withClip()
        m.setChannelValue(clip.id, Channel.SCALE_X, 0L, 60f, true)
        m.toggleKey(clip.id, listOf(Channel.POS_X), 0L)
        m.setChannelValue(clip.id, Channel.POS_X, 100L, 100f, true)
        val p = m.clip(clip.id).propsAt(50.0)
        assertEquals(50f, p.posX, delta)
        assertEquals(60f, p.scaleX, 0f)
        assertEquals(1f, p.opacity, 0f)
    }
}
