package com.vyra.motion.engine

/**
 * Loads the native C++ library (libvyra_engine.so) and exposes the two native functions that do
 * not need an engine instance.
 *
 * The two `external` function names below are matched by name to C++ functions in
 * app/src/main/cpp/jni/jni_bridge.cpp (Java_com_vyra_motion_engine_NativeInfo_...).
 * tools/check_jni.py verifies that every one of them has a partner.
 */
object NativeInfo {

    /** null when the native library loaded; otherwise the Android error text. */
    val loadError: String? = try {
        System.loadLibrary("vyra_engine")
        null
    } catch (e: UnsatisfiedLinkError) {
        e.message ?: "UnsatisfiedLinkError"
    }

    val isLoaded: Boolean
        get() = loadError == null

    /** "renderer\nvendor\nversion\nmaxTextureSize", or "" when OpenGL ES 3 is unavailable. */
    external fun probeGlInfo(): String

    external fun engineVersion(): String
}
