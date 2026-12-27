package com.example.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AutomationPreferencesRepository
import com.example.data.ServiceBridge
import com.example.data.ServiceCommand
import com.example.model.AutomationConfig
import com.example.model.DetectionStrategy
import com.example.model.PlatformProfile
import com.example.model.ScrollMode
import com.example.model.ScrollStepSize
import com.example.model.SelectionMode
import com.example.model.SessionStatus
import com.example.model.TapAnchor
import com.example.service.BulkSelectAccessibilityService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class SandboxReelItem(
    val id: Int,
    val title: String,
    val views: String,
    val duration: String,
    val paletteIndex: Int,
    val isSelected: Boolean = false
)

data class SandboxHistoryItem(
    val id: Int,
    val creator: String,
    val caption: String,
    val watchedAgo: String,
    val duration: String,
    val paletteIndex: Int,
    val isSelected: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = AutomationPreferencesRepository(application)

    val config: StateFlow<AutomationConfig> = repo.configFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ServiceBridge.config.value)

    val profiles: StateFlow<List<PlatformProfile>> = repo.profilesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ServiceBridge.profiles.value)

    val sessionStatus: StateFlow<SessionStatus> = ServiceBridge.sessionStatus

    private val _isAccessibilityEnabledInSystem = MutableStateFlow(false)
    val isAccessibilityEnabledInSystem: StateFlow<Boolean> = _isAccessibilityEnabledInSystem.asStateFlow()

    private val _sandboxReels = MutableStateFlow(generateSampleReels())
    val sandboxReels: StateFlow<List<SandboxReelItem>> = _sandboxReels.asStateFlow()

    private val _sandboxHistory = MutableStateFlow(generateSampleHistory())
    val sandboxHistory: StateFlow<List<SandboxHistoryItem>> = _sandboxHistory.asStateFlow()

    private val _isDemoSweeping = MutableStateFlow(false)
    val isDemoSweeping: StateFlow<Boolean> = _isDemoSweeping.asStateFlow()

    private var demoSweepJob: Job? = null

    init {
        viewModelScope.launch {
            repo.configFlow.collect { ServiceBridge.updateConfig(it) }
        }
        viewModelScope.launch {
            repo.profilesFlow.collect { ServiceBridge.updateProfiles(it) }
        }
        viewModelScope.launch {
            repo.lifetimeSelectedFlow.collect { total ->
                ServiceBridge.updateSession { it.copy(totalLifetimeSelected = total) }
            }
        }
        refreshAccessibilityState()
    }

    fun refreshAccessibilityState() {
        val ctx = getApplication<Application>()
        val enabled = isServiceEnabledInSystem(ctx)
        _isAccessibilityEnabledInSystem.value = enabled
        if (enabled && !ServiceBridge.sessionStatus.value.isServiceConnected) {
            ServiceBridge.updateSession { it.copy(isServiceConnected = true) }
        } else if (!enabled && ServiceBridge.sessionStatus.value.isServiceConnected) {
            ServiceBridge.updateSession {
                it.copy(isServiceConnected = false, isOverlayVisible = false, isSelecting = false)
            }
        }
    }

    fun updateTargetCount(targetCount: Int) {
        val clamped = targetCount.coerceAtLeast(0)
        val updated = ServiceBridge.config.value.copy(targetCount = clamped)
        ServiceBridge.updateConfig(updated)
        viewModelScope.launch { repo.saveConfig(updated) }
    }

    fun updateScrollMode(mode: ScrollMode) {
        val updated = ServiceBridge.config.value.copy(scrollMode = mode)
        ServiceBridge.updateConfig(updated)
        viewModelScope.launch { repo.saveConfig(updated) }
    }

    fun updateScrollStepSize(step: ScrollStepSize) {
        val updated = ServiceBridge.config.value.copy(scrollStepSize = step)
        ServiceBridge.updateConfig(updated)
        viewModelScope.launch { repo.saveConfig(updated) }
    }

    fun updateSelectionMode(mode: SelectionMode) {
        val updated = ServiceBridge.config.value.copy(selectionMode = mode)
        ServiceBridge.updateConfig(updated)
        viewModelScope.launch { repo.saveConfig(updated) }
    }

    fun updateTimings(tapDelayMs: Long, scrollSettleMs: Long) {
        val updated = ServiceBridge.config.value.copy(
            tapDelayMs = tapDelayMs.coerceIn(70L, 600L),
            scrollSettleMs = scrollSettleMs.coerceIn(200L, 1000L)
        )
        ServiceBridge.updateConfig(updated)
        viewModelScope.launch { repo.saveConfig(updated) }
    }

    fun updateShowTapIndicators(show: Boolean) {
        val updated = ServiceBridge.config.value.copy(showTapIndicators = show)
        ServiceBridge.updateConfig(updated)
        viewModelScope.launch { repo.saveConfig(updated) }
    }

    fun updateStrictBoxOnly(enabled: Boolean) {
        val updated = ServiceBridge.config.value.copy(strictBoxOnly = enabled)
        ServiceBridge.updateConfig(updated)
        viewModelScope.launch { repo.saveConfig(updated) }
    }

    fun updateUseVisualDetection(enabled: Boolean) {
        val updated = ServiceBridge.config.value.copy(useVisualDetection = enabled)
        ServiceBridge.updateConfig(updated)
        viewModelScope.launch { repo.saveConfig(updated) }
    }

    fun updatePauseOnModalDialog(enabled: Boolean) {
        val updated = ServiceBridge.config.value.copy(pauseOnModalDialog = enabled)
        ServiceBridge.updateConfig(updated)
        viewModelScope.launch { repo.saveConfig(updated) }
    }

    fun updateVerifyTapState(enabled: Boolean) {
        val updated = ServiceBridge.config.value.copy(verifyTapState = enabled)
        ServiceBridge.updateConfig(updated)
        viewModelScope.launch { repo.saveConfig(updated) }
    }

    fun updateAutoMatchProfile(enabled: Boolean) {
        val updated = ServiceBridge.config.value.copy(autoMatchProfileByApp = enabled)
        ServiceBridge.updateConfig(updated)
        viewModelScope.launch { repo.saveConfig(updated) }
    }

    fun selectProfile(profileId: String) {
        val updated = ServiceBridge.config.value.copy(activeProfileId = profileId)
        ServiceBridge.updateConfig(updated)
        viewModelScope.launch { repo.saveConfig(updated) }
    }

    fun addCustomProfile(
        name: String,
        subtitle: String,
        packageHint: String,
        strategy: DetectionStrategy,
        columns: Int,
        tapAnchor: TapAnchor
    ) {
        val safeColumns = columns.coerceIn(0, 5)
        val colLabel = if (safeColumns == 0) "Auto cols" else "$safeColumns col"
        val newProfile = PlatformProfile(
            id = "custom_${UUID.randomUUID().toString().take(8)}",
            name = name.trim().ifEmpty { "Custom Profile" },
            subtitle = subtitle.trim().ifEmpty { "${strategy.label} • $colLabel • ${tapAnchor.shortLabel}" },
            packageHint = packageHint.trim(),
            strategy = strategy,
            columns = safeColumns,
            tapAnchor = tapAnchor,
            isBuiltIn = false,
            accentColorHex = 0xFF3B82F6
        )
        val updatedList = profiles.value + newProfile
        ServiceBridge.updateProfiles(updatedList)
        val updatedConfig = ServiceBridge.config.value.copy(activeProfileId = newProfile.id)
        ServiceBridge.updateConfig(updatedConfig)
        viewModelScope.launch {
            repo.saveCustomProfiles(updatedList)
            repo.saveConfig(updatedConfig)
        }
    }

    fun deleteCustomProfile(profileId: String) {
        val updatedList = profiles.value.filterNot { it.id == profileId && !it.isBuiltIn }
        ServiceBridge.updateProfiles(updatedList)
        if (ServiceBridge.config.value.activeProfileId == profileId) {
            val fallback = updatedList.firstOrNull()?.id ?: "universal_smart"
            val updatedConfig = ServiceBridge.config.value.copy(activeProfileId = fallback)
            ServiceBridge.updateConfig(updatedConfig)
            viewModelScope.launch { repo.saveConfig(updatedConfig) }
        }
        viewModelScope.launch { repo.saveCustomProfiles(updatedList) }
    }

    fun toggleOverlay() {
        if (sessionStatus.value.isOverlayVisible) {
            ServiceBridge.sendCommand(ServiceCommand.HideOverlay)
        } else {
            ServiceBridge.sendCommand(ServiceCommand.ShowOverlay)
        }
    }

    fun launchOverlay() {
        ServiceBridge.sendCommand(ServiceCommand.ShowOverlay)
    }

    fun toggleSelecting() {
        if (sessionStatus.value.isSelecting) {
            ServiceBridge.sendCommand(ServiceCommand.PauseSelecting)
        } else {
            ServiceBridge.sendCommand(ServiceCommand.StartSelecting)
        }
    }

    fun previewTargets() {
        ServiceBridge.sendCommand(ServiceCommand.PreviewTargets)
    }

    fun resetSession() {
        ServiceBridge.sendCommand(ServiceCommand.ResetSession)
    }

    // Sandbox interactions
    fun toggleSandboxReel(id: Int) {
        _sandboxReels.update { list ->
            list.map { if (it.id == id) it.copy(isSelected = !it.isSelected) else it }
        }
    }

    fun toggleSandboxHistory(id: Int) {
        _sandboxHistory.update { list ->
            list.map { if (it.id == id) it.copy(isSelected = !it.isSelected) else it }
        }
    }

    fun clearSandboxSelections() {
        demoSweepJob?.cancel()
        _isDemoSweeping.value = false
        _sandboxReels.update { list -> list.map { it.copy(isSelected = false) } }
        _sandboxHistory.update { list -> list.map { it.copy(isSelected = false) } }
    }

    fun toggleLocalDemoSweep(isReelsTab: Boolean, visibleRange: IntRange) {
        if (_isDemoSweeping.value) {
            demoSweepJob?.cancel()
            _isDemoSweeping.value = false
            return
        }
        demoSweepJob?.cancel()
        _isDemoSweeping.value = true
        demoSweepJob = viewModelScope.launch {
            val targetLimit = config.value.targetCount
            val delayMs = config.value.tapDelayMs.coerceIn(70L, 450L)

            if (isReelsTab) {
                var selectedCount = _sandboxReels.value.count { it.isSelected }
                val candidates = _sandboxReels.value.filter { !it.isSelected }
                val ordered = candidates.filter { it.id in visibleRange } +
                    candidates.filter { it.id !in visibleRange }
                for (item in ordered) {
                    if (!_isDemoSweeping.value) break
                    if (targetLimit > 0 && selectedCount >= targetLimit) break
                    _sandboxReels.update { list ->
                        list.map { if (it.id == item.id) it.copy(isSelected = true) else it }
                    }
                    selectedCount++
                    delay(delayMs)
                }
            } else {
                var selectedCount = _sandboxHistory.value.count { it.isSelected }
                val candidates = _sandboxHistory.value.filter { !it.isSelected }
                val ordered = candidates.filter { it.id in visibleRange } +
                    candidates.filter { it.id !in visibleRange }
                for (item in ordered) {
                    if (!_isDemoSweeping.value) break
                    if (targetLimit > 0 && selectedCount >= targetLimit) break
                    _sandboxHistory.update { list ->
                        list.map { if (it.id == item.id) it.copy(isSelected = true) else it }
                    }
                    selectedCount++
                    delay(delayMs)
                }
            }
            _isDemoSweeping.value = false
        }
    }

    private fun isServiceEnabledInSystem(context: Context): Boolean {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        val expectedComponent = ComponentName(context, BulkSelectAccessibilityService::class.java)
        val running = am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .orEmpty()
        if (running.any {
                it.resolveInfo?.serviceInfo?.let { si ->
                    si.packageName == context.packageName &&
                        si.name == BulkSelectAccessibilityService::class.java.name
                } == true
            }
        ) {
            return true
        }
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        val flat = expectedComponent.flattenToString()
        val shortFlat = expectedComponent.flattenToShortString()
        return enabledServices.split(':').any { it.equals(flat, ignoreCase = true) || it.equals(shortFlat, ignoreCase = true) }
    }

    private fun generateSampleReels(): List<SandboxReelItem> {
        val topics = listOf(
            "Sunset Rooftop", "Espresso Pour", "Night Ride", "Synth Jam",
            "Minimal Desk", "Mountain Trail", "Street Ramen", "Lo-fi Beats",
            "Design Tip", "Skate Line", "Pixel Art", "City Rain",
            "Ocean Swell", "Book Club", "Film Roll"
        )
        return (1..45).map { idx ->
            SandboxReelItem(
                id = idx,
                title = "${topics[(idx - 1) % topics.size]} #$idx",
                views = "${(12 + idx * 7) % 98 + 4}.${idx % 9}K",
                duration = "0:${(14 + idx * 3) % 45 + 10}",
                paletteIndex = idx % 6,
                isSelected = false
            )
        }
    }

    private fun generateSampleHistory(): List<SandboxHistoryItem> {
        val creators = listOf(
            "@studio.minimal", "@neon.frames", "@craft.motion", "@daily.loops",
            "@urban.lens", "@sound.lab", "@pixel.foundry", "@trail.notes"
        )
        val captions = listOf(
            "Quick workflow shortcut for clean edits",
            "Weekend highlight reel from Tokyo",
            "How to calibrate color grading in 30s",
            "Late night ambient synth session",
            "Behind the scenes: lighting setup",
            "Top 5 typography pairings this month"
        )
        return (1..40).map { idx ->
            SandboxHistoryItem(
                id = idx,
                creator = creators[(idx - 1) % creators.size],
                caption = "${captions[(idx - 1) % captions.size]} (#$idx)",
                watchedAgo = "${idx}h ago",
                duration = "0:${(12 + idx * 5) % 47 + 11}",
                paletteIndex = idx % 6,
                isSelected = false
            )
        }
    }
}
