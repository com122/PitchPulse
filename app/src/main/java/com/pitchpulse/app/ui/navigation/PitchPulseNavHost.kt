package com.pitchpulse.app.ui.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material.icons.rounded.Stadium
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pitchpulse.app.data.model.UserSettings
import com.pitchpulse.app.di.AppContainer
import com.pitchpulse.app.ui.components.AppleSpring
import com.pitchpulse.app.ui.components.LiquidGlassSurface
import com.pitchpulse.app.ui.detail.MatchDetailScreen
import com.pitchpulse.app.ui.detail.MatchDetailViewModel
import com.pitchpulse.app.ui.matches.MatchesScreen
import com.pitchpulse.app.ui.matches.MatchesViewModel
import com.pitchpulse.app.ui.onboarding.OnboardingScreen
import com.pitchpulse.app.ui.pitches.PitchCalibrationScreen
import com.pitchpulse.app.ui.pitches.PitchCalibrationViewModel
import com.pitchpulse.app.ui.pitches.PitchesScreen
import com.pitchpulse.app.ui.pitches.PitchesViewModel
import com.pitchpulse.app.ui.reference.ReferenceStationScreen
import com.pitchpulse.app.ui.reference.ReferenceStationViewModel
import com.pitchpulse.app.ui.settings.SettingsScreen
import com.pitchpulse.app.ui.settings.SettingsViewModel
import com.pitchpulse.app.ui.theme.PP
import dev.chrisbanes.haze.HazeDefaults
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.launch

private object Routes {
    const val HOME = "home"
    const val MATCHES = "matches"
    const val PITCHES = "pitches"
    const val SETTINGS = "settings"
    const val REFERENCE = "reference"
    const val DETAIL = "match/{matchId}"
    const val CALIBRATE = "pitch/edit?pitchId={pitchId}&matchId={matchId}"
    const val CALIBRATED_MATCH_PITCH = "calibratedMatchPitch"

    fun detail(id: String) = "match/$id"
    fun calibrate(id: String?) = if (id == null) "pitch/edit" else "pitch/edit?pitchId=$id"
    fun calibrateForMatch(id: String) = "pitch/edit?matchId=$id"
}

