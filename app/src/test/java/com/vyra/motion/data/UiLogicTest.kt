package com.vyra.motion.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The logic behind the Phase 4B-2 screens: tiles per layer kind, link list, curve editor, blur quality, encoder sizes. */
class UiLogicTest {

    private fun model() = TimelineModel(30, 1)

    private fun TimelineModel.image(name: String = "pic") = addMedia(MediaKind.IMAGE, name, 1920, 1080, 0L)

    // ------------------------------------------------------------------ tiles and panels per kind of layer

    @Test
    fun every_kind_of_layer_gets_exactly_the_tiles_that_make_sense() {
        val all = TileRules.Tile.values().toSet()
        assertEquals(all, TileRules.tilesFor(LayerKind.MEDIA))
        val nullTiles = TileRules.tilesFor(LayerKind.NULL)
        assertFalse(TileRules.Tile.OPACITY in nullTiles)
        assertFalse(TileRules.Tile.BLUR in nullTiles)
        assertTrue(TileRules.Tile.LINK in nullTiles && TileRules.Tile.THREE_D in nullTiles && TileRules.Tile.TRANSFORM in nullTiles)
        val camera = TileRules.tilesFor(LayerKind.CAMERA)
        assertEquals(
            setOf(
                TileRules.Tile.SPLIT, TileRules.Tile.TRIM_START, TileRules.Tile.TRIM_END,
                TileRules.Tile.PROPERTIES, TileRules.Tile.LINK
            ),
            camera
        )
    }

    @Test
    fun a_panel_that_means_nothing_for_the_layer_is_not_allowed() {
        assertTrue(TileRules.panelAllowed(LayerKind.MEDIA, Panel.TRANSFORM))
        assertTrue(TileRules.panelAllowed(LayerKind.MEDIA, Panel.OPACITY))
        assertTrue(TileRules.panelAllowed(LayerKind.NULL, Panel.TRANSFORM))
        assertFalse(TileRules.panelAllowed(LayerKind.NULL, Panel.OPACITY))
        assertFalse(TileRules.panelAllowed(LayerKind.CAMERA, Panel.TRANSFORM))
        assertFalse(TileRules.panelAllowed(LayerKind.CAMERA, Panel.OPACITY))
        for (kind in LayerKind.values()) {
            assertTrue(TileRules.panelAllowed(kind, Panel.PROPERTIES))
            assertTrue(TileRules.panelAllowed(kind, Panel.TILES))
            assertTrue(TileRules.panelAllowed(kind, Panel.EMPTY))
        }
    }

    // ------------------------------------------------------------------ names and sizes

    @Test
    fun layers_are_named_by_their_own_name_or_by_their_picture() {
        val m = model()
        val pic = m.addClip(m.image("holiday.jpg").id, 0)!!
        val n = m.addNull(0, 100)!!
        val cam = m.addCamera(0, 100)!!
        assertEquals("holiday.jpg", LayerTools.nameOf(m, m.clipById(pic.id)!!))
        assertEquals("Null 1", LayerTools.nameOf(m, m.clipById(n.id)!!))
        assertEquals("Camera 1", LayerTools.nameOf(m, m.clipById(cam.id)!!))
    }

    @Test
    fun a_new_null_or_camera_covers_the_whole_project_and_everything_already_on_the_timeline() {
        val m = model()
        assertEquals(300L, LayerTools.utilityLength(300, m))
        assertEquals(1L, LayerTools.utilityLength(0, m))
        m.addClip(m.image().id, 0)   // a picture lasts 5 s = 150 frames by default
        assertEquals(m.endFrame, LayerTools.utilityLength(10, m))
        assertTrue(LayerTools.utilityLength(10, m) >= m.endFrame)
    }

    // ------------------------------------------------------------------ the link list

