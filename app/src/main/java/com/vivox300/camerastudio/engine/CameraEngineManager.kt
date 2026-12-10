package com.vivox300.camerastudio.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.exifinterface.media.ExifInterface
import com.vivox300.camerastudio.model.CameraHardwareCapabilities
import com.vivox300.camerastudio.model.CameraMode
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.util.Collections
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max

/**
 * Hardware-Adaptive Camera2 Controller for Android 12+ (Moto G31 & all modern devices).
 * - Full Pinch-to-Zoom & Preset Zoom (`CaptureRequest.CONTROL_ZOOM_RATIO`) across live preview & burst capture.
 * - Modern `SessionConfiguration` API + center-crop TextureView aspect transform.
 * - Tap-to-Focus (`CONTROL_AF_REGIONS`) + explicit `JPEG_ORIENTATION` + ExifInterface auto-orientation.
 */
class CameraEngineManager(private val context: Context) {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSurfaceTexture: SurfaceTexture? = null
    private var previewSurface: Surface? = null
    private var activeCapabilities = CameraHardwareCapabilities()
    private var activeFpsRange: Range<Int>? = null
    private var activeSensorOrientation: Int = 90
    private var activeSensorArrayRect: Rect? = null
    private var currentPreviewSize: Size = Size(1280, 960)
    private var currentZoomRatio: Float = 1.0f

    fun startBackgroundThread() {
        if (backgroundThread != null) return
        val thread = HandlerThread("VivoX300Camera2Thread").apply { start() }
        backgroundThread = thread
        backgroundHandler = Handler(thread.looper)
    }

    fun stopBackgroundThread() {
        closeCamera()
        backgroundThread?.quitSafely()
        try {
            backgroundThread?.join()
        } catch (_: InterruptedException) {
        }
        backgroundThread = null
        backgroundHandler = null
    }

