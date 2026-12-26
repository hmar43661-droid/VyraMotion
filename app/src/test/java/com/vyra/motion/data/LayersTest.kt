package com.vyra.motion.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Null objects, following (parenting), 3D, the camera, motion blur settings, custom ease curves and the engine text for them. */
class LayersTest {

    private fun model() = TimelineModel(30, 1)

    private fun TimelineModel.image(name: String = "pic") = addMedia(MediaKind.IMAGE, name, 1920, 1080, 0L)

    private fun TimelineModel.clip(id: Int): Clip = clipById(id)!!

    private fun twoPictures(): Triple<TimelineModel, Clip, Clip> {
        val m = model()
        val a = m.addClip(m.image().id, 0)!!
        val b = m.addClip(m.image().id, 200)!!
        return Triple(m, a, b)
    }

    // ------------------------------------------------------------------ adding Null objects and cameras

    @Test
    fun a_null_is_an_invisible_layer_without_picture() {
        val m = model()
        val n = m.addNull(0, 300)!!
        assertEquals(LayerKind.NULL, n.kind)
        assertEquals(0, n.mediaId)
        assertEquals(300L, n.durationFrames)
        assertEquals("Null 1", n.name)
        assertEquals(n.id, m.selectedId)
        assertFalse(n.threeD)
        assertEquals("Null 2", m.addNull(0, 300)!!.name)
    }

    @Test
    fun a_null_over_pictures_goes_on_a_new_layer_above() {
        val (m, a, _) = twoPictures()
        val n = m.addNull(0, 300)!!
        assertTrue(n.track > a.track)
    }

    @Test
    fun the_first_camera_switches_the_existing_layers_to_3d_and_later_layers_start_in_3d() {
        val (m, a, b) = twoPictures()
        val cam = m.addCamera(0, 300)!!
        assertEquals(LayerKind.CAMERA, cam.kind)
        assertTrue(cam.threeD)
        assertEquals("Camera 1", cam.name)
        assertTrue(m.clip(a.id).threeD && m.clip(b.id).threeD)
        val c = m.addClip(m.image().id, 400)!!
        assertTrue(c.threeD)
        assertTrue(m.addNull(0, 10)!!.threeD)
    }

    @Test
    fun undoing_the_camera_also_undoes_the_3d_switch_of_the_other_layers() {
        val (m, a, _) = twoPictures()
        m.addCamera(0, 300)
        assertTrue(m.clip(a.id).threeD)
        m.undo()
        assertFalse(m.clip(a.id).threeD)
        assertFalse(m.hasCamera())
    }

    @Test
    fun a_second_camera_does_not_touch_layers_that_were_switched_back() {
        val (m, a, _) = twoPictures()
        m.addCamera(0, 300)
        m.setThreeD(a.id, false)
        m.addCamera(0, 300)
        assertFalse(m.clip(a.id).threeD)
    }

    @Test
    fun a_camera_cannot_be_switched_out_of_3d() {
        val m = model()
        val cam = m.addCamera(0, 30)!!
        assertFalse(m.setThreeD(cam.id, false))
        assertTrue(m.clip(cam.id).threeD)
    }

    @Test
    fun the_layers_are_limited_by_the_track_count() {
        val m = model()
        repeat(TimelineModel.MAX_TRACKS) { assertNotNull(m.addNull(0, 30)) }
        assertNull(m.addNull(0, 30))
        assertNull(m.addCamera(0, 30))
        assertEquals(TimelineModel.MAX_TRACKS, m.clips.size)
    }

    // ------------------------------------------------------------------ following another layer

    @Test
    fun a_layer_can_follow_a_null_and_stop_following() {
        val (m, a, _) = twoPictures()
        val n = m.addNull(0, 300)!!
        assertEquals(TimelineModel.LinkCheck.OK, m.canSetParent(a.id, n.id))
        assertTrue(m.setParent(a.id, n.id))
        assertEquals(n.id, m.clip(a.id).parentId)
        assertEquals(listOf(a.id), m.children(n.id).map { it.id })
        assertTrue(m.hasChildren(n.id))
        assertTrue(m.setParent(a.id, 0))
        assertEquals(0, m.clip(a.id).parentId)
        assertFalse(m.hasChildren(n.id))
    }

