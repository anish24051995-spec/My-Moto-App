package com.personal.motoiphone

import androidx.camera.core.ImageCapture

/**
 * FAST = ~12MP photos with minimal shutter latency (kids/pets, quick shots).
 * PRO  = (default) highest resolution the sensor allows (the 50MP main camera on the Moto G86 Power)
 *        with maximum quality processing (portraits, travel, landscapes).
 * Portrait mode always uses the default resolution, since 50MP is too heavy to blur in memory.
 */
object FastMode {
    var isFastOn = false // default: full 50MP PRO resolution; tap the button to switch to FAST

    fun captureMode(): Int =
        if (isFastOn) ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
        else ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY

    fun label(): String = if (isFastOn) "FAST" else "PRO"
}