private val AppleNavEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val TABS = listOf(
    Tab(Routes.MATCHES, "比赛", Icons.Rounded.SportsSoccer),
    Tab(Routes.PITCHES, "球场", Icons.Rounded.Stadium),
    Tab(Routes.SETTINGS, "设置", Icons.Rounded.Settings),
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PitchPulseNavHost(container: AppContainer, settings: UserSettings? = null) {
    val scope = rememberCoroutineScope()
    if (settings == null) {
        Box(Modifier.fillMaxSize().background(PP.Background))
        return
    }
    if (!settings.onboardingCompleted) {
        OnboardingScreen(
            initial = settings,
            onPreviewTheme = { mode ->
                scope.launch { container.settingsRepository.update(settings.copy(themeMode = mode)) }
            },
            onComplete = { updated ->
                scope.launch { container.settingsRepository.update(updated) }
            },
            onSkip = {
                scope.launch { container.settingsRepository.update(settings.copy(onboardingCompleted = true)) }
            },
        )
        return
    }

    val nav = rememberNavController()

    Box(Modifier.fillMaxSize().background(PP.Background)) {
        NavHost(
            navController = nav,
            startDestination = Routes.HOME,
            modifier = Modifier.fillMaxSize(),
            enterTransition = {
                slideInHorizontally(tween(260, easing = AppleNavEasing)) { it } + fadeIn(tween(180))
            },
            exitTransition = {
                slideOutHorizontally(tween(260, easing = AppleNavEasing)) { -it / 4 } + fadeOut(tween(180))
            },
            popEnterTransition = {
                slideInHorizontally(tween(240, easing = AppleNavEasing)) { -it / 4 } + fadeIn(tween(160))
            },
            popExitTransition = {
                slideOutHorizontally(tween(240, easing = AppleNavEasing)) { it } + fadeOut(tween(160))
            },
        ) {
            composable(Routes.HOME) {
                val matchesVm: MatchesViewModel = viewModel(factory = viewModelFactory {
                    initializer {
                        MatchesViewModel(
                            container.matchRepository, container.pitchRepository, container.importRepository,
                            container.thumbnailRepository, container.settingsRepository, container.liveSessionRepository, container.wearBridge,
                        )
                    }
                })
                val pitchesVm: PitchesViewModel = viewModel(factory = viewModelFactory {
                    initializer { PitchesViewModel(container.pitchRepository) }
                })
                val settingsVm: SettingsViewModel = viewModel(factory = viewModelFactory {
                    initializer {
                        SettingsViewModel(container.settingsRepository, container.matchRepository, container.watchSyncRepository, container.wearBridge)
                    }
                })
                val allMatches by container.matchRepository.observeMatches().collectAsStateWithLifecycle(initialValue = emptyList())
                val pagerState = rememberPagerState(initialPage = 0, pageCount = { TABS.size })
                val hazeState = remember { HazeState() }
                val isDark = PP.isDark
                val hazeBg = PP.Background
                val hazeTint = PP.GlassTint
                val hazeStyle = remember(isDark) {
                    HazeDefaults.style(
                        backgroundColor = hazeBg,
                        tint = hazeTint,
                        blurRadius = 18.dp,
                        noiseFactor = 0f,
                    )
                }

                Box(Modifier.fillMaxSize().background(PP.Background)) {
                    HorizontalPager(
                        state = pagerState,
                        beyondBoundsPageCount = 2,
                        key = { TABS[it].route },
                        modifier = Modifier
                            .fillMaxSize()
                            .haze(state = hazeState, style = hazeStyle),
                    ) { page ->
                        when (page) {
                            0 -> MatchesScreen(
                                viewModel = matchesVm,
                                onOpenMatch = { nav.navigate(Routes.detail(it)) },
                                onOpenReference = { nav.navigate(Routes.REFERENCE) },
                                onAddPitch = { nav.navigate(Routes.calibrate(null)) },
                            )
                            1 -> PitchesScreen(
                                viewModel = pitchesVm,
                                matches = allMatches,
                                onEdit = { nav.navigate(Routes.calibrate(it)) },
                                onOpenMatch = { nav.navigate(Routes.detail(it)) },
                            )
                            else -> SettingsScreen(settingsVm, onOpenReference = { nav.navigate(Routes.REFERENCE) })
                        }
                    }

                    LiquidGlassDock(
                        tabs = TABS,
                        selectedIndex = pagerState.targetPage,
                        pagePosition = {
                            (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                                .coerceIn(0f, (TABS.size - 1).toFloat())
                        },
                        hazeState = hazeState,
                        onSelect = { idx ->
                            if (idx != pagerState.currentPage) {
                                scope.launch {
                                    pagerState.animateScrollToPage(
                                        page = idx,
                                        animationSpec = spring(dampingRatio = 0.88f, stiffness = 420f),
                                    )
                                }
                            }
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 28.dp, vertical = 12.dp),
                    )
                }
            }
            composable(Routes.REFERENCE) {
                val vm: ReferenceStationViewModel = viewModel(factory = viewModelFactory {
                    initializer { ReferenceStationViewModel(container.pitchRepository, container.referenceRepository) }
                })
                ReferenceStationScreen(vm, onBack = { nav.popBackStack() })
            }
            composable(
                Routes.DETAIL,
                arguments = listOf(navArgument("matchId") { type = NavType.StringType }),
            ) { entry ->
                val matchId = entry.arguments?.getString("matchId").orEmpty()
                val vm: MatchDetailViewModel = viewModel(factory = viewModelFactory {
                    initializer {
                        MatchDetailViewModel(
                            matchId, container.appContext,
                            container.matchRepository, container.pitchRepository, container.settingsRepository,
                            container.referenceRepository,
                        )
                    }
                })
                val calibratedPitchId by entry.savedStateHandle
                    .getStateFlow<String?>(Routes.CALIBRATED_MATCH_PITCH, null)
                    .collectAsStateWithLifecycle()
                MatchDetailScreen(
                    vm,
                    onBack = { nav.popBackStack() },
                    onMarkPitchOnMap = { nav.navigate(Routes.calibrateForMatch(matchId)) },
                    calibratedPitchId = calibratedPitchId,
                    onCalibrationHandled = { entry.savedStateHandle.set<String?>(Routes.CALIBRATED_MATCH_PITCH, null) },
                )
            }
            composable(
                Routes.CALIBRATE,
                arguments = listOf(
                    navArgument("pitchId") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("matchId") { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { entry ->
                val pitchId = entry.arguments?.getString("pitchId")
                val matchId = entry.arguments?.getString("matchId")
                val loadTrack: (suspend () -> List<com.pitchpulse.app.data.model.TrackPoint>)? =
                    if (matchId == null) null else ({ container.matchRepository.loadTrack(matchId) })
                val vm: PitchCalibrationViewModel = viewModel(factory = viewModelFactory {
                    initializer {
                        PitchCalibrationViewModel(pitchId, container.pitchRepository, container.settingsRepository,
                            container.wearBridge, loadTrack)
                    }
                })
                PitchCalibrationScreen(
                    vm,
                    onBack = { nav.popBackStack() },
                    onSaved = { savedId ->
                        if (matchId != null) nav.previousBackStackEntry?.savedStateHandle
                            ?.set(Routes.CALIBRATED_MATCH_PITCH, savedId)
                        nav.popBackStack()
                    },
                )
            }
        }
    }
}

@Composable
private fun LiquidGlassDock(
    tabs: List<Tab>,
    selectedIndex: Int,
    pagePosition: () -> Float,
    hazeState: HazeState,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val count = tabs.size.coerceAtLeast(1)
    val isDark = PP.isDark
    val pillBrush = remember(isDark) {
        Brush.verticalGradient(
            listOf(
                PP.Grass.copy(alpha = if (isDark) 0.24f else 0.19f),
                PP.Grass.copy(alpha = if (isDark) 0.12f else 0.09f),
            ),
        )
    }

    LiquidGlassSurface(
        modifier = modifier.widthIn(max = 360.dp),
        shape = CircleShape,
        hazeState = hazeState,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp)) {
            val slotWidth = maxWidth / count

            Box(modifier = Modifier.matchParentSize()) {
                Box(
                    modifier = Modifier
                        .width(slotWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            translationX = pagePosition() * size.width
                        }
                        .clip(CircleShape)
                        .background(pillBrush)
                        .border(0.8.dp, PP.Grass.copy(alpha = if (isDark) 0.42f else 0.48f), CircleShape),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(0.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEachIndexed { idx, tab ->
                    val selected = idx == selectedIndex
                    val tint by animateColorAsState(
                        targetValue = if (selected) PP.Grass else PP.Muted,
                        animationSpec = tween(200),
                        label = "dockTint_$idx",
                    )
                    val iconScale by animateFloatAsState(
                        targetValue = if (selected) 1.08f else 0.96f,
                        animationSpec = AppleSpring.Bouncy,
                        label = "dockScale_$idx",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onSelect(idx) },
                            )
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                tab.icon,
                                tab.label,
                                tint = tint,
                                modifier = Modifier
                                    .size(21.dp)
                                    .graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    },
                            )
                            Text(
                                tab.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = tint,
                            )
                        }
                    }
                }
            }
        }
    }
}
