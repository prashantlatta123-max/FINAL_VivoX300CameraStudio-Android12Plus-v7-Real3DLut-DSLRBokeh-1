package com.vivox300.camerastudio.engine

import android.graphics.Bitmap
import android.graphics.Color
import com.vivox300.camerastudio.model.CameraMode
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * High-Quality Multi-Frame HDR+, Night Deblur/Deshake & Astro Star Stacking Engine.
 * - Sharpness-ranked anchor frame selection (deblur).
 * - Coarse-to-Fine handheld deshake alignment (±12px).
 * - Anti-ghosting temporal fusion & natural dark-shadow preserving tone curve.
 * - Dual-pass LUT-accelerated edge-preserving chroma+luma denoising + adaptive deblur clarity.
 */
class NightAstroFusionEngine {

    private val wellExposedLut = FloatArray(256) { v ->
        val norm = v / 255f
        exp(-((norm - 0.5f) * (norm - 0.5f)) / 0.09f)
    }

    private val ghostRejectLut = FloatArray(256) { diff ->
        val norm = diff / 255f
        exp(-(norm * norm) / 0.04f)
    }

    private val nightDenoiseLut = FloatArray(256) { diff ->
        val norm = diff / 255f
        exp(-(norm * norm) / 0.024f)
    }

    private val photoDenoiseLut = FloatArray(256) { diff ->
        val norm = diff / 255f
        exp(-(norm * norm) / 0.009f)
    }

    private val naturalNightCurveLut = FloatArray(256) { v ->
        val norm = v / 255f
        val lifted = norm.pow(0.80f)
        val toe = norm * norm * (3f - 2f * norm)
        (lifted * 0.78f + toe * 0.22f).coerceIn(0f, 1f)
    }

