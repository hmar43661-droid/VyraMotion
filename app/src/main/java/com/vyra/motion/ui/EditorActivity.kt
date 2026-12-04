package com.vyra.motion.ui

import android.os.Bundle
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.vyra.motion.R
import com.vyra.motion.data.AppPrefs
import com.vyra.motion.data.ProjectSpec
import com.vyra.motion.engine.DeviceInfo
import com.vyra.motion.engine.NativeEngine
import com.vyra.motion.engine.NativeInfo
import com.vyra.motion.ui.views.TimelineView
import java.util.Locale

/**
 * The editor. The picture is drawn by the native C++ engine straight into [previewSurface];
 * this class only shows its state and sends it commands (play, pause, seek, step, loop).
 */
class EditorActivity : AppCompatActivity() {

    private var engine: NativeEngine? = null
    private var spec: ProjectSpec? = null
    private lateinit var prefs: AppPrefs

    private lateinit var previewSurface: SurfaceView
    private lateinit var timecodeText: TextView
    private lateinit var frameCounterText: TextView
    private lateinit var statsOverlay: TextView
    private lateinit var engineError: TextView
    private lateinit var playIcon: ImageView
    private lateinit var btnLoop: ImageView
    private lateinit var timeline: TimelineView

    private var showStats = true
    private var errorShown = false
    private var lastFrame = -1L
    private var lastDuration = -1L
    private var lastPlaying: Boolean? = null
    private var lastStats = ""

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
        playIcon = findViewById(R.id.btnPlayIcon)
        btnLoop = findViewById(R.id.btnLoop)
        timeline = findViewById(R.id.timeline)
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

        nativeEngine.setComposition(
            projectSpec.width, projectSpec.height, projectSpec.fps, 1, projectSpec.durationFrames
        )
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
    }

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
        engine?.destroy()
        engine = null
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
}
