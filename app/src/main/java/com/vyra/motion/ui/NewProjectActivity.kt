package com.vyra.motion.ui

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.vyra.motion.R
import com.vyra.motion.data.AspectPreset
import com.vyra.motion.data.ProjectSpec
import com.vyra.motion.data.ResolutionPreset
import com.vyra.motion.engine.DeviceInfo
import com.vyra.motion.ui.views.ChipRow

/**
 * New Project screen. The choices become the editor's composition. A note under the summary tells
 * the truth about whether this phone's video encoder could later export the chosen format.
 */
class NewProjectActivity : AppCompatActivity() {

    private val resolutions = ResolutionPreset.values()
    private val aspects = AspectPreset.values()
    private val fpsOptions = intArrayOf(24, 30, 60)
    private val durations = intArrayOf(5, 10, 30, 60)

    private lateinit var nameInput: EditText
    private lateinit var rowResolution: ChipRow
    private lateinit var rowAspect: ChipRow
    private lateinit var rowFps: ChipRow
    private lateinit var rowDuration: ChipRow
    private lateinit var summaryText: TextView
    private lateinit var exportNote: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_new_project)

        nameInput = findViewById(R.id.nameInput)
        rowResolution = findViewById(R.id.rowResolution)
        rowAspect = findViewById(R.id.rowAspect)
        rowFps = findViewById(R.id.rowFps)
        rowDuration = findViewById(R.id.rowDuration)
        summaryText = findViewById(R.id.summaryText)
        exportNote = findViewById(R.id.exportNote)

        rowResolution.setOptions(resolutions.map { it.label }, 1)
        rowAspect.setOptions(aspects.map { it.label }, 0)
        rowFps.setOptions(fpsOptions.map { getString(R.string.chip_fps, it) }, 1)
        rowDuration.setOptions(durations.map { getString(R.string.chip_seconds, it) }, 1)

        val onChange: (Int) -> Unit = { refreshSummary() }
        rowResolution.onSelected = onChange
        rowAspect.onSelected = onChange
        rowFps.onSelected = onChange
        rowDuration.onSelected = onChange

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnCreate).setOnClickListener { createProject() }

        refreshSummary()
        // Once the device facts are known, the export note can say something true.
        DeviceInfo.probe {
            if (!isDestroyed) refreshSummary()
        }
    }

    private fun currentSpec(): ProjectSpec {
        val resolution = resolutions[rowResolution.selectedIndex]
        val aspect = aspects[rowAspect.selectedIndex]
        val size = ProjectSpec.dimensions(resolution, aspect)
        val typedName = nameInput.text.toString().trim()
        val name = if (typedName.isEmpty()) getString(R.string.default_project_name) else typedName
        return ProjectSpec(
            name = name,
            width = size.first,
            height = size.second,
            fps = fpsOptions[rowFps.selectedIndex],
            durationSec = durations[rowDuration.selectedIndex]
        )
    }

    private fun refreshSummary() {
        val spec = currentSpec()
        summaryText.text = getString(
            R.string.summary_format,
            spec.width, spec.height, spec.fps, spec.durationSec, spec.durationFrames
        )

        if (DeviceInfo.cachedSnapshot() == null) {
            exportNote.text = getString(R.string.export_checking)
            exportNote.setTextColor(ContextCompat.getColor(this, R.color.vyra_text_dim))
            return
        }
        when (DeviceInfo.checkExport(spec.width, spec.height, spec.fps)) {
            DeviceInfo.ExportCheck.OK -> {
                exportNote.text = getString(R.string.export_ok)
                exportNote.setTextColor(ContextCompat.getColor(this, R.color.vyra_ok))
            }
            DeviceInfo.ExportCheck.OK_IN_STEPS -> {
                val support = DeviceInfo.encodeSupport(spec.width, spec.height, spec.fps)
                exportNote.text = getString(R.string.export_ok_steps, support.width, support.height)
                exportNote.setTextColor(ContextCompat.getColor(this, R.color.vyra_ok))
            }
            DeviceInfo.ExportCheck.NO_ENCODER -> {
                exportNote.text = getString(R.string.export_no_encoder)
                exportNote.setTextColor(ContextCompat.getColor(this, R.color.vyra_warn))
            }
            DeviceInfo.ExportCheck.TEXTURE_TOO_SMALL -> {
                val maxTexture = DeviceInfo.cachedSnapshot()?.gpu?.maxTextureSize ?: 0
                exportNote.text = getString(R.string.export_texture, maxTexture)
                exportNote.setTextColor(ContextCompat.getColor(this, R.color.vyra_warn))
            }
        }
    }

    private fun createProject() {
        startActivity(currentSpec().toIntent(this, EditorActivity::class.java))
        finish()
    }
}
