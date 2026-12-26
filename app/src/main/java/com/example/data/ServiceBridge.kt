package com.example.data

import com.example.model.AutomationConfig
import com.example.model.BuiltInProfiles
import com.example.model.PlatformProfile
import com.example.model.ScrollMode
import com.example.model.SelectionMode
import com.example.model.SessionStatus
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

sealed interface ServiceCommand {
    data object ShowOverlay : ServiceCommand
    data object HideOverlay : ServiceCommand
    data object StartSelecting : ServiceCommand
    data object PauseSelecting : ServiceCommand
    data object ResetSession : ServiceCommand
    data object PreviewTargets : ServiceCommand
    data object CycleProfile : ServiceCommand
}

object ServiceBridge {
    private val _sessionStatus = MutableStateFlow(SessionStatus())
    val sessionStatus: StateFlow<SessionStatus> = _sessionStatus.asStateFlow()

    private val _config = MutableStateFlow(AutomationConfig())
    val config: StateFlow<AutomationConfig> = _config.asStateFlow()

    private val _profiles = MutableStateFlow(BuiltInProfiles.defaults)
    val profiles: StateFlow<List<PlatformProfile>> = _profiles.asStateFlow()

    private val _commands = MutableSharedFlow<ServiceCommand>(extraBufferCapacity = 16)
    val commands: SharedFlow<ServiceCommand> = _commands.asSharedFlow()

    fun activeProfile(activePackageName: String = _sessionStatus.value.activePackageName): PlatformProfile {
        val currentConfig = _config.value
        val allProfiles = _profiles.value
        val selected = allProfiles.firstOrNull { it.id == currentConfig.activeProfileId }
            ?: allProfiles.first()

        // If Auto-Match is enabled and the user is on the universal profile, prefer a custom
        // profile whose packageHint explicitly matches the foreground app.
        if (currentConfig.autoMatchProfileByApp &&
            activePackageName.isNotBlank() &&
            selected.id == "universal_smart"
        ) {
            val customMatch = allProfiles.firstOrNull {
                !it.isBuiltIn &&
                    it.packageHint.isNotBlank() &&
                    activePackageName.equals(it.packageHint.trim(), ignoreCase = true)
            }
            if (customMatch != null) return customMatch
        }
        return selected
    }

    fun updateConfig(newConfig: AutomationConfig) {
        _config.value = newConfig
    }

    fun updateProfiles(newProfiles: List<PlatformProfile>) {
        _profiles.value = newProfiles
    }

    fun updateSession(transform: (SessionStatus) -> SessionStatus) {
        _sessionStatus.update(transform)
    }

    fun sendCommand(command: ServiceCommand) {
        _commands.tryEmit(command)
    }

    fun toggleScrollMode() {
        val next = if (_config.value.scrollMode == ScrollMode.AUTO_SCROLL) {
            ScrollMode.FOLLOW_SCROLL
        } else {
            ScrollMode.AUTO_SCROLL
        }
        _config.value = _config.value.copy(scrollMode = next)
    }

    fun toggleSelectionMode() {
        val next = if (_config.value.selectionMode == SelectionMode.SELECT) {
            SelectionMode.DESELECT
        } else {
            SelectionMode.SELECT
        }
        _config.value = _config.value.copy(selectionMode = next)
    }
}
