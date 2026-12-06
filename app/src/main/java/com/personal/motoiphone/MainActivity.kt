package com.personal.motoiphone

import android.Manifest
import android.content.Intent
import android.app.ActivityManager
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.util.Size
import androidx.camera.core.ImageAnalysis
import android.graphics.Matrix
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Range
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import com.personal.motoiphone.databinding.ActivityMainBinding
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import android.net.Uri
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var scaleDetector: ScaleGestureDetector
    private lateinit var gestures: GestureDetector
    // Double-tap tracking: the focus and exposure point is re-applied while it is set.
    private var trackingPoint: Pair<Float, Float>? = null
    private var justTracked = false
    private val trackRunnable = object : Runnable {
        override fun run() {
            val point = trackingPoint ?: return
            val cam = camera ?: return
            val meter = binding.previewView.meteringPointFactory.createPoint(point.first, point.second)
            val action = FocusMeteringAction.Builder(meter, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                .disableAutoCancel()
                .build()
            cam.cameraControl.startFocusAndMetering(action)
            handler.postDelayed(this, 500L)
        }
    }
    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var useFrontCamera = false
    // Selfie options (front camera only): skin smoothing, and a white screen flash.
    private var skinOn = true
    private var screenFlashOn = false
    @Volatile private var portraitOn = false
    @Volatile private var lookOn = false
    @Volatile private var liveOn = false
    @Volatile private var colorPopOn = false
    private val liveBuffer by lazy { LiveBuffer(this) }
    private val liveClipMs = 3000L
    private var zoomRatio = 1f
    // 0.5x uses the separate ultrawide lens (like Apple), when CameraX lists one on this phone.
    private var ultrawideId: String? = null
    private var useUltrawide = false
    private var mainMaxZoom = 10f
    private val zoomLevels = listOf(0.5f, 1f, 2f, 4f, 8f, 16f, 20f)
    private var pinchedThisGesture = false
    private val processorExecutor = Executors.newSingleThreadExecutor()

    // Scene modes: the phone's own HDR/Night (CameraX extensions, photo only),
    // or our own STACK (burst of frames merged here; video stays on).
    private val stackMode = -1
    private val fuseMode = -2
    private val sceneModes = listOf(ExtensionMode.NONE, ExtensionMode.HDR, ExtensionMode.NIGHT, stackMode, fuseMode)
    private val sceneLabels = listOf("SCENE OFF", "HDR", "NIGHT", "STACK", "FUSE")
    private val handler = Handler(Looper.getMainLooper())
    private var sceneIndex = 0

    // Mode scroller: PHOTO or VIDEO. In VIDEO the shutter records.
    private var videoMode = false
    private var proMode = false
    private var styleIndex = PhotoStyle.STANDARD
    private var wbIndex = 0
    private val wbModes = listOf(
        CaptureRequest.CONTROL_AWB_MODE_AUTO,
        CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
        CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
        CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT,
        CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT,
        CaptureRequest.CONTROL_AWB_MODE_SHADE
    )
    private val wbLabels = listOf("AUTO", "SUN", "CLOUD", "BULB", "FLUO", "SHADE")
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private enum class CaptureMode { PHOTO, VIDEO, PRO }

    // PRO manual controls: each list starts with the AUTO value (0, 0L or -1f).
    private val isoPresets = listOf(0, 100, 200, 400, 800, 1600, 3200)
    private val shutterPresets = listOf(0L, 2_000_000L, 8_000_000L, 16_666_667L, 33_333_333L, 66_666_667L, 125_000_000L)
    private val shutterLabels = listOf("AUTO", "1/500", "1/125", "1/60", "1/30", "1/15", "1/8")
    private val focusPresets = listOf(-1f, 0f, 0.5f, 1f, 2f, 4f)
    private val focusLabels = listOf("AF", "INF", "2m", "1m", "50cm", "25cm")
    private var isoIndex = 0
    private var shutterIndex = 0
    private var focusIndex = 0

    // Timer (off, 3s, 10s) and burst (hold the shutter).
    private val timerSeconds = listOf(0, 3, 10)
    private var timerIndex = 0
    private var countingDown = false
    private var burstOn = false
    private val startBurstRunnable = Runnable {
        if (videoMode || countingDown || liveOn || portraitOn || lookOn ||
            sceneModes[sceneIndex] != ExtensionMode.NONE) return@Runnable
        burstOn = true
        handler.post(burstRunnable)
    }
    private val burstRunnable = object : Runnable {
        override fun run() {
            if (!burstOn) return
            takePhoto(showToast = false)
            handler.postDelayed(this, 350L)
        }
    }
    private var recordingUi = false
    private val hidePresetsRunnable = Runnable { binding.zoomPresets.visibility = View.GONE }
    private val zoomPresetButtons by lazy {
        listOf(
            binding.zoomPreset05 to 0.5f, binding.zoomPreset1 to 1f, binding.zoomPreset2 to 2f,
            binding.zoomPreset4 to 4f, binding.zoomPreset8 to 8f, binding.zoomPreset16 to 16f,
            binding.zoomPreset20 to 20f
        )
    }

    private val stackFrameCount = 6
    private val stackFrames = mutableListOf<Bitmap>()
    @Volatile private var stackBusy = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result[Manifest.permission.CAMERA] == true) {
                startCamera()
            } else {
                toast("Camera permission is required")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Pinch to zoom; tap to focus + expose.
        scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                pinchedThisGesture = true
                setZoom(zoomRatio * detector.scaleFactor)
                return true
            }
        })
        gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                trackAt(e.x, e.y)
                return true
            }
        })
        binding.previewView.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            gestures.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> pinchedThisGesture = false
                MotionEvent.ACTION_UP -> {
                    if (justTracked) {
                        justTracked = false // this lift ended the double-tap, so keep the tracking point
                    } else if (!pinchedThisGesture && !scaleDetector.isInProgress) {
                        focusAt(event.x, event.y)
                    }
                }
            }
            true
        }

        binding.shutterButton.setOnClickListener { shutterPressed() }
        binding.shutterButton.setOnTouchListener { _, event -> burstTouch(event) }
        binding.skinButton.setOnClickListener {
            skinOn = !skinOn
            updateLabels()
        }
        binding.styleButton.setOnClickListener {
            styleIndex = (styleIndex + 1) % PhotoStyle.labels.size
            updateLabels()
        }
        binding.proWbButton.setOnClickListener {
            wbIndex = (wbIndex + 1) % wbModes.size
            updateLabels()
            applyManualControls()
        }
        binding.flashButton.setOnClickListener {
            screenFlashOn = !screenFlashOn
            updateLabels()
        }
        binding.timerButton.setOnClickListener {
            timerIndex = (timerIndex + 1) % timerSeconds.size
            updateLabels()
        }
        binding.settingsButton.setOnClickListener {
            binding.settingsPanel.visibility =
                if (binding.settingsPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        binding.videoModeLabel.setOnClickListener { setMode(CaptureMode.VIDEO) }
        binding.photoModeLabel.setOnClickListener { setMode(CaptureMode.PHOTO) }
        binding.proModeLabel.setOnClickListener { setMode(CaptureMode.PRO) }
        binding.proIsoButton.setOnClickListener {
            isoIndex = (isoIndex + 1) % isoPresets.size
            updateLabels()
            applyManualControls()
        }
        binding.proShutterButton.setOnClickListener {
            shutterIndex = (shutterIndex + 1) % shutterPresets.size
            updateLabels()
            applyManualControls()
        }
        binding.proFocusButton.setOnClickListener {
            focusIndex = (focusIndex + 1) % focusPresets.size
            updateLabels()
            applyManualControls()
        }
        binding.focusRing.onExposureChanged = { f -> applyExposureFraction(f) }
        binding.zoomButton.setOnLongClickListener {
            showZoomPresets()
            true
        }
        zoomPresetButtons.forEach { (button, zoom) ->
            button.setOnClickListener {
                setZoom(zoom)
                binding.zoomPresets.visibility = View.GONE
            }
        }
        binding.galleryButton.setOnClickListener { startActivity(Intent(this, GalleryActivity::class.java)) }
        binding.modeButton.setOnClickListener {
            if (!canChangeSettings()) return@setOnClickListener
            FastMode.isFastOn = !FastMode.isFastOn
            updateLabels()
            bindCamera()
        }
        binding.qualityButton.setOnClickListener {
            if (!canChangeSettings()) return@setOnClickListener
            VideoQuality.next()
            updateLabels()
            bindCamera()
        }
        binding.sceneButton.setOnClickListener {
            if (!canChangeSettings()) return@setOnClickListener
            if (liveOn) {
                toast("Turn LIVE off to change SCENE")
                return@setOnClickListener
            }
            // Move to the next scene mode this phone actually supports.
            for (step in 1..sceneModes.size) {
                val candidate = (sceneIndex + step) % sceneModes.size
                if (isSceneAvailable(candidate)) {
                    sceneIndex = candidate
                    break
                }
            }
            updateLabels()
            bindCamera()
        }
        binding.flipButton.setOnClickListener {
            if (!canChangeSettings()) return@setOnClickListener
            useFrontCamera = !useFrontCamera
            zoomRatio = 1f
            useUltrawide = false
            updateLabels()
            bindCamera()
        }
        binding.portraitButton.setOnClickListener {
            if (!canChangeSettings()) return@setOnClickListener
            when {
                !portraitOn -> { portraitOn = true; colorPopOn = false }
                !colorPopOn -> colorPopOn = true
                else -> { portraitOn = false; colorPopOn = false }
            }
            updateLabels()
            bindCamera()
        }
        binding.liveButton.setOnClickListener {
            if (!canChangeSettings()) return@setOnClickListener
            if (!liveOn && !hasPermissions(Manifest.permission.RECORD_AUDIO)) {
                permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                return@setOnClickListener
            }
            if (!liveOn) {
                if (sceneIndex != 0) {
                    toast("Set SCENE to OFF before turning on LIVE")
                    return@setOnClickListener
                }
                val video = videoCapture
                if (video == null) {
                    toast("Live needs video; turn off HDR/NIGHT")
                    return@setOnClickListener
                }
                liveOn = true
                liveBuffer.start(video)
            } else {
                liveOn = false
                liveBuffer.stop()
            }
            updateLabels()
        }
        binding.lookButton.setOnClickListener {
            if (!canChangeSettings()) return@setOnClickListener
            lookOn = !lookOn
            updateLabels()
            bindCamera()
        }
        binding.zoomButton.setOnClickListener {
            // Step to the next preset above the current zoom, wrapping to the lowest.
            // Presets above the phone's maximum zoom are skipped.
            val current = displayZoom()
            val usable = zoomLevels.filter {
                (it < 1f && ultrawideId != null) || (it >= 1f && it <= mainMaxZoom + 0.01f)
            }
            val next = usable.firstOrNull { it > current + 0.01f } ?: usable.first()
            setZoom(next)
        }

        setMode(CaptureMode.PHOTO)
        updateLabels()

        if (hasPermissions(Manifest.permission.CAMERA)) {
            startCamera()
        } else {
            permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
        }
    }

    override fun onResume() {
        refreshGalleryThumb()
        super.onResume()
        binding.gridOverlay.start()
    }

    override fun onPause() {
        binding.gridOverlay.stop()
        super.onPause()
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            cameraProvider = provider
            ultrawideId = findUltrawideId(provider)

            // Only offer frame rates and qualities this phone's back camera reports.
            VideoQuality.restrictTo(CameraSelector.DEFAULT_BACK_CAMERA.filter(provider.availableCameraInfos).firstOrNull())

            val extFuture = ExtensionsManager.getInstanceAsync(this, provider)
            extFuture.addListener({
                extensionsManager = try { extFuture.get() } catch (e: Exception) { null }
                updateLabels()
                bindCamera()
            }, ContextCompat.getMainExecutor(this))
        }, ContextCompat.getMainExecutor(this))
    }

    private fun baseSelector(): CameraSelector = when {
        useFrontCamera -> CameraSelector.DEFAULT_FRONT_CAMERA
        useUltrawide -> ultraSelector() ?: CameraSelector.DEFAULT_BACK_CAMERA
        else -> CameraSelector.DEFAULT_BACK_CAMERA
    }

    /** Selects the back camera with the shortest focal length, if it is clearly wider than the main one. */
    private fun findUltrawideId(provider: ProcessCameraProvider): String? {
        fun focal(info: androidx.camera.core.CameraInfo): Float =
            Camera2CameraInfo.from(info).getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                ?.minOrNull() ?: Float.MAX_VALUE
        val backs = CameraSelector.DEFAULT_BACK_CAMERA.filter(provider.availableCameraInfos).sortedBy { focal(it) }
        if (backs.size < 2) return null
        val ultra = backs.first()
        val main = backs.last()
        if (focal(ultra) >= focal(main) * 0.8f) return null
        return Camera2CameraInfo.from(ultra).cameraId
    }

    private fun ultraSelector(): CameraSelector? {
        val id = ultrawideId ?: return null
        return CameraSelector.Builder()
            .addCameraFilter { infos -> infos.filter { Camera2CameraInfo.from(it).cameraId == id } }
            .build()
    }

    /** The zoom the user sees: 0.5 on the ultrawide lens, otherwise the main camera's zoom. */
    private fun displayZoom(): Float = if (useUltrawide) 0.5f else zoomRatio

    private fun isSceneAvailable(index: Int): Boolean {
        val mode = sceneModes[index]
        if (mode == ExtensionMode.NONE || mode == stackMode || mode == fuseMode) return true
        val mgr = extensionsManager ?: return false
        return mgr.isExtensionAvailable(baseSelector(), mode)
    }

    /** Full-resolution PRO photos are tried first; if the phone refuses that combo, fall back. */
    private fun bindCamera() {
        val provider = cameraProvider ?: return
        val wantHighRes = !FastMode.isFastOn && !portraitOn && !liveOn && sceneIndex == 0 && (!lookOn || hasLargeHeap())
        var error = bindWith(provider, highRes = wantHighRes)
        if (error != null && wantHighRes) error = bindWith(provider, highRes = false)
        if (error == null) return
        if (useUltrawide) {
            // The extra lens would not open: hide it and fall back to the main camera.
            ultrawideId = null
            useUltrawide = false
            zoomRatio = 1f
            bindCamera()
            return
        }
        toast("Camera setup failed: ${error.message}")
    }

    /** Returns null on success, or the exception that stopped the bind. */
    private fun bindWith(provider: ProcessCameraProvider, highRes: Boolean): Exception? {
        liveBuffer.stop()
        provider.unbindAll()

        val base = baseSelector()
        val mode = sceneModes[sceneIndex]
        val mgr = extensionsManager
        val extensionSelector =
            if (mode != ExtensionMode.NONE && mode != stackMode && mode != fuseMode && mgr != null && mgr.isExtensionAvailable(base, mode)) {
                mgr.getExtensionEnabledCameraSelector(base, mode)
            } else {
                null
            }
        val selector = extensionSelector ?: base
        val useVideo = extensionSelector == null

        val preview = Preview.Builder().build().also {
            it.setSurfaceProvider(binding.previewView.surfaceProvider)
        }

        val imageBuilder = ImageCapture.Builder().setCaptureMode(FastMode.captureMode())
        if (highRes) {
            imageBuilder.setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
                    .build()
            )
        }
        val photo = imageBuilder.build()
        imageCapture = photo

        val useCases = mutableListOf<UseCase>(preview, photo)
        if (useVideo) {
            val recorder = Recorder.Builder()
                .setQualitySelector(
                    QualitySelector.from(
                        VideoQuality.current,
                        FallbackStrategy.lowerQualityOrHigherThan(Quality.HD)
                    )
                )
                .build()
            val video = VideoCapture.Builder(recorder)
                .setTargetFrameRate(Range(VideoQuality.fps, VideoQuality.fps))
                .build()
            videoCapture = video
            useCases.add(video)
        } else {
            videoCapture = null
        }

        // PRO mode shows a live histogram from a small analysis stream.
        if (proMode) {
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setTargetResolution(Size(320, 240))
                .build()
            analysis.setAnalyzer(analysisExecutor, LumaHistogram { bins ->
                runOnUiThread { binding.histogramView.update(bins) }
            })
            useCases.add(analysis)
        }

        return try {
            camera = provider.bindToLifecycle(this, selector, *useCases.toTypedArray())
            camera?.cameraControl?.setZoomRatio(zoomRatio)
            if (!useUltrawide) {
                camera?.cameraInfo?.zoomState?.value?.let { mainMaxZoom = it.maxZoomRatio }
            }
            applyManualControls()
            if (liveOn) videoCapture?.let { liveBuffer.start(it) }
            null
        } catch (e: Exception) {
            e
        }
    }

    private fun setZoom(ratio: Float) {
        // Below 1x: switch to the ultrawide lens (if this phone has one). Above 1x: the main camera.
        val wantUltra = ratio < 0.99f && ultrawideId != null && !useFrontCamera
        if (wantUltra != useUltrawide) {
            useUltrawide = wantUltra
            zoomRatio = if (wantUltra) 1f else ratio.coerceAtLeast(1f)
            bindCamera()
            binding.zoomButton.text = zoomLabel(displayZoom())
            return
        }
        if (useUltrawide) return // the ultrawide lens has no digital zoom
        val cam = camera ?: return
        val state = cam.cameraInfo.zoomState.value
        val target = if (state != null) ratio.coerceIn(state.minZoomRatio, state.maxZoomRatio) else ratio
        zoomRatio = target
        cam.cameraControl.setZoomRatio(target)
        binding.zoomButton.text = zoomLabel(displayZoom())
    }

    // Above 2x there is no telephoto lens, so the phone crops digitally and detail drops.
    private fun zoomLabel(ratio: Float): String =
        if (ratio % 1f == 0f) "${ratio.toInt()}x" else String.format(java.util.Locale.US, "%.1fx", ratio)

    /** Double-tap: keep focus and exposure on this spot until another tap. */
    private fun trackAt(x: Float, y: Float) {
        if (camera == null) return
        trackingPoint = x to y
        justTracked = true
        handler.removeCallbacks(trackRunnable)
        handler.post(trackRunnable)
        binding.focusRing.fraction = 0.5f
        binding.focusRing.showAt(x, y)
        toast("Tracking: double-tap elsewhere to stop")
    }

    private fun focusAt(x: Float, y: Float) {
        val cam = camera ?: return
        trackingPoint = null
        handler.removeCallbacks(trackRunnable)
        binding.focusRing.fraction = 0.5f
        applyExposureFraction(0.5f)
        binding.focusRing.showAt(x, y)
        val point = binding.previewView.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(3, TimeUnit.SECONDS)
            .build()
        cam.cameraControl.startFocusAndMetering(action)
    }

    /** Slider fraction (0 darkest, 0.5 neutral, 1 brightest) to the phone's exposure compensation. */
    private fun applyExposureFraction(f: Float) {
        val cam = camera ?: return
        val range = cam.cameraInfo.exposureState.exposureCompensationRange
        val index = if (f >= 0.5f) {
            Math.round((f - 0.5f) * 2f * range.upper)
        } else {
            Math.round((0.5f - f) * 2f * range.lower)
        }
        cam.cameraControl.setExposureCompensationIndex(index)
    }

    /** Long-press the zoom circle: show the presets this phone supports, hide after a few seconds. */
    private fun showZoomPresets() {
        val yellow = Color.parseColor("#FFFFD60A")
        val current = displayZoom()
        zoomPresetButtons.forEach { (button, zoom) ->
            val available = if (zoom < 1f) ultrawideId != null else zoom <= mainMaxZoom + 0.01f
            button.visibility = if (available) View.VISIBLE else View.GONE
            button.setTextColor(if (abs(zoom - current) < 0.05f) yellow else Color.WHITE)
        }
        binding.zoomPresets.visibility = View.VISIBLE
        handler.removeCallbacks(hidePresetsRunnable)
        handler.postDelayed(hidePresetsRunnable, 4000L)
    }

    private fun setMode(newMode: CaptureMode) {
        if (activeRecording != null) return
        val wasPro = proMode
        videoMode = newMode == CaptureMode.VIDEO
        proMode = newMode == CaptureMode.PRO
        val yellow = Color.parseColor("#FFFFD60A")
        binding.videoModeLabel.setTextColor(if (videoMode) yellow else Color.WHITE)
        binding.photoModeLabel.setTextColor(if (newMode == CaptureMode.PHOTO) yellow else Color.WHITE)
        binding.proModeLabel.setTextColor(if (proMode) yellow else Color.WHITE)
        binding.proPanel.visibility = if (proMode) View.VISIBLE else View.GONE
        binding.histogramView.visibility = if (proMode) View.VISIBLE else View.GONE
        updateShutterLook()
        applyManualControls()
        if (wasPro != proMode) bindCamera() // the histogram stream is added or removed
    }

    /**
     * PRO mode: sends ISO, shutter speed and focus to the camera through Camera2 interop.
     * Values are clamped to what this phone's sensor supports. AUTO leaves that setting to the camera.
     */
    private fun applyManualControls() {
        val cam = camera ?: return
        val control = Camera2CameraControl.from(cam.cameraControl)
        if (!proMode) {
            control.clearCaptureRequestOptions()
            return
        }
        val info = Camera2CameraInfo.from(cam.cameraInfo)
        val isoRange = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val shutterRange = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val minFocus = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f

        val builder = CaptureRequestOptions.Builder()
        if (isoIndex != 0 || shutterIndex != 0) {
            // When one of ISO or shutter is manual, the AUTO one uses a sensible default.
            val iso = (if (isoIndex != 0) isoPresets[isoIndex] else 400).let { isoRange?.clamp(it) ?: it }
            val shutter = (if (shutterIndex != 0) shutterPresets[shutterIndex] else 16_666_667L)
                .let { shutterRange?.clamp(it) ?: it }
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            builder.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
            builder.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, shutter)
        } else {
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        }
        val awbAvailable = info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)?.toList()
            ?: listOf(CaptureRequest.CONTROL_AWB_MODE_AUTO)
        val wantedWb = wbModes[wbIndex]
        builder.setCaptureRequestOption(
            CaptureRequest.CONTROL_AWB_MODE,
            if (awbAvailable.contains(wantedWb)) wantedWb else CaptureRequest.CONTROL_AWB_MODE_AUTO
        )
        val focus = focusPresets[focusIndex]
        if (focus < 0f) {
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        } else {
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            builder.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, focus.coerceAtMost(minFocus))
        }
        control.setCaptureRequestOptions(builder.build())
    }

    /** Shutter looks like the iPhone's: white ring for photo, red dot for video, red square while recording. */
    private fun updateShutterLook() {
        binding.shutterButton.setBackgroundResource(
            when {
                recordingUi -> R.drawable.bg_shutter_stop
                videoMode -> R.drawable.bg_shutter_video
                else -> R.drawable.bg_shutter
            }
        )
    }

    /** Shutter tap: starts the countdown if a timer is set, otherwise shoots now. */
    private fun shutterPressed() {
        if (videoMode) {
            toggleRecording()
            return
        }
        val seconds = timerSeconds[timerIndex]
        if (seconds == 0) {
            fireShutter()
            return
        }
        if (countingDown) return
        countingDown = true
        var left = seconds
        binding.countdownText.visibility = View.VISIBLE
        val tick = object : Runnable {
            override fun run() {
                if (left == 0) {
                    binding.countdownText.visibility = View.GONE
                    countingDown = false
                    fireShutter()
                } else {
                    binding.countdownText.text = left.toString()
                    left--
                    handler.postDelayed(this, 1000L)
                }
            }
        }
        tick.run()
    }

    /** Takes one shot in whichever mode is on. */
    private fun fireShutter() {
        if (useFrontCamera && screenFlashOn) {
            // Screen flash: a white screen lights the face, then the shot is taken.
            binding.flashOverlay.visibility = View.VISIBLE
            handler.postDelayed({
                shootNow()
                handler.postDelayed({ binding.flashOverlay.visibility = View.GONE }, 350L)
            }, 300L)
            return
        }
        shootNow()
    }

    private fun shootNow() {
        val selfieSmooth = useFrontCamera && skinOn
        when {
            sceneModes[sceneIndex] == stackMode -> takeStackedPhoto()
            sceneModes[sceneIndex] == fuseMode -> takeFusedPhoto()
            liveOn -> takeLivePhoto()
            portraitOn || lookOn || selfieSmooth || styleIndex != PhotoStyle.STANDARD -> takeProcessedPhoto()
            else -> takePhoto()
        }
    }

    /** Holding the shutter for half a second starts a burst; releasing stops it. */
    private fun burstTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> handler.postDelayed(startBurstRunnable, 500L)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(startBurstRunnable)
                if (burstOn) {
                    burstOn = false
                    handler.removeCallbacks(burstRunnable)
                    toast("Burst saved")
                    return true // the burst ended: don't also take a single photo on release
                }
            }
        }
        return false
    }

    private fun takePhoto(showToast: Boolean = true) {
        val capture = imageCapture ?: return
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "IMG_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MotoCam")
            }
        }
        val output = ImageCapture.OutputFileOptions.Builder(
            contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
        ).build()

        capture.takePicture(output, ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(results: ImageCapture.OutputFileResults) {
                if (showToast) toast("Photo saved (${FastMode.label()})")
            }

            override fun onError(exc: ImageCaptureException) {
                if (showToast) toast("Photo failed: ${exc.message}")
            }
        })
    }

    /** PORT or LOOK on: capture in memory, then apply the effects on a worker thread and save. */
    private fun takeProcessedPhoto() {
        val capture = imageCapture ?: return
        capture.takePicture(ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                processorExecutor.execute {
                    val raw = image.toBitmap()
                    val rotation = image.imageInfo.rotationDegrees
                    image.close()
                    finishPhoto(rotate(raw, rotation), "Photo saved")
                }
            }

            override fun onError(exception: ImageCaptureException) {
                toast("Photo failed: ${exception.message}")
            }
        })
    }

    /** Runs on a worker thread: applies PORT/POP and LOOK (whichever are on), then saves. */
    private fun finishPhoto(bitmap: Bitmap, message: String) {
        applyEffects(bitmap, message) { out, msg -> saveBitmap(out, msg) }
    }

    /**
     * Runs on a worker thread. Applies PORT or POP (if on), then LOOK (if on), and calls onDone
     * with the result and a message. Every capture path goes through here, so effects combine.
     */
    private fun applyEffects(input: Bitmap, baseMessage: String, finalDone: (Bitmap, String) -> Unit) {
        // Photographic style is applied last, after LOOK and PORT/POP.
        val onDone: (Bitmap, String) -> Unit = { img, msg -> finalDone(PhotoStyle.apply(img, styleIndex), msg) }
        val bitmap = if (useFrontCamera && skinOn) SkinSmooth.apply(input) else input
        fun finishLook(img: Bitmap, msg: String) {
            if (!lookOn) {
                onDone(img, msg)
                return
            }
            runOnUiThread { toast("Processing...") }
            onDone(lookImage(img), "$msg, with look")
        }
        if (!portraitOn) {
            finishLook(bitmap, baseMessage)
            return
        }
        val mode = if (colorPopOn) PortraitProcessor.Mode.COLOR_POP else PortraitProcessor.Mode.BLUR
        val saved = if (colorPopOn) "Color pop photo" else "Portrait photo"
        PortraitProcessor.apply(bitmap, processorExecutor, mode) { result, applied ->
            finishLook(result, if (applied) saved else "Saved without effect (no person found)")
        }
    }

    /** LOOK at full resolution when the phone has the memory, otherwise at 12MP. */
    private fun lookImage(img: Bitmap): Bitmap {
        val maxPixels = if (hasLargeHeap()) Long.MAX_VALUE else 12_000_000L
        return try {
            ImageLook.apply(img, maxPixels)
        } catch (e: OutOfMemoryError) {
            System.gc()
            ImageLook.apply(img, 12_000_000L)
        }
    }

    private fun writeJpeg(uri: Uri, bitmap: Bitmap) {
        contentResolver.openOutputStream(uri, "wt")?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    }

    /** True when the app is allowed a large heap (see largeHeap in the manifest). */
    private fun hasLargeHeap(): Boolean {
        val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        return am.largeMemoryClass >= 512
    }

    /** FUSE: a normal and an underexposed frame, merged so clipped highlights come back. */
    private fun takeFusedPhoto() {
        val capture = imageCapture ?: return
        val cam = camera ?: return
        if (stackBusy) return
        val exposure = cam.cameraInfo.exposureState
        val range = exposure.exposureCompensationRange
        val step = exposure.exposureCompensationStep.toFloat()
        val underIndex = if (step > 0f) Math.round(-2f / step).coerceIn(range.lower, range.upper) else 0
        if (underIndex >= 0) {
            toast("This phone can't bracket exposure")
            return
        }
        stackBusy = true
        stackFrames.clear()
        toast("Hold still: 2 exposures")
        captureExposureFrame(capture, cam, listOf(0, underIndex), 0)
    }

    private fun captureExposureFrame(capture: ImageCapture, cam: Camera, indices: List<Int>, pos: Int) {
        cam.cameraControl.setExposureCompensationIndex(indices[pos])
        // Give the sensor a moment to apply the new exposure before shooting.
        handler.postDelayed({
            capture.takePicture(ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    processorExecutor.execute {
                        val raw = image.toBitmap()
                        val rotation = image.imageInfo.rotationDegrees
                        image.close()
                        val upright = rotate(raw, rotation)
                        stackFrames.add(Bitmap.createScaledBitmap(upright, upright.width / 2, upright.height / 2, true))
                        if (pos + 1 < indices.size) {
                            runOnUiThread { captureExposureFrame(capture, cam, indices, pos + 1) }
                        } else {
                            runOnUiThread { cam.cameraControl.setExposureCompensationIndex(0) }
                            val fused = StackMerge.fuse(stackFrames[0], stackFrames[1])
                            stackFrames.clear()
                            stackBusy = false
                            finishPhoto(fused, "Fused photo saved")
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    stackFrames.clear()
                    stackBusy = false
                    runOnUiThread {
                        cam.cameraControl.setExposureCompensationIndex(0)
                        toast("Exposure capture failed: ${exception.message}")
                    }
                }
            })
        }, 350L)
    }

    /** STACK: take a burst, align and average it on a worker thread, then save. */
    private fun takeStackedPhoto() {
        val capture = imageCapture ?: return
        if (stackBusy) return
        stackBusy = true
        stackFrames.clear()
        toast("Hold still: taking $stackFrameCount frames")
        captureStackFrame(capture, stackFrameCount)
    }

    private fun captureStackFrame(capture: ImageCapture, remaining: Int) {
        capture.takePicture(ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                processorExecutor.execute {
                    val raw = image.toBitmap()
                    val rotation = image.imageInfo.rotationDegrees
                    image.close()
                    val upright = rotate(raw, rotation)
                    // Half resolution keeps memory and alignment time reasonable.
                    stackFrames.add(Bitmap.createScaledBitmap(upright, upright.width / 2, upright.height / 2, true))
                    if (remaining > 1) {
                        runOnUiThread { captureStackFrame(capture, remaining - 1) }
                    } else {
                        val merged = StackMerge.merge(stackFrames)
                        stackFrames.clear()
                        stackBusy = false
                        finishPhoto(merged, "Stacked photo saved")
                    }
                }
            }

            override fun onError(exception: ImageCaptureException) {
                stackFrames.clear()
                stackBusy = false
                runOnUiThread { toast("Burst failed: ${exception.message}") }
            }
        })
    }

    private fun rotate(bitmap: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return bitmap
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    /** Runs on a worker thread. */
    private fun saveBitmap(bitmap: Bitmap, message: String) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "MOTO_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MotoCam")
            }
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) {
            runOnUiThread { toast("Could not save photo") }
            return
        }
        contentResolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        runOnUiThread { toast(message) }
    }

    private fun toggleRecording() {
        if (liveOn) {
            toast("Turn LIVE off to record video")
            return
        }
        activeRecording?.let {
            it.stop()
            return
        }
        if (!hasPermissions(Manifest.permission.RECORD_AUDIO)) {
            permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
            return
        }
        val vc = videoCapture
        if (vc == null) {
            toast("Video is off in HDR/NIGHT mode")
            return
        }

        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "VID_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/MotoCam")
            }
        }
        val options = MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(values)
            .build()

        activeRecording = vc.output
            .prepareRecording(this, options)
            .withAudioEnabled()
            .start(ContextCompat.getMainExecutor(this)) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> {
                        recordingUi = true
                        updateShutterLook()
                    }
                    is VideoRecordEvent.Finalize -> {
                        recordingUi = false
                        updateShutterLook()
                        activeRecording = null
                        if (event.hasError()) {
                            toast("Recording error: ${event.error}")
                        } else {
                            toast("Video saved (${VideoQuality.label()})")
                        }
                    }
                }
            }
    }

    /**
     * LIVE: the clip comes from the rolling buffer (about 1.5 s before and 1.5 s after the press).
     * The still is taken at the press with PORT/POP/LOOK applied. When the clip is ready, its
     * sharpest frame replaces the still, with the same effects.
     */
    private fun takeLivePhoto() {
        val capture = imageCapture ?: return
        if (!liveBuffer.isRunning()) {
            toast("Live is not ready yet; try again in a moment")
            return
        }
        val press = System.currentTimeMillis()
        val stamp = press
        val stillUri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, imageValues("LIVE_$stamp.jpg"))
        if (stillUri == null) {
            toast("Could not save live photo")
            return
        }
        val stillRef = AtomicReference<Uri?>(stillUri)
        val clipFile = AtomicReference<File?>(null)
        val pending = AtomicInteger(2)

        capture.takePicture(ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                processorExecutor.execute {
                    val raw = image.toBitmap()
                    val rotation = image.imageInfo.rotationDegrees
                    image.close()
                    applyEffects(rotate(raw, rotation), "Live still") { out, _ ->
                        writeJpeg(stillUri, out)
                        if (pending.decrementAndGet() == 0) finishLive(stamp, stillRef.get(), clipFile.get())
                    }
                }
            }

            override fun onError(exception: ImageCaptureException) {
                toast("Live still failed: ${exception.message}")
                stillRef.set(null)
                contentResolver.delete(stillUri, null, null)
                if (pending.decrementAndGet() == 0) finishLive(stamp, null, clipFile.get())
            }
        })

        liveBuffer.exportClip(press) { file ->
            clipFile.set(file)
            if (pending.decrementAndGet() == 0) finishLive(stamp, stillRef.get(), file)
        }
    }

    /** Worker thread: swaps in the clip's sharpest frame as the still (with the same effects), then saves the clip. */
    private fun finishLive(stamp: Long, stillUri: Uri?, clip: File?) {
        processorExecutor.execute {
            if (clip == null) {
                runOnUiThread { toast("Live clip was not captured; still saved") }
                return@execute
            }
            val best = if (stillUri != null) BestFrame.pick(clip.absolutePath) else null
            if (best != null && stillUri != null) {
                applyEffects(best, "Live still") { out, _ ->
                    writeJpeg(stillUri, out)
                    saveLiveClip(stamp, clip)
                }
            } else {
                saveLiveClip(stamp, clip)
            }
        }
    }

    private fun saveLiveClip(stamp: Long, clip: File) {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "LIVE_$stamp.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/MotoCam")
            }
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            contentResolver.openOutputStream(uri)?.use { out ->
                clip.inputStream().use { it.copyTo(out) }
            }
        }
        clip.delete()
        runOnUiThread { toast("Live photo saved") }
    }

    private fun imageValues(name: String): ContentValues = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MotoCam")
        }
    }

    private fun canChangeSettings(): Boolean {
        if (activeRecording != null) {
            toast("Stop recording first")
            return false
        }
        if (stackBusy) {
            toast("Wait for the stack to finish")
            return false
        }
        return true
    }

    private fun updateLabels() {
        binding.modeButton.text = FastMode.label()
        binding.qualityButton.text = VideoQuality.label()
        binding.sceneButton.isSelected = sceneIndex != 0
        binding.portraitButton.isSelected = portraitOn
        binding.portraitButton.setImageResource(if (colorPopOn) R.drawable.ic_pop else R.drawable.ic_portrait)
        binding.lookButton.isSelected = lookOn
        binding.liveButton.isSelected = liveOn
        binding.skinButton.text = if (skinOn) "SKIN ON" else "SKIN OFF"
        binding.flashButton.text = if (screenFlashOn) "FLASH ON" else "FLASH OFF"
        binding.flashButton.visibility = if (useFrontCamera) View.VISIBLE else View.GONE
        binding.proIsoButton.text = "ISO " + (if (isoIndex == 0) "AUTO" else isoPresets[isoIndex].toString())
        binding.proShutterButton.text = if (shutterIndex == 0) "SHUTTER AUTO" else shutterLabels[shutterIndex]
        binding.proFocusButton.text = "FOCUS " + focusLabels[focusIndex]
        binding.proWbButton.text = "WB " + wbLabels[wbIndex]
        binding.styleButton.text = PhotoStyle.labels[styleIndex]
        binding.timerButton.text = if (timerSeconds[timerIndex] == 0) "TIMER OFF" else "${timerSeconds[timerIndex]}s"
        binding.zoomButton.text = zoomLabel(displayZoom())
    }

    /** Shows the newest saved photo in the gallery button, like the iPhone's last-photo thumbnail. */
    private fun refreshGalleryThumb() {
        Thread {
            val bmp = try {
                MotoMedia.list(this).firstOrNull()?.let { MotoMedia.decodeSampled(this, it.uri, 160) }
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (bmp != null) binding.galleryButton.setImageBitmap(bmp)
                else binding.galleryButton.setImageResource(R.drawable.ic_gallery)
            }
        }.start()
    }

    private fun hasPermissions(vararg permissions: String): Boolean =
        permissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
