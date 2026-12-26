package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.model.DetectionStrategy
import com.example.model.PlatformProfile
import com.example.model.TapAnchor
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class SelectionCandidate(
    val x: Float,
    val y: Float,
    val bounds: Rect,
    val signature: String,
    val node: AccessibilityNodeInfo?,
    val isCheckableNode: Boolean
)

data class DiscoveryResult(
    val candidates: List<SelectionCandidate>,
    val isBlockingDialog: Boolean = false,
    val scrollBounds: Rect? = null,
    val detectedCount: Int = candidates.size
)

object NodeSelectionEngine {

    private val EXCLUDED_TEXT_PREFIXES = listOf(
        "newest to oldest",
        "oldest to newest",
        "all dates",
        "all authors",
        "filter by",
        "sort by",
        "remove (",
        "delete (",
        "select all",
        "deselect all",
        "archive (",
        "share (",
        "navigate up"
    )

    private val EXCLUDED_EXACT_TEXTS = setOf(
        "remove",
        "delete",
        "cancel",
        "select",
        "done",
        "back",
        "ok",
        "confirm",
        "discard",
        "apply",
        "reset",
        "clear",
        "watch history",
        "filter"
    )

    private val DIALOG_PHRASES = listOf(
        "remove reels from",
        "delete selected",
        "are you sure",
        "filter by date",
        "filter by author",
        "sort by"
    )

    fun discover(
        root: AccessibilityNodeInfo?,
        profile: PlatformProfile,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        overlayRect: Rect?,
        skipAlreadySelected: Boolean = true
    ): DiscoveryResult {
        if (root == null || screenWidth <= 0 || screenHeight <= 0) {
            return DiscoveryResult(emptyList())
        }

        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, allNodes, maxNodes = 700)

        if (isBlockingDialogPresent(root, allNodes, screenWidth, screenHeight)) {
            return DiscoveryResult(
                candidates = emptyList(),
                isBlockingDialog = true,
                scrollBounds = null
            )
        }

        val scrollableContainer = findPrimaryScrollableContainer(allNodes, screenWidth, screenHeight)
        val rawScrollBounds = scrollableContainer?.let {
            Rect().apply { it.getBoundsInScreen(this) }
        }
        val workBounds = (rawScrollBounds?.let { Rect(it) }) ?: Rect(
            0,
            (screenHeight * 0.12f).roundToInt(),
            screenWidth,
            (screenHeight * 0.88f).roundToInt()
        )

        // Never tap bottom pinned action bars like "Remove (13)" or "Delete"
        val bottomBarTop = findBottomActionBarTop(allNodes, screenWidth, screenHeight, density)
        if (bottomBarTop != null) {
            workBounds.bottom = min(workBounds.bottom, bottomBarTop - (6f * density).roundToInt())
        }

