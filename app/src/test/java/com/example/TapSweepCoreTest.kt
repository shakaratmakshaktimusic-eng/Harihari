package com.example

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.model.BuiltInProfiles
import com.example.service.NodeSelectionEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TapSweepCoreTest {

    @Test
    fun `instagram watch history skips filter pills, remove bar, selected tiles, and taps bottom-right`() {
        val root = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            setBoundsInScreen(Rect(0, 0, 1080, 2400))
        }

        val scroller = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            isScrollable = true
            setBoundsInScreen(Rect(0, 260, 1080, 2240))
        }

        // Filter chips that must NEVER be clicked
        val filterChip1 = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            isClickable = true
            text = "Newest to oldest"
            setBoundsInScreen(Rect(32, 280, 390, 368))
        }
        val filterChip2 = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            isClickable = true
            text = "All dates"
            setBoundsInScreen(Rect(410, 280, 680, 368))
        }

        // 3 uniform reel tiles
        val tile1 = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            isClickable = true
            isSelected = false
            setBoundsInScreen(Rect(6, 540, 354, 1020))
        }
        val tile2 = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            isClickable = true
            isSelected = false
            setBoundsInScreen(Rect(366, 540, 714, 1020))
        }
        // Child checkbox inside tile2 marked checked -> tile2 must be skipped
        val tile2Checkbox = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            isCheckable = true
            isChecked = true
            setBoundsInScreen(Rect(640, 945, 700, 1005))
        }
        shadowOf(tile2).addChild(tile2Checkbox)

        val tile3 = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            isClickable = true
            isSelected = false
            setBoundsInScreen(Rect(726, 540, 1074, 1020))
        }

        // Bottom Remove bar that must NEVER be clicked
        val removeBar = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            isClickable = true
            text = "Remove (13)"
            setBoundsInScreen(Rect(0, 2140, 1080, 2280))
        }

        shadowOf(scroller).apply {
            addChild(filterChip1)
            addChild(filterChip2)
            addChild(tile1)
            addChild(tile2)
            addChild(tile3)
        }
        shadowOf(root).apply {
            addChild(scroller)
            addChild(removeBar)
        }

        val watchHistoryProfile = BuiltInProfiles.defaults.first { it.id == "ig_watch_history" }
        val result = NodeSelectionEngine.discover(
            root = root,
            profile = watchHistoryProfile,
            screenWidth = 1080,
            screenHeight = 2400,
            density = 3.0f,
            overlayRect = null
        )

        assertFalse(result.isBlockingDialog)
        // Only tile1 and tile3 should be candidates (tile2 is checked, filter chips & Remove bar excluded)
        assertEquals(2, result.candidates.size)

        val first = result.candidates[0]
        // Bottom-right corner of tile1 (6..354, 540..1020)
        assertTrue(first.x > 280f && first.x < 354f)
        assertTrue(first.y > 940f && first.y < 1020f)

        val second = result.candidates[1]
        assertTrue(second.x > 1000f && second.x < 1074f)
    }

    @Test
    fun `blocking remove confirmation dialog pauses selection immediately`() {
        val root = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            setBoundsInScreen(Rect(0, 0, 1080, 2400))
        }
        val title = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            text = "Remove reels from watch history?"
            setBoundsInScreen(Rect(200, 900, 880, 980))
        }
        val removeBtn = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            isClickable = true
            text = "Remove"
            setBoundsInScreen(Rect(240, 1100, 840, 1200))
        }
        val cancelBtn = AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            isClickable = true
            text = "Cancel"
            setBoundsInScreen(Rect(240, 1210, 840, 1310))
        }

        shadowOf(root).apply {
            addChild(title)
            addChild(removeBtn)
            addChild(cancelBtn)
        }

        val profile = BuiltInProfiles.defaults.first { it.id == "ig_watch_history" }
        val result = NodeSelectionEngine.discover(
            root = root,
            profile = profile,
            screenWidth = 1080,
            screenHeight = 2400,
            density = 3.0f,
            overlayRect = null
        )

        assertTrue(result.isBlockingDialog)
        assertTrue(result.candidates.isEmpty())
    }
}
