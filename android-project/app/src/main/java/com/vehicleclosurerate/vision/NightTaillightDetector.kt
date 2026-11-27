package com.vehicleclosurerate.vision

import android.graphics.Bitmap
import android.graphics.Color
import com.vehicleclosurerate.tracking.NormRect
import com.vehicleclosurerate.tracking.VehicleDetection
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight, strictly in-memory night taillight detector and fusion engine.
 *
 * When ambient scene luminance drops (or Night Boost is forced on), scans a downsampled
 * grid of the live RGBA_8888 Bitmap for paired horizontal red-corona light blobs, converts
 * each pair into a car-proportioned bounding box for the 6-rung scale ladder, and measures
 * lower-rear taillight intensity for early brake-light detection.
 */
class NightTaillightDetector {

    enum class NightMode {
        AUTO,
        FORCE_ON,
        OFF
    }

    data class NightFrameAnalysis(
        val fusedDetections: List<VehicleDetection>,
        val isNightActive: Boolean,
        val averageLuma: Float
    )

    private data class LightBlob(
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int,
        val centerX: Float,
        val centerY: Float,
        val pixelCount: Int,
        val peakIntensity: Float
    ) {
        val width: Int get() = (maxX - minX + 1).coerceAtLeast(1)
        val height: Int get() = (maxY - minY + 1).coerceAtLeast(1)
    }

    private var gridW = 160
    private var gridH = 90
    private var mask = BooleanArray(gridW * gridH)
    private var intensityGrid = FloatArray(gridW * gridH)
    private var visited = BooleanArray(gridW * gridH)
    private var bfsQueue = IntArray(gridW * gridH)
    private var scaledPixels = IntArray(gridW * gridH)
    private var rowPixelsBuffer = IntArray(0)

    fun fuseWithDetections(
        uprightBitmap: Bitmap,
        mediaPipeDetections: List<VehicleDetection>,
        mode: NightMode = NightMode.AUTO
    ): NightFrameAnalysis {
        // Compute downsampled grid dimensions maintaining upright aspect ratio
        val srcW = uprightBitmap.width.coerceAtLeast(1)
        val srcH = uprightBitmap.height.coerceAtLeast(1)
        val targetW = 160
        val targetH = ((targetW.toFloat() * srcH) / srcW).toInt().coerceIn(60, 220)
        ensureBuffers(targetW, targetH)

        val avgLuma = sampleBitmapToGrid(uprightBitmap, srcW, srcH)
        val nightActive = when (mode) {
            NightMode.OFF -> false
            NightMode.FORCE_ON -> true
            NightMode.AUTO -> avgLuma < 0.28f
        }

        // Enrich MediaPipe boxes with measured taillight intensity when low-light is active
        val enrichedMediaPipe = mediaPipeDetections.map { det ->
            if (!nightActive) {
                det
            } else {
                val measured = measureTaillightIntensityInBox(det.boundingBox)
                det.copy(taillightIntensity = measured)
            }
        }

        if (!nightActive) {
            return NightFrameAnalysis(
                fusedDetections = enrichedMediaPipe,
                isNightActive = false,
                averageLuma = avgLuma
            )
        }

        val blobs = extractRedHaloBlobs()
        val taillightDetections = pairBlobsIntoVehicles(blobs)

        // Fuse: keep all MediaPipe detections, and add unmatched taillight-pair vehicles
        val fused = enrichedMediaPipe.toMutableList()
        for (tlDet in taillightDetections) {
            val overlapsExisting = enrichedMediaPipe.any { mp ->
                computeIoU(mp.boundingBox, tlDet.boundingBox) >= 0.22f ||
                    (abs(mp.boundingBox.centerX() - tlDet.boundingBox.centerX()) <= 0.10f &&
                        abs(mp.boundingBox.centerY() - tlDet.boundingBox.centerY()) <= 0.12f)
            }
            if (!overlapsExisting) {
                fused.add(tlDet)
            }
        }

        return NightFrameAnalysis(
            fusedDetections = fused,
            isNightActive = true,
            averageLuma = avgLuma
        )
    }

