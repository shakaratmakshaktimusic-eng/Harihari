package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.model.DetectionStrategy
import com.example.model.PlatformProfile
import com.example.model.ScanDiagnostics
import com.example.model.SelectionMode
import com.example.model.TapAnchor
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ScrollAnchor(
    val key: String,
    val centerY: Int,
    val centerX: Int,
    val width: Int,
    val height: Int
)

data class SelectionCandidate(
    val x: Float,
    val y: Float,
    val bounds: Rect,
    val boxBounds: Rect,
    val signature: String,
    val node: AccessibilityNodeInfo?,
    val stateNode: AccessibilityNodeInfo?,
    val isCheckableNode: Boolean,
    val confidence: Float = 1f,
    val sourceLabel: String = "Box",
    val alreadySelected: Boolean = false
)

data class DiscoveryResult(
    val candidates: List<SelectionCandidate>,
    val isBlockingDialog: Boolean = false,
    val blockingReason: String = "",
    val scrollBounds: Rect? = null,
    val workBounds: Rect? = null,
    val detectedCount: Int = candidates.size,
    val diagnostics: ScanDiagnostics = ScanDiagnostics(),
    val tileHints: List<Rect> = emptyList(),
    val scrollAnchors: List<ScrollAnchor> = emptyList()
)

object NodeSelectionEngine {

    private class NodeEntry(
        val node: AccessibilityNodeInfo,
        val rect: Rect,
        val parent: NodeEntry?,
        val depth: Int,
        val visible: Boolean = true
    )

    private data class GridDiscoveryResult(
        val candidates: List<SelectionCandidate>,
        val detectedColumns: Int,
        val tileHints: List<Rect>,
        val clusterEntries: List<NodeEntry>
    )

    private data class ListDiscoveryResult(
        val candidates: List<SelectionCandidate>,
        val tileHints: List<Rect>,
        val clusterEntries: List<NodeEntry>
    )

    private val EXCLUDED_TEXT_PREFIXES = listOf(
        "newest to oldest",
        "oldest to newest",
        "all dates",
        "all authors",
        "filter by",
        "sort by",
        "sorted by",
        "group by",
        "remove (",
        "delete (",
        "move (",
        "archive (",
        "share (",
        "download (",
        "select all",
        "deselect all",
        "unselect all",
        "clear all",
        "navigate up",
        "go back",
        "more options",
        "show filter",
        "search "
    )

    private val EXCLUDED_EXACT_TEXTS = setOf(
        "remove",
        "delete",
        "trash",
        "cancel",
        "select",
        "select all",
        "deselect all",
        "done",
        "back",
        "ok",
        "confirm",
        "discard",
        "apply",
        "reset",
        "clear",
        "watch history",
        "filter",
        "filters",
        "sort",
        "search",
        "close",
        "dismiss",
        "not now",
        "skip",
        "next",
        "save",
        "share",
        "send",
        "forward",
        "reply",
        "archive",
        "move",
        "copy",
        "download",
        "report",
        "block",
        "uninstall",
        "empty",
        "more",
        "menu",
        "options",
        "settings",
        "edit",
        "manage"
    )

    private val EXCLUDED_VIEW_ID_TOKENS = listOf(
        "toolbar",
        "action_bar",
        "app_bar",
        "appbar",
        "collapsing_toolbar",
        "bottom_nav",
        "bottomnav",
        "bottom_bar",
        "bottombar",
        "navigation_bar",
        "navbar",
        "tab_layout",
        "tablayout",
        "floating_action",
        "search_bar",
        "search_plate",
        "search_src",
        "filter_bar",
        "filter_chip",
        "sort_chip",
        "action_mode",
        "menu_item",
        "overflow",
        "btn_delete",
        "btn_remove",
        "btn_cancel",
        "btn_done",
        "btn_back",
        "btn_close",
        "btn_share",
        "btn_search",
        "btn_filter",
        "btn_sort",
        "select_all",
        "nav_back"
    )

    private val EXCLUDED_EXACT_VIEW_IDS = setOf(
        "fab",
        "fab_button",
        "floating_action_button"
    )

    private val CUSTOM_BOX_ID_TOKENS = listOf(
        "checkbox",
        "check_box",
        "check_icon",
        "checkmark",
        "check_mark",
        "checked_icon",
        "select_box",
        "select_circle",
        "select_icon",
        "select_indicator",
        "selection_box",
        "selection_circle",
        "selection_indicator",
        "selection_icon",
        "selection_check",
        "selection_toggle",
        "multi_select",
        "multiselect",
        "picker_check",
        "media_select",
        "thumbnail_select",
        "item_check",
        "row_check",
        "btn_check",
        "circle_check",
        "bulk_select",
        "radio_button",
        "radio_icon",
        "tick_icon",
        "item_select_indicator"
    )

    private val CUSTOM_BOX_TEXT_TOKENS = listOf(
        "checkbox",
        "check box",
        "unchecked",
        "not checked",
        "not selected",
        "unselected",
        "tap to select",
        "select item",
        "deselect",
        "uncheck",
        "mark as selected",
        "selection indicator",
        "selection circle",
        "selection box",
        "radio button"
    )

    private val EXCLUDED_ICON_DESC_TOKENS = listOf(
        "more options",
        "more actions",
        "overflow",
        "menu",
        "share",
        "like",
        "heart",
        "favorite",
        "favourite",
        "bookmark",
        "comment",
        "reply",
        "forward",
        "send",
        "delete",
        "remove",
        "trash",
        "download",
        "upload",
        "search",
        "filter",
        "sort",
        "close",
        "dismiss",
        "back",
        "navigate up",
        "settings",
        "microphone",
        "mic",
        "pause",
        "mute",
        "unmute",
        "volume",
        "expand",
        "collapse",
        "info",
        "help",
        "edit",
        "add",
        "create",
        "refresh"
    )

    private val STRICT_CONFIRM_DIALOG_PHRASES = listOf(
        "remove reels from watch history",
        "remove from watch history?",
        "delete selected items",
        "delete selected photos",
        "delete selected messages",
        "move to trash?",
        "permanently delete",
        "are you sure you want to delete",
        "are you sure you want to remove",
        "discard changes?"
    )

    private val DESTRUCTIVE_BUTTON_TEXTS = setOf(
        "remove",
        "delete",
        "discard",
        "empty trash",
        "clear",
        "uninstall",
        "move to trash"
    )

    private val CANCEL_BUTTON_TEXTS = setOf(
        "cancel",
        "not now",
        "keep",
        "no",
        "go back"
    )

