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
    private const val MIN_CONFIDENCE_HINT = 0.48f
    private const val HIGH_CONFIDENCE_HINT_ALONE = 0.78f
    private const val DEFAULT_MAX_WIDTH = 540

    private const val HYP_NONE = 0
    private const val HYP_HOLLOW_CIRCLE = 1
    private const val HYP_HOLLOW_SQUARE = 2
    private const val HYP_FILLED_SHAPE = 3

    private const val PRECHECK_BRIGHT = 1
    private const val PRECHECK_DARK = 2
    private const val PRECHECK_FILLED = 4

    // Center-first refinement order so high-confidence peaks skip outer/corner checks early.
    private val REFINE_OFFSETS = intArrayOf(0, -1, 1, -2, 2)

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

    private data class CoordCluster(
        val center: Float,
        val count: Int
    )

    private class DetectionScratch(
        val pixels: IntArray,
        val luma: IntArray,
        val width: Int,
        val height: Int
    ) {
        val ringMaxL = IntArray(NUM_ANGLES)
        val ringMinL = IntArray(NUM_ANGLES)
        val ringExactL = IntArray(NUM_ANGLES)
        val inL = IntArray(NUM_ANGLES)
        val outL = IntArray(NUM_ANGLES)
        val passBright = BooleanArray(NUM_ANGLES)
        val passDark = BooleanArray(NUM_ANGLES)

        val sqBorderMaxL = IntArray(20)
        val sqBorderMinL = IntArray(20)
        val sqInL = IntArray(20)
        val sqOutL = IntArray(20)
        val sqInColors = IntArray(20)
        val sqOutColors = IntArray(20)
        val sqBorderColors = IntArray(20)

        val diskInColors = IntArray(NUM_ANGLES)
        val diskR = IntArray(20)
        val diskG = IntArray(20)
        val diskB = IntArray(20)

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

        val minR = (6.5f * dpScale).roundToInt().coerceAtLeast(4)
        val maxR = (15f * dpScale).roundToInt().coerceAtLeast(minR + 2)
        val coarseStride = if (dpScale < 1.1f) 2 else 3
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

        val completed = completeRegularGrid(
            consensus = consensus,
            scratch = scratch,
            workX0 = workX0,
            workY0 = workY0,
            workX1 = workX1,
            workY1 = workY1,
            workBoundsScreen = workBoundsScreen,
            overlayExpanded = overlayExpanded,
            tileHintsScreen = tileHintsScreen,
            scaleX = scaleX,
            scaleY = scaleY,
            safeDensity = safeDensity,
            dpScale = dpScale,
            minR = minR,
            maxR = maxR
        )

        val finalFiltered = completed.filter {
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

        // Convert work region to compact grayscale buffers (subsample X by 3 when wide).
        val colStep = when {
            rw >= 180 -> 3
            rw >= 120 -> 2
            else -> 1
        }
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
        val suppressDist = max(4, minR / 3)
        val suppressDistSq = suppressDist * suppressDist

        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                if (x >= workX0 && x < workX1 && y >= workY0 && y < workY1) {
                    var coarseHitR = -1
                    var coarseBestScore = 0f
                    var coarseHyp = HYP_NONE
                    var hasCircleCoarse = false
                    var hasSquareCoarse = false
                    var hasFilledCoarse = false

                    for (ri in radiiList.indices) {
                        val r = radiiList[ri]
                        val effBand = if (r <= 7) min(band, 1) else band
                        val off = (r * 0.28f).roundToInt().coerceIn(min(effBand + 2, max(2, r - 2)), 6)
                        if (x - r - off < 0 || x + r + off >= w ||
                            y - r - off < 0 || y + r + off >= h
                        ) {
                            continue
                        }
                        val precheck = passesFastCardinalPrecheck(s, x, y, r, off, effBand, fromTileHint)
                        if (precheck == 0) continue

                        if ((precheck and (PRECHECK_BRIGHT or PRECHECK_DARK)) != 0) {
                            val circleHit = scoreHollowCircle(
                                s, x, y, r, off, effBand,
                                isRefinement = false,
                                fromTileHint = fromTileHint
                            )
                            if (circleHit >= 0.40f) hasCircleCoarse = true
                            if (circleHit > coarseBestScore) {
                                coarseBestScore = circleHit
                                coarseHitR = r
                                coarseHyp = HYP_HOLLOW_CIRCLE
                            }

                            val sqHit = scoreHollowSquare(
                                s, x, y, r, off, effBand,
                                isRefinement = false,
                                fromTileHint = fromTileHint
                            )
                            if (sqHit >= 0.40f) hasSquareCoarse = true
                            if (sqHit > coarseBestScore) {
                                coarseBestScore = sqHit
                                coarseHitR = r
                                coarseHyp = HYP_HOLLOW_SQUARE
                            }
                        }

                        if ((precheck and PRECHECK_FILLED) != 0) {
                            val filledHit = scoreFilledShapeFast(s, x, y, r, off)
                            if (filledHit >= 0.42f) hasFilledCoarse = true
                            if (filledHit > coarseBestScore) {
                                coarseBestScore = filledHit
                                coarseHitR = r
                                coarseHyp = HYP_FILLED_SHAPE
                            }
                        }
                    }

                    val coarseMin = if (fromTileHint) 0.40f else 0.42f
                    if (coarseHitR > 0 && coarseHyp != HYP_NONE && coarseBestScore >= coarseMin) {
                        var suppressedByExisting = false
                        for (k in out.size - 1 downTo 0) {
                            val existing = out[k]
                            val dx = x - existing.cx
                            val dy = y - existing.cy
                            if (dx * dx + dy * dy <= suppressDistSq &&
                                existing.confidence >= coarseBestScore
                            ) {
                                suppressedByExisting = true
                                break
                            }
                        }
                        if (!suppressedByExisting) {
                            val refined = refineCandidate(
                                s, x, y, coarseHitR, coarseHyp,
                                hasCircleCoarse, hasSquareCoarse, hasFilledCoarse,
                                minR, maxR, fromTileHint
                            )
                            if (refined != null) {
                                out.add(refined)
                            }
                        }
                    }
                }
                x += stride
            }
            y += stride
        }
    }

    /**
     * Ultra-cheap 4-cardinal-direction filter returning a bitmask of viable hypotheses
     * without running full 16-angle ring or square scoring.
     */
    private fun passesFastCardinalPrecheck(
        s: DetectionScratch,
        cx: Int,
        cy: Int,
        r: Int,
        off: Int,
        band: Int,
        fromTileHint: Boolean
    ): Int {
        val w = s.width
        val luma = s.luma
        val pixels = s.pixels
        val minDiff = if (fromTileHint) 14 else 18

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
            val outIdx = (cy + dy * (r + off)) * w + (cx + dx * (r + off))
            val outL = luma[outIdx]

            var maxRing = 0
            var minRing = 255
            for (d in -band..band) {
                val rl = luma[(cy + dy * (r + d)) * w + (cx + dx * (r + d))]
                if (rl > maxRing) maxRing = rl
                if (rl < minRing) minRing = rl
            }

            if (maxRing - inL >= minDiff && maxRing - outL >= minDiff) brightHits++
            if (inL - minRing >= minDiff && outL - minRing >= minDiff) darkHits++

            val inIdx = (cy + dy * halfIn) * w + (cx + dx * halfIn)
            val ic = pixels[inIdx]
            val oc = pixels[outIdx]
            val rc = pixels[(cy + dy * r) * w + (cx + dx * r)]
            val il = luma[inIdx]
            val sat = argbSaturation(ic)
            if (sat >= 0.36f || il >= 205 || il <= 48) {
                filledInnerHits++
            }
            if (colorDist(ic, oc) >= 48 || colorDist(ic, rc) >= 75) {
                edgeColorHits++
            }
        }

        var mask = 0
        if (brightHits >= 3) mask = mask or PRECHECK_BRIGHT
        if (darkHits >= 3) mask = mask or PRECHECK_DARK
        if (filledInnerHits >= 3 && edgeColorHits >= 3) mask = mask or PRECHECK_FILLED
        return mask
    }

    private fun refineCandidate(
        s: DetectionScratch,
        baseX: Int,
        baseY: Int,
        baseR: Int,
        primaryHyp: Int,
        hasCircleCoarse: Boolean,
        hasSquareCoarse: Boolean,
        hasFilledCoarse: Boolean,
        minR: Int,
        maxR: Int,
        fromTileHint: Boolean
    ): RawCandidate? {
        val w = s.width
        val h = s.height
        val minConf = if (fromTileHint) MIN_CONFIDENCE_HINT else MIN_CONFIDENCE

        var bestScore = 0f
        var bestCx = baseX
        var bestCy = baseY
        var bestR = baseR
        var bestShape = if (primaryHyp == HYP_HOLLOW_SQUARE) VisualBoxShape.SQUARE else VisualBoxShape.CIRCLE
        var bestSelected = primaryHyp == HYP_FILLED_SHAPE

        val rLo = max(minR, baseR - 1)
        val rHi = min(maxR, baseR + 1)
        val checkBothHollow = (primaryHyp == HYP_HOLLOW_CIRCLE || primaryHyp == HYP_HOLLOW_SQUARE) &&
            hasCircleCoarse && hasSquareCoarse

        // If coarse hit was a filled disk, snap (baseX, baseY) toward the disk's color centroid
        // so refinement locks on the exact center instead of drifting to one side.
        var startX = baseX
        var startY = baseY
        if (primaryHyp == HYP_FILLED_SHAPE) {
            val snapSpan = (baseR * 1.15f).roundToInt().coerceAtLeast(4)
            val cCenter = s.pixels[baseY.coerceIn(0, h - 1) * w + baseX.coerceIn(0, w - 1)]
            val centerSat = argbSaturation(cCenter)
            val centerL = argbLuma(cCenter)
            val refIsSat = centerSat >= 0.35f
            val refIsBright = !refIsSat && centerL >= 200
            val refIsDark = !refIsSat && centerL <= 55
            if (refIsSat || refIsBright || refIsDark) {
                var sumX = 0L
                var sumY = 0L
                var cnt = 0L
                for (py in max(0, baseY - snapSpan)..min(h - 1, baseY + snapSpan)) {
                    val rowOff = py * w
                    for (px in max(0, baseX - snapSpan)..min(w - 1, baseX + snapSpan)) {
                        val c = s.pixels[rowOff + px]
                        val ok = when {
                            refIsSat -> colorDist(c, cCenter) <= 80
                            refIsBright -> argbLuma(c) >= 200 && argbSaturation(c) <= 0.22f
                            else -> argbLuma(c) <= 55 && argbSaturation(c) <= 0.30f
                        }
                        if (ok) {
                            sumX += px
                            sumY += py
                            cnt++
                        }
                    }
                }
                if (cnt >= 16L) {
                    val cxSnap = (sumX.toFloat() / cnt.toFloat()).roundToInt()
                    val cySnap = (sumY.toFloat() / cnt.toFloat()).roundToInt()
                    if (abs(cxSnap - baseX) <= baseR && abs(cySnap - baseY) <= baseR) {
                        startX = cxSnap
                        startY = cySnap
                    }
                }
            }
        }

        // Tightened 5x5x3 center-first search with hollow circle/square disambiguation.
        for (oy in REFINE_OFFSETS) {
            val ry = startY + oy
            for (ox in REFINE_OFFSETS) {
                val rx = startX + ox

                for (rIdx in 0 until 3) {
                    val r = when (rIdx) {
                        0 -> baseR
                        1 -> baseR - 1
                        else -> baseR + 1
                    }
                    if (r < rLo || r > rHi) continue
                    val off = (r * 0.28f).roundToInt().coerceIn(min(3, max(2, r - 2)), 5)
                    if (rx - r - off < 0 || rx + r + off >= w ||
                        ry - r - off < 0 || ry + r + off >= h
                    ) {
                        continue
                    }

                    when (primaryHyp) {
                        HYP_HOLLOW_CIRCLE -> {
                            val cScore = scoreHollowCircle(
                                s, rx, ry, r, off,
                                band = 1,
                                isRefinement = true,
                                fromTileHint = fromTileHint
                            )
                            if (cScore > bestScore) {
                                bestScore = cScore
                                bestCx = rx
                                bestCy = ry
                                bestR = r
                                bestShape = VisualBoxShape.CIRCLE
                            }
                            if (checkBothHollow) {
                                val sScore = scoreHollowSquare(
                                    s, rx, ry, r, off,
                                    band = 1,
                                    isRefinement = true,
                                    fromTileHint = fromTileHint
                                )
                                if (sScore > bestScore + 0.03f) {
                                    bestScore = sScore
                                    bestCx = rx
                                    bestCy = ry
                                    bestR = r
                                    bestShape = VisualBoxShape.SQUARE
                                }
                            }
                        }
                        HYP_HOLLOW_SQUARE -> {
                            val sScore = scoreHollowSquare(
                                s, rx, ry, r, off,
                                band = 1,
                                isRefinement = true,
                                fromTileHint = fromTileHint
                            )
                            if (sScore > bestScore) {
                                bestScore = sScore
                                bestCx = rx
                                bestCy = ry
                                bestR = r
                                bestShape = VisualBoxShape.SQUARE
                            }
                            if (checkBothHollow) {
                                val cScore = scoreHollowCircle(
                                    s, rx, ry, r, off,
                                    band = 1,
                                    isRefinement = true,
                                    fromTileHint = fromTileHint
                                )
                                if (cScore >= bestScore - 0.02f && cScore > 0f) {
                                    bestScore = cScore
                                    bestCx = rx
                                    bestCy = ry
                                    bestR = r
                                    bestShape = VisualBoxShape.CIRCLE
                                }
                            }
                        }
                        else -> {
                            val filledCircleScore = scoreFilledCircleStrict(s, rx, ry, r, off)
                            if (filledCircleScore > bestScore) {
                                bestScore = filledCircleScore
                                bestCx = rx
                                bestCy = ry
                                bestR = r
                                bestShape = VisualBoxShape.CIRCLE
                                bestSelected = true
                            } else if (filledCircleScore <= 0f) {
                                val filledSqScore = scoreFilledSquareStrict(s, rx, ry, r, off)
                                if (filledSqScore > bestScore) {
                                    bestScore = filledSqScore
                                    bestCx = rx
                                    bestCy = ry
                                    bestR = r
                                    bestShape = VisualBoxShape.SQUARE
                                    bestSelected = true
                                }
                            }
                        }
                    }
                }
            }
        }

        // Single-eval interior check & white-ringed filled disambiguation for hollow winners.
        if (bestScore >= minConf && (primaryHyp == HYP_HOLLOW_CIRCLE || primaryHyp == HYP_HOLLOW_SQUARE)) {
            val isSq = bestShape == VisualBoxShape.SQUARE
            val bestOff = (bestR * 0.28f).roundToInt().coerceIn(min(3, max(2, bestR - 2)), 5)
            val hollowSel = classifyHollowInteriorSelected(
                s, bestCx, bestCy, (bestR * 0.68f).roundToInt(), isSquare = isSq
            )
            if (hollowSel) {
                bestSelected = true
            } else if (hasFilledCoarse) {
                val filledScore = if (isSq) {
                    scoreFilledSquareStrict(s, bestCx, bestCy, bestR, bestOff)
                } else {
                    scoreFilledCircleStrict(s, bestCx, bestCy, bestR, bestOff)
                }
                if (filledScore >= minConf) {
                    bestSelected = true
                    bestScore = max(bestScore, filledScore)
                }
            }
        }

        // Fast fallback at center only when the primary hypothesis missed.
        if (bestScore < minConf) {
            val baseOff = (baseR * 0.28f).roundToInt().coerceIn(min(3, max(2, baseR - 2)), 5)
            if (baseX - baseR - baseOff >= 0 && baseX + baseR + baseOff < w &&
                baseY - baseR - baseOff >= 0 && baseY + baseR + baseOff < h
            ) {
                if (primaryHyp != HYP_FILLED_SHAPE && hasFilledCoarse) {
                    val fc = scoreFilledCircleStrict(s, baseX, baseY, baseR, baseOff)
                    if (fc > bestScore) {
                        bestScore = fc; bestCx = baseX; bestCy = baseY; bestR = baseR
                        bestShape = VisualBoxShape.CIRCLE; bestSelected = true
                    } else if (fc <= 0f) {
                        val fs = scoreFilledSquareStrict(s, baseX, baseY, baseR, baseOff)
                        if (fs > bestScore) {
                            bestScore = fs; bestCx = baseX; bestCy = baseY; bestR = baseR
                            bestShape = VisualBoxShape.SQUARE; bestSelected = true
                        }
                    }
                }
                if (bestScore < minConf && primaryHyp != HYP_HOLLOW_CIRCLE && hasCircleCoarse) {
                    val hc = scoreHollowCircle(s, baseX, baseY, baseR, baseOff, band = 1, isRefinement = true, fromTileHint = fromTileHint)
                    if (hc > bestScore) {
                        bestScore = hc; bestCx = baseX; bestCy = baseY; bestR = baseR
                        bestShape = VisualBoxShape.CIRCLE
                        bestSelected = classifyHollowInteriorSelected(s, baseX, baseY, (baseR * 0.68f).roundToInt(), isSquare = false)
                    }
                }
                if (bestScore < minConf && primaryHyp != HYP_HOLLOW_SQUARE && hasSquareCoarse) {
                    val hs = scoreHollowSquare(s, baseX, baseY, baseR, baseOff, band = 1, isRefinement = true, fromTileHint = fromTileHint)
                    if (hs > bestScore) {
                        bestScore = hs; bestCx = baseX; bestCy = baseY; bestR = baseR
                        bestShape = VisualBoxShape.SQUARE
                        bestSelected = classifyHollowInteriorSelected(s, baseX, baseY, (baseR * 0.68f).roundToInt(), isSquare = true)
                    }
                }
            }
        }

        if (bestScore < minConf) return null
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
        isRefinement: Boolean,
        fromTileHint: Boolean = false
    ): Float {
        val w = s.width
        val h = s.height
        val luma = s.luma
        val ringMaxL = s.ringMaxL
        val ringMinL = s.ringMinL
        val ringExactL = s.ringExactL
        val inL = s.inL
        val outL = s.outL
        val passB = s.passBright
        val passD = s.passDark
        val minDiff = when {
            fromTileHint && isRefinement -> 16
            fromTileHint -> 15
            isRefinement -> 22
            else -> 20
        }
        val minHits = when {
            fromTileHint && isRefinement -> 10
            fromTileHint -> 9
            isRefinement -> 11
            else -> 10
        }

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
                ringMaxL[i] = -1
                ringMinL[i] = -1
                ringExactL[i] = -1
            } else {
                val il = luma[iy * w + ix]
                val ol = luma[oy * w + ox]
                inL[i] = il
                outL[i] = ol

                val exX = (cx + r * cosA).roundToInt().coerceIn(0, w - 1)
                val exY = (cy + r * sinA).roundToInt().coerceIn(0, h - 1)
                val exactL = luma[exY * w + exX]
                ringExactL[i] = exactL
                var rMax = exactL
                var rMin = exactL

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
                ringMaxL[i] = rMax
                ringMinL[i] = rMin

                val bDiff = min(rMax - il, rMax - ol)
                val dDiff = min(il - rMin, ol - rMin)

                if (bDiff >= minDiff) {
                    passB[i] = true
                    bCount++
                    bDiffSum += min(bDiff, 140)
                    bQuad = bQuad or (1 shl (i ushr 2))
                } else {
                    passB[i] = false
                }

                if (dDiff >= minDiff) {
                    passD[i] = true
                    dCount++
                    dDiffSum += min(dDiff, 140)
                    dQuad = dQuad or (1 shl (i ushr 2))
                } else {
                    passD[i] = false
                }
            }

            // Exact early exit: impossible to hit minHits in either polarity.
            val remaining = NUM_ANGLES - 1 - i
            if (bCount + remaining < minHits && dCount + remaining < minHits) return 0f
        }

        val tryBright = bCount >= minHits && bQuad == 0b1111
        val tryDark = dCount >= minHits && dQuad == 0b1111
        if (!tryBright && !tryDark) return 0f

        val isBright = if (tryBright && tryDark) bDiffSum >= dDiffSum else tryBright
        val count = if (isBright) bCount else dCount
        val passArr = if (isBright) passB else passD
        val diffSum = if (isBright) bDiffSum else dDiffSum
        val cachedRing = if (isBright) ringMaxL else ringMinL

        val sb = s.sortBuf
        var m = 0
        for (i in 0 until NUM_ANGLES) {
            if (!passArr[i]) continue
            val valL = cachedRing[i]
            if (valL >= 0) sb[m++] = valL
        }

        if (m < minHits) return 0f
        val medRing = medianOf(sb, m)

        // Check luminance uniformity along passing ring points.
        var uniformCount = 0
        var madSum = 0
        val unifTol = if (fromTileHint) 48 else 44
        for (i in 0 until m) {
            val d = abs(sb[i] - medRing)
            madSum += d
            if (d <= unifTol) uniformCount++
        }
        val uniformRatio = uniformCount.toFloat() / m.toFloat()
        val mad = madSum.toFloat() / m.toFloat()
        val minUnifRatio = if (fromTileHint) 0.65f else 0.72f
        val maxMad = if (fromTileHint) 42f else 36f
        if (uniformRatio < minUnifRatio || mad > maxMad) return 0f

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
        val darkMaxLuma = if (fromTileHint) 215 else 195
        if (!isBright && medRing > darkMaxLuma) return 0f
        if (isRefinement && abs(centerL - medRing) < 12 && count < 13) return 0f

        // Also reward exact-radius alignment during refinement using cached exact ring luminance.
        var exactBonus = 0f
        if (isRefinement) {
            var exactHits = 0
            for (i in 0 until NUM_ANGLES) {
                val exL = ringExactL[i]
                if (exL < 0) continue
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
        isRefinement: Boolean,
        fromTileHint: Boolean = false
    ): Float {
        val w = s.width
        val hImg = s.height
        val luma = s.luma
        val borderMaxL = s.sqBorderMaxL
        val borderMinL = s.sqBorderMinL
        val inL = s.sqInL
        val outL = s.sqOutL
        val minDiff = when {
            fromTileHint && isRefinement -> 18
            fromTileHint -> 16
            isRefinement -> 22
            else -> 20
        }

        var bTotal = 0
        var dTotal = 0
        var bDiffSum = 0
        var dDiffSum = 0
        var bEdgesGood = 0
        var dEdgesGood = 0
        var bPossible = true
        var dPossible = true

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
                    borderMaxL[idx] = -1
                    borderMinL[idx] = -1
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
                borderMaxL[idx] = bMax
                borderMinL[idx] = bMin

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
                idx++
            }
            if (eBright >= 3) bEdgesGood++ else bPossible = false
            if (eDark >= 3) dEdgesGood++ else dPossible = false
            // Early exit: impossible to have 4 good edges in either polarity.
            if (!bPossible && !dPossible) return 0f
        }

        val minHits = if (isRefinement) 16 else 14
        val tryBright = bTotal >= minHits && bEdgesGood == 4
        val tryDark = dTotal >= minHits && dEdgesGood == 4
        if (!tryBright && !tryDark) return 0f

        val isBright = if (tryBright && tryDark) bDiffSum >= dDiffSum else tryBright
        val totalHits = if (isBright) bTotal else dTotal
        val diffSum = if (isBright) bDiffSum else dDiffSum
        val cachedBorder = if (isBright) borderMaxL else borderMinL

        val sb = s.sortBuf
        var m = 0
        for (i in 0 until 20) {
            val bestL = cachedBorder[i]
            if (bestL < 0) continue
            val diff = if (isBright) min(bestL - inL[i], bestL - outL[i]) else min(inL[i] - bestL, outL[i] - bestL)
            if (diff >= minDiff) {
                sb[m++] = bestL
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
        val darkMaxLuma = if (fromTileHint) 215 else 195
        if (!isBright && medBorder > darkMaxLuma) return 0f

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
        val luma = s.luma
        val inR = (r * 0.68f).roundToInt().coerceAtLeast(3)
        var satCount = 0
        var brightDiskCount = 0
        var darkDiskCount = 0
        var edgeHits = 0
        for (i in 0 until 8) {
            val idx = i * 2
            val cosA = COS16[idx]
            val sinA = SIN16[idx]
            val inIdx = (cy + (inR * sinA).roundToInt()) * w + (cx + (inR * cosA).roundToInt())
            val outIdx = (cy + ((r + off) * sinA).roundToInt()) * w + (cx + ((r + off) * cosA).roundToInt())
            val ic = pixels[inIdx]
            val oc = pixels[outIdx]
            val sat = argbSaturation(ic)
            val il = luma[inIdx]
            if (sat >= 0.40f) satCount++
            if (il >= 210 && sat <= 0.20f) brightDiskCount++
            if (il <= 45 && sat <= 0.28f) darkDiskCount++
            if (colorDist(ic, oc) >= 48) edgeHits++
        }
        val bestDisk = max(satCount, max(brightDiskCount, darkDiskCount))
        if (bestDisk < 5 || edgeHits < 5) return 0f
        return (0.40f * (bestDisk.toFloat() / 8f) + 0.35f * (edgeHits.toFloat() / 8f))
            .coerceIn(0f, 0.75f)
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

    /**
     * Completes skipped boxes inside a detected regular 2D grid lattice (columns x rows).
     * Only fills holes inside existing detected columns x existing detected rows so we never
     * extrapolate into empty headers, bottom bars, or partial-row margins.
     */
    private fun completeRegularGrid(
        consensus: List<VisualBoxCandidate>,
        scratch: DetectionScratch,
        workX0: Int,
        workY0: Int,
        workX1: Int,
        workY1: Int,
        workBoundsScreen: Rect,
        overlayExpanded: Rect?,
        tileHintsScreen: List<Rect>,
        scaleX: Float,
        scaleY: Float,
        safeDensity: Float,
        dpScale: Float,
        minR: Int,
        maxR: Int
    ): List<VisualBoxCandidate> {
        if (consensus.size < 3) return consensus
        val highConf = consensus.filter { it.confidence >= MIN_CONFIDENCE }
        if (highConf.size < 3) return consensus

        var circleCount = 0
        var squareCount = 0
        var circleConf = 0f
        var squareConf = 0f
        for (c in highConf) {
            if (c.shape == VisualBoxShape.CIRCLE) {
                circleCount++
                circleConf += c.confidence
            } else {
                squareCount++
                squareConf += c.confidence
            }
        }
        val majorityShape = when {
            circleCount > squareCount -> VisualBoxShape.CIRCLE
            squareCount > circleCount -> VisualBoxShape.SQUARE
            circleConf >= squareConf -> VisualBoxShape.CIRCLE
            else -> VisualBoxShape.SQUARE
        }
        val shapeMatches = highConf.filter { it.shape == majorityShape }
        if (shapeMatches.size < 3) return consensus

        val alignTol = 10f * safeDensity
        var hasAlignedPair = false
        for (i in shapeMatches.indices) {
            val a = shapeMatches[i]
            for (j in i + 1 until shapeMatches.size) {
                val b = shapeMatches[j]
                if (abs(a.x - b.x) <= alignTol || abs(a.y - b.y) <= alignTol) {
                    hasAlignedPair = true
                    break
                }
            }
            if (hasAlignedPair) break
        }
        if (!hasAlignedPair) return consensus

        val clusterTol = 12f * safeDensity
        val cols = clusterCoords(shapeMatches.map { it.x }, clusterTol)
        val rows = clusterCoords(shapeMatches.map { it.y }, clusterTol)
        if (cols.size < 2 || rows.size < 2) return consensus

        // Guard against sparse unrelated points creating a large empty lattice.
        val occupancy = shapeMatches.size.toFloat() / (cols.size * rows.size).toFloat()
        if (occupancy < 0.45f) return consensus

        val minPitch = 32f * safeDensity
        val colCenters = cols.map { it.center }
        val rowCenters = rows.map { it.center }
        val colPitch = computeDominantPitch(colCenters, minPitch) ?: return consensus
        val rowPitch = computeDominantPitch(rowCenters, minPitch) ?: return consensus
        if (cols.size >= 3 && !isRegularPitch(colCenters, colPitch)) return consensus
        if (rows.size >= 3 && !isRegularPitch(rowCenters, rowPitch)) return consensus

        val radArr = IntArray(shapeMatches.size)
        for (i in shapeMatches.indices) {
            val b = shapeMatches[i].boxBounds
            val rx = (b.width() * 0.5f) / scaleX
            val ry = (b.height() * 0.5f) / scaleY
            radArr[i] = ((rx + ry) * 0.5f).roundToInt().coerceIn(minR, maxR)
        }
        val medianR = medianOf(radArr, radArr.size).coerceAtLeast(4)

        val marginColor = sampleWorkMarginColor(scratch, workX0, workY0, workX1, workY1)
        val patchR = (14f * dpScale).roundToInt().coerceAtLeast(6)
        val existingMinDist = 18f * safeDensity
        val halfSX = medianR * scaleX
        val halfSY = medianR * scaleY

        val result = ArrayList<VisualBoxCandidate>(consensus.size + 4)
        result.addAll(consensus)

        for (row in rows) {
            val cy = row.center
            for (col in cols) {
                val cx = col.center
                val ix = cx.roundToInt()
                val iy = cy.roundToInt()

                if (!workBoundsScreen.contains(ix, iy)) continue
                if (overlayExpanded != null && overlayExpanded.contains(ix, iy)) continue

                var exists = false
                for (existing in consensus) {
                    if (hypot(existing.x - cx, existing.y - cy) < existingMinDist) {
                        exists = true
                        break
                    }
                }
                if (exists) continue

                val sx = ((cx - 0.5f * (scaleX - 1f)) / scaleX).roundToInt().coerceIn(0, scratch.width - 1)
                val sy = ((cy - 0.5f * (scaleY - 1f)) / scaleY).roundToInt().coerceIn(0, scratch.height - 1)

                if (!isLikelyTileContent(scratch, sx, sy, patchR, marginColor, tileHintsScreen, ix, iy)) {
                    continue
                }

                val isSelected = isFilledSelectedDiskAt(scratch, sx, sy, medianR, majorityShape)
                val boxBounds = Rect(
                    (cx - halfSX).roundToInt(),
                    (cy - halfSY).roundToInt(),
                    (cx + halfSX).roundToInt(),
                    (cy + halfSY).roundToInt()
                )
                result.add(
                    VisualBoxCandidate(
                        x = cx,
                        y = cy,
                        boxBounds = boxBounds,
                        isSelected = isSelected,
                        shape = majorityShape,
                        confidence = 0.70f
                    )
                )
            }
        }

        return result
    }

    private fun clusterCoords(values: List<Float>, tolPx: Float): List<CoordCluster> {
        if (values.isEmpty()) return emptyList()
        val sorted = values.sorted()
        val clusters = ArrayList<CoordCluster>()
        var sum = sorted[0].toDouble()
        var count = 1
        var mean = sorted[0]

        for (i in 1 until sorted.size) {
            val v = sorted[i]
            if (abs(v - mean) <= tolPx) {
                sum += v
                count++
                mean = (sum / count).toFloat()
            } else {
                clusters.add(CoordCluster(mean, count))
                sum = v.toDouble()
                count = 1
                mean = v
            }
        }
        clusters.add(CoordCluster(mean, count))
        return clusters
    }

    private fun computeDominantPitch(sortedCenters: List<Float>, minPitch: Float): Float? {
        if (sortedCenters.size < 2) return null
        val diffs = ArrayList<Float>(sortedCenters.size - 1)
        for (i in 0 until sortedCenters.size - 1) {
            val d = sortedCenters[i + 1] - sortedCenters[i]
            if (d >= minPitch) diffs.add(d)
        }
        if (diffs.isEmpty()) return null
        diffs.sort()
        // Use the tightest cluster around the smallest valid spacing so a missing column doesn't skew pitch.
        val base = diffs[0]
        var sum = 0.0
        var count = 0
        for (d in diffs) {
            if (d <= base * 1.28f) {
                sum += d
                count++
            }
        }
        return if (count > 0) (sum / count).toFloat() else base
    }

    private fun isRegularPitch(sortedCenters: List<Float>, pitch: Float): Boolean {
        if (sortedCenters.size < 3 || pitch <= 0f) return true
        val totalDiffs = sortedCenters.size - 1
        var goodDiffs = 0
        for (i in 0 until totalDiffs) {
            val d = sortedCenters[i + 1] - sortedCenters[i]
            val near1x = abs(d - pitch) <= pitch * 0.25f
            val near2x = abs(d - pitch * 2f) <= pitch * 0.35f
            if (near1x || near2x) goodDiffs++
        }
        return goodDiffs * 2 >= totalDiffs
    }

    private fun sampleWorkMarginColor(
        s: DetectionScratch,
        workX0: Int,
        workY0: Int,
        workX1: Int,
        workY1: Int
    ): Int {
        val w = s.width
        val h = s.height
        val pixels = s.pixels
        val xLo = workX0.coerceIn(0, w - 1)
        val xHi = (workX1 - 2).coerceIn(xLo, w - 1)
        val yLo = (workY0 + 1).coerceIn(0, h - 1)
        val yHi = (workY1 - 2).coerceIn(yLo, h - 1)

        val rs = IntArray(24)
        val gs = IntArray(24)
        val bs = IntArray(24)
        var n = 0

        fun addSample(px: Int, py: Int) {
            if (n >= 24) return
            val c = pixels[py * w + px]
            rs[n] = (c ushr 16) and 0xFF
            gs[n] = (c ushr 8) and 0xFF
            bs[n] = c and 0xFF
            n++
        }

        val spanX = max(1, xHi - xLo)
        val spanY = max(1, yHi - yLo)
        for (i in 0 until 8) {
            val px = xLo + (spanX * i) / 7
            addSample(px, yLo)
            addSample(px, yHi)
        }
        for (i in 1..4) {
            val py = yLo + (spanY * i) / 5
            addSample(xLo, py)
            addSample(xHi, py)
        }
        if (n == 0) return (0xFF shl 24)
        return (0xFF shl 24) or (medianOf(rs, n) shl 16) or (medianOf(gs, n) shl 8) or medianOf(bs, n)
    }

    private fun isLikelyTileContent(
        s: DetectionScratch,
        sx: Int,
        sy: Int,
        patchR: Int,
        marginColor: Int,
        tileHintsScreen: List<Rect>,
        screenX: Int,
        screenY: Int
    ): Boolean {
        for (tile in tileHintsScreen) {
            if (tile.contains(screenX, screenY)) return true
        }

        val w = s.width
        val h = s.height
        val pixels = s.pixels
        val luma = s.luma
        val x0 = max(0, sx - patchR)
        val x1 = min(w - 1, sx + patchR)
        val y0 = max(0, sy - patchR)
        val y1 = min(h - 1, sy + patchR)

        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var sumL = 0L
        var count = 0

        var y = y0
        while (y <= y1) {
            val row = y * w
            var x = x0
            while (x <= x1) {
                val c = pixels[row + x]
                sumR += (c ushr 16) and 0xFF
                sumG += (c ushr 8) and 0xFF
                sumB += c and 0xFF
                sumL += luma[row + x]
                count++
                x += 2
            }
            y += 2
        }
        if (count == 0) return false

        val meanR = (sumR / count).toInt()
        val meanG = (sumG / count).toInt()
        val meanB = (sumB / count).toInt()
        val meanL = (sumL / count).toInt()
        val avgColor = (0xFF shl 24) or (meanR shl 16) or (meanG shl 8) or meanB
        if (colorDist(avgColor, marginColor) >= 24) return true

        var madSum = 0L
        y = y0
        while (y <= y1) {
            val row = y * w
            var x = x0
            while (x <= x1) {
                madSum += abs(luma[row + x] - meanL)
                x += 2
            }
            y += 2
        }
        return (madSum.toFloat() / count.toFloat()) >= 5.5f
    }

    /**
     * Quick check at a lattice hole position to determine if the missing box is already selected
     * (filled accent/white/black checkmark disk/box or hollow checked interior).
     */
    private fun isFilledSelectedDiskAt(
        s: DetectionScratch,
        cx: Int,
        cy: Int,
        r: Int,
        shape: VisualBoxShape
    ): Boolean {
        val w = s.width
        val h = s.height
        val safeR = r.coerceAtLeast(4)
        val off = (safeR * 0.28f).roundToInt().coerceIn(min(3, max(2, safeR - 2)), 6)

        val dxs = intArrayOf(0, -1, 1, 0, 0)
        val dys = intArrayOf(0, 0, 0, -1, 1)
        for (i in dxs.indices) {
            val px = cx + dxs[i]
            val py = cy + dys[i]
            if (px - safeR - off < 0 || px + safeR + off >= w ||
                py - safeR - off < 0 || py + safeR + off >= h
            ) {
                continue
            }
            val score = if (shape == VisualBoxShape.SQUARE) {
                scoreFilledSquareStrict(s, px, py, safeR, off)
            } else {
                scoreFilledCircleStrict(s, px, py, safeR, off)
            }
            if (score >= 0.45f) return true
        }

        return classifyHollowInteriorSelected(
            s, cx, cy, (safeR * 0.68f).roundToInt(), isSquare = shape == VisualBoxShape.SQUARE
        )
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
