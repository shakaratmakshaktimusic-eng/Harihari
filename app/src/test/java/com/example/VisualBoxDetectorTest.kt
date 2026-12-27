package com.example

import android.graphics.Bitmap
import android.graphics.Rect
import com.example.service.VisualBoxDetector
import com.example.service.VisualBoxShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VisualBoxDetectorTest {

    private val screenW = 1080
    private val screenH = 2400
    private val density = 3.0f

    private fun rgb(r: Int, g: Int, b: Int): Int {
        return (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    }

    private fun fillRect(
        buf: IntArray,
        w: Int,
        h: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        color: Int
    ) {
        val x0 = max(0, left)
        val y0 = max(0, top)
        val x1 = min(w, right)
        val y1 = min(h, bottom)
        for (y in y0 until y1) {
            val row = y * w
            for (x in x0 until x1) {
                buf[row + x] = color
            }
        }
    }

    private fun fillGradientTile(
        buf: IntArray,
        w: Int,
        h: Int,
        rect: Rect,
        baseR: Int,
        baseG: Int,
        baseB: Int,
        delta: Int = 35
    ) {
        val x0 = max(0, rect.left)
        val y0 = max(0, rect.top)
        val x1 = min(w, rect.right)
        val y1 = min(h, rect.bottom)
        val tw = max(1, rect.width())
        val th = max(1, rect.height())
        for (y in y0 until y1) {
            val fy = (y - rect.top).toFloat() / th.toFloat()
            val row = y * w
            for (x in x0 until x1) {
                val fx = (x - rect.left).toFloat() / tw.toFloat()
                val r = (baseR + (fx * delta).roundToInt()).coerceIn(0, 255)
                val g = (baseG + (fy * delta).roundToInt()).coerceIn(0, 255)
                val b = (baseB + ((1f - fx) * delta * 0.6f).roundToInt()).coerceIn(0, 255)
                buf[row + x] = rgb(r, g, b)
            }
        }
    }

    private fun drawHollowCircle(
        buf: IntArray,
        w: Int,
        h: Int,
        cx: Int,
        cy: Int,
        radius: Float,
        strokeWidth: Float,
        color: Int
    ) {
        val half = strokeWidth * 0.5f
        val pad = (radius + half + 1f).roundToInt()
        for (y in max(0, cy - pad)..min(h - 1, cy + pad)) {
            val row = y * w
            for (x in max(0, cx - pad)..min(w - 1, cx + pad)) {
                val d = hypot((x - cx).toDouble(), (y - cy).toDouble()).toFloat()
                if (abs(d - radius) <= half) {
                    buf[row + x] = color
                }
            }
        }
    }

    private fun drawFilledCircle(
        buf: IntArray,
        w: Int,
        h: Int,
        cx: Int,
        cy: Int,
        radius: Float,
        color: Int
    ) {
        val pad = (radius + 1f).roundToInt()
        for (y in max(0, cy - pad)..min(h - 1, cy + pad)) {
            val row = y * w
            for (x in max(0, cx - pad)..min(w - 1, cx + pad)) {
                val d = hypot((x - cx).toDouble(), (y - cy).toDouble()).toFloat()
                if (d <= radius) {
                    buf[row + x] = color
                }
            }
        }
    }

    private fun drawThickLine(
        buf: IntArray,
        w: Int,
        h: Int,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        halfThickness: Float,
        color: Int
    ) {
        val dx = x1 - x0
        val dy = y1 - y0
        val lenSq = dx * dx + dy * dy
        val minX = max(0, (min(x0, x1) - halfThickness - 1f).toInt())
        val maxX = min(w - 1, (max(x0, x1) + halfThickness + 1f).roundToInt())
        val minY = max(0, (min(y0, y1) - halfThickness - 1f).toInt())
        val maxY = min(h - 1, (max(y0, y1) + halfThickness + 1f).roundToInt())
        for (y in minY..maxY) {
            val row = y * w
            for (x in minX..maxX) {
                val t = if (lenSq > 0f) {
                    (((x - x0) * dx + (y - y0) * dy) / lenSq).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val px = x0 + t * dx
                val py = y0 + t * dy
                if (hypot((x - px).toDouble(), (y - py).toDouble()).toFloat() <= halfThickness) {
                    buf[row + x] = color
                }
            }
        }
    }

    private fun drawHollowSquare(
        buf: IntArray,
        w: Int,
        h: Int,
        cx: Int,
        cy: Int,
        halfSide: Int,
        strokeWidth: Int,
        color: Int
    ) {
        val half = strokeWidth / 2
        val left = cx - halfSide
        val right = cx + halfSide
        val top = cy - halfSide
        val bottom = cy + halfSide
        // Top, bottom, left, right borders
        fillRect(buf, w, h, left - half, top - half, right + half + 1, top + half + 1, color)
        fillRect(buf, w, h, left - half, bottom - half, right + half + 1, bottom + half + 1, color)
        fillRect(buf, w, h, left - half, top - half, left + half + 1, bottom + half + 1, color)
        fillRect(buf, w, h, right - half, top - half, right + half + 1, bottom + half + 1, color)
    }

    private fun drawCheckmark(buf: IntArray, w: Int, h: Int, cx: Int, cy: Int, color: Int) {
        drawThickLine(buf, w, h, cx - 12f, cy + 1f, cx - 3f, cy + 10f, 3.2f, color)
        drawThickLine(buf, w, h, cx - 3f, cy + 10f, cx + 13f, cy - 10f, 3.2f, color)
    }

    @Test
    fun `detects 4-col gallery hollow white circles and filled blue selected circle`() {
        val buf = IntArray(screenW * screenH) { rgb(18, 18, 18) }
        val workBounds = Rect(0, 240, screenW, 2240)
        val tileW = 264
        val gap = 8
        val tileH = 264
        val tileTop = 260

        val tileColors = listOf(
            Triple(50, 65, 90),
            Triple(75, 55, 45),
            Triple(40, 85, 70),
            Triple(60, 50, 85)
        )

        val tileRects = ArrayList<Rect>()
        val expectedCenters = ArrayList<Pair<Int, Int>>()

        for (col in 0 until 4) {
            val left = col * (tileW + gap)
            val rect = Rect(left, tileTop, left + tileW, tileTop + tileH)
            tileRects.add(rect)
            val (r, g, b) = tileColors[col]
            fillGradientTile(buf, screenW, screenH, rect, r, g, b, delta = 40)

            val cx = rect.right - 48
            val cy = rect.top + 48
            expectedCenters.add(cx to cy)

            if (col == 3) {
                // Selected filled blue circle with white checkmark.
                drawFilledCircle(buf, screenW, screenH, cx, cy, 30f, rgb(26, 115, 232))
                drawCheckmark(buf, screenW, screenH, cx, cy, rgb(255, 255, 255))
            } else {
                // Unselected hollow white selection circle.
                drawHollowCircle(buf, screenW, screenH, cx, cy, 30f, 6f, rgb(255, 255, 255))
            }
        }

        val snapshot = VisualBoxDetector.createSnapshotFromArgb(buf, screenW, screenH)

        // Verify both guided (tileHints) and unguided (full-scan) detection.
        for (hints in listOf(tileRects, emptyList())) {
            val detected = VisualBoxDetector.detectSelectionBoxes(
                snapshot = snapshot,
                workBoundsScreen = workBounds,
                density = density,
                tileHintsScreen = hints
            )
            assertEquals("Expected 4 circles (hints=${hints.isNotEmpty()})", 4, detected.size)

            for (i in 0 until 4) {
                val cand = detected[i]
                val (expX, expY) = expectedCenters[i]
                assertTrue(
                    "Circle $i X mismatch: got ${cand.x}, expected $expX",
                    abs(cand.x - expX) <= 10f
                )
                assertTrue(
                    "Circle $i Y mismatch: got ${cand.y}, expected $expY",
                    abs(cand.y - expY) <= 10f
                )
                assertEquals(VisualBoxShape.CIRCLE, cand.shape)
                if (i == 3) {
                    assertTrue("Tile 3 must be selected", cand.isSelected)
                } else {
                    assertFalse("Tile $i must be unselected", cand.isSelected)
                }
            }
        }
    }

    @Test
    fun `detects 3-col grid hollow square checkboxes in bottom-right`() {
        val buf = IntArray(screenW * screenH) { rgb(15, 15, 15) }
        val workBounds = Rect(0, 220, screenW, 2240)
        val tileW = 352
        val gap = 12
        val tileH = 352
        val startTop = 260

        val tileRects = ArrayList<Rect>()
        val expectedCenters = ArrayList<Pair<Int, Int>>()

        for (row in 0 until 2) {
            for (col in 0 until 3) {
                val left = col * (tileW + gap)
                val top = startTop + row * (tileH + gap)
                val rect = Rect(left, top, left + tileW, top + tileH)
                tileRects.add(rect)
                fillGradientTile(buf, screenW, screenH, rect, 45 + row * 15, 55 + col * 10, 65, delta = 30)

                val cx = rect.right - 56
                val cy = rect.bottom - 56
                expectedCenters.add(cx to cy)
                drawHollowSquare(buf, screenW, screenH, cx, cy, halfSide = 30, strokeWidth = 6, color = rgb(255, 255, 255))
            }
        }

        val snapshot = VisualBoxDetector.createSnapshotFromArgb(buf, screenW, screenH)
        val detected = VisualBoxDetector.detectSelectionBoxes(
            snapshot = snapshot,
            workBoundsScreen = workBounds,
            density = density,
            tileHintsScreen = tileRects
        )

        assertEquals("Expected 6 square checkboxes", 6, detected.size)
        for (i in expectedCenters.indices) {
            val cand = detected[i]
            val (expX, expY) = expectedCenters[i]
            assertEquals("Square $i shape", VisualBoxShape.SQUARE, cand.shape)
            assertFalse("Square $i should be unselected", cand.isSelected)
            assertTrue("Square $i X mismatch: ${cand.x} vs $expX", abs(cand.x - expX) <= 8f)
            assertTrue("Square $i Y mismatch: ${cand.y} vs $expY", abs(cand.y - expY) <= 8f)
        }
    }

    @Test
    fun `detects light-background vertical list right-edge gray checkboxes in reading order`() {
        val bg = rgb(250, 250, 250)
        val buf = IntArray(screenW * screenH) { bg }
        val workBounds = Rect(0, 200, screenW, 2240)
        val rowH = 160
        val startTop = 300
        val checkX = 980
        val expectedYs = ArrayList<Int>()

        for (r in 0 until 5) {
            val top = startTop + r * rowH
            val cy = top + rowH / 2
            expectedYs.add(cy)
            // Subtle divider & fake text bar on left
            fillRect(buf, screenW, screenH, 40, top + rowH - 2, screenW - 40, top + rowH, rgb(224, 224, 224))
            fillRect(buf, screenW, screenH, 72, cy - 12, 460 + (r % 3) * 80, cy + 12, rgb(60, 60, 60))
            // Right-edge hollow gray checkbox
            drawHollowSquare(buf, screenW, screenH, checkX, cy, halfSide = 30, strokeWidth = 6, color = rgb(97, 97, 97))
        }

        val snapshot = VisualBoxDetector.createSnapshotFromArgb(buf, screenW, screenH)
        val detected = VisualBoxDetector.detectSelectionBoxes(
            snapshot = snapshot,
            workBoundsScreen = workBounds,
            density = density,
            tileHintsScreen = emptyList()
        )

        assertEquals("Expected 5 list checkboxes", 5, detected.size)
        for (i in 0 until 5) {
            val cand = detected[i]
            assertEquals(VisualBoxShape.SQUARE, cand.shape)
            assertFalse(cand.isSelected)
            assertTrue("Row $i X mismatch: ${cand.x} vs $checkX", abs(cand.x - checkX) <= 8f)
            assertTrue("Row $i Y mismatch: ${cand.y} vs ${expectedYs[i]}", abs(cand.y - expectedYs[i]) <= 8f)
            if (i > 0) {
                assertTrue("Must be sorted top-to-bottom", cand.y > detected[i - 1].y)
            }
        }
    }

    @Test
    fun `rejects single isolated circle noise in full scan`() {
        val buf = IntArray(screenW * screenH) { rgb(30, 32, 38) }
        val workBounds = Rect(0, 200, screenW, 2200)

        // Draw subtle background photo tiles with NO selection boxes except one isolated circle.
        for (row in 0 until 3) {
            for (col in 0 until 3) {
                val rect = Rect(col * 360 + 8, 240 + row * 360, (col + 1) * 360 - 8, 240 + (row + 1) * 360 - 16)
                fillGradientTile(buf, screenW, screenH, rect, 40 + row * 12, 50 + col * 14, 60, delta = 35)
            }
        }
        // Single isolated hollow white circle (e.g., wheel/coin inside a single photo).
        drawHollowCircle(buf, screenW, screenH, 540, 900, 30f, 6f, rgb(255, 255, 255))

        val snapshot = VisualBoxDetector.createSnapshotFromArgb(buf, screenW, screenH)
        val detected = VisualBoxDetector.detectSelectionBoxes(
            snapshot = snapshot,
            workBoundsScreen = workBounds,
            density = density,
            tileHintsScreen = emptyList()
        )

        assertTrue("Isolated circle must be rejected, found: $detected", detected.isEmpty())
    }

    @Test
    fun `measureVerticalScrollShift accurately measures 140px upward shift`() {
        val totalH = screenH + 300
        val scene = IntArray(screenW * totalH) { rgb(24, 24, 28) }

        // Build non-periodic textured grid rows so every vertical position is uniquely identifiable.
        val tileW = 260
        val tileH = 220
        for (row in 0 until (totalH / tileH) + 1) {
            for (col in 0 until 4) {
                val left = col * 270 + 5
                val top = row * tileH + 8
                val rect = Rect(left, top, left + tileW, top + tileH - 16)
                val baseR = (35 + row * 37 + col * 53) % 200
                val baseG = (45 + row * 61 + col * 29) % 200
                val baseB = (55 + row * 19 + col * 71) % 200
                fillGradientTile(scene, screenW, totalH, rect, baseR, baseG, baseB, delta = 55)
                // Add crisp high-contrast horizontal stripe inside each tile for sharp vertical correlation.
                fillRect(
                    scene, screenW, totalH,
                    rect.left + 20, rect.top + 30 + (row % 5) * 24,
                    rect.right - 20, rect.top + 48 + (row % 5) * 24,
                    rgb(240 - baseR / 2, 240 - baseG / 2, 240 - baseB / 2)
                )
            }
        }

        val shiftAmount = 140
        val prevPixels = IntArray(screenW * screenH)
        val currPixels = IntArray(screenW * screenH)
        System.arraycopy(scene, 0, prevPixels, 0, screenW * screenH)
        System.arraycopy(scene, shiftAmount * screenW, currPixels, 0, screenW * screenH)

        val prev = VisualBoxDetector.createSnapshotFromArgb(prevPixels, screenW, screenH)
        val curr = VisualBoxDetector.createSnapshotFromArgb(currPixels, screenW, screenH)
        val workBounds = Rect(0, 220, screenW, 2220)

        val result = VisualBoxDetector.measureVerticalScrollShift(prev, curr, workBounds)
        assertTrue(
            "Expected shiftPx near $shiftAmount (±6), got ${result.shiftPx}",
            abs(result.shiftPx - shiftAmount) <= 6
        )
        assertTrue("Expected high confidence, got ${result.confidence}", result.confidence >= 0.70f)
        assertTrue("Expected non-zero diffScore, got ${result.diffScore}", result.diffScore > 0.01f)
    }

    @Test
    fun `identical frames produce near-zero diffScore and zero shift`() {
        val buf = IntArray(screenW * screenH) { rgb(30, 30, 35) }
        val workBounds = Rect(0, 220, screenW, 2220)
        for (row in 0 until 6) {
            val rect = Rect(20, 260 + row * 280, screenW - 20, 500 + row * 280)
            fillGradientTile(buf, screenW, screenH, rect, 40 + row * 20, 80, 120 - row * 10, delta = 40)
        }

        val snap1 = VisualBoxDetector.createSnapshotFromArgb(buf, screenW, screenH)
        val snap2 = VisualBoxDetector.createSnapshotFromArgb(buf, screenW, screenH)

        val diff = VisualBoxDetector.computeDifferenceScore(snap1, snap2, workBounds)
        val shift = VisualBoxDetector.measureVerticalScrollShift(snap1, snap2, workBounds)

        assertTrue("Expected diffScore near 0, got $diff", diff < 0.001f)
        assertTrue("Expected shiftPx near 0, got ${shift.shiftPx}", abs(shift.shiftPx) <= 1)
        assertTrue("Expected high confidence on identical frames, got ${shift.confidence}", shift.confidence >= 0.90f)
    }

    @Test
    fun `respects overlayRectScreen exclusion and selection filters`() {
        val bg = rgb(250, 250, 250)
        val buf = IntArray(screenW * screenH) { bg }
        val workBounds = Rect(0, 200, screenW, 2240)
        val tileRects = ArrayList<Rect>()

        // 4 top-right circles in a row: tile 0 selected, tiles 1..3 unselected; overlay covers tile 2.
        for (col in 0 until 4) {
            val rect = Rect(col * 270, 260, (col + 1) * 270 - 8, 524)
            tileRects.add(rect)
            fillGradientTile(buf, screenW, screenH, rect, 50, 60, 75, delta = 30)
            val cx = rect.right - 48
            val cy = rect.top + 48
            if (col == 0) {
                drawFilledCircle(buf, screenW, screenH, cx, cy, 30f, rgb(26, 115, 232))
                drawCheckmark(buf, screenW, screenH, cx, cy, rgb(255, 255, 255))
            } else {
                drawHollowCircle(buf, screenW, screenH, cx, cy, 30f, 6f, rgb(255, 255, 255))
            }
        }

        val overlayRect = Rect(tileRects[2].right - 90, tileRects[2].top + 10, tileRects[2].right - 6, tileRects[2].top + 90)
        val snapshot = VisualBoxDetector.createSnapshotFromArgb(buf, screenW, screenH)

        val unselectedOnly = VisualBoxDetector.detectSelectionBoxes(
            snapshot = snapshot,
            workBoundsScreen = workBounds,
            density = density,
            tileHintsScreen = tileRects,
            overlayRectScreen = overlayRect,
            includeSelected = false,
            includeUnselected = true
        )
        assertEquals("Expected 2 unselected circles (tile 1 and tile 3)", 2, unselectedOnly.size)
        assertTrue(unselectedOnly.all { !it.isSelected })

        val selectedOnly = VisualBoxDetector.detectSelectionBoxes(
            snapshot = snapshot,
            workBoundsScreen = workBounds,
            density = density,
            tileHintsScreen = tileRects,
            overlayRectScreen = overlayRect,
            includeSelected = true,
            includeUnselected = false
        )
        assertEquals("Expected 1 selected circle (tile 0)", 1, selectedOnly.size)
        assertTrue(selectedOnly[0].isSelected)
    }

    @Test
    fun `createSnapshot scales bitmap cleanly to maxWidth`() {
        val bmp = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(rgb(40, 80, 120))
        val snap = VisualBoxDetector.createSnapshot(bmp, maxWidth = 540)
        bmp.recycle()

        assertEquals(540, snap.width)
        assertEquals(1200, snap.height)
        assertEquals(2.0f, snap.scaleX, 0.001f)
        assertEquals(2.0f, snap.scaleY, 0.001f)
        assertEquals(540 * 1200, snap.pixels.size)
    }

    @Test
    fun `grid lattice completion fills white-glare missing circle in 4-col x 2-row grid`() {
        val buf = IntArray(screenW * screenH) { rgb(18, 18, 18) }
        val workBounds = Rect(0, 240, screenW, 2240)
        val tileW = 264
        val gap = 8
        val tileH = 264
        val startTop = 260

        val tileRects = ArrayList<Rect>()
        val expectedCenters = ArrayList<Pair<Int, Int>>()
        val glareIndex = 2 // row 0, col 2 has pure bright white background obscuring its white ring

        for (row in 0 until 2) {
            for (col in 0 until 4) {
                val idx = row * 4 + col
                val left = col * (tileW + gap)
                val top = startTop + row * (tileH + gap)
                val rect = Rect(left, top, left + tileW, top + tileH)
                tileRects.add(rect)

                val cx = rect.right - 48
                val cy = rect.top + 48
                expectedCenters.add(cx to cy)

                if (idx == glareIndex) {
                    // Pure bright white tile background completely obscuring the white circle.
                    fillRect(buf, screenW, screenH, rect.left, rect.top, rect.right, rect.bottom, rgb(255, 255, 255))
                    drawHollowCircle(buf, screenW, screenH, cx, cy, 30f, 6f, rgb(255, 255, 255))
                } else {
                    fillGradientTile(
                        buf, screenW, screenH, rect,
                        45 + row * 20 + col * 8,
                        60 + col * 10,
                        80 + row * 12,
                        delta = 38
                    )
                    drawHollowCircle(buf, screenW, screenH, cx, cy, 30f, 6f, rgb(255, 255, 255))
                }
            }
        }

        val snapshot = VisualBoxDetector.createSnapshotFromArgb(buf, screenW, screenH)

        for (hints in listOf(tileRects, emptyList())) {
            val detected = VisualBoxDetector.detectSelectionBoxes(
                snapshot = snapshot,
                workBoundsScreen = workBounds,
                density = density,
                tileHintsScreen = hints
            )
            assertEquals(
                "Expected all 8 circles via lattice completion (hints=${hints.isNotEmpty()})",
                8,
                detected.size
            )

            for (i in 0 until 8) {
                val cand = detected[i]
                val (expX, expY) = expectedCenters[i]
                assertTrue(
                    "Circle $i X mismatch (hints=${hints.isNotEmpty()}): got ${cand.x}, expected $expX",
                    abs(cand.x - expX) <= 12f
                )
                assertTrue(
                    "Circle $i Y mismatch (hints=${hints.isNotEmpty()}): got ${cand.y}, expected $expY",
                    abs(cand.y - expY) <= 12f
                )
                assertEquals(VisualBoxShape.CIRCLE, cand.shape)
                assertFalse("Circle $i should be unselected", cand.isSelected)
                if (i == glareIndex) {
                    assertTrue("Filled hole confidence should be >= 0.52f", cand.confidence >= 0.52f)
                }
            }

            // Confirm strict reading order: row 0 left-to-right, then row 1 left-to-right.
            for (col in 1 until 4) {
                assertTrue("Row 0 must be left-to-right", detected[col].x > detected[col - 1].x)
                assertTrue("Row 1 must be left-to-right", detected[4 + col].x > detected[4 + col - 1].x)
            }
            assertTrue("Row 1 must be below Row 0", detected[4].y > detected[0].y)
        }
    }
}