    fun discover(
        root: AccessibilityNodeInfo?,
        profile: PlatformProfile,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        overlayRect: Rect?,
        skipAlreadySelected: Boolean = true,
        selectionMode: SelectionMode = SelectionMode.SELECT,
        strictBoxOnly: Boolean = false,
        pauseOnModalDialog: Boolean = true,
        ownPackageName: String? = null
    ): DiscoveryResult {
        if (root == null || screenWidth <= 0 || screenHeight <= 0) {
            return DiscoveryResult(
                candidates = emptyList(),
                diagnostics = ScanDiagnostics(summary = "Waiting for an app window...")
            )
        }

        val entries = mutableListOf<NodeEntry>()
        collectNodeEntries(
            node = root,
            parent = null,
            depth = 0,
            out = entries,
            maxNodes = 2500,
            maxDepth = 45,
            ownPackageName = ownPackageName
        )

        val primaryScroller = findPrimaryScrollableContainer(entries, screenWidth, screenHeight, density)
        val rawScrollBounds = primaryScroller?.rect?.let { Rect(it) }

        val topBarBottom = findTopBarBottom(entries, screenWidth, screenHeight, density)
        val bottomBarTop = findBottomActionBarTop(entries, screenWidth, screenHeight, density)

        val workBounds = if (rawScrollBounds != null) {
            Rect(rawScrollBounds).apply {
                if (topBarBottom != null && topBarBottom < centerY()) {
                    top = max(top, topBarBottom)
                }
                if (bottomBarTop != null && bottomBarTop > centerY()) {
                    bottom = min(bottom, bottomBarTop - (4f * density).roundToInt())
                }
            }
        } else {
            Rect(
                0,
                max((screenHeight * 0.08f).roundToInt(), topBarBottom ?: 0),
                screenWidth,
                min((screenHeight * 0.94f).roundToInt(), bottomBarTop?.minus((4f * density).roundToInt()) ?: screenHeight)
            )
        }

        var skippedExcluded = 0
        var skippedTargetState = 0
        val explicitBoxAnchorEntries = mutableListOf<NodeEntry>()
        val childrenByParent = buildChildrenMap(entries)

        val nativeCheckboxes = findNativeCheckableCandidates(
            entries = entries,
            workBounds = workBounds,
            overlayRect = overlayRect,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            density = density,
            selectionMode = selectionMode,
            skipAlreadyInTarget = skipAlreadySelected,
            onExcluded = { skippedExcluded++ },
            onSkippedState = { skippedTargetState++ },
            onAnchorEntry = { explicitBoxAnchorEntries.add(it) }
        )

        val customBoxes = findCustomBoxCandidates(
            entries = entries,
            workBounds = workBounds,
            overlayRect = overlayRect,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            density = density,
            selectionMode = selectionMode,
            skipAlreadyInTarget = skipAlreadySelected,
            existingBoxes = nativeCheckboxes,
            onExcluded = { skippedExcluded++ },
            onSkippedState = { skippedTargetState++ },
            onAnchorEntry = { explicitBoxAnchorEntries.add(it) }
        )

        val allExplicitBoxes = nativeCheckboxes + customBoxes

        // Compute grid and list candidates only when needed or for diagnostics
        var gridCandidates: List<SelectionCandidate> = emptyList()
        var listCandidates: List<SelectionCandidate> = emptyList()
        var gridTileHints: List<Rect> = emptyList()
        var listTileHints: List<Rect> = emptyList()
        var gridClusterEntries: List<NodeEntry> = emptyList()
        var listClusterEntries: List<NodeEntry> = emptyList()
        var detectedColumns = if (profile.columns > 0) profile.columns else 0
        var usedStrategyLabel = profile.strategy.label

        when (profile.strategy) {
            DetectionStrategy.CHECKBOXES_ONLY -> {
                usedStrategyLabel = "Boxes Only"
            }

            DetectionStrategy.GRID_TILES -> {
                val gridResult = findGridCandidates(
                    entries = entries,
                    childrenByParent = childrenByParent,
                    primaryScroller = primaryScroller,
                    workBounds = workBounds,
                    requestedColumns = profile.columns,
                    anchor = profile.tapAnchor,
                    overlayRect = overlayRect,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    density = density,
                    selectionMode = selectionMode,
                    skipAlreadyInTarget = skipAlreadySelected,
                    strictBoxOnly = strictBoxOnly,
                    onExcluded = { skippedExcluded++ },
                    onSkippedState = { skippedTargetState++ }
                )
                gridCandidates = gridResult.candidates
                detectedColumns = gridResult.detectedColumns
                gridTileHints = gridResult.tileHints
                gridClusterEntries = gridResult.clusterEntries
                usedStrategyLabel = if (detectedColumns > 0) "Grid ($detectedColumns-Col)" else "Grid"
            }

            DetectionStrategy.LIST_ROWS -> {
                val listResult = findListRowCandidates(
                    entries = entries,
                    childrenByParent = childrenByParent,
                    primaryScroller = primaryScroller,
                    workBounds = workBounds,
                    anchor = profile.tapAnchor,
                    overlayRect = overlayRect,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    density = density,
                    selectionMode = selectionMode,
                    skipAlreadyInTarget = skipAlreadySelected,
                    strictBoxOnly = strictBoxOnly,
                    onExcluded = { skippedExcluded++ },
                    onSkippedState = { skippedTargetState++ }
                )
                listCandidates = listResult.candidates
                listTileHints = listResult.tileHints
                listClusterEntries = listResult.clusterEntries
                detectedColumns = 1
                usedStrategyLabel = "List Rows"
            }

            DetectionStrategy.SMART_AUTO -> {
                if (allExplicitBoxes.size >= 2) {
                    usedStrategyLabel = if (nativeCheckboxes.size >= customBoxes.size) {
                        "Native Checkboxes"
                    } else {
                        "Custom Boxes"
                    }
                } else {
                    val gridResult = findGridCandidates(
                        entries = entries,
                        childrenByParent = childrenByParent,
                        primaryScroller = primaryScroller,
                        workBounds = workBounds,
                        requestedColumns = profile.columns,
                        anchor = profile.tapAnchor,
                        overlayRect = overlayRect,
                        screenWidth = screenWidth,
                        screenHeight = screenHeight,
                        density = density,
                        selectionMode = selectionMode,
                        skipAlreadyInTarget = skipAlreadySelected,
                        strictBoxOnly = strictBoxOnly,
                        onExcluded = { skippedExcluded++ },
                        onSkippedState = { skippedTargetState++ }
                    )
                    gridCandidates = gridResult.candidates
                    detectedColumns = gridResult.detectedColumns
                    gridTileHints = gridResult.tileHints
                    gridClusterEntries = gridResult.clusterEntries

                    if (gridCandidates.size >= 2) {
                        usedStrategyLabel = "Auto Grid ($detectedColumns-Col)"
                    } else {
                        val listResult = findListRowCandidates(
                            entries = entries,
                            childrenByParent = childrenByParent,
                            primaryScroller = primaryScroller,
                            workBounds = workBounds,
                            anchor = profile.tapAnchor,
                            overlayRect = overlayRect,
                            screenWidth = screenWidth,
                            screenHeight = screenHeight,
                            density = density,
                            selectionMode = selectionMode,
                            skipAlreadyInTarget = skipAlreadySelected,
                            strictBoxOnly = strictBoxOnly,
                            onExcluded = { skippedExcluded++ },
                            onSkippedState = { skippedTargetState++ }
                        )
                        listCandidates = listResult.candidates
                        listTileHints = listResult.tileHints
                        listClusterEntries = listResult.clusterEntries
                        if (listCandidates.size >= 2) {
                            detectedColumns = 1
                            usedStrategyLabel = "Auto List"
                        } else if (allExplicitBoxes.isNotEmpty()) {
                            usedStrategyLabel = "Single Box"
                        } else {
                            usedStrategyLabel = "Auto-Detect"
                        }
                    }
                }
            }
        }

        val chosenRaw = when (profile.strategy) {
            DetectionStrategy.CHECKBOXES_ONLY -> allExplicitBoxes
            DetectionStrategy.GRID_TILES -> {
                if (gridCandidates.size >= 2) {
                    gridCandidates
                } else if (allExplicitBoxes.size >= 2) {
                    usedStrategyLabel = "Checkboxes (Grid Fallback)"
                    allExplicitBoxes
                } else {
                    gridCandidates.ifEmpty { allExplicitBoxes }
                }
            }
            DetectionStrategy.LIST_ROWS -> {
                if (allExplicitBoxes.size >= 2 && listCandidates.size < allExplicitBoxes.size) {
                    usedStrategyLabel = "List Checkboxes"
                    allExplicitBoxes
                } else if (listCandidates.isNotEmpty()) {
                    listCandidates
                } else {
                    allExplicitBoxes
                }
            }
            DetectionStrategy.SMART_AUTO -> {
                when {
                    allExplicitBoxes.size >= 2 -> allExplicitBoxes
                    gridCandidates.size >= 2 -> gridCandidates
                    listCandidates.size >= 2 -> listCandidates
                    allExplicitBoxes.isNotEmpty() -> allExplicitBoxes
                    else -> gridCandidates.ifEmpty { listCandidates }
                }
            }
        }

        val deduped = deduplicateCandidates(chosenRaw, density)
        val sorted = sortReadingOrder(deduped, density)

        val tileHints = when {
            gridTileHints.size >= 2 -> gridTileHints
            listTileHints.size >= 2 -> listTileHints
            gridTileHints.isNotEmpty() -> gridTileHints
            else -> listTileHints
        }

        val anchorEntries = when {
            gridClusterEntries.size >= 2 -> gridClusterEntries
            listClusterEntries.size >= 2 -> listClusterEntries
            explicitBoxAnchorEntries.isNotEmpty() -> explicitBoxAnchorEntries
            else -> gridClusterEntries.ifEmpty { listClusterEntries }
        }
        val scrollAnchors = extractScrollAnchors(
            itemEntries = anchorEntries,
            extraEntries = explicitBoxAnchorEntries,
            workBounds = workBounds
        )

        // Smart modal dialog check: NEVER block a normal screen that already exposes selectable items
        // inside a real scrollable list/grid, or a screen that merely has "Sort by" / "Filter by" chips!
        val blockingReason = if (pauseOnModalDialog) {
            detectGenuineBlockingDialog(
                entries = entries,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                hasSelectableContent = sorted.size >= 2 && rawScrollBounds != null
            )
        } else {
            null
        }

        if (blockingReason != null) {
            return DiscoveryResult(
                candidates = emptyList(),
                isBlockingDialog = true,
                blockingReason = blockingReason,
                scrollBounds = null,
                workBounds = workBounds,
                diagnostics = ScanDiagnostics(
                    totalNodesScanned = entries.size,
                    nativeCheckboxesFound = nativeCheckboxes.size,
                    customBoxesFound = customBoxes.size,
                    gridTilesFound = gridCandidates.size,
                    listRowsFound = listCandidates.size,
                    skippedAlreadyInTargetState = skippedTargetState,
                    skippedExcluded = skippedExcluded,
                    detectedColumns = detectedColumns,
                    usedStrategy = "Popup Guard",
                    summary = blockingReason
                ),
                tileHints = emptyList(),
                scrollAnchors = emptyList()
            )
        }

        val summary = when {
            sorted.isNotEmpty() ->
                "Found ${sorted.size} ${if (sorted.size == 1) "box" else "boxes"} via $usedStrategyLabel" +
                    if (skippedTargetState > 0) " ($skippedTargetState already ${if (selectionMode == SelectionMode.SELECT) "selected" else "unchecked"})" else ""
            skippedTargetState > 0 ->
                "All $skippedTargetState visible boxes are already ${if (selectionMode == SelectionMode.SELECT) "selected" else "unchecked"}"
            strictBoxOnly ->
                "No explicit checkboxes found on this screen (Strict Box-Only is ON)"
            else ->
                "No selection boxes found — enter Select mode in the app first"
        }

        return DiscoveryResult(
            candidates = sorted,
            isBlockingDialog = false,
            scrollBounds = rawScrollBounds,
            workBounds = workBounds,
            detectedCount = sorted.size,
            diagnostics = ScanDiagnostics(
                totalNodesScanned = entries.size,
                nativeCheckboxesFound = nativeCheckboxes.size,
                customBoxesFound = customBoxes.size,
                gridTilesFound = gridCandidates.size,
                listRowsFound = listCandidates.size,
                skippedAlreadyInTargetState = skippedTargetState,
                skippedExcluded = skippedExcluded,
                detectedColumns = detectedColumns,
                usedStrategy = usedStrategyLabel,
                summary = summary
            ),
            tileHints = tileHints,
            scrollAnchors = scrollAnchors
        )
    }

