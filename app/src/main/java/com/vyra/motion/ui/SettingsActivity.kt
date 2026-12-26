package com.vyra.motion.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch
import com.vyra.motion.R
import com.vyra.motion.data.AppPrefs
import com.vyra.motion.data.BlurQuality
import com.vyra.motion.engine.DeviceInfo
import com.vyra.motion.engine.NativeInfo
import com.vyra.motion.ui.views.ChipRow

/**
 * Settings: the editor preferences that the editor really uses (stats overlay, loop, motion blur quality), plus a device report with the
 * real GPU and encoder facts that can be copied into a bug report.
 */
class SettingsActivity : AppCompatActivity() {

    private var report = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        val prefs = AppPrefs(this)

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }

        val switchStats = findViewById<MaterialSwitch>(R.id.switchStats)
        switchStats.isChecked = prefs.showStats
        switchStats.setOnCheckedChangeListener { _, checked -> prefs.showStats = checked }

        val switchLoop = findViewById<MaterialSwitch>(R.id.switchLoop)
        switchLoop.isChecked = prefs.loopPlayback
        switchLoop.setOnCheckedChangeListener { _, checked -> prefs.loopPlayback = checked }

        val blurChips = findViewById<ChipRow>(R.id.blurQualityChips)
        blurChips.chipHeightDp = 40
        blurChips.setOptions(
            listOf(getString(R.string.blur_q_fast), getString(R.string.blur_q_balanced), getString(R.string.blur_q_best)),
            prefs.blurQuality.ordinal
        )
        blurChips.onSelected = { index -> prefs.blurQuality = BlurQuality.fromIndex(index) }

        val deviceText = findViewById<TextView>(R.id.deviceInfoText)
        report = DeviceInfo.report(this, DeviceInfo.cachedSnapshot())
        deviceText.text = report
        if (NativeInfo.isLoaded) {
            DeviceInfo.probe { snapshot ->
                if (!isDestroyed) {
                    report = DeviceInfo.report(this, snapshot)
                    deviceText.text = report
                }
            }
        }

        findViewById<View>(R.id.btnCopyReport).setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("VYRA MOTION device report", report))
            Toast.makeText(this, R.string.settings_copied, Toast.LENGTH_SHORT).show()
        }

        val engine = if (NativeInfo.isLoaded) NativeInfo.engineVersion() else "engine not loaded"
        findViewById<TextView>(R.id.aboutText).text =
            getString(R.string.settings_about, DeviceInfo.appVersion(this), engine)
    }
}
