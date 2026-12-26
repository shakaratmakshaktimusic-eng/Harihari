package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.os.Build
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.data.AutomationPreferencesRepository
import com.example.data.ServiceBridge
import com.example.data.ServiceCommand
import com.example.model.ScrollMode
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

    // Tracks tapped items in screen coordinates (shifted on scroll) and named signatures
    private val tappedRects = mutableListOf<Rect>()
    private val tappedLabeledSignatures = LinkedHashSet<String>()
    private var lastScrollToIndex = -1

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
            onCycleTarget = { cycleTargetLimit() },
            onPreviewTargets = { previewDetectedTargets() },
            onCloseOverlay = { hideOverlay() }
        )

        ServiceBridge.updateSession {
            it.copy(isServiceConnected = true, statusMessage = "Tap ⌖ Boxes to preview")
        }

        serviceScope.launch {
            preferencesRepo.configFlow.collectLatest { cfg ->
                ServiceBridge.updateConfig(cfg)
                if (hudManager.isAttached()) {
                    hudManager.update(ServiceBridge.sessionStatus.value, cfg)
                }
            }
        }
        serviceScope.launch {
            preferencesRepo.profilesFlow.collectLatest { list ->
                ServiceBridge.updateProfiles(list)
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
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isNotEmpty() && pkg != packageName) {
            if (ServiceBridge.sessionStatus.value.activePackageName != pkg) {
                ServiceBridge.updateSession { it.copy(activePackageName = pkg) }
            }
        }

        val status = ServiceBridge.sessionStatus.value
        val config = ServiceBridge.config.value

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // If user navigated to a different app or a dialog appeared, clear stale screen coordinates
            if (pkg != packageName) {
                tappedRects.clear()
                lastScrollToIndex = -1
            }
        }

        if (!status.isSelecting || isDispatchingOwnGesture) return
        if (config.scrollMode != ScrollMode.FOLLOW_SCROLL) return

        // In Manual (Follow Scroll) mode, ONLY react to actual scroll events — never random UI text updates!
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            val deltaY = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                event.scrollDeltaY
            } else {
                0
            }
            if (deltaY > 0) {
                shiftTappedRectsUp(deltaY)
            } else if (deltaY < 0) {
                // Scrolled back up: allow fresh detection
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

    private fun showOverlay() {
        hudManager.show(ServiceBridge.sessionStatus.value, ServiceBridge.config.value)
        ServiceBridge.updateSession {
            it.copy(isOverlayVisible = true, statusMessage = "Tap ⌖ Boxes to preview")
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

        ServiceBridge.updateSession {
            it.copy(
                isSelecting = true,
                statusMessage = if (config.scrollMode == ScrollMode.AUTO_SCROLL) {
                    "Auto-selecting..."
                } else {
                    "Scroll down to select"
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

    private fun previewDetectedTargets() {
        val root = rootInActiveWindow ?: return
        val dm = resources.displayMetrics
        val discovery = NodeSelectionEngine.discover(
            root = root,
            profile = ServiceBridge.activeProfile(),
            screenWidth = dm.widthPixels,
            screenHeight = dm.heightPixels,
            density = dm.density,
            overlayRect = hudManager.getOverlayScreenRect(),
            skipAlreadySelected = true
        )
        if (discovery.isBlockingDialog) {
            ServiceBridge.updateSession { it.copy(statusMessage = "Close popup dialog first") }
            return
        }
        val pts = discovery.candidates.map { PointF(it.x, it.y) }
        hudManager.showPreviewTargets(pts)
        ServiceBridge.updateSession {
            it.copy(
                statusMessage = if (pts.isEmpty()) {
                    "No boxes found — tap Select first"
                } else {
                    "Found ${pts.size} selection boxes"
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
                pauseSelecting("Paused: popup open")
                break
            }
            if (!ServiceBridge.sessionStatus.value.isSelecting) break

            val target = ServiceBridge.config.value.targetCount
            val selected = ServiceBridge.sessionStatus.value.selectedInSession
            if (target > 0 && selected >= target) {
                pauseSelecting("Done! Selected $selected/$target")
                break
            }

            if (outcome.totalCandidatesFound == 0) {
                emptyRounds++
                if (emptyRounds >= 2) {
                    pauseSelecting("No selection boxes found")
                    break
                }
            }

            val swipeDistancePx = performSmoothScrollForward()
            if (swipeDistancePx <= 0 && outcome.tappedCount == 0) {
                emptyRounds++
            } else if (outcome.tappedCount > 0) {
                emptyRounds = 0
            } else {
                emptyRounds++
            }

            if (emptyRounds >= 3) {
                pauseSelecting("Done! Reached end of feed")
                break
            }

            if (swipeDistancePx > 0) {
                // Shift tracked rects upward by ~85% of the swipe distance so overlap rows aren't re-tapped
                shiftTappedRectsUp((swipeDistancePx * 0.85f).roundToInt())
            }
            delay(ServiceBridge.config.value.scrollSettleMs.coerceIn(300L, 1400L))
        }
    }

    private data class SweepOutcome(
        val tappedCount: Int,
        val totalCandidatesFound: Int,
        val blockedByDialog: Boolean
    )

    private suspend fun sweepCurrentViewport(): SweepOutcome {
        val root = rootInActiveWindow ?: return SweepOutcome(0, 0, false)
        val dm = resources.displayMetrics
        val profile = ServiceBridge.activeProfile()
        val overlayRect = hudManager.getOverlayScreenRect()

        val discovery = NodeSelectionEngine.discover(
            root = root,
            profile = profile,
            screenWidth = dm.widthPixels,
            screenHeight = dm.heightPixels,
            density = dm.density,
            overlayRect = overlayRect,
            skipAlreadySelected = true
        )

        if (discovery.isBlockingDialog) {
            return SweepOutcome(0, 0, blockedByDialog = true)
        }

        val candidates = discovery.candidates
        var tappedCount = 0

        for (candidate in candidates) {
            if (!ServiceBridge.sessionStatus.value.isSelecting) break

            val latestConfig = ServiceBridge.config.value
            val currentSelected = ServiceBridge.sessionStatus.value.selectedInSession
            if (latestConfig.targetCount > 0 && currentSelected >= latestConfig.targetCount) {
                pauseSelecting("Done! Selected $currentSelected/${latestConfig.targetCount}")
                break
            }

            if (wasAlreadyTapped(candidate)) {
                continue
            }

            // Re-verify popup didn't just appear mid-sweep
            val liveRoot = rootInActiveWindow
            if (liveRoot != null) {
                val node = candidate.node
                if (node != null && runCatching {
                        node.refresh()
                        NodeSelectionEngine.isNodeOrDescendantSelected(node)
                    }.getOrDefault(false)
                ) {
                    recordTapped(candidate)
                    continue
                }
            }

            isDispatchingOwnGesture = true
            val success = if (candidate.isCheckableNode && candidate.node != null) {
                val clicked = runCatching {
                    candidate.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }.getOrDefault(false)
                if (clicked) true else dispatchTapGesture(candidate.x, candidate.y)
            } else {
                dispatchTapGesture(candidate.x, candidate.y)
            }
            isDispatchingOwnGesture = false

            if (success) {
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
                    it.copy(
                        selectedInSession = it.selectedInSession + 1,
                        totalLifetimeSelected = it.totalLifetimeSelected + 1,
                        statusMessage = "Selected ${it.selectedInSession + 1}" +
                            if (latestConfig.targetCount > 0) " / ${latestConfig.targetCount}" else ""
                    )
                }
                preferencesRepo.incrementLifetimeSelected(1)
            }

            delay(latestConfig.tapDelayMs.coerceIn(80L, 800L))
        }

        return SweepOutcome(
            tappedCount = tappedCount,
            totalCandidatesFound = candidates.size,
            blockedByDialog = false
        )
    }

    private fun wasAlreadyTapped(candidate: SelectionCandidate): Boolean {
        val isNamed = !candidate.signature.contains("|pos_")
        if (isNamed && tappedLabeledSignatures.contains(candidate.signature)) {
            return true
        }
        val cx = candidate.x.toInt()
        val cy = candidate.y.toInt()
        return tappedRects.any { r ->
            r.contains(cx, cy) || overlapRatio(r, candidate.bounds) > 0.42f
        }
    }

    private fun recordTapped(candidate: SelectionCandidate) {
        if (!candidate.signature.contains("|pos_")) {
            tappedLabeledSignatures.add(candidate.signature)
            if (tappedLabeledSignatures.size > 300) {
                val iter = tappedLabeledSignatures.iterator()
                repeat(80) {
                    if (iter.hasNext()) {
                        iter.next()
                        iter.remove()
                    }
                }
            }
        }
        tappedRects.add(Rect(candidate.bounds))
        if (tappedRects.size > 80) {
            tappedRects.removeAt(0)
        }
    }

    private fun shiftTappedRectsUp(deltaY: Int) {
        if (deltaY <= 0) return
        val iter = tappedRects.iterator()
        while (iter.hasNext()) {
            val r = iter.next()
            r.offset(0, -deltaY)
            if (r.bottom <= 60) {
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
        val root = rootInActiveWindow
        val scrollBounds = NodeSelectionEngine.findPrimaryScrollableBounds(
            root = root,
            screenWidth = dm.widthPixels,
            screenHeight = dm.heightPixels
        ) ?: return 0

        val x = scrollBounds.exactCenterX()
        val startY = (scrollBounds.bottom - scrollBounds.height() * 0.20f)
            .coerceIn(dm.heightPixels * 0.48f, dm.heightPixels * 0.84f)
        val endY = (scrollBounds.top + scrollBounds.height() * 0.20f)
            .coerceIn(dm.heightPixels * 0.16f, startY - 140f)
        val distance = (startY - endY).roundToInt().coerceAtLeast(0)
        if (distance < 100) return 0

        isDispatchingOwnGesture = true
        val result = dispatchSwipeGesture(x, startY, x, endY, durationMs = 420L)
        isDispatchingOwnGesture = false

        return if (result) distance else 0
    }

    private suspend fun dispatchTapGesture(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 40L)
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