    fun findCandidates(
        root: AccessibilityNodeInfo?,
        profile: PlatformProfile,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        overlayRect: Rect?
    ): List<SelectionCandidate> {
        return discover(root, profile, screenWidth, screenHeight, density, overlayRect).candidates
    }

    fun findPrimaryScrollableBounds(
        root: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int,
        density: Float = 2.75f
    ): Rect? {
        return findPrimaryScrollableNode(root, screenWidth, screenHeight, density)?.let { node ->
            Rect().apply { node.getBoundsInScreen(this) }
        }
    }

    fun findPrimaryScrollableNode(
        root: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int,
        density: Float = 2.75f
    ): AccessibilityNodeInfo? {
        if (root == null) return null
        val entries = mutableListOf<NodeEntry>()
        collectNodeEntries(root, null, 0, entries, maxNodes = 900, maxDepth = 35, ownPackageName = null)
        return findPrimaryScrollableContainer(entries, screenWidth, screenHeight, density)?.node
    }

    /**
     * Measures exact vertical scroll shift in pixels between two viewport snapshots
     * using anchors that have unique non-empty keys in both snapshots.
     * Prefers the median of positive matching deltas agreeing within 25px when >= 2 match.
     */
    fun measureAnchorScrollDelta(
        prevAnchors: List<ScrollAnchor>,
        currAnchors: List<ScrollAnchor>,
        maxReasonableShiftPx: Int
    ): Int? {
        if (prevAnchors.isEmpty() || currAnchors.isEmpty() || maxReasonableShiftPx <= 0) {
            return null
        }

        val prevCounts = prevAnchors.groupingBy { it.key }.eachCount()
        val currCounts = currAnchors.groupingBy { it.key }.eachCount()

        val prevByKey = prevAnchors
            .filter { it.key.isNotEmpty() && prevCounts[it.key] == 1 }
            .associateBy { it.key }

        val deltas = mutableListOf<Int>()
        for (curr in currAnchors) {
            if (curr.key.isEmpty() || currCounts[curr.key] != 1) continue
            val prev = prevByKey[curr.key] ?: continue
            if (prev.width > 0 && curr.width > 0 &&
                abs(prev.width - curr.width) > max(12, (prev.width * 0.2f).roundToInt())
            ) {
                continue
            }
            val delta = prev.centerY - curr.centerY
            if (delta in 1..maxReasonableShiftPx) {
                deltas.add(delta)
            }
        }

        if (deltas.isEmpty()) return null
        if (deltas.size == 1) return deltas[0]

        val sorted = deltas.sorted()
        var bestStart = 0
        var bestEnd = 0
        var left = 0
        for (right in sorted.indices) {
            while (sorted[right] - sorted[left] > 25) {
                left++
            }
            if ((right - left) > (bestEnd - bestStart)) {
                bestStart = left
                bestEnd = right
            }
        }

        val agreedCount = bestEnd - bestStart + 1
        val target = if (agreedCount >= 2) {
            sorted.subList(bestStart, bestEnd + 1)
        } else {
            sorted
        }
        val mid = target.size / 2
        return if (target.size % 2 == 1) {
            target[mid]
        } else {
            ((target[mid - 1] + target[mid]) / 2.0).roundToInt()
        }
    }

    /**
     * Strict, low-false-positive modal confirmation dialog detector.
     * Will NEVER trigger on normal list/grid screens containing "Sort by", "Filter by",
     * or a multi-select toolbar showing "Cancel" alongside a bottom "Remove"/"Delete" button.
     */
    private fun detectGenuineBlockingDialog(
        entries: List<NodeEntry>,
        screenWidth: Int,
        screenHeight: Int,
        hasSelectableContent: Boolean
    ): String? {
        // If we clearly see multiple selectable items inside a scrollable list/grid,
        // the user is on the working selection screen, NOT blocked by a confirmation modal.
        if (hasSelectableContent) return null

        var hasCancelBtn = false
        var hasDestructiveBtn = false
        var cancelRect: Rect? = null
        var destructiveRect: Rect? = null
        var matchedPhrase: String? = null

        val midTop = (screenHeight * 0.14f).roundToInt()
        val midBottom = (screenHeight * 0.86f).roundToInt()

        for (entry in entries) {
            if (!entry.visible) continue
            val node = entry.node
            val rect = entry.rect
            val txt = buildNodeText(node)
            if (txt.isEmpty()) continue

            if (STRICT_CONFIRM_DIALOG_PHRASES.any { txt.contains(it) }) {
                matchedPhrase = "Confirmation popup open"
            }

            // Real modal confirmation buttons appear near the center or compact dialog region,
            // NOT as a top-bar "Cancel" paired with a bottom-bar "Remove (12)".
            val isInModalRegion = rect.centerY() in midTop..midBottom
            val isClickable = node.isClickable || (entry.parent?.node?.isClickable == true)
            if (isClickable && isInModalRegion) {
                if (CANCEL_BUTTON_TEXTS.contains(txt)) {
                    hasCancelBtn = true
                    cancelRect = rect
                }
                if (DESTRUCTIVE_BUTTON_TEXTS.contains(txt)) {
                    hasDestructiveBtn = true
                    destructiveRect = rect
                }
            }
        }

        if (matchedPhrase != null) {
            return matchedPhrase
        }

        // Only treat Cancel + Destructive as a blocking dialog when the two buttons are
        // reasonably close together (inside the same dialog card, < 38% of screen height apart).
        if (hasCancelBtn && hasDestructiveBtn && cancelRect != null && destructiveRect != null) {
            val verticalGap = abs(cancelRect.centerY() - destructiveRect.centerY())
            val horizontalSpan = max(cancelRect.right, destructiveRect.right) -
                min(cancelRect.left, destructiveRect.left)
            if (verticalGap <= screenHeight * 0.35f && horizontalSpan <= screenWidth * 0.96f) {
                return "Paused: confirmation popup detected"
            }
        }

        return null
    }

    private fun collectNodeEntries(
        node: AccessibilityNodeInfo,
        parent: NodeEntry?,
        depth: Int,
        out: MutableList<NodeEntry>,
        maxNodes: Int,
        maxDepth: Int,
        ownPackageName: String?
    ) {
        if (out.size >= maxNodes || depth > maxDepth) return

        if (ownPackageName != null) {
            val nodePkg = runCatching { node.packageName?.toString() }.getOrNull()
            if (nodePkg == ownPackageName) return
        }

        val visible = runCatching { node.isVisibleToUser }.getOrDefault(false)
        val rect = Rect()
        runCatching { node.getBoundsInScreen(rect) }
        val count = runCatching { node.childCount }.getOrDefault(0)

        // Some Android/OEM frameworks (MIUI, Samsung, Compose) mark intermediate wrappers
        // isVisibleToUser = false while their children are actually visible on screen.
        if (!visible && (rect.isEmpty || count == 0)) return

        val entry = NodeEntry(node = node, rect = rect, parent = parent, depth = depth, visible = visible)
        out.add(entry)

        for (i in 0 until count) {
            if (out.size >= maxNodes) break
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            collectNodeEntries(child, entry, depth + 1, out, maxNodes, maxDepth, ownPackageName)
        }
    }

