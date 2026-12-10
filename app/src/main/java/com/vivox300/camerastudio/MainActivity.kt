package com.vivox300.camerastudio

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.MediaStore
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.vivox300.camerastudio.engine.CameraEngineManager
import com.vivox300.camerastudio.model.CameraUiState
import com.vivox300.camerastudio.model.CaptureJobConfig
import com.vivox300.camerastudio.service.CameraProcessingService
import com.vivox300.camerastudio.ui.VivoX300CameraScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var cameraEngine: CameraEngineManager
    private var processingService: CameraProcessingService? = null
    private var isServiceBound = false
    private var boundTextureView: TextureView? = null
    private var pendingSurfaceTexture: SurfaceTexture? = null
    private var lastSurfaceWidth: Int = 0
    private var lastSurfaceHeight: Int = 0

    private val uiStateFlow = MutableStateFlow(CameraUiState())

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        pendingSurfaceTexture?.let { tex -> openCameraWithState(tex) }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? CameraProcessingService.LocalBinder ?: return
            val svc = binder.getService()
            processingService = svc
            isServiceBound = true

            lifecycleScope.launch {
                svc.progressPercent.collectLatest { pct ->
                    uiStateFlow.update { it.copy(processingPercent = pct) }
                }
            }
            lifecycleScope.launch {
                svc.stageLabel.collectLatest { label ->
                    uiStateFlow.update { it.copy(processingStageText = label) }
                }
            }
            lifecycleScope.launch {
                svc.isBusy.collectLatest { busy ->
                    uiStateFlow.update { it.copy(isShutterLocked = busy) }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            processingService = null
            isServiceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        cameraEngine = CameraEngineManager(this)
        cameraEngine.startBackgroundThread()

        val serviceIntent = Intent(this, CameraProcessingService::class.java)
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)

        requestNeededPermissions()

        setContent {
            val state by uiStateFlow.collectAsState()
            VivoX300CameraScreen(
                uiState = state,
                onTextureViewBound = { tv ->
                    boundTextureView = tv
                },
                onSurfaceReady = { tex, w, h ->
                    pendingSurfaceTexture = tex
                    lastSurfaceWidth = w
                    lastSurfaceHeight = h
                    if (hasCameraPermission()) {
                        openCameraWithState(tex)
                    }
                },
                onSurfaceSizeChanged = { w, h ->
                    lastSurfaceWidth = w
                    lastSurfaceHeight = h
                    boundTextureView?.let { tv ->
                        cameraEngine.applyPreviewAspectTransform(tv, w, h)
                    }
                },
                onTapToFocus = { normX, normY ->
                    val curr = uiStateFlow.value
                    cameraEngine.triggerTapFocus(normX, normY, curr.selectedMode, curr.astroModeEnabled)
                },
                onZoomChange = { newZoom ->
                    val curr = uiStateFlow.value
                    val clamped = newZoom.coerceIn(
                        curr.hardwareCaps.minZoomRatio,
                        curr.hardwareCaps.maxZoomRatio
                    )
                    uiStateFlow.update { it.copy(zoomRatio = clamped) }
                    cameraEngine.applyPreviewRequest(
                        mode = curr.selectedMode,
                        astroModeEnabled = curr.astroModeEnabled,
                        zoomRatio = clamped
                    )
                },
                onSelectMode = { newMode ->
                    uiStateFlow.update {
                        it.copy(
                            selectedMode = newMode,
                            statusMessage = "${newMode.label} Mode"
                        )
                    }
                    cameraEngine.applyPreviewRequest(
                        mode = newMode,
                        astroModeEnabled = uiStateFlow.value.astroModeEnabled,
                        zoomRatio = uiStateFlow.value.zoomRatio
                    )
                },
                onSelectPhotoLut = { lut ->
                    uiStateFlow.update {
                        it.copy(
                            photoLut = lut,
                            statusMessage = "3D LUT: ${lut.displayName}"
                        )
                    }
                },
                onChangePhotoLutStrength = { str ->
                    uiStateFlow.update { it.copy(photoLutStrength = str) }
                },
                onSelectPortraitBokehStyle = { style ->
                    uiStateFlow.update {
                        it.copy(
                            portraitBokehStyle = style,
                            statusMessage = style.displayName
                        )
                    }
                },
                onSelectPortraitTab = { tab ->
                    uiStateFlow.update { it.copy(activePortraitTab = tab) }
                },
                onChangeBlurStrength = { v ->
                    uiStateFlow.update { it.copy(blurStrength = v) }
                },
                onChangeBokehStrength = { v ->
                    uiStateFlow.update { it.copy(bokehStrength = v) }
                },
                onChangeEffectStrength = { v ->
                    uiStateFlow.update { it.copy(effectStrength = v) }
                },
                onSelectPortraitColorLut = { lut ->
                    uiStateFlow.update {
                        it.copy(
                            portraitColorLut = lut,
                            statusMessage = "Color LUT: ${lut.displayName}"
                        )
                    }
                },
                onChangePortraitColorStrength = { v ->
                    uiStateFlow.update { it.copy(portraitColorStrength = v) }
                },
                onToggleAstroMode = {
                    val nextAstro = !uiStateFlow.value.astroModeEnabled
                    uiStateFlow.update {
                        it.copy(
                            astroModeEnabled = nextAstro,
                            statusMessage = if (nextAstro) "Astro Mode ON (☾★)" else "Astro Mode OFF"
                        )
                    }
                    cameraEngine.applyPreviewRequest(
                        mode = uiStateFlow.value.selectedMode,
                        astroModeEnabled = nextAstro,
                        zoomRatio = uiStateFlow.value.zoomRatio
                    )
                },
                onToggleHdr = {
                    uiStateFlow.update { it.copy(hdrEnabled = !it.hdrEnabled) }
                },
                onToggleGrid = {
                    uiStateFlow.update { it.copy(gridEnabled = !it.gridEnabled) }
                },
                onSwitchCamera = {
                    val nextFront = !uiStateFlow.value.useFrontCamera
                    uiStateFlow.update { it.copy(useFrontCamera = nextFront, zoomRatio = 1.0f) }
                    pendingSurfaceTexture?.let { tex -> openCameraWithState(tex) }
                },
                onShutterClick = {
                    triggerShutterCapture()
                },
                onOpenGallery = {
                    openLastPhotoOrGallery()
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        cameraEngine.startBackgroundThread()
        val tv = boundTextureView
        if (tv != null && tv.isAvailable && hasCameraPermission()) {
            val tex = tv.surfaceTexture
            if (tex != null) {
                pendingSurfaceTexture = tex
                lastSurfaceWidth = tv.width
                lastSurfaceHeight = tv.height
                openCameraWithState(tex)
            }
        }
    }

    override fun onPause() {
        cameraEngine.closeCamera()
        super.onPause()
    }

    private fun openCameraWithState(surfaceTexture: SurfaceTexture) {
        val st = uiStateFlow.value
        cameraEngine.openCameraAndPreview(
            surfaceTexture = surfaceTexture,
            preferFront = st.useFrontCamera,
            mode = st.selectedMode,
            astroModeEnabled = st.astroModeEnabled,
            zoomRatio = st.zoomRatio,
            onPreviewSizeReady = { _ ->
                boundTextureView?.let { tv ->
                    cameraEngine.applyPreviewAspectTransform(tv, lastSurfaceWidth, lastSurfaceHeight)
                }
            },
            onCapabilitiesReady = { caps ->
                uiStateFlow.update { curr ->
                    curr.copy(
                        hardwareCaps = caps,
                        zoomRatio = curr.zoomRatio.coerceIn(caps.minZoomRatio, caps.maxZoomRatio)
                    )
                }
            },
            onError = { err ->
                uiStateFlow.update { it.copy(statusMessage = err) }
            }
        )
    }

    private fun triggerShutterCapture() {
        val current = uiStateFlow.value
        if (current.isShutterLocked) return

        uiStateFlow.update {
            it.copy(
                isShutterLocked = true,
                processingPercent = 2,
                processingStageText = "Capturing high-res frames...",
                statusMessage = "Shutter locked while processing..."
            )
        }

        val jobConfig = CaptureJobConfig(
            mode = current.selectedMode,
            photoLut = current.photoLut,
            photoLutStrength = current.photoLutStrength,
            portraitBokehStyle = current.portraitBokehStyle,
            blurStrength = current.blurStrength,
            bokehStrength = current.bokehStrength,
            effectStrength = current.effectStrength,
            portraitColorLut = current.portraitColorLut,
            portraitColorStrength = current.portraitColorStrength,
            astroModeEnabled = current.astroModeEnabled,
            hdrEnabled = current.hdrEnabled
        )

        cameraEngine.captureBurstBitmaps(
            mode = current.selectedMode,
            hdrEnabled = current.hdrEnabled,
            astroModeEnabled = current.astroModeEnabled,
            zoomRatio = current.zoomRatio
        ) { frames ->
            runOnUiThread {
                val svcIntent = Intent(this, CameraProcessingService::class.java)
                ContextCompat.startForegroundService(this, svcIntent)

                processingService?.enqueueBurstCapture(frames, jobConfig) { savedUri ->
                    uiStateFlow.update {
                        it.copy(
                            isShutterLocked = false,
                            processingPercent = 0,
                            processingStageText = "",
                            lastSavedUri = savedUri,
                            statusMessage = if (savedUri != null) "Saved to Gallery" else "Processed"
                        )
                    }
                } ?: run {
                    for (f in frames) {
                        if (!f.isRecycled) f.recycle()
                    }
                    uiStateFlow.update {
                        it.copy(
                            isShutterLocked = false,
                            processingPercent = 0,
                            statusMessage = "Service binding pending"
                        )
                    }
                }
            }
        }
    }

    private fun openLastPhotoOrGallery() {
        val saved = uiStateFlow.value.lastSavedUri
        try {
            val intent = if (!saved.isNullOrBlank()) {
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(saved), "image/jpeg")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else {
                Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            }
            startActivity(intent)
        } catch (_: Exception) {
            uiStateFlow.update { it.copy(statusMessage = "Open Photos app to view gallery") }
        }
    }

    private fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
            perms.add(Manifest.permission.READ_MEDIA_IMAGES)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    override fun onDestroy() {
        if (isServiceBound) {
            unbindService(serviceConnection)
            isServiceBound = false
        }
        cameraEngine.stopBackgroundThread()
        super.onDestroy()
    }
}