    @Test
    fun linking_is_one_undo_step() {
        val (m, a, _) = twoPictures()
        val n = m.addNull(0, 300)!!
        m.setParent(a.id, n.id)
        m.undo()
        assertEquals(0, m.clip(a.id).parentId)
        m.redo()
        assertEquals(n.id, m.clip(a.id).parentId)
    }

    @Test
    fun a_layer_may_not_follow_itself_a_camera_or_a_missing_layer() {
        val (m, a, _) = twoPictures()
        val cam = m.addCamera(0, 300)!!
        assertEquals(TimelineModel.LinkCheck.SELF, m.canSetParent(a.id, a.id))
        assertEquals(TimelineModel.LinkCheck.CAMERA_PARENT, m.canSetParent(a.id, cam.id))
        assertEquals(TimelineModel.LinkCheck.NOT_FOUND, m.canSetParent(a.id, 999))
        assertEquals(TimelineModel.LinkCheck.NOT_FOUND, m.canSetParent(999, a.id))
        assertFalse(m.setParent(a.id, a.id))
        assertFalse(m.setParent(a.id, cam.id))
        assertEquals(0, m.clip(a.id).parentId)
    }

    @Test
    fun a_camera_can_follow_a_null() {
        val m = model()
        val n = m.addNull(0, 300)!!
        val cam = m.addCamera(0, 300)!!
        assertTrue(m.setParent(cam.id, n.id))
        assertEquals(n.id, m.clip(cam.id).parentId)
    }

    @Test
    fun loops_are_refused() {
        val m = model()
        val a = m.addNull(0, 30)!!
        val b = m.addNull(0, 30)!!
        val c = m.addNull(0, 30)!!
        assertTrue(m.setParent(b.id, a.id))
        assertTrue(m.setParent(c.id, b.id))
        assertEquals(TimelineModel.LinkCheck.LOOP, m.canSetParent(a.id, c.id))
        assertEquals(TimelineModel.LinkCheck.LOOP, m.canSetParent(a.id, b.id))
        assertFalse(m.setParent(a.id, c.id))
        assertEquals(0, m.clip(a.id).parentId)
    }

    @Test
    fun a_chain_may_have_eight_layers_but_not_nine() {
        val m = model()
        val nulls = (1..9).map { m.addNull(0, 30)!! }
        // nulls[0] <- nulls[1] <- ... <- nulls[7]: 8 layers
        for (i in 1..7) assertTrue(m.setParent(nulls[i].id, nulls[i - 1].id))
        assertEquals(TimelineModel.LinkCheck.TOO_DEEP, m.canSetParent(nulls[8].id, nulls[7].id))
        assertFalse(m.setParent(nulls[8].id, nulls[7].id))
        // the same limit counts the other way round: nothing may be put on top of the root of a full chain
        assertEquals(TimelineModel.LinkCheck.TOO_DEEP, m.canSetParent(nulls[0].id, nulls[8].id))
        // a shorter chain is still fine
        assertEquals(TimelineModel.LinkCheck.OK, m.canSetParent(nulls[8].id, nulls[1].id))
    }

    @Test
    fun moving_a_whole_branch_under_another_layer_counts_its_depth() {
        val m = model()
        val root = m.addNull(0, 30)!!
        val mid = m.addNull(0, 30)!!
        val leaf = m.addNull(0, 30)!!
        val other = m.addNull(0, 30)!!
        m.setParent(leaf.id, mid.id)           // mid <- leaf: 2 layers
        // chain under `other`: 1 + 2 = 3 layers: fine
        assertEquals(TimelineModel.LinkCheck.OK, m.canSetParent(mid.id, other.id))
        assertEquals(TimelineModel.LinkCheck.OK, m.canSetParent(mid.id, root.id))
    }