    private fun ensureBuffers(w: Int, h: Int) {
        if (w == gridW && h == gridH) return
        gridW = w
        gridH = h
        val len = w * h
        mask = BooleanArray(len)
        intensityGrid = FloatArray(len)
        visited = BooleanArray(len)
        bfsQueue = IntArray(len)
        scaledPixels = IntArray(len)
    }

    /**
     * Samples the upright Bitmap onto the analysis grid, computing mean luma and
     * red-halo taillight likelihood without allocating per-frame arrays.
     */
    private fun sampleBitmapToGrid(bitmap: Bitmap, srcW: Int, srcH: Int): Float {
        var lumaSum = 0.0
        val samplePixels = scaledPixels
        if (rowPixelsBuffer.size != srcW) {
            rowPixelsBuffer = IntArray(srcW)
        }
        val rowPixels = rowPixelsBuffer
        for (gy in 0 until gridH) {
            val sy = ((gy + 0.5f) * srcH / gridH).toInt().coerceIn(0, srcH - 1)
            bitmap.getPixels(rowPixels, 0, srcW, 0, sy, srcW, 1)
            for (gx in 0 until gridW) {
                val sx = ((gx + 0.5f) * srcW / gridW).toInt().coerceIn(0, srcW - 1)
                val px = rowPixels[sx]
                val idx = gy * gridW + gx
                samplePixels[idx] = px

                val r = Color.red(px)
                val g = Color.green(px)
                val b = Color.blue(px)
                val luma = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                lumaSum += luma

                val redChroma = ((r - g).coerceAtLeast(0) + (r - b).coerceAtLeast(0)) / 510f
                val isRedLight = (r >= 155 && (r - g) >= 38 && (r - b) >= 48)
                val isHotCore = (r >= 225 && g >= 165 && (r - b) >= 35)

                // Restrict taillight search to road band (avoid high streetlights/signs)
                val normY = gy.toFloat() / gridH
                val inRoadBand = normY in 0.24f..0.88f

                if (inRoadBand && (isRedLight || isHotCore)) {
                    mask[idx] = true
                    intensityGrid[idx] = ((r / 255f) * 0.6f + redChroma * 0.4f).coerceIn(0f, 1f)
                } else {
                    mask[idx] = false
                    intensityGrid[idx] = ((r / 255f) * 0.45f + redChroma * 0.55f).coerceIn(0f, 1f)
                }
            }
        }
        return (lumaSum / (gridW * gridH)).toFloat()
    }

    private fun measureTaillightIntensityInBox(box: NormRect): Float {
        // Scan lower-middle rear taillight band of the car box (50%..88% height)
        val x0 = (box.left * gridW).toInt().coerceIn(0, gridW - 1)
        val x1 = (box.right * gridW).toInt().coerceIn(x0, gridW - 1)
        val y0 = ((box.top + box.height() * 0.48f) * gridH).toInt().coerceIn(0, gridH - 1)
        val y1 = ((box.top + box.height() * 0.88f) * gridH).toInt().coerceIn(y0, gridH - 1)

        var peakSum = 0f
        var hotCount = 0
        var total = 0
        for (y in y0..y1) {
            val rowOffset = y * gridW
            for (x in x0..x1) {
                val idx = rowOffset + x
                total++
                if (mask[idx]) {
                    hotCount++
                    peakSum += intensityGrid[idx]
                }
            }
        }
        if (total == 0 || hotCount == 0) return 0f
        val meanHot = peakSum / hotCount
        val bloomCoverage = (hotCount.toFloat() / total.toFloat()).coerceIn(0f, 0.35f) / 0.35f
        return (meanHot * 0.65f + bloomCoverage * 0.35f).coerceIn(0f, 1f)
    }

