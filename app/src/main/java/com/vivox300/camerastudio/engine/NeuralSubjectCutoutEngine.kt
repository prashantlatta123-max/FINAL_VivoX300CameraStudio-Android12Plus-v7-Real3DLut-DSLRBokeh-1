package com.vivox300.camerastudio.engine

import android.graphics.Bitmap
import android.graphics.Color
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * High-Precision Neural Subject & Hair Cutout Engine (1024px Working Buffer + Fast Guided Image Filter).
 *
 * - Runs Google ML Kit offline Selfie Segmentation for accurate human cutout.
 * - Falls back to multi-cue foreground salience for non-human objects.
 * - Applies a true O(1) Fast Guided Image Filter (He et al.) guided by image luminance so hair strands,
 *   caps/beanies, and shoulders snap tightly to true optical edges with velvety anti-aliasing.
 */
class NeuralSubjectCutoutEngine {

    data class CutoutResult(
        val alphaMask: FloatArray, // 0.0f (background) .. 1.0f (sharp foreground subject/hair)
        val depthMap: FloatArray,  // 0.0f (foreground) .. 1.0f (far background)
        val width: Int,
        val height: Int,
        val detectedHumanSubject: Boolean
    )

    private val segmenter: Segmenter by lazy {
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .build()
        Segmentation.getClient(options)
    }

    fun computeCutoutAndDepth(
        bitmap: Bitmap,
        onProgress: (stageLabel: String, percent: Int) -> Unit
    ): CutoutResult {
        onProgress("Running neural subject & hair cutout...", 18)

        val maxEdge = max(bitmap.width, bitmap.height)
        val scale = if (maxEdge > WORKING_MAX_EDGE) WORKING_MAX_EDGE.toFloat() / maxEdge.toFloat() else 1.0f
        val workW = max(64, (bitmap.width * scale).toInt())
        val workH = max(64, (bitmap.height * scale).toInt())
        val workBitmap = if (scale < 0.99f) {
            Bitmap.createScaledBitmap(bitmap, workW, workH, true)
        } else {
            bitmap
        }

        try {
            val neuralMask = runMlKitSegmentation(workBitmap, workW, workH)
            val humanCoverage = if (neuralMask != null) {
                var count = 0
                for (v in neuralMask) {
                    if (v > 0.5f) count++
                }
                count.toFloat() / (workW * workH).toFloat()
            } else {
                0f
            }

            val hasHuman = neuralMask != null && humanCoverage in 0.025f..0.94f

            onProgress(
                if (hasHuman) "Guided-filter hair & edge matting..."
                else "Observing foreground object boundaries...",
                30
            )

            val baseAlpha = if (hasHuman) {
                neuralMask!!
            } else {
                computeObjectSalienceMask(workBitmap, workW, workH)
            }

            // Apply True Fast Guided Filter (radius = 8, eps = 0.002f) for razor-sharp hair & clothing edges
            val guidedAlpha = applyFastGuidedFilter(workBitmap, baseAlpha, radius = 8, eps = 0.002f)
            val cleanAlpha = tightenAlphaContrast(guidedAlpha)
            val depthMap = buildSmoothDepthMap(cleanAlpha, workW, workH)

            return CutoutResult(
                alphaMask = cleanAlpha,
                depthMap = depthMap,
                width = workW,
                height = workH,
                detectedHumanSubject = hasHuman
            )
        } finally {
            if (workBitmap !== bitmap && !workBitmap.isRecycled) {
                workBitmap.recycle()
            }
        }
    }