    private fun buildChildrenMap(entries: List<NodeEntry>): IdentityHashMap<NodeEntry, MutableList<NodeEntry>> {
        val map = IdentityHashMap<NodeEntry, MutableList<NodeEntry>>()
        for (entry in entries) {
            val parent = entry.parent ?: continue
            var list = map[parent]
            if (list == null) {
                list = mutableListOf()
                map[parent] = list
            }
            list.add(entry)
        }
        return map
    }

    private fun findPrimaryScrollableContainer(
        entries: List<NodeEntry>,
        screenWidth: Int,
        screenHeight: Int,
        density: Float
    ): NodeEntry? {
        val horizontalChipMaxH = (140f * density).roundToInt()
        return entries.filter { entry ->
            val cls = entry.node.className?.toString()?.lowercase().orEmpty()
            if (!entry.node.isScrollable) return@filter false
            // Never mistake a horizontal filter chip bar or carousel for the main vertical feed
            if (cls.contains("horizontalscrollview")) return@filter false
            val r = entry.rect
            if (r.width() < screenWidth * 0.50f || r.height() < screenHeight * 0.25f) return@filter false
            if (r.height() < horizontalChipMaxH && r.width() > r.height() * 2.5f) return@filter false
            true
        }.maxByOrNull { entry ->
            val r = entry.rect
            val area = r.width().toLong() * r.height().toLong()
            val cls = entry.node.className?.toString()?.lowercase().orEmpty()
            val listBonus = when {
                cls.contains("recyclerview") || cls.contains("listview") || cls.contains("gridview") -> 1.25
                cls.contains("scrollview") -> 1.1
                else -> 1.0
            }
            (area * listBonus).toLong()
        }
    }

    private fun findTopBarBottom(
        entries: List<NodeEntry>,
        screenWidth: Int,
        screenHeight: Int,
        density: Float
    ): Int? {
        val maxTopBarBottom = (screenHeight * 0.14f).roundToInt()
        var bestBottom: Int? = null
        for (entry in entries) {
            if (!entry.visible) continue
            val r = entry.rect
            if (r.top > (screenHeight * 0.08f) || r.bottom > maxTopBarBottom || r.height() < (32f * density)) continue
            if (r.width() < screenWidth * 0.7f) continue
            val cls = entry.node.className?.toString()?.lowercase().orEmpty()
            val viewId = extractViewIdEntryName(entry.node.viewIdResourceName)
            if (cls.endsWith("toolbar") ||
                cls.contains("actionbar") ||
                viewId.contains("toolbar") ||
                viewId.contains("action_bar") ||
                viewId.contains("app_bar")
            ) {
                bestBottom = if (bestBottom == null) r.bottom else max(bestBottom, r.bottom)
            }
        }
        return bestBottom
    }

    private fun findBottomActionBarTop(
        entries: List<NodeEntry>,
        screenWidth: Int,
        screenHeight: Int,
        density: Float
    ): Int? {
        val bottomThreshold = (screenHeight * 0.80f).roundToInt()
        var minTop: Int? = null
        for (entry in entries) {
            if (!entry.visible) continue
            val r = entry.rect
            if (r.top < bottomThreshold || r.height() <= 0 || r.height() > (120f * density)) continue
            val cls = entry.node.className?.toString()?.lowercase().orEmpty()
            val viewId = extractViewIdEntryName(entry.node.viewIdResourceName)
            if (r.width() >= screenWidth * 0.65f &&
                (cls.contains("bottomnavigation") ||
                    cls.contains("navigationbar") ||
                    viewId.contains("bottom_nav") ||
                    viewId.contains("bottom_bar") ||
                    viewId.contains("action_bar_bottom"))
            ) {
                minTop = if (minTop == null) r.top else min(minTop, r.top)
                continue
            }

            if (!entry.node.isClickable && !entry.node.isEnabled) continue
            if (r.width() < (64f * density)) continue
            val txt = buildNodeText(entry.node)
            if (txt.startsWith("remove") ||
                txt.startsWith("delete") ||
                txt.startsWith("archive") ||
                txt.startsWith("move to") ||
                txt.startsWith("share (") ||
                txt == "cancel" ||
                txt == "done"
            ) {
                minTop = if (minTop == null) r.top else min(minTop, r.top)
            }
        }
        return minTop
    }

    private fun findNativeCheckableCandidates(
        entries: List<NodeEntry>,
        workBounds: Rect,
        overlayRect: Rect?,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        selectionMode: SelectionMode,
        skipAlreadyInTarget: Boolean,
        onExcluded: () -> Unit,
        onSkippedState: () -> Unit,
        onAnchorEntry: (NodeEntry) -> Unit = {}
    ): List<SelectionCandidate> {
        val minBoxPx = (12f * density).roundToInt().coerceAtLeast(16)
        val maxBoxPx = (78f * density).roundToInt()
        val maxRowH = (180f * density).roundToInt()

        val result = mutableListOf<SelectionCandidate>()
        for (entry in entries) {
            if (!entry.visible) continue
            val node = entry.node
            if (!isNativeCheckableNode(node)) continue

            val rect = entry.rect
            val isCheckedTextRow = node.className?.toString()?.endsWith("CheckedTextView") == true
            val validSize = if (isCheckedTextRow) {
                rect.width() >= minBoxPx * 2 && rect.height() in (30f * density).roundToInt()..maxRowH
            } else {
                rect.width() in minBoxPx..maxBoxPx && rect.height() in minBoxPx..maxBoxPx
            }
            if (!validSize) continue
            if (!isRectCenterInsideWorkArea(rect, workBounds)) continue
            if (isEntryInExcludedChrome(entry, screenWidth, screenHeight, density)) {
                onExcluded()
                continue
            }

            onAnchorEntry(entry)

            val selected = isNodeOrDescendantSelected(node, depth = 1)
            if (skipAlreadyInTarget && !matchesSelectionMode(selected, selectionMode)) {
                onSkippedState()
                continue
            }

            val (tapX, tapY, visualBox) = if (isCheckedTextRow) {
                val boxSize = min((28f * density).roundToInt(), (rect.height() * 0.65f).roundToInt())
                val tx = (rect.right - (22f * density)).coerceIn(rect.left + boxSize / 2f, rect.right - boxSize / 2f)
                val ty = rect.exactCenterY()
                Triple(tx, ty, Rect((tx - boxSize / 2).roundToInt(), (ty - boxSize / 2).roundToInt(), (tx + boxSize / 2).roundToInt(), (ty + boxSize / 2).roundToInt()))
            } else {
                Triple(rect.exactCenterX(), rect.exactCenterY(), Rect(rect))
            }

            if (isInsideOverlay(tapX, tapY, overlayRect)) continue

            val clickTarget = if (node.isClickable || hasActionClickOrLongClick(node)) {
                node
            } else {
                findClickableAncestor(entry, maxLevels = 2, maxAreaRatio = 12f) ?: node
            }
            result.add(
                SelectionCandidate(
                    x = tapX,
                    y = tapY,
                    bounds = Rect(rect),
                    boxBounds = visualBox,
                    signature = buildNodeSignature(node, rect),
                    node = clickTarget,
                    stateNode = node,
                    isCheckableNode = true,
                    confidence = 1.0f,
                    sourceLabel = if (node.className?.toString()?.endsWith("RadioButton") == true) "Radio" else "Checkbox",
                    alreadySelected = selected
                )
            )
        }
        return result
    }

    private fun findCustomBoxCandidates(
        entries: List<NodeEntry>,
        workBounds: Rect,
        overlayRect: Rect?,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        selectionMode: SelectionMode,
        skipAlreadyInTarget: Boolean,
        existingBoxes: List<SelectionCandidate>,
        onExcluded: () -> Unit,
        onSkippedState: () -> Unit,
        onAnchorEntry: (NodeEntry) -> Unit = {}
    ): List<SelectionCandidate> {
        val minBoxPx = (14f * density).roundToInt().coerceAtLeast(18)
        val maxBoxPx = (68f * density).roundToInt()

        val result = mutableListOf<SelectionCandidate>()
        for (entry in entries) {
            if (!entry.visible) continue
            val node = entry.node
            val rect = entry.rect
            if (rect.width() !in minBoxPx..maxBoxPx || rect.height() !in minBoxPx..maxBoxPx) continue
            val aspect = rect.width().toFloat() / rect.height().coerceAtLeast(1).toFloat()
            if (aspect !in 0.58f..1.72f) continue
            if (!isRectCenterInsideWorkArea(rect, workBounds)) continue
            if (isEntryInExcludedChrome(entry, screenWidth, screenHeight, density)) {
                onExcluded()
                continue
            }

            val score = scoreCustomSelectionBox(node)
            if (score < 0.70f) continue

            val tx = rect.exactCenterX()
            val ty = rect.exactCenterY()
            if (isInsideOverlay(tx, ty, overlayRect)) continue

            // Avoid duplicating an already-found native checkbox at the same spot
            val overlapsNative = existingBoxes.any {
                abs(it.x - tx) < 18f * density && abs(it.y - ty) < 18f * density
            }
            if (overlapsNative) continue

            onAnchorEntry(entry)

            val selected = isNodeOrDescendantSelected(node, depth = 1)
            if (skipAlreadyInTarget && !matchesSelectionMode(selected, selectionMode)) {
                onSkippedState()
                continue
            }

            val clickTarget = if (node.isClickable || hasActionClickOrLongClick(node)) {
                node
            } else {
                findClickableAncestor(entry, maxLevels = 2, maxAreaRatio = 10f) ?: node
            }
            result.add(
                SelectionCandidate(
                    x = tx,
                    y = ty,
                    bounds = Rect(rect),
                    boxBounds = Rect(rect),
                    signature = buildNodeSignature(node, rect),
                    node = clickTarget,
                    stateNode = node,
                    isCheckableNode = false,
                    confidence = score,
                    sourceLabel = "Custom Box",
                    alreadySelected = selected
                )
            )
        }
        return result
    }

