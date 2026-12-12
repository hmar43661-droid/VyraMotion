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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.vyra.motion.R
import com.vyra.motion.data.AppPrefs
import com.vyra.motion.data.ClipEditor
import com.vyra.motion.data.ClipProperty
import com.vyra.motion.data.MediaKind
import com.vyra.motion.data.ProjectSpec
import com.vyra.motion.data.TimelineModel
import com.vyra.motion.engine.DeviceInfo
import com.vyra.motion.engine.NativeEngine
import com.vyra.motion.engine.NativeInfo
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
class EditorActivity : AppCompatActivity(), ClipPanel.Host {

    private var engine: NativeEngine? = null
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
    private lateinit var toolSplit: View
    private lateinit var toolDuplicate: View
    private lateinit var toolDelete: View
    private lateinit var toolUndo: View
    private lateinit var toolRedo: View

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
        toolSplit = findViewById(R.id.toolSplit)
        toolDuplicate = findViewById(R.id.toolDuplicate)
        toolDelete = findViewById(R.id.toolDelete)
        toolUndo = findViewById(R.id.toolUndo)
        toolRedo = findViewById(R.id.toolRedo)
        findViewById<View>(R.id.btnClose).setOnClickListener { finish() }

        val projectSpec = ProjectSpec.fromIntent(intent)
        if (projectSpec == null) {
            finish()
            return
        }
        spec = projectSpec

        findViewById<TextView>(R.id.projectTitle).text = projectSpec.name
        findViewById<TextView>(R.id.projectMeta).text =
            getString(R.string.editor_meta, projectSpec.width, projectSpec.height, projectSpec.fps)
        findViewById<TextView>(R.id.resolutionPill).text = resolutionTag(projectSpec)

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
            keyEase = findViewById(R.id.keyEase),
            projectWidth = projectSpec.width,
            projectHeight = projectSpec.height,
            host = this
        )

        setupTools(timelineModel, nativeEngine)
        commit()
    }

    private fun setupTools(tl: TimelineModel, nativeEngine: NativeEngine) {
        findViewById<View>(R.id.toolAdd).setOnClickListener { pickImages.launch("image/*") }
        toolSplit.setOnClickListener {
            val clip = tl.selectedClip()
            if (clip == null) {
                toast(R.string.editor_select_first)
            } else if (tl.split(clip.id, nativeEngine.readState().frame) == null) {
                toast(R.string.editor_split_hint)
            }
            commit()
        }
        toolDuplicate.setOnClickListener {
            val clip = tl.selectedClip()
            if (clip == null) toast(R.string.editor_select_first) else tl.duplicate(clip.id)
            commit()
        }
        toolDelete.setOnClickListener {
            val clip = tl.selectedClip()
            if (clip == null) toast(R.string.editor_select_first) else tl.delete(clip.id)
            commit()
        }
        toolUndo.setOnClickListener {
            tl.undo()
            commit()
        }
        toolRedo.setOnClickListener {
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

    /** Enables/disables tools, shows the property strip and redraws the timeline. */
    private fun refreshControls() {
        val tl = model ?: return
        val hasSelection = tl.selectedClip() != null
        setToolEnabled(toolSplit, hasSelection)
        setToolEnabled(toolDuplicate, hasSelection)
        setToolEnabled(toolDelete, hasSelection)
        setToolEnabled(toolUndo, tl.canUndo)
        setToolEnabled(toolRedo, tl.canRedo)
        clipPanel.bind(tl.selectedClip(), playhead())
        sceneNote.visibility = if (tl.clips.isEmpty()) View.VISIBLE else View.GONE
        timeline.invalidate()
    }

    private fun setToolEnabled(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else 0.35f
    }

    // ------------------------------------------------------------------------------ ClipPanel.Host

    /** The playhead as a timeline frame (what the engine is showing right now). */
    private fun playhead(): Long = engine?.readState()?.frame ?: max(lastFrame, 0L)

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
        clipPanel.bind(tl.selectedClip(), frame)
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

    // ------------------------------------------------------------------------------ importing pictures

    private fun onPicked(uris: List<Uri>?) {
        if (uris.isNullOrEmpty()) return
        val nativeEngine = engine ?: return
        val app = applicationContext
        importCursor = nativeEngine.readState().frame
        failedImports = 0
        gpuRefused = 0
        layersFull = 0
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
            val tl = model
            if (tl != null) clipPanel.bind(tl.selectedClip(), state.frame)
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