    fun processBurst(
        frames: List<Bitmap>,
        mode: CameraMode,
        hdrEnabled: Boolean,
        astroModeEnabled: Boolean,
        onProgress: (stageLabel: String, percent: Int) -> Unit
    ): Bitmap {
        require(frames.isNotEmpty()) { "At least one frame required" }

        if (frames.size == 1) {
            val single = frames[0]
            onProgress(
                if (mode == CameraMode.NIGHT) "Denoising & deblurring low-light frame..."
                else "Enhancing dynamic range & micro-clarity...",
                52
            )
            return applyFastDenoiseAndDeblur(
                source = single,
                isNight = mode == CameraMode.NIGHT,
                isAstro = mode == CameraMode.NIGHT && astroModeEnabled
            )
        }

        onProgress("Selecting sharpest anchor frame (deblur)...", 22)
        val scoredFrames = frames.map { bmp -> Pair(bmp, computeSharpnessScore(bmp)) }
            .sortedByDescending { it.second }

        val anchor = scoredFrames.first().first
        val width = anchor.width
        val height = anchor.height
        val totalPixels = width * height

        val anchorPixels = IntArray(totalPixels)
        anchor.getPixels(anchorPixels, 0, width, 0, 0, width, height)

        onProgress("Deshake aligning ${scoredFrames.size} frames...", 38)
        val alignedList = ArrayList<IntArray>(scoredFrames.size)
        alignedList.add(anchorPixels)

        for (idx in 1 until scoredFrames.size) {
            val candidate = scoredFrames[idx].first
            val scaled = if (candidate.width == width && candidate.height == height) {
                candidate
            } else {
                Bitmap.createScaledBitmap(candidate, width, height, true)
            }
            val arr = IntArray(totalPixels)
            scaled.getPixels(arr, 0, width, 0, 0, width, height)
            if (scaled !== candidate && !scaled.isRecycled) scaled.recycle()

            val (dx, dy) = findCoarseToFineShift(anchorPixels, arr, width, height)
            alignedList.add(shiftBuffer(arr, width, height, dx, dy))
        }

        onProgress(
            when {
                mode == CameraMode.NIGHT && astroModeEnabled -> "Stacking Astro stars & deep sky..."
                mode == CameraMode.NIGHT -> "Merging Night frames & cleaning noise..."
                else -> "Fusing multi-frame HDR+ exposure..."
            },
            56
        )

        val mergedPixels = IntArray(totalPixels)
        val isNight = mode == CameraMode.NIGHT
        val isAstro = isNight && astroModeEnabled

        for (i in 0 until totalPixels) {
            val aC = anchorPixels[i]
            val aLum = ((77 * Color.red(aC) + 150 * Color.green(aC) + 29 * Color.blue(aC)) shr 8).coerceIn(0, 255)

            var sumR = 0f
            var sumG = 0f
            var sumB = 0f
            var sumW = 0f

            for (f in 0 until alignedList.size) {
                val c = alignedList[f][i]
                val ri = Color.red(c)
                val gi = Color.green(c)
                val bi = Color.blue(c)
                val lum = ((77 * ri + 150 * gi + 29 * bi) shr 8).coerceIn(0, 255)

                val ghostReject = if (f == 0) 1.0f else ghostRejectLut[abs(lum - aLum).coerceIn(0, 255)]
                val wellExposed = wellExposedLut[ri] * wellExposedLut[gi] * wellExposedLut[bi]

                val w = if (isNight) {
                    (0.80f + 0.20f * wellExposed) * ghostReject
                } else {
                    (0.08f + 0.92f * wellExposed) * ghostReject
                }

                sumR += (ri / 255f) * w
                sumG += (gi / 255f) * w
                sumB += (bi / 255f) * w
                sumW += w
            }

            val invW = 1f / max(1e-5f, sumW)
            var rOut = (sumR * invW).coerceIn(0f, 1f)
            var gOut = (sumG * invW).coerceIn(0f, 1f)
            var bOut = (sumB * invW).coerceIn(0f, 1f)

            if (isAstro) {
                val lum = 0.299f * rOut + 0.587f * gOut + 0.114f * bOut
                if (lum < 0.14f) {
                    rOut *= 0.84f
                    gOut *= 0.87f
                    bOut *= 0.96f
                } else if (lum > 0.66f) {
                    rOut = min(1f, rOut * 1.20f)
                    gOut = min(1f, gOut * 1.20f)
                    bOut = min(1f, bOut * 1.24f)
                }
            } else if (isNight) {
                rOut = naturalNightCurveLut[(rOut * 255f).toInt().coerceIn(0, 255)]
                gOut = naturalNightCurveLut[(gOut * 255f).toInt().coerceIn(0, 255)]
                bOut = naturalNightCurveLut[(bOut * 255f).toInt().coerceIn(0, 255)]
            } else if (hdrEnabled) {
                val lum = 0.299f * rOut + 0.587f * gOut + 0.114f * bOut
                val shadowLift = (1f - lum).coerceIn(0f, 1f) * 0.14f
                val highlightSave = max(0f, (lum - 0.75f) / 0.25f) * 0.14f
                rOut = (rOut + shadowLift - highlightSave).coerceIn(0f, 1f)
                gOut = (gOut + shadowLift - highlightSave).coerceIn(0f, 1f)
                bOut = (bOut + shadowLift - highlightSave).coerceIn(0f, 1f)
            }

            mergedPixels[i] = Color.argb(
                255,
                (rOut * 255f).toInt(),
                (gOut * 255f).toInt(),
                (bOut * 255f).toInt()
            )
        }

        val mergedBitmap = Bitmap.createBitmap(mergedPixels, width, height, Bitmap.Config.ARGB_8888)
        onProgress("Applying deblur & crisp detail engine...", 74)
        val finalBitmap = applyFastDenoiseAndDeblur(mergedBitmap, isNight = isNight, isAstro = isAstro)
        if (finalBitmap !== mergedBitmap && !mergedBitmap.isRecycled) {
            mergedBitmap.recycle()
        }
        return finalBitmap
    }

    private fun computeSharpnessScore(bitmap: Bitmap): Double {
        val w = min(320, bitmap.width)
        val h = min(320, bitmap.height)
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        if (!small.isRecycled) small.recycle()

        var lapSum = 0.0
        for (y in 1 until h - 1 step 2) {
            for (x in 1 until w - 1 step 2) {
                val c = Color.green(px[y * w + x])
                val lap = abs(
                    4 * c -
                    Color.green(px[y * w + x - 1]) -
                    Color.green(px[y * w + x + 1]) -
                    Color.green(px[(y - 1) * w + x]) -
                    Color.green(px[(y + 1) * w + x])
                )
                lapSum += lap
            }
        }
        return lapSum
    }

