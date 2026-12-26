package com.vyra.motion.ui

import android.view.View
import com.vyra.motion.R
import com.vyra.motion.data.Clip
import com.vyra.motion.data.TileRules
import com.vyra.motion.data.TileRules.Tile
import com.vyra.motion.data.TimelineModel

/**
 * The tiles of the selected layer. A tile that cannot do anything at the playhead is dimmed; tapping it
 * says why instead of doing nothing. A tile that does not exist for this kind of layer is hidden. Link, 3D layer
 * and Motion blur light up while they are on.
 */
class TilePanel(root: View, private val host: Host) {

    interface Host {
        fun onSplit()
        fun onTrimStart()
        fun onTrimEnd()
        fun onOpenTransform()
        fun onOpenOpacity()
        fun onOpenProperties()
        fun onLink()
        fun onToggleThreeD()
        fun onToggleBlur()
        fun onTileNotApplicable()
        fun onSplitBlockedByFollowers()
    }

    private val split = root.findViewById<View>(R.id.tileSplit)
    private val trimStart = root.findViewById<View>(R.id.tileTrimStart)
    private val trimEnd = root.findViewById<View>(R.id.tileTrimEnd)
    private val transform = root.findViewById<View>(R.id.tileTransform)
    private val opacity = root.findViewById<View>(R.id.tileOpacity)
    private val properties = root.findViewById<View>(R.id.tileProperties)
    private val link = root.findViewById<View>(R.id.tileLink)
    private val threeD = root.findViewById<View>(R.id.tile3d)
    private val blur = root.findViewById<View>(R.id.tileBlur)
    private val rows = listOf(
        root.findViewById<View>(R.id.tileRow1) to listOf(Tile.SPLIT, Tile.TRIM_START, Tile.TRIM_END),
        root.findViewById<View>(R.id.tileRow2) to listOf(Tile.TRANSFORM, Tile.OPACITY, Tile.PROPERTIES),
        root.findViewById<View>(R.id.tileRow3) to listOf(Tile.LINK, Tile.THREE_D, Tile.BLUR)
    )
    private val views = mapOf(
        Tile.SPLIT to split, Tile.TRIM_START to trimStart, Tile.TRIM_END to trimEnd,
        Tile.TRANSFORM to transform, Tile.OPACITY to opacity, Tile.PROPERTIES to properties,
        Tile.LINK to link, Tile.THREE_D to threeD, Tile.BLUR to blur
    )
    private var canSplit = false
    private var splitBlockedByFollowers = false
    private var canTrimStart = false
    private var canTrimEnd = false

    init {
        split.setOnClickListener {
            when {
                canSplit -> host.onSplit()
                splitBlockedByFollowers -> host.onSplitBlockedByFollowers()
                else -> host.onTileNotApplicable()
            }
        }
        trimStart.setOnClickListener { if (canTrimStart) host.onTrimStart() else host.onTileNotApplicable() }
        trimEnd.setOnClickListener { if (canTrimEnd) host.onTrimEnd() else host.onTileNotApplicable() }
        transform.setOnClickListener { host.onOpenTransform() }
        opacity.setOnClickListener { host.onOpenOpacity() }
        properties.setOnClickListener { host.onOpenProperties() }
        link.setOnClickListener { host.onLink() }
        threeD.setOnClickListener { host.onToggleThreeD() }
        blur.setOnClickListener { host.onToggleBlur() }
    }

    fun bind(model: TimelineModel, clip: Clip?, frame: Long) {
        val present = if (clip == null) Tile.values().toSet() else TileRules.tilesFor(clip.kind)
        for ((tile, view) in views) view.visibility = if (tile in present) View.VISIBLE else View.GONE
        for ((row, members) in rows) row.visibility = if (members.any { it in present }) View.VISIBLE else View.GONE

        val followers = clip != null && model.hasChildren(clip.id)
        canSplit = clip != null && TileRules.canSplit(model, clip, frame)
        splitBlockedByFollowers = clip != null && followers && TileRules.canSplit(clip, frame)
        canTrimStart = clip != null && TileRules.canTrimStart(model, clip, frame)
        canTrimEnd = clip != null && TileRules.canTrimEnd(model, clip, frame)
        dim(split, canSplit || splitBlockedByFollowers)
        dim(trimStart, canTrimStart)
        dim(trimEnd, canTrimEnd)

        link.isSelected = clip != null && clip.parentId != 0
        threeD.isSelected = clip != null && clip.threeD
        blur.isSelected = clip != null && clip.props.shutter > 0f
    }

    private fun dim(view: View, applicable: Boolean) {
        view.alpha = if (applicable) 1f else 0.4f
    }
}