    private fun runMlKitSegmentation(bitmap: Bitmap, dstW: Int, dstH: Int): FloatArray? {
        return try {
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            val mask = Tasks.await(segmenter.process(inputImage))
            val buf: ByteBuffer = mask.buffer
            val mW = mask.width
            val mH = mask.height
            buf.rewind()

            val expectedFloats = mW * mH
            if (buf.remaining() < expectedFloats * 4) return null

            val raw = FloatArray(expectedFloats)
            for (i in 0 until expectedFloats) {
                raw[i] = buf.float.coerceIn(0f, 1f)
            }

            if (mW == dstW && mH == dstH) raw else upsampleBilinear(raw, mW, mH, dstW, dstH)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * True Fast Guided Filter (He et al.): aligns soft alpha mask directly to luminance edges
     * in O(N) time using separable box means.
     */
    private fun applyFastGuidedFilter(
        guideBitmap: Bitmap,
        pMask: FloatArray,
        radius: Int,
        eps: Float
    ): FloatArray {
        val w = guideBitmap.width
        val h = guideBitmap.height
        val n = w * h
        val pixels = IntArray(n)
        guideBitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val guideI = FloatArray(n)
        val ii = FloatArray(n)
        val ip = FloatArray(n)
        for (idx in 0 until n) {
            val c = pixels[idx]
            val l = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
            guideI[idx] = l
            ii[idx] = l * l
            ip[idx] = l * pMask[idx]
        }

        val meanI = separableBoxMean(guideI, w, h, radius)
        val meanP = separableBoxMean(pMask, w, h, radius)
        val meanII = separableBoxMean(ii, w, h, radius)
        val meanIP = separableBoxMean(ip, w, h, radius)

        val a = FloatArray(n)
        val b = FloatArray(n)
        for (idx in 0 until n) {
            val varI = max(0f, meanII[idx] - meanI[idx] * meanI[idx])
            val covIP = meanIP[idx] - meanI[idx] * meanP[idx]
            val ai = covIP / (varI + eps)
            a[idx] = ai
            b[idx] = meanP[idx] - ai * meanI[idx]
        }

        val meanA = separableBoxMean(a, w, h, radius)
        val meanB = separableBoxMean(b, w, h, radius)

        val q = FloatArray(n)
        for (idx in 0 until n) {
            q[idx] = (meanA[idx] * guideI[idx] + meanB[idx]).coerceIn(0f, 1f)
        }
        return q
    }

    private fun tightenAlphaContrast(alpha: FloatArray): FloatArray {
        val out = FloatArray(alpha.size)
        for (i in alpha.indices) {
            val v = alpha[i]
            // Smooth S-curve tightening: clean 0.0 bg and solid 1.0 subject, preserving smooth 0.1..0.9 hair edges
            val t = ((v - 0.12f) / 0.76f).coerceIn(0f, 1f)
            out[i] = t * t * (3f - 2f * t)
        }
        return out
    }

    private fun separableBoxMean(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        val temp = FloatArray(w * h)
        val dst = FloatArray(w * h)

        // Horizontal pass
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            var count = 0
            for (x in 0..min(radius, w - 1)) {
                sum += src[row + x]
                count++
            }
            for (x in 0 until w) {
                temp[row + x] = sum / max(1, count)
                val nextR = x + radius + 1
                if (nextR < w) {
                    sum += src[row + nextR]
                    count++
                }
                val oldL = x - radius
                if (oldL >= 0) {
                    sum -= src[row + oldL]
                    count--
                }
            }
        }

        // Vertical pass
        for (x in 0 until w) {
            var sum = 0f
            var count = 0
            for (y in 0..min(radius, h - 1)) {
                sum += temp[y * w + x]
                count++
            }
            for (y in 0 until h) {
                dst[y * w + x] = sum / max(1, count)
                val nextB = y + radius + 1
                if (nextB < h) {
                    sum += temp[nextB * w + x]
                    count++
                }
                val oldT = y - radius
                if (oldT >= 0) {
                    sum -= temp[oldT * w + x]
                    count--
                }
            }
        }
        return dst
    }

    private fun computeObjectSalienceMask(bitmap: Bitmap, width: Int, height: Int): FloatArray {
        val total = width * height
        val pixels = IntArray(total)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        var bgR = 0f
        var bgG = 0f
        var bgB = 0f
        var bgCount = 0

        for (y in 0 until height) {
            for (x in 0 until width) {
                if (x < 16 || x >= width - 16 || y < 16 || y >= height - 16) {
                    val c = pixels[y * width + x]
                    bgR += Color.red(c) / 255f
                    bgG += Color.green(c) / 255f
                    bgB += Color.blue(c) / 255f
                    bgCount++
                }
            }
        }
        if (bgCount > 0) {
            bgR /= bgCount
            bgG /= bgCount
            bgB /= bgCount
        }

        val cx = width * 0.5f
        val cy = height * 0.48f
        val maxDist = sqrt(cx * cx + cy * cy).coerceAtLeast(1f)
        val alpha = FloatArray(total)

        for (y in 0 until height) {
            val dy = y - cy
            for (x in 0 until width) {
                val dx = x - cx
                val idx = y * width + x
                val distNorm = sqrt(dx * dx + dy * dy) / maxDist
                val centerPrior = (1f - distNorm * 0.85f).coerceIn(0f, 1f)

                val c = pixels[idx]
                val diff = (
                    abs(Color.red(c) / 255f - bgR) +
                    abs(Color.green(c) / 255f - bgG) +
                    abs(Color.blue(c) / 255f - bgB)
                ) / 3f

                val score = centerPrior * 0.55f + min(1f, diff * 1.9f) * 0.45f
                alpha[idx] = 1f / (1f + exp(-((score - 0.46f) * 11.0f)))
            }
        }
        return alpha
    }

    private fun buildSmoothDepthMap(alpha: FloatArray, width: Int, height: Int): FloatArray {
        // Blur inverse alpha gently so depth transitions smoothly behind subject edges
        val invAlpha = FloatArray(alpha.size) { idx -> (1f - alpha[idx]).coerceIn(0f, 1f) }
        val smoothBg = separableBoxMean(invAlpha, width, height, radius = 14)
        val depth = FloatArray(width * height)
        for (y in 0 until height) {
            val verticalDepth = (1f - (y.toFloat() / max(1, height)) * 0.35f).coerceIn(0.65f, 1f)
            for (x in 0 until width) {
                val idx = y * width + x
                depth[idx] = (max(invAlpha[idx], smoothBg[idx]) * verticalDepth).coerceIn(0f, 1f)
            }
        }
        return depth
    }

    private fun upsampleBilinear(
        src: FloatArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): FloatArray {
        val dst = FloatArray(dstW * dstH)
        for (y in 0 until dstH) {
            val fy = (y.toFloat() / max(1, dstH - 1)) * (srcH - 1)
            val y0 = fy.toInt().coerceIn(0, srcH - 1)
            val y1 = min(srcH - 1, y0 + 1)
            val wy = fy - y0

            for (x in 0 until dstW) {
                val fx = (x.toFloat() / max(1, dstW - 1)) * (srcW - 1)
                val x0 = fx.toInt().coerceIn(0, srcW - 1)
                val x1 = min(srcW - 1, x0 + 1)
                val wx = fx - x0

                val top = src[y0 * srcW + x0] * (1f - wx) + src[y0 * srcW + x1] * wx
                val bot = src[y1 * srcW + x0] * (1f - wx) + src[y1 * srcW + x1] * wx
                dst[y * dstW + x] = (top * (1f - wy) + bot * wy).coerceIn(0f, 1f)
            }
        }
        return dst
    }

    fun close() {
        try {
            segmenter.close()
        } catch (_: Exception) {
        }
    }

    companion object {
        const val WORKING_MAX_EDGE = 1024
    }
}
