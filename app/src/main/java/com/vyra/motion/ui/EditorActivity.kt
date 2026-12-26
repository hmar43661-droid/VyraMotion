package com.vyra.motion.ui

import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.vyra.motion.R
import com.vyra.motion.data.AppPrefs
import com.vyra.motion.data.BezPresets
import com.vyra.motion.data.BezierPad
import com.vyra.motion.data.BackResult
import com.vyra.motion.data.Channel
import com.vyra.motion.data.ClipEditor
import com.vyra.motion.data.ClipProperty
import com.vyra.motion.data.CurveEditor
import com.vyra.motion.data.LayerKind
import com.vyra.motion.data.LayerTools
import com.vyra.motion.data.EditorNav
import com.vyra.motion.data.MediaKind
import com.vyra.motion.data.Panel
import com.vyra.motion.data.PadMath
import com.vyra.motion.data.ProjectSpec
import com.vyra.motion.data.TileRules
import com.vyra.motion.data.TimelineModel
import com.vyra.motion.data.ToolEditor
import com.vyra.motion.data.TransformTool
import com.vyra.motion.engine.DeviceInfo
import com.vyra.motion.engine.NativeEngine
import com.vyra.motion.engine.NativeInfo
import com.vyra.motion.ui.views.BezierView
import com.vyra.motion.ui.views.ChipRow
import com.vyra.motion.ui.views.TimelineView
import com.vyra.motion.util.ImageLoader
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * The editor. The picture is drawn by the native C++ engine straight into [previewSurface].
 *
 * This class owns the editing model ([TimelineModel]): every user action changes the model, and
 * [commit] then sends the whole model to the engine and refreshes the controls. The model is only
 * touched from the main thread; pictures are decoded on a background thread and handed over here.
 */
class EditorActivity : AppCompatActivity(), ClipPanel.Host, TransformPanel.Host, TilePanel.Host {

    private var engine: NativeEngine? = null
    private var markedNullId = 0   // the Null object the preview currently marks (0 = none)
    private var keypadClipId = 0   // the layer the open keypad belongs to; another selection closes it
    private var spec: ProjectSpec? = null
    private var model: TimelineModel? = null
    private lateinit var prefs: AppPrefs

    private lateinit var previewSurface: SurfaceView
    private lateinit var timecodeText: TextView
    private lateinit var frameCounterText: TextView
    private lateinit var statsOverlay: TextView
    private lateinit var engineError: TextView
    private lateinit var sceneNote: TextView
    private lateinit var importStatus: TextView
    private lateinit var playIcon: ImageView
    private lateinit var btnLoop: ImageView
    private lateinit var timeline: TimelineView
    private lateinit var clipPanel: ClipPanel
    private lateinit var tilePanel: TilePanel
    private lateinit var transformPanel: TransformPanel
    private lateinit var keypad: KeypadPanel
    private lateinit var btnUndo: View
    private lateinit var btnRedo: View
    private lateinit var projectTitle: TextView
    private lateinit var projectMeta: TextView
    private lateinit var resolutionPill: TextView
    private lateinit var layerName: TextView
    private lateinit var btnLayerEye: ImageView
    private lateinit var btnLayerDuplicate: View
    private lateinit var btnLayerDelete: View
    private lateinit var emptyHint: TextView
    private lateinit var emptyAdd: View
    private val nav = EditorNav()
    private val panelViews = HashMap<Panel, View>()

    private var showStats = true
    private var errorShown = false
    private var lastFrame = -1L
    private var lastDuration = -1L
    private var lastPlaying: Boolean? = null
    private var lastStats = ""

    // ---- importing
    private val decoder: ExecutorService = Executors.newSingleThreadExecutor()
    private val thumbnails = HashMap<Int, Bitmap>()
    private var importCursor = 0L
    private var pendingImports = 0
    private var failedImports = 0
    private var gpuRefused = 0
    private var layersFull = 0
    private var appliedDuration = -1L

