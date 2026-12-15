package com.vyra.motion.ui

import android.content.Intent
import android.graphics.LinearGradient
import android.graphics.Shader
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.vyra.motion.R
import com.vyra.motion.engine.DeviceInfo
import com.vyra.motion.engine.NativeInfo

/**
 * Home screen: branding, the two real actions (New Project, Settings) and a live status card
 * that shows what the native engine found on this phone.
 */
class HomeActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)

        applyGradient(findViewById(R.id.wordmarkMotion))
        findViewById<TextView>(R.id.versionText).text =
            getString(R.string.app_name) + " " + DeviceInfo.appVersion(this)

        findViewById<View>(R.id.btnNewProject).setOnClickListener {
            startActivity(Intent(this, NewProjectActivity::class.java))
        }
        findViewById<View>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        playIntro()

        if (!NativeInfo.isLoaded) {
            showProblem(getString(R.string.status_native_failed, NativeInfo.loadError ?: ""))
        } else {
            DeviceInfo.probe { snapshot ->
                if (!isDestroyed) showSnapshot(snapshot)
            }
        }
    }

    /** Colours the word MOTION with the violet-to-blue brand gradient. */
    private fun applyGradient(view: TextView) {
        val width = view.paint.measureText(view.text.toString())
        view.paint.shader = LinearGradient(
            0f, 0f, width, 0f,
            intArrayOf(
                ContextCompat.getColor(this, R.color.vyra_mana_soft),
                ContextCompat.getColor(this, R.color.vyra_frost)
            ),
            null,
            Shader.TileMode.CLAMP
        )
        view.invalidate()
    }

    /** The logo fades and scales in when the app opens. */
    private fun playIntro() {
        val logo = findViewById<View>(R.id.logoHolder)
        logo.alpha = 0f
        logo.scaleX = 0.85f
        logo.scaleY = 0.85f
        logo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(600L).start()
    }

    private fun showProblem(message: String) {
        val badge = findViewById<TextView>(R.id.statusBadge)
        badge.text = getString(R.string.status_badge_problem)
        badge.setTextColor(ContextCompat.getColor(this, R.color.vyra_error))
        findViewById<TextView>(R.id.statusText).text = message
    }

    private fun showSnapshot(snapshot: DeviceInfo.Snapshot) {
        val gpu = snapshot.gpu
        if (gpu == null) {
            showProblem(getString(R.string.status_gl_failed))
            return
        }
        val badge = findViewById<TextView>(R.id.statusBadge)
        badge.text = getString(R.string.status_badge_ready)
        badge.setTextColor(ContextCompat.getColor(this, R.color.vyra_ok))

        val lines = ArrayList<String>()
        lines.add(getString(R.string.status_line_engine, NativeInfo.engineVersion()))
        lines.add(getString(R.string.status_line_gpu, gpu.renderer))
        lines.add(getString(R.string.status_line_gl, gpu.version))
        lines.add(getString(R.string.status_line_texture, gpu.maxTextureSize))
        lines.addAll(snapshot.encoderLines)
        findViewById<TextView>(R.id.statusText).text = lines.joinToString("\n")
    }
}