    @Test
    fun the_link_list_offers_other_layers_marks_the_current_one_and_offers_unlinking_only_when_linked() {
        val m = model()
        val pic = m.addClip(m.image("a.jpg").id, 0)!!
        val n = m.addNull(0, 300)!!
        val cam = m.addCamera(0, 300)!!

        var choices = LayerTools.linkChoices(m, pic.id, "Nothing")
        assertTrue(choices.none { it.parentId == 0 })                 // not linked yet: no "Nothing" row
        assertTrue(choices.any { it.parentId == n.id })
        assertTrue(choices.none { it.parentId == cam.id })            // a camera cannot be followed
        assertTrue(choices.none { it.parentId == pic.id })            // nor can a layer follow itself
        assertTrue(choices.none { it.current })

        assertTrue(m.setParent(pic.id, n.id))
        choices = LayerTools.linkChoices(m, pic.id, "Nothing")
        assertEquals(0, choices[0].parentId)
        assertEquals("Nothing", choices[0].label)
        assertTrue(choices.single { it.parentId == n.id }.current)
        assertEquals("Null 1", choices.single { it.parentId == n.id }.label)

        // the Null cannot follow the picture that follows it (a loop)
        assertTrue(LayerTools.linkChoices(m, n.id, "Nothing").none { it.parentId == pic.id })
    }

    @Test
    fun layers_with_the_same_name_are_told_apart_by_their_lane() {
        val m = model()
        val media = m.image("same.jpg")
        val first = m.addClip(media.id, 0)!!
        val second = m.addClip(media.id, 0)!!      // same picture again, over the first one: another lane
        val n = m.addNull(0, 300)!!
        val labels = LayerTools.linkChoices(m, n.id, "Nothing").map { it.label }
        assertEquals(2, labels.size)
        assertTrue(labels.contains("same.jpg #" + (m.clipById(first.id)!!.track + 1)))
        assertTrue(labels.contains("same.jpg #" + (m.clipById(second.id)!!.track + 1)))
    }

    @Test
    fun a_lonely_layer_has_nothing_to_follow() {
        val m = model()
        val pic = m.addClip(m.image().id, 0)!!
        assertTrue(LayerTools.linkChoices(m, pic.id, "Nothing").isEmpty())
        assertTrue(LayerTools.linkChoices(m, 99, "Nothing").isEmpty())
    }

    // ------------------------------------------------------------------ the curve editor

    private fun animatedPosition(m: TimelineModel): Clip {
        val clip = m.addClip(m.image().id, 0)!!
        assertTrue(m.startAnimation(clip.id, ClipProperty.POSITION_X.channels, 0))
        assertTrue(m.setChannelValue(clip.id, Channel.POS_X, 30, 100f, false))
        return m.clipById(clip.id)!!
    }

    @Test
    fun the_ready_made_curves_match_the_five_simple_easings() {
        val pairs = listOf(
            Interp.LINEAR to BezPresets.LINEAR, Interp.EASE to BezPresets.EASE,
            Interp.EASE_IN to BezPresets.SLOW_START, Interp.EASE_OUT to BezPresets.SLOW_END
        )
        for ((interp, bez) in pairs) {
            for (i in 0..20) {
                val t = i / 20.0
                assertEquals("$interp at $t", interp.curve(t), bez.progress(t), 2e-3)
            }
        }
        assertEquals(BezPresets.LINEAR, BezPresets.forInterp(Interp.HOLD, BezPresets.SNAP))
        val own = Bez.of(0.1f, 0.2f, 0.3f, 0.4f)
        assertEquals(own, BezPresets.forInterp(Interp.BEZIER, own))
        assertEquals(BezPresets.EASE, BezPresets.forInterp(Interp.EASE, own))
    }

    @Test
    fun the_overshoot_curve_really_goes_past_the_end_value() {
        var peak = 0.0
        for (i in 0..100) peak = maxOf(peak, BezPresets.OVERSHOOT.progress(i / 100.0))
        assertTrue(peak > 1.05)
        assertEquals(1.0, BezPresets.OVERSHOOT.progress(1.0), 1e-9)
        assertEquals(0.0, BezPresets.OVERSHOOT.progress(0.0), 1e-9)
    }

