package com.vyra.motion.ui

import android.view.View
import com.vyra.motion.R
import com.vyra.motion.data.Clip
import com.vyra.motion.data.TileRules
import com.vyra.motion.data.TimelineModel

/**
 * The tiles of the selected layer. A tile that cannot do anything at the playhead is dimmed; tapping it
 * says why instead of doing nothing.
 */
class TilePanel(root: View, private val host: Host) {

    interface Host {
        fun onSplit()
        fun onTrimStart()
        fun onTrimEnd()
        fun onOpenTransform()
        fun onOpenOpacity()
        fun onOpenProperties()
        fun onTileNotApplicable()
    }

    private val split = root.findViewById<View>(R.id.tileSplit)
    private val trimStart = root.findViewById<View>(R.id.tileTrimStart)
    private val trimEnd = root.findViewById<View>(R.id.tileTrimEnd)
    private var canSplit = false
    private var canTrimStart = false
    private var canTrimEnd = false

    init {
        split.setOnClickListener { if (canSplit) host.onSplit() else host.onTileNotApplicable() }
        trimStart.setOnClickListener { if (canTrimStart) host.onTrimStart() else host.onTileNotApplicable() }
        trimEnd.setOnClickListener { if (canTrimEnd) host.onTrimEnd() else host.onTileNotApplicable() }
        root.findViewById<View>(R.id.tileTransform).setOnClickListener { host.onOpenTransform() }
        root.findViewById<View>(R.id.tileOpacity).setOnClickListener { host.onOpenOpacity() }
        root.findViewById<View>(R.id.tileProperties).setOnClickListener { host.onOpenProperties() }
    }

    fun bind(model: TimelineModel, clip: Clip?, frame: Long) {
        canSplit = clip != null && TileRules.canSplit(clip, frame)
        canTrimStart = clip != null && TileRules.canTrimStart(model, clip, frame)
        canTrimEnd = clip != null && TileRules.canTrimEnd(model, clip, frame)
        dim(split, canSplit)
        dim(trimStart, canTrimStart)
        dim(trimEnd, canTrimEnd)
    }

    private fun dim(view: View, applicable: Boolean) {
        view.alpha = if (applicable) 1f else 0.4f
    }
}
