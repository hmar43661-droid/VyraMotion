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
import com.vyra.motion.engine.DeviceInfo
import com.vyra.motion.engine.NativeInfo

/**
 * Settings: the two editor preferences that the editor really uses, plus a device report with the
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
