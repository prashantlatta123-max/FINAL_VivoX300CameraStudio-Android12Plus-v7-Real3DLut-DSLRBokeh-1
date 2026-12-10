# Vivo X300 Camera Studio v7 (Real 3D LUTs + True Smooth DSLR Bokeh + Pinch Zoom)

Complete, audited Android 12+ (`minSdk = 31`, `targetSdk = 35`) camera application engineered for **Moto G31 (6GB/128GB, Helio G85)** and all Android 12–15 smartphones.

## What Was Fixed & Upgraded in v7
1. **True Smooth DSLR Bokeh — Zero Streaks, Zero Ring Artifacts (`DslrBokehPortraitEngine.kt`):**
   - Replaced sparse 3-ring sampling with a **Linear-Light Dual-Stage Optical Bokeh Pipeline**:
     - **Foreground-Free Background Inpainting:** Expands background colors cleanly behind the subject silhouette so dark clothes/hair never bleed halos onto bright walls.
     - **3-Pass Separable Continuous Gaussian Base:** Eliminates all double-vision, stair-stepping, and horizontal streaking on straight background edges (shelves, books, walls).
     - **64-Tap Golden-Angle Vogel Filled-Disc Optical Kernel in Linear RGB (`gamma 2.2`):** Uniformly fills the optical aperture interior for buttery smooth blur while blooming specular highlights into genuine **ZEISS Sonnar**, **ZEISS Biotar (Cat's-Eye Swirl)**, **ZEISS Planar**, **ZEISS B-Speed (Triangle)**, **ZEISS Distagon (Hexagon)**, and **ZEISS Cinematic (Anamorphic)** bokeh.
2. **Real 17×17×17 3D LUT Engine (`Real3DLutEngine.kt`):**
   - Replaces simple tint filters with **true 3D LUT Cubes (`4,913` lattice points)** evaluated via **Trilinear Interpolation**.
   - Includes **7 studio-calibrated 3D LUTs** (`ZEISS Natural`, `ZEISS Textured`, `Cine Teal & Orange`, `Kodak Portra 400`, `Fuji Classic Chrome`, `Moody Noir`, and `Color Pop`) plus automatic `.cube` file loader support (`app/src/main/assets/luts/`).
3. **Smooth Portrait Mode Controls (All 4 Controls Added):**
   - **`Blur` (`Blur Strength`):** Controls depth blur radius (`f/16` to `f/0.95`).
   - **`Bokeh` (`Bokeh Strength`):** Controls linear-light specular highlight bokeh disc bloom.
   - **`Effect` (`Effect Strength`):** Controls ZEISS optical signature (Biotar cat's-eye swirl, B-Speed/Distagon aperture sharpness, Cinematic anamorphic flare).
   - **`Color` (`Color Effect` + `Strength`):** Real 3D LUT selector + intensity slider (`0%–100%`).
4. **Pinch-to-Zoom + Quick Zoom Pills (`1x`, `2x`, `3x`, `5x`):**
   - Smooth two-finger **Pinch-to-Zoom** gesture combined cleanly with single-finger **Tap-to-Focus** (`awaitEachGesture`).
   - Uses Android 12+ `CaptureRequest.CONTROL_ZOOM_RATIO` on both live preview and captured burst frames.
5. **Upgraded High-Quality Background Processing (0% -> 100% Live Notification):**
   - Higher working resolution (`3264px` max decode, `1024px` Guided-Filter hair matting, `~900px` linear-light bokeh pass).
   - Real **Fast Guided Image Filter** aligns ML Kit segmentation tightly around hair strands and subject edges.
   - Night & Astro (`☾★`) modes feature sharpness-ranked anchor deblur, coarse-to-fine handheld deshake, anti-ghosting fusion, and bilateral denoise.

## Build APK via GitHub Actions (No PC Required)
1. Upload the contents inside `VivoX300CameraStudio-v7/` directly to the root of your GitHub repository.
2. Go to **Actions** -> **Build Android Debug APK** -> download `VivoX300CameraStudio-debug-apk`.
