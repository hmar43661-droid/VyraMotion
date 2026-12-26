package com.vyra.motion.engine

import android.graphics.Bitmap
import android.view.Surface
import java.nio.ByteBuffer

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

    /**
     * Motion blur quality: the most samples per layer while playing and while paused (1 = no blur,
     * 32 = best). Fewer samples while playing keeps the preview smooth on weaker phones.
     */
    fun setBlurQuality(playingSamples: Int, stillSamples: Int) {
        if (handle != 0L) nativeSetBlurQuality(handle, playingSamples, stillSamples)
    }

    /** Marks the selected Null object in the preview (a Null draws nothing itself). 0 = no marker. */
    fun setGuideClip(clipId: Int) {
        if (handle != 0L) nativeSetGuideClip(handle, clipId)
    }

    /**
     * Sends the whole editing model (see TimelineModel.serialize) to the engine. Returns null when the
     * engine accepted it, or a short error message when the text was invalid (the engine then keeps
     * showing the previous timeline).
     */
    fun setTimeline(text: String): String? {
        if (handle == 0L) return null
        val error = nativeSetTimeline(handle, text)
        return if (error.isEmpty()) null else error
    }

    /**
     * Uploads a decoded picture for media item [mediaId]. [bitmap] must be ARGB_8888 (premultiplied,
     * the Android default) and no larger than the GPU texture limit. The pixels are copied
     * immediately, so the bitmap can be recycled afterwards. Returns false if the engine refused it.
     */
    fun setImage(mediaId: Int, bitmap: Bitmap): Boolean {
        if (handle == 0L) return false
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0 || bitmap.config != Bitmap.Config.ARGB_8888) return false
        val pixels = ByteBuffer.allocateDirect(width * height * 4)
        bitmap.copyPixelsToBuffer(pixels)
        pixels.rewind()
        return nativeSetImage(handle, mediaId, pixels, width, height)
    }

    /** Frees the GPU memory of a media item that is no longer needed. */
    fun removeMedia(mediaId: Int) {
        if (handle != 0L) nativeRemoveMedia(handle, mediaId)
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
    private external fun nativeSetBlurQuality(handle: Long, playingSamples: Int, stillSamples: Int)
    private external fun nativeSetGuideClip(handle: Long, clipId: Int)
    private external fun nativeGetState(handle: Long, out: LongArray)
    private external fun nativeSetTimeline(handle: Long, text: String): String
    private external fun nativeSetImage(
        handle: Long,
        mediaId: Int,
        pixels: ByteBuffer,
        width: Int,
        height: Int
    ): Boolean
    private external fun nativeRemoveMedia(handle: Long, mediaId: Int)
}
