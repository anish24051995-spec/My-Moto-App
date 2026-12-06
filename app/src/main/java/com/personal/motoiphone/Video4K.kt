package com.personal.motoiphone

import android.hardware.camera2.CameraCharacteristics
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.CameraInfo
import androidx.camera.core.DynamicRange
import androidx.camera.video.Quality
import androidx.camera.video.Recorder

/**
 * Video cycle. Options are filtered at startup to what this phone's back camera reports:
 * the quality must be supported by the recorder, and the frame rate must be within the
 * camera's advertised AE frame-rate ranges. 1080p 120 is not offered (needs a high-speed session).
 */
object VideoQuality {
    private data class Option(val quality: Quality, val fps: Int, val label: String)

    private var options = listOf(
        Option(Quality.UHD, 30, "4K 30"),
        Option(Quality.UHD, 60, "4K 60"),
        Option(Quality.FHD, 60, "1080p 60"),
        Option(Quality.HD, 30, "720p 30")
    )
    private var index = 0

    private val selected: Option get() = options[index]

    val current: Quality get() = selected.quality
    val fps: Int get() = selected.fps
    fun label(): String = selected.label

    /** Keeps only the options this camera can actually record. */
    fun restrictTo(info: CameraInfo?) {
        if (info == null) return
        val capabilities = Recorder.getVideoCapabilities(info)
        val maxFps = Camera2CameraInfo.from(info)
            .getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.maxOfOrNull { it.upper } ?: 30
        val kept = options.filter { capabilities.isQualitySupported(it.quality, DynamicRange.SDR) && it.fps <= maxFps }
        if (kept.isNotEmpty()) {
            options = kept
            index = 0
        }
    }

    fun next() {
        index = (index + 1) % options.size
    }
}