    @Test
    fun the_copy_of_a_null_or_camera_goes_beside_it_with_a_new_number_and_does_not_lengthen_the_project() {
        val m = model()
        val n = m.addNull(0, 300)!!
        val cam = m.addCamera(0, 300)!!
        val end = m.endFrame
        val nCopy = m.duplicate(n.id)!!
        assertEquals(0L, nCopy.startFrame)
        assertEquals(300L, nCopy.durationFrames)
        assertTrue(nCopy.track != n.track && nCopy.track != cam.track)
        assertEquals("Null 2", nCopy.name)
        val camCopy = m.duplicate(cam.id)!!
        assertEquals("Camera 2", camCopy.name)
        assertEquals(LayerKind.CAMERA, camCopy.kind)
        assertEquals(end, m.endFrame)
        assertEquals(camCopy.id, m.selectedId)
        // one undo step takes the copy away again
        assertTrue(m.undo())
        assertEquals(null, m.clipById(camCopy.id))
        assertEquals(nCopy.id, m.clipById(nCopy.id)?.id)
    }

    @Test
    fun layers_with_the_same_name_on_the_same_lane_are_told_apart_in_the_link_list() {
        val m = model()
        val pic = m.addClip(m.image("a.jpg").id, 0)!!
        val right = m.split(pic.id, 30)!!
        val n = m.addNull(0, 300)!!
        val labels = LayerTools.linkChoices(m, n.id, "Nothing").map { it.label }
        assertEquals(labels.toSet().size, labels.size)                // no two rows read the same
        assertTrue(labels.any { it.contains("1.0s") })                // the right half starts after one second
        assertTrue(labels.any { it.contains("0.0s") })
        assertEquals(2, labels.count { it.startsWith("a.jpg") })
        assertTrue(right.id != pic.id)
    }

    @Test
    fun an_overshooting_curve_cannot_push_opacity_scale_or_lens_out_of_range() {
        val m = model()
        val clip = m.addClip(m.image().id, 0)!!
        // opacity 50 % -> 100 % with the overshoot curve would pass 100 % without a limit
        assertTrue(m.startAnimation(clip.id, listOf(Channel.OPACITY), 0))
        assertTrue(m.setChannelValue(clip.id, Channel.OPACITY, 30, 1f, false))
        assertTrue(CurveEditor.apply(m, clip.id, ClipProperty.OPACITY, 0, BezPresets.OVERSHOOT))
        val c = m.clipById(clip.id)!!
        var peak = 0f
        var low = 1f
        for (f in 0..30) {
            val v = c.valueAt(Channel.OPACITY, f.toDouble())
            peak = maxOf(peak, v); low = minOf(low, v)
            assertTrue("opacity $v at $f", v in 0f..1f)
        }
        assertEquals(1f, peak, 0f)
        assertEquals(c.propsAt(10.0).opacity, c.valueAt(Channel.OPACITY, 10.0), 0f)
        // the raw curve itself does overshoot: it is the limit that holds it, not a flat curve
        assertTrue(BezPresets.OVERSHOOT.progress(0.7) > 1.0)
        // positions keep the overshoot, that is what the curve is for
        assertTrue(m.startAnimation(clip.id, listOf(Channel.POS_X), 0))
        assertTrue(m.setChannelValue(clip.id, Channel.POS_X, 30, 100f, false))
        assertTrue(CurveEditor.apply(m, clip.id, ClipProperty.POSITION_X, 0, BezPresets.OVERSHOOT))
        val moved = m.clipById(clip.id)!!
        assertTrue((0..30).maxOf { moved.valueAt(Channel.POS_X, it.toDouble()) } > 101f)
        // the lens range holds for a curve that overshoots a keyed zoom
        val cam = m.addCamera(0, 60)!!
        assertTrue(m.startAnimation(cam.id, listOf(Channel.ZOOM), 0))
        assertTrue(m.setChannelValue(cam.id, Channel.ZOOM, 30, 50f, false))
        assertTrue(CurveEditor.apply(m, cam.id, ClipProperty.ZOOM, 0, BezPresets.OVERSHOOT))
        val lens = m.clipById(cam.id)!!
        assertTrue((0..30).all { lens.valueAt(Channel.ZOOM, it.toDouble()) <= 50f })
        // a negative scale would mirror the picture: the curve may dip, the scale stays at 0
        assertTrue(m.startAnimation(clip.id, listOf(Channel.SCALE_X), 0))
        assertTrue(m.setChannelValue(clip.id, Channel.SCALE_X, 30, 100f, false))
        assertTrue(m.setChannelValue(clip.id, Channel.SCALE_X, 0, 0f, false))
        assertTrue(CurveEditor.apply(m, clip.id, ClipProperty.SCALE, 0, Bez.of(0.2f, -1.5f, 0.8f, 1f)))
        val scaled = m.clipById(clip.id)!!
        assertTrue((0..30).all { scaled.valueAt(Channel.SCALE_X, it.toDouble()) >= 0f })
    }

