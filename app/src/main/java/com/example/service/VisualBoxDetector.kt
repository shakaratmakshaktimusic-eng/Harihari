package com.example.service

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class VisualBoxShape { CIRCLE, SQUARE }

data class VisualBoxCandidate(
    val x: Float,
    val y: Float,
    val boxBounds: Rect,
    val isSelected: Boolean,
    val shape: VisualBoxShape,
    val confidence: Float
)

data class FrameSnapshot(
    val pixels: IntArray,
    val width: Int,
    val height: Int,
    val scaleX: Float,
    val scaleY: Float
)

data class ScrollShiftResult(
    val shiftPx: Int,
    val confidence: Float,
    val diffScore: Float
)

object VisualBoxDetector {

    private const val NUM_ANGLES = 16
    private const val MIN_CONFIDENCE = 0.52f
    private const val HIGH_CONFIDENCE_HINT_ALONE = 0.78f
    private const val DEFAULT_MAX_WIDTH = 540

    private val COS16 = FloatArray(NUM_ANGLES) { i ->
        cos(2.0 * Math.PI * i / NUM_ANGLES).toFloat()
    }
    private val SIN16 = FloatArray(NUM_ANGLES) { i ->
        sin(2.0 * Math.PI * i / NUM_ANGLES).toFloat()
    }

    // Straight interior positions along each square edge (avoiding rounded corners).
    private val EDGE_OFFSETS = floatArrayOf(-0.6f, -0.3f, 0f, 0.3f, 0.6f)
    private const val DIAG_UNIT = 0.70710677f

    private data class RawCandidate(
        val cx: Int,
        val cy: Int,
        val halfSize: Int,
        val isSelected: Boolean,
        val shape: VisualBoxShape,
        val confidence: Float,
        val fromTileHint: Boolean
    )

    private class DetectionScratch(
        val pixels: IntArray,
        val luma: IntArray,
        val width: Int,
        val height: Int
    ) {
        val ringL = IntArray(NUM_ANGLES)
        val inL = IntArray(NUM_ANGLES)
        val outL = IntArray(NUM_ANGLES)
        val passBright = BooleanArray(NUM_ANGLES)
        val passDark = BooleanArray(NUM_ANGLES)

        val sqBorderL = IntArray(20)
        val sqInL = IntArray(20)
        val sqOutL = IntArray(20)
        val sqInColors = IntArray(20)
        val sqOutColors = IntArray(20)
        val sqBorderColors = IntArray(20)

        val diskInColors = IntArray(NUM_ANGLES)
        val diskR = IntArray(NUM_ANGLES)
        val diskG = IntArray(NUM_ANGLES)
        val diskB = IntArray(NUM_ANGLES)

        val sortBuf = IntArray(20)
    }

