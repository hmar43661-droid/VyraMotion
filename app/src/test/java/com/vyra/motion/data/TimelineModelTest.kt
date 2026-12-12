package com.vyra.motion.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineModelTest {

    private fun model() = TimelineModel(30, 1)

    private fun TimelineModel.image(name: String = "pic") = addMedia(MediaKind.IMAGE, name, 1920, 1080, 0L)
    private fun TimelineModel.video(seconds: Int) = addMedia(MediaKind.VIDEO, "vid", 1920, 1080, seconds * 1_000_000L)

    // ------------------------------------------------------------------ adding

    @Test
    fun picture_clip_lasts_five_seconds_and_is_selected() {
        val m = model()
        val clip = m.addClip(m.image().id, 0)!!
        assertEquals(150L, clip.durationFrames)
        assertEquals(0, clip.track)
        assertEquals(clip.id, m.selectedId)
        assertEquals(150L, m.endFrame)
    }

    @Test
    fun video_clip_lasts_as_long_as_the_file() {
        val m = model()
        val clip = m.addClip(m.video(12).id, 30)!!
        assertEquals(360L, clip.durationFrames)
        assertEquals(30L, clip.startFrame)
    }

    @Test
    fun adding_over_an_existing_clip_makes_a_new_layer_on_top() {
        val m = model()
        val a = m.addClip(m.image().id, 0)!!
        val b = m.addClip(m.image().id, 60)!!
        val c = m.addClip(m.image().id, 100)!!
        assertEquals(0, a.track)
        assertEquals(1, b.track)
        assertEquals(2, c.track)
        assertEquals(3, m.usedTracks)
    }

    @Test
    fun adding_after_the_end_stays_on_the_bottom_track() {
        val m = model()
        m.addClip(m.image().id, 0)
        val b = m.addClip(m.image().id, 150)!!
        assertEquals(0, b.track)
    }

    @Test
    fun add_refuses_unknown_media_and_a_full_stack() {
        val m = model()
        assertNull(m.addClip(99, 0))
        val id = m.image().id
        repeat(TimelineModel.MAX_TRACKS) { assertNotNull(m.addClip(id, 0)) }
        assertNull(m.addClip(id, 0))
        assertEquals(TimelineModel.MAX_TRACKS, m.clips.size)
    }

    // ------------------------------------------------------------------ split / duplicate / delete

    @Test
    fun split_makes_two_clips_that_together_cover_the_original() {
        val m = model()
        val a = m.addClip(m.image().id, 10)!!                 // frames 10..160
        val right = m.split(a.id, 60)!!
        val left = m.clipById(a.id)!!
        assertEquals(10L, left.startFrame); assertEquals(50L, left.durationFrames)
        assertEquals(60L, right.startFrame); assertEquals(100L, right.durationFrames)
        assertEquals(left.endFrame, right.startFrame)
        assertEquals(a.id, m.selectedId)
        assertEquals(2, m.clips.size)
    }

    @Test
    fun split_of_a_video_moves_the_source_in_point_of_the_right_part() {
        val m = model()
        val a = m.addClip(m.video(10).id, 0)!!
        val right = m.split(a.id, 45)!!                        // 1.5 s
        assertEquals(1_500_000L, right.srcInUs)
        assertEquals(0L, m.clipById(a.id)!!.srcInUs)
    }

    @Test
    fun split_must_be_strictly_inside_the_clip() {
        val m = model()
        val a = m.addClip(m.image().id, 10)!!
        assertNull(m.split(a.id, 10))
        assertNull(m.split(a.id, 160))
        assertNull(m.split(a.id, 5))
        assertNull(m.split(a.id, 500))
        assertNull(m.split(12345, 50))
        assertEquals(1, m.clips.size)
        assertTrue(m.undo())                                    // failed splits left no undo step behind
        assertEquals(0, m.clips.size)
    }

    @Test
    fun duplicate_goes_right_after_and_skips_blocking_clips() {
        val m = model()
        val id = m.image().id
        val a = m.addClip(id, 0)!!                              // 0..150 track 0
        val blocker = m.addClip(id, 160)!!                      // 160..310 track 0
        val copy = m.duplicate(a.id)!!                          // wants 150..300 -> hits blocker -> 310
        assertEquals(0, copy.track)
        assertEquals(310L, copy.startFrame)
        assertEquals(copy.id, m.selectedId)
        assertEquals(blocker.endFrame, copy.startFrame)
    }

    @Test
    fun duplicate_keeps_the_look() {
        val m = model()
        val a = m.addClip(m.image().id, 0)!!
        m.updateProps(a.id, true) { it.copy(opacity = 0.4f, rotation = 30f) }
        val copy = m.duplicate(a.id)!!
        assertEquals(0.4f, copy.props.opacity, 1e-6f)
        assertEquals(30f, copy.props.rotation, 1e-6f)
    }

    @Test
    fun delete_removes_the_clip_and_clears_selection() {
        val m = model()
        val a = m.addClip(m.image().id, 0)!!
        assertTrue(m.delete(a.id))
        assertEquals(0, m.clips.size)
        assertNull(m.selectedId)
        assertFalse(m.delete(a.id))
        assertEquals(0L, m.endFrame)
    }

    // ------------------------------------------------------------------ move

    @Test
    fun move_changes_start_and_track_and_refuses_overlap() {
        val m = model()
        val id = m.image().id
        val a = m.addClip(id, 0)!!                              // 0..150
        val b = m.addClip(id, 200)!!                            // 200..350
        assertTrue(m.move(b.id, 300, 0))
        assertEquals(300L, m.clipById(b.id)!!.startFrame)
        assertFalse(m.move(b.id, 100, 0))                       // would overlap a
        assertEquals(300L, m.clipById(b.id)!!.startFrame)
        assertTrue(m.move(b.id, 100, 1))                        // other track is free
        assertEquals(1, m.clipById(b.id)!!.track)
        assertTrue(m.move(a.id, -50, 0))                        // clamped to 0
        assertEquals(0L, m.clipById(a.id)!!.startFrame)
    }

    // ------------------------------------------------------------------ trim

    @Test
    fun trim_end_shortens_and_extends_pictures_but_stops_at_the_neighbour() {
        val m = model()
        val id = m.image().id
        val a = m.addClip(id, 0)!!                              // 0..150
        m.addClip(id, 200)                                      // 200..350
        assertEquals(100L, m.trimEnd(a.id, 100))
        assertEquals(100L, m.clipById(a.id)!!.durationFrames)
        assertEquals(200L, m.trimEnd(a.id, 999))                // stops where the next clip starts
        assertEquals(1L, m.trimEnd(a.id, -20))                  // at least one frame
    }

    @Test
    fun trim_start_moves_the_start_and_keeps_the_end() {
        val m = model()
        val a = m.addClip(m.image().id, 30)!!                   // 30..180
        assertEquals(60L, m.trimStart(a.id, 60))
        val c = m.clipById(a.id)!!
        assertEquals(60L, c.startFrame); assertEquals(180L, c.endFrame)
        assertEquals(179L, m.trimStart(a.id, 5000))             // cannot pass the end
        assertEquals(179L, m.clipById(a.id)!!.startFrame)
    }

    @Test
    fun trim_start_stops_at_previous_clip() {
        val m = model()
        val id = m.image().id
        m.addClip(id, 0)                                        // 0..150
        val b = m.addClip(id, 200)!!
        assertEquals(150L, m.trimStart(b.id, 20))
    }

    @Test
    fun video_trim_is_limited_by_the_source_file() {
        val m = model()
        val a = m.addClip(m.video(10).id, 60)!!                 // 60..360 plays source 0..10 s
        assertEquals(360L, m.trimEnd(a.id, 9999))               // cannot grow: whole file already used
        assertEquals(360L, m.clipById(a.id)!!.endFrame)
        assertEquals(120L, m.trimStart(a.id, 120))              // cut 2 s off the front
        val c = m.clipById(a.id)!!
        assertEquals(2_000_000L, c.srcInUs)
        assertEquals(360L, c.endFrame)
        assertEquals(60L, m.trimStart(a.id, 0))                 // can only grow back to the file start (frame 60)
        assertEquals(0L, m.clipById(a.id)!!.srcInUs)
    }

    @Test
    fun trim_ranges_and_placement_checks_agree_with_the_edit_operations() {
        val m = model()
        val id = m.image().id
        val a = m.addClip(id, 0)!!                              // 0..150
        val b = m.addClip(id, 200)!!                            // 200..350
        assertEquals(150L..349L, m.trimStartRange(b.id))
        assertEquals(1L..200L, m.trimEndRange(a.id))
        assertEquals(0L..149L, m.trimStartRange(a.id))
        assertNull(m.trimStartRange(777))
        assertTrue(m.canPlace(b.id, 400, 0))
        assertFalse(m.canPlace(b.id, 100, 0))
        assertTrue(m.canPlace(b.id, 100, 1))
        assertFalse(m.canPlace(b.id, -1, 0))
        assertFalse(m.canPlace(b.id, 0, TimelineModel.MAX_TRACKS))
        assertTrue(m.canPlace(b.id, 250, 0))                    // overlapping only itself is fine
    }

    // ------------------------------------------------------------------ props

    @Test
    fun props_are_clamped_to_safe_ranges() {
        val m = model()
        val a = m.addClip(m.image().id, 0)!!
        m.updateProps(a.id, true) { it.copy(opacity = 5f, scaleX = -4f, scaleY = 99999f, posX = 1e9f, rotation = -1e6f) }
        val p = m.clipById(a.id)!!.props
        assertEquals(1f, p.opacity, 0f)
        assertEquals(0f, p.scaleX, 0f)
        assertEquals(1000f, p.scaleY, 0f)
        assertEquals(20000f, p.posX, 0f)
        assertEquals(-3600f, p.rotation, 0f)
    }

    // ------------------------------------------------------------------ undo / redo

    @Test
    fun undo_and_redo_walk_through_edits() {
        val m = model()
        assertFalse(m.canUndo)
        val a = m.addClip(m.image().id, 0)!!
        m.split(a.id, 50)
        m.delete(a.id)
        assertEquals(1, m.clips.size)
        assertTrue(m.undo()); assertEquals(2, m.clips.size)
        assertTrue(m.undo()); assertEquals(1, m.clips.size); assertEquals(150L, m.clips[0].durationFrames)
        assertTrue(m.undo()); assertEquals(0, m.clips.size)
        assertFalse(m.undo())
        assertTrue(m.redo()); assertEquals(1, m.clips.size)
        assertTrue(m.redo()); assertTrue(m.redo()); assertEquals(1, m.clips.size)
        assertFalse(m.redo())
    }

    @Test
    fun a_new_edit_clears_the_redo_history() {
        val m = model()
        val a = m.addClip(m.image().id, 0)!!
        m.undo()
        assertTrue(m.canRedo)
        m.addClip(m.image().id, 0)
        assertFalse(m.canRedo)
        assertNotNull(a)
    }

    @Test
    fun one_slider_drag_is_one_undo_step() {
        val m = model()
        val a = m.addClip(m.image().id, 0)!!
        m.beginGesture()
        for (v in 1..20) m.updateProps(a.id, false) { it.copy(rotation = v * 2f) }
        assertEquals(40f, m.clipById(a.id)!!.props.rotation, 0f)
        assertTrue(m.undo())                                    // undoes the whole drag
        assertEquals(0f, m.clipById(a.id)!!.props.rotation, 0f)
        assertEquals(1, m.clips.size)                           // the clip itself is still there
    }

    @Test
    fun undo_drops_a_selection_that_no_longer_exists() {
        val m = model()
        val a = m.addClip(m.image().id, 0)!!
        assertEquals(a.id, m.selectedId)
        m.undo()
        assertNull(m.selectedId)
    }

    @Test
    fun undo_history_is_limited() {
        val m = model()
        val id = m.image().id
        val a = m.addClip(id, 0)!!
        repeat(TimelineModel.MAX_UNDO + 40) { n -> m.updateProps(a.id, true) { it.copy(rotation = (n % 300).toFloat() + 1f) } }
        var steps = 0
        while (m.undo()) steps++
        assertEquals(TimelineModel.MAX_UNDO, steps)
    }

    // ------------------------------------------------------------------ serialisation

    @Test
    fun number_format_is_plain_with_a_dot() {
        assertEquals("0", TimelineModel.num(0f))
        assertEquals("0", TimelineModel.num(-0.00001f))
        assertEquals("1", TimelineModel.num(1f))
        assertEquals("0.5", TimelineModel.num(0.5f))
        assertEquals("-12.3457", TimelineModel.num(-12.34567f))
        assertEquals("100", TimelineModel.num(100f))
        assertEquals("0.0001", TimelineModel.num(0.0001f))
    }

    @Test
    fun serialize_matches_the_native_text_format() {
        val m = model()
        val img = m.image()
        val a = m.addClip(img.id, 30)!!
        m.updateProps(a.id, true) { it.copy(opacity = 0.5f, posX = 100f, posY = -50f, scaleX = 80f, scaleY = 80f, rotation = 15f) }
        val lines = m.serialize().trimEnd().split("\n")
        assertEquals("VYRA-TL 2", lines[0])
        assertEquals("M id=1 type=image w=1920 h=1080 dur=0", lines[1])
        assertEquals("C id=1 media=1 track=0 start=30 len=150 in=0 speed=1 opacity=0.5 x=100 y=-50 sx=80 sy=80 rot=15 px=0.5 py=0.5", lines[2])
        assertEquals(3, lines.size)
    }

    @Test
    fun an_empty_project_serialises_to_just_the_header() {
        assertEquals("VYRA-TL 2\n", model().serialize())
    }

    @Test
    fun revision_changes_with_every_edit() {
        val m = model()
        val r0 = m.revision
        val a = m.addClip(m.image().id, 0)!!
        val r1 = m.revision
        m.select(null)
        val r2 = m.revision
        m.delete(a.id)
        assertTrue(r1 > r0 && r2 > r1 && m.revision > r2)
    }
}
