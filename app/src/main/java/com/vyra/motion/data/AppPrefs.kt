package com.vyra.motion.data

import android.content.Context

/** The user's saved settings (stored on the phone with Android SharedPreferences). */
class AppPrefs(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("vyra_prefs", Context.MODE_PRIVATE)

    /** Show the measured preview frame rate on top of the editor preview. */
    var showStats: Boolean
        get() = prefs.getBoolean(KEY_SHOW_STATS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_STATS, value).apply()
        }

    /** Start again from the beginning when playback reaches the end. */
    var loopPlayback: Boolean
        get() = prefs.getBoolean(KEY_LOOP, true)
        set(value) {
            prefs.edit().putBoolean(KEY_LOOP, value).apply()
        }

    /** Move & Transform: width and height change together (keep the shape). */
    var scaleLinked: Boolean
        get() = prefs.getBoolean(KEY_SCALE_LINKED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SCALE_LINKED, value).apply()
        }

    private companion object {
        const val KEY_SCALE_LINKED = "scale_linked"
        const val KEY_SHOW_STATS = "show_stats"
        const val KEY_LOOP = "loop_playback"
    }
}