    fun createSnapshot(bitmap: Bitmap, maxWidth: Int = DEFAULT_MAX_WIDTH): FrameSnapshot {
        val srcW = bitmap.width
        val srcH = bitmap.height
        if (srcW <= 0 || srcH <= 0) {
            return FrameSnapshot(IntArray(0), 0, 0, 1f, 1f)
        }

        val targetW = if (maxWidth > 0 && srcW > maxWidth) maxWidth else srcW
        val targetH = ((srcH.toFloat() * targetW.toFloat()) / srcW.toFloat())
            .roundToInt()
            .coerceAtLeast(1)

        val readable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        ) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            bitmap
        }

        val scaled = if (readable.width != targetW || readable.height != targetH) {
            Bitmap.createScaledBitmap(readable, targetW, targetH, true)
        } else {
            readable
        }

        val outPixels = IntArray(targetW * targetH)
        scaled.getPixels(outPixels, 0, targetW, 0, 0, targetW, targetH)

        if (scaled !== readable && scaled !== bitmap) {
            scaled.recycle()
        }
        if (readable !== bitmap) {
            readable.recycle()
        }

        return FrameSnapshot(
            pixels = outPixels,
            width = targetW,
            height = targetH,
            scaleX = srcW.toFloat() / targetW.toFloat(),
            scaleY = srcH.toFloat() / targetH.toFloat()
        )
    }

    fun createSnapshotFromArgb(
        pixels: IntArray,
        width: Int,
        height: Int,
        maxWidth: Int = DEFAULT_MAX_WIDTH
    ): FrameSnapshot {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            return FrameSnapshot(IntArray(0), 0, 0, 1f, 1f)
        }

        if (maxWidth <= 0 || width <= maxWidth) {
            return FrameSnapshot(
                pixels = pixels.copyOf(width * height),
                width = width,
                height = height,
                scaleX = 1f,
                scaleY = 1f
            )
        }

        val dstW = maxWidth
        val dstH = ((height.toFloat() * dstW.toFloat()) / width.toFloat())
            .roundToInt()
            .coerceAtLeast(1)
        val out = IntArray(dstW * dstH)

        // Box-averaging downsample preserves thin 1-2px borders and rings cleanly.
        for (dy in 0 until dstH) {
            val sy0 = (dy * height) / dstH
            val sy1 = (((dy + 1) * height) / dstH).coerceAtLeast(sy0 + 1).coerceAtMost(height)
            val rowOut = dy * dstW
            for (dx in 0 until dstW) {
                val sx0 = (dx * width) / dstW
                val sx1 = (((dx + 1) * width) / dstW).coerceAtLeast(sx0 + 1).coerceAtMost(width)
                var sumR = 0
                var sumG = 0
                var sumB = 0
                var count = 0
                for (sy in sy0 until sy1) {
                    val srcRow = sy * width
                    for (sx in sx0 until sx1) {
                        val c = pixels[srcRow + sx]
                        sumR += (c ushr 16) and 0xFF
                        sumG += (c ushr 8) and 0xFF
                        sumB += c and 0xFF
                        count++
                    }
                }
                val r = sumR / count
                val g = sumG / count
                val b = sumB / count
                out[rowOut + dx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        return FrameSnapshot(
            pixels = out,
            width = dstW,
            height = dstH,
            scaleX = width.toFloat() / dstW.toFloat(),
            scaleY = height.toFloat() / dstH.toFloat()
        )
    }

    fun detectSelectionBoxes(
        snapshot: FrameSnapshot,
        workBoundsScreen: Rect,
        density: Float,
        tileHintsScreen: List<Rect> = emptyList(),
        overlayRectScreen: Rect? = null,
        includeSelected: Boolean = true,
        includeUnselected: Boolean = true
    ): List<VisualBoxCandidate> {
        val w = snapshot.width
        val h = snapshot.height
        if (w <= 0 || h <= 0 || snapshot.pixels.size < w * h) return emptyList()
        if (!includeSelected && !includeUnselected) return emptyList()
        if (workBoundsScreen.left >= workBoundsScreen.right ||
            workBoundsScreen.top >= workBoundsScreen.bottom
        ) {
            return emptyList()
        }

        val scaleX = if (snapshot.scaleX > 0f) snapshot.scaleX else 1f
        val scaleY = if (snapshot.scaleY > 0f) snapshot.scaleY else 1f
        val safeDensity = if (density > 0f) density else 1f
        val dpScale = safeDensity / ((scaleX + scaleY) * 0.5f)

        val workX0 = (workBoundsScreen.left / scaleX).toInt().coerceIn(0, w - 1)
        val workY0 = (workBoundsScreen.top / scaleY).toInt().coerceIn(0, h - 1)
        val workX1 = (workBoundsScreen.right / scaleX).roundToInt().coerceIn(workX0 + 1, w)
        val workY1 = (workBoundsScreen.bottom / scaleY).roundToInt().coerceIn(workY0 + 1, h)
        if (workX1 - workX0 < 16 || workY1 - workY0 < 16) return emptyList()

        val minR = (8f * dpScale).roundToInt().coerceAtLeast(5)
        val maxR = (14f * dpScale).roundToInt().coerceAtLeast(minR + 2)
        val coarseStride = if (dpScale < 1.25f) 2 else 3
        val coarseBand = if (coarseStride >= 3) 2 else 1
        val radiiList = buildRadiiList(minR, maxR)

        // Precompute luminance once across the snapshot (fast and cache-friendly).
        val total = w * h
        val luma = IntArray(total)
        val pixels = snapshot.pixels
        for (i in 0 until total) {
            luma[i] = argbLuma(pixels[i])
        }
        val scratch = DetectionScratch(pixels, luma, w, h)

        val rawCandidates = ArrayList<RawCandidate>(32)

        // Pass 1: Guided tile-hint scan (fast corner + list-row side midpoint regions).
        if (tileHintsScreen.isNotEmpty()) {
            val innerInset = (6f * dpScale).roundToInt().coerceAtLeast(3)
            val cornerSpan = (44f * dpScale).roundToInt().coerceAtLeast(maxR * 2 + 4)
            for (tileScreen in tileHintsScreen) {
                val tx0 = max(workX0, (tileScreen.left / scaleX).toInt())
                val ty0 = max(workY0, (tileScreen.top / scaleY).toInt())
                val tx1 = min(workX1, (tileScreen.right / scaleX).roundToInt())
                val ty1 = min(workY1, (tileScreen.bottom / scaleY).roundToInt())
                val tw = tx1 - tx0
                val th = ty1 - ty0
                if (tw < minR * 2 + 2 || th < minR * 2 + 2) continue

                val spanX = min(cornerSpan, max(tw / 2 + 4, minR * 2 + 4))
                val spanY = min(cornerSpan, max(th / 2 + 4, minR * 2 + 4))

                // Top-right, bottom-right, top-left, bottom-left corners.
                scanRegion(
                    scratch, radiiList, minR, maxR, coarseStride, coarseBand,
                    max(tx0 + innerInset, tx1 - spanX), ty0 + innerInset,
                    tx1 - innerInset, min(ty1 - innerInset, ty0 + spanY),
                    workX0, workY0, workX1, workY1,
                    fromTileHint = true, out = rawCandidates
                )
                scanRegion(
                    scratch, radiiList, minR, maxR, coarseStride, coarseBand,
                    max(tx0 + innerInset, tx1 - spanX), max(ty0 + innerInset, ty1 - spanY),
                    tx1 - innerInset, ty1 - innerInset,
                    workX0, workY0, workX1, workY1,
                    fromTileHint = true, out = rawCandidates
                )
                scanRegion(
                    scratch, radiiList, minR, maxR, coarseStride, coarseBand,
                    tx0 + innerInset, ty0 + innerInset,
                    min(tx1 - innerInset, tx0 + spanX), min(ty1 - innerInset, ty0 + spanY),
                    workX0, workY0, workX1, workY1,
                    fromTileHint = true, out = rawCandidates
                )
                scanRegion(
                    scratch, radiiList, minR, maxR, coarseStride, coarseBand,
                    tx0 + innerInset, max(ty0 + innerInset, ty1 - spanY),
                    min(tx1 - innerInset, tx0 + spanX), ty1 - innerInset,
                    workX0, workY0, workX1, workY1,
                    fromTileHint = true, out = rawCandidates
                )

                // For wide list rows, also scan left and right vertical midpoints.
                if (tw > th * 2.2f) {
                    val midY = (ty0 + ty1) / 2
                    val midHalfY = (20f * dpScale).roundToInt().coerceAtLeast(minR)
                    val sideSpan = (48f * dpScale).roundToInt().coerceAtLeast(maxR * 2 + 4)
                    scanRegion(
                        scratch, radiiList, minR, maxR, coarseStride, coarseBand,
                        tx0 + innerInset, max(ty0 + innerInset, midY - midHalfY),
                        min(tx1 - innerInset, tx0 + sideSpan), min(ty1 - innerInset, midY + midHalfY),
                        workX0, workY0, workX1, workY1,
                        fromTileHint = true, out = rawCandidates
                    )
                    scanRegion(
                        scratch, radiiList, minR, maxR, coarseStride, coarseBand,
                        max(tx0 + innerInset, tx1 - sideSpan), max(ty0 + innerInset, midY - midHalfY),
                        tx1 - innerInset, min(ty1 - innerInset, midY + midHalfY),
                        workX0, workY0, workX1, workY1,
                        fromTileHint = true, out = rawCandidates
                    )
                }
            }
        }

        val pass1Filtered = applyNms(rawCandidates, 18f * dpScale)

        // Pass 2: Full work-area scan when Pass 1 finds fewer than 2 boxes.
        if (pass1Filtered.size < 2) {
            val scanPad = minR + 2
            val sx0 = (workX0 + scanPad).coerceAtMost(workX1 - 1)
            val sy0 = (workY0 + scanPad).coerceAtMost(workY1 - 1)
            val sx1 = (workX1 - scanPad).coerceAtLeast(sx0 + 1)
            val sy1 = (workY1 - scanPad).coerceAtLeast(sy0 + 1)
            scanRegion(
                scratch, radiiList, minR, maxR, coarseStride, coarseBand,
                sx0, sy0, sx1, sy1,
                workX0, workY0, workX1, workY1,
                fromTileHint = false, out = rawCandidates
            )
        }

        if (rawCandidates.isEmpty()) return emptyList()

        // Convert to screen coordinates, apply overlay exclusion, NMS, consensus, and filters.
        val overlayPad = (6f * safeDensity).roundToInt()
        val overlayExpanded = overlayRectScreen?.let {
            Rect(
                it.left - overlayPad,
                it.top - overlayPad,
                it.right + overlayPad,
                it.bottom + overlayPad
            )
        }

        val nmsRaw = applyNms(rawCandidates, 18f * dpScale)

        class MappedCandidate(
            val candidate: VisualBoxCandidate,
            val fromTileHint: Boolean
        )

        val mapped = ArrayList<MappedCandidate>(nmsRaw.size)
        for (raw in nmsRaw) {
            val screenX = raw.cx * scaleX + 0.5f * (scaleX - 1f)
            val screenY = raw.cy * scaleY + 0.5f * (scaleY - 1f)
            val ix = screenX.roundToInt()
            val iy = screenY.roundToInt()

            if (!workBoundsScreen.contains(ix, iy)) continue
            if (overlayExpanded != null && overlayExpanded.contains(ix, iy)) continue

            val halfSX = raw.halfSize * scaleX
            val halfSY = raw.halfSize * scaleY
            val boxBounds = Rect(
                (screenX - halfSX).roundToInt(),
                (screenY - halfSY).roundToInt(),
                (screenX + halfSX).roundToInt(),
                (screenY + halfSY).roundToInt()
            )
            mapped.add(
                MappedCandidate(
                    VisualBoxCandidate(
                        x = screenX,
                        y = screenY,
                        boxBounds = boxBounds,
                        isSelected = raw.isSelected,
                        shape = raw.shape,
                        confidence = raw.confidence
                    ),
                    fromTileHint = raw.fromTileHint
                )
            )
        }

        if (mapped.isEmpty()) return emptyList()

        // Geometric consensus: keep aligned grid/list boxes, or high-confidence tile-hint hits.
        val alignTol = 10f * safeDensity
        val consensus = ArrayList<VisualBoxCandidate>(mapped.size)
        for (i in mapped.indices) {
            val cur = mapped[i]
            val c = cur.candidate
            var aligned = false
            for (j in mapped.indices) {
                if (i == j) continue
                val other = mapped[j].candidate
                if (abs(c.x - other.x) <= alignTol || abs(c.y - other.y) <= alignTol) {
                    aligned = true
                    break
                }
            }
            if (aligned || (cur.fromTileHint && c.confidence >= HIGH_CONFIDENCE_HINT_ALONE)) {
                consensus.add(c)
            }
        }

        val finalFiltered = consensus.filter {
            (it.isSelected && includeSelected) || (!it.isSelected && includeUnselected)
        }
        return sortReadingOrder(finalFiltered, 18f * safeDensity)
    }

    fun computeDifferenceScore(
        prev: FrameSnapshot,
        curr: FrameSnapshot,
        workBoundsScreen: Rect
    ): Float {
        if (prev.width <= 0 || prev.height <= 0 || curr.width <= 0 || curr.height <= 0) return 0f
        if (prev.width != curr.width || prev.height != curr.height) return 1f
        if (prev.pixels.size < prev.width * prev.height ||
            curr.pixels.size < curr.width * curr.height
        ) {
            return 0f
        }
        if (workBoundsScreen.left >= workBoundsScreen.right ||
            workBoundsScreen.top >= workBoundsScreen.bottom
        ) {
            return 0f
        }

        val w = curr.width
        val h = curr.height
        val scaleX = if (curr.scaleX > 0f) curr.scaleX else 1f
        val scaleY = if (curr.scaleY > 0f) curr.scaleY else 1f

        val x0 = (workBoundsScreen.left / scaleX).toInt().coerceIn(0, w - 1)
        val y0 = (workBoundsScreen.top / scaleY).toInt().coerceIn(0, h - 1)
        val x1 = (workBoundsScreen.right / scaleX).roundToInt().coerceIn(x0 + 1, w)
        val y1 = (workBoundsScreen.bottom / scaleY).roundToInt().coerceIn(y0 + 1, h)

        var sumDiff = 0L
        var count = 0L
        val pPx = prev.pixels
        val cPx = curr.pixels
        for (y in y0 until y1) {
            val row = y * w
            for (x in x0 until x1) {
                val idx = row + x
                val l1 = argbLuma(pPx[idx])
                val l2 = argbLuma(cPx[idx])
                sumDiff += abs(l1 - l2)
                count++
            }
        }
        if (count == 0L) return 0f
        return (sumDiff.toFloat() / (count.toFloat() * 255f)).coerceIn(0f, 1f)
    }

    fun measureVerticalScrollShift(
        prev: FrameSnapshot,
        curr: FrameSnapshot,
        workBoundsScreen: Rect
    ): ScrollShiftResult {
        val diffScore = computeDifferenceScore(prev, curr, workBoundsScreen)
        if (prev.width <= 0 || prev.height <= 0 || curr.width <= 0 || curr.height <= 0) {
            return ScrollShiftResult(0, 0f, diffScore)
        }
        if (prev.width != curr.width || prev.height != curr.height) {
            return ScrollShiftResult(0, 0f, diffScore)
        }
        if (workBoundsScreen.left >= workBoundsScreen.right ||
            workBoundsScreen.top >= workBoundsScreen.bottom
        ) {
            return ScrollShiftResult(0, 0f, diffScore)
        }

        val w = curr.width
        val h = curr.height
        val scaleX = if (curr.scaleX > 0f) curr.scaleX else 1f
        val scaleY = if (curr.scaleY > 0f) curr.scaleY else 1f

        val x0 = (workBoundsScreen.left / scaleX).toInt().coerceIn(0, w - 1)
        val y0 = (workBoundsScreen.top / scaleY).toInt().coerceIn(0, h - 1)
        val x1 = (workBoundsScreen.right / scaleX).roundToInt().coerceIn(x0 + 1, w)
        val y1 = (workBoundsScreen.bottom / scaleY).roundToInt().coerceIn(y0 + 1, h)
        val rw = x1 - x0
        val rh = y1 - y0
        if (rw < 8 || rh < 16) return ScrollShiftResult(0, 0f, diffScore)

        if (diffScore < 0.004f) {
            return ScrollShiftResult(0, 1f, diffScore)
        }

        // Convert work region to compact grayscale buffers (subsample X by 2 if wide).
        val colStep = if (rw >= 160) 2 else 1
        val sw = (rw + colStep - 1) / colStep
        val prevL = IntArray(rh * sw)
        val currL = IntArray(rh * sw)
        val pPx = prev.pixels
        val cPx = curr.pixels
        for (ry in 0 until rh) {
            val srcRow = (y0 + ry) * w + x0
            val dstRow = ry * sw
            var sx = 0
            var rx = 0
            while (rx < rw) {
                prevL[dstRow + sx] = argbLuma(pPx[srcRow + rx])
                currL[dstRow + sx] = argbLuma(cPx[srcRow + rx])
                sx++
                rx += colStep
            }
        }

        val minShift = -(rh * 0.15f).roundToInt()
        val maxShift = (rh * 0.75f).roundToInt()
        val minOverlap = (rh * 0.15f).roundToInt().coerceAtLeast(12)

        val zeroSad = computeBandedSad(prevL, currL, sw, rh, 0, rowStep = 2, minOverlap = minOverlap)

        // Coarse search at step 4px.
        var bestCoarseDy = 0
        var bestCoarseSad = Float.MAX_VALUE
        var sumSad = 0f
        var validShifts = 0

        var dy = minShift
        while (dy <= maxShift) {
            val sad = computeBandedSad(prevL, currL, sw, rh, dy, rowStep = 2, minOverlap = minOverlap)
            if (sad >= 0f) {
                sumSad += sad
                validShifts++
                val tieCloserToZero = abs(sad - bestCoarseSad) < 0.35f && abs(dy) < abs(bestCoarseDy)
                if (sad < bestCoarseSad - 0.35f || tieCloserToZero) {
                    bestCoarseSad = sad
                    bestCoarseDy = dy
                }
            }
            dy += 4
        }

        if (validShifts == 0 || bestCoarseSad == Float.MAX_VALUE) {
            return ScrollShiftResult(0, 0f, diffScore)
        }

        val avgSad = sumSad / validShifts.toFloat()

        // Fine refinement ±4px around coarse winner at step 1px.
        var bestDy = bestCoarseDy
        var bestSad = Float.MAX_VALUE
        val refStart = max(minShift, bestCoarseDy - 4)
        val refEnd = min(maxShift, bestCoarseDy + 4)
        for (ry in refStart..refEnd) {
            val sad = computeBandedSad(prevL, currL, sw, rh, ry, rowStep = 1, minOverlap = minOverlap)
            if (sad >= 0f) {
                val tieCloserToZero = abs(sad - bestSad) < 0.15f && abs(ry) < abs(bestDy)
                if (sad < bestSad - 0.15f || tieCloserToZero) {
                    bestSad = sad
                    bestDy = ry
                }
            }
        }
        if (bestSad == Float.MAX_VALUE) {
            bestDy = bestCoarseDy
            bestSad = bestCoarseSad
        }

        val confidence = if (bestDy == 0) {
            if (bestSad < 5f) {
                1f
            } else {
                ((avgSad - bestSad) / (avgSad + 1f)).coerceIn(0f, 1f)
            }
        } else {
            val effectiveZero = if (zeroSad >= 0f) zeroSad else avgSad
            val gainVsZero = ((effectiveZero - bestSad) / (effectiveZero + 1f)).coerceIn(0f, 1f)
            val gainVsAvg = ((avgSad - bestSad) / (avgSad + 1f)).coerceIn(0f, 1f)
            (0.55f * gainVsAvg + 0.45f * gainVsZero).coerceIn(0f, 1f)
        }

        val shiftScreenPx = (bestDy * scaleY).roundToInt()
        return ScrollShiftResult(
            shiftPx = shiftScreenPx,
            confidence = confidence,
            diffScore = diffScore
        )
    }

    /**
     * Computes mean SAD across 3 horizontal bands of the overlapping region for shift [dy],
     * skipping low-variance flat solid strips so flat areas cannot dominate correlation.
     * Positive [dy] corresponds to content moving upward (`curr[y]` matches `prev[y + dy]`).
     */
    private fun computeBandedSad(
        prevL: IntArray,
        currL: IntArray,
        sw: Int,
        rh: Int,
        dy: Int,
        rowStep: Int,
        minOverlap: Int
    ): Float {
        val currY0 = max(0, -dy)
        val currY1 = min(rh, rh - dy)
        val overlap = currY1 - currY0
        if (overlap < minOverlap) return -1f

        val bandCount = 3
        val bandH = overlap / bandCount
        if (bandH < 2) return -1f

        var weightedSadSum = 0.0
        var totalSamples = 0L
        var usedBands = 0

        for (b in 0 until bandCount) {
            val by0 = currY0 + b * bandH
            val by1 = if (b == bandCount - 1) currY1 else by0 + bandH

            // Check variance inside this band on curr to skip flat solid strips.
            var sumL = 0L
            var bandCountPx = 0L
            var y = by0
            while (y < by1) {
                val rowOff = y * sw
                var x = 0
                while (x < sw) {
                    sumL += currL[rowOff + x]
                    bandCountPx++
                    x += 2
                }
                y += max(rowStep, 2)
            }
            if (bandCountPx == 0L) continue
            val meanL = (sumL / bandCountPx).toInt()
            var madSum = 0L
            y = by0
            while (y < by1) {
                val rowOff = y * sw
                var x = 0
                while (x < sw) {
                    madSum += abs(currL[rowOff + x] - meanL)
                    x += 2
                }
                y += max(rowStep, 2)
            }
            val mad = madSum.toFloat() / bandCountPx.toFloat()
            if (mad < 3.5f) continue

            // Compute SAD for this textured band.
            var bandSad = 0L
            var bandSamples = 0L
            y = by0
            while (y < by1) {
                val cRow = y * sw
                val pRow = (y + dy) * sw
                for (x in 0 until sw) {
                    bandSad += abs(currL[cRow + x] - prevL[pRow + x])
                    bandSamples++
                }
                y += rowStep
            }
            if (bandSamples > 0L) {
                weightedSadSum += bandSad.toDouble()
                totalSamples += bandSamples
                usedBands++
            }
        }

        if (usedBands == 0 || totalSamples == 0L) return -1f
        return (weightedSadSum / totalSamples.toDouble()).toFloat()
    }

    private fun buildRadiiList(minR: Int, maxR: Int): IntArray {
        val list = ArrayList<Int>(8)
        var r = minR
        while (r < maxR) {
            list.add(r)
            r += 2
        }
        if (list.isEmpty() || list.last() != maxR) {
            list.add(maxR)
        }
        return list.toIntArray()
    }

    private fun scanRegion(
        s: DetectionScratch,
        radiiList: IntArray,
        minR: Int,
        maxR: Int,
        stride: Int,
        band: Int,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        workX0: Int,
        workY0: Int,
        workX1: Int,
        workY1: Int,
        fromTileHint: Boolean,
        out: MutableList<RawCandidate>
    ) {
        if (x0 >= x1 || y0 >= y1) return
        val w = s.width
        val h = s.height

        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                if (x >= workX0 && x < workX1 && y >= workY0 && y < workY1) {
                    var coarseHitR = -1
                    var coarseBestScore = 0f

                    for (ri in radiiList.indices) {
                        val r = radiiList[ri]
                        val off = (r * 0.28f).roundToInt().coerceIn(band + 2, 6)
                        if (x - r - off < 0 || x + r + off >= w ||
                            y - r - off < 0 || y + r + off >= h
                        ) {
                            continue
                        }
                        if (!passesFastCardinalPrecheck(s, x, y, r, off, band)) continue

                        val circleHit = scoreHollowCircle(s, x, y, r, off, band, isRefinement = false)
                        if (circleHit > coarseBestScore) {
                            coarseBestScore = circleHit
                            coarseHitR = r
                        }
                        val sqHit = scoreHollowSquare(s, x, y, r, off, band, isRefinement = false)
                        if (sqHit > coarseBestScore) {
                            coarseBestScore = sqHit
                            coarseHitR = r
                        }
                        val filledHit = scoreFilledShapeFast(s, x, y, r, off)
                        if (filledHit > coarseBestScore) {
                            coarseBestScore = filledHit
                            coarseHitR = r
                        }
                    }

                    if (coarseHitR > 0 && coarseBestScore >= 0.42f) {
                        val refined = refineCandidate(
                            s, x, y, coarseHitR, minR, maxR, fromTileHint
                        )
                        if (refined != null) {
                            out.add(refined)
                        }
                    }
                }
                x += stride
            }
            y += stride
        }
    }

    /**
     * Ultra-cheap 4-cardinal-direction filter rejecting flat solid areas and messy regions
     * without running full 16-angle ring or square scoring.
     */
    private fun passesFastCardinalPrecheck(
        s: DetectionScratch,
        cx: Int,
        cy: Int,
        r: Int,
        off: Int,
        band: Int
    ): Boolean {
        val w = s.width
        val luma = s.luma
        val pixels = s.pixels
        val minDiff = 18

        var brightHits = 0
        var darkHits = 0
        var filledInnerHits = 0
        var edgeColorHits = 0

        // Check 4 cardinal directions: (+r,0), (-r,0), (0,+r), (0,-r)
        val halfIn = (r * 0.52f).roundToInt().coerceAtLeast(2)

        for (dir in 0 until 4) {
            val dx = if (dir == 0) 1 else if (dir == 1) -1 else 0
            val dy = if (dir == 2) 1 else if (dir == 3) -1 else 0

            val inL = luma[(cy + dy * (r - off)) * w + (cx + dx * (r - off))]
            val outL = luma[(cy + dy * (r + off)) * w + (cx + dx * (r + off))]

            var maxRing = 0
            var minRing = 255
            for (d in -band..band) {
                val rl = luma[(cy + dy * (r + d)) * w + (cx + dx * (r + d))]
                if (rl > maxRing) maxRing = rl
                if (rl < minRing) minRing = rl
            }

            if (maxRing - inL >= minDiff && maxRing - outL >= minDiff) brightHits++
            if (inL - minRing >= minDiff && outL - minRing >= minDiff) darkHits++

            val ic = pixels[(cy + dy * halfIn) * w + (cx + dx * halfIn)]
            val oc = pixels[(cy + dy * (r + off)) * w + (cx + dx * (r + off))]
            val rc = pixels[(cy + dy * r) * w + (cx + dx * r)]
            val il = argbLuma(ic)
            val sat = argbSaturation(ic)
            if (sat >= 0.36f || il >= 205 || il <= 48) {
                filledInnerHits++
            }
            if (colorDist(ic, oc) >= 48 || colorDist(ic, rc) >= 75) {
                edgeColorHits++
            }
        }

        return brightHits >= 3 || darkHits >= 3 || (filledInnerHits >= 3 && edgeColorHits >= 3)
    }

    private fun refineCandidate(
        s: DetectionScratch,
        baseX: Int,
        baseY: Int,
        baseR: Int,
        minR: Int,
        maxR: Int,
        fromTileHint: Boolean
    ): RawCandidate? {
        val w = s.width
        val h = s.height

        var bestScore = 0f
        var bestCx = baseX
        var bestCy = baseY
        var bestR = baseR
        var bestShape = VisualBoxShape.CIRCLE
        var bestSelected = false

        val rLo = max(minR, baseR - 2)
        val rHi = min(maxR, baseR + 2)

        for (ry in (baseY - 3)..(baseY + 3)) {
            for (rx in (baseX - 3)..(baseX + 3)) {
                for (r in rLo..rHi) {
                    val off = (r * 0.28f).roundToInt().coerceIn(3, 5)
                    if (rx - r - off < 0 || rx + r + off >= w ||
                        ry - r - off < 0 || ry + r + off >= h
                    ) {
                        continue
                    }

                    // 1. Filled selected circle (also handles white-ringed blue/green selected circles!)
                    val filledCircleScore = scoreFilledCircleStrict(s, rx, ry, r, off)
                    if (filledCircleScore > bestScore) {
                        bestScore = filledCircleScore
                        bestCx = rx
                        bestCy = ry
                        bestR = r
                        bestShape = VisualBoxShape.CIRCLE
                        bestSelected = true
                    }

                    // 2. Filled selected square / rounded-square checkbox
                    val filledSqScore = scoreFilledSquareStrict(s, rx, ry, r, off)
                    if (filledSqScore > bestScore) {
                        bestScore = filledSqScore
                        bestCx = rx
                        bestCy = ry
                        bestR = r
                        bestShape = VisualBoxShape.SQUARE
                        bestSelected = true
                    }

                    // 3. Hollow circle (unselected or white-outlined)
                    val hollowCircleScore = scoreHollowCircle(s, rx, ry, r, off, band = 1, isRefinement = true)
                    if (hollowCircleScore > bestScore) {
                        val isSel = classifyHollowInteriorSelected(s, rx, ry, (r * 0.68f).roundToInt(), isSquare = false)
                        bestScore = hollowCircleScore
                        bestCx = rx
                        bestCy = ry
                        bestR = r
                        bestShape = VisualBoxShape.CIRCLE
                        bestSelected = isSel
                    }

                    // 4. Hollow square / rounded-square checkbox
                    val hollowSqScore = scoreHollowSquare(s, rx, ry, r, off, band = 1, isRefinement = true)
                    if (hollowSqScore > bestScore) {
                        val isSel = classifyHollowInteriorSelected(s, rx, ry, (r * 0.68f).roundToInt(), isSquare = true)
                        bestScore = hollowSqScore
                        bestCx = rx
                        bestCy = ry
                        bestR = r
                        bestShape = VisualBoxShape.SQUARE
                        bestSelected = isSel
                    }
                }
            }
        }

        if (bestScore < MIN_CONFIDENCE) return null
        return RawCandidate(
            cx = bestCx,
            cy = bestCy,
            halfSize = bestR,
            isSelected = bestSelected,
            shape = bestShape,
            confidence = bestScore.coerceIn(0f, 1f),
            fromTileHint = fromTileHint
        )
    }

    /**
     * Scores a hollow circle ring at (cx, cy) with radius r.
     * Supports both bright (white/light-gray) rings on dark/photo backgrounds
     * and dark/gray outlined rings on white/light backgrounds.
     */
    private fun scoreHollowCircle(
        s: DetectionScratch,
        cx: Int,
        cy: Int,
        r: Int,
        off: Int,
        band: Int,
        isRefinement: Boolean
    ): Float {
        val w = s.width
        val h = s.height
        val luma = s.luma
        val ringL = s.ringL
        val inL = s.inL
        val outL = s.outL
        val passB = s.passBright
        val passD = s.passDark
        val minDiff = if (isRefinement) 22 else 20

        var bCount = 0
        var dCount = 0
        var bDiffSum = 0
        var dDiffSum = 0
        var bQuad = 0
        var dQuad = 0

        for (i in 0 until NUM_ANGLES) {
            val cosA = COS16[i]
            val sinA = SIN16[i]

            val ix = (cx + (r - off) * cosA).roundToInt()
            val iy = (cy + (r - off) * sinA).roundToInt()
            val ox = (cx + (r + off) * cosA).roundToInt()
            val oy = (cy + (r + off) * sinA).roundToInt()
            if (ix < 0 || ix >= w || iy < 0 || iy >= h || ox < 0 || ox >= w || oy < 0 || oy >= h) {
                passB[i] = false
                passD[i] = false
                continue
            }

            val il = luma[iy * w + ix]
            val ol = luma[oy * w + ox]
            inL[i] = il
            outL[i] = ol

            var rMax = 0
            var rMin = 255
            val exX = (cx + r * cosA).roundToInt().coerceIn(0, w - 1)
            val exY = (cy + r * sinA).roundToInt().coerceIn(0, h - 1)
            val exactL = luma[exY * w + exX]
            rMax = exactL
            rMin = exactL

            if (band > 0) {
                for (d in -band..band) {
                    if (d == 0) continue
                    val rx = (cx + (r + d) * cosA).roundToInt()
                    val ry = (cy + (r + d) * sinA).roundToInt()
                    if (rx in 0 until w && ry in 0 until h) {
                        val rl = luma[ry * w + rx]
                        if (rl > rMax) rMax = rl
                        if (rl < rMin) rMin = rl
                    }
                }
            }

            val bDiff = min(rMax - il, rMax - ol)
            val dDiff = min(il - rMin, ol - rMin)

            if (bDiff >= minDiff) {
                passB[i] = true
                ringL[i] = rMax
                bCount++
                bDiffSum += min(bDiff, 140)
                bQuad = bQuad or (1 shl (i ushr 2))
            } else {
                passB[i] = false
            }

            if (dDiff >= minDiff) {
                passD[i] = true
                if (!passB[i]) ringL[i] = rMin
                dCount++
                dDiffSum += min(dDiff, 140)
                dQuad = dQuad or (1 shl (i ushr 2))
            } else {
                passD[i] = false
            }
        }

        val minHits = if (isRefinement) 11 else 10
        val tryBright = bCount >= minHits && bQuad == 0b1111
        val tryDark = dCount >= minHits && dQuad == 0b1111
        if (!tryBright && !tryDark) return 0f

        val isBright = if (tryBright && tryDark) bDiffSum >= dDiffSum else tryBright
        val count = if (isBright) bCount else dCount
        val passArr = if (isBright) passB else passD
        val diffSum = if (isBright) bDiffSum else dDiffSum

        // Recompute exact selected-polarity ring values for uniformity check.
        val sb = s.sortBuf
        var m = 0
        for (i in 0 until NUM_ANGLES) {
            if (!passArr[i]) continue
            val cosA = COS16[i]
            val sinA = SIN16[i]
            var bestL = luma[(cy + r * sinA).roundToInt().coerceIn(0, h - 1) * w +
                (cx + r * cosA).roundToInt().coerceIn(0, w - 1)]
            if (band > 0) {
                for (d in -band..band) {
                    if (d == 0) continue
                    val rx = (cx + (r + d) * cosA).roundToInt()
                    val ry = (cy + (r + d) * sinA).roundToInt()
                    if (rx in 0 until w && ry in 0 until h) {
                        val rl = luma[ry * w + rx]
                        if (isBright && rl > bestL) bestL = rl
                        if (!isBright && rl < bestL) bestL = rl
                    }
                }
            }
            ringL[i] = bestL
            sb[m++] = bestL
        }

        if (m < minHits) return 0f
        val medRing = medianOf(sb, m)

        // Check luminance uniformity along passing ring points.
        var uniformCount = 0
        var madSum = 0
        for (i in 0 until m) {
            val d = abs(sb[i] - medRing)
            madSum += d
            if (d <= 44) uniformCount++
        }
        val uniformRatio = uniformCount.toFloat() / m.toFloat()
        val mad = madSum.toFloat() / m.toFloat()
        if (uniformRatio < 0.72f || mad > 36f) return 0f

        // Quadrant balance: each quadrant needs >= 2 hits on refinement (or >=1 when close to edge).
        var fullQuadrants = 0
        for (q in 0 until 4) {
            var qHits = 0
            for (k in 0 until 4) {
                if (passArr[q * 4 + k]) qHits++
            }
            if (qHits >= 2) fullQuadrants++
        }
        if (isRefinement && fullQuadrants < 3) return 0f

        // Reject solid-filled blobs or horizontal/vertical bars crossing the center.
        val centerL = luma[cy * w + cx]
        if (isBright && medRing < 105) return 0f
        if (!isBright && medRing > 195) return 0f
        if (isRefinement && abs(centerL - medRing) < 12 && count < 13) return 0f

        // Also reward exact-radius alignment during refinement so center locks precisely.
        var exactBonus = 0f
        if (isRefinement) {
            var exactHits = 0
            for (i in 0 until NUM_ANGLES) {
                val exX = (cx + r * COS16[i]).roundToInt().coerceIn(0, w - 1)
                val exY = (cy + r * SIN16[i]).roundToInt().coerceIn(0, h - 1)
                val exL = luma[exY * w + exX]
                val diff = if (isBright) min(exL - inL[i], exL - outL[i]) else min(inL[i] - exL, outL[i] - exL)
                if (diff >= minDiff) exactHits++
            }
            exactBonus = 0.08f * (exactHits.toFloat() / NUM_ANGLES.toFloat())
        }

        val hitRatio = count.toFloat() / NUM_ANGLES.toFloat()
        val avgContrast = (diffSum.toFloat() / count.toFloat() / 90f).coerceIn(0f, 1f)
        val unifScore = (1f - mad / 48f).coerceIn(0f, 1f)
        return (0.40f * hitRatio + 0.30f * avgContrast + 0.22f * unifScore + exactBonus)
            .coerceIn(0f, 1f)
    }

    /**
     * Scores a hollow square or rounded-square checkbox at (cx, cy) with half-side h.
     * Samples 5 straight-edge points per side (20 total) and rejects circles using diagonal corners.
     */
    private fun scoreHollowSquare(
        s: DetectionScratch,
        cx: Int,
        cy: Int,
        half: Int,
        off: Int,
        band: Int,
        isRefinement: Boolean
    ): Float {
        val w = s.width
        val hImg = s.height
        val luma = s.luma
        val borderL = s.sqBorderL
        val inL = s.sqInL
        val outL = s.sqOutL
        val minDiff = if (isRefinement) 22 else 20

        var bTotal = 0
        var dTotal = 0
        var bDiffSum = 0
        var dDiffSum = 0
        var bEdgesGood = 0
        var dEdgesGood = 0

        var idx = 0
        for (edge in 0 until 4) {
            var eBright = 0
            var eDark = 0
            for (k in 0 until 5) {
                val t = EDGE_OFFSETS[k]
                val along = (t * half).roundToInt()

                // Compute edge point, inward offset, outward offset.
                val bx: Int
                val by: Int
                val nx: Int
                val ny: Int
                when (edge) {
                    0 -> { bx = cx + along; by = cy - half; nx = 0; ny = -1 } // top
                    1 -> { bx = cx + along; by = cy + half; nx = 0; ny = 1 }  // bottom
                    2 -> { bx = cx - half; by = cy + along; nx = -1; ny = 0 } // left
                    else -> { bx = cx + half; by = cy + along; nx = 1; ny = 0 } // right
                }

                val ox = bx + nx * off
                val oy = by + ny * off
                val ix = bx - nx * off
                val iy = by - ny * off
                if (ox < 0 || ox >= w || oy < 0 || oy >= hImg || ix < 0 || ix >= w || iy < 0 || iy >= hImg) {
                    borderL[idx] = -1
                    inL[idx] = 0
                    outL[idx] = 0
                    idx++
                    continue
                }

                val il = luma[iy * w + ix]
                val ol = luma[oy * w + ox]
                inL[idx] = il
                outL[idx] = ol

                val exactL = luma[by.coerceIn(0, hImg - 1) * w + bx.coerceIn(0, w - 1)]
                var bMax = exactL
                var bMin = exactL
                if (band > 0) {
                    for (d in -band..band) {
                        if (d == 0) continue
                        val sx = bx + nx * d
                        val sy = by + ny * d
                        if (sx in 0 until w && sy in 0 until hImg) {
                            val sl = luma[sy * w + sx]
                            if (sl > bMax) bMax = sl
                            if (sl < bMin) bMin = sl
                        }
                    }
                }

                val bDiff = min(bMax - il, bMax - ol)
                val dDiff = min(il - bMin, ol - bMin)
                if (bDiff >= minDiff) {
                    eBright++
                    bTotal++
                    bDiffSum += min(bDiff, 140)
                }
                if (dDiff >= minDiff) {
                    eDark++
                    dTotal++
                    dDiffSum += min(dDiff, 140)
                }
                borderL[idx] = if (bDiff >= dDiff) bMax else bMin
                idx++
            }
            if (eBright >= 3) bEdgesGood++
            if (eDark >= 3) dEdgesGood++
        }

        val minHits = if (isRefinement) 16 else 14
        val tryBright = bTotal >= minHits && bEdgesGood == 4
        val tryDark = dTotal >= minHits && dEdgesGood == 4
        if (!tryBright && !tryDark) return 0f

        val isBright = if (tryBright && tryDark) bDiffSum >= dDiffSum else tryBright
        val totalHits = if (isBright) bTotal else dTotal
        val diffSum = if (isBright) bDiffSum else dDiffSum

        // Recompute chosen polarity border values for uniformity check.
        val sb = s.sortBuf
        var m = 0
        for (edge in 0 until 4) {
            for (k in 0 until 5) {
                val along = (EDGE_OFFSETS[k] * half).roundToInt()
                val bx: Int
                val by: Int
                val nx: Int
                val ny: Int
                when (edge) {
                    0 -> { bx = cx + along; by = cy - half; nx = 0; ny = -1 }
                    1 -> { bx = cx + along; by = cy + half; nx = 0; ny = 1 }
                    2 -> { bx = cx - half; by = cy + along; nx = -1; ny = 0 }
                    else -> { bx = cx + half; by = cy + along; nx = 1; ny = 0 }
                }
                var bestL = luma[by.coerceIn(0, hImg - 1) * w + bx.coerceIn(0, w - 1)]
                if (band > 0) {
                    for (d in -band..band) {
                        if (d == 0) continue
                        val sx = bx + nx * d
                        val sy = by + ny * d
                        if (sx in 0 until w && sy in 0 until hImg) {
                            val sl = luma[sy * w + sx]
                            if (isBright && sl > bestL) bestL = sl
                            if (!isBright && sl < bestL) bestL = sl
                        }
                    }
                }
                val i = edge * 5 + k
                val diff = if (isBright) min(bestL - inL[i], bestL - outL[i]) else min(inL[i] - bestL, outL[i] - bestL)
                if (diff >= minDiff) {
                    sb[m++] = bestL
                }
            }
        }
        if (m < minHits) return 0f

        val medBorder = medianOf(sb, m)
        var madSum = 0
        var unifHits = 0
        for (i in 0 until m) {
            val d = abs(sb[i] - medBorder)
            madSum += d
            if (d <= 40) unifHits++
        }
        val mad = madSum.toFloat() / m.toFloat()
        if (unifHits.toFloat() / m.toFloat() < 0.75f || mad > 32f) return 0f

        if (isBright && medBorder < 105) return 0f
        if (!isBright && medBorder > 195) return 0f

        // Circle vs Square disambiguation:
        // On a circle of radius `half`, the border passes through `(±0.707*half, ±0.707*half)`.
        // On a square or rounded-square, `(±0.707*half, ±0.707*half)` is clearly INSIDE the box.
        if (isRefinement) {
            val dPos = (half * DIAG_UNIT).roundToInt()
            var diagBorderMatches = 0
            for (sy in -1..1 step 2) {
                for (sx in -1..1 step 2) {
                    val px = cx + sx * dPos
                    val py = cy + sy * dPos
                    if (px in 0 until w && py in 0 until hImg) {
                        val dl = luma[py * w + px]
                        if (abs(dl - medBorder) <= 28) {
                            val inD = (half * 0.50f).roundToInt()
                            val il = luma[(cy + sy * inD) * w + (cx + sx * inD)]
                            if ((isBright && dl - il >= 20) || (!isBright && il - dl >= 20)) {
                                diagBorderMatches++
                            }
                        }
                    }
                }
            }
            if (diagBorderMatches >= 3) return 0f
        }

        val hitRatio = totalHits.toFloat() / 20f
        val avgContrast = (diffSum.toFloat() / totalHits.toFloat() / 90f).coerceIn(0f, 1f)
        val unifScore = (1f - mad / 42f).coerceIn(0f, 1f)
        // Slight edge preference for exact straight-edge squares when both score similarly.
        val exactEdgeBonus = if (isRefinement && totalHits >= 18) 0.08f else 0f
        return (0.42f * hitRatio + 0.28f * avgContrast + 0.22f * unifScore + exactEdgeBonus)
            .coerceIn(0f, 1f)
    }

    /**
     * Quick coarse check for a filled accented/white/black selection circle or square.
     */
    private fun scoreFilledShapeFast(
        s: DetectionScratch,
        cx: Int,
        cy: Int,
        r: Int,
        off: Int
    ): Float {
        val w = s.width
        val pixels = s.pixels
        val inR = (r * 0.68f).roundToInt().coerceAtLeast(3)
        var satCount = 0
        var brightDiskCount = 0
        var darkDiskCount = 0
        var edgeHits = 0
        for (i in 0 until 8) {
            val idx = i * 2
            val cosA = COS16[idx]
            val sinA = SIN16[idx]
            val ic = pixels[(cy + (inR * sinA).roundToInt()) * w + (cx + (inR * cosA).roundToInt())]
            val oc = pixels[(cy + ((r + off) * sinA).roundToInt()) * w + (cx + ((r + off) * cosA).roundToInt())]
            val sat = argbSaturation(ic)
            val il = argbLuma(ic)
            if (sat >= 0.40f) satCount++
            if (il >= 210 && sat <= 0.20f) brightDiskCount++
            if (il <= 45 && sat <= 0.28f) darkDiskCount++
            if (colorDist(ic, oc) >= 48) edgeHits++
        }
        val isDiskLike = satCount >= 5 || brightDiskCount >= 5 || darkDiskCount >= 5
        if (!isDiskLike || edgeHits < 5) return 0f
        return 0.50f
    }

    /**
     * Scores a filled selected circle (saturated accent color, white, or black disk)
     * with a crisp circular outer boundary (with or without a white outer border ring)
     * AND a contrasting interior checkmark stroke.
     */
    private fun scoreFilledCircleStrict(
        s: DetectionScratch,
        cx: Int,
        cy: Int,
        r: Int,
        off: Int
    ): Float {
        val w = s.width
        val h = s.height
        val pixels = s.pixels
        val inR = (r * 0.72f).roundToInt().coerceAtLeast(3)

        val dColors = s.diskInColors
        val dr = s.diskR
        val dg = s.diskG
        val db = s.diskB
        var validIn = 0

        for (i in 0 until NUM_ANGLES) {
            val ix = cx + (inR * COS16[i]).roundToInt()
            val iy = cy + (inR * SIN16[i]).roundToInt()
            if (ix !in 0 until w || iy !in 0 until h) return 0f
            val c = pixels[iy * w + ix]
            dColors[i] = c
            dr[i] = (c ushr 16) and 0xFF
            dg[i] = (c ushr 8) and 0xFF
            db[i] = c and 0xFF
            validIn++
        }
        if (validIn < NUM_ANGLES) return 0f

        val medR = medianOf(dr, NUM_ANGLES)
        val medG = medianOf(dg, NUM_ANGLES)
        val medB = medianOf(db, NUM_ANGLES)
        val domColor = (0xFF shl 24) or (medR shl 16) or (medG shl 8) or medB
        val domLuma = argbLuma(domColor)
        val domSat = argbSaturation(domColor)

        val isAccent = domSat >= 0.42f
        val isWhiteDisk = domLuma >= 210 && domSat <= 0.18f
        val isDarkDisk = domLuma <= 45 && domSat <= 0.28f
        if (!isAccent && !isWhiteDisk && !isDarkDisk) return 0f

        // Disk color uniformity at r*0.72.
        var uniformCount = 0
        for (i in 0 until NUM_ANGLES) {
            if (colorDist(dColors[i], domColor) <= 85) uniformCount++
        }
        if (uniformCount < 11) return 0f

        // Sharp circular boundary against outside (or white outer border ring).
        var edgeHits = 0
        var quadMask = 0
        var distSum = 0
        for (i in 0 until NUM_ANGLES) {
            val cosA = COS16[i]
            val sinA = SIN16[i]
            val ox = (cx + (r + off) * cosA).roundToInt()
            val oy = (cy + (r + off) * sinA).roundToInt()
            val rx = (cx + r * cosA).roundToInt()
            val ry = (cy + r * sinA).roundToInt()
            if (ox !in 0 until w || oy !in 0 until h || rx !in 0 until w || ry !in 0 until h) continue
            val oc = pixels[oy * w + ox]
            val rc = pixels[ry * w + rx]
            val dOut = colorDist(domColor, oc)
            val dRing = colorDist(domColor, rc)
            val dRingOut = colorDist(rc, oc)
            val crispBoundary = dOut >= 52 || (dRing >= 85 && dRingOut >= 60)
            if (crispBoundary) {
                edgeHits++
                quadMask = quadMask or (1 shl (i ushr 2))
                distSum += min(max(dOut, dRing), 260)
            }
        }
        if (edgeHits < 11 || quadMask != 0b1111) return 0f

        // Verify a contrasting checkmark stroke inside the center (rejects plain solid dots).
        val tickRatio = measureCheckmarkStrokeRatio(s, cx, cy, (r * 0.58f).roundToInt(), domColor, domLuma, isCircle = true)
        if (tickRatio < 0.03f || tickRatio > 0.45f) return 0f

        // Make sure corners outside circle (`1.13 * r`) are NOT the same filled disk color (separates squares).
        var outerCornerSame = 0
        val cornerOffset = (r * 0.80f).roundToInt()
        for (sy in -1..1 step 2) {
            for (sx in -1..1 step 2) {
                val px = cx + sx * cornerOffset
                val py = cy + sy * cornerOffset
                if (px in 0 until w && py in 0 until h) {
                    if (colorDist(pixels[py * w + px], domColor) <= 55) {
                        outerCornerSame++
                    }
                }
            }
        }
        if (outerCornerSame >= 3) return 0f

        val unifRatio = uniformCount.toFloat() / NUM_ANGLES.toFloat()
        val edgeRatio = edgeHits.toFloat() / NUM_ANGLES.toFloat()
        val contrastScore = (distSum.toFloat() / edgeHits.toFloat() / 160f).coerceIn(0f, 1f)
        val tickScore = if (tickRatio in 0.05f..0.32f) 1f else 0.72f
        return (0.30f * unifRatio + 0.32f * edgeRatio + 0.22f * contrastScore + 0.16f * tickScore)
            .coerceIn(0f, 1f)
    }

    /**
     * Scores a filled selected square / rounded-square checkbox with contrasting checkmark stroke.
     */
    private fun scoreFilledSquareStrict(
        s: DetectionScratch,
        cx: Int,
        cy: Int,
        half: Int,
        off: Int
    ): Float {
        val w = s.width
        val hImg = s.height
        val pixels = s.pixels
        val inHalf = (half * 0.72f).roundToInt().coerceAtLeast(3)

        val dr = s.diskR
        val dg = s.diskG
        val db = s.diskB
        val inColors = s.sqInColors
        val outColors = s.sqOutColors
        val bColors = s.sqBorderColors

        var idx = 0
        for (edge in 0 until 4) {
            for (k in 0 until 5) {
                val alongIn = (EDGE_OFFSETS[k] * inHalf).roundToInt()
                val alongEdge = (EDGE_OFFSETS[k] * half).roundToInt()
                val ix: Int
                val iy: Int
                val bx: Int
                val by: Int
                val ox: Int
                val oy: Int
                when (edge) {
                    0 -> { ix = cx + alongIn; iy = cy - inHalf; bx = cx + alongEdge; by = cy - half; ox = bx; oy = by - off }
                    1 -> { ix = cx + alongIn; iy = cy + inHalf; bx = cx + alongEdge; by = cy + half; ox = bx; oy = by + off }
                    2 -> { ix = cx - inHalf; iy = cy + alongIn; bx = cx - half; by = cy + alongEdge; ox = bx - off; oy = by }
                    else -> { ix = cx + inHalf; iy = cy + alongIn; bx = cx + half; by = cy + alongEdge; ox = bx + off; oy = by }
                }
                if (ox !in 0 until w || oy !in 0 until hImg || ix !in 0 until w || iy !in 0 until hImg) return 0f
                inColors[idx] = pixels[iy * w + ix]
                bColors[idx] = pixels[by.coerceIn(0, hImg - 1) * w + bx.coerceIn(0, w - 1)]
                outColors[idx] = pixels[oy * w + ox]
                idx++
            }
        }

        // Median dominant color across all 20 interior edge samples (symmetric on 4 edges).
        for (i in 0 until 20) {
            val c = inColors[i]
            dr[i] = (c ushr 16) and 0xFF
            dg[i] = (c ushr 8) and 0xFF
            db[i] = c and 0xFF
        }
        val medR = medianOf(dr, 20)
        val medG = medianOf(dg, 20)
        val medB = medianOf(db, 20)
        val domColor = (0xFF shl 24) or (medR shl 16) or (medG shl 8) or medB
        val domLuma = argbLuma(domColor)
        val domSat = argbSaturation(domColor)

        val isAccent = domSat >= 0.42f
        val isWhiteBox = domLuma >= 210 && domSat <= 0.18f
        val isDarkBox = domLuma <= 45 && domSat <= 0.28f
        if (!isAccent && !isWhiteBox && !isDarkBox) return 0f

        var unifCount = 0
        var edgeHits = 0
        var edgesGood = 0
        var distSum = 0

        for (edge in 0 until 4) {
            var eHits = 0
            for (k in 0 until 5) {
                val i = edge * 5 + k
                if (colorDist(inColors[i], domColor) <= 85) unifCount++
                val dOut = colorDist(domColor, outColors[i])
                val dRing = colorDist(domColor, bColors[i])
                val dRingOut = colorDist(bColors[i], outColors[i])
                if (dOut >= 52 || (dRing >= 85 && dRingOut >= 60)) {
                    eHits++
                    edgeHits++
                    distSum += min(max(dOut, dRing), 260)
                }
            }
            if (eHits >= 3) edgesGood++
        }
        if (unifCount < 14 || edgeHits < 14 || edgesGood < 4) return 0f

        // Corner check: filled square must contain domColor near `(±0.80*half, ±0.80*half)`.
        var cornerSame = 0
        val cOff = (half * 0.80f).roundToInt()
        for (sy in -1..1 step 2) {
            for (sx in -1..1 step 2) {
                val px = cx + sx * cOff
                val py = cy + sy * cOff
                if (px in 0 until w && py in 0 until hImg) {
                    if (colorDist(pixels[py * w + px], domColor) <= 60) cornerSame++
                }
            }
        }
        if (cornerSame < 3) return 0f

        val tickRatio = measureCheckmarkStrokeRatio(s, cx, cy, (half * 0.58f).roundToInt(), domColor, domLuma, isCircle = false)
        if (tickRatio < 0.03f || tickRatio > 0.45f) return 0f

        val unifRatio = unifCount.toFloat() / 20f
        val edgeRatio = edgeHits.toFloat() / 20f
        val contrastScore = (distSum.toFloat() / edgeHits.toFloat() / 160f).coerceIn(0f, 1f)
        val tickScore = if (tickRatio in 0.05f..0.32f) 1f else 0.72f
        return (0.30f * unifRatio + 0.32f * edgeRatio + 0.22f * contrastScore + 0.16f * tickScore)
            .coerceIn(0f, 1f)
    }

    /**
     * Secondary check for hollow outlined checkboxes/circles sitting on a uniform background
     * that contain a crisp contrasting checkmark stroke inside (e.g. hollow checked box on white list).
     */
    private fun classifyHollowInteriorSelected(
        s: DetectionScratch,
        cx: Int,
        cy: Int,
        inRadius: Int,
        isSquare: Boolean
    ): Boolean {
        if (inRadius < 4) return false
        val w = s.width
        val h = s.height
        val pixels = s.pixels
        val dr = s.diskR
        val dg = s.diskG
        val db = s.diskB
        var n = 0

        for (i in 0 until NUM_ANGLES) {
            val ix = cx + (inRadius * COS16[i]).roundToInt()
            val iy = cy + (inRadius * SIN16[i]).roundToInt()
            if (ix in 0 until w && iy in 0 until h) {
                val c = pixels[iy * w + ix]
                dr[n] = (c ushr 16) and 0xFF
                dg[n] = (c ushr 8) and 0xFF
                db[n] = c and 0xFF
                n++
            }
        }
        if (n < 12) return false

        val domColor = (0xFF shl 24) or (medianOf(dr, n) shl 16) or (medianOf(dg, n) shl 8) or medianOf(db, n)
        val domLuma = argbLuma(domColor)

        // Require a very uniform interior ring so textured photo thumbnails are never misclassified.
        var unif = 0
        for (i in 0 until n) {
            val c = (0xFF shl 24) or (dr[i] shl 16) or (dg[i] shl 8) or db[i]
            if (colorDist(c, domColor) <= 45) unif++
        }
        if (unif.toFloat() / n.toFloat() < 0.75f) return false

        val tickRatio = measureCheckmarkStrokeRatio(
            s, cx, cy, (inRadius * 0.85f).roundToInt(), domColor, domLuma, isCircle = !isSquare
        )
        return tickRatio in 0.04f..0.38f
    }

    /**
     * Measures fraction of interior pixels strongly contrasting with [domColor]
     * with consistent polarity (white tick on dark/accent disk, or dark tick on light disk).
     */
    private fun measureCheckmarkStrokeRatio(
        s: DetectionScratch,
        cx: Int,
        cy: Int,
        span: Int,
        domColor: Int,
        domLuma: Int,
        isCircle: Boolean
    ): Float {
        if (span < 3) return 0f
        val w = s.width
        val h = s.height
        val pixels = s.pixels
        val spanSq = span * span

        var total = 0
        var lighter = 0
        var darker = 0
        val step = if (span >= 12) 2 else 1

        var dy = -span
        while (dy <= span) {
            val py = cy + dy
            if (py in 0 until h) {
                var dx = -span
                while (dx <= span) {
                    val px = cx + dx
                    if (px in 0 until w && (!isCircle || dx * dx + dy * dy <= spanSq)) {
                        val c = pixels[py * w + px]
                        val l = argbLuma(c)
                        val cDist = colorDist(c, domColor)
                        total++
                        if (l - domLuma >= 55 || (cDist >= 110 && l > domLuma + 25)) {
                            lighter++
                        } else if (domLuma - l >= 55 || (cDist >= 110 && l < domLuma - 25)) {
                            darker++
                        }
                    }
                    dx += step
                }
            }
            dy += step
        }
        if (total == 0) return 0f
        val dominantTick = max(lighter, darker)
        val minorNoise = min(lighter, darker)
        // Reject noisy mixed-polarity interiors (e.g., busy photo details).
        if (minorNoise > dominantTick / 2 && minorNoise > 2) return 0f
        return dominantTick.toFloat() / total.toFloat()
    }

    private fun applyNms(candidates: List<RawCandidate>, minDistPx: Float): List<RawCandidate> {
        if (candidates.size <= 1) return candidates
        val sorted = candidates.sortedByDescending { it.confidence }
        val kept = ArrayList<RawCandidate>(min(sorted.size, 64))
        for (c in sorted) {
            var suppressed = false
            for (k in kept) {
                if (hypot((c.cx - k.cx).toFloat(), (c.cy - k.cy).toFloat()) < minDistPx) {
                    suppressed = true
                    break
                }
            }
            if (!suppressed) kept.add(c)
        }
        return kept
    }

    private fun sortReadingOrder(
        candidates: List<VisualBoxCandidate>,
        rowBandPx: Float
    ): List<VisualBoxCandidate> {
        if (candidates.size <= 1) return candidates
        val byY = candidates.sortedBy { it.y }
        val rows = ArrayList<ArrayList<VisualBoxCandidate>>()
        var currentRow = ArrayList<VisualBoxCandidate>()
        var anchorY = byY[0].y
        currentRow.add(byY[0])
        for (i in 1 until byY.size) {
            val c = byY[i]
            if (c.y - anchorY <= rowBandPx) {
                currentRow.add(c)
            } else {
                rows.add(currentRow)
                currentRow = ArrayList()
                currentRow.add(c)
                anchorY = c.y
            }
        }
        rows.add(currentRow)

        val result = ArrayList<VisualBoxCandidate>(candidates.size)
        for (row in rows) {
            row.sortBy { it.x }
            result.addAll(row)
        }
        return result
    }

    private fun medianOf(arr: IntArray, count: Int): Int {
        if (count <= 0) return 0
        if (count == 1) return arr[0]
        // Insertion sort on tiny array (<= 20 items) avoids allocations.
        for (i in 1 until count) {
            val key = arr[i]
            var j = i - 1
            while (j >= 0 && arr[j] > key) {
                arr[j + 1] = arr[j]
                j--
            }
            arr[j + 1] = key
        }
        return arr[count / 2]
    }

    private fun argbLuma(argb: Int): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return (77 * r + 150 * g + 29 * b) ushr 8
    }

    private fun argbSaturation(argb: Int): Float {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val maxC = max(r, max(g, b))
        if (maxC == 0) return 0f
        val minC = min(r, min(g, b))
        return (maxC - minC).toFloat() / maxC.toFloat()
    }

    private fun colorDist(c1: Int, c2: Int): Int {
        val dr = ((c1 ushr 16) and 0xFF) - ((c2 ushr 16) and 0xFF)
        val dg = ((c1 ushr 8) and 0xFF) - ((c2 ushr 8) and 0xFF)
        val db = (c1 and 0xFF) - (c2 and 0xFF)
        return abs(dr) + abs(dg) + abs(db)
    }
}
