package com.vyra.motion.data

/**
 * When the tiles of the layer panel can be used. A tile that cannot do anything right now is dimmed and
 * does not react, so it is never a button that silently fails. Frames are timeline frames (the playhead).
 */
object TileRules {

    /** Split needs the playhead strictly inside the layer's clip. */
    fun canSplit(clip: Clip, frame: Long): Boolean = frame > clip.startFrame && frame < clip.endFrame

    /** Trim start moves the first frame to the playhead (earlier = extends it, while the track and the source allow). */
    fun canTrimStart(model: TimelineModel, clip: Clip, frame: Long): Boolean {
        val range = model.trimStartRange(clip.id) ?: return false
        return frame in range && frame != clip.startFrame
    }

    /** Trim end moves the end to the playhead (later = extends it, while the track and the source allow). */
    fun canTrimEnd(model: TimelineModel, clip: Clip, frame: Long): Boolean {
        val range = model.trimEndRange(clip.id) ?: return false
        return frame in range && frame != clip.endFrame
    }
}