    @Test
    fun a_curve_can_be_shaped_only_where_a_segment_exists() {
        val m = model()
        val clip = animatedPosition(m)
        val start = clip.startFrame
        // between key 0 and key 30
        assertNotNull(CurveEditor.targetAt(clip, ClipProperty.POSITION_X, start + 10))
        assertNotNull(CurveEditor.targetAt(clip, ClipProperty.POSITION_X, start))
        // on and after the last key there is no segment
        assertNull(CurveEditor.targetAt(clip, ClipProperty.POSITION_X, start + 30))
        assertNull(CurveEditor.targetAt(clip, ClipProperty.POSITION_X, start + 100))
        // a property without keys has none either
        assertNull(CurveEditor.targetAt(clip, ClipProperty.POSITION_Y, start + 10))
        assertFalse(CurveEditor.apply(m, clip.id, ClipProperty.POSITION_Y, start + 10, BezPresets.SNAP))
        assertFalse(CurveEditor.apply(m, clip.id, ClipProperty.POSITION_X, start + 30, BezPresets.SNAP))
    }

    @Test
    fun the_editor_starts_from_the_curve_that_is_there_and_applies_a_new_one_as_one_undo_step() {
        val m = model()
        val clip = animatedPosition(m)
        val start = clip.startFrame
        // a new key is linear: the editor starts as a straight line
        assertEquals(BezPresets.LINEAR, CurveEditor.targetAt(clip, ClipProperty.POSITION_X, start + 5)!!.bez)
        assertEquals(0L, CurveEditor.targetAt(clip, ClipProperty.POSITION_X, start + 5)!!.keyFrame)

        val before = m.serialize()
        assertTrue(CurveEditor.apply(m, clip.id, ClipProperty.POSITION_X, start + 5, BezPresets.SNAP))
        val after = m.clipById(clip.id)!!
        val key = after.keysOf(Channel.POS_X)[0]
        assertEquals(Interp.BEZIER, key.interp)
        assertEquals(BezPresets.SNAP, key.bez)
        assertEquals(BezPresets.SNAP, CurveEditor.targetAt(after, ClipProperty.POSITION_X, start + 5)!!.bez)
        assertTrue(m.serialize().contains("i=bez bz=0.8,0,0.2,1"))

        // the value in the middle of the segment now follows the curve: snap is slow at 25 %
        val quarter = after.propsAt(7.5).posX
        assertTrue("snap is slow at the start, got $quarter", quarter < 25f)

        assertTrue(m.undo())
        assertEquals(before, m.serialize())
    }

    @Test
    fun the_easing_button_leaves_a_custom_curve_by_going_back_to_linear() {
        assertEquals(Interp.LINEAR, nextInterp(Interp.BEZIER))
        assertEquals(Interp.EASE, nextInterp(Interp.LINEAR))
        assertEquals(Interp.LINEAR, nextInterp(Interp.HOLD))
        val m = model()
        val clip = animatedPosition(m)
        assertTrue(CurveEditor.apply(m, clip.id, ClipProperty.POSITION_X, clip.startFrame + 5, BezPresets.SNAP))
        assertEquals(Interp.LINEAR, ClipEditor.cycleInterp(m, clip.id, ClipProperty.POSITION_X, clip.startFrame + 5))
        assertEquals(Interp.LINEAR, m.clipById(clip.id)!!.keysOf(Channel.POS_X)[0].interp)
    }

    // ------------------------------------------------------------------ the curve pad

    private val box = BezierPad.Box(20f, 10f, 200f, 220f)