    private fun scoreCustomSelectionBox(node: AccessibilityNodeInfo): Float {
        if (isExcludedWidgetClass(node)) return 0f

        val viewIdEntry = extractViewIdEntryName(node.viewIdResourceName)
        val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
        val stateDesc = node.stateDescription?.toString()?.trim()?.lowercase().orEmpty()
        val combinedDesc = "$desc $stateDesc".trim()

        if (EXCLUDED_ICON_DESC_TOKENS.any { desc == it || desc.startsWith("$it ") }) {
            return 0f
        }

        var score = 0f
        if (viewIdEntry.isNotEmpty() && CUSTOM_BOX_ID_TOKENS.any { viewIdEntry.contains(it) }) {
            score += 0.85f
        }
        if (combinedDesc.isNotEmpty() && CUSTOM_BOX_TEXT_TOKENS.any { combinedDesc.contains(it) }) {
            score += 0.85f
        }
        if (node.isSelected || node.isChecked) {
            score += 0.72f
        }
        if (desc == "select" && (node.isClickable || hasActionClickOrLongClick(node))) {
            score += 0.55f
        }
        return score.coerceAtMost(1f)
    }

    private fun findGridCandidates(
        entries: List<NodeEntry>,
        childrenByParent: IdentityHashMap<NodeEntry, MutableList<NodeEntry>>,
        primaryScroller: NodeEntry?,
        workBounds: Rect,
        requestedColumns: Int,
        anchor: TapAnchor,
        overlayRect: Rect?,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        selectionMode: SelectionMode,
        skipAlreadyInTarget: Boolean,
        strictBoxOnly: Boolean,
        onExcluded: () -> Unit,
        onSkippedState: () -> Unit
    ): GridDiscoveryResult {
        val minTileW = max((56f * density).roundToInt(), (workBounds.width() * 0.16f).roundToInt())
        val maxTileW = (workBounds.width() * 0.55f).roundToInt()
        val minTileH = (56f * density).roundToInt()
        val maxTileH = (workBounds.height() * 0.72f).roundToInt()

        val prelim = mutableListOf<NodeEntry>()
        for (entry in entries) {
            if (!entry.visible) continue
            val node = entry.node
            if (!isInteractableNode(node)) continue
            if (isExcludedWidgetClass(node)) continue
            val r = entry.rect
            if (!isRectCenterInsideWorkArea(r, workBounds)) continue
            if (r.width() !in minTileW..maxTileW) continue
            if (r.height() !in minTileH..maxTileH) continue

            // Filter out wide flat buttons/chips that accidentally have grid width
            val aspect = r.width().toFloat() / r.height().coerceAtLeast(1).toFloat()
            if (aspect > 1.85f || aspect < 0.35f) continue

            if (isEntryInExcludedChrome(entry, screenWidth, screenHeight, density)) {
                onExcluded()
                continue
            }
            prelim.add(entry)
        }

        // Remove ancestor/descendant duplicates by preferring the tighter tile container
        val leafPrelim = filterToMostSpecificTiles(prelim)

        val interactableCluster = if (requestedColumns in 2..5) {
            val expectedW = workBounds.width().toFloat() / requestedColumns.toFloat()
            val constrained = leafPrelim.filter {
                it.rect.width() in (expectedW * 0.58f).roundToInt()..(expectedW * 1.32f).roundToInt()
            }
            pickDominantUniformCluster(constrained.ifEmpty { leafPrelim })
        } else {
            pickDominantUniformCluster(leafPrelim)
        }

        val interactableCols = if (interactableCluster.size >= 2) {
            estimateColumnCount(interactableCluster, workBounds, density)
        } else {
            0
        }
        val interactableValid = interactableCluster.size >= 2 &&
            (interactableCols >= 2 || requestedColumns in 2..5)

        // Structural uniform container fallback: handles Gallery RecyclerViews/GridViews/Compose grids
        // whose photo tiles expose isClickable = false (e.g., OnItemTouchListener).
        var cluster = if (interactableValid) interactableCluster else emptyList()
        var detectedCols = if (interactableValid) interactableCols else 0
        var usedStructuralFallback = false

        if (!interactableValid || interactableCluster.size < 4) {
            val structural = findStructuralGridCluster(
                entries = entries,
                childrenByParent = childrenByParent,
                primaryScroller = primaryScroller,
                workBounds = workBounds,
                requestedColumns = requestedColumns,
                minTileW = minTileW,
                maxTileW = maxTileW,
                minTileH = minTileH,
                maxTileH = maxTileH,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                density = density
            )
            if (structural != null && (!interactableValid || structural.first.size > interactableCluster.size)) {
                cluster = structural.first
                detectedCols = structural.second
                usedStructuralFallback = true
            }
        }

        if (cluster.size < 2) {
            return GridDiscoveryResult(emptyList(), 0, emptyList(), emptyList())
        }

        val finalCols = if (detectedCols >= 2) detectedCols else requestedColumns.coerceIn(2, 5)
        // Expose ALL detected uniform tile rects (including already checked ones) for VisualBoxDetector
        val allTileHints = cluster.map { Rect(it.rect) }
        val result = mutableListOf<SelectionCandidate>()

        for (entry in cluster) {
            val node = entry.node
            val nestedBox = findNestedSelectionBox(node, maxDepth = 6, density = density)
            val hasSelectionSignal = nestedBox != null || hasSelectionStateMetadata(node)

            if (strictBoxOnly && !hasSelectionSignal) {
                continue
            }

            val stateNode = nestedBox?.first ?: node
            val selected = isNodeOrDescendantSelected(stateNode, depth = if (nestedBox != null) 1 else 4)
            if (skipAlreadyInTarget && !matchesSelectionMode(selected, selectionMode)) {
                onSkippedState()
                continue
            }

            val boxSize = (24f * density).roundToInt()
            val (tx, ty, visualBox) = if (nestedBox != null) {
                val br = nestedBox.second
                Triple(br.exactCenterX(), br.exactCenterY(), br)
            } else {
                val effectiveAnchor = if (anchor == TapAnchor.AUTO) TapAnchor.TOP_RIGHT else anchor
                val (cx, cy) = computeDpScaledTapPoint(entry.rect, effectiveAnchor, density)
                Triple(
                    cx,
                    cy,
                    Rect(
                        (cx - boxSize / 2).roundToInt(),
                        (cy - boxSize / 2).roundToInt(),
                        (cx + boxSize / 2).roundToInt(),
                        (cy + boxSize / 2).roundToInt()
                    )
                )
            }

            if (isInsideOverlay(tx, ty, overlayRect)) continue

            result.add(
                SelectionCandidate(
                    x = tx,
                    y = ty,
                    bounds = Rect(entry.rect),
                    boxBounds = visualBox,
                    signature = buildNodeSignature(node, entry.rect),
                    node = nestedBox?.first?.takeIf { it.isClickable || hasActionClickOrLongClick(it) } ?: node,
                    stateNode = stateNode,
                    isCheckableNode = nestedBox?.first?.let { isNativeCheckableNode(it) } ?: isNativeCheckableNode(node),
                    confidence = when {
                        nestedBox != null -> 0.96f
                        usedStructuralFallback -> 0.70f
                        else -> 0.78f
                    },
                    sourceLabel = if (nestedBox != null) "Grid Box" else "Grid (${finalCols}-col)",
                    alreadySelected = selected
                )
            )
        }
        return GridDiscoveryResult(result, finalCols, allTileHints, cluster)
    }

