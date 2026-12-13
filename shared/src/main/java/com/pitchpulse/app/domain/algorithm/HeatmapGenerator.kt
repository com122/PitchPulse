package com.pitchpulse.app.domain.algorithm

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow

/**
 * Footstep-faithful 2-D Gaussian kernel density heatmap over a 240 x 160 pitch grid
 * (x = pitch length, y = width). Only genuinely visited GPS coordinates and sub-stride micro
 * transitions (dist <= 4 cells) contribute density, using a single tight Gaussian radius so
 * unvisited grass remains completely clean while visited zones form crisp cellular clusters.
 */
object HeatmapGenerator {
    const val GRID_W = 240
    const val GRID_H = 160

    /** Near-linear normalization keeps mid/low activity zones genuinely emerald green. */
    private const val GAMMA = 0.90
    /** Percentile reference peak so isolated pauses don't suppress the rest of the pitch. */
    private const val CLIP_PERCENTILE = 0.995
    /** Crisp floor that cuts off faint Gaussian tails over unvisited turf. */
    private const val NOISE_FLOOR = 0.030f

    /** Opaque 8-stop spectrum colors (green-dominant) used by UI & exported poster legend bars. */
    val SPECTRUM_ARGB: IntArray = intArrayOf(
        0xFF0A1911.toInt(),
        0xFF008022.toInt(),
        0xFF0AD62C.toInt(),
        0xFF3EF028.toInt(),
        0xFFB2F612.toInt(),
        0xFFFFE000.toInt(),
        0xFFFF6C00.toInt(),
        0xFFB80608.toInt(),
    )

    /** 256-entry ARGB lookup: transparent → emerald → green-dominant mid → lime → yellow → orange → deep crimson. */
    val LUT: IntArray = buildLut()

    suspend fun generate(points: List<ProjectedPoint>, sigmaCells: Float): Bitmap =
        withContext(Dispatchers.Default) {
            val density = density(points, sigmaCells)
            coroutineContext.ensureActive()
            render(density)
        }

    /**
     * Precise coordinate splatting (with micro-stride fill only for <= 4 cells, max 5 sub-steps)
     * followed by a single tight separable Gaussian filter over the 240 x 160 grid.
     */
    suspend fun density(points: List<ProjectedPoint>, sigmaCells: Float): FloatArray {
        val raw = FloatArray(GRID_W * GRID_H)
        if (points.isEmpty()) return raw

        var prevX = 0f
        var prevY = 0f
        for ((k, p) in points.withIndex()) {
            if (k and 1023 == 0) coroutineContext.ensureActive()
            val cx = p.nx * GRID_W
            val cy = p.ny * GRID_H
            if (k > 0 && !p.breakBefore) {
                val dist = hypot(cx - prevX, cy - prevY)
                if (dist > 0.9f && dist <= 4.0f) {
                    val steps = ceil(dist / 0.85f).toInt().coerceIn(1, 5)
                    val wStep = p.weight / steps
                    for (s in 1..steps) {
                        val t = s.toFloat() / steps
                        splatBilinear(raw, prevX + (cx - prevX) * t, prevY + (cy - prevY) * t, wStep)
                    }
                } else {
                    splatBilinear(raw, cx, cy, p.weight)
                }
            } else {
                splatBilinear(raw, cx, cy, p.weight)
            }
            prevX = cx
            prevY = cy
        }

        val localSigma = (sigmaCells * 0.92f).coerceIn(1.5f, 4.2f)
        val blurred = blurSeparable(raw, GRID_W, GRID_H, localSigma)
        coroutineContext.ensureActive()
        return blurred
    }

    /** Non-linear normalisation + LUT colouring into an ARGB_8888 bitmap of GRID_W x GRID_H. */
    fun render(density: FloatArray): Bitmap {
        val norm = normalize(density)
        val pixels = IntArray(norm.size) { LUT[(norm[it] * 255f).toInt().coerceIn(0, 255)] }
        val bmp = Bitmap.createBitmap(GRID_W, GRID_H, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, GRID_W, 0, 0, GRID_W, GRID_H)
        return bmp
    }

