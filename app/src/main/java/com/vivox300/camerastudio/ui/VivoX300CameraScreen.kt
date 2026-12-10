package com.vivox300.camerastudio.ui

import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.HdrOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.vivox300.camerastudio.model.CameraMode
import com.vivox300.camerastudio.model.CameraUiState
import com.vivox300.camerastudio.model.PortraitControlTab
import com.vivox300.camerastudio.model.StudioLutPreset
import com.vivox300.camerastudio.model.ZeissBokehStyle
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun VivoX300CameraScreen(
    uiState: CameraUiState,
    onTextureViewBound: (TextureView) -> Unit,
    onSurfaceReady: (SurfaceTexture, Int, Int) -> Unit,
    onSurfaceSizeChanged: (Int, Int) -> Unit,
    onTapToFocus: (Float, Float) -> Unit,
    onZoomChange: (Float) -> Unit,
    onSelectMode: (CameraMode) -> Unit,
    onSelectPhotoLut: (StudioLutPreset) -> Unit,
    onChangePhotoLutStrength: (Float) -> Unit,
    onSelectPortraitBokehStyle: (ZeissBokehStyle) -> Unit,
    onSelectPortraitTab: (PortraitControlTab) -> Unit,
    onChangeBlurStrength: (Float) -> Unit,
    onChangeBokehStrength: (Float) -> Unit,
    onChangeEffectStrength: (Float) -> Unit,
    onSelectPortraitColorLut: (StudioLutPreset) -> Unit,
    onChangePortraitColorStrength: (Float) -> Unit,
    onToggleAstroMode: () -> Unit,
    onToggleHdr: () -> Unit,
    onToggleGrid: () -> Unit,
    onSwitchCamera: () -> Unit,
    onShutterClick: () -> Unit,
    onOpenGallery: () -> Unit
) {
    val vivoGold = Color(0xFFF5B841)
    val panelBg = Color(0xCC0D1017)

    var viewfinderSize by remember { mutableStateOf(IntSize.Zero) }
    var focusTapOffset by remember { mutableStateOf<Offset?>(null) }

    val latestZoom by rememberUpdatedState(uiState.zoomRatio)
    val latestCaps by rememberUpdatedState(uiState.hardwareCaps)

    LaunchedEffect(focusTapOffset) {
        if (focusTapOffset != null) {
            delay(1200L)
            focusTapOffset = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Minimal Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(panelBg)
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "ZEISS | X300",
                    color = vivoGold,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
                Text(
                    text = when (uiState.selectedMode) {
                        CameraMode.PHOTO -> "3D LUT • ${uiState.photoLut.displayName}"
                        CameraMode.PORTRAIT -> "${uiState.portraitBokehStyle.displayName} • ${formatFStopFromBlur(uiState.blurStrength)}"
                        CameraMode.NIGHT -> if (uiState.astroModeEnabled) "Astro Star Stack (☾★)" else "Night Deblur & Deshake"
                    },
                    color = Color.LightGray,
                    fontSize = 10.sp
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onToggleHdr) {
                    Icon(
                        imageVector = Icons.Default.HdrOn,
                        contentDescription = "HDR+",
                        tint = if (uiState.hdrEnabled) vivoGold else Color.Gray
                    )
                }
                IconButton(onClick = onToggleGrid) {
                    Icon(
                        imageVector = Icons.Default.GridOn,
                        contentDescription = "Grid",
                        tint = if (uiState.gridEnabled) vivoGold else Color.Gray
                    )
                }
                IconButton(onClick = onSwitchCamera) {
                    Icon(
                        imageVector = Icons.Default.Cameraswitch,
                        contentDescription = "Switch Camera",
                        tint = Color.White
                    )
                }
            }
        }

        // Live Processing Progress Banner
        if (uiState.isShutterLocked) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF161B26))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = uiState.processingStageText.ifBlank { "Processing..." },
                        color = Color.White,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "${uiState.processingPercent}%",
                        color = vivoGold,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { (uiState.processingPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = vivoGold,
                    trackColor = Color.DarkGray
                )
            }
        }

        // Camera Viewfinder Area with Unified Pinch-to-Zoom + Tap-to-Focus
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { viewfinderSize = it }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        val downPos = firstDown.position
                        var isPinching = false
                        var movedFar = false
                        var currentZoomLocal = latestZoom

                        do {
                            val event = awaitPointerEvent()
                            val activePointers = event.changes.count { it.pressed }
                            if (activePointers >= 2) {
                                isPinching = true
                                val zoomFactor = event.calculateZoom()
                                if (abs(zoomFactor - 1f) > 0.005f) {
                                    currentZoomLocal = (currentZoomLocal * zoomFactor)
                                        .coerceIn(latestCaps.minZoomRatio, latestCaps.maxZoomRatio)
                                    onZoomChange(currentZoomLocal)
                                    event.changes.forEach { it.consume() }
                                }
                            } else if (activePointers == 1 && !isPinching) {
                                val dist = (event.changes.first().position - downPos).getDistance()
                                if (dist > 24f) movedFar = true
                            }
                        } while (event.changes.any { it.pressed })

                        if (!isPinching && !movedFar && viewfinderSize.width > 0 && viewfinderSize.height > 0) {
                            focusTapOffset = downPos
                            onTapToFocus(
                                downPos.x / viewfinderSize.width.toFloat(),
                                downPos.y / viewfinderSize.height.toFloat()
                            )
                        }
                    }
                }
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    TextureView(ctx).apply {
                        onTextureViewBound(this)
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(
                                surface: SurfaceTexture,
                                width: Int,
                                height: Int
                            ) {
                                onSurfaceReady(surface, width, height)
                            }

                            override fun onSurfaceTextureSizeChanged(
                                surface: SurfaceTexture,
                                width: Int,
                                height: Int
                            ) {
                                onSurfaceSizeChanged(width, height)
                            }

                            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true

                            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                        }
                    }
                }
            )

            // Subtle live LUT preview tint
            val activeTint = when (uiState.selectedMode) {
                CameraMode.PHOTO -> uiState.photoLut.previewTintHex
                CameraMode.PORTRAIT -> uiState.portraitColorLut.previewTintHex
                CameraMode.NIGHT -> 0x00000000L
            }
            if (activeTint != 0x00000000L) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(activeTint))
                )
            }

            if (uiState.gridEnabled) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val gridColor = Color.White.copy(alpha = 0.22f)
                    val w = size.width
                    val h = size.height
                    drawLine(gridColor, Offset(w / 3f, 0f), Offset(w / 3f, h), 1.5f)
                    drawLine(gridColor, Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), 1.5f)
                    drawLine(gridColor, Offset(0f, h / 3f), Offset(w, h / 3f), 1.5f)
                    drawLine(gridColor, Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), 1.5f)
                }
            }

            focusTapOffset?.let { tap ->
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawCircle(
                        color = vivoGold,
                        radius = 36.dp.toPx(),
                        center = tap,
                        style = Stroke(width = 2.dp.toPx())
                    )
                    drawCircle(
                        color = vivoGold,
                        radius = 3.dp.toPx(),
                        center = tap
                    )
                }
            }

            uiState.statusMessage?.let { msg ->
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp),
                    color = Color(0xCC111318),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Text(
                        text = msg,
                        color = Color.White,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }

            // Bottom Overlay: Zoom Pill Bar + Mode Controls
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
            ) {
                // Quick Zoom Pills (1x, 2x, 3x, 5x + Live Pinch Indicator)
                ZoomBarRow(
                    zoomRatio = uiState.zoomRatio,
                    minZoom = uiState.hardwareCaps.minZoomRatio,
                    maxZoom = uiState.hardwareCaps.maxZoomRatio,
                    vivoGold = vivoGold,
                    onZoomChange = onZoomChange
                )

                Spacer(modifier = Modifier.height(6.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(panelBg)
                        .padding(vertical = 8.dp)
                ) {
                    when (uiState.selectedMode) {
                        CameraMode.PHOTO -> {
                            PhotoRealLutBar(
                                selectedLut = uiState.photoLut,
                                strength = uiState.photoLutStrength,
                                vivoGold = vivoGold,
                                onSelectLut = onSelectPhotoLut,
                                onChangeStrength = onChangePhotoLutStrength
                            )
                        }
                        CameraMode.PORTRAIT -> {
                            PortraitStudioControlPanel(
                                uiState = uiState,
                                vivoGold = vivoGold,
                                onSelectBokehStyle = onSelectPortraitBokehStyle,
                                onSelectTab = onSelectPortraitTab,
                                onChangeBlurStrength = onChangeBlurStrength,
                                onChangeBokehStrength = onChangeBokehStrength,
                                onChangeEffectStrength = onChangeEffectStrength,
                                onSelectColorLut = onSelectPortraitColorLut,
                                onChangeColorStrength = onChangePortraitColorStrength
                            )
                        }
                        CameraMode.NIGHT -> {
                            NightAstroBar(
                                astroEnabled = uiState.astroModeEnabled,
                                vivoGold = vivoGold,
                                onToggleAstro = onToggleAstroMode
                            )
                        }
                    }
                }
            }
        }

        // Bottom Strip: 3 Modes (Photo, Portrait, Night) + Shutter + Gallery
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black)
                .navigationBarsPadding()
                .padding(bottom = 14.dp, top = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                CameraMode.entries.forEach { mode ->
                    val active = uiState.selectedMode == mode
                    Text(
                        text = mode.label.uppercase(Locale.US),
                        color = if (active) vivoGold else Color.LightGray,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelectMode(mode) }
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 36.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onOpenGallery,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF1E222B))
                ) {
                    Icon(
                        imageVector = Icons.Default.PhotoLibrary,
                        contentDescription = "Gallery",
                        tint = Color.White
                    )
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(74.dp)
                        .clip(CircleShape)
                        .border(
                            width = 3.dp,
                            color = if (uiState.isShutterLocked) Color.Gray else vivoGold,
                            shape = CircleShape
                        )
                        .background(
                            if (uiState.isShutterLocked) Color(0xFF2B2E36) else Color.White
                        )
                        .clickable(enabled = !uiState.isShutterLocked) { onShutterClick() }
                ) {
                    if (uiState.isShutterLocked) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Processing Locked",
                            tint = vivoGold,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.size(46.dp))
            }
        }
    }
}

