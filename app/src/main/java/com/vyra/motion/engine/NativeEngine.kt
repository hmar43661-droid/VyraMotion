package com.vyra.motion.engine

import android.view.Surface

/**
 * One native engine = one open project. It owns the render thread and the OpenGL context.
 *
 * Kotlin only sends small commands; all rendering happens in C++. Call every method from the main
 * (UI) thread. After [destroy] every method does nothing.
 *
 * The private `external fun nativeXxx` functions are matched by name to C++ functions in
 * app/src/main/cpp/jni/jni_bridge.cpp (Java_com_vyra_motion_engine_NativeEngine_nativeXxx).
 * The first argument of each is the "handle": the address of the C++ engine object.
 */
class NativeEngine {

    /** A snapshot of the engine, read with [readState]. */
    data class State(
        val frame: Long,
        val playing: Boolean,
        val durationFrames: Long,
        /** Measured presentation rate while playing (frames per second). */
        val renderFps: Float,
        /** True when OpenGL ES 3 could not be started. */
        val failed: Boolean
    )

    private var handle: Long = nativeCreate()
    private val stateBuffer = LongArray(5)

    /** Gives the engine the Surface it should draw on (call from SurfaceHolder.Callback.surfaceCreated). */
    fun setSurface(surface: Surface) {
        if (handle != 0L) nativeSetSurface(handle, surface)
    }

    /** Takes the Surface away. Blocks until the render thread has let go of it (surfaceDestroyed). */
    fun clearSurface() {
        if (handle != 0L) nativeClearSurface(handle)
    }

    fun setComposition(width: Int, height: Int, fpsNum: Int, fpsDen: Int, durationFrames: Long) {
        if (handle != 0L) nativeSetComposition(handle, width, height, fpsNum, fpsDen, durationFrames)
    }

    fun setLooping(loop: Boolean) {
        if (handle != 0L) nativeSetLooping(handle, loop)
    }

    fun play() {
        if (handle != 0L) nativePlay(handle)
    }

    fun pause() {
        if (handle != 0L) nativePause(handle)
    }

    /** Jumps to [frame] (clamped to the composition by the engine). */
    fun seek(frame: Long) {
        if (handle != 0L) nativeSeek(handle, frame)
    }

    /** Pauses and moves by [delta] frames (negative = backwards). */
    fun step(delta: Long) {
        if (handle != 0L) nativeStep(handle, delta)
    }

    /** Draws one frame now, for example after the Surface changed size. */
    fun redraw() {
        if (handle != 0L) nativeRedraw(handle)
    }

    fun readState(): State {
        if (handle == 0L) return State(0L, false, 1L, 0f, false)
        nativeGetState(handle, stateBuffer)
        return State(
            frame = stateBuffer[0],
            playing = stateBuffer[1] != 0L,
            durationFrames = stateBuffer[2],
            renderFps = stateBuffer[3] / 100f,
            failed = stateBuffer[4] != 0L
        )
    }

    /** Stops the render thread and frees the engine. Safe to call more than once. */
    fun destroy() {
        if (handle != 0L) {
            nativeDestroy(handle)
            handle = 0L
        }
    }

    private external fun nativeCreate(): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeSetSurface(handle: Long, surface: Surface)
    private external fun nativeClearSurface(handle: Long)
    private external fun nativeSetComposition(
        handle: Long,
        width: Int,
        height: Int,
        fpsNum: Int,
        fpsDen: Int,
        durationFrames: Long
    )
    private external fun nativeSetLooping(handle: Long, loop: Boolean)
    private external fun nativePlay(handle: Long)
    private external fun nativePause(handle: Long)
    private external fun nativeSeek(handle: Long, frame: Long)
    private external fun nativeStep(handle: Long, delta: Long)
    private external fun nativeRedraw(handle: Long)
    private external fun nativeGetState(handle: Long, out: LongArray)
}