    @Test
    fun the_list_of_possible_parents_leaves_out_what_would_not_work() {
        val m = model()
        val img = m.addClip(m.image().id, 0)!!
        val n1 = m.addNull(0, 30)!!
        val n2 = m.addNull(0, 30)!!
        val cam = m.addCamera(0, 30)!!
        m.setParent(n2.id, n1.id)
        // for n1: n2 follows it (loop) and the camera is not allowed
        assertEquals(setOf(img.id), m.possibleParents(n1.id).map { it.id }.toSet())
        // for the picture: both nulls but not the camera and not itself
        assertEquals(setOf(n1.id, n2.id), m.possibleParents(img.id).map { it.id }.toSet())
        assertTrue(cam.id !in m.possibleParents(img.id).map { it.id })
    }

    @Test
    fun deleting_a_layer_unlinks_its_followers_in_the_same_undo_step() {
        val (m, a, b) = twoPictures()
        val n = m.addNull(0, 300)!!
        m.setParent(a.id, n.id)
        m.setParent(b.id, n.id)
        m.delete(n.id)
        assertEquals(0, m.clip(a.id).parentId)
        assertEquals(0, m.clip(b.id).parentId)
        m.undo()
        assertEquals(n.id, m.clip(a.id).parentId)
        assertEquals(n.id, m.clip(b.id).parentId)
    }

    @Test
    fun a_layer_with_followers_cannot_be_split() {
        val (m, a, _) = twoPictures()
        val n = m.addNull(0, 300)!!
        m.setParent(a.id, n.id)
        assertNull(m.split(n.id, 100))
        assertFalse(TileRules.canSplit(m, m.clip(n.id), 100))
        assertTrue(TileRules.canSplit(m, m.clip(a.id), 100))
        m.setParent(a.id, 0)
        assertTrue(TileRules.canSplit(m, m.clip(n.id), 100))
        assertNotNull(m.split(n.id, 100))
    }

    @Test
    fun splitting_a_follower_keeps_both_halves_following() {
        val (m, a, _) = twoPictures()
        val n = m.addNull(0, 300)!!
        m.setParent(a.id, n.id)
        val right = m.split(a.id, 60)!!
        assertEquals(n.id, right.parentId)
        assertEquals(n.id, m.clip(a.id).parentId)
    }

    @Test
    fun duplicating_a_follower_keeps_the_link() {
        val (m, a, _) = twoPictures()
        val n = m.addNull(0, 300)!!
        m.setParent(a.id, n.id)
        val copy = m.duplicate(a.id)!!
        assertEquals(n.id, copy.parentId)
    }

    // ------------------------------------------------------------------ 3D, the eye, motion blur

    @Test
    fun the_3d_switch_and_the_eye_are_single_undo_steps() {
        val (m, a, _) = twoPictures()
        assertTrue(m.setThreeD(a.id, true))
        assertTrue(m.clip(a.id).threeD)
        assertTrue(m.setVisible(a.id, false))
        assertFalse(m.clip(a.id).visible)
        m.undo()
        assertTrue(m.clip(a.id).visible)
        m.undo()
        assertFalse(m.clip(a.id).threeD)
        val before = m.revision
        m.setThreeD(a.id, false)           // already off: nothing happens
        m.setVisible(a.id, true)
        assertEquals(before, m.revision)
    }

