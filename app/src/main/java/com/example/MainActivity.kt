package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.MainViewModel
import com.example.ui.screens.AutomateScreen
import com.example.ui.screens.SandboxScreen
import com.example.ui.theme.TapSweepTheme

private enum class AppDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    HOME(
        route = "home",
        labelRes = R.string.nav_home,
        selectedIcon = Icons.Filled.Bolt,
        unselectedIcon = Icons.Outlined.Bolt,
        testTag = "nav_home"
    ),
    PRACTICE(
        route = "practice",
        labelRes = R.string.nav_test,
        selectedIcon = Icons.Filled.PlayCircle,
        unselectedIcon = Icons.Outlined.PlayCircle,
        testTag = "nav_practice"
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TapSweepTheme {
                TapSweepApp()
            }
        }
    }
}

@Composable
fun TapSweepApp(
    viewModel: MainViewModel = viewModel()
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AppDestination.HOME.route

    val config by viewModel.config.collectAsStateWithLifecycle()
    val profiles by viewModel.profiles.collectAsStateWithLifecycle()
    val sessionStatus by viewModel.sessionStatus.collectAsStateWithLifecycle()
    val isServiceEnabled by viewModel.isAccessibilityEnabledInSystem.collectAsStateWithLifecycle()
    val sandboxReels by viewModel.sandboxReels.collectAsStateWithLifecycle()
    val sandboxHistory by viewModel.sandboxHistory.collectAsStateWithLifecycle()
    val isDemoSweeping by viewModel.isDemoSweeping.collectAsStateWithLifecycle()

    val activeProfile = remember(
        profiles,
        config.activeProfileId,
        config.autoMatchProfileByApp,
        sessionStatus.activePackageName
    ) {
        val selected = profiles.firstOrNull { it.id == config.activeProfileId } ?: profiles.first()
        if (config.autoMatchProfileByApp &&
            sessionStatus.activePackageName.isNotBlank() &&
            selected.id == "universal_smart"
        ) {
            profiles.firstOrNull {
                !it.isBuiltIn &&
                    it.packageHint.isNotBlank() &&
                    sessionStatus.activePackageName.equals(it.packageHint.trim(), ignoreCase = true)
            } ?: selected
        } else {
            selected
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshAccessibilityState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val navigateTo: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        AppDestination.entries.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        AppDestination.entries.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = AppDestination.HOME.route,
                    modifier = Modifier.fillMaxSize()
                ) {
                    composable(AppDestination.HOME.route) {
                        AutomateScreen(
                            config = config,
                            profiles = profiles,
                            activeProfile = activeProfile,
                            sessionStatus = sessionStatus,
                            isServiceEnabled = isServiceEnabled,
                            onSelectProfile = viewModel::selectProfile,
                            onAddCustomProfile = viewModel::addCustomProfile,
                            onDeleteCustomProfile = viewModel::deleteCustomProfile,
                            onSelectionModeChange = viewModel::updateSelectionMode,
                            onTargetCountChange = viewModel::updateTargetCount,
                            onStrictBoxOnlyChange = viewModel::updateStrictBoxOnly,
                            onUseVisualDetectionChange = viewModel::updateUseVisualDetection,
                            onPauseOnModalDialogChange = viewModel::updatePauseOnModalDialog,
                            onVerifyTapStateChange = viewModel::updateVerifyTapState,
                            onAutoMatchProfileChange = viewModel::updateAutoMatchProfile,
                            onShowTapIndicatorsChange = viewModel::updateShowTapIndicators,
                            onScrollModeChange = viewModel::updateScrollMode,
                            onScrollStepSizeChange = viewModel::updateScrollStepSize,
                            onTimingsChange = viewModel::updateTimings,
                            onLaunchOverlay = viewModel::launchOverlay,
                            onToggleOverlay = viewModel::toggleOverlay,
                            onToggleSelecting = viewModel::toggleSelecting,
                            onPreviewTargets = viewModel::previewTargets,
                            onResetSession = viewModel::resetSession,
                            onNavigateToSandbox = { navigateTo(AppDestination.PRACTICE.route) }
                        )
                    }

                    composable(AppDestination.PRACTICE.route) {
                        SandboxScreen(
                            reels = sandboxReels,
                            history = sandboxHistory,
                            targetCount = config.targetCount,
                            isServiceEnabled = isServiceEnabled,
                            isDemoSweeping = isDemoSweeping,
                            onToggleReel = viewModel::toggleSandboxReel,
                            onToggleHistory = viewModel::toggleSandboxHistory,
                            onClearSelections = viewModel::clearSandboxSelections,
                            onToggleDemoSweep = viewModel::toggleLocalDemoSweep,
                            onLaunchOverlay = viewModel::launchOverlay
                        )
                    }
                }
            }
        }
    }
}