    private val pickImages = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        onPicked(uris)
    }

    /** Runs once per screen refresh while the editor is visible and mirrors the engine state into the UI. */
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            refreshState()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)
        prefs = AppPrefs(this)

        previewSurface = findViewById(R.id.previewSurface)
        timecodeText = findViewById(R.id.timecode)
        frameCounterText = findViewById(R.id.frameCounter)
        statsOverlay = findViewById(R.id.statsOverlay)
        engineError = findViewById(R.id.engineError)
        sceneNote = findViewById(R.id.sceneNote)
        importStatus = findViewById(R.id.importStatus)
        playIcon = findViewById(R.id.btnPlayIcon)
        btnLoop = findViewById(R.id.btnLoop)
        timeline = findViewById(R.id.timeline)
        btnUndo = findViewById(R.id.btnUndo)
        btnRedo = findViewById(R.id.btnRedo)
        projectTitle = findViewById(R.id.projectTitle)
        projectMeta = findViewById(R.id.projectMeta)
        resolutionPill = findViewById(R.id.resolutionPill)
        layerName = findViewById(R.id.layerName)
        btnLayerEye = findViewById(R.id.btnLayerEye)
        btnLayerDuplicate = findViewById(R.id.btnLayerDuplicate)
        btnLayerDelete = findViewById(R.id.btnLayerDelete)
        emptyHint = findViewById(R.id.emptyHint)
        emptyAdd = findViewById(R.id.emptyAdd)
        findViewById<View>(R.id.btnClose).setOnClickListener { finish() }

        val projectSpec = ProjectSpec.fromIntent(intent)
        if (projectSpec == null) {
            finish()
            return
        }
        spec = projectSpec

        projectTitle.text = projectSpec.name
        projectMeta.text = getString(R.string.editor_meta, projectSpec.width, projectSpec.height, projectSpec.fps)
        resolutionPill.text = resolutionTag(projectSpec)

        if (!NativeInfo.isLoaded) {
            showEngineError(getString(R.string.editor_error_native, NativeInfo.loadError ?: ""))
            return
        }
        val nativeEngine = try {
            NativeEngine()
        } catch (e: Throwable) {
            showEngineError(getString(R.string.editor_error_native, e.message ?: e.javaClass.simpleName))
            return
        }
        engine = nativeEngine

        val timelineModel = TimelineModel(projectSpec.fps, 1)
        model = timelineModel
        timeline.model = timelineModel
        timeline.thumbnails = thumbnails

        nativeEngine.setComposition(
            projectSpec.width, projectSpec.height, projectSpec.fps, 1, projectSpec.durationFrames
        )
        appliedDuration = projectSpec.durationFrames
        var looping = prefs.loopPlayback
        nativeEngine.setLooping(looping)
        btnLoop.isSelected = looping
        val blurQuality = prefs.blurQuality
        nativeEngine.setBlurQuality(blurQuality.playingSamples, blurQuality.stillSamples)

        previewSurface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                engine?.setSurface(holder.surface)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                engine?.redraw()
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                engine?.clearSurface()
            }
        })

        findViewById<View>(R.id.btnPlay).setOnClickListener {
            if (nativeEngine.readState().playing) nativeEngine.pause() else nativeEngine.play()
        }
        findViewById<View>(R.id.btnStepBack).setOnClickListener { nativeEngine.step(-1L) }
        findViewById<View>(R.id.btnStepForward).setOnClickListener { nativeEngine.step(1L) }
        btnLoop.setOnClickListener {
            looping = !looping
            nativeEngine.setLooping(looping)
            btnLoop.isSelected = looping
            prefs.loopPlayback = looping
        }

        timeline.onScrubStart = { nativeEngine.pause() }
        timeline.onScrub = { frame -> nativeEngine.seek(frame) }
        timeline.onSelect = { clipId ->
            timelineModel.select(clipId)
            refreshControls()
        }
        timeline.onMoveClip = { clipId, start, track ->
            if (!timelineModel.move(clipId, start, track)) toast(R.string.editor_move_blocked)
            commit()
        }
        timeline.onTrimStart = { clipId, frame ->
            timelineModel.trimStart(clipId, frame)
            commit()
        }
        timeline.onTrimEnd = { clipId, frame ->
            timelineModel.trimEnd(clipId, frame)
            commit()
        }

        clipPanel = ClipPanel(
            root = findViewById(R.id.clipPanel),
            chips = findViewById<ChipRow>(R.id.propChips),
            seek = findViewById<SeekBar>(R.id.propSeek),
            valueText = findViewById(R.id.propValue),
            resetButton = findViewById(R.id.propReset),
            stopwatch = findViewById(R.id.keyStopwatch),
            keyPrev = findViewById(R.id.keyPrev),
            keyToggle = findViewById(R.id.keyToggle),
            keyNext = findViewById(R.id.keyNext),
            keyCurve = findViewById(R.id.keyCurve),
            keyEase = findViewById(R.id.keyEase),
            projectWidth = projectSpec.width,
            projectHeight = projectSpec.height,
            host = this
        )

        keypad = KeypadPanel(findViewById(R.id.panelKeypad))
        tilePanel = TilePanel(findViewById(R.id.panelTiles), this)
        transformPanel = TransformPanel(findViewById(R.id.panelTransform), keypad, this)
        panelViews[Panel.EMPTY] = findViewById(R.id.panelEmpty)
        panelViews[Panel.TILES] = findViewById(R.id.panelTiles)
        panelViews[Panel.TRANSFORM] = findViewById(R.id.panelTransform)
        panelViews[Panel.OPACITY] = findViewById(R.id.panelTransform)
        panelViews[Panel.PROPERTIES] = findViewById(R.id.panelProperties)
        findViewById<View>(R.id.propsBack).setOnClickListener { goBack() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!goBack()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        setupTools(timelineModel)
        commit()
    }

    /** Back button or a panel's back arrow: keypad, then sub-panel, then deselect. False = nothing to close. */
    private fun goBack(): Boolean {
        if (keypad.isOpen) {
            keypad.close()
            return true
        }
        return when (nav.back()) {
            BackResult.CLOSED_PANEL -> {
                refreshControls()
                true
            }
            BackResult.DESELECT -> {
                model?.select(null)
                refreshControls()
                true
            }
            BackResult.NOTHING -> false
        }
    }

    private fun setupTools(tl: TimelineModel) {
        val add = View.OnClickListener { showAddMenu() }
        findViewById<View>(R.id.btnAdd).setOnClickListener(add)
        emptyAdd.setOnClickListener(add)
        btnLayerEye.setOnClickListener {
            val clip = tl.selectedClip()
            if (clip != null) {
                val show = !clip.visible
                tl.setVisible(clip.id, show)
                toast(if (show) R.string.layer_shown else R.string.layer_hidden)
            }
            commit()
        }
        btnLayerDuplicate.setOnClickListener {
            val clip = tl.selectedClip()
            if (clip != null) tl.duplicate(clip.id)
            commit()
        }
        btnLayerDelete.setOnClickListener {
            val clip = tl.selectedClip()
            val hadFollowers = clip != null && tl.hasChildren(clip.id)
            if (clip != null) tl.delete(clip.id)
            if (hadFollowers) toast(R.string.layer_followers_unlinked)
            commit()
        }
        btnUndo.setOnClickListener {
            keypad.close()
            tl.undo()
            commit()
        }
        btnRedo.setOnClickListener {
            keypad.close()
            tl.redo()
            commit()
        }
    }

    // ------------------------------------------------------------------------------ model -> engine + UI

    /** Sends the model to the engine, adjusts the project length and refreshes every control. */
    private fun commit() {
        val tl = model ?: return
        val projectSpec = spec ?: return
        val nativeEngine = engine ?: return

        val error = nativeEngine.setTimeline(tl.serialize())
        if (error != null) toastText(getString(R.string.editor_timeline_error, error))

        // The project is at least as long as the user chose, and grows if clips extend past it.
        val duration = max(projectSpec.durationFrames, tl.endFrame)
        if (duration != appliedDuration) {
            appliedDuration = duration
            nativeEngine.setComposition(projectSpec.width, projectSpec.height, projectSpec.fps, 1, duration)
        }
        refreshControls()
    }

    /** Shows the panel that fits the selection, fills the top bar and redraws the timeline. */
    private fun refreshControls() {
        val tl = model ?: return
        val clip = tl.selectedClip()
        val hadPanel = nav.panel
        nav.onSelection(clip != null)
        // a screen that means nothing for this kind of layer (Move & Transform for a camera) gives way to the tiles
        if (clip != null && !TileRules.panelAllowed(clip.kind, nav.panel)) nav.open(Panel.TILES)
        val selectedId = clip?.id ?: 0
        if (nav.panel != hadPanel || selectedId != keypadClipId) keypad.close()
        keypadClipId = selectedId

        setToolEnabled(btnUndo, tl.canUndo)
        setToolEnabled(btnRedo, tl.canRedo)

        // top bar: the layer name and its two actions replace the project name while a layer is selected
        val selected = clip != null
        layerName.text = clip?.let { LayerTools.nameOf(tl, it) } ?: ""
        // a Null draws nothing: while one is selected the preview marks where it is
        val guideId = if (clip != null && clip.kind == LayerKind.NULL) clip.id else 0
        if (guideId != markedNullId) {
            markedNullId = guideId
            engine?.setGuideClip(guideId)
        }
        layerName.visibility = if (selected) View.VISIBLE else View.GONE
        projectTitle.visibility = if (selected) View.GONE else View.VISIBLE
        projectMeta.visibility = if (selected) View.GONE else View.VISIBLE
        resolutionPill.visibility = if (selected) View.GONE else View.VISIBLE
        btnLayerEye.visibility = if (selected) View.VISIBLE else View.GONE
        btnLayerEye.setImageResource(if (clip == null || clip.visible) R.drawable.ic_eye else R.drawable.ic_eye_off)
        btnLayerDuplicate.visibility = if (selected) View.VISIBLE else View.GONE
        btnLayerDelete.visibility = if (selected) View.VISIBLE else View.GONE

        // bottom panel: exactly one is visible
        val shown = panelViews[nav.panel]
        for (view in panelViews.values.toSet()) view.visibility = if (view === shown) View.VISIBLE else View.GONE
        emptyHint.setText(if (tl.clips.isEmpty()) R.string.empty_hint_none else R.string.empty_hint_clips)
        emptyAdd.visibility = if (tl.clips.isEmpty()) View.VISIBLE else View.GONE
        bindVisiblePanel(playhead())

        sceneNote.visibility = if (tl.clips.isEmpty()) View.VISIBLE else View.GONE
        timeline.invalidate()
    }

    /** Refreshes the numbers of the panel that is on screen (the others are hidden and are filled when they open). */
    private fun bindVisiblePanel(frame: Long) {
        val tl = model ?: return
        val clip = tl.selectedClip() ?: return
        when (nav.panel) {
            Panel.TILES -> tilePanel.bind(tl, clip, frame)
            Panel.TRANSFORM, Panel.OPACITY -> transformPanel.bind(nav.activeTool(), clip, frame)
            Panel.PROPERTIES -> clipPanel.bind(clip, frame)
            Panel.EMPTY -> Unit
        }
    }

    private fun setToolEnabled(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else 0.35f
    }

    // ------------------------------------------------------------------------------ ClipPanel.Host

    /** The playhead as a timeline frame (what the engine is showing right now). */
    override fun playhead(): Long = engine?.readState()?.frame ?: max(lastFrame, 0L)

    override fun onGestureStart(clipId: Int, property: ClipProperty) {
        val tl = model ?: return
        // an animated value is written at the playhead, so the playhead must stand still while dragging
        val clip = tl.clipById(clipId)
        if (clip != null && ClipEditor.isAnimated(clip, property)) engine?.pause()
        tl.beginGesture()
    }

    override fun onValue(clipId: Int, property: ClipProperty, value: Float) {
        val tl = model ?: return
        val frame = playhead()
        if (!ClipEditor.setValue(tl, clipId, property, value, frame)) return
        engine?.setTimeline(tl.serialize())
        bindVisiblePanel(frame)
        timeline.invalidate()
    }

    override fun onReset(clipId: Int, property: ClipProperty) {
        val tl = model ?: return
        ClipEditor.reset(tl, clipId, property)
        commit()
    }

    override fun onStopwatch(clipId: Int, property: ClipProperty) {
        val tl = model ?: return
        engine?.pause()
        if (!ClipEditor.toggleStopwatch(tl, clipId, property, playhead())) toast(R.string.key_outside_clip)
        commit()
    }

    override fun onKey(clipId: Int, property: ClipProperty) {
        val tl = model ?: return
        engine?.pause()
        if (!ClipEditor.toggleKey(tl, clipId, property, playhead())) toast(R.string.key_outside_clip)
        commit()
    }

    override fun onJump(clipId: Int, property: ClipProperty, forward: Boolean) {
        val tl = model ?: return
        val target = ClipEditor.jumpTarget(tl, clipId, property, playhead(), forward) ?: return
        engine?.pause()
        engine?.seek(target)
        // the panel follows the playhead by itself on the next screen refresh (see refreshState)
    }

    override fun onEase(clipId: Int, property: ClipProperty) {
        val tl = model ?: return
        ClipEditor.cycleInterp(tl, clipId, property, playhead())
        commit()
    }

    override fun onCurve(clipId: Int, property: ClipProperty) {
        val tl = model ?: return
        val clip = tl.clipById(clipId) ?: return
        val frame = playhead()
        val target = if (property.animatable) CurveEditor.targetAt(clip, property, frame) else null
        if (target == null) {
            toast(R.string.bezier_no_key)
            return
        }
        engine?.pause()

        val content = layoutInflater.inflate(R.layout.dialog_curve, null)
        val pad = content.findViewById<BezierView>(R.id.curveView)
        val readout = content.findViewById<TextView>(R.id.curveReadout)
        val presets = content.findViewById<ChipRow>(R.id.curvePresets)
        val curves = listOf(
            BezPresets.LINEAR, BezPresets.EASE, BezPresets.SLOW_START,
            BezPresets.SLOW_END, BezPresets.SNAP, BezPresets.OVERSHOOT
        )
        val names = listOf(
            R.string.bezier_preset_linear, R.string.bezier_preset_ease, R.string.bezier_preset_in,
            R.string.bezier_preset_out, R.string.bezier_preset_snap, R.string.bezier_preset_back
        )
        val initial = target.bez
        var current = initial
        pad.bez = current
        readout.text = BezierPad.readout(current)
        presets.chipHeightDp = 36
        presets.scrollable = true
        presets.setOptions(names.map { getString(it) }, curves.indexOf(current))
        presets.onSelected = { index ->
            current = curves[index]
            pad.bez = current
            readout.text = BezierPad.readout(current)
        }
        pad.onChanged = { changed ->
            current = changed
            readout.text = BezierPad.readout(changed)
            presets.clearSelection()
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.bezier_title)
            .setView(content)
            .setPositiveButton(R.string.dialog_apply) { _, _ ->
                // Apply without a change leaves the key as it is (an "Ease" key stays "Ease")
                if (current != initial && CurveEditor.apply(tl, clipId, property, frame, current)) toast(R.string.bezier_applied)
                commit()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    // ------------------------------------------------------------------------------ TransformPanel.Host

    override fun unitsPerPixel(): Float {
        val projectSpec = spec ?: return 1f
        return PadMath.unitsPerPixel(projectSpec.width, projectSpec.height, previewSurface.width, previewSurface.height)
    }

    override fun scaleLinked(): Boolean = prefs.scaleLinked

    override fun setScaleLinked(linked: Boolean) {
        prefs.scaleLinked = linked
    }

    override fun onBack() {
        goBack()
    }

    override fun onToolChosen(tool: TransformTool) {
        keypad.close()
        nav.selectTool(tool)
        refreshControls()
    }

    override fun onHold(clipId: Int, tool: TransformTool) {
        val clip = model?.clipById(clipId) ?: return
        if (ToolEditor.isAnimated(clip, tool)) engine?.pause()
    }

    override fun onGestureStart(clipId: Int, tool: TransformTool) {
        model?.beginGesture()
    }

    override fun onApply(clipId: Int, targets: List<Pair<Channel, Float>>) {
        val tl = model ?: return
        val frame = playhead()
        if (!ToolEditor.apply(tl, clipId, targets, frame)) return
        engine?.setTimeline(tl.serialize())
        bindVisiblePanel(frame)
        timeline.invalidate()
    }

    override fun onReset(clipId: Int, tool: TransformTool) {
        val tl = model ?: return
        ToolEditor.reset(tl, clipId, tool)
        commit()
    }

    override fun onStopwatch(clipId: Int, tool: TransformTool) {
        val tl = model ?: return
        engine?.pause()
        if (!ToolEditor.toggleStopwatch(tl, clipId, tool, playhead())) toast(R.string.key_outside_clip)
        commit()
    }

    override fun onKey(clipId: Int, tool: TransformTool) {
        val tl = model ?: return
        engine?.pause()
        if (!ToolEditor.toggleKey(tl, clipId, tool, playhead())) toast(R.string.key_outside_clip)
        commit()
    }

    override fun onJump(clipId: Int, tool: TransformTool, forward: Boolean) {
        val tl = model ?: return
        val target = ToolEditor.jumpTarget(tl, clipId, tool, playhead(), forward) ?: return
        engine?.pause()
        engine?.seek(target)
    }

    override fun onEase(clipId: Int, tool: TransformTool) {
        val tl = model ?: return
        ToolEditor.cycleInterp(tl, clipId, tool, playhead())
        commit()
    }

    override fun onOutsideClip() = toast(R.string.key_outside_clip)

    // ------------------------------------------------------------------------------ TilePanel.Host

    override fun onSplit() {
        val tl = model ?: return
        val clip = tl.selectedClip() ?: return
        if (tl.split(clip.id, playhead()) == null) toast(R.string.editor_split_hint)
        commit()
    }

    override fun onTrimStart() {
        val tl = model ?: return
        val clip = tl.selectedClip() ?: return
        tl.trimStart(clip.id, playhead())
        commit()
    }

    override fun onTrimEnd() {
        val tl = model ?: return
        val clip = tl.selectedClip() ?: return
        tl.trimEnd(clip.id, playhead())
        commit()
    }

    override fun onOpenTransform() = openPanel(Panel.TRANSFORM)

    override fun onOpenOpacity() = openPanel(Panel.OPACITY)

    override fun onOpenProperties() = openPanel(Panel.PROPERTIES)

    override fun onSplitBlockedByFollowers() = toast(R.string.layer_split_children)

    /** The Link tile: a list of the layers this one may follow (and "nothing" to stop following). */
    override fun onLink() {
        val tl = model ?: return
        val clip = tl.selectedClip() ?: return
        val choices = LayerTools.linkChoices(tl, clip.id, getString(R.string.link_none))
        if (choices.isEmpty()) {
            toast(R.string.link_none_available)
            return
        }
        val labels = choices.map { (if (it.current) "✓  " else "") + it.label }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.link_title)
            .setItems(labels) { _, which ->
                val choice = choices[which]
                if (tl.setParent(clip.id, choice.parentId)) {
                    if (choice.parentId == 0) toast(R.string.link_cleared)
                    else toastText(getString(R.string.link_done, choice.label))
                }
                commit()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    override fun onToggleThreeD() {
        val tl = model ?: return
        val clip = tl.selectedClip() ?: return
        val on = !clip.threeD
        if (tl.setThreeD(clip.id, on)) toast(if (on) R.string.three_d_on else R.string.three_d_off)
        commit()
    }

    override fun onToggleBlur() {
        val tl = model ?: return
        val clip = tl.selectedClip() ?: return
        val on = clip.props.shutter <= 0f
        if (tl.setShutter(clip.id, if (on) LayerTools.DEFAULT_SHUTTER else 0f)) toast(if (on) R.string.blur_on else R.string.blur_off)
        commit()
    }

    // ------------------------------------------------------------------------------ the + menu

    /** The + button: a photo, a Null object or a camera. */
    private fun showAddMenu() {
        val labels = arrayOf(
            getString(R.string.add_menu_photo), getString(R.string.add_menu_null), getString(R.string.add_menu_camera)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.add_menu_title)
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> try {
                        pickImages.launch("image/*")
                    } catch (e: android.content.ActivityNotFoundException) {
                        toast(R.string.import_no_picker)
                    }
                    1 -> addUtilityLayer(LayerKind.NULL)
                    else -> addUtilityLayer(LayerKind.CAMERA)
                }
            }
            .show()
    }

    /** A Null object or a camera over the whole project, selected, so its tiles are right there. */
    private fun addUtilityLayer(kind: LayerKind) {
        val tl = model ?: return
        val projectSpec = spec ?: return
        val length = LayerTools.utilityLength(projectSpec.durationFrames, tl)
        val clip = if (kind == LayerKind.CAMERA) tl.addCamera(0L, length) else tl.addNull(0L, length)
        if (clip == null) {
            toastText(getString(R.string.editor_layers_full, TimelineModel.MAX_TRACKS))
            return
        }
        toast(if (kind == LayerKind.CAMERA) R.string.layer_added_camera else R.string.layer_added_null)
        commit()
    }

    override fun onTileNotApplicable() = toast(R.string.editor_trim_hint)

    private fun openPanel(panel: Panel) {
        if (nav.open(panel)) refreshControls()
    }

    // ------------------------------------------------------------------------------ importing pictures

    private fun onPicked(uris: List<Uri>?) {
        if (uris.isNullOrEmpty()) return
        val nativeEngine = engine ?: return
        val app = applicationContext
        if (pendingImports == 0) {   // a second pick while the first is still importing continues the same batch
            importCursor = nativeEngine.readState().frame
            failedImports = 0
            gpuRefused = 0
            layersFull = 0
        }
        pendingImports += uris.size
        updateImportStatus()
        val files = ArrayList(uris)
        decoder.execute {
            for (uri in files) {
                val decoded = ImageLoader.decode(app, uri)
                runOnUiThread { onDecoded(decoded) }
            }
        }
    }

    /** Main thread: one picture is ready. Upload it, put it on the timeline right after the previous one. */
    private fun onDecoded(decoded: ImageLoader.Decoded?) {
        if (pendingImports > 0) pendingImports--
        val tl = model
        val nativeEngine = engine
        if (decoded == null) {
            failedImports++
        } else if (tl == null || nativeEngine == null || isDestroyed) {
            decoded.bitmap.recycle()
        } else {
            val bitmap = decoded.bitmap
            val item = tl.addMedia(MediaKind.IMAGE, decoded.name, bitmap.width, bitmap.height, 0L)
            if (nativeEngine.setImage(item.id, bitmap)) {
                thumbnails[item.id] = ImageLoader.thumbnail(bitmap, THUMBNAIL_HEIGHT)
                val clip = tl.addClip(item.id, importCursor)
                if (clip == null) {
                    layersFull++
                } else {
                    importCursor = clip.endFrame
                }
            } else {
                gpuRefused++
            }
            bitmap.recycle()
            commit()
        }
        updateImportStatus()
        if (pendingImports == 0) reportImportProblems()
    }

    private fun updateImportStatus() {
        if (pendingImports > 0) {
            importStatus.text = getString(R.string.editor_importing, pendingImports)
            importStatus.visibility = View.VISIBLE
        } else {
            importStatus.visibility = View.GONE
        }
    }

    private fun reportImportProblems() {
        if (failedImports > 0) toastText(getString(R.string.editor_import_failed, failedImports))
        if (gpuRefused > 0) toastText(getString(R.string.editor_gpu_refused, gpuRefused))
        if (layersFull > 0) toastText(getString(R.string.editor_layers_full, TimelineModel.MAX_TRACKS))
    }

    private fun toast(resId: Int) = Toast.makeText(this, resId, Toast.LENGTH_SHORT).show()

    private fun toastText(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    // ------------------------------------------------------------------------------ lifecycle

    override fun onResume() {
        super.onResume()
        showStats = prefs.showStats
        statsOverlay.visibility = if (showStats && engine != null) View.VISIBLE else View.GONE
        if (engine != null) Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    override fun onPause() {
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        engine?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        decoder.shutdownNow()
        engine?.destroy()
        engine = null
        for (bitmap in thumbnails.values) bitmap.recycle()
        thumbnails.clear()
        super.onDestroy()
    }

    private fun showEngineError(message: String) {
        errorShown = true
        engineError.text = message
        engineError.visibility = View.VISIBLE
        statsOverlay.visibility = View.GONE
    }

    private fun refreshState() {
        val nativeEngine = engine ?: return
        val projectSpec = spec ?: return
        val state = nativeEngine.readState()

        if (state.failed) {
            if (!errorShown) showEngineError(getString(R.string.editor_error_gl))
            return
        }

        if (state.frame != lastFrame || state.durationFrames != lastDuration) {
            lastFrame = state.frame
            lastDuration = state.durationFrames
            val fps = projectSpec.fps
            timecodeText.text = formatTimecode(state.frame, fps) + " / " + formatTimecode(state.durationFrames, fps)
            frameCounterText.text = String.format(Locale.US, "%d/%d", state.frame + 1L, state.durationFrames)
            timeline.setState(state.frame, state.durationFrames, fps)
            bindVisiblePanel(state.frame)
        }

        if (lastPlaying != state.playing) {
            lastPlaying = state.playing
            playIcon.setImageResource(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play)
        }

        if (showStats) {
            val rate = if (state.playing) {
                getString(R.string.editor_stats_playing, String.format(Locale.US, "%.1f", state.renderFps))
            } else {
                getString(R.string.editor_stats_paused)
            }
            val gpuName = DeviceInfo.cachedSnapshot()?.gpu?.renderer ?: ""
            val text = if (gpuName.isEmpty()) rate else "$rate · $gpuName"
            if (text != lastStats) {
                lastStats = text
                statsOverlay.text = text
            }
        }
    }

    /** 00:00:12:05 = hours:minutes:seconds:frames. */
    private fun formatTimecode(frame: Long, fps: Int): String {
        val framesPerSecond = if (fps < 1) 1L else fps.toLong()
        val totalSeconds = frame / framesPerSecond
        val frames = frame % framesPerSecond
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%02d:%02d:%02d:%02d", hours, minutes, seconds, frames)
    }

    /** The small tag next to the title: 1080P, 4K... (named by the shorter side of the picture). */
    private fun resolutionTag(projectSpec: ProjectSpec): String {
        val shortSide = minOf(projectSpec.width, projectSpec.height)
        return if (shortSide >= 2160) "4K" else shortSide.toString() + "P"
    }

    private companion object {
        const val THUMBNAIL_HEIGHT = 96
    }
}