    @Test
    fun motion_blur_is_set_on_picture_layers_only_and_never_animates() {
        val (m, a, _) = twoPictures()
        val n = m.addNull(0, 30)!!
        assertTrue(m.setShutter(a.id, 180f))
        assertEquals(180f, m.clip(a.id).props.shutter, 0f)
        assertFalse(m.setShutter(n.id, 180f))
        assertEquals(0f, m.clip(n.id).props.shutter, 0f)
        assertTrue(m.setShutter(a.id, 5000f))
        assertEquals(720f, m.clip(a.id).props.shutter, 0f)   // clamped like the engine does
        // the stopwatch and the diamond refuse it
        assertFalse(m.startAnimation(a.id, listOf(Channel.SHUTTER), 0))
        assertFalse(m.toggleKey(a.id, listOf(Channel.SHUTTER), 0))
        assertTrue(m.clip(a.id).keys.isEmpty())
    }

    @Test
    fun the_blur_property_is_not_animatable_and_has_no_keys_at_all() {
        assertFalse(ClipProperty.BLUR.animatable)
        assertTrue(ClipProperty.OPACITY.animatable)
        assertTrue(ClipProperty.POSITION_X.animatable)
        val (m, a, _) = twoPictures()
        assertFalse(ClipEditor.toggleStopwatch(m, a.id, ClipProperty.BLUR, 10))
        assertFalse(ClipEditor.toggleKey(m, a.id, ClipProperty.BLUR, 10))
        assertTrue(ClipEditor.setValue(m, a.id, ClipProperty.BLUR, 180f, 10))
        assertEquals(180f, m.clip(a.id).props.shutter, 0f)
    }

    // ------------------------------------------------------------------ properties per kind

    @Test
    fun each_kind_of_layer_gets_its_own_list_of_properties() {
        val (m, a, _) = twoPictures()
        val n = m.addNull(0, 30)!!
        val cam = m.addCamera(0, 30)!!
        val picture2d = ClipProperty.forLayer(m.clip(a.id).copy(threeD = false))
        assertTrue(ClipProperty.OPACITY in picture2d && ClipProperty.BLUR in picture2d)
        assertFalse(ClipProperty.DEPTH in picture2d || ClipProperty.ROTATION_X in picture2d)
        val picture3d = ClipProperty.forLayer(m.clip(a.id).copy(threeD = true))
        assertTrue(ClipProperty.DEPTH in picture3d && ClipProperty.ROTATION_X in picture3d && ClipProperty.ROTATION_Y in picture3d)
        val nullFlat = ClipProperty.forLayer(m.clip(n.id).copy(threeD = false))
        assertFalse(ClipProperty.OPACITY in nullFlat || ClipProperty.BLUR in nullFlat || ClipProperty.DEPTH in nullFlat)
        assertTrue(ClipProperty.SCALE in nullFlat && ClipProperty.TURNS in nullFlat)
        assertTrue(ClipProperty.DEPTH in ClipProperty.forLayer(m.clip(n.id).copy(threeD = true)))
        val camera = ClipProperty.forLayer(m.clip(cam.id))
        assertEquals(
            listOf(ClipProperty.POSITION_X, ClipProperty.POSITION_Y, ClipProperty.DOLLY, ClipProperty.ZOOM,
                ClipProperty.ROTATION_X, ClipProperty.ROTATION_Y, ClipProperty.DEGREES),
            camera
        )
    }

    @Test
    fun the_new_sliders_read_and_write_the_right_channels() {
        val p = ClipProps(posZ = 120f, rotX = 35f, rotY = -20f, zoom = 2f, shutter = 180f)
        assertEquals(120f, ClipProperty.DEPTH.read(p), 0f)
        assertEquals(120f, ClipProperty.DOLLY.read(p), 0f)
        assertEquals(35f, ClipProperty.ROTATION_X.read(p), 0f)
        assertEquals(-20f, ClipProperty.ROTATION_Y.read(p), 0f)
        assertEquals(200f, ClipProperty.ZOOM.read(p), 0f)
        assertEquals(180f, ClipProperty.BLUR.read(p), 0f)
        assertEquals(listOf(Channel.ZOOM to 1.5f), ClipProperty.ZOOM.targets(150f, p))
        assertEquals(listOf(Channel.POS_Z to -40f), ClipProperty.DOLLY.targets(-40f, p))
        assertEquals("200%", ClipProperty.ZOOM.format(p))
        assertEquals("35°", ClipProperty.ROTATION_X.format(p))
        assertEquals("180°", ClipProperty.BLUR.format(p))
        assertEquals("Off", ClipProperty.BLUR.format(ClipProps()))
    }

