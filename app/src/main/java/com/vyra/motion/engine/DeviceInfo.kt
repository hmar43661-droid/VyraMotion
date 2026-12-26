package com.vyra.motion.engine

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.vyra.motion.data.EncoderMath

/**
 * Real facts about this phone: the GPU/OpenGL driver (read by the native engine) and the video
 * encoders (read from Android MediaCodec). Nothing here is guessed or hard-coded; the app uses it
 * so it never promises something the device cannot do.
 */
object DeviceInfo {

    data class Gpu(
        val renderer: String,
        val vendor: String,
        val version: String,
        val maxTextureSize: Int
    )

    /** Result of the one-time device probe. [gpu] is null when OpenGL ES 3 could not be started. */
    data class Snapshot(val gpu: Gpu?, val encoderLines: List<String>)

    /** OK_IN_STEPS: an encoder exists but only for a slightly larger size (see [EncoderMath]); see [checkExport]. */
    enum class ExportCheck { OK, OK_IN_STEPS, NO_ENCODER, TEXTURE_TOO_SMALL }

    private const val AVC = "video/avc"
    private const val HEVC = "video/hevc"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var probed = false
    private var probing = false
    private var snapshot: Snapshot? = null
    private val waiting = ArrayList<(Snapshot) -> Unit>()