    private fun findStructuralGridCluster(
        entries: List<NodeEntry>,
        childrenByParent: IdentityHashMap<NodeEntry, MutableList<NodeEntry>>,
        primaryScroller: NodeEntry?,
        workBounds: Rect,
        requestedColumns: Int,
        minTileW: Int,
        maxTileW: Int,
        minTileH: Int,
        maxTileH: Int,
        screenWidth: Int,
        screenHeight: Int,
        density: Float
    ): Pair<List<NodeEntry>, Int>? {
        var bestCluster: List<NodeEntry> = emptyList()
        var bestCols = 0

        for (container in entries) {
            if (!isListOrGridContainer(container, primaryScroller)) continue
            val directChildren = childrenByParent[container] ?: continue
            if (directChildren.size < 4) continue

            val eligible = directChildren.filter { child ->
                if (!child.visible) return@filter false
                if (isExcludedWidgetClass(child.node)) return@filter false
                val r = child.rect
                if (r.isEmpty || !isRectCenterInsideWorkArea(r, workBounds)) return@filter false
                if (r.width() !in minTileW..maxTileW || r.height() !in minTileH..maxTileH) return@filter false
                val aspect = r.width().toFloat() / r.height().coerceAtLeast(1).toFloat()
                if (aspect > 1.85f || aspect < 0.35f) return@filter false
                !isEntryInExcludedChrome(child, screenWidth, screenHeight, density)
            }
            if (eligible.size < 4) continue

            val filtered = if (requestedColumns in 2..5) {
                val expectedW = workBounds.width().toFloat() / requestedColumns.toFloat()
                eligible.filter {
                    it.rect.width() in (expectedW * 0.58f).roundToInt()..(expectedW * 1.32f).roundToInt()
                }.ifEmpty { eligible }
            } else {
                eligible
            }

            val cluster = pickDominantUniformCluster(filtered, tolerance = 0.22f)
            if (cluster.size < 4) continue

            val cols = estimateColumnCount(cluster, workBounds, density)
            if (cols !in 2..5) continue

            if (cluster.size > bestCluster.size) {
                bestCluster = cluster
                bestCols = cols
            }
        }

        return if (bestCluster.size >= 4) bestCluster to bestCols else null
    }

    private fun findListRowCandidates(
        entries: List<NodeEntry>,
        childrenByParent: IdentityHashMap<NodeEntry, MutableList<NodeEntry>>,
        primaryScroller: NodeEntry?,
        workBounds: Rect,
        anchor: TapAnchor,
        overlayRect: Rect?,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        selectionMode: SelectionMode,
        skipAlreadyInTarget: Boolean,
        strictBoxOnly: Boolean,
        onExcluded: () -> Unit,
        onSkippedState: () -> Unit
    ): ListDiscoveryResult {
        val minW = (workBounds.width() * 0.58f).roundToInt()
        val minRowH = (40f * density).roundToInt()
        val maxRowH = (220f * density).roundToInt()

        val prelim = mutableListOf<NodeEntry>()
        for (entry in entries) {
            if (!entry.visible) continue
            val node = entry.node
            if (!isInteractableNode(node)) continue
            if (isExcludedWidgetClass(node)) continue
            val r = entry.rect
            if (!isRectCenterInsideWorkArea(r, workBounds)) continue
            if (r.width() < minW) continue
            if (r.height() !in minRowH..maxRowH) continue
            if (isEntryInExcludedChrome(entry, screenWidth, screenHeight, density)) {
                onExcluded()
                continue
            }
            prelim.add(entry)
        }

        val specific = filterToMostSpecificTiles(prelim)
        var cluster = pickDominantUniformCluster(specific)
        var usedStructuralFallback = false

        if (cluster.size < 4) {
            val structural = findStructuralListCluster(
                entries = entries,
                childrenByParent = childrenByParent,
                primaryScroller = primaryScroller,
                workBounds = workBounds,
                minW = minW,
                minRowH = minRowH,
                maxRowH = maxRowH,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                density = density
            )
            if (structural != null && structural.size > cluster.size) {
                cluster = structural
                usedStructuralFallback = true
            }
        }

        if (cluster.isEmpty()) {
            return ListDiscoveryResult(emptyList(), emptyList(), emptyList())
        }

        // Expose ALL detected uniform row rects (including already checked ones) for VisualBoxDetector
        val allRowHints = cluster.map { Rect(it.rect) }
        val result = mutableListOf<SelectionCandidate>()

        for (entry in cluster) {
            val node = entry.node
            val nestedBox = findNestedSelectionBox(node, maxDepth = 6, density = density)
            val hasSelectionSignal = nestedBox != null || hasSelectionStateMetadata(node)

            if (strictBoxOnly && !hasSelectionSignal) {
                continue
            }

            val stateNode = nestedBox?.first ?: node
            val selected = isNodeOrDescendantSelected(stateNode, depth = if (nestedBox != null) 1 else 4)
            if (skipAlreadyInTarget && !matchesSelectionMode(selected, selectionMode)) {
                onSkippedState()
                continue
            }

            val boxSize = (26f * density).roundToInt()
            val (tx, ty, visualBox) = if (nestedBox != null) {
                val br = nestedBox.second
                Triple(br.exactCenterX(), br.exactCenterY(), br)
            } else {
                val effectiveAnchor = if (anchor == TapAnchor.AUTO) TapAnchor.RIGHT_EDGE else anchor
                val (cx, cy) = computeDpScaledTapPoint(entry.rect, effectiveAnchor, density)
                Triple(
                    cx,
                    cy,
                    Rect(
                        (cx - boxSize / 2).roundToInt(),
                        (cy - boxSize / 2).roundToInt(),
                        (cx + boxSize / 2).roundToInt(),
                        (cy + boxSize / 2).roundToInt()
                    )
                )
            }

            if (isInsideOverlay(tx, ty, overlayRect)) continue

            result.add(
                SelectionCandidate(
                    x = tx,
                    y = ty,
                    bounds = Rect(entry.rect),
                    boxBounds = visualBox,
                    signature = buildNodeSignature(node, entry.rect),
                    node = nestedBox?.first?.takeIf { it.isClickable || hasActionClickOrLongClick(it) } ?: node,
                    stateNode = stateNode,
                    isCheckableNode = nestedBox?.first?.let { isNativeCheckableNode(it) } ?: isNativeCheckableNode(node),
                    confidence = when {
                        nestedBox != null -> 0.95f
                        usedStructuralFallback -> 0.65f
                        else -> 0.72f
                    },
                    sourceLabel = if (nestedBox != null) "List Box" else "List Row",
                    alreadySelected = selected
                )
            )
        }
        return ListDiscoveryResult(result, allRowHints, cluster)
    }

    private fun findStructuralListCluster(
        entries: List<NodeEntry>,
        childrenByParent: IdentityHashMap<NodeEntry, MutableList<NodeEntry>>,
        primaryScroller: NodeEntry?,
        workBounds: Rect,
        minW: Int,
        minRowH: Int,
        maxRowH: Int,
        screenWidth: Int,
        screenHeight: Int,
        density: Float
    ): List<NodeEntry>? {
        var bestCluster: List<NodeEntry> = emptyList()

        for (container in entries) {
            if (!isListOrGridContainer(container, primaryScroller)) continue
            val directChildren = childrenByParent[container] ?: continue
            if (directChildren.size < 4) continue

            val eligible = directChildren.filter { child ->
                if (!child.visible) return@filter false
                if (isExcludedWidgetClass(child.node)) return@filter false
                val r = child.rect
                if (r.isEmpty || !isRectCenterInsideWorkArea(r, workBounds)) return@filter false
                if (r.width() < minW || r.height() !in minRowH..maxRowH) return@filter false
                !isEntryInExcludedChrome(child, screenWidth, screenHeight, density)
            }
            if (eligible.size < 4) continue

            val cluster = pickDominantUniformCluster(eligible, tolerance = 0.22f)
            if (cluster.size >= 4 && cluster.size > bestCluster.size) {
                bestCluster = cluster
            }
        }

        return bestCluster.takeIf { it.size >= 4 }
    }

    private fun isListOrGridContainer(entry: NodeEntry, primaryScroller: NodeEntry?): Boolean {
        if (primaryScroller != null && entry === primaryScroller) return true
        val cls = entry.node.className?.toString()?.lowercase().orEmpty()
        if (cls.contains("horizontalscrollview")) return false
        return cls.contains("recyclerview") ||
            cls.contains("gridview") ||
            cls.contains("abslistview") ||
            cls.contains("listview")
    }