    fun selectCameraId(preferFront: Boolean): String? {
        val targetFacing = if (preferFront) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        return try {
            cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.LENS_FACING) == targetFacing
            } ?: cameraManager.cameraIdList.firstOrNull()
        } catch (_: CameraAccessException) {
            null
        }
    }

    fun readHardwareCapabilities(preferFront: Boolean): CameraHardwareCapabilities {
        val cameraId = selectCameraId(preferFront) ?: return CameraHardwareCapabilities()
        return try {
            val chars = cameraManager.getCameraCharacteristics(cameraId)
            val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            val expRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            val evRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            val zoomRange = chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
            val hasManual = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)

            val minZ = (zoomRange?.lower ?: 1.0f).coerceAtLeast(0.5f)
            val maxZ = (zoomRange?.upper ?: 6.0f).coerceIn(2.0f, 8.0f)

            CameraHardwareCapabilities(
                minIso = (isoRange?.lower ?: 100).coerceAtLeast(50),
                maxIso = (isoRange?.upper ?: 3200).coerceIn(400, 12800),
                minExposureMs = ((expRange?.lower ?: 250_000L) / 1_000_000f).coerceAtLeast(0.25f),
                maxExposureMs = ((expRange?.upper ?: 1_500_000_000L) / 1_000_000f).coerceIn(100f, 8000f),
                minEvStep = evRange?.lower ?: -6,
                maxEvStep = evRange?.upper ?: 6,
                minZoomRatio = minZ,
                maxZoomRatio = maxZ,
                supportsManualSensor = hasManual
            ).also { activeCapabilities = it }
        } catch (_: Exception) {
            CameraHardwareCapabilities()
        }
    }

    fun applyPreviewAspectTransform(textureView: TextureView, viewWidth: Int, viewHeight: Int) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        val bufferW = currentPreviewSize.width.toFloat()
        val bufferH = currentPreviewSize.height.toFloat()
        if (bufferW <= 0f || bufferH <= 0f) return

        val orientedW = if (activeSensorOrientation == 90 || activeSensorOrientation == 270) bufferH else bufferW
        val orientedH = if (activeSensorOrientation == 90 || activeSensorOrientation == 270) bufferW else bufferH

        val viewRatio = viewWidth.toFloat() / viewHeight.toFloat()
        val previewRatio = orientedW / orientedH

        var scaleX = 1f
        var scaleY = 1f
        if (previewRatio > viewRatio) {
            scaleX = previewRatio / viewRatio
        } else {
            scaleY = viewRatio / previewRatio
        }

        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f)
        textureView.post {
            textureView.setTransform(matrix)
        }
    }

    @SuppressLint("MissingPermission")
    fun openCameraAndPreview(
        surfaceTexture: SurfaceTexture,
        preferFront: Boolean,
        mode: CameraMode,
        astroModeEnabled: Boolean,
        zoomRatio: Float,
        onPreviewSizeReady: (Size) -> Unit = {},
        onCapabilitiesReady: (CameraHardwareCapabilities) -> Unit,
        onError: (String) -> Unit
    ) {
        previewSurfaceTexture = surfaceTexture
        val cameraId = selectCameraId(preferFront)
        val caps = readHardwareCapabilities(preferFront)
        currentZoomRatio = zoomRatio.coerceIn(caps.minZoomRatio, caps.maxZoomRatio)
        onCapabilitiesReady(caps)

        if (cameraId == null) {
            onError("No camera device found; using studio preview")
            return
        }

        val handler = backgroundHandler ?: return
        closeCamera()

        try {
            val chars = cameraManager.getCameraCharacteristics(cameraId)
            activeSensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            activeSensorArrayRect = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)

            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val previewChoices = map?.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()
            val previewSize = previewChoices
                .filter { it.width in 640..1920 && it.height in 480..1080 }
                .minByOrNull { abs((it.width.toFloat() / it.height.toFloat()) - (4f / 3f)) }
                ?: Size(1280, 960)
            currentPreviewSize = previewSize
            onPreviewSizeReady(previewSize)

            val fpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            activeFpsRange = fpsRanges?.firstOrNull { it.upper == 30 && it.lower >= 15 }
                ?: fpsRanges?.lastOrNull()

            val captureChoices = map?.getOutputSizes(ImageFormat.JPEG) ?: emptyArray()
            val captureSize = captureChoices
                .filter { it.width in 1280..4096 }
                .maxByOrNull { it.width * it.height }
                ?: captureChoices.firstOrNull()
                ?: Size(1920, 1080)

            imageReader = ImageReader.newInstance(
                captureSize.width,
                captureSize.height,
                ImageFormat.JPEG,
                8
            )

            cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    cameraDevice = device
                    createSession(device, previewSize, mode, astroModeEnabled, onError)
                }

                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    cameraDevice = null
                }

                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    cameraDevice = null
                    onError("Camera2 error code: $error")
                }
            }, handler)
        } catch (e: Exception) {
            onError(e.message ?: "Unable to open camera")
        }
    }

    private fun createSession(
        device: CameraDevice,
        previewSize: Size,
        mode: CameraMode,
        astroModeEnabled: Boolean,
        onError: (String) -> Unit
    ) {
        val tex = previewSurfaceTexture ?: return
        val reader = imageReader ?: return
        val handler = backgroundHandler ?: return

        tex.setDefaultBufferSize(previewSize.width, previewSize.height)
        previewSurface?.release()
        val activeSurface = Surface(tex)
        previewSurface = activeSurface
        val readerSurface = reader.surface

        try {
            val outputs = listOf(
                OutputConfiguration(activeSurface),
                OutputConfiguration(readerSurface)
            )
            val executor = Executor { command -> handler.post(command) }
            val sessionConfig = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outputs,
                executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        captureSession = session
                        applyPreviewRequest(
                            mode = mode,
                            astroModeEnabled = astroModeEnabled,
                            zoomRatio = currentZoomRatio,
                            onError = onError
                        )
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        onError("Failed to configure camera session")
                    }
                }
            )
            device.createCaptureSession(sessionConfig)
        } catch (e: Exception) {
            onError(e.message ?: "Session creation failed")
        }
    }

    fun applyPreviewRequest(
        mode: CameraMode,
        astroModeEnabled: Boolean,
        zoomRatio: Float = currentZoomRatio,
        onError: (String) -> Unit = {}
    ) {
        currentZoomRatio = zoomRatio.coerceIn(activeCapabilities.minZoomRatio, activeCapabilities.maxZoomRatio)
        val session = captureSession ?: return
        val device = cameraDevice ?: return
        val activeSurface = previewSurface ?: return
        val handler = backgroundHandler ?: return

        try {
            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(activeSurface)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_ZOOM_RATIO, currentZoomRatio)
                if (mode == CameraMode.NIGHT && astroModeEnabled) {
                    val boostEv = (activeCapabilities.maxEvStep / 2).coerceIn(0, activeCapabilities.maxEvStep)
                    set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, boostEv)
                } else {
                    set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, 0)
                }
                activeFpsRange?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            }
            session.setRepeatingRequest(builder.build(), null, handler)
        } catch (e: Exception) {
            onError(e.message ?: "Failed to update camera request")
        }
    }

    fun triggerTapFocus(normX: Float, normY: Float, mode: CameraMode, astroModeEnabled: Boolean) {
        val session = captureSession ?: return
        val device = cameraDevice ?: return
        val activeSurface = previewSurface ?: return
        val sensorRect = activeSensorArrayRect ?: return
        val handler = backgroundHandler ?: return

        try {
            val sensorX = ((normY.coerceIn(0f, 1f)) * sensorRect.width()).toInt()
            val sensorY = (((1f - normX).coerceIn(0f, 1f)) * sensorRect.height()).toInt()
            val halfW = sensorRect.width() / 12
            val halfH = sensorRect.height() / 12

            val focusRect = Rect(
                (sensorX - halfW).coerceIn(0, sensorRect.width()),
                (sensorY - halfH).coerceIn(0, sensorRect.height()),
                (sensorX + halfW).coerceIn(0, sensorRect.width()),
                (sensorY + halfH).coerceIn(0, sensorRect.height())
            )
            val meteringArea = arrayOf(MeteringRectangle(focusRect, MeteringRectangle.METERING_WEIGHT_MAX))

            val triggerBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(activeSurface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                set(CaptureRequest.CONTROL_AF_REGIONS, meteringArea)
                set(CaptureRequest.CONTROL_AE_REGIONS, meteringArea)
                set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                set(CaptureRequest.CONTROL_ZOOM_RATIO, currentZoomRatio)
                activeFpsRange?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            }
            session.capture(triggerBuilder.build(), null, handler)

            handler.postDelayed({
                applyPreviewRequest(mode = mode, astroModeEnabled = astroModeEnabled, zoomRatio = currentZoomRatio)
            }, 2500L)
        } catch (_: Exception) {
        }
    }

    fun captureBurstBitmaps(
        mode: CameraMode,
        hdrEnabled: Boolean,
        astroModeEnabled: Boolean,
        zoomRatio: Float = currentZoomRatio,
        onCaptured: (List<Bitmap>) -> Unit
    ) {
        val activeZoom = zoomRatio.coerceIn(activeCapabilities.minZoomRatio, activeCapabilities.maxZoomRatio)
        val reader = imageReader
        val session = captureSession
        val device = cameraDevice
        val handler = backgroundHandler

        val targetCount = when {
            mode == CameraMode.NIGHT && astroModeEnabled -> 6
            mode == CameraMode.NIGHT -> 5
            mode == CameraMode.PHOTO && hdrEnabled -> 3
            else -> 1
        }

        if (reader == null || session == null || device == null || handler == null) {
            onCaptured(listOf(createSyntheticCaptureBitmap(mode, astroModeEnabled)))
            return
        }

        val collected = Collections.synchronizedList(ArrayList<Bitmap>(targetCount))
        val delivered = AtomicBoolean(false)

        fun finishIfReady(force: Boolean = false) {
            if ((collected.size >= targetCount || force) && delivered.compareAndSet(false, true)) {
                reader.setOnImageAvailableListener(null, null)
                val result = if (collected.isEmpty()) {
                    listOf(createSyntheticCaptureBitmap(mode, astroModeEnabled))
                } else {
                    ArrayList(collected)
                }
                onCaptured(result)
            }
        }

        try {
            reader.setOnImageAvailableListener({ imgReader ->
                val image = imgReader.acquireNextImage() ?: return@setOnImageAvailableListener
                try {
                    val buffer: ByteBuffer = image.planes[0].buffer
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    decodeAndOrientBitmap(bytes)?.let { bmp ->
                        collected.add(bmp)
                    }
                } finally {
                    image.close()
                }
                finishIfReady(force = false)
            }, handler)

            val requests = ArrayList<CaptureRequest>(targetCount)
            val evBrackets = when (targetCount) {
                3 -> listOf(
                    activeCapabilities.minEvStep / 2,
                    0,
                    activeCapabilities.maxEvStep / 2
                )
                5 -> listOf(0, 0, 1, 1, 2)
                6 -> listOf(1, 1, 2, 2, 3, 3)
                else -> listOf(0)
            }

            val jpegOrientation = activeSensorOrientation

            for (i in 0 until targetCount) {
                val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(reader.surface)
                    set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation)
                    set(CaptureRequest.CONTROL_ZOOM_RATIO, activeZoom)
                    set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)

                    if (mode == CameraMode.NIGHT && astroModeEnabled && activeCapabilities.supportsManualSensor) {
                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                        val astroIso = 1200.coerceIn(activeCapabilities.minIso, activeCapabilities.maxIso)
                        val astroExpMs = 1200f.coerceIn(activeCapabilities.minExposureMs, activeCapabilities.maxExposureMs)
                        set(CaptureRequest.SENSOR_SENSITIVITY, astroIso)
                        set(CaptureRequest.SENSOR_EXPOSURE_TIME, (astroExpMs * 1_000_000f).toLong())
                    } else {
                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                        val ev = evBrackets[i].coerceIn(activeCapabilities.minEvStep, activeCapabilities.maxEvStep)
                        set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, ev)
                    }
                }
                requests.add(builder.build())
            }

            if (requests.size == 1) {
                session.capture(requests[0], null, handler)
            } else {
                session.captureBurst(requests, null, handler)
            }

            val timeoutMs = if (mode == CameraMode.NIGHT && astroModeEnabled) 9500L else 5500L
            handler.postDelayed({ finishIfReady(force = true) }, timeoutMs)
        } catch (_: Exception) {
            finishIfReady(force = true)
        }
    }

    private fun decodeAndOrientBitmap(bytes: ByteArray): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        val maxDim = max(boundsOpts.outWidth, boundsOpts.outHeight)
        var sampleSize = 1
        // Higher resolution capture ceiling (3264px) for sharper final output
        while (maxDim / sampleSize > 3264) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null

        val orientation = try {
            val exif = ExifInterface(ByteArrayInputStream(bytes))
            exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> {
                if (raw.width > raw.height && (activeSensorOrientation == 90 || activeSensorOrientation == 270)) {
                    matrix.postRotate(activeSensorOrientation.toFloat())
                } else {
                    return raw
                }
            }
        }

        val oriented = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (oriented !== raw && !raw.isRecycled) raw.recycle()
        return oriented
    }

    private fun createSyntheticCaptureBitmap(mode: CameraMode, astroModeEnabled: Boolean): Bitmap {
        val w = 1080
        val h = 1440
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        for (y in 0 until h) {
            val t = y.toFloat() / h
            val r = (24 + t * 36).toInt().coerceIn(0, 255)
            val g = (34 + t * 50).toInt().coerceIn(0, 255)
            val b = (58 + t * 68).toInt().coerceIn(0, 255)
            canvas.drawLine(0f, y.toFloat(), w.toFloat(), y.toFloat(), Paint().apply {
                color = Color.rgb(r, g, b)
            })
        }

        val bokehPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(175, 255, 214, 130)
        }
        canvas.drawCircle(w * 0.22f, h * 0.28f, 54f, bokehPaint)
        canvas.drawCircle(w * 0.80f, h * 0.24f, 68f, bokehPaint)
        canvas.drawCircle(w * 0.75f, h * 0.62f, 44f, bokehPaint)

        val subjectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(225, 178, 148)
        }
        canvas.drawCircle(w * 0.5f, h * 0.36f, 130f, subjectPaint)
        canvas.drawRect(
            Rect((w * 0.32f).toInt(), (h * 0.48f).toInt(), (w * 0.68f).toInt(), (h * 0.85f).toInt()),
            subjectPaint
        )

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 32f
        }
        val tag = if (mode == CameraMode.NIGHT && astroModeEnabled) "Night Astro" else mode.label
        canvas.drawText(tag, 36f, 68f, textPaint)
        return bmp
    }

    fun closeCamera() {
        try { captureSession?.close() } catch (_: Exception) {}
        captureSession = null
        try { cameraDevice?.close() } catch (_: Exception) {}
        cameraDevice = null
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        try { previewSurface?.release() } catch (_: Exception) {}
        previewSurface = null
    }
}
