package com.example

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.model.BuiltInProfiles
import com.example.model.SelectionMode
import com.example.service.NodeSelectionEngine
import com.example.service.ScrollAnchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TapSweepCoreTest {

    private val screenW = 1080
    private val screenH = 2400
    private val density = 3.0f

    private fun makeNode(
        bounds: Rect,
        className: String = "android.view.View",
        clickable: Boolean = false,
        scrollable: Boolean = false,
        checkable: Boolean = false,
        checked: Boolean = false,
        selected: Boolean = false,
        text: CharSequence? = null,
        contentDescription: CharSequence? = null,
        stateDescription: CharSequence? = null,
        viewId: String? = null
    ): AccessibilityNodeInfo {
        return AccessibilityNodeInfo.obtain().apply {
            isVisibleToUser = true
            this.className = className
            isClickable = clickable
            isScrollable = scrollable
            isCheckable = checkable
            isChecked = checked
            isSelected = selected
            if (text != null) this.text = text
            if (contentDescription != null) this.contentDescription = contentDescription
            if (stateDescription != null) this.stateDescription = stateDescription
            if (viewId != null) this.viewIdResourceName = viewId
            setBoundsInScreen(Rect(bounds))
        }
    }

    @Test
    fun `instagram watch history skips filter pills, remove bar, selected tiles, and taps bottom-right`() {
        val root = makeNode(Rect(0, 0, screenW, screenH))
        val scroller = makeNode(
            bounds = Rect(0, 260, screenW, 2240),
            className = "androidx.recyclerview.widget.RecyclerView",
            scrollable = true
        )

        // Filter pills that must NEVER be clicked
        val filterChip1 = makeNode(Rect(32, 280, 390, 368), clickable = true, text = "Newest to oldest")
        val filterChip2 = makeNode(Rect(410, 280, 680, 368), clickable = true, text = "All dates")
        val filterChip3 = makeNode(Rect(700, 280, 960, 368), clickable = true, text = "Sort by")

        // 3 uniform reel tiles
        val tile1 = makeNode(Rect(6, 540, 354, 1020), clickable = true)
        val tile2 = makeNode(Rect(366, 540, 714, 1020), clickable = true)
        val tile2Checkbox = makeNode(
            bounds = Rect(640, 945, 700, 1005),
            className = "android.widget.CheckBox",
            checkable = true,
            checked = true
        )
        shadowOf(tile2).addChild(tile2Checkbox)
        val tile3 = makeNode(Rect(726, 540, 1074, 1020), clickable = true)

        // Bottom Remove bar that must NEVER be clicked
        val removeBar = makeNode(Rect(0, 2140, screenW, 2280), clickable = true, text = "Remove (13)")

        shadowOf(scroller).apply {
            addChild(filterChip1)
            addChild(filterChip2)
            addChild(filterChip3)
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
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            overlayRect = null
        )

        assertFalse(result.isBlockingDialog)
        assertEquals(2, result.candidates.size)

        val first = result.candidates[0]
        assertTrue(first.x > 280f && first.x < 354f)
        assertTrue(first.y > 940f && first.y < 1020f)

        val second = result.candidates[1]
        assertTrue(second.x > 1000f && second.x < 1074f)
        assertTrue(second.y > 940f && second.y < 1020f)
    }

    @Test
    fun `normal screen with sort filter top cancel and bottom remove bar is not blocked as popup`() {
        val root = makeNode(Rect(0, 0, screenW, screenH))
        val topCancel = makeNode(Rect(24, 100, 220, 190), clickable = true, text = "Cancel")
        val sortChip = makeNode(Rect(32, 280, 260, 368), clickable = true, text = "Sort by")
        val filterChip = makeNode(Rect(280, 280, 580, 368), clickable = true, text = "Filter by date")

        val scroller = makeNode(
            bounds = Rect(0, 390, screenW, 2120),
            className = "androidx.recyclerview.widget.RecyclerView",
            scrollable = true
        )
        val tile1 = makeNode(Rect(6, 420, 354, 900), clickable = true)
        val tile2 = makeNode(Rect(366, 420, 714, 900), clickable = true)
        val tile3 = makeNode(Rect(726, 420, 1074, 900), clickable = true)
        shadowOf(scroller).apply {
            addChild(tile1)
            addChild(tile2)
            addChild(tile3)
        }

        val removeBar = makeNode(Rect(0, 2140, screenW, 2280), clickable = true, text = "Remove (5)")

        shadowOf(root).apply {
            addChild(topCancel)
            addChild(sortChip)
            addChild(filterChip)
            addChild(scroller)
            addChild(removeBar)
        }

        val profile = BuiltInProfiles.defaults.first { it.id == "ig_watch_history" }
        val result = NodeSelectionEngine.discover(
            root = root,
            profile = profile,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            overlayRect = null,
            pauseOnModalDialog = true
        )

        assertFalse(result.isBlockingDialog)
        assertEquals(3, result.candidates.size)
    }

    @Test
    fun `blocking remove confirmation dialog pauses selection immediately`() {
        val root = makeNode(Rect(0, 0, screenW, screenH))
        val title = makeNode(Rect(200, 900, 880, 980), text = "Remove reels from watch history?")
        val removeBtn = makeNode(Rect(240, 1100, 840, 1200), clickable = true, text = "Remove")
        val cancelBtn = makeNode(Rect(240, 1210, 840, 1310), clickable = true, text = "Cancel")

        shadowOf(root).apply {
            addChild(title)
            addChild(removeBtn)
            addChild(cancelBtn)
        }

        val profile = BuiltInProfiles.defaults.first { it.id == "ig_watch_history" }
        val result = NodeSelectionEngine.discover(
            root = root,
            profile = profile,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            overlayRect = null
        )

        assertTrue(result.isBlockingDialog)
        assertTrue(result.candidates.isEmpty())
    }

    @Test
    fun `native checkbox including 20dp and radio button detected while switch and toggle excluded`() {
        val root = makeNode(Rect(0, 0, screenW, screenH))
        val scroller = makeNode(
            bounds = Rect(0, 260, screenW, 2240),
            className = "android.widget.ScrollView",
            scrollable = true
        )

        // Small 20dp x 20dp CheckBox (60px at density 3.0f)
        val smallCheckBox = makeNode(
            bounds = Rect(80, 400, 140, 460),
            className = "android.widget.CheckBox",
            checkable = true,
            clickable = true
        )
        val radioBtn = makeNode(
            bounds = Rect(80, 560, 140, 620),
            className = "android.widget.RadioButton",
            checkable = true,
            clickable = true
        )
        // Switches and ToggleButtons must be strictly excluded
        val switchWidget = makeNode(
            bounds = Rect(80, 720, 200, 780),
            className = "android.widget.Switch",
            checkable = true,
            clickable = true
        )
        val materialSwitch = makeNode(
            bounds = Rect(80, 880, 140, 940),
            className = "com.google.android.material.materialswitch.MaterialSwitch",
            checkable = true,
            clickable = true
        )
        val toggleBtn = makeNode(
            bounds = Rect(80, 1040, 140, 1100),
            className = "android.widget.ToggleButton",
            checkable = true,
            clickable = true
        )

        shadowOf(scroller).apply {
            addChild(smallCheckBox)
            addChild(radioBtn)
            addChild(switchWidget)
            addChild(materialSwitch)
            addChild(toggleBtn)
        }
        shadowOf(root).addChild(scroller)

        val profile = BuiltInProfiles.defaults.first { it.id == "checkboxes_only" }
        val result = NodeSelectionEngine.discover(
            root = root,
            profile = profile,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            overlayRect = null
        )

        assertFalse(result.isBlockingDialog)
        assertEquals(2, result.candidates.size)
        assertEquals("Checkbox", result.candidates[0].sourceLabel)
        assertEquals(110f, result.candidates[0].x, 0.5f)
        assertEquals(430f, result.candidates[0].y, 0.5f)
        assertEquals("Radio", result.candidates[1].sourceLabel)
        assertEquals(110f, result.candidates[1].x, 0.5f)
        assertEquals(590f, result.candidates[1].y, 0.5f)
    }

    @Test
    fun `custom non-native selection boxes detected by resource id and description`() {
        val root = makeNode(Rect(0, 0, screenW, screenH))
        val scroller = makeNode(
            bounds = Rect(0, 260, screenW, 2240),
            className = "androidx.recyclerview.widget.RecyclerView",
            scrollable = true
        )

        val idBox = makeNode(
            bounds = Rect(80, 420, 152, 492),
            className = "android.widget.ImageView",
            clickable = true,
            viewId = "com.example.app:id/selection_checkbox"
        )
        val descBox = makeNode(
            bounds = Rect(80, 620, 152, 692),
            className = "android.widget.FrameLayout",
            clickable = true,
            contentDescription = "Not selected"
        )
        // Decoy icon with excluded description must be ignored
        val moreIcon = makeNode(
            bounds = Rect(80, 820, 152, 892),
            className = "android.widget.ImageView",
            clickable = true,
            contentDescription = "More options"
        )

        shadowOf(scroller).apply {
            addChild(idBox)
            addChild(descBox)
            addChild(moreIcon)
        }
        shadowOf(root).addChild(scroller)

        val profile = BuiltInProfiles.defaults.first { it.id == "universal_smart" }
        val result = NodeSelectionEngine.discover(
            root = root,
            profile = profile,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            overlayRect = null
        )

        assertFalse(result.isBlockingDialog)
        assertEquals(2, result.candidates.size)
        assertEquals("Custom Box", result.candidates[0].sourceLabel)
        assertEquals(116f, result.candidates[0].x, 0.5f)
        assertEquals(456f, result.candidates[0].y, 0.5f)
        assertEquals("Custom Box", result.candidates[1].sourceLabel)
        assertEquals(116f, result.candidates[1].x, 0.5f)
        assertEquals(656f, result.candidates[1].y, 0.5f)
    }

    @Test
    fun `deep nested checkbox wrapped 4 levels inside grid tile resolves to exact center`() {
        val root = makeNode(Rect(0, 0, screenW, screenH))
        val scroller = makeNode(
            bounds = Rect(0, 260, screenW, 2240),
            className = "androidx.recyclerview.widget.RecyclerView",
            scrollable = true
        )

        fun createTileWithNestedBox(tileBounds: Rect, boxBounds: Rect): AccessibilityNodeInfo {
            val tile = makeNode(tileBounds, className = "android.widget.FrameLayout", clickable = true)
            val l1 = makeNode(tileBounds, className = "android.widget.FrameLayout")
            val l2 = makeNode(tileBounds, className = "android.widget.LinearLayout")
            val l3 = makeNode(tileBounds, className = "android.widget.RelativeLayout")
            val cb = makeNode(
                bounds = boxBounds,
                className = "android.widget.CheckBox",
                checkable = true
            )
            shadowOf(l3).addChild(cb)
            shadowOf(l2).addChild(l3)
            shadowOf(l1).addChild(l2)
            shadowOf(tile).addChild(l1)
            return tile
        }

        // Place checkboxes off-corner so test proves nested box center is used, not default anchor
        val tile1 = createTileWithNestedBox(Rect(6, 540, 354, 1020), Rect(120, 680, 180, 740))
        val tile2 = createTileWithNestedBox(Rect(366, 540, 714, 1020), Rect(480, 680, 540, 740))
        val tile3 = createTileWithNestedBox(Rect(726, 540, 1074, 1020), Rect(840, 680, 900, 740))

        shadowOf(scroller).apply {
            addChild(tile1)
            addChild(tile2)
            addChild(tile3)
        }
        shadowOf(root).addChild(scroller)

        val profile = BuiltInProfiles.defaults.first { it.id == "ig_watch_history" }
        val result = NodeSelectionEngine.discover(
            root = root,
            profile = profile,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            overlayRect = null
        )

        assertFalse(result.isBlockingDialog)
        assertEquals(3, result.candidates.size)
        assertTrue(result.candidates[0].isCheckableNode)
        assertEquals(150f, result.candidates[0].x, 0.5f)
        assertEquals(710f, result.candidates[0].y, 0.5f)
        assertEquals(510f, result.candidates[1].x, 0.5f)
        assertEquals(710f, result.candidates[1].y, 0.5f)
        assertEquals(870f, result.candidates[2].x, 0.5f)
        assertEquals(710f, result.candidates[2].y, 0.5f)
    }

    @Test
    fun `deselect mode returns only already selected boxes and skips unselected`() {
        val root = makeNode(Rect(0, 0, screenW, screenH))
        val scroller = makeNode(
            bounds = Rect(0, 260, screenW, 2240),
            className = "android.widget.ScrollView",
            scrollable = true
        )

        val checked1 = makeNode(
            bounds = Rect(80, 400, 140, 460),
            className = "android.widget.CheckBox",
            checkable = true,
            checked = true
        )
        val unchecked2 = makeNode(
            bounds = Rect(80, 560, 140, 620),
            className = "android.widget.CheckBox",
            checkable = true,
            checked = false
        )
        val checked3 = makeNode(
            bounds = Rect(80, 720, 140, 780),
            className = "android.widget.CheckBox",
            checkable = true,
            checked = true
        )

        shadowOf(scroller).apply {
            addChild(checked1)
            addChild(unchecked2)
            addChild(checked3)
        }
        shadowOf(root).addChild(scroller)

        val profile = BuiltInProfiles.defaults.first { it.id == "checkboxes_only" }
        val result = NodeSelectionEngine.discover(
            root = root,
            profile = profile,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            overlayRect = null,
            skipAlreadySelected = true,
            selectionMode = SelectionMode.DESELECT
        )

        assertFalse(result.isBlockingDialog)
        assertEquals(2, result.candidates.size)
        assertTrue(result.candidates.all { it.alreadySelected })
        assertEquals(430f, result.candidates[0].y, 0.5f)
        assertEquals(750f, result.candidates[1].y, 0.5f)
    }

    @Test
    fun `strictBoxOnly rejects plain grid tiles and plain list rows without selection metadata`() {
        // Plain 3-column grid
        val gridRoot = makeNode(Rect(0, 0, screenW, screenH))
        val gridScroller = makeNode(
            bounds = Rect(0, 260, screenW, 2240),
            className = "androidx.recyclerview.widget.RecyclerView",
            scrollable = true
        )
        shadowOf(gridScroller).apply {
            addChild(makeNode(Rect(6, 540, 354, 1020), clickable = true))
            addChild(makeNode(Rect(366, 540, 714, 1020), clickable = true))
            addChild(makeNode(Rect(726, 540, 1074, 1020), clickable = true))
        }
        shadowOf(gridRoot).addChild(gridScroller)

        val gridResult = NodeSelectionEngine.discover(
            root = gridRoot,
            profile = BuiltInProfiles.defaults.first { it.id == "ig_watch_history" },
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            overlayRect = null,
            strictBoxOnly = true
        )
        assertTrue(gridResult.candidates.isEmpty())

        // Plain list rows
        val listRoot = makeNode(Rect(0, 0, screenW, screenH))
        val listScroller = makeNode(
            bounds = Rect(0, 260, screenW, 2240),
            className = "androidx.recyclerview.widget.RecyclerView",
            scrollable = true
        )
        for (i in 0..2) {
            val top = 420 + (i * 210)
            shadowOf(listScroller).addChild(
                makeNode(Rect(32, top, 1048, top + 180), clickable = true)
            )
        }
        shadowOf(listRoot).addChild(listScroller)

        val listResult = NodeSelectionEngine.discover(
            root = listRoot,
            profile = BuiltInProfiles.defaults.first { it.id == "list_items" },
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            overlayRect = null,
            strictBoxOnly = true
        )
        assertTrue(listResult.candidates.isEmpty())
    }

    @Test
    fun `smart auto detects 4-column photo grid automatically`() {
        val root = makeNode(Rect(0, 0, screenW, screenH))
        val scroller = makeNode(
            bounds = Rect(0, 260, screenW, 2240),
            className = "androidx.recyclerview.widget.RecyclerView",
            scrollable = true
        )

        val tileSize = 260
        val gap = 8
        for (row in 0..1) {
            val top = 400 + row * (tileSize + gap)
            for (col in 0..3) {
                val left = 8 + col * (tileSize + gap)
                shadowOf(scroller).addChild(
                    makeNode(Rect(left, top, left + tileSize, top + tileSize), clickable = true)
                )
            }
        }
        shadowOf(root).addChild(scroller)

        val smartProfile = BuiltInProfiles.defaults.first { it.id == "universal_smart" }
        assertEquals(0, smartProfile.columns)

        val result = NodeSelectionEngine.discover(
            root = root,
            profile = smartProfile,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            overlayRect = null
        )

        assertFalse(result.isBlockingDialog)
        assertEquals(8, result.candidates.size)
        assertEquals(4, result.diagnostics.detectedColumns)
        assertTrue(result.diagnostics.usedStrategy.contains("4-Col"))
    }

    @Test
    fun `horizontal scroll view chip bar is ignored when finding primary vertical scroller`() {
        val root = makeNode(Rect(0, 0, screenW, screenH))
        val horizontalChipBar = makeNode(
            bounds = Rect(0, 260, screenW, 920),
            className = "android.widget.HorizontalScrollView",
            scrollable = true
        )
        val verticalFeed = makeNode(
            bounds = Rect(0, 420, screenW, 2200),
            className = "androidx.recyclerview.widget.RecyclerView",
            scrollable = true
        )
        shadowOf(root).apply {
            addChild(horizontalChipBar)
            addChild(verticalFeed)
        }

        val chosenBounds = NodeSelectionEngine.findPrimaryScrollableBounds(
            root = root,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density
        )
        assertEquals(Rect(0, 420, screenW, 2200), chosenBounds)

        // When only a HorizontalScrollView exists, no primary vertical scroller should be returned
        val onlyHorizontalRoot = makeNode(Rect(0, 0, screenW, screenH))
        val onlyHorizontal = makeNode(
            bounds = Rect(0, 260, screenW, 400),
            className = "android.widget.HorizontalScrollView",
            scrollable = true
        )
        shadowOf(onlyHorizontalRoot).addChild(onlyHorizontal)
        assertNull(
            NodeSelectionEngine.findPrimaryScrollableBounds(
                root = onlyHorizontalRoot,
                screenWidth = screenW,
                screenHeight = screenH,
                density = density
            )
        )
    }

    @Test
    fun `deep node trees over 900 nodes still discover checkboxes past index 700`() {
        val root = makeNode(Rect(0, 0, screenW, screenH))
        val scroller = makeNode(
            bounds = Rect(0, 260, screenW, 2240),
            className = "androidx.recyclerview.widget.RecyclerView",
            scrollable = true
        )

        // Add 930 filler nodes (30 containers x 30 leaf TextViews) before checkboxes
        for (group in 0 until 30) {
            val container = makeNode(Rect(10, 300, 1000, 380), className = "android.widget.FrameLayout")
            for (leaf in 0 until 30) {
                val text = makeNode(
                    bounds = Rect(200, 310, 300, 340),
                    className = "android.widget.TextView",
                    text = "Item $group-$leaf"
                )
                shadowOf(container).addChild(text)
            }
            shadowOf(scroller).addChild(container)
        }

        // Checkboxes placed past node index 930 (well past 700)
        val lateCb1 = makeNode(
            bounds = Rect(80, 1000, 140, 1060),
            className = "android.widget.CheckBox",
            checkable = true,
            clickable = true
        )
        val lateCb2 = makeNode(
            bounds = Rect(80, 1200, 140, 1260),
            className = "android.widget.CheckBox",
            checkable = true,
            clickable = true
        )
        shadowOf(scroller).apply {
            addChild(lateCb1)
            addChild(lateCb2)
        }
        shadowOf(root).addChild(scroller)

        val profile = BuiltInProfiles.defaults.first { it.id == "checkboxes_only" }
        val result = NodeSelectionEngine.discover(
            root = root,
            profile = profile,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            overlayRect = null
        )

        assertTrue(result.diagnostics.totalNodesScanned > 900)
        assertEquals(2, result.candidates.size)
        assertEquals(110f, result.candidates[0].x, 0.5f)
        assertEquals(1030f, result.candidates[0].y, 0.5f)
        assertEquals(110f, result.candidates[1].x, 0.5f)
        assertEquals(1230f, result.candidates[1].y, 0.5f)
    }

    @Test
    fun `gallery 4-col grid with all non-clickable tiles detects all tiles and populates tileHints`() {
        val root = makeNode(Rect(0, 0, screenW, screenH))
        val scroller = makeNode(
            bounds = Rect(0, 260, screenW, 2240),
            className = "androidx.recyclerview.widget.RecyclerView",
            scrollable = true
        )

        val tileSize = 260
        val gap = 8
        for (row in 0..1) {
            val top = 400 + row * (tileSize + gap)
            for (col in 0..3) {
                val left = 8 + col * (tileSize + gap)
                val tile = makeNode(
                    bounds = Rect(left, top, left + tileSize, top + tileSize),
                    className = "android.widget.ImageView",
                    clickable = false,
                    checkable = false,
                    contentDescription = "Gallery photo R${row}C${col}"
                ).apply {
                    isLongClickable = false
                }
                shadowOf(scroller).addChild(tile)
            }
        }
        shadowOf(root).addChild(scroller)

        val smartProfile = BuiltInProfiles.defaults.first { it.id == "universal_smart" }
        val result = NodeSelectionEngine.discover(
            root = root,
            profile = smartProfile,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            overlayRect = null
        )

        assertFalse(result.isBlockingDialog)
        assertEquals(8, result.candidates.size)
        assertEquals(8, result.tileHints.size)
        assertEquals(4, result.diagnostics.detectedColumns)
        assertEquals(8, result.scrollAnchors.size)
    }

    @Test
    fun `nodes with ACTION_CLICK in actionList despite isClickable false are accepted`() {
        val root = makeNode(Rect(0, 0, screenW, screenH))
        val scroller = makeNode(
            bounds = Rect(0, 260, screenW, 2240),
            className = "androidx.recyclerview.widget.RecyclerView",
            scrollable = true
        )

        // Only 3 tiles (< 4 structural fallback threshold) so acceptance proves ACTION_CLICK is honored
        val rects = listOf(
            Rect(6, 540, 354, 1020),
            Rect(366, 540, 714, 1020),
            Rect(726, 540, 1074, 1020)
        )
        for ((index, rect) in rects.withIndex()) {
            val tile = makeNode(
                bounds = rect,
                className = "android.view.View",
                clickable = false,
                checkable = false,
                contentDescription = "Compose item $index"
            ).apply {
                isLongClickable = false
                addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
            }
            shadowOf(scroller).addChild(tile)
        }
        shadowOf(root).addChild(scroller)

        val profile = BuiltInProfiles.defaults.first { it.id == "ig_watch_history" }
        val result = NodeSelectionEngine.discover(
            root = root,
            profile = profile,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            overlayRect = null
        )

        assertFalse(result.isBlockingDialog)
        assertEquals(3, result.candidates.size)
        assertEquals(3, result.tileHints.size)
    }

    @Test
    fun `large action_mode_container wrapping grid does not exclude tiles`() {
        val root = makeNode(Rect(0, 0, screenW, screenH))
        val actionModeContainer = makeNode(
            bounds = Rect(0, 0, screenW, screenH),
            className = "android.widget.FrameLayout",
            viewId = "com.gallery:id/action_mode_container"
        )
        val scroller = makeNode(
            bounds = Rect(0, 260, screenW, 2240),
            className = "androidx.recyclerview.widget.RecyclerView",
            scrollable = true
        )

        for (col in 0..2) {
            val left = 6 + col * 360
            shadowOf(scroller).addChild(
                makeNode(
                    bounds = Rect(left, 540, left + 348, 1020),
                    clickable = true,
                    viewId = "com.gallery:id/fabric_photo_$col"
                )
            )
        }
        shadowOf(actionModeContainer).addChild(scroller)
        shadowOf(root).addChild(actionModeContainer)

        val profile = BuiltInProfiles.defaults.first { it.id == "universal_smart" }
        val result = NodeSelectionEngine.discover(
            root = root,
            profile = profile,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            overlayRect = null
        )

        assertFalse(result.isBlockingDialog)
        assertEquals(3, result.candidates.size)
        assertEquals(3, result.tileHints.size)
    }

    @Test
    fun `photo and video tiles with camera and play descriptions are not excluded`() {
        val root = makeNode(Rect(0, 0, screenW, screenH))
        val scroller = makeNode(
            bounds = Rect(0, 260, screenW, 2240),
            className = "androidx.recyclerview.widget.RecyclerView",
            scrollable = true
        )

        val cameraBox = makeNode(
            bounds = Rect(80, 420, 152, 492),
            className = "android.widget.ImageView",
            clickable = true,
            contentDescription = "Camera photo taken today, not selected"
        )
        val playBox = makeNode(
            bounds = Rect(80, 620, 152, 692),
            className = "android.widget.ImageView",
            clickable = true,
            contentDescription = "Play video reel, not selected"
        )
        val newReelBox = makeNode(
            bounds = Rect(80, 820, 152, 892),
            className = "android.widget.ImageView",
            clickable = true,
            contentDescription = "New reel, not selected"
        )
        val starBox = makeNode(
            bounds = Rect(80, 1020, 152, 1092),
            className = "android.widget.ImageView",
            clickable = true,
            contentDescription = "Star clip, not selected"
        )

        shadowOf(scroller).apply {
            addChild(cameraBox)
            addChild(playBox)
            addChild(newReelBox)
            addChild(starBox)
        }
        shadowOf(root).addChild(scroller)

        val profile = BuiltInProfiles.defaults.first { it.id == "universal_smart" }
        val result = NodeSelectionEngine.discover(
            root = root,
            profile = profile,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            overlayRect = null
        )

        assertFalse(result.isBlockingDialog)
        assertEquals(4, result.candidates.size)
        assertTrue(result.candidates.all { it.sourceLabel == "Custom Box" })
    }

    @Test
    fun `measureAnchorScrollDelta returns exact median pixel shift and null when unrelated or unmoved`() {
        val prev = listOf(
            ScrollAnchor(key = "d:photo_1", centerY = 1000, centerX = 200, width = 260, height = 260),
            ScrollAnchor(key = "d:photo_2", centerY = 1300, centerX = 500, width = 260, height = 260),
            ScrollAnchor(key = "d:photo_3", centerY = 1600, centerX = 800, width = 260, height = 260),
            ScrollAnchor(key = "d:outlier", centerY = 1900, centerX = 200, width = 260, height = 260)
        )
        // Shifts: 500, 492, 508 (agree within 25px -> median 500) + outlier shift 120
        val curr = listOf(
            ScrollAnchor(key = "d:photo_1", centerY = 500, centerX = 200, width = 260, height = 260),
            ScrollAnchor(key = "d:photo_2", centerY = 808, centerX = 500, width = 260, height = 260),
            ScrollAnchor(key = "d:photo_3", centerY = 1092, centerX = 800, width = 260, height = 260),
            ScrollAnchor(key = "d:outlier", centerY = 1780, centerX = 200, width = 260, height = 260)
        )

        assertEquals(500, NodeSelectionEngine.measureAnchorScrollDelta(prev, curr, maxReasonableShiftPx = 1500))

        // Unrelated keys -> null
        val unrelated = listOf(
            ScrollAnchor(key = "d:other_1", centerY = 500, centerX = 200, width = 260, height = 260),
            ScrollAnchor(key = "d:other_2", centerY = 800, centerX = 500, width = 260, height = 260)
        )
        assertNull(NodeSelectionEngine.measureAnchorScrollDelta(prev, unrelated, maxReasonableShiftPx = 1500))

        // Unmoved anchors (delta == 0) -> null
        assertNull(NodeSelectionEngine.measureAnchorScrollDelta(prev, prev, maxReasonableShiftPx = 1500))

        // Implausibly large jump (> maxReasonableShiftPx) -> null
        assertNull(NodeSelectionEngine.measureAnchorScrollDelta(prev, curr, maxReasonableShiftPx = 100))

        // Backward scroll (negative delta) -> null
        assertNull(NodeSelectionEngine.measureAnchorScrollDelta(curr, prev, maxReasonableShiftPx = 1500))
    }
}