    private fun extractScrollAnchors(
        itemEntries: List<NodeEntry>,
        extraEntries: List<NodeEntry>,
        workBounds: Rect
    ): List<ScrollAnchor> {
        val raw = mutableListOf<Pair<NodeEntry, String>>()
        val seenRects = HashSet<String>()

        fun addCandidate(entry: NodeEntry) {
            if (!entry.visible) return
            val r = entry.rect
            if (!isRectCenterInsideWorkArea(r, workBounds)) return
            val rectKey = "${r.left},${r.top},${r.right},${r.bottom}"
            if (!seenRects.add(rectKey)) return
            val key = buildScrollAnchorKey(entry.node, r)
            if (key.isNotEmpty()) {
                raw.add(entry to key)
            }
        }

        for (entry in itemEntries) addCandidate(entry)
        for (entry in extraEntries) addCandidate(entry)

        if (raw.isEmpty()) return emptyList()

        val keyCounts = raw.groupingBy { it.second }.eachCount()
        return raw.mapNotNull { (entry, key) ->
            if (keyCounts[key] != 1) return@mapNotNull null
            val r = entry.rect
            ScrollAnchor(
                key = key,
                centerY = r.centerY(),
                centerX = r.centerX(),
                width = r.width(),
                height = r.height()
            )
        }
            .sortedWith(compareBy<ScrollAnchor> { it.centerY }.thenBy { it.centerX })
            .take(60)
    }

    private fun buildScrollAnchorKey(node: AccessibilityNodeInfo, rect: Rect): String {
        val desc = node.contentDescription?.toString()?.trim()?.lowercase()?.take(96).orEmpty()
        if (desc.isNotEmpty()) return "d:$desc"
        val text = node.text?.toString()?.trim()?.lowercase()?.take(96).orEmpty()
        if (text.isNotEmpty()) return "t:$text"
        val childText = collectShortText(node, maxDepth = 2).take(96)
        if (childText.isNotEmpty()) return "c:$childText"
        val viewId = node.viewIdResourceName?.trim()?.lowercase().orEmpty()
        if (viewId.isNotEmpty()) return "id:$viewId|${rect.width()}x${rect.height()}"
        return ""
    }

    private fun findNestedSelectionBox(
        root: AccessibilityNodeInfo,
        maxDepth: Int,
        density: Float
    ): Pair<AccessibilityNodeInfo, Rect>? {
        val minBoxPx = (12f * density).roundToInt().coerceAtLeast(14)
        val maxBoxPx = (68f * density).roundToInt()

        var bestCustom: Pair<AccessibilityNodeInfo, Rect>? = null
        var bestScore = 0f

        fun walk(node: AccessibilityNodeInfo, depth: Int): Pair<AccessibilityNodeInfo, Rect>? {
            if (depth > maxDepth) return null
            val visible = runCatching { node.isVisibleToUser }.getOrDefault(false)
            val rect = Rect()
            runCatching { node.getBoundsInScreen(rect) }
            val count = runCatching { node.childCount }.getOrDefault(0)
            if (!visible && (rect.isEmpty || count == 0)) return null

            val fitsBox = rect.width() in minBoxPx..maxBoxPx && rect.height() in minBoxPx..maxBoxPx

            if (visible && depth > 0 && fitsBox) {
                if (isNativeCheckableNode(node)) {
                    return node to Rect(rect)
                }
                val customScore = scoreCustomSelectionBox(node)
                if (customScore >= 0.70f && customScore > bestScore) {
                    bestScore = customScore
                    bestCustom = node to Rect(rect)
                }
            }

            for (i in 0 until min(count, 16)) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                val hit = walk(child, depth + 1)
                if (hit != null) return hit
            }
            return null
        }