        val minSizePx = (34f * density).roundToInt()
        val rawCandidates = when (profile.strategy) {
            DetectionStrategy.CHECKBOXES_ONLY -> {
                findCheckableCandidates(
                    nodes = allNodes,
                    workBounds = workBounds,
                    overlayRect = overlayRect,
                    minSizePx = minSizePx,
                    screenHeight = screenHeight,
                    density = density,
                    skipAlreadySelected = skipAlreadySelected
                )
            }
            DetectionStrategy.GRID_TILES -> {
                findGridCandidates(
                    allNodes = allNodes,
                    workBounds = workBounds,
                    columns = profile.columns.coerceIn(1, 5),
                    anchor = profile.tapAnchor,
                    overlayRect = overlayRect,
                    minSizePx = minSizePx,
                    screenHeight = screenHeight,
                    density = density,
                    skipAlreadySelected = skipAlreadySelected
                )
            }
            DetectionStrategy.LIST_ROWS -> {
                val rows = findListRowCandidates(
                    allNodes = allNodes,
                    workBounds = workBounds,
                    anchor = profile.tapAnchor,
                    overlayRect = overlayRect,
                    minSizePx = minSizePx,
                    screenHeight = screenHeight,
                    density = density,
                    skipAlreadySelected = skipAlreadySelected
                )
                rows.ifEmpty {
                    findCheckableCandidates(
                        nodes = allNodes,
                        workBounds = workBounds,
                        overlayRect = overlayRect,
                        minSizePx = minSizePx,
                        screenHeight = screenHeight,
                        density = density,
                        skipAlreadySelected = skipAlreadySelected
                    )
                }
            }
            DetectionStrategy.SMART_AUTO -> {
                val checkables = findCheckableCandidates(
                    nodes = allNodes,
                    workBounds = workBounds,
                    overlayRect = overlayRect,
                    minSizePx = minSizePx,
                    screenHeight = screenHeight,
                    density = density,
                    skipAlreadySelected = skipAlreadySelected
                )
                if (checkables.size >= 2) {
                    checkables
                } else {
                    val grid = findGridCandidates(
                        allNodes = allNodes,
                        workBounds = workBounds,
                        columns = profile.columns.coerceIn(2, 5),
                        anchor = profile.tapAnchor,
                        overlayRect = overlayRect,
                        minSizePx = minSizePx,
                        screenHeight = screenHeight,
                        density = density,
                        skipAlreadySelected = skipAlreadySelected
                    )
                    if (grid.size >= 2) {
                        grid
                    } else {
                        findListRowCandidates(
                            allNodes = allNodes,
                            workBounds = workBounds,
                            anchor = profile.tapAnchor,
                            overlayRect = overlayRect,
                            minSizePx = minSizePx,
                            screenHeight = screenHeight,
                            density = density,
                            skipAlreadySelected = skipAlreadySelected
                        )
                    }
                }
            }
        }

        // Deduplicate candidates whose tap points are practically identical (< 20dp apart)
        val deduped = mutableListOf<SelectionCandidate>()
        for (c in rawCandidates) {
            val duplicate = deduped.any { existing ->
                abs(existing.x - c.x) < 20f * density && abs(existing.y - c.y) < 20f * density
            }
            if (!duplicate) deduped.add(c)
        }

