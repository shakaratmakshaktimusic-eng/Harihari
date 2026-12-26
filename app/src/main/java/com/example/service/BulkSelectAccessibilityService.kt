package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.data.AutomationPreferencesRepository
import com.example.data.ServiceBridge
import com.example.data.ServiceCommand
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
import kotlin.coroutines.resume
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

    // Tracks tapped items in screen coordinates (shifted on real scroll delta) and stable signatures
    private val tappedRects = mutableListOf<Rect>()
    private val tappedLabeledSignatures = LinkedHashSet<String>()
    private var lastScrollToIndex = -1
    @Volatile
    private var lastObservedScrollDeltaY = 0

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
                tappedRects.clear()
                tappedLabeledSignatures.clear()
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
                tappedRects.clear()
                lastScrollToIndex = -1
            }
        }

        if (!status.isSelecting || isDispatchingOwnGesture) return
        if (config.scrollMode != ScrollMode.FOLLOW_SCROLL) return

        // In Manual (Follow Scroll) mode, ONLY react to actual scroll events
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            val deltaY = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                event.scrollDeltaY
            } else {
                0
            }
            if (deltaY > 0) {
                shiftTappedRectsUp(deltaY)
            } else if (deltaY < 0) {
                tappedRects.clear()
            } else {
                val toIdx = event.toIndex
                if (lastScrollToIndex in 1 until toIdx) {
                    val approxRowShift = (resources.displayMetrics.density * 140f).roundToInt()
                    shiftTappedRectsUp(approxRowShift)
                }
                lastScrollToIndex = toIdx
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

    /**
     * Resolves the best active foreground application window, skipping our own overlay,
     * system bars, and the soft keyboard (IME). Falls back to rootInActiveWindow.
     */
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
        tappedRects.clear()
        tappedLabeledSignatures.clear()
        lastScrollToIndex = -1
        lastObservedScrollDeltaY = 0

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
        tappedRects.clear()
        tappedLabeledSignatures.clear()
        lastScrollToIndex = -1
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
        tappedRects.clear()
        tappedLabeledSignatures.clear()
        serviceScope.launch { preferencesRepo.saveConfig(updated) }
        ServiceBridge.updateSession {
            it.copy(matchedProfileName = next.name, statusMessage = "Profile: ${next.name}")
        }
    }

    private fun previewDetectedTargets() {
        val root = findBestAppRoot()
        if (root == null) {
            ServiceBridge.updateSession { it.copy(statusMessage = "Open an app screen first") }
            return
        }
        val config = ServiceBridge.config.value
        val pkg = runCatching { root.packageName?.toString().orEmpty() }.getOrDefault("")
        val profile = ServiceBridge.activeProfile(pkg)
        val dm = resources.displayMetrics

        val discovery = NodeSelectionEngine.discover(
            root = root,
            profile = profile,
            screenWidth = dm.widthPixels,
            screenHeight = dm.heightPixels,
            density = dm.density,
            overlayRect = hudManager.getOverlayScreenRect(),
            skipAlreadySelected = true,
            selectionMode = config.selectionMode,
            strictBoxOnly = config.strictBoxOnly,
            pauseOnModalDialog = config.pauseOnModalDialog,
            ownPackageName = packageName
        )

        if (discovery.isBlockingDialog) {
            ServiceBridge.updateSession {
                it.copy(
                    detectedBoxCount = 0,
                    matchedProfileName = profile.name,
                    diagnostics = discovery.diagnostics,
                    statusMessage = discovery.blockingReason.ifBlank { "Close popup dialog first" }
                )
            }
            return
        }

        val targets = discovery.candidates.mapIndexed { idx, c ->
            PreviewTarget(
                boxBounds = c.boxBounds,
                tapX = c.x,
                tapY = c.y,
                index = idx + 1,
                label = c.sourceLabel
            )
        }
        hudManager.showPreviewTargets(
            targets = targets,
            isDeselectMode = config.selectionMode == SelectionMode.DESELECT
        )
        ServiceBridge.updateSession {
            it.copy(
                activePackageName = pkg.ifBlank { it.activePackageName },
                matchedProfileName = profile.name,
                detectedBoxCount = targets.size,
                diagnostics = discovery.diagnostics,
                statusMessage = if (targets.isEmpty()) {
                    "No boxes found — tap Select first"
                } else {
                    "Found ${targets.size} (${discovery.diagnostics.usedStrategy})"
                }
            )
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
            delay(settleMs.coerceIn(220L, 1200L))
            if (ServiceBridge.sessionStatus.value.isSelecting &&
                ServiceBridge.config.value.scrollMode == ScrollMode.FOLLOW_SCROLL
            ) {
                sweepCurrentViewport()
            }
        }
    }

    private suspend fun runAutoScrollLoop() {
        var emptyRounds = 0
        while (ServiceBridge.sessionStatus.value.isSelecting &&
            ServiceBridge.config.value.scrollMode == ScrollMode.AUTO_SCROLL
        ) {
            val outcome = sweepCurrentViewport()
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

            if (outcome.totalCandidatesFound == 0 && outcome.tappedCount == 0) {
                emptyRounds++
                if (emptyRounds >= 3) {
                    pauseSelecting("No more boxes found")
                    break
                }
            }

            lastObservedScrollDeltaY = 0
            val swipeDistancePx = performSmoothScrollForward()
            delay(ServiceBridge.config.value.scrollSettleMs.coerceIn(280L, 1400L))

            if (swipeDistancePx <= 0 && outcome.tappedCount == 0) {
                emptyRounds++
            } else if (outcome.tappedCount > 0) {
                emptyRounds = 0
            } else {
                emptyRounds++
            }

            if (emptyRounds >= 3) {
                pauseSelecting("Done! Reached end of list")
                break
            }

            // Prefer the actual OS-reported scroll delta; fall back to conservative estimate
            val actualShift = lastObservedScrollDeltaY
            if (actualShift > 0) {
                shiftTappedRectsUp(actualShift)
            } else if (swipeDistancePx > 0) {
                shiftTappedRectsUp((swipeDistancePx * 0.82f).roundToInt())
            }
        }
    }

    private data class SweepOutcome(
        val tappedCount: Int,
        val totalCandidatesFound: Int,
        val blockedByDialog: Boolean,
        val blockReason: String = "",
        val unexpectedScreenChange: Boolean = false
    )

    private suspend fun sweepCurrentViewport(): SweepOutcome {
        val root = findBestAppRoot() ?: return SweepOutcome(0, 0, false)
        val dm = resources.displayMetrics
        val config = ServiceBridge.config.value
        val startPkg = runCatching { root.packageName?.toString().orEmpty() }.getOrDefault("")
        val profile = ServiceBridge.activeProfile(startPkg)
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

        ServiceBridge.updateSession {
            it.copy(
                activePackageName = startPkg.ifBlank { it.activePackageName },
                matchedProfileName = profile.name,
                detectedBoxCount = discovery.detectedCount,
                diagnostics = discovery.diagnostics
            )
        }

        if (discovery.isBlockingDialog) {
            return SweepOutcome(0, 0, blockedByDialog = true, blockReason = discovery.blockingReason)
        }

        val candidates = discovery.candidates
        var tappedCount = 0

        for (candidate in candidates) {
            if (!ServiceBridge.sessionStatus.value.isSelecting) break

            val latestConfig = ServiceBridge.config.value
            val currentSelected = ServiceBridge.sessionStatus.value.selectedInSession
            if (latestConfig.targetCount > 0 && currentSelected >= latestConfig.targetCount) {
                pauseSelecting("Done! $currentSelected / ${latestConfig.targetCount}")
                break
            }

            if (wasAlreadyTapped(candidate)) continue

            // Guard against app switch mid-sweep
            val liveRoot = findBestAppRoot()
            val livePkg = runCatching { liveRoot?.packageName?.toString().orEmpty() }.getOrDefault("")
            if (startPkg.isNotEmpty() && livePkg.isNotEmpty() && livePkg != startPkg && livePkg != packageName) {
                return SweepOutcome(tappedCount, candidates.size, false, unexpectedScreenChange = true)
            }

            // Re-check live state before tapping so we never toggle an already-selected box off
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
                    recordTapped(candidate)
                    continue
                }
            }

            isDispatchingOwnGesture = true
            val tapDispatched = performCandidateTap(candidate, latestConfig.verifyTapState)
            isDispatchingOwnGesture = false

            if (tapDispatched) {
                recordTapped(candidate)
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

            delay(latestConfig.tapDelayMs.coerceIn(70L, 800L))
        }

        return SweepOutcome(
            tappedCount = tappedCount,
            totalCandidatesFound = candidates.size,
            blockedByDialog = false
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
                delay(45L)
                val nowSelected = runCatching {
                    stateNode.refresh()
                    NodeSelectionEngine.isNodeOrDescendantSelected(stateNode, depth = 1)
                }.getOrDefault(!candidate.alreadySelected)
                if (nowSelected != candidate.alreadySelected) {
                    return true
                }
                // ACTION_CLICK returned true without toggling — fall back to precise screen tap!
            }
        }
        return dispatchTapGesture(candidate.x, candidate.y)
    }

    private fun wasAlreadyTapped(candidate: SelectionCandidate): Boolean {
        val isNamed = !candidate.signature.contains("|pos_")
        if (isNamed && tappedLabeledSignatures.contains(candidate.signature)) {
            return true
        }
        val cx = candidate.x.toInt()
        val cy = candidate.y.toInt()
        return tappedRects.any { r ->
            r.contains(cx, cy) || overlapRatio(r, candidate.boxBounds) > 0.48f
        }
    }

    private fun recordTapped(candidate: SelectionCandidate) {
        if (!candidate.signature.contains("|pos_")) {
            tappedLabeledSignatures.add(candidate.signature)
            if (tappedLabeledSignatures.size > 400) {
                val iter = tappedLabeledSignatures.iterator()
                repeat(100) {
                    if (iter.hasNext()) {
                        iter.next()
                        iter.remove()
                    }
                }
            }
        }
        tappedRects.add(Rect(candidate.boxBounds))
        if (tappedRects.size > 100) {
            tappedRects.removeAt(0)
        }
    }

    private fun shiftTappedRectsUp(deltaY: Int) {
        if (deltaY <= 0) return
        val iter = tappedRects.iterator()
        while (iter.hasNext()) {
            val r = iter.next()
            r.offset(0, -deltaY)
            if (r.bottom <= 40) {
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

    private suspend fun performSmoothScrollForward(): Int {
        val dm = resources.displayMetrics
        val root = findBestAppRoot()
        val scrollableNode = NodeSelectionEngine.findPrimaryScrollableNode(
            root = root,
            screenWidth = dm.widthPixels,
            screenHeight = dm.heightPixels,
            density = dm.density
        ) ?: return 0

        val scrollBounds = Rect().apply { scrollableNode.getBoundsInScreen(this) }
        val x = scrollBounds.exactCenterX()
        val startY = (scrollBounds.bottom - scrollBounds.height() * 0.22f)
            .coerceIn(dm.heightPixels * 0.48f, dm.heightPixels * 0.82f)
        val endY = (scrollBounds.top + scrollBounds.height() * 0.20f)
            .coerceIn(dm.heightPixels * 0.16f, startY - 140f)
        val distance = (startY - endY).roundToInt().coerceAtLeast(0)

        if (distance >= 100) {
            isDispatchingOwnGesture = true
            val swipeOk = dispatchSwipeGesture(x, startY, x, endY, durationMs = 390L)
            isDispatchingOwnGesture = false
            if (swipeOk) return distance
        }

        // Fallback: native accessibility scroll action for RecyclerView / LazyColumn / WebView
        val actionOk = runCatching {
            scrollableNode.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        }.getOrDefault(false)
        return if (actionOk) (scrollBounds.height() * 0.55f).roundToInt() else 0
    }

    private suspend fun dispatchTapGesture(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 42L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return awaitGesture(gesture)
    }

    private suspend fun dispatchSwipeGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): Boolean {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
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
}