    private fun findCoarseToFineShift(
        ref: IntArray,
        target: IntArray,
        width: Int,
        height: Int
    ): Pair<Int, Int> {
        var bestDx = 0
        var bestDy = 0
        var bestErr = Long.MAX_VALUE

        val sx0 = width / 5
        val sx1 = (width * 4) / 5
        val sy0 = height / 5
        val sy1 = (height * 4) / 5
        val step = max(8, width / 50)

        for (dy in -12..12 step 3) {
            for (dx in -12..12 step 3) {
                val err = blockError(ref, target, width, height, sx0, sx1, sy0, sy1, step, dx, dy)
                if (err < bestErr) {
                    bestErr = err
                    bestDx = dx
                    bestDy = dy
                }
            }
        }

        val cDx = bestDx
        val cDy = bestDy
        for (dy in (cDy - 2)..(cDy + 2)) {
            for (dx in (cDx - 2)..(cDx + 2)) {
                val err = blockError(ref, target, width, height, sx0, sx1, sy0, sy1, step, dx, dy)
                if (err < bestErr) {
                    bestErr = err
                    bestDx = dx
                    bestDy = dy
                }
            }
        }
        return Pair(bestDx, bestDy)
    }

    private fun blockError(
        ref: IntArray,
        target: IntArray,
        width: Int,
        height: Int,
        sx0: Int,
        sx1: Int,
        sy0: Int,
        sy1: Int,
        step: Int,
        dx: Int,
        dy: Int
    ): Long {
        var err = 0L
        var y = sy0
        while (y < sy1) {
            val ty = (y + dy).coerceIn(0, height - 1)
            var x = sx0
            while (x < sx1) {
                val tx = (x + dx).coerceIn(0, width - 1)
                err += abs(Color.green(ref[y * width + x]) - Color.green(target[ty * width + tx]))
                x += step
            }
            y += step
        }
        return err
    }

    private fun shiftBuffer(src: IntArray, width: Int, height: Int, dx: Int, dy: Int): IntArray {
        if (dx == 0 && dy == 0) return src
        val dst = IntArray(src.size)
        for (y in 0 until height) {
            val sy = (y + dy).coerceIn(0, height - 1)
            for (x in 0 until width) {
                val sx = (x + dx).coerceIn(0, width - 1)
                dst[y * width + x] = src[sy * width + sx]
            }
        }
        return dst
    }

    private fun applyFastDenoiseAndDeblur(
        source: Bitmap,
        isNight: Boolean,
        isAstro: Boolean
    ): Bitmap {
        val w = source.width
        val h = source.height
        val total = w * h
        val src = IntArray(total)
        source.getPixels(src, 0, w, 0, 0, w, h)
        val dst = src.copyOf()

        val luma = IntArray(total)
        for (i in 0 until total) {
            val c = src[i]
            luma[i] = ((77 * Color.red(c) + 150 * Color.green(c) + 29 * Color.blue(c)) shr 8).coerceIn(0, 255)
        }

        val lut = if (isNight) nightDenoiseLut else photoDenoiseLut
        val deblurStrength = when {
            isAstro -> 0.44f
            isNight -> 0.38f
            else -> 0.30f
        }

        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val idx = y * w + x
                val l0 = luma[idx]

                var bilR = 0f
                var bilG = 0f
                var bilB = 0f
                var bilW = 0f

                var boxR = 0f
                var boxG = 0f
                var boxB = 0f

                for (dy in -1..1) {
                    val rowBase = (y + dy) * w
                    for (dx in -1..1) {
                        val nIdx = rowBase + (x + dx)
                        val nc = src[nIdx]
                        val nr = Color.red(nc).toFloat()
                        val ng = Color.green(nc).toFloat()
                        val nb = Color.blue(nc).toFloat()

                        boxR += nr
                        boxG += ng
                        boxB += nb

                        val weight = lut[abs(luma[nIdx] - l0).coerceIn(0, 255)]
                        bilR += nr * weight
                        bilG += ng * weight
                        bilB += nb * weight
                        bilW += weight
                    }
                }

                val invW = 1f / max(1e-5f, bilW)
                val cleanR = bilR * invW
                val cleanG = bilG * invW
                val cleanB = bilB * invW

                val meanR = boxR / 9f
                val meanG = boxG / 9f
                val meanB = boxB / 9f

                val detailR = cleanR - meanR
                val detailG = cleanG - meanG
                val detailB = cleanB - meanB
                val adaptiveBoost = if (abs(detailG) > 4.0f) deblurStrength else deblurStrength * 0.25f

                val finalR = (cleanR + detailR * adaptiveBoost).toInt().coerceIn(0, 255)
                val finalG = (cleanG + detailG * adaptiveBoost).toInt().coerceIn(0, 255)
                val finalB = (cleanB + detailB * adaptiveBoost).toInt().coerceIn(0, 255)

                dst[idx] = Color.argb(255, finalR, finalG, finalB)
            }
        }

        return Bitmap.createBitmap(dst, w, h, Bitmap.Config.ARGB_8888)
    }
}