        return walk(root, 0) ?: bestCustom
    }

    private fun findClickableAncestor(
        entry: NodeEntry,
        maxLevels: Int,
        maxAreaRatio: Float
    ): AccessibilityNodeInfo? {
        val selfArea = max(1L, entry.rect.width().toLong() * entry.rect.height().toLong())
        var cur = entry.parent
        var level = 0
        while (cur != null && level < maxLevels) {
            val area = max(1L, cur.rect.width().toLong() * cur.rect.height().toLong())
            if ((cur.node.isClickable || hasActionClickOrLongClick(cur.node)) && area <= selfArea * maxAreaRatio) {
                return cur.node
            }
            cur = cur.parent
            level++
        }
        return null
    }

    private fun filterToMostSpecificTiles(entries: List<NodeEntry>): List<NodeEntry> {
        if (entries.size <= 1) return entries
        return entries.filter { candidate ->
            val hasIdenticalNestedChild = entries.any { other ->
                other !== candidate &&
                    other.depth > candidate.depth &&
                    overlapRatio(candidate.rect, other.rect) > 0.75f
            }
            !hasIdenticalNestedChild
        }
    }

    private fun pickDominantUniformCluster(
        items: List<NodeEntry>,
        tolerance: Float = 0.24f
    ): List<NodeEntry> {
        if (items.size <= 1) return items
        var bestCluster = emptyList<NodeEntry>()
        for (ref in items) {
            val w = ref.rect.width().toFloat()
            val h = ref.rect.height().toFloat()
            val cluster = items.filter { other ->
                abs(other.rect.width() - w) <= w * tolerance &&
                    abs(other.rect.height() - h) <= h * tolerance
            }
            if (cluster.size > bestCluster.size) {
                bestCluster = cluster
            }
        }
        return bestCluster
    }

    private fun estimateColumnCount(
        cluster: List<NodeEntry>,
        workBounds: Rect,
        density: Float
    ): Int {
        if (cluster.size < 2) return 1
        val avgW = cluster.map { it.rect.width() }.average().toFloat().coerceAtLeast(1f)
        val estimatedByWidth = (workBounds.width().toFloat() / avgW).roundToInt().coerceIn(1, 5)

        val rowBand = max(24f * density, 1f)
        val rowGroups = cluster.groupBy { (it.rect.centerY() / rowBand).roundToInt() }
        val maxInRow = rowGroups.values.maxOfOrNull { it.size } ?: 1
        return if (maxInRow >= 2) maxInRow.coerceIn(2, 5) else estimatedByWidth
    }

    private fun isInteractableNode(node: AccessibilityNodeInfo): Boolean {
        return node.isClickable ||
            node.isCheckable ||
            node.isLongClickable ||
            hasActionClickOrLongClick(node)
    }

    private fun hasActionClickOrLongClick(node: AccessibilityNodeInfo): Boolean {
        val actions = runCatching { node.actionList }.getOrNull() ?: return false
        return runCatching {
            actions.any { action ->
                val id = action.id
                id == AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK.id ||
                    id == AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK.id ||
                    id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SELECT.id
            }
        }.getOrDefault(false)
    }

    private fun extractViewIdEntryName(viewIdResourceName: String?): String {
        if (viewIdResourceName.isNullOrEmpty()) return ""
        val lower = viewIdResourceName.lowercase()
        val slashIdx = lower.lastIndexOf('/')
        return if (slashIdx >= 0 && slashIdx + 1 < lower.length) {
            lower.substring(slashIdx + 1)
        } else {
            lower
        }
    }

    private fun isExcludedViewId(viewIdEntry: String): Boolean {
        if (viewIdEntry.isEmpty()) return false
        if (EXCLUDED_EXACT_VIEW_IDS.contains(viewIdEntry)) return true
        return EXCLUDED_VIEW_ID_TOKENS.any { viewIdEntry.contains(it) }
    }

    private fun isNativeCheckableNode(node: AccessibilityNodeInfo): Boolean {
        val cls = node.className?.toString().orEmpty()
        // Never treat Settings Switches or ToggleButtons as multi-select checkboxes
        if (cls.endsWith("Switch") ||
            cls.endsWith("SwitchCompat") ||
            cls.endsWith("MaterialSwitch") ||
            cls.endsWith("ToggleButton")
        ) {
            return false
        }
        return node.isCheckable ||
            cls.endsWith("CheckBox") ||
            cls.endsWith("AppCompatCheckBox") ||
            cls.endsWith("MaterialCheckBox") ||
            cls.endsWith("CheckedTextView") ||
            cls.endsWith("RadioButton") ||
            cls.endsWith("AppCompatRadioButton") ||
            cls.endsWith("MaterialRadioButton") ||
            cls.endsWith("CompoundButton")
    }

    private fun isExcludedWidgetClass(node: AccessibilityNodeInfo): Boolean {
        val cls = node.className?.toString().orEmpty()
        return node.isEditable ||
            cls.endsWith("EditText") ||
            cls.endsWith("AutoCompleteTextView") ||
            cls.endsWith("SeekBar") ||
            cls.endsWith("Switch") ||
            cls.endsWith("SwitchCompat") ||
            cls.endsWith("MaterialSwitch") ||
            cls.endsWith("ToggleButton") ||
            cls.endsWith("Spinner") ||
            cls.endsWith("FloatingActionButton")
    }

    private fun isEntryInExcludedChrome(
        entry: NodeEntry,
        screenWidth: Int,
        screenHeight: Int,
        density: Float
    ): Boolean {
        val rect = entry.rect
        val node = entry.node
        if (isExcludedWidgetClass(node)) return true

        // Top system/app bar region
        if (rect.centerY() < (screenHeight * 0.085f)) return true

        val screenArea = max(1L, screenWidth.toLong() * screenHeight.toLong())

        // Walk ancestors to see if inside a Toolbar / BottomNav / TabLayout / Horizontal filter bar
        var cur: NodeEntry? = entry
        var levels = 0
        while (cur != null && levels < 5) {
            val curArea = max(0L, cur.rect.width().toLong() * cur.rect.height().toLong())
            // Never exclude a container spanning > 38% of the screen (many apps wrap the whole
            // selectable list/grid inside action_mode_container or toolbar_host).
            if (curArea <= screenArea * 0.38f) {
                val viewIdEntry = extractViewIdEntryName(cur.node.viewIdResourceName)
                val cls = cur.node.className?.toString()?.lowercase().orEmpty()
                if (isExcludedViewId(viewIdEntry)) return true
                if (cls.endsWith("toolbar") ||
                    cls.contains("bottomnavigation") ||
                    cls.contains("tablayout") ||
                    cls.contains("actionmenuview") ||
                    cls.contains("floatingactionbutton")
                ) {
                    return true
                }
                if (cls.contains("horizontalscrollview") && cur.rect.height() < (100f * density)) {
                    return true
                }
            }
            cur = cur.parent
            levels++
        }

        val txt = collectShortText(node, maxDepth = 2)
        if (txt.isNotEmpty()) {
            if (EXCLUDED_EXACT_TEXTS.contains(txt)) return true
            if (EXCLUDED_TEXT_PREFIXES.any { txt.startsWith(it) }) return true
            if (rect.height() < (56f * density) && (txt.contains("all dates") || txt.contains("all authors"))) {
                return true
            }
        }
        return false
    }

    private fun matchesSelectionMode(isCurrentlySelected: Boolean, mode: SelectionMode): Boolean {
        return when (mode) {
            SelectionMode.SELECT -> !isCurrentlySelected
            SelectionMode.DESELECT -> isCurrentlySelected
        }
    }

    private fun hasSelectionStateMetadata(node: AccessibilityNodeInfo): Boolean {
        if (node.isCheckable || node.isSelected || node.isChecked) return true
        val desc = "${node.stateDescription?.toString().orEmpty()} ${node.contentDescription?.toString().orEmpty()}".lowercase()
        return desc.contains("selected") ||
            desc.contains("checked") ||
            desc.contains("checkbox") ||
            desc.contains("deselect") ||
            desc.contains("uncheck")
    }

    private fun collectShortText(node: AccessibilityNodeInfo, maxDepth: Int): String {
        val own = buildNodeText(node)
        if (own.isNotEmpty()) return own
        if (maxDepth <= 0) return ""
        val count = runCatching { node.childCount }.getOrDefault(0)
        for (i in 0 until min(count, 4)) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            val childText = collectShortText(child, maxDepth - 1)
            if (childText.isNotEmpty()) return childText
        }
        return ""
    }

    private fun buildNodeText(node: AccessibilityNodeInfo): String {
        val t = node.text?.toString()?.trim()?.lowercase().orEmpty()
        if (t.isNotEmpty()) return t
        return node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
    }

    fun isNodeOrDescendantSelected(node: AccessibilityNodeInfo, depth: Int = 3): Boolean {
        if (isNodeAlreadySelected(node)) return true
        if (depth <= 0) return false
        val count = runCatching { node.childCount }.getOrDefault(0)
        for (i in 0 until min(count, 8)) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            if (isNodeOrDescendantSelected(child, depth - 1)) return true
        }
        return false
    }

    fun isNodeAlreadySelected(node: AccessibilityNodeInfo): Boolean {
        if (node.isChecked || node.isSelected) return true
        val stateDesc = node.stateDescription?.toString()?.lowercase().orEmpty()
        if (stateDesc.isNotEmpty()) {
            val negSelected = stateDesc.contains("not selected") || stateDesc.contains("unselected")
            val negChecked = stateDesc.contains("not checked") || stateDesc.contains("unchecked")
            if (stateDesc.contains("selected") && !negSelected) return true
            if (stateDesc.contains("checked") && !negChecked) return true
        }
        val contentDesc = node.contentDescription?.toString()?.lowercase().orEmpty()
        if (contentDesc.isNotEmpty()) {
            val negSelected = contentDesc.contains("not selected") || contentDesc.contains("unselected")
            val negChecked = contentDesc.contains("not checked") || contentDesc.contains("unchecked")
            if ((contentDesc.contains(", selected") ||
                    contentDesc.startsWith("selected ") ||
                    contentDesc.endsWith(" selected") ||
                    contentDesc == "selected") && !negSelected
            ) {
                return true
            }
            if (contentDesc.contains("checked") && !negChecked) return true
            if (contentDesc.contains("deselect") || contentDesc.contains("uncheck")) return true
        }
        return false
    }

    private fun computeDpScaledTapPoint(rect: Rect, anchor: TapAnchor, density: Float): Pair<Float, Float> {
        val w = rect.width().toFloat()
        val h = rect.height().toFloat()
        val cornerInsetX = min(w * 0.16f, 20f * density).coerceIn(10f * density, max(10f * density, w * 0.35f))
        val cornerInsetY = min(h * 0.16f, 20f * density).coerceIn(10f * density, max(10f * density, h * 0.35f))
        val edgeInset = (22f * density).coerceIn(12f * density, max(12f * density, w * 0.25f))

        return when (anchor) {
            TapAnchor.BOTTOM_RIGHT -> (rect.right - cornerInsetX) to (rect.bottom - cornerInsetY)
            TapAnchor.TOP_RIGHT, TapAnchor.AUTO -> (rect.right - cornerInsetX) to (rect.top + cornerInsetY)
            TapAnchor.RIGHT_EDGE -> (rect.right - edgeInset) to rect.exactCenterY()
            TapAnchor.LEFT_EDGE -> (rect.left + edgeInset) to rect.exactCenterY()
            TapAnchor.CENTER -> rect.exactCenterX() to rect.exactCenterY()
        }
    }

    private fun deduplicateCandidates(
        rawCandidates: List<SelectionCandidate>,
        density: Float
    ): List<SelectionCandidate> {
        val threshold = 18f * density
        val deduped = mutableListOf<SelectionCandidate>()
        for (c in rawCandidates.sortedByDescending { it.confidence }) {
            val duplicate = deduped.any { existing ->
                abs(existing.x - c.x) < threshold && abs(existing.y - c.y) < threshold
            }
            if (!duplicate) deduped.add(c)
        }
        return deduped
    }

    private fun sortReadingOrder(
        candidates: List<SelectionCandidate>,
        density: Float
    ): List<SelectionCandidate> {
        val rowBandPx = max(28f * density, 1f)
        return candidates.sortedWith(
            compareBy<SelectionCandidate> { (it.y / rowBandPx).roundToInt() }
                .thenBy { it.x }
        )
    }

    private fun isRectCenterInsideWorkArea(rect: Rect, workBounds: Rect): Boolean {
        if (rect.width() <= 0 || rect.height() <= 0) return false
        val cx = rect.centerX()
        val cy = rect.centerY()
        return cx in workBounds.left..workBounds.right && cy in workBounds.top..workBounds.bottom
    }

    private fun isInsideOverlay(x: Float, y: Float, overlayRect: Rect?): Boolean {
        if (overlayRect == null) return false
        val pad = 16
        return x >= (overlayRect.left - pad) && x <= (overlayRect.right + pad) &&
            y >= (overlayRect.top - pad) && y <= (overlayRect.bottom + pad)
    }

    private fun overlapRatio(a: Rect, b: Rect): Float {
        val left = max(a.left, b.left)
        val top = max(a.top, b.top)
        val right = min(a.right, b.right)
        val bottom = min(a.bottom, b.bottom)
        if (right <= left || bottom <= top) return 0f
        val intersection = (right - left).toLong() * (bottom - top).toLong()
        val minArea = min(
            a.width().toLong() * a.height().toLong(),
            b.width().toLong() * b.height().toLong()
        ).coerceAtLeast(1L)
        return intersection.toFloat() / minArea.toFloat()
    }

    fun buildNodeSignature(node: AccessibilityNodeInfo, rect: Rect): String {
        val viewId = node.viewIdResourceName.orEmpty()
        val desc = node.contentDescription?.toString()?.take(48).orEmpty()
        val text = node.text?.toString()?.take(32).orEmpty()
        return if (desc.isNotEmpty() || text.isNotEmpty()) {
            "$viewId|$desc|$text|${rect.width()}x${rect.height()}"
        } else {
            val qx = rect.centerX() / 24
            val qy = rect.centerY() / 24
            "$viewId|pos_${qx}_${qy}|${rect.width()}x${rect.height()}"
        }
    }
}