    @Test
    fun every_property_has_a_slider_range_that_contains_its_default() {
        val w = 1920
        val h = 1080
        for (prop in ClipProperty.values()) {
            assertTrue(prop.name, prop.min(w, h) < prop.max(w, h))
            val atDefault = prop.read(ClipProps())
            assertTrue("$prop default ${atDefault}", atDefault >= prop.min(w, h) && atDefault <= prop.max(w, h))
        }
    }

    @Test
    fun the_new_channels_animate_like_the_old_ones() {
        val (m, a, _) = twoPictures()
        m.setThreeD(a.id, true)
        assertTrue(m.startAnimation(a.id, listOf(Channel.POS_Z), 0))
        assertTrue(m.setChannelValue(a.id, Channel.POS_Z, 100, 500f, true))
        assertEquals(250f, m.clip(a.id).propsAt(50.0).posZ, 1e-3f)
    }

    // ------------------------------------------------------------------ the text for the engine

    @Test
    fun a_null_and_a_camera_have_no_media_in_the_engine_text() {
        val m = model()
        val n = m.addNull(0, 90)!!
        val cam = m.addCamera(0, 90)!!
        val lines = m.serialize().trimEnd().split("\n")
        assertEquals("VYRA-TL 3", lines[0])
        assertEquals("C id=${n.id} kind=null track=0 start=0 len=90 in=0 speed=1 opacity=1 x=0 y=0 sx=100 sy=100 rot=0 px=0.5 py=0.5 td=1", lines[1])  // the camera switched the Null to 3D
        assertEquals("C id=${cam.id} kind=cam track=1 start=0 len=90 in=0 speed=1 opacity=1 x=0 y=0 sx=100 sy=100 rot=0 px=0.5 py=0.5 td=1", lines[2])
        assertEquals(3, lines.size)
    }

    @Test
    fun the_engine_text_carries_parent_3d_eye_blur_and_depth() {
        val (m, a, _) = twoPictures()
        val n = m.addNull(0, 300)!!
        m.setParent(a.id, n.id)
        m.setThreeD(a.id, true)
        m.setVisible(a.id, false)
        m.setShutter(a.id, 180f)
        m.setChannelValue(a.id, Channel.POS_Z, 0, 250f, true)
        m.setChannelValue(a.id, Channel.ROT_X, 0, 30f, true)
        m.setChannelValue(a.id, Channel.ROT_Y, 0, -15.5f, true)
        val line = m.serialize().split("\n").first { it.startsWith("C id=${a.id} ") }
        assertTrue(line, line.endsWith(" px=0.5 py=0.5 z=250 rx=30 ry=-15.5 mb=180 td=1 vis=0 parent=${n.id}"))
    }

    @Test
    fun a_camera_lens_is_written_when_it_is_not_normal() {
        val m = model()
        val cam = m.addCamera(0, 90)!!
        m.setChannelValue(cam.id, Channel.ZOOM, 0, 2.5f, true)
        assertTrue(m.serialize().contains(" zoom=2.5"))
    }

    @Test
    fun a_custom_curve_is_written_after_its_key() {
        val (m, a, _) = twoPictures()
        m.startAnimation(a.id, listOf(Channel.POS_X), 0)
        m.setChannelValue(a.id, Channel.POS_X, 30, 100f, true)
        assertTrue(m.setBezier(a.id, listOf(Channel.POS_X), 0, Bez.of(0.25f, 0.1f, 0.25f, 1f)))
        val keys = m.serialize().split("\n").filter { it.startsWith("K ") }
        assertEquals("K clip=${a.id} ch=x f=0 v=0 i=bez bz=0.25,0.1,0.25,1", keys[0])
        assertEquals("K clip=${a.id} ch=x f=30 v=100 i=lin", keys[1])
    }