        val rowBandPx = max(28f * density, 1f)
        val sorted = deduped.sortedWith(
            compareBy<SelectionCandidate> { (it.y / rowBandPx).roundToInt() }
                .thenBy { it.x }
        )
        return DiscoveryResult(
            candidates = sorted,
            isBlockingDialog = false,
            scrollBounds = rawScrollBounds,
            detectedCount = sorted.size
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
        screenHeight: Int
    ): Rect? {
        if (root == null) return null
        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, allNodes, maxNodes = 400)
        val container = findPrimaryScrollableContainer(allNodes, screenWidth, screenHeight) ?: return null
        return Rect().apply { container.getBoundsInScreen(this) }
    }

    fun findPrimaryScrollableNode(
        root: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int
    ): AccessibilityNodeInfo? {
        if (root == null) return null
        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, allNodes, maxNodes = 400)
        return findPrimaryScrollableContainer(allNodes, screenWidth, screenHeight)
    }

    private fun isBlockingDialogPresent(
        root: AccessibilityNodeInfo,
        allNodes: List<AccessibilityNodeInfo>,
        screenWidth: Int,
        screenHeight: Int
    ): Boolean {
        val rootRect = Rect().apply { root.getBoundsInScreen(this) }
        // A centered AlertDialog window is much smaller than the full app window
        if (rootRect.height() in 100 until (screenHeight * 0.72f).roundToInt() &&
            rootRect.width() < (screenWidth * 0.94f).roundToInt()
        ) {
            return true
        }

        var hasCancelButton = false
        var hasDestructiveConfirm = false
        for (node in allNodes) {
            val cls = node.className?.toString()?.lowercase().orEmpty()
            if (cls.contains("alertdialog") || cls.contains("bottomsheetdialog")) {
                return true
            }
            val combinedText = buildNodeText(node)
            if (combinedText.isEmpty()) continue
            if (DIALOG_PHRASES.any { combinedText.contains(it) }) {
                return true
            }
            if (node.isClickable && combinedText == "cancel") {
                hasCancelButton = true
            }
            if (node.isClickable && (combinedText == "remove" || combinedText == "delete")) {
                hasDestructiveConfirm = true
            }
        }
        return hasCancelButton && hasDestructiveConfirm
    }

    private fun findBottomActionBarTop(
        allNodes: List<AccessibilityNodeInfo>,
        screenWidth: Int,
        screenHeight: Int,
        density: Float
    ): Int? {
        val bottomThreshold = (screenHeight * 0.83f).roundToInt()
        val rect = Rect()
        var minTop: Int? = null
        for (node in allNodes) {
            if (!node.isClickable && !node.isEnabled) continue
            node.getBoundsInScreen(rect)
            if (rect.top < bottomThreshold) continue
            if (rect.width() < (80f * density) || rect.height() > (110f * density)) continue
            val txt = buildNodeText(node)
            if (txt.startsWith("remove") ||
                txt.startsWith("delete") ||
                txt.startsWith("archive") ||
                txt.startsWith("cancel") ||
                txt == "done"
            ) {
                minTop = if (minTop == null) rect.top else min(minTop, rect.top)
            }
        }
        return minTop
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo,
        out: MutableList<AccessibilityNodeInfo>,
        maxNodes: Int
    ) {
        if (out.size >= maxNodes) return
        if (!node.isVisibleToUser) return
        out.add(node)
        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            collectNodes(child, out, maxNodes)
            if (out.size >= maxNodes) break
        }
    }

    private fun findPrimaryScrollableContainer(
        nodes: List<AccessibilityNodeInfo>,
        screenWidth: Int,
        screenHeight: Int
    ): AccessibilityNodeInfo? {
        val rect = Rect()
        return nodes.filter { node ->
            if (!node.isScrollable) return@filter false
            node.getBoundsInScreen(rect)
            rect.width() >= screenWidth * 0.50f && rect.height() >= screenHeight * 0.30f
        }.maxByOrNull { node ->
            node.getBoundsInScreen(rect)
            rect.width().toLong() * rect.height().toLong()
        }
    }

    private fun findCheckableCandidates(
        nodes: List<AccessibilityNodeInfo>,
        workBounds: Rect,
        overlayRect: Rect?,
        minSizePx: Int,
        screenHeight: Int,
        density: Float,
        skipAlreadySelected: Boolean
    ): List<SelectionCandidate> {
        val result = mutableListOf<SelectionCandidate>()
        val rect = Rect()
        for (node in nodes) {
            val cls = node.className?.toString().orEmpty()
            val isCheckableType = node.isCheckable ||
                cls.endsWith("CheckBox") ||
                cls.endsWith("RadioButton") ||
                cls.endsWith("Switch") ||
                cls.endsWith("ToggleButton")
            if (!isCheckableType) continue
            if (skipAlreadySelected && isNodeOrDescendantSelected(node)) continue

            node.getBoundsInScreen(rect)
            if (!isRectInsideWorkArea(rect, workBounds, minSizePx / 2)) continue
            if (isExcludedControlNode(node, rect, screenHeight, density)) continue

            val tx = rect.exactCenterX()
            val ty = rect.exactCenterY()
            if (isInsideOverlay(tx, ty, overlayRect)) continue

            result.add(
                SelectionCandidate(
                    x = tx,
                    y = ty,
                    bounds = Rect(rect),
                    signature = buildNodeSignature(node, rect),
                    node = node,
                    isCheckableNode = true
                )
            )
        }
        return result
    }

    private fun findGridCandidates(
        allNodes: List<AccessibilityNodeInfo>,
        workBounds: Rect,
        columns: Int,
        anchor: TapAnchor,
        overlayRect: Rect?,
        minSizePx: Int,
        screenHeight: Int,
        density: Float,
        skipAlreadySelected: Boolean
    ): List<SelectionCandidate> {
        val expectedColWidth = workBounds.width().toFloat() / columns.toFloat()
        val minW = (expectedColWidth * 0.55f).roundToInt().coerceAtLeast(minSizePx)
        val maxW = (expectedColWidth * 1.38f).roundToInt()
        val minTileH = max(minSizePx, (expectedColWidth * 0.65f).roundToInt())

        val prelim = mutableListOf<Pair<AccessibilityNodeInfo, Rect>>()
        val rect = Rect()
        for (node in allNodes) {
            if (!node.isClickable && !node.isCheckable) continue
            node.getBoundsInScreen(rect)
            if (!isRectInsideWorkArea(rect, workBounds, minSizePx)) continue
            if (rect.width() !in minW..maxW) continue
            if (rect.height() < minTileH || rect.height() > workBounds.height() * 0.72f) continue
            if (isExcludedControlNode(node, rect, screenHeight, density)) continue
            prelim.add(node to Rect(rect))
        }

        // Cluster by uniform width & height so filter pills/banners are strictly excluded
        val uniformCluster = pickDominantUniformCluster(prelim)
        val result = mutableListOf<SelectionCandidate>()
        for ((node, itemRect) in uniformCluster) {
            if (skipAlreadySelected && isNodeOrDescendantSelected(node)) continue
            val (tx, ty) = resolveTapPoint(node, itemRect, anchor, density)
            if (isInsideOverlay(tx, ty, overlayRect)) continue

            result.add(
                SelectionCandidate(
                    x = tx,
                    y = ty,
                    bounds = itemRect,
                    signature = buildNodeSignature(node, itemRect),
                    node = node,
                    isCheckableNode = node.isCheckable
                )
            )
        }
        return result
    }

    private fun findListRowCandidates(
        allNodes: List<AccessibilityNodeInfo>,
        workBounds: Rect,
        anchor: TapAnchor,
        overlayRect: Rect?,
        minSizePx: Int,
        screenHeight: Int,
        density: Float,
        skipAlreadySelected: Boolean
    ): List<SelectionCandidate> {
        val minW = (workBounds.width() * 0.58f).roundToInt()
        val minRowH = (44f * density).roundToInt()
        val maxRowH = (220f * density).roundToInt()

        val prelim = mutableListOf<Pair<AccessibilityNodeInfo, Rect>>()
        val rect = Rect()
        for (node in allNodes) {
            if (!node.isClickable && !node.isCheckable) continue
            node.getBoundsInScreen(rect)
            if (!isRectInsideWorkArea(rect, workBounds, minSizePx)) continue
            if (rect.width() < minW) continue
            if (rect.height() !in minRowH..maxRowH) continue
            if (isExcludedControlNode(node, rect, screenHeight, density)) continue
            prelim.add(node to Rect(rect))
        }

        val uniformCluster = pickDominantUniformCluster(prelim)
        val result = mutableListOf<SelectionCandidate>()
        for ((node, itemRect) in uniformCluster) {
            if (skipAlreadySelected && isNodeOrDescendantSelected(node)) continue
            val (tx, ty) = resolveTapPoint(node, itemRect, anchor, density)
            if (isInsideOverlay(tx, ty, overlayRect)) continue

            result.add(
                SelectionCandidate(
                    x = tx,
                    y = ty,
                    bounds = itemRect,
                    signature = buildNodeSignature(node, itemRect),
                    node = node,
                    isCheckableNode = node.isCheckable
                )
            )
        }
        return result
    }

    private fun pickDominantUniformCluster(
        items: List<Pair<AccessibilityNodeInfo, Rect>>
    ): List<Pair<AccessibilityNodeInfo, Rect>> {
        if (items.size <= 1) return items
        var bestCluster = emptyList<Pair<AccessibilityNodeInfo, Rect>>()
        for ((_, refRect) in items) {
            val w = refRect.width().toFloat()
            val h = refRect.height().toFloat()
            val cluster = items.filter { (_, r) ->
                abs(r.width() - w) <= w * 0.22f && abs(r.height() - h) <= h * 0.22f
            }
            if (cluster.size > bestCluster.size) {
                bestCluster = cluster
            }
        }
        return bestCluster
    }

    private fun resolveTapPoint(
        itemNode: AccessibilityNodeInfo,
        itemRect: Rect,
        anchor: TapAnchor,
        density: Float
    ): Pair<Float, Float> {
        // First, check if the item contains an explicit CheckBox / checkable child node
        val childRect = Rect()
        val maxCheckboxPx = (58f * density).roundToInt()
        for (i in 0 until itemNode.childCount) {
            val child = itemNode.getChild(i) ?: continue
            val cls = child.className?.toString().orEmpty()
            val isCheckboxChild = child.isCheckable || cls.endsWith("CheckBox") || cls.endsWith("RadioButton")
            if (isCheckboxChild && child.isVisibleToUser) {
                child.getBoundsInScreen(childRect)
                if (childRect.width() in 12..maxCheckboxPx && childRect.height() in 12..maxCheckboxPx) {
                    return childRect.exactCenterX() to childRect.exactCenterY()
                }
            }
        }
        return computeTapPoint(itemRect, anchor)
    }

    private fun isExcludedControlNode(
        node: AccessibilityNodeInfo,
        rect: Rect,
        screenHeight: Int,
        density: Float
    ): Boolean {
        // Never tap the top app bar area
        if (rect.centerY() < (screenHeight * 0.09f)) return true

        val txt = collectShortText(node, maxDepth = 2)
        if (txt.isEmpty()) return false
        if (EXCLUDED_EXACT_TEXTS.contains(txt)) return true
        if (EXCLUDED_TEXT_PREFIXES.any { txt.startsWith(it) }) return true

        // Short chip-like controls containing "filter" / "sort"
        if (rect.height() < (56f * density) && (txt.contains("all dates") || txt.contains("all authors"))) {
            return true
        }
        return false
    }

    private fun collectShortText(node: AccessibilityNodeInfo, maxDepth: Int): String {
        val own = buildNodeText(node)
        if (own.isNotEmpty()) return own
        if (maxDepth <= 0) return ""
        for (i in 0 until min(node.childCount, 4)) {
            val child = node.getChild(i) ?: continue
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

    fun isNodeOrDescendantSelected(node: AccessibilityNodeInfo, depth: Int = 2): Boolean {
        if (isNodeAlreadySelected(node)) return true
        if (depth <= 0) return false
        for (i in 0 until min(node.childCount, 6)) {
            val child = node.getChild(i) ?: continue
            if (isNodeOrDescendantSelected(child, depth - 1)) return true
        }
        return false
    }

    fun isNodeAlreadySelected(node: AccessibilityNodeInfo): Boolean {
        if (node.isChecked || node.isSelected) return true
        val stateDesc = node.stateDescription?.toString()?.lowercase().orEmpty()
        if (stateDesc.contains("selected") && !stateDesc.contains("not selected") && !stateDesc.contains("unselected")) {
            return true
        }
        if (stateDesc.contains("checked") && !stateDesc.contains("unchecked") && !stateDesc.contains("not checked")) {
            return true
        }
        val contentDesc = node.contentDescription?.toString()?.lowercase().orEmpty()
        if (contentDesc.contains(", selected") ||
            contentDesc.startsWith("selected ") ||
            contentDesc.endsWith(" selected") ||
            contentDesc.contains("checked") && !contentDesc.contains("unchecked") ||
            contentDesc.contains("deselect")
        ) {
            return true
        }
        return false
    }

    private fun computeTapPoint(rect: Rect, anchor: TapAnchor): Pair<Float, Float> {
        val w = rect.width().toFloat()
        val h = rect.height().toFloat()
        return when (anchor) {
            TapAnchor.BOTTOM_RIGHT -> (rect.right - (w * 0.14f).coerceIn(14f, 48f)) to
                (rect.bottom - (h * 0.14f).coerceIn(14f, 48f))
            TapAnchor.TOP_RIGHT -> (rect.right - (w * 0.14f).coerceIn(14f, 48f)) to
                (rect.top + (h * 0.14f).coerceIn(14f, 48f))
            TapAnchor.CENTER -> rect.exactCenterX() to rect.exactCenterY()
            TapAnchor.RIGHT_EDGE -> (rect.right - (w * 0.10f).coerceIn(16f, 64f)) to rect.exactCenterY()
            TapAnchor.LEFT_EDGE -> (rect.left + (w * 0.10f).coerceIn(16f, 64f)) to rect.exactCenterY()
        }
    }

    private fun isRectInsideWorkArea(rect: Rect, workBounds: Rect, minSizePx: Int): Boolean {
        if (rect.width() < minSizePx || rect.height() < minSizePx) return false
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
