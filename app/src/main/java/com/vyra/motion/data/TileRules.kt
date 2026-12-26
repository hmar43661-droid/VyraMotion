package com.vyra.motion.data

/**
 * When the tiles of the layer panel can be used. A tile that cannot do anything right now is dimmed and
 * does not react, so it is never a button that silently fails. Frames are timeline frames (the playhead).
 */
object TileRules {

    /** The tiles of the layer panel. */
    enum class Tile { SPLIT, TRIM_START, TRIM_END, TRANSFORM, OPACITY, PROPERTIES, LINK, THREE_D, BLUR }

    /**
     * The tiles that exist for a kind of layer. A Null object shows nothing, so it has no opacity and no motion blur.
     * A camera is placed with its Properties (pan, dolly, zoom, tilt, turn, roll); it has no scale, opacity,
     * 3D switch (it is always 3D) or blur.
     */
    fun tilesFor(kind: LayerKind): Set<Tile> = when (kind) {
        LayerKind.MEDIA -> Tile.values().toSet()
        LayerKind.NULL -> Tile.values().toSet() - Tile.OPACITY - Tile.BLUR
        LayerKind.CAMERA -> setOf(Tile.SPLIT, Tile.TRIM_START, Tile.TRIM_END, Tile.PROPERTIES, Tile.LINK)
    }

    /** Whether a bottom panel makes sense for a kind of layer (the panel falls back to the tiles when it does not). */
    fun panelAllowed(kind: LayerKind, panel: Panel): Boolean = when (panel) {
        Panel.TRANSFORM -> Tile.TRANSFORM in tilesFor(kind)
        Panel.OPACITY -> Tile.OPACITY in tilesFor(kind)
        else -> true
    }

    /** Split needs the playhead strictly inside the layer's clip. */
    fun canSplit(clip: Clip, frame: Long): Boolean = frame > clip.startFrame && frame < clip.endFrame

    /**
     * Split also needs the layer to have no followers: they could not follow both halves. A Null object that is
     * followed by other layers must be unlinked first.
     */
    fun canSplit(model: TimelineModel, clip: Clip, frame: Long): Boolean = canSplit(clip, frame) && !model.hasChildren(clip.id)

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