    // ------------------------------------------------------------------ custom ease curves

    @Test
    fun the_bezier_numbers_are_clamped_and_rounded_like_the_engine_reads_them() {
        val b = Bez.of(-0.5f, -9f, 1.7f, 9f)
        assertEquals(Bez(0f, -2f, 1f, 3f), b)
        assertEquals("0,-2,1,3", b.toText())
        assertEquals(Bez(0.1235f, 0.5f, 0.5f, 0.5f), Bez.of(0.123456f, 0.5f, 0.5f, 0.5f))
        // not-a-number falls back to the default shape
        val nan = Bez(Float.NaN, Float.NaN, Float.NaN, Float.NaN).normalized()
        assertEquals(Bez.DEFAULT, nan)
    }

    @Test
    fun the_bezier_matches_the_engine_to_the_last_digit() {
        // numbers produced by cubicBezierProgress in timeline.cpp for float control points (the engine stores floats); columns: curve, then x = 0, .03, .1, .25, .5, .62, .8, .97, 1
        val xs = doubleArrayOf(0.0, 0.03, 0.1, 0.25, 0.5, 0.62, 0.8, 0.97, 1.0)
        val table = arrayOf(
        doubleArrayOf(0.4200, 0.0000, 0.5800, 1.0000, 0.000000000000, 0.001723647461, 0.019722448502, 0.129161908283, 0.500000000000, 0.699543714305, 0.918340183808, 0.998276352783, 1.000000000000),
        doubleArrayOf(0.2500, 0.1000, 0.2500, 1.0000, 0.000000000000, 0.016529326738, 0.094796306203, 0.408510593654, 0.802403387978, 0.898269474917, 0.975625368893, 0.999511035528, 1.000000000000),
        doubleArrayOf(0.8000, 0.0000, 0.2000, 1.0000, 0.000000000000, 0.000486078987, 0.005924390876, 0.047643800518, 0.500000000000, 0.845444625266, 0.972261945057, 0.999513920995, 1.000000000000),
        doubleArrayOf(0.1700, 0.6700, 0.8300, 0.6700, 0.000000000000, 0.098237582478, 0.249037907678, 0.440574236725, 0.627500012517, 0.696436312243, 0.801373237976, 0.951545201777, 1.000000000000),
        doubleArrayOf(0.6800, -0.5500, 0.2700, 1.5500, 0.000000000000, -0.023072479558, -0.066271410394, -0.082935101466, 0.596596234977, 0.980435775783, 1.092190284057, 1.021559209233, 1.000000000000),
        doubleArrayOf(0.0000, 0.0000, 1.0000, 1.0000, 0.000000000000, 0.030000000026, 0.100000000155, 0.250000001431, 0.500000000000, 0.620000000000, 0.799999966979, 0.969999999974, 1.000000000000),
        doubleArrayOf(1.0000, 0.0000, 0.0000, 1.0000, 0.000000000000, 0.000310418463, 0.003761674958, 0.029724605505, 0.500000000000, 0.906084875900, 0.982574507830, 0.999689581537, 1.000000000000),
        doubleArrayOf(0.0500, 2.9000, 0.9500, -1.9000, 0.000000000000, 0.580845850890, 0.907984282779, 0.926800350790, 0.500000044703, 0.267354366142, 0.034729517599, 0.419154201241, 1.000000000000)
        )
        for (row in table) {
            val bez = Bez.of(row[0].toFloat(), row[1].toFloat(), row[2].toFloat(), row[3].toFloat())
            for (i in xs.indices) {
                val want = row[4 + i]
                assertEquals("curve ${bez.toText()} at ${xs[i]}", want, bez.progress(xs[i]), 1e-9)
            }
        }
    }

