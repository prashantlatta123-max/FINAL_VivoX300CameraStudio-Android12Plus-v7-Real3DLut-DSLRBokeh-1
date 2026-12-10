package com.vivox300.camerastudio.model

/**
 * Only 3 focused modes: Photo, Portrait, and Night (with Astro toggle).
 */
enum class CameraMode(val label: String) {
    PHOTO("Photo"),
    PORTRAIT("Portrait"),
    NIGHT("Night")
}

/**
 * Real 17x17x17 3D LUT Presets (usable in Photo Mode AND as Portrait Color Effect).
 */
enum class StudioLutPreset(
    val displayName: String,
    val assetFileName: String,
    val badgeColorHex: Long,
    val previewTintHex: Long
) {
    ZEISS_NATURAL("ZEISS Natural", "zeiss_natural.cube", 0xFFF5B841, 0x00000000),
    ZEISS_TEXTURED("Textured", "zeiss_textured.cube", 0xFF8D6E63, 0x10212121),
    CINE_TEAL_ORANGE("Teal & Orange", "cine_teal_orange.cube", 0xFF26C6DA, 0x1600ACC1),
    KODAK_PORTRA("Kodak Portra", "kodak_portra.cube", 0xFFFFB74D, 0x16FFA726),
    FUJI_CHROME("Fuji Chrome", "fuji_chrome.cube", 0xFF66BB6A, 0x1243A047),
    MOODY_NOIR("Moody Noir", "moody_noir.cube", 0xFFB0BEC5, 0x22263238),
    COLOR_POP("Color Pop", "color_pop.cube", 0xFFEC407A, 0x00000000)
}

/**
 * 6 Authentic ZEISS Optical Bokeh Lens Presets for Portrait Mode.
 */
enum class ZeissBokehStyle(
    val displayName: String,
    val bokehShapeTag: String
) {
    SONNAR("ZEISS Sonnar", "CREAMY"),
    BIOTAR("ZEISS Biotar", "SWIRLY"),
    PLANAR("ZEISS Planar", "CLASSIC"),
    B_SPEED("ZEISS B-Speed", "TRIANGLE"),
    DISTAGON("ZEISS Distagon", "HEXAGON"),
    CINEMATIC("ZEISS Cinematic", "ANAMORPHIC")
}

/**
 * 4 Clean Tabs inside Portrait Mode for smooth, clutter-free control.
 */
enum class PortraitControlTab(val label: String) {
    BLUR("Blur"),
    BOKEH("Bokeh"),
    EFFECT("Effect"),
    COLOR("Color")
}

data class CameraHardwareCapabilities(
    val minIso: Int = 100,
    val maxIso: Int = 3200,
    val minExposureMs: Float = 0.5f,
    val maxExposureMs: Float = 1500f,
    val minEvStep: Int = -6,
    val maxEvStep: Int = 6,
    val minZoomRatio: Float = 1.0f,
    val maxZoomRatio: Float = 6.0f,
    val supportsManualSensor: Boolean = true
)

data class CameraUiState(
    val selectedMode: CameraMode = CameraMode.PHOTO,
    // Photo Mode: Real 3D LUT + Strength
    val photoLut: StudioLutPreset = StudioLutPreset.ZEISS_NATURAL,
    val photoLutStrength: Float = 0.85f,
    // Portrait Mode: ZEISS Bokeh Style + 4 Requested Controls (Blur, Bokeh, Effect, Color)
    val portraitBokehStyle: ZeissBokehStyle = ZeissBokehStyle.SONNAR,
    val activePortraitTab: PortraitControlTab = PortraitControlTab.BLUR,
    val blurStrength: Float = 0.72f,        // 0.0f (f/16) .. 1.0f (f/0.95)
    val bokehStrength: Float = 0.65f,       // 0.0f .. 1.0f (highlight disc bloom & brightness)
    val effectStrength: Float = 0.65f,      // 0.0f .. 1.0f (swirl / shape sharpness / cine flare)
    val portraitColorLut: StudioLutPreset = StudioLutPreset.ZEISS_NATURAL,
    val portraitColorStrength: Float = 0.75f,
    // Night Mode
    val astroModeEnabled: Boolean = false,
    // Zoom & General
    val zoomRatio: Float = 1.0f,
    val hdrEnabled: Boolean = true,
    val gridEnabled: Boolean = true,
    val useFrontCamera: Boolean = false,
    val hardwareCaps: CameraHardwareCapabilities = CameraHardwareCapabilities(),
    val isShutterLocked: Boolean = false,
    val processingPercent: Int = 0,
    val processingStageText: String = "",
    val lastSavedUri: String? = null,
    val statusMessage: String? = null
)

data class CaptureJobConfig(
    val mode: CameraMode,
    val photoLut: StudioLutPreset,
    val photoLutStrength: Float,
    val portraitBokehStyle: ZeissBokehStyle,
    val blurStrength: Float,
    val bokehStrength: Float,
    val effectStrength: Float,
    val portraitColorLut: StudioLutPreset,
    val portraitColorStrength: Float,
    val astroModeEnabled: Boolean,
    val hdrEnabled: Boolean
)