    @Test
    fun the_pad_maps_curve_points_to_pixels_and_back() {
        assertEquals(20f, BezierPad.pixelX(0f, box), 1e-4f)
        assertEquals(220f, BezierPad.pixelX(1f, box), 1e-4f)
        // the value 1.6 is the top edge, -0.6 the bottom edge, 0 and 1 in between
        assertEquals(10f, BezierPad.pixelY(BezierPad.Y_TOP, box), 1e-3f)
        assertEquals(230f, BezierPad.pixelY(BezierPad.Y_BOTTOM, box), 1e-3f)
        assertEquals(10f + 0.6f / 2.2f * 220f, BezierPad.pixelY(1f, box), 1e-3f)
        for (v in listOf(-0.5f, 0f, 0.3f, 1f, 1.5f)) {
            assertEquals(v, BezierPad.curveY(BezierPad.pixelY(v, box), box), 1e-4f)
            assertEquals(v.coerceIn(0f, 1f), BezierPad.curveX(BezierPad.pixelX(v, box), box), 1e-4f)
        }
        // dragging far outside keeps the dot inside the pad
        assertEquals(0f, BezierPad.curveX(-500f, box), 0f)
        assertEquals(1f, BezierPad.curveX(900f, box), 0f)
        assertEquals(BezierPad.Y_TOP, BezierPad.curveY(-900f, box), 0f)
        assertEquals(BezierPad.Y_BOTTOM, BezierPad.curveY(900f, box), 0f)
    }

    @Test
    fun a_finger_picks_the_nearer_dot_and_a_far_touch_picks_none() {
        val bez = Bez.of(0.25f, 0.1f, 0.75f, 0.9f)
        val p1x = BezierPad.pixelX(0.25f, box)
        val p1y = BezierPad.pixelY(0.1f, box)
        val p2x = BezierPad.pixelX(0.75f, box)
        val p2y = BezierPad.pixelY(0.9f, box)
        assertEquals(BezierPad.Handle.FIRST, BezierPad.pick(p1x + 5, p1y - 5, bez, box, 30f))
        assertEquals(BezierPad.Handle.SECOND, BezierPad.pick(p2x - 5, p2y + 5, bez, box, 30f))
        assertEquals(BezierPad.Handle.NONE, BezierPad.pick(120f, 130f - 1000f, bez, box, 30f))
        // both dots under the finger: the nearer wins
        val same = Bez.of(0.5f, 0.5f, 0.5f, 0.52f)
        assertEquals(BezierPad.Handle.SECOND, BezierPad.pick(BezierPad.pixelX(0.5f, box), BezierPad.pixelY(0.52f, box), same, box, 40f))
        // far away, "nearest" still answers
        assertEquals(BezierPad.Handle.FIRST, BezierPad.nearest(0f, 1000f, bez, box))
    }

    @Test
    fun dragging_a_dot_changes_only_that_dot_and_stays_on_the_pad() {
        val bez = Bez.of(0.25f, 0.1f, 0.75f, 0.9f)
        val moved = BezierPad.moved(bez, BezierPad.Handle.FIRST, BezierPad.pixelX(0.4f, box), BezierPad.pixelY(0.8f, box), box)
        assertEquals(0.4f, moved.x1, 1e-3f)
        assertEquals(0.8f, moved.y1, 1e-3f)
        assertEquals(bez.x2, moved.x2, 0f)
        assertEquals(bez.y2, moved.y2, 0f)
        val second = BezierPad.moved(bez, BezierPad.Handle.SECOND, 9999f, -9999f, box)
        assertEquals(1f, second.x2, 0f)
        assertEquals(BezierPad.Y_TOP, second.y2, 1e-4f)
        assertEquals(bez, BezierPad.moved(bez, BezierPad.Handle.NONE, 50f, 50f, box))
    }

    @Test
    fun the_readout_uses_the_css_notation() {
        assertEquals("cubic-bezier(0.8, 0, 0.2, 1)", BezierPad.readout(BezPresets.SNAP))
        assertEquals("cubic-bezier(0, 0, 1, 1)", BezierPad.readout(BezPresets.LINEAR))
        assertEquals("cubic-bezier(0.34, 1.56, 0.64, 1)", BezierPad.readout(BezPresets.OVERSHOOT))
    }

    // ------------------------------------------------------------------ blur quality

    @Test
    fun blur_quality_levels_grow_and_stay_inside_what_the_engine_allows() {
        val levels = BlurQuality.values()
        for (level in levels) {
            assertTrue(level.playingSamples in 1..32)
            assertTrue(level.stillSamples in 1..32)
            assertTrue(level.playingSamples <= level.stillSamples)
        }
        for (i in 1 until levels.size) {
            assertTrue(levels[i].playingSamples >= levels[i - 1].playingSamples)
            assertTrue(levels[i].stillSamples >= levels[i - 1].stillSamples)
        }
        assertEquals(BlurQuality.BALANCED, BlurQuality.DEFAULT)
        assertEquals(12, BlurQuality.DEFAULT.playingSamples)   // the engine's own default
        assertEquals(32, BlurQuality.DEFAULT.stillSamples)
    }