    /** All video encoders on this device. Built once, on first use. */
    private val encoderInfos: List<MediaCodecInfo> by lazy {
        try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }
        } catch (e: Exception) {
            emptyList<MediaCodecInfo>()
        }
    }

    /** The probe result if it has finished, otherwise null. */
    fun cachedSnapshot(): Snapshot? = synchronized(lock) { snapshot }

    /**
     * Reads the device facts on a background thread (it creates a throw-away OpenGL context) and
     * calls [onDone] on the main thread. The result is cached, so later calls answer immediately.
     */
    fun probe(onDone: (Snapshot) -> Unit) {
        val action = synchronized(lock) {
            when {
                probed -> 1
                probing -> {
                    waiting.add(onDone)
                    0
                }
                else -> {
                    waiting.add(onDone)
                    probing = true
                    2
                }
            }
        }
        if (action == 1) {
            val ready = cachedSnapshot()
            if (ready != null) mainHandler.post { onDone(ready) }
        } else if (action == 2) {
            Thread({ runProbe() }, "vyra-device-probe").start()
        }
    }

    private fun runProbe() {
        val result = try {
            val gpu = if (NativeInfo.isLoaded) parseGpu(NativeInfo.probeGlInfo()) else null
            Snapshot(gpu, encoderSummary())
        } catch (e: Throwable) {
            Snapshot(null, emptyList())   // never leave the screen waiting for an answer that cannot come
        }
        val callbacks = synchronized(lock) {
            snapshot = result
            probed = true
            probing = false
            val copy = ArrayList(waiting)
            waiting.clear()
            copy
        }
        mainHandler.post {
            for (callback in callbacks) callback(result)
        }
    }

    private fun parseGpu(text: String): Gpu? {
        if (text.isBlank()) return null
        val parts = text.split('\n')
        if (parts.size < 4) return null
        return Gpu(parts[0], parts[1], parts[2], parts[3].trim().toIntOrNull() ?: 0)
    }

    private fun encodersFor(mime: String): List<MediaCodecInfo> =
        encoderInfos.filter { info -> info.supportedTypes.any { it.equals(mime, ignoreCase = true) } }

    /**
     * What the encoders of this device can do for this size and frame rate: it works as it is (EXACT), it works
     * once rounded up to the encoder's steps (ALIGNED, usually the height 1080 -> 1088), or it does not work (NONE).
     */
    fun encodeSupport(width: Int, height: Int, fps: Int): EncoderMath.Support {
        val rate = fps.toDouble()
        var best = EncoderMath.Support(EncoderMath.Kind.NONE, width, height)
        for (mime in arrayOf(AVC, HEVC)) {
            for (info in encodersFor(mime)) {
                try {
                    val video = info.getCapabilitiesForType(mime).videoCapabilities ?: continue
                    val answer = EncoderMath.check(width, height, video.widthAlignment, video.heightAlignment) { w, h ->
                        video.areSizeAndRateSupported(w, h, rate)
                    }
                    best = EncoderMath.better(best, answer)
                    if (best.kind == EncoderMath.Kind.EXACT) return best
                } catch (e: Exception) {
                    // this encoder could not answer; try the next one
                }
            }
        }
        return best
    }

    /** True when some encoder of this device can do the size at this frame rate, as it is or in steps. */
    fun canEncode(width: Int, height: Int, fps: Int): Boolean =
        encodeSupport(width, height, fps).kind != EncoderMath.Kind.NONE

    /** Whether a project of this size could later be exported on this device. */
    fun checkExport(width: Int, height: Int, fps: Int): ExportCheck {
        val maxTexture = cachedSnapshot()?.gpu?.maxTextureSize ?: 0
        if (maxTexture > 0 && maxTexture < maxOf(width, height)) return ExportCheck.TEXTURE_TOO_SMALL
        return when (encodeSupport(width, height, fps).kind) {
            EncoderMath.Kind.EXACT -> ExportCheck.OK
            EncoderMath.Kind.ALIGNED -> ExportCheck.OK_IN_STEPS
            EncoderMath.Kind.NONE -> ExportCheck.NO_ENCODER
        }
    }

    private fun encoderSummary(): List<String> {
        val lines = ArrayList<String>()
        val sizes = arrayOf(
            intArrayOf(7680, 4320),
            intArrayOf(3840, 2160),
            intArrayOf(2560, 1440),
            intArrayOf(1920, 1080),
            intArrayOf(1280, 720)
        )
        for ((mime, label) in listOf(AVC to "H.264", HEVC to "H.265")) {
            val encoders = encodersFor(mime)
            if (encoders.isEmpty()) {
                lines.add("$label encoder: none found")
                continue
            }
            var bestPixels = 0
            var best = ""
            for (info in encoders) {
                try {
                    val video = info.getCapabilitiesForType(mime).videoCapabilities ?: continue
                    for (size in sizes) {
                        if (video.isSizeSupported(size[0], size[1])) {
                            val pixels = size[0] * size[1]
                            if (pixels > bestPixels) {
                                bestPixels = pixels
                                val maxFps = video.getSupportedFrameRatesFor(size[0], size[1]).upper.toInt()
                                best = "${size[0]}x${size[1]} up to $maxFps fps (${hardwareLabel(info)})"
                            }
                            break
                        }
                    }
                } catch (e: Exception) {
                    // this encoder could not answer; try the next one
                }
            }
            lines.add(if (best.isEmpty()) "$label encoder: found, sizes unknown" else "$label encoder: $best")
            // one line per encoder with its size steps and the answer for the most common format, for bug reports
            for (info in encoders) lines.add(probeLine(info, mime))
        }
        return lines
    }

    /** "  OMX.xyz: steps 2x16, 1080p30 in steps (1920x1088)": what this encoder says about 1920x1080 at 30 fps. */
    private fun probeLine(info: MediaCodecInfo, mime: String): String {
        return try {
            val video = info.getCapabilitiesForType(mime).videoCapabilities
                ?: return "  ${info.name}: no video info"
            val answer = EncoderMath.check(1920, 1080, video.widthAlignment, video.heightAlignment) { w, h ->
                video.areSizeAndRateSupported(w, h, 30.0)
            }
            val verdict = when (answer.kind) {
                EncoderMath.Kind.EXACT -> "yes"
                EncoderMath.Kind.ALIGNED -> "in steps (${answer.width}x${answer.height})"
                EncoderMath.Kind.NONE -> "no"
            }
            "  ${info.name}: steps ${video.widthAlignment}x${video.heightAlignment}, 1080p30 $verdict"
        } catch (e: Exception) {
            "  ${info.name}: could not be read"
        }
    }

    private fun hardwareLabel(info: MediaCodecInfo): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "unknown"
        return if (info.isHardwareAccelerated) "hardware" else "software"
    }

    fun totalRamMb(context: Context): Long {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.totalMem / (1024L * 1024L)
    }

    fun appVersion(context: Context): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
        } catch (e: Exception) {
            "?"
        }
    }

    /** A plain-text device report that users can copy and paste into a bug report. */
    fun report(context: Context, snapshot: Snapshot?): String {
        val sb = StringBuilder()
        val abi = if (Build.SUPPORTED_ABIS.isNotEmpty()) Build.SUPPORTED_ABIS[0] else "unknown"
        val engine = if (NativeInfo.isLoaded) NativeInfo.engineVersion() else "NOT LOADED (${NativeInfo.loadError})"
        sb.append("App: VYRA MOTION ").append(appVersion(context)).append('\n')
        sb.append("Engine: ").append(engine).append('\n')
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        sb.append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        sb.append("CPU ABI: ").append(abi).append('\n')
        sb.append("RAM: ").append(totalRamMb(context)).append(" MB\n")
        if (snapshot == null) {
            sb.append("GPU: still being read, open this screen again in a moment\n")
        } else {
            val gpu = snapshot.gpu
            if (gpu == null) {
                sb.append("OpenGL ES 3: NOT AVAILABLE\n")
            } else {
                sb.append("GPU: ").append(gpu.renderer).append('\n')
                sb.append("GPU vendor: ").append(gpu.vendor).append('\n')
                sb.append("OpenGL ES: ").append(gpu.version).append('\n')
                sb.append("Max texture size: ").append(gpu.maxTextureSize).append(" px\n")
            }
            for (line in snapshot.encoderLines) sb.append(line).append('\n')
        }
        return sb.toString().trimEnd()
    }
}