    fun normalize(density: FloatArray): FloatArray {
        val nonZero = density.filter { it > 1e-6f }.sorted()
        if (nonZero.isEmpty()) return FloatArray(density.size)
        val ref = nonZero[((nonZero.size - 1) * CLIP_PERCENTILE).toInt()].coerceAtLeast(1e-6f)
        val span = 1f - NOISE_FLOOR
        return FloatArray(density.size) { i ->
            val v = (density[i] / ref).coerceIn(0f, 1f)
            if (v <= NOISE_FLOOR) 0f else ((v - NOISE_FLOOR) / span).toDouble().pow(GAMMA).toFloat()
        }
    }

    private fun splatBilinear(grid: FloatArray, gx: Float, gy: Float, weight: Float) {
        val fx = gx - 0.5f
        val fy = gy - 0.5f
        val x0 = floor(fx).toInt()
        val y0 = floor(fy).toInt()
        val wx = fx - x0
        val wy = fy - y0
        val w00 = weight * (1f - wx) * (1f - wy)
        val w10 = weight * wx * (1f - wy)
        val w01 = weight * (1f - wx) * wy
        val w11 = weight * wx * wy
        if (y0 in 0 until GRID_H) {
            val row = y0 * GRID_W
            if (x0 in 0 until GRID_W) grid[row + x0] += w00
            if (x0 + 1 in 0 until GRID_W) grid[row + x0 + 1] += w10
        }
        val y1 = y0 + 1
        if (y1 in 0 until GRID_H) {
            val row = y1 * GRID_W
            if (x0 in 0 until GRID_W) grid[row + x0] += w01
            if (x0 + 1 in 0 until GRID_W) grid[row + x0 + 1] += w11
        }
    }

    private fun blurSeparable(src: FloatArray, w: Int, h: Int, sigma: Float): FloatArray {
        val radius = ceil(3f * sigma).toInt().coerceAtLeast(1)
        val kernel = FloatArray(radius * 2 + 1)
        val twoSigma2 = 2f * sigma * sigma
        var sum = 0f
        for (k in -radius..radius) {
            val kv = exp(-(k * k) / twoSigma2)
            kernel[k + radius] = kv
            sum += kv
        }
        for (i in kernel.indices) kernel[i] /= sum

        val tmp = FloatArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var acc = 0f
                for (k in -radius..radius) {
                    acc += src[row + (x + k).coerceIn(0, w - 1)] * kernel[k + radius]
                }
                tmp[row + x] = acc
            }
        }

        val dst = FloatArray(w * h)
        for (y in 0 until h) {
            val dstRow = y * w
            for (k in -radius..radius) {
                val kv = kernel[k + radius]
                val syRow = (y + k).coerceIn(0, h - 1) * w
                for (x in 0 until w) {
                    dst[dstRow + x] += tmp[syRow + x] * kv
                }
            }
        }
        return dst
    }

    private fun buildLut(): IntArray {
        // position, alpha, r, g, b — green-dominant (~60-70%), crisp scarlet/crimson hotspots
        val stops = arrayOf(
            floatArrayOf(0.00f, 0f, 4f, 48f, 18f),
            floatArrayOf(0.06f, 90f, 0f, 128f, 34f),
            floatArrayOf(0.22f, 195f, 10f, 214f, 44f),
            floatArrayOf(0.45f, 226f, 62f, 240f, 40f),
            floatArrayOf(0.62f, 238f, 178f, 246f, 18f),
            floatArrayOf(0.76f, 246f, 255f, 224f, 0f),
            floatArrayOf(0.89f, 252f, 255f, 108f, 0f),
            floatArrayOf(1.00f, 255f, 184f, 6f, 8f),
        )
        return IntArray(256) { i ->
            val t = i / 255f
            var s = 0
            while (s < stops.size - 2 && t > stops[s + 1][0]) s++
            val a = stops[s]
            val b = stops[s + 1]
            val f = ((t - a[0]) / (b[0] - a[0])).coerceIn(0f, 1f)
            fun lerp(k: Int) = (a[k] + (b[k] - a[k]) * f).toInt().coerceIn(0, 255)
            if (i == 0) 0 else (lerp(1) shl 24) or (lerp(2) shl 16) or (lerp(3) shl 8) or lerp(4)
        }
    }
}