    @Test
    fun an_unknown_saved_blur_quality_becomes_the_default() {
        assertEquals(BlurQuality.FAST, BlurQuality.fromIndex(0))
        assertEquals(BlurQuality.BEST, BlurQuality.fromIndex(2))
        assertEquals(BlurQuality.DEFAULT, BlurQuality.fromIndex(-1))
        assertEquals(BlurQuality.DEFAULT, BlurQuality.fromIndex(77))
    }

    // ------------------------------------------------------------------ encoder sizes

    @Test
    fun sizes_are_rounded_up_to_the_encoder_steps() {
        assertEquals(1088, EncoderMath.alignUp(1080, 16))
        assertEquals(1920, EncoderMath.alignUp(1920, 16))
        assertEquals(1080, EncoderMath.alignUp(1080, 8))
        assertEquals(1081, EncoderMath.alignUp(1081, 1))
        assertEquals(1081, EncoderMath.alignUp(1081, 0))
        assertEquals(0, EncoderMath.alignUp(0, 16))
    }

    /** An encoder that only knows sizes in 16-pixel steps up to 2560x1440 and 40 fps (a phone encoder like the one that reported the problem). */
    private fun phoneEncoder(w: Int, h: Int) = w % 16 == 0 && h % 16 == 0 && w <= 2560 && h <= 2560 && w * h <= 2560 * 1440

    @Test
    fun a_size_the_encoder_only_knows_in_steps_is_reported_as_working_in_steps() {
        val answer = EncoderMath.check(1920, 1080, 16, 16, ::phoneEncoder)
        assertEquals(EncoderMath.Kind.ALIGNED, answer.kind)
        assertEquals(1920, answer.width)
        assertEquals(1088, answer.height)
    }

    @Test
    fun a_size_that_works_as_it_is_is_exact_and_a_size_that_is_too_big_is_refused() {
        assertEquals(EncoderMath.Kind.EXACT, EncoderMath.check(2560, 1440, 16, 16, ::phoneEncoder).kind)
        assertEquals(EncoderMath.Kind.NONE, EncoderMath.check(3840, 2160, 16, 16, ::phoneEncoder).kind)
        assertEquals(EncoderMath.Kind.NONE, EncoderMath.check(1920, 1080, 16, 16) { _, _ -> false }.kind)
    }

    @Test
    fun a_portrait_project_is_also_found_when_the_encoder_lists_the_size_on_its_side() {
        val landscapeOnly = { w: Int, h: Int -> w == 1920 && h == 1088 || w == 1920 && h == 1080 }
        val answer = EncoderMath.check(1080, 1920, 16, 16, landscapeOnly)
        assertEquals(EncoderMath.Kind.EXACT, answer.kind)
        // the size comes back in the orientation of the project
        assertEquals(1080, answer.width)
        assertEquals(1920, answer.height)
        // an encoder that only lists 1920x1088 on its side: portrait 1080x1920 works as 1088x1920
        val steps = EncoderMath.check(1080, 1920, 16, 16) { w, h -> w == 1920 && h == 1088 }
        assertEquals(EncoderMath.Kind.ALIGNED, steps.kind)
        assertEquals(1088, steps.width)
        assertEquals(1920, steps.height)
    }

    @Test
    fun the_better_encoder_answer_wins() {
        val none = EncoderMath.Support(EncoderMath.Kind.NONE, 1, 1)
        val steps = EncoderMath.Support(EncoderMath.Kind.ALIGNED, 1920, 1088)
        val exact = EncoderMath.Support(EncoderMath.Kind.EXACT, 1920, 1080)
        assertEquals(steps, EncoderMath.better(none, steps))
        assertEquals(exact, EncoderMath.better(steps, exact))
        assertEquals(exact, EncoderMath.better(exact, steps))
        assertEquals(steps, EncoderMath.better(steps, none))
    }
}