    @Test
    fun the_default_curve_is_the_css_ease_in_out() {
        assertEquals(0.5, Bez.DEFAULT.progress(0.5), 1e-9)
        assertTrue(Bez.DEFAULT.progress(0.1) < 0.1)
        assertTrue(Bez.DEFAULT.progress(0.9) > 0.9)
        assertEquals(0.0, Bez.DEFAULT.progress(-3.0), 0.0)
        assertEquals(1.0, Bez.DEFAULT.progress(7.0), 0.0)
    }

    @Test
    fun a_curve_with_overshoot_goes_past_the_end_value() {
        val m = model()
        val a = m.addClip(m.image().id, 0)!!
        m.startAnimation(a.id, listOf(Channel.POS_X), 0)
        m.setChannelValue(a.id, Channel.POS_X, 30, 100f, true)
        m.setBezier(a.id, listOf(Channel.POS_X), 0, Bez.of(0.68f, -0.55f, 0.27f, 1.55f))
        val values = (0..30).map { m.clip(a.id).propsAt(it.toDouble()).posX }
        assertTrue(values.max() > 100f)      // overshoots
        assertTrue(values.min() < 0f)        // and anticipates
        assertEquals(100f, values.last(), 0f)
        assertEquals(0f, values.first(), 0f)
    }

    @Test
    fun a_new_key_inherits_the_curve_of_the_key_before_it() {
        val m = model()
        val a = m.addClip(m.image().id, 0)!!
        m.startAnimation(a.id, listOf(Channel.POS_X), 0)
        m.setChannelValue(a.id, Channel.POS_X, 60, 100f, true)
        val curve = Bez.of(0.1f, 0.2f, 0.3f, 0.4f)
        m.setBezier(a.id, listOf(Channel.POS_X), 0, curve)
        m.setChannelValue(a.id, Channel.POS_X, 30, 40f, true)
        val keys = m.clip(a.id).keysOf(Channel.POS_X)
        assertEquals(3, keys.size)
        assertEquals(Interp.BEZIER, keys[1].interp)
        assertEquals(curve, keys[1].bez)
    }

    @Test
    fun a_curve_survives_a_split() {
        val m = model()
        val a = m.addClip(m.image().id, 0)!!
        m.startAnimation(a.id, listOf(Channel.POS_X), 0)
        m.setChannelValue(a.id, Channel.POS_X, 100, 100f, true)
        val curve = Bez.of(0.1f, 0.2f, 0.3f, 0.4f)
        m.setBezier(a.id, listOf(Channel.POS_X), 0, curve)
        val right = m.split(a.id, 40)!!
        val rightFirst = m.clip(right.id).keysOf(Channel.POS_X).first()
        assertEquals(Interp.BEZIER, rightFirst.interp)
        assertEquals(curve, rightFirst.bez)
        assertEquals(Interp.BEZIER, m.clip(a.id).keysOf(Channel.POS_X).first().interp)
    }

    @Test
    fun setting_a_curve_needs_a_key_and_is_one_undo_step() {
        val m = model()
        val a = m.addClip(m.image().id, 0)!!
        assertFalse(m.setBezier(a.id, listOf(Channel.POS_X), 10, Bez.DEFAULT))
        m.startAnimation(a.id, listOf(Channel.POS_X), 0)
        val steps = m.canUndo
        assertTrue(steps)
        assertTrue(m.setBezier(a.id, listOf(Channel.POS_X), 10, Bez.of(0.2f, 0f, 0.8f, 1f)))
        m.undo()
        assertEquals(Interp.LINEAR, m.clip(a.id).keysOf(Channel.POS_X).first().interp)
        // setting the very same curve twice changes nothing the second time
        m.redo()
        val revision = m.revision
        assertTrue(m.setBezier(a.id, listOf(Channel.POS_X), 10, Bez.of(0.2f, 0f, 0.8f, 1f)))
        assertEquals(revision, m.revision)
    }
}