    private fun extractRedHaloBlobs(): List<LightBlob> {
        visited.fill(false)
        val blobs = mutableListOf<LightBlob>()
        val total = gridW * gridH

        for (start in 0 until total) {
            if (!mask[start] || visited[start]) continue
            var head = 0
            var tail = 0
            bfsQueue[tail++] = start
            visited[start] = true

            var minX = gridW
            var maxX = 0
            var minY = gridH
            var maxY = 0
            var sumX = 0f
            var sumY = 0f
            var count = 0
            var peak = 0f

            while (head < tail) {
                val idx = bfsQueue[head++]
                val x = idx % gridW
                val y = idx / gridW
                minX = min(minX, x)
                maxX = max(maxX, x)
                minY = min(minY, y)
                maxY = max(maxY, y)
                sumX += x
                sumY += y
                count++
                if (intensityGrid[idx] > peak) peak = intensityGrid[idx]

                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny !in 0 until gridH) continue
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx !in 0 until gridW) continue
                        val nIdx = ny * gridW + nx
                        if (mask[nIdx] && !visited[nIdx]) {
                            visited[nIdx] = true
                            bfsQueue[tail++] = nIdx
                        }
                    }
                }
            }

            // Filter tiny pixel noise or huge non-taillight glare
            val maxAllowed = (gridW * gridH) / 14
            if (count in 2..maxAllowed) {
                blobs.add(
                    LightBlob(
                        minX = minX,
                        maxX = maxX,
                        minY = minY,
                        maxY = maxY,
                        centerX = sumX / count,
                        centerY = sumY / count,
                        pixelCount = count,
                        peakIntensity = peak
                    )
                )
            }
        }
        return blobs
    }

    private fun pairBlobsIntoVehicles(blobs: List<LightBlob>): List<VehicleDetection> {
        if (blobs.size < 2) return emptyList()
        val sorted = blobs.sortedBy { it.centerX }
        val used = BooleanArray(sorted.size)
        val detections = mutableListOf<VehicleDetection>()

        for (i in sorted.indices) {
            if (used[i]) continue
            val left = sorted[i]
            var bestJ = -1
            var bestScore = Float.MAX_VALUE

            for (j in (i + 1) until sorted.size) {
                if (used[j]) continue
                val right = sorted[j]
                val spanNorm = (right.centerX - left.centerX) / gridW.toFloat()
                if (spanNorm < 0.045f || spanNorm > 0.62f) continue

                val yDiffNorm = abs(right.centerY - left.centerY) / gridH.toFloat()
                if (yDiffNorm > max(0.025f, spanNorm * 0.24f)) continue

                val areaRatio = min(left.pixelCount, right.pixelCount).toFloat() /
                    max(left.pixelCount, right.pixelCount).toFloat()
                if (areaRatio < 0.30f) continue

                val score = yDiffNorm * 3f + (1f - areaRatio)
                if (score < bestScore) {
                    bestScore = score
                    bestJ = j
                }
            }

            if (bestJ >= 0) {
                used[i] = true
                used[bestJ] = true
                val right = sorted[bestJ]

                val leftNormX = (left.minX.toFloat() / gridW)
                val rightNormX = ((right.maxX + 1).toFloat() / gridW)
                val pairSpan = (rightNormX - leftNormX).coerceAtLeast(0.045f)
                val pairCenterY = ((left.centerY + right.centerY) * 0.5f) / gridH

                // Synthesize realistic rear car bounding box around matched taillight pair
                val boxLeft = (leftNormX - pairSpan * 0.14f).coerceIn(0f, 1f)
                val boxRight = (rightNormX + pairSpan * 0.14f).coerceIn(boxLeft, 1f)
                val boxBottom = (pairCenterY + pairSpan * 0.28f).coerceIn(0.03f, 1f)
                val boxTop = (pairCenterY - pairSpan * 0.44f).coerceIn(0f, boxBottom - 0.02f)

                val normBox = NormRect(boxLeft, boxTop, boxRight, boxBottom)
                val pairIntensity = ((left.peakIntensity + right.peakIntensity) * 0.5f).coerceIn(0f, 1f)
                val bloomBoost = measureTaillightIntensityInBox(normBox)
                val combinedIntensity = max(pairIntensity, bloomBoost)

                detections.add(
                    VehicleDetection(
                        boundingBox = normBox,
                        confidence = 0.85f,
                        label = "taillights",
                        taillightIntensity = combinedIntensity
                    )
                )
            }
        }
        return detections
    }

    private fun computeIoU(a: NormRect, b: NormRect): Float {
        val left = max(a.left, b.left)
        val top = max(a.top, b.top)
        val right = min(a.right, b.right)
        val bottom = min(a.bottom, b.bottom)
        if (right <= left || bottom <= top) return 0f
        val intersection = (right - left) * (bottom - top)
        val union = (a.width() * a.height()) + (b.width() * b.height()) - intersection
        return if (union > 0f) intersection / union else 0f
    }
}