@Composable
private fun ZoomBarRow(
    zoomRatio: Float,
    minZoom: Float,
    maxZoom: Float,
    vivoGold: Color,
    onZoomChange: (Float) -> Unit
) {
    val presets = buildList {
        if (minZoom < 0.9f) add(minZoom)
        add(1.0f)
        if (maxZoom >= 2.0f) add(2.0f)
        if (maxZoom >= 3.0f) add(3.0f)
        if (maxZoom >= 5.0f) add(5.0f)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            color = Color(0xAA0D1017),
            shape = RoundedCornerShape(20.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                presets.forEach { preset ->
                    val isNear = abs(zoomRatio - preset) < 0.15f
                    val label = if (isNear) {
                        String.format(Locale.US, "%.1fx", zoomRatio)
                    } else if (preset % 1f == 0f) {
                        "${preset.toInt()}x"
                    } else {
                        String.format(Locale.US, "%.1fx", preset)
                    }

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (isNear) vivoGold else Color(0xFF222733))
                            .clickable { onZoomChange(preset.coerceIn(minZoom, maxZoom)) }
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = label,
                            color = if (isNear) Color.Black else Color.White,
                            fontSize = 11.sp,
                            fontWeight = if (isNear) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoRealLutBar(
    selectedLut: StudioLutPreset,
    strength: Float,
    vivoGold: Color,
    onSelectLut: (StudioLutPreset) -> Unit,
    onChangeStrength: (Float) -> Unit
) {
    val photoLuts = remember {
        StudioLutPreset.entries.filter { it != StudioLutPreset.COLOR_POP }
    }

    Column(modifier = Modifier.padding(horizontal = 12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            photoLuts.forEach { lut ->
                val isSelected = selectedLut == lut
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(74.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isSelected) vivoGold.copy(alpha = 0.22f) else Color(0xFF181C24))
                        .border(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) vivoGold else Color.DarkGray,
                            shape = RoundedCornerShape(10.dp)
                        )
                        .clickable { onSelectLut(lut) }
                        .padding(vertical = 7.dp, horizontal = 4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(lut.badgeColorHex))
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = lut.displayName.removePrefix("ZEISS "),
                        color = if (isSelected) vivoGold else Color.White,
                        fontSize = 10.sp,
                        maxLines = 1
                    )
                }
            }
        }

        if (selectedLut != StudioLutPreset.ZEISS_NATURAL) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "LUT ${(strength * 100).roundToInt()}%",
                    color = vivoGold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.width(68.dp)
                )
                Slider(
                    value = strength,
                    onValueChange = onChangeStrength,
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(thumbColor = vivoGold, activeTrackColor = vivoGold),
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun PortraitStudioControlPanel(
    uiState: CameraUiState,
    vivoGold: Color,
    onSelectBokehStyle: (ZeissBokehStyle) -> Unit,
    onSelectTab: (PortraitControlTab) -> Unit,
    onChangeBlurStrength: (Float) -> Unit,
    onChangeBokehStrength: (Float) -> Unit,
    onChangeEffectStrength: (Float) -> Unit,
    onSelectColorLut: (StudioLutPreset) -> Unit,
    onChangeColorStrength: (Float) -> Unit
) {
    Column(modifier = Modifier.padding(horizontal = 12.dp)) {
        // Row 1: ZEISS Optical Bokeh Style Cards
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ZeissBokehStyle.entries.forEach { style ->
                val isSelected = uiState.portraitBokehStyle == style
                val iconTint = if (isSelected) vivoGold else Color.White

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(74.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isSelected) vivoGold.copy(alpha = 0.22f) else Color(0xFF181C24))
                        .border(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) vivoGold else Color.DarkGray,
                            shape = RoundedCornerShape(10.dp)
                        )
                        .clickable { onSelectBokehStyle(style) }
                        .padding(vertical = 6.dp, horizontal = 4.dp)
                ) {
                    BokehShapeIcon(
                        shapeTag = style.bokehShapeTag,
                        tint = iconTint,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = style.displayName.removePrefix("ZEISS "),
                        color = if (isSelected) vivoGold else Color.White,
                        fontSize = 10.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(7.dp))

        // Row 2: 4 Clean Control Tabs (Blur, Bokeh, Effect, Color)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            PortraitControlTab.entries.forEach { tab ->
                val active = uiState.activePortraitTab == tab
                val valueSummary = when (tab) {
                    PortraitControlTab.BLUR -> "${(uiState.blurStrength * 100).roundToInt()}%"
                    PortraitControlTab.BOKEH -> "${(uiState.bokehStrength * 100).roundToInt()}%"
                    PortraitControlTab.EFFECT -> "${(uiState.effectStrength * 100).roundToInt()}%"
                    PortraitControlTab.COLOR -> uiState.portraitColorLut.displayName.removePrefix("ZEISS ").take(7)
                }

                Surface(
                    color = if (active) vivoGold else Color(0xFF1B202B),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.clickable { onSelectTab(tab) }
                ) {
                    Text(
                        text = "${tab.label} • $valueSummary",
                        color = if (active) Color.Black else Color.White,
                        fontSize = 10.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Row 3: Active Control Slider (or Color LUT strip + Slider)
        when (uiState.activePortraitTab) {
            PortraitControlTab.BLUR -> {
                LabeledStrengthSlider(
                    label = formatFStopFromBlur(uiState.blurStrength),
                    value = uiState.blurStrength,
                    vivoGold = vivoGold,
                    onValueChange = onChangeBlurStrength
                )
            }
            PortraitControlTab.BOKEH -> {
                LabeledStrengthSlider(
                    label = "Bokeh ${(uiState.bokehStrength * 100).roundToInt()}%",
                    value = uiState.bokehStrength,
                    vivoGold = vivoGold,
                    onValueChange = onChangeBokehStrength
                )
            }
            PortraitControlTab.EFFECT -> {
                LabeledStrengthSlider(
                    label = "Effect ${(uiState.effectStrength * 100).roundToInt()}%",
                    value = uiState.effectStrength,
                    vivoGold = vivoGold,
                    onValueChange = onChangeEffectStrength
                )
            }
            PortraitControlTab.COLOR -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StudioLutPreset.entries.forEach { lut ->
                        val active = uiState.portraitColorLut == lut
                        Text(
                            text = lut.displayName.removePrefix("ZEISS "),
                            color = if (active) Color.Black else Color.White,
                            fontSize = 10.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) vivoGold else Color(0xFF1E232E))
                                .clickable { onSelectColorLut(lut) }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }
                LabeledStrengthSlider(
                    label = "Color ${(uiState.portraitColorStrength * 100).roundToInt()}%",
                    value = uiState.portraitColorStrength,
                    vivoGold = vivoGold,
                    onValueChange = onChangeColorStrength
                )
            }
        }
    }
}

