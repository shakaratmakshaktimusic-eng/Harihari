package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import com.example.data.AutomationPreferencesRepository
import com.example.data.ServiceBridge
import com.example.data.ServiceCommand
import com.example.model.AutomationConfig
import com.example.model.PlatformProfile
import com.example.model.ScanDiagnostics
import com.example.model.ScrollMode
import com.example.model.SelectionMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class BulkSelectAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var preferencesRepo: AutomationPreferencesRepository
    private lateinit var hudManager: FloatingHudManager

    private var automationJob: Job? = null
    private var followScrollDebounceJob: Job? = null
    private var isDispatchingOwnGesture = false

    // Tracks tapped boxes using exact small boxBounds (shifted via measured displacement)
    // and only genuinely unique content signatures so repeated labels never skip items.
    private val tappedBoxRects = mutableListOf<Rect>()
    private val tappedUniqueSignatures = LinkedHashSet<String>()
    private var lastScrollToIndex = -1
    private var lastScreenshotTimestampMs = 0L

    private var lastScrollAnchors: List<ScrollAnchor> = emptyList()
    private var lastFrameSnapshot: FrameSnapshot? = null
    private var lastScrollShiftPx: Int = 0
    private var lastScrollMethod: String = ""

    @Volatile
    private var lastObservedScrollDeltaY = 0
    @Volatile
    private var pendingManualScrollNeedsMeasure = false
    private var manualScrollShiftedByOsSinceSweep = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        preferencesRepo = AutomationPreferencesRepository(applicationContext)
        val windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        hudManager = FloatingHudManager(
            context = this,
            windowManager = windowManager,
            onTogglePlayPause = { toggleSelecting() },
            onToggleMode = {
                ServiceBridge.toggleScrollMode()
                val updated = ServiceBridge.config.value
                serviceScope.launch { preferencesRepo.saveConfig(updated) }
                if (ServiceBridge.sessionStatus.value.isSelecting) {
                    restartSelectionLoop()
                }
            },
            onToggleSelectionMode = {
                ServiceBridge.toggleSelectionMode()
                val updated = ServiceBridge.config.value
                serviceScope.launch { preferencesRepo.saveConfig(updated) }
                clearTrackingState()
                ServiceBridge.updateSession {
                    it.copy(
                        statusMessage = if (updated.selectionMode == SelectionMode.DESELECT) {
                            "Uncheck mode active"
                        } else {
                            "Select mode active"
                        }
                    )
                }
            },
            onCycleTarget = { cycleTargetLimit() },
            onCycleProfile = { cycleProfile() },
            onPreviewTargets = { previewDetectedTargets() },
            onCloseOverlay = { hideOverlay() }
        )

        ServiceBridge.updateSession {
            it.copy(
                isServiceConnected = true,
                matchedProfileName = ServiceBridge.activeProfile().name,
                statusMessage = "Tap ⌖ Boxes to preview"
            )
        }

        serviceScope.launch {
            preferencesRepo.configFlow.collectLatest { cfg ->
                ServiceBridge.updateConfig(cfg)
                val profile = ServiceBridge.activeProfile()
                ServiceBridge.updateSession { it.copy(matchedProfileName = profile.name) }
                if (hudManager.isAttached()) {
                    hudManager.update(ServiceBridge.sessionStatus.value, cfg)
                }
            }
        }
        serviceScope.launch {
            preferencesRepo.profilesFlow.collectLatest { list ->
                ServiceBridge.updateProfiles(list)
                ServiceBridge.updateSession { it.copy(matchedProfileName = ServiceBridge.activeProfile().name) }
            }
        }
        serviceScope.launch {
            preferencesRepo.lifetimeSelectedFlow.collectLatest { total ->
                ServiceBridge.updateSession { it.copy(totalLifetimeSelected = total) }
            }
        }

        serviceScope.launch {
            ServiceBridge.sessionStatus.collectLatest { status ->
                if (hudManager.isAttached()) {
                    hudManager.update(status, ServiceBridge.config.value)
                }
            }
        }

        serviceScope.launch {
            ServiceBridge.commands.collect { cmd ->
                when (cmd) {
                    ServiceCommand.ShowOverlay -> showOverlay()
                    ServiceCommand.HideOverlay -> hideOverlay()
                    ServiceCommand.StartSelecting -> startSelecting()
                    ServiceCommand.PauseSelecting -> pauseSelecting("Paused")
                    ServiceCommand.ResetSession -> resetSession()
                    ServiceCommand.PreviewTargets -> previewDetectedTargets()
                    ServiceCommand.CycleProfile -> cycleProfile()
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isNotEmpty() && pkg != packageName) {
            if (ServiceBridge.sessionStatus.value.activePackageName != pkg) {
                val matched = ServiceBridge.activeProfile(pkg)
                ServiceBridge.updateSession {
                    it.copy(activePackageName = pkg, matchedProfileName = matched.name)
                }
            }
        }

        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (event.scrollDeltaY > 0) {
                lastObservedScrollDeltaY += event.scrollDeltaY
            }
        }

        val status = ServiceBridge.sessionStatus.value
        val config = ServiceBridge.config.value

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (pkg.isNotEmpty() && pkg != packageName) {
                clearTrackingState()
            }
        }

        if (!status.isSelecting || isDispatchingOwnGesture) return
        if (config.scrollMode != ScrollMode.FOLLOW_SCROLL) return

        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            val deltaY = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                event.scrollDeltaY
            } else {
                0
            }
            if (deltaY > 0) {
                shiftTappedBoxesUp(deltaY)
                lastScrollShiftPx = deltaY
                lastScrollMethod = "Manual • OS"
                manualScrollShiftedByOsSinceSweep = true
                pendingManualScrollNeedsMeasure = false
            } else if (deltaY < 0) {
                tappedBoxRects.clear()
                manualScrollShiftedByOsSinceSweep = true
                pendingManualScrollNeedsMeasure = false
            } else {
                // Gallery apps and custom grids frequently emit scrollDeltaY == 0.
                // Measure real displacement from anchors or frame snapshot inside sweepCurrentViewport().
                if (!manualScrollShiftedByOsSinceSweep) {
                    pendingManualScrollNeedsMeasure = true
                }
                lastScrollToIndex = event.toIndex
            }
            scheduleFollowScrollSweep(config.scrollSettleMs)
        }
    }

    override fun onInterrupt() {
        pauseSelecting("Service interrupted")
    }

    override fun onDestroy() {
        super.onDestroy()
        automationJob?.cancel()
        followScrollDebounceJob?.cancel()
        if (::hudManager.isInitialized) {
            hudManager.hide()
        }
        ServiceBridge.updateSession {
            it.copy(
                isServiceConnected = false,
                isOverlayVisible = false,
                isSelecting = false,
                statusMessage = "Disconnected"
            )
        }
        serviceScope.cancel()
    }

    private fun clearTrackingState() {
        tappedBoxRects.clear()
        tappedUniqueSignatures.clear()
        lastScrollToIndex = -1
        lastScrollAnchors = emptyList()
        lastFrameSnapshot = null
        lastObservedScrollDeltaY = 0
        pendingManualScrollNeedsMeasure = false
        manualScrollShiftedByOsSinceSweep = false
    }

    private fun findBestAppRoot(): AccessibilityNodeInfo? {
        val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
        val activePkg = runCatching { activeRoot?.packageName?.toString() }.getOrNull()
        if (activeRoot != null && !activePkg.isNullOrEmpty() && activePkg != packageName) {
            return activeRoot
        }

        val interactiveWindows = runCatching { windows }.getOrNull().orEmpty()
        val bestWindow = interactiveWindows
            .filter { win ->
                win.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    win.root != null &&
                    runCatching { win.root?.packageName?.toString() }.getOrNull() != packageName
            }
            .sortedWith(
                compareByDescending<AccessibilityWindowInfo> { it.isFocused }
                    .thenByDescending { it.isActive }
                    .thenByDescending { it.layer }
            )
            .firstOrNull()

        return bestWindow?.root ?: activeRoot
    }

    private fun showOverlay() {
        hudManager.show(ServiceBridge.sessionStatus.value, ServiceBridge.config.value)
        ServiceBridge.updateSession {
            it.copy(
                isOverlayVisible = true,
                matchedProfileName = ServiceBridge.activeProfile().name,
                statusMessage = "Tap ⌖ Boxes to preview"
            )
        }
    }

    private fun hideOverlay() {
        pauseSelecting("Overlay hidden")
        hudManager.hide()
        ServiceBridge.updateSession {
            it.copy(isOverlayVisible = false)
        }
    }

    private fun toggleSelecting() {
        if (ServiceBridge.sessionStatus.value.isSelecting) {
            pauseSelecting("Paused")
        } else {
            startSelecting()
        }
    }

    private fun startSelecting() {
        if (!hudManager.isAttached()) {
            showOverlay()
        }
        val config = ServiceBridge.config.value
        val currentCount = ServiceBridge.sessionStatus.value.selectedInSession
        if (config.targetCount > 0 && currentCount >= config.targetCount) {
            resetSession()
        }
        clearTrackingState()
        lastScrollShiftPx = 0
        lastScrollMethod = ""

        ServiceBridge.updateSession {
            it.copy(
                isSelecting = true,
                matchedProfileName = ServiceBridge.activeProfile().name,
                statusMessage = if (config.scrollMode == ScrollMode.AUTO_SCROLL) {
                    if (config.selectionMode == SelectionMode.DESELECT) "Auto-unchecking..." else "Auto-selecting..."
                } else {
                    "Scroll to select visible boxes"
                }
            )
        }
        restartSelectionLoop()
    }

    private fun pauseSelecting(reason: String) {
        automationJob?.cancel()
        followScrollDebounceJob?.cancel()
        ServiceBridge.updateSession {
            it.copy(isSelecting = false, statusMessage = reason)
        }
    }

    private fun resetSession() {
        clearTrackingState()
        lastScrollShiftPx = 0
        ServiceBridge.updateSession {
            it.copy(selectedInSession = 0, statusMessage = "Count reset")
        }
    }

    private fun cycleTargetLimit() {
        val current = ServiceBridge.config.value
        val presets = listOf(20, 50, 100, 200, 0)
        val idx = presets.indexOf(current.targetCount)
        val next = if (idx == -1) 50 else presets[(idx + 1) % presets.size]
        val updated = current.copy(targetCount = next)
        ServiceBridge.updateConfig(updated)
        serviceScope.launch { preferencesRepo.saveConfig(updated) }
    }

    private fun cycleProfile() {
        val all = ServiceBridge.profiles.value
        if (all.isEmpty()) return
        val currentId = ServiceBridge.config.value.activeProfileId
        val idx = all.indexOfFirst { it.id == currentId }
        val next = all[(idx + 1) % all.size]
        val updated = ServiceBridge.config.value.copy(activeProfileId = next.id)
        ServiceBridge.updateConfig(updated)
        clearTrackingState()
        serviceScope.launch { preferencesRepo.saveConfig(updated) }
        ServiceBridge.updateSession {
            it.copy(matchedProfileName = next.name, statusMessage = "Profile: ${next.name}")
        }
    }

    private data class HybridDiscovery(
        val candidates: List<SelectionCandidate>,
        val sourceKinds: Map<SelectionCandidate, PreviewSourceKind>,
        val isBlockingDialog: Boolean,
        val blockingReason: String,
        val workBounds: Rect,
        val scrollAnchors: List<ScrollAnchor>,
        val frameSnapshot: FrameSnapshot?,
        val diagnostics: ScanDiagnostics,
        val activePackage: String,
        val profile: PlatformProfile
    )

    private suspend fun discoverHybrid(
        allowScreenshot: Boolean,
        captureSnapshotForScroll: Boolean = false
    ): HybridDiscovery? {
        val root = findBestAppRoot() ?: return null
        val dm = resources.displayMetrics
        val config = ServiceBridge.config.value
        val pkg = runCatching { root.packageName?.toString().orEmpty() }.getOrDefault("")
        val profile = ServiceBridge.activeProfile(pkg)
        val overlayRect = hudManager.getOverlayScreenRect()

        val discovery = NodeSelectionEngine.discover(
            root = root,
            profile = profile,
            screenWidth = dm.widthPixels,
            screenHeight = dm.heightPixels,
            density = dm.density,
            overlayRect = overlayRect,
            skipAlreadySelected = true,
            selectionMode = config.selectionMode,
            strictBoxOnly = config.strictBoxOnly,
            pauseOnModalDialog = config.pauseOnModalDialog,
            ownPackageName = packageName
        )

        val workBounds = discovery.workBounds ?: Rect(
            0,
            (dm.heightPixels * 0.10f).roundToInt(),
            dm.widthPixels,
            (dm.heightPixels * 0.90f).roundToInt()
        )

        if (discovery.isBlockingDialog) {
            return HybridDiscovery(
                candidates = emptyList(),
                sourceKinds = emptyMap(),
                isBlockingDialog = true,
                blockingReason = discovery.blockingReason,
                workBounds = workBounds,
                scrollAnchors = discovery.scrollAnchors,
                frameSnapshot = null,
                diagnostics = discovery.diagnostics.copy(
                    lastScrollShiftPx = lastScrollShiftPx,
                    scrollMethod = lastScrollMethod
                ),
                activePackage = pkg,
                profile = profile
            )
        }

        val explicitCount = discovery.candidates.count { isExplicitAccessibilityBox(it) }
        val visualEligible = allowScreenshot &&
            config.useVisualDetection &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val needsVisualScan = visualEligible && explicitCount < 2

        var snapshot: FrameSnapshot? = null
        var finalCandidates = discovery.candidates
        val sourceKinds = mutableMapOf<SelectionCandidate, PreviewSourceKind>()
        var visualBoxesFound = 0
        var updatedDiagnostics = discovery.diagnostics

        val hasEnoughAnchors = discovery.scrollAnchors.size >= 2
        if (needsVisualScan || (captureSnapshotForScroll && visualEligible && !hasEnoughAnchors)) {
            snapshot = captureScreenSnapshot()
        }

        if (needsVisualScan && snapshot != null) {
            val wantSelected = config.selectionMode == SelectionMode.DESELECT
            val visualBoxes = withContext(Dispatchers.Default) {
                VisualBoxDetector.detectSelectionBoxes(
                    snapshot = snapshot,
                    workBoundsScreen = workBounds,
                    density = dm.density,
                    tileHintsScreen = discovery.tileHints,
                    overlayRectScreen = overlayRect,
                    includeSelected = wantSelected,
                    includeUnselected = !wantSelected
                )
            }
            visualBoxesFound = visualBoxes.size

            if (visualBoxes.isNotEmpty()) {
                val mapped = visualBoxes.map { vb ->
                    val shapeName = if (vb.shape == VisualBoxShape.CIRCLE) "Visual Circle" else "Visual Square"
                    val qx = (vb.x / 24f).roundToInt()
                    val qy = (vb.y / 24f).roundToInt()
                    val cand = SelectionCandidate(
                        x = vb.x,
                        y = vb.y,
                        bounds = vb.boxBounds,
                        boxBounds = vb.boxBounds,
                        signature = "visual|${vb.shape.name}|pos_${qx}_${qy}|${vb.boxBounds.width()}x${vb.boxBounds.height()}",
                        node = null,
                        stateNode = null,
                        isCheckableNode = false,
                        confidence = vb.confidence,
                        sourceLabel = shapeName,
                        alreadySelected = vb.isSelected
                    )
                    sourceKinds[cand] = PreviewSourceKind.VISUAL
                    cand
                }
                finalCandidates = mapped
                updatedDiagnostics = discovery.diagnostics.copy(
                    visualBoxesFound = visualBoxesFound,
                    usedStrategy = if (visualBoxes.any { it.shape == VisualBoxShape.CIRCLE }) {
                        "Visual Circles"
                    } else {
                        "Visual Squares"
                    },
                    summary = "Found ${mapped.size} visible ${if (mapped.size == 1) "box" else "boxes"} via Visual Scanner"
                )
            }
        }

        if (sourceKinds.isEmpty()) {
            for (c in finalCandidates) {
                sourceKinds[c] = if (isExplicitAccessibilityBox(c)) {
                    PreviewSourceKind.ACCESSIBILITY
                } else {
                    PreviewSourceKind.FALLBACK
                }
            }
        }

        return HybridDiscovery(
            candidates = finalCandidates,
            sourceKinds = sourceKinds,
            isBlockingDialog = false,
            blockingReason = "",
            workBounds = workBounds,
            scrollAnchors = discovery.scrollAnchors,
            frameSnapshot = snapshot,
            diagnostics = updatedDiagnostics.copy(
                visualBoxesFound = visualBoxesFound,
                lastScrollShiftPx = lastScrollShiftPx,
                scrollMethod = lastScrollMethod
            ),
            activePackage = pkg,
            profile = profile
        )
    }

    private fun isExplicitAccessibilityBox(c: SelectionCandidate): Boolean {
        return c.isCheckableNode ||
            c.sourceLabel == "Checkbox" ||
            c.sourceLabel == "Radio" ||
            c.sourceLabel == "Custom Box" ||
            c.sourceLabel == "Grid Box" ||
            c.sourceLabel == "List Box"
    }

    private fun previewDetectedTargets() {
        serviceScope.launch {
            val result = discoverHybrid(allowScreenshot = true)
            if (result == null) {
                ServiceBridge.updateSession { it.copy(statusMessage = "Open an app screen first") }
                return@launch
            }
            if (result.isBlockingDialog) {
                ServiceBridge.updateSession {
                    it.copy(
                        detectedBoxCount = 0,
                        matchedProfileName = result.profile.name,
                        diagnostics = result.diagnostics,
                        statusMessage = result.blockingReason.ifBlank { "Close popup dialog first" }
                    )
                }
                return@launch
            }

            val targets = result.candidates.mapIndexed { idx, c ->
                PreviewTarget(
                    boxBounds = c.boxBounds,
                    tapX = c.x,
                    tapY = c.y,
                    index = idx + 1,
                    label = c.sourceLabel,
                    sourceKind = result.sourceKinds[c] ?: PreviewSourceKind.ACCESSIBILITY
                )
            }
            hudManager.showPreviewTargets(
                targets = targets,
                isDeselectMode = ServiceBridge.config.value.selectionMode == SelectionMode.DESELECT
            )
            ServiceBridge.updateSession {
                it.copy(
                    activePackageName = result.activePackage.ifBlank { it.activePackageName },
                    matchedProfileName = result.profile.name,
                    detectedBoxCount = targets.size,
                    diagnostics = result.diagnostics,
                    statusMessage = if (targets.isEmpty()) {
                        "No boxes found — enter Select mode"
                    } else {
                        "Found ${targets.size} (${result.diagnostics.usedStrategy})"
                    }
                )
            }
        }
    }

    private fun restartSelectionLoop() {
        automationJob?.cancel()
        followScrollDebounceJob?.cancel()
        val config = ServiceBridge.config.value
        if (config.scrollMode == ScrollMode.AUTO_SCROLL) {
            automationJob = serviceScope.launch {
                runAutoScrollLoop()
            }
        } else {
            automationJob = serviceScope.launch {
                delay(180L)
                sweepCurrentViewport()
            }
        }
    }

    private fun scheduleFollowScrollSweep(settleMs: Long) {
        followScrollDebounceJob?.cancel()
        followScrollDebounceJob = serviceScope.launch {
            delay(settleMs.coerceIn(110L, 600L))
            if (ServiceBridge.sessionStatus.value.isSelecting &&
                ServiceBridge.config.value.scrollMode == ScrollMode.FOLLOW_SCROLL
            ) {
                val needsMeasure = pendingManualScrollNeedsMeasure
                pendingManualScrollNeedsMeasure = false
                manualScrollShiftedByOsSinceSweep = false
                sweepCurrentViewport(measureManualScrollShift = needsMeasure)
            }
        }
    }

    private suspend fun runAutoScrollLoop() {
        var emptyRounds = 0
        var noMoveRounds = 0
        var pendingProbe: HybridDiscovery? = null

        while (ServiceBridge.sessionStatus.value.isSelecting &&
            ServiceBridge.config.value.scrollMode == ScrollMode.AUTO_SCROLL
        ) {
            val outcome = sweepCurrentViewport(precomputed = pendingProbe)
            pendingProbe = null
            if (outcome.blockedByDialog) {
                pauseSelecting(outcome.blockReason.ifBlank { "Paused: popup open" })
                break
            }
            if (outcome.unexpectedScreenChange) {
                pauseSelecting("Screen changed — paused safely")
                break
            }
            if (!ServiceBridge.sessionStatus.value.isSelecting) break

            val target = ServiceBridge.config.value.targetCount
            val selected = ServiceBridge.sessionStatus.value.selectedInSession
            if (target > 0 && selected >= target) {
                pauseSelecting("Done! $selected / $target")
                break
            }

            // Prepare displacement references before scrolling
            val prevAnchors = outcome.scrollAnchors
            val prevFrame = outcome.frameSnapshot
            val workBounds = outcome.workBounds
            lastObservedScrollDeltaY = 0

            val dragDistancePx = performZeroFlingScrollForward(workBounds)
            val settleDelay = ServiceBridge.config.value.scrollSettleMs.coerceIn(80L, 600L)
            delay(settleDelay)

            if (!ServiceBridge.sessionStatus.value.isSelecting) break

            // Single post-scroll discovery pass: reused directly for displacement measurement AND
            // passed into the next iteration's sweepCurrentViewport(precomputed = postProbe).
            val postProbe = discoverHybrid(
                allowScreenshot = true,
                captureSnapshotForScroll = true
            )

            val maxPlausibleShift = max(dragDistancePx * 2, (workBounds.height() * 0.90f).roundToInt())
            var measuredShift = 0
            var shiftMethod = ""

            if (postProbe != null && prevAnchors.isNotEmpty() && postProbe.scrollAnchors.isNotEmpty()) {
                val anchorDelta = NodeSelectionEngine.measureAnchorScrollDelta(
                    prevAnchors = prevAnchors,
                    currAnchors = postProbe.scrollAnchors,
                    maxReasonableShiftPx = maxPlausibleShift
                )
                if (anchorDelta != null && anchorDelta > 4) {
                    measuredShift = anchorDelta
                    shiftMethod = "Zero-Fling • Anchor"
                }
            }

            if (measuredShift == 0 && prevFrame != null && postProbe?.frameSnapshot != null) {
                val visualShift = withContext(Dispatchers.Default) {
                    VisualBoxDetector.measureVerticalScrollShift(
                        prev = prevFrame,
                        curr = postProbe.frameSnapshot,
                        workBoundsScreen = workBounds
                    )
                }
                if (visualShift.confidence >= 0.35f && visualShift.shiftPx > 8) {
                    measuredShift = visualShift.shiftPx
                    shiftMethod = "Zero-Fling • Visual"
                } else if (visualShift.diffScore < 0.015f) {
                    // Screen pixels virtually identical -> end of list!
                    measuredShift = -1
                    shiftMethod = "End Reached"
                }
            }

            if (measuredShift == 0 && lastObservedScrollDeltaY > 8) {
                measuredShift = lastObservedScrollDeltaY
                shiftMethod = "Zero-Fling • OS"
            }

            if (measuredShift == 0 && dragDistancePx > 0) {
                measuredShift = (dragDistancePx * 0.90f).roundToInt()
                shiftMethod = "Zero-Fling • Drag"
            }

            if (measuredShift > 0) {
                noMoveRounds = 0
                lastScrollShiftPx = measuredShift
                lastScrollMethod = shiftMethod
                shiftTappedBoxesUp(measuredShift)
            } else {
                noMoveRounds++
                lastScrollShiftPx = 0
                lastScrollMethod = shiftMethod.ifBlank { "No Move" }
            }

            if (outcome.tappedCount > 0) {
                emptyRounds = 0
            } else {
                emptyRounds++
            }

            if (noMoveRounds >= 2) {
                // One final sweep at the very bottom so last-row boxes are never left unselected
                sweepCurrentViewport(precomputed = postProbe)
                pauseSelecting("Done! Reached end of list")
                break
            }

            if (emptyRounds >= 4 && outcome.totalCandidatesFound == 0) {
                pauseSelecting("No more boxes found")
                break
            }

            pendingProbe = postProbe
        }
    }

    private data class SweepOutcome(
        val tappedCount: Int,
        val totalCandidatesFound: Int,
        val blockedByDialog: Boolean,
        val blockReason: String = "",
        val unexpectedScreenChange: Boolean = false,
        val workBounds: Rect = Rect(),
        val scrollAnchors: List<ScrollAnchor> = emptyList(),
        val frameSnapshot: FrameSnapshot? = null
    )

    private suspend fun sweepCurrentViewport(
        precomputed: HybridDiscovery? = null,
        measureManualScrollShift: Boolean = false
    ): SweepOutcome {
        val prevAnchors = lastScrollAnchors
        val prevFrame = lastFrameSnapshot

        val result = precomputed ?: discoverHybrid(
            allowScreenshot = true,
            captureSnapshotForScroll = true
        ) ?: return SweepOutcome(0, 0, false)

        if (result.isBlockingDialog) {
            val diag = result.diagnostics.copy(
                lastScrollShiftPx = lastScrollShiftPx,
                scrollMethod = lastScrollMethod
            )
            ServiceBridge.updateSession {
                it.copy(
                    activePackageName = result.activePackage.ifBlank { it.activePackageName },
                    matchedProfileName = result.profile.name,
                    detectedBoxCount = 0,
                    diagnostics = diag
                )
            }
            return SweepOutcome(0, 0, blockedByDialog = true, blockReason = result.blockingReason)
        }

        if (measureManualScrollShift && (prevAnchors.isNotEmpty() || prevFrame != null)) {
            val maxPlausibleShift = max(
                result.workBounds.height(),
                (resources.displayMetrics.density * 600f).roundToInt()
            )
            var measuredShift = 0
            var shiftMethod = ""

            if (prevAnchors.isNotEmpty() && result.scrollAnchors.isNotEmpty()) {
                val anchorDelta = NodeSelectionEngine.measureAnchorScrollDelta(
                    prevAnchors = prevAnchors,
                    currAnchors = result.scrollAnchors,
                    maxReasonableShiftPx = maxPlausibleShift
                )
                if (anchorDelta != null && anchorDelta > 4) {
                    measuredShift = anchorDelta
                    shiftMethod = "Manual • Anchor"
                }
            }

            if (measuredShift == 0 && prevFrame != null && result.frameSnapshot != null) {
                val visualShift = withContext(Dispatchers.Default) {
                    VisualBoxDetector.measureVerticalScrollShift(
                        prev = prevFrame,
                        curr = result.frameSnapshot,
                        workBoundsScreen = result.workBounds
                    )
                }
                if (visualShift.confidence >= 0.35f && visualShift.shiftPx > 8) {
                    measuredShift = visualShift.shiftPx
                    shiftMethod = "Manual • Visual"
                } else if (visualShift.confidence >= 0.35f && visualShift.shiftPx < -8) {
                    tappedBoxRects.clear()
                    lastScrollShiftPx = 0
                    lastScrollMethod = "Manual • Up"
                }
            }

            if (measuredShift > 0) {
                lastScrollShiftPx = measuredShift
                lastScrollMethod = shiftMethod
                shiftTappedBoxesUp(measuredShift)
            }
        }

        val updatedDiagnostics = result.diagnostics.copy(
            lastScrollShiftPx = lastScrollShiftPx,
            scrollMethod = lastScrollMethod
        )
        ServiceBridge.updateSession {
            it.copy(
                activePackageName = result.activePackage.ifBlank { it.activePackageName },
                matchedProfileName = result.profile.name,
                detectedBoxCount = result.candidates.size,
                diagnostics = updatedDiagnostics
            )
        }

        lastScrollAnchors = result.scrollAnchors
        lastFrameSnapshot = result.frameSnapshot

        val candidates = result.candidates
        // Compute signature frequencies so we ONLY treat genuinely unique labels as permanent keys
        val signatureCounts = candidates.groupingBy { it.signature }.eachCount()
        var tappedCount = 0

        for (candidate in candidates) {
            if (!ServiceBridge.sessionStatus.value.isSelecting) break

            val latestConfig = ServiceBridge.config.value
            val currentSelected = ServiceBridge.sessionStatus.value.selectedInSession
            if (latestConfig.targetCount > 0 && currentSelected >= latestConfig.targetCount) {
                pauseSelecting("Done! $currentSelected / ${latestConfig.targetCount}")
                break
            }

            val isUniqueSignature = !candidate.signature.contains("|pos_") &&
                !candidate.signature.startsWith("visual|") &&
                (signatureCounts[candidate.signature] ?: 0) == 1
            val sourceKind = result.sourceKinds[candidate] ?: PreviewSourceKind.FALLBACK

            if (wasAlreadyTapped(candidate, isUniqueSignature, sourceKind, latestConfig.selectionMode)) continue

            // Guard against unexpected app switch mid-sweep
            val liveRoot = findBestAppRoot()
            val livePkg = runCatching { liveRoot?.packageName?.toString().orEmpty() }.getOrDefault("")
            if (result.activePackage.isNotEmpty() &&
                livePkg.isNotEmpty() &&
                livePkg != result.activePackage &&
                livePkg != packageName
            ) {
                return SweepOutcome(
                    tappedCount,
                    candidates.size,
                    false,
                    unexpectedScreenChange = true,
                    workBounds = result.workBounds,
                    scrollAnchors = result.scrollAnchors,
                    frameSnapshot = result.frameSnapshot
                )
            }

            // Re-verify live checked state before tapping so we never flip a box the wrong way
            val stateNode = candidate.stateNode
            if (stateNode != null) {
                val liveSelected = runCatching {
                    stateNode.refresh()
                    NodeSelectionEngine.isNodeOrDescendantSelected(stateNode, depth = 1)
                }.getOrDefault(candidate.alreadySelected)

                val shouldSkip = when (latestConfig.selectionMode) {
                    SelectionMode.SELECT -> liveSelected
                    SelectionMode.DESELECT -> !liveSelected
                }
                if (shouldSkip) {
                    recordTapped(candidate, isUniqueSignature)
                    continue
                }
            }

            isDispatchingOwnGesture = true
            val tapDispatched = performCandidateTap(candidate, latestConfig.verifyTapState)
            isDispatchingOwnGesture = false

            if (tapDispatched) {
                recordTapped(candidate, isUniqueSignature)
                tappedCount++

                if (latestConfig.showTapIndicators) {
                    hudManager.flashTapIndicator(
                        x = candidate.x,
                        y = candidate.y,
                        isEmerald = latestConfig.scrollMode == ScrollMode.AUTO_SCROLL
                    )
                }

                ServiceBridge.updateSession {
                    val next = it.selectedInSession + 1
                    val verb = if (latestConfig.selectionMode == SelectionMode.DESELECT) "Unchecked" else "Selected"
                    it.copy(
                        selectedInSession = next,
                        totalLifetimeSelected = it.totalLifetimeSelected + 1,
                        statusMessage = "$verb $next" +
                            if (latestConfig.targetCount > 0) " / ${latestConfig.targetCount}" else ""
                    )
                }
                preferencesRepo.incrementLifetimeSelected(1)
            }

            delay(latestConfig.tapDelayMs.coerceIn(35L, 500L))
        }

        return SweepOutcome(
            tappedCount = tappedCount,
            totalCandidatesFound = candidates.size,
            blockedByDialog = false,
            workBounds = result.workBounds,
            scrollAnchors = result.scrollAnchors,
            frameSnapshot = result.frameSnapshot
        )
    }

    private suspend fun performCandidateTap(
        candidate: SelectionCandidate,
        verifyState: Boolean
    ): Boolean {
        val node = candidate.node
        val stateNode = candidate.stateNode

        if (candidate.isCheckableNode && node != null) {
            val actionWorked = runCatching {
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }.getOrDefault(false)

            if (actionWorked) {
                if (!verifyState || stateNode == null) return true
                delay(25L)
                val nowSelected = runCatching {
                    stateNode.refresh()
                    NodeSelectionEngine.isNodeOrDescendantSelected(stateNode, depth = 1)
                }.getOrDefault(!candidate.alreadySelected)
                if (nowSelected != candidate.alreadySelected) {
                    return true
                }
            }
        }
        return dispatchTapGesture(candidate.x, candidate.y)
    }

    private fun wasAlreadyTapped(
        candidate: SelectionCandidate,
        isUniqueSignature: Boolean,
        sourceKind: PreviewSourceKind,
        selectionMode: SelectionMode
    ): Boolean {
        if (isUniqueSignature && tappedUniqueSignatures.contains(candidate.signature)) {
            return true
        }
        val cx = candidate.x.toInt()
        val cy = candidate.y.toInt()
        val isConfirmedLiveState = sourceKind == PreviewSourceKind.VISUAL ||
            isExplicitAccessibilityBox(candidate)
        val isLiveTargetState = if (selectionMode == SelectionMode.DESELECT) {
            candidate.alreadySelected
        } else {
            !candidate.alreadySelected
        }
        if (isConfirmedLiveState && isLiveTargetState) {
            val thresholdPx = 10f * resources.displayMetrics.density
            return tappedBoxRects.any { r ->
                abs(r.centerX() - cx) < thresholdPx && abs(r.centerY() - cy) < thresholdPx
            }
        }
        return tappedBoxRects.any { r ->
            r.contains(cx, cy) || overlapRatio(r, candidate.boxBounds) > 0.48f
        }
    }

    private fun recordTapped(candidate: SelectionCandidate, isUniqueSignature: Boolean) {
        if (isUniqueSignature) {
            tappedUniqueSignatures.add(candidate.signature)
            if (tappedUniqueSignatures.size > 500) {
                val iter = tappedUniqueSignatures.iterator()
                repeat(120) {
                    if (iter.hasNext()) {
                        iter.next()
                        iter.remove()
                    }
                }
            }
        }
        tappedBoxRects.add(Rect(candidate.boxBounds))
        if (tappedBoxRects.size > 140) {
            tappedBoxRects.removeAt(0)
        }
    }

    private fun shiftTappedBoxesUp(deltaY: Int) {
        if (deltaY <= 0) return
        val iter = tappedBoxRects.iterator()
        while (iter.hasNext()) {
            val r = iter.next()
            r.offset(0, -deltaY)
            if (r.bottom <= 20) {
                iter.remove()
            }
        }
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

    /**
     * Zero-fling controlled drag gesture.
     * Uses a 2-stage drag + stationary hold (85ms) so Android's VelocityTracker drops to zero
     * before finger release — eliminating fling overshoot that skips rows in grids and lists!
     */
    private suspend fun performZeroFlingScrollForward(workBounds: Rect): Int {
        val dm = resources.displayMetrics
        val config = ServiceBridge.config.value
        val root = findBestAppRoot()
        val scrollableNode = NodeSelectionEngine.findPrimaryScrollableNode(
            root = root,
            screenWidth = dm.widthPixels,
            screenHeight = dm.heightPixels,
            density = dm.density
        )

        val effectiveBounds = scrollableNode?.let { node ->
            Rect().apply { node.getBoundsInScreen(this) }
        } ?: workBounds

        if (effectiveBounds.height() < (140f * dm.density)) return 0

        val stepFraction = config.scrollStepSize.fraction.coerceIn(0.28f, 0.62f)
        val desiredDistance = (effectiveBounds.height() * stepFraction).roundToInt()
            .coerceIn((160f * dm.density).roundToInt(), (effectiveBounds.height() * 0.66f).roundToInt())

        val startY = (effectiveBounds.bottom - (effectiveBounds.height() * 0.14f))
            .coerceIn(dm.heightPixels * 0.45f, dm.heightPixels * 0.84f)
        val endY = (startY - desiredDistance)
            .coerceAtLeast(max(effectiveBounds.top + (effectiveBounds.height() * 0.08f), dm.heightPixels * 0.14f))
        val actualDistance = (startY - endY).roundToInt()

        // Pick an X coordinate clear of the floating HUD and clear of edge back-gesture zones
        val edgeSafeMargin = 44f * dm.density
        var swipeX = effectiveBounds.exactCenterX()
            .coerceIn(edgeSafeMargin, dm.widthPixels - edgeSafeMargin)
        val overlayRect = hudManager.getOverlayScreenRect()
        if (overlayRect != null &&
            swipeX in (overlayRect.left - 24f)..(overlayRect.right + 24f) &&
            endY <= overlayRect.bottom && startY >= overlayRect.top
        ) {
            val leftOption = overlayRect.left - 36f * dm.density
            val rightOption = overlayRect.right + 36f * dm.density
            swipeX = when {
                rightOption <= dm.widthPixels - edgeSafeMargin -> rightOption
                leftOption >= edgeSafeMargin -> leftOption
                else -> swipeX
            }
        }

        if (actualDistance >= (90f * dm.density).roundToInt()) {
            isDispatchingOwnGesture = true
            val ok = dispatchZeroFlingDrag(swipeX, startY, endY)
            isDispatchingOwnGesture = false
            if (ok) return actualDistance
        }

        // Fallback: native accessibility scroll action
        if (scrollableNode != null) {
            val actionOk = runCatching {
                scrollableNode.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            }.getOrDefault(false)
            if (actionOk) return (effectiveBounds.height() * 0.45f).roundToInt()
        }
        return 0
    }

    private suspend fun dispatchZeroFlingDrag(x: Float, startY: Float, endY: Float): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val movePath = Path().apply {
                moveTo(x, startY)
                lineTo(x, endY)
            }
            val dragStroke = GestureDescription.StrokeDescription(movePath, 0L, 260L, true)
            val dragGesture = GestureDescription.Builder().addStroke(dragStroke).build()
            if (!awaitGesture(dragGesture)) return false

            // Hold motionless at destination for 85ms to zero out VelocityTracker (eliminates fling!)
            val holdPath = Path().apply {
                moveTo(x, endY)
                lineTo(x, endY)
            }
            val holdStroke = dragStroke.continueStroke(holdPath, 0L, 85L, false)
            val holdGesture = GestureDescription.Builder().addStroke(holdStroke).build()
            return awaitGesture(holdGesture)
        } else {
            val slowPath = Path().apply {
                moveTo(x, startY)
                lineTo(x, endY)
            }
            val stroke = GestureDescription.StrokeDescription(slowPath, 0L, 420L)
            return awaitGesture(GestureDescription.Builder().addStroke(stroke).build())
        }
    }

    private suspend fun dispatchTapGesture(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 28L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return awaitGesture(gesture)
    }

    private suspend fun awaitGesture(gesture: GestureDescription): Boolean {
        return suspendCancellableCoroutine { cont ->
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }
    }

    private sealed class ScreenshotAttempt {
        data class Success(val snapshot: FrameSnapshot?) : ScreenshotAttempt()
        data class Failure(val errorCode: Int) : ScreenshotAttempt()
    }

    private suspend fun captureScreenSnapshot(): FrameSnapshot? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val now = SystemClock.uptimeMillis()
        val elapsed = now - lastScreenshotTimestampMs
        if (elapsed in 0..180L) {
            delay(190L - elapsed)
        }
        return when (val first = captureScreenshotApi30()) {
            is ScreenshotAttempt.Success -> first.snapshot
            is ScreenshotAttempt.Failure -> {
                if (first.errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                    delay(150L)
                    (captureScreenshotApi30() as? ScreenshotAttempt.Success)?.snapshot
                } else {
                    null
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun captureScreenshotApi30(): ScreenshotAttempt {
        return suspendCancellableCoroutine { cont ->
            lastScreenshotTimestampMs = SystemClock.uptimeMillis()
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val snapshot = runCatching {
                            val buffer = screenshot.hardwareBuffer
                            val colorSpace = screenshot.colorSpace
                            val hwBitmap = Bitmap.wrapHardwareBuffer(buffer, colorSpace)
                            val swBitmap = hwBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                            hwBitmap?.recycle()
                            buffer.close()
                            if (swBitmap != null) {
                                val s = VisualBoxDetector.createSnapshot(swBitmap, maxWidth = 540)
                                swBitmap.recycle()
                                s
                            } else {
                                null
                            }
                        }.getOrNull()
                        if (cont.isActive) cont.resume(ScreenshotAttempt.Success(snapshot))
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(ScreenshotAttempt.Failure(errorCode))
                    }
                }
            )
        }
    }
}