@Composable
private fun LabeledStrengthSlider(
    label: String,
    value: Float,
    vivoGold: Color,
    onValueChange: (Float) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            color = vivoGold,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            modifier = Modifier.width(78.dp)
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(
                thumbColor = vivoGold,
                activeTrackColor = vivoGold
            ),
            modifier = Modifier.weight(1f)
        )
    }
}

private fun formatFStopFromBlur(blurStrength: Float): String {
    val f = 16.0f - blurStrength.coerceIn(0f, 1f) * 15.05f
    return "f/${String.format(Locale.US, "%.2f", f)}"
}

@Composable
private fun BokehShapeIcon(
    shapeTag: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension * 0.38f

        when (shapeTag) {
            "SWIRLY" -> {
                drawCircle(color = tint, radius = r, style = Stroke(width = 2.2f))
                drawCircle(color = tint, radius = r * 0.55f, center = Offset(cx + 2f, cy - 2f), style = Stroke(width = 1.8f))
            }
            "CREAMY" -> {
                drawCircle(color = tint.copy(alpha = 0.35f), radius = r)
                drawCircle(color = tint, radius = r, style = Stroke(width = 2.2f))
            }
            "CLASSIC" -> {
                drawCircle(color = tint, radius = r, style = Stroke(width = 2.2f))
            }
            "TRIANGLE" -> {
                val path = Path().apply {
                    for (i in 0 until 3) {
                        val a = -PI / 2.0 + i * (2.0 * PI / 3.0)
                        val px = cx + (cos(a) * r).toFloat()
                        val py = cy + (sin(a) * r).toFloat()
                        if (i == 0) moveTo(px, py) else lineTo(px, py)
                    }
                    close()
                }
                drawPath(path = path, color = tint, style = Stroke(width = 2.2f))
            }
            "HEXAGON" -> {
                val path = Path().apply {
                    for (i in 0 until 6) {
                        val a = i * (2.0 * PI / 6.0)
                        val px = cx + (cos(a) * r).toFloat()
                        val py = cy + (sin(a) * r).toFloat()
                        if (i == 0) moveTo(px, py) else lineTo(px, py)
                    }
                    close()
                }
                drawPath(path = path, color = tint, style = Stroke(width = 2.2f))
            }
            "ANAMORPHIC" -> {
                drawOval(
                    color = tint,
                    topLeft = Offset(cx - r * 0.65f, cy - r),
                    size = androidx.compose.ui.geometry.Size(r * 1.3f, r * 2f),
                    style = Stroke(width = 2.2f)
                )
            }
            else -> {
                drawCircle(color = tint, radius = r * 0.45f)
            }
        }
    }
}

@Composable
private fun NightAstroBar(
    astroEnabled: Boolean,
    vivoGold: Color,
    onToggleAstro: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (astroEnabled) "Astro Mode Active (☾★)" else "Night Mode (Deblur + Deshake)",
                color = if (astroEnabled) vivoGold else Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
            Text(
                text = if (astroEnabled) "6-frame star stacking & dark-sky noise cleanup"
                else "5-frame handheld alignment & natural low-light clarity",
                color = Color.LightGray,
                fontSize = 11.sp
            )
        }

        Surface(
            color = if (astroEnabled) vivoGold else Color(0xFF1D222D),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .border(1.dp, if (astroEnabled) vivoGold else Color.Gray, RoundedCornerShape(20.dp))
                .clickable { onToggleAstro() }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Icon(
                    imageVector = if (astroEnabled) Icons.Default.AutoAwesome else Icons.Default.NightsStay,
                    contentDescription = "Astro Mode",
                    tint = if (astroEnabled) Color.Black else vivoGold,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Astro",
                    color = if (astroEnabled) Color.Black else Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }
        }
    }
}
