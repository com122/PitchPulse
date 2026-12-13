package com.pitchpulse.app.ui.pitches

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.domain.algorithm.CoordTransform
import com.pitchpulse.app.domain.algorithm.GeoMath
import com.pitchpulse.app.domain.algorithm.PitchMarkings
import com.pitchpulse.app.ui.components.ApplePillChip
import com.pitchpulse.app.ui.components.AppleSegmentedControl
import com.pitchpulse.app.ui.components.GlassIconButton
import com.pitchpulse.app.ui.components.HairlineDivider
import com.pitchpulse.app.ui.components.LiquidGlassSurface
import com.pitchpulse.app.ui.components.PitchCompass
import com.pitchpulse.app.ui.components.RadarPulseDot
import com.pitchpulse.app.ui.components.SectionCard
import com.pitchpulse.app.ui.components.Tag
import com.pitchpulse.app.ui.components.applePressBounce
import com.pitchpulse.app.ui.theme.NumberStyle
import com.pitchpulse.app.ui.theme.PP
import com.pitchpulse.app.util.Formatters
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.util.Locale

private enum class CalibrationStep(val num: Int, val label: String) {
    FIND(1, "找球场"),
    MARK(2, "标四角"),
    VERIFY(3, "核对"),
}

private enum class CalibrationMethod(val label: String) {
    MAP_CROSSHAIR("地图四角"),
    WALK_CORNERS("手机四角"),
    WALK_PERIMETER("手机绕圈"),
    WATCH("手表"),
}

@Composable
fun PitchCalibrationScreen(
    viewModel: PitchCalibrationViewModel,
    onBack: () -> Unit,
    onSaved: (String) -> Unit = { onBack() },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        viewModel.setNetworkAvailable(isOnline(context))
        viewModel.events.collect { msg ->
            if (msg == PitchCalibrationViewModel.SAVED) {
                Toast.makeText(context, "球场已保存", Toast.LENGTH_SHORT).show()
                onSaved(viewModel.state.value.id)
            } else {
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Force AMap satellite imagery in UI without touching ViewModel defaults.
    LaunchedEffect(state.loaded) {
        if (state.loaded && state.layer != MapLayer.AMAP) {
            viewModel.setLayer(MapLayer.AMAP)
        }
    }

    Scaffold(
        containerColor = PP.Background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        if (!state.loaded) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = PP.Grass)
            }
            return@Scaffold
        }

        Box(Modifier.fillMaxSize().padding(padding)) {
            FullBleedMapMode(state, viewModel, onBack)
        }
    }
}

@Composable
private fun TopMapCalibrationBar(
    step: CalibrationStep,
    canOpenVerify: Boolean,
    onBack: () -> Unit,
    onSelectStep: (CalibrationStep) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlassIconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", tint = PP.Text, modifier = Modifier.size(20.dp))
        }
        LiquidGlassSurface(modifier = Modifier.weight(1f), shape = CircleShape) {
            Row(
                Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CalibrationStep.entries.forEach { s ->
                    val selected = step == s
                    val enabled = s != CalibrationStep.VERIFY || canOpenVerify
                    val pillColor = if (selected) PP.Grass.copy(alpha = 0.22f) else Color.Transparent
                    val textColor = when {
                        selected -> PP.Grass
                        enabled -> PP.TextSecondary
                        else -> PP.Muted.copy(alpha = 0.55f)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .background(pillColor)
                            .clickable(enabled = enabled) { onSelectStep(s) }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${s.num}.${s.label}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = textColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FullBleedMapMode(
    state: CalibrationUiState,
    viewModel: PitchCalibrationViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    val center = remember(state.layer, state.loaded) { viewModel.displayCenter(state) }
    val overlay = viewModel.overlayJson(state)
    val layerGcj02 by rememberUpdatedState(state.layer.gcj02)

    var step by rememberSaveable {
        mutableStateOf(when {
            state.hasGeometry -> CalibrationStep.VERIFY
            state.fromMatch -> CalibrationStep.MARK
            else -> CalibrationStep.FIND
        })
    }
    var method by rememberSaveable { mutableStateOf(CalibrationMethod.MAP_CROSSHAIR) }
    var fineTuneOpen by rememberSaveable { mutableStateOf(false) }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var searchHits by remember { mutableStateOf<List<PlaceSearchHit>>(emptyList()) }

    var recenterOnFix by remember { mutableStateOf(false) }
    var locationRequest by remember { mutableIntStateOf(0) }
    var mapLocation by remember { mutableStateOf<LiveMapLocation?>(null) }
    val locating = recenterOnFix && mapLocation == null
    val userPosition = mapLocation?.let { fix ->
        if (layerGcj02) CoordTransform.wgs84ToGcj02(fix.lat, fix.lng)
        else CoordTransform.LatLng(fix.lat, fix.lng)
    }
    var locationError by remember { mutableStateOf<String?>(null) }
    var panLat by remember { mutableStateOf<Double?>(null) }
    var panLng by remember { mutableStateOf<Double?>(null) }
    var panRequest by remember { mutableIntStateOf(0) }
    var reloadRequest by remember { mutableIntStateOf(0) }
    var zoomInRequest by remember { mutableIntStateOf(0) }
    var zoomOutRequest by remember { mutableIntStateOf(0) }
    var pickCenterRequest by remember { mutableIntStateOf(0) }

    // Walk corners state
    var cornerSampling by remember { mutableStateOf(false) }
    var cornerSampleCount by remember { mutableIntStateOf(0) }
    var cornerSampleAcc by remember { mutableFloatStateOf(0f) }

    // Walk perimeter state
    var walkingPerimeter by remember { mutableStateOf(false) }
    var walkStartedAt by remember { mutableLongStateOf(0L) }
    var walkNow by remember { mutableLongStateOf(0L) }
    var walkSamples by remember { mutableStateOf<List<GpsSample>>(emptyList()) }
    var walkError by remember { mutableStateOf<String?>(null) }

    var pendingPermAction by remember { mutableStateOf<String?>(null) }
    var effectiveFitRequest by remember { mutableIntStateOf(if (state.fitRequest > 0) state.fitRequest else 0) }
    var suppressNextFit by remember { mutableStateOf(false) }
    var autoLocated by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(lifecycle, locationRequest) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!hasLocationPermission(context)) return@repeatOnLifecycle
            try {
                observeMapLocation(context).catch { error ->
                    if (recenterOnFix) {
                        locationError = error.message ?: "暂时无法读取当前位置"
                        recenterOnFix = false
                    }
                }.collect { mapLocation = it }
            } finally {
                mapLocation = null
            }
        }
    }

    LaunchedEffect(recenterOnFix, userPosition) {
        if (recenterOnFix && userPosition != null) {
            panLat = userPosition.lat
            panLng = userPosition.lng
            panRequest++
            recenterOnFix = false
        }
    }

    LaunchedEffect(locating) {
        if (locating) {
            delay(15_000L)
            if (recenterOnFix && mapLocation == null) {
                recenterOnFix = false
                locationError = "暂未收到新定位，请到开阔处后重试"
            }
        }
    }

    LaunchedEffect(state.fitRequest) {
        if (state.fitRequest > 0) {
            if (suppressNextFit) {
                suppressNextFit = false
            } else {
                effectiveFitRequest++
            }
        }
    }

    LaunchedEffect(state.corners.size, state.hasGeometry) {
        if (state.corners.size == 4 && state.hasGeometry) {
            step = CalibrationStep.VERIFY
        }
    }

    // Continuous perimeter GPS collection
    LaunchedEffect(walkingPerimeter) {
        if (!walkingPerimeter) return@LaunchedEffect
        walkStartedAt = System.currentTimeMillis()
        walkNow = walkStartedAt
        walkSamples = emptyList()
        walkError = null
        observePerimeterGps(context)
            .catch { err ->
                walkError = err.message ?: "GPS 录制中断"
                walkingPerimeter = false
            }
            .collect { sample ->
                val last = walkSamples.lastOrNull()
                if (last == null || GeoMath.distanceMeters(last.lat, last.lng, sample.lat, sample.lng) >= 0.8) {
                    walkSamples = walkSamples + sample
                }
                val disp = if (layerGcj02) CoordTransform.wgs84ToGcj02(sample.lat, sample.lng)
                else CoordTransform.LatLng(sample.lat, sample.lng)
                panLat = disp.lat
                panLng = disp.lng
                panRequest++
            }
    }

    LaunchedEffect(walkingPerimeter) {
        while (walkingPerimeter) {
            walkNow = System.currentTimeMillis()
            delay(1000)
        }
    }

    val walkTrackJson = remember(walkSamples, state.trackPreview, layerGcj02) {
        JSONArray().apply {
            val route = if (walkSamples.isEmpty()) state.trackPreview
                else walkSamples.map { CoordTransform.LatLng(it.lat, it.lng) }
            route.forEach { s ->
                val disp = if (layerGcj02) CoordTransform.wgs84ToGcj02(s.lat, s.lng)
                else CoordTransform.LatLng(s.lat, s.lng)
                put(JSONArray().put(disp.lat).put(disp.lng))
            }
        }.toString()
    }

    val walkPerimeterMeters = remember(walkSamples) {
        var total = 0.0
        for (i in 1 until walkSamples.size) {
            val a = walkSamples[i - 1]
            val b = walkSamples[i]
            total += GeoMath.distanceMeters(a.lat, a.lng, b.lat, b.lng)
        }
        total.toFloat()
    }

    fun panToWgs84(wgsLat: Double, wgsLng: Double, title: String? = null) {
        val disp = if (layerGcj02) CoordTransform.wgs84ToGcj02(wgsLat, wgsLng)
        else CoordTransform.LatLng(wgsLat, wgsLng)
        panLat = disp.lat
        panLng = disp.lng
        panRequest++
        if (title != null && title != "定位到坐标" && state.name.isBlank()) {
            viewModel.setName(title)
        }
    }

    fun startLocate() {
        if (locating) return
        locationError = null
        recenterOnFix = true
        if (mapLocation == null) locationRequest++
    }

    fun startCornerSample() {
        if (cornerSampling) return
        locationError = null
        cornerSampling = true
        cornerSampleCount = 0
        cornerSampleAcc = 0f
        scope.launch {
            when (
                val res = sampleAveragedCornerFix(context, durationMs = 3_500L) { cnt, best ->
                    cornerSampleCount = cnt
                    cornerSampleAcc = best
                }
            ) {
                is OneShotLocationResult.Success -> {
                    val disp = if (layerGcj02) CoordTransform.wgs84ToGcj02(res.lat, res.lng)
                    else CoordTransform.LatLng(res.lat, res.lng)
                    panLat = disp.lat
                    panLng = disp.lng
                    panRequest++
                    // Store exact WGS-84 coordinates directly via ESRI layer (no GCJ-02 unshift)
                    viewModel.onMapClick(res.lat, res.lng, MapLayer.ESRI.id)
                }
                is OneShotLocationResult.Error -> {
                    locationError = res.message
                }
            }
            cornerSampling = false
        }
    }

    LaunchedEffect(state.loaded, state.isNew, state.layer) {
        if (!autoLocated && !state.fromMatch && state.loaded && state.isNew && !state.hasGeometry &&
            state.layer == MapLayer.AMAP && hasLocationPermission(context)
        ) {
            autoLocated = true
            startLocate()
        }
    }

    fun runSearch() {
        val q = searchQuery.trim()
        if (q.isEmpty() || searching) return
        focusManager.clearFocus()
        searchError = null
        searching = true
        scope.launch {
            when (val res = searchPitchLocation(context, q)) {
                is PlaceSearchResult.Hits -> {
                    if (res.items.size == 1) {
                        val hit = res.items.first()
                        panToWgs84(hit.lat, hit.lng, hit.title)
                        searchHits = emptyList()
                    } else {
                        searchHits = res.items
                    }
                }
                is PlaceSearchResult.Error -> {
                    searchHits = emptyList()
                    searchError = res.message
                }
            }
            searching = false
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val fine = result[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarse = result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val act = pendingPermAction
        pendingPermAction = null
        if (fine || (coarse && act == "locate")) {
            when (act) {
                "walkCorner" -> startCornerSample()
                "walkPerimeter" -> walkingPerimeter = true
                else -> startLocate()
            }
        } else {
            locationError = if (act == "walkCorner" || act == "walkPerimeter") {
                "实地标定需要精确定位，请在系统应用权限中开启后重试"
            } else {
                "未允许位置权限，可搜索球场名或手动拖动卫星图"
            }
        }
    }

    fun requestLocationAndRun(action: String) {
        val ok = if (action == "locate") hasLocationPermission(context) else hasFineLocationPermission(context)
        if (ok) {
            when (action) {
                "walkCorner" -> startCornerSample()
                "walkPerimeter" -> walkingPerimeter = true
                else -> startLocate()
            }
        } else {
            pendingPermAction = action
            permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    Box(Modifier.fillMaxSize()) {
        // Full-bleed satellite map
        MapWebView(
            modifier = Modifier.fillMaxSize(),
            layerId = state.layer.id,
            centerLat = center[0],
            centerLng = center[1],
            overlayJson = overlay,
            fitRequest = effectiveFitRequest,
            onMapClick = viewModel::onMapClick,
            onTileStatus = viewModel::onTileStatus,
            panLat = panLat,
            panLng = panLng,
            panRequest = panRequest,
            userLat = userPosition?.lat,
            userLng = userPosition?.lng,
            userAcc = mapLocation?.accuracyMeters,
            reloadRequest = reloadRequest,
            zoomInRequest = zoomInRequest,
            zoomOutRequest = zoomOutRequest,
            tapToAdd = state.fromMatch && step == CalibrationStep.MARK && method == CalibrationMethod.MAP_CROSSHAIR,
            pickCenterRequest = pickCenterRequest,
            walkTrackJson = walkTrackJson,
            onCornersMoved = { pts, layer ->
                if (pts.size == 4) suppressNextFit = true
                viewModel.clearCorners()
                pts.forEach { (lat, lng) -> viewModel.onMapClick(lat, lng, layer) }
            },
        )

        // Centered non-blocking precision crosshair ONLY during satellite-map corner marking
        if (method == CalibrationMethod.MAP_CROSSHAIR && step == CalibrationStep.MARK) {
            CenterCrosshairOverlay(
                nextCornerNumber = (state.corners.size + 1).coerceAtMost(4),
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // Top Stepper Bar + Calibration Method Selector + Search Bar + Banners
        Column(Modifier.fillMaxWidth()) {
            TopMapCalibrationBar(
                step = step,
                canOpenVerify = state.hasGeometry,
                onBack = onBack,
                onSelectStep = { chosen ->
                    if (chosen != CalibrationStep.VERIFY && walkingPerimeter) {
                        walkingPerimeter = false
                    }
                    step = chosen
                },
            )

            if (step != CalibrationStep.VERIFY) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 2.dp)) {
                    LiquidGlassSurface(shape = RoundedCornerShape(14.dp)) {
                        AppleSegmentedControl(
                            items = CalibrationMethod.entries.map { it.label },
                            selectedIndex = method.ordinal,
                            onSelect = { idx ->
                                val chosen = CalibrationMethod.entries[idx]
                                if (chosen != CalibrationMethod.WALK_PERIMETER) {
                                    walkingPerimeter = false
                                    walkSamples = emptyList()
                                }
                                method = chosen
                                walkError = null
                                if (chosen == CalibrationMethod.MAP_CROSSHAIR) {
                                    step = CalibrationStep.FIND
                                } else if (chosen == CalibrationMethod.WATCH) {
                                    step = CalibrationStep.MARK
                                    viewModel.refreshWatchCalibration()
                                } else {
                                    step = CalibrationStep.MARK
                                    if (mapLocation == null && hasLocationPermission(context)) {
                                        startLocate()
                                    }
                                }
                            },
                            accentColor = PP.Grass,
                            modifier = Modifier.padding(2.dp),
                        )
                    }
                }
            }

            if (method == CalibrationMethod.MAP_CROSSHAIR && step == CalibrationStep.FIND) {
                Spacer(Modifier.height(6.dp))
                PlaceSearchOverlay(
                    query = searchQuery,
                    searching = searching,
                    hits = searchHits,
                    error = searchError,
                    onQueryChange = {
                        searchQuery = it
                        searchError = null
                        if (it.isBlank()) searchHits = emptyList()
                    },
                    onSearch = ::runSearch,
                    onClear = {
                        searchQuery = ""
                        searchHits = emptyList()
                        searchError = null
                    },
                    onSelectHit = { hit ->
                        panToWgs84(hit.lat, hit.lng, hit.title)
                        searchHits = emptyList()
                    },
                    onDismissError = { searchError = null },
                )
            }

            val bannerMsg = when {
                !state.networkAvailable && method == CalibrationMethod.MAP_CROSSHAIR ->
                    "当前无网络连接，卫星地图无法加载。可用手机 GPS 或手表实地标定。"
                state.tilesFailing && method == CalibrationMethod.MAP_CROSSHAIR ->
                    "高德卫星图块加载受限。可重试加载，或改用实地 GPS 标定。"
                walkError != null -> walkError
                locationError != null -> locationError
                else -> null
            }
            if (bannerMsg != null) {
                Spacer(Modifier.height(8.dp))
                StatusBanner(
                    message = bannerMsg,
                    showTileActions = (state.tilesFailing || !state.networkAvailable) && walkError == null && locationError == null,
                    onRetryTiles = {
                        viewModel.setNetworkAvailable(isOnline(context))
                        reloadRequest++
                    },
                    onDismiss = {
                        walkError = null
                        locationError = null
                    },
                )
            }
        }

        // Right Floating Liquid Glass Rail
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            GlassIconButton(onClick = { requestLocationAndRun("locate") }, enabled = !locating) {
                if (locating) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = PP.Sky, strokeWidth = 2.dp)
                } else {
                    Icon(
                        Icons.Rounded.MyLocation,
                        if (mapLocation == null) "定位到我" else "定位到我，位置持续更新",
                        tint = PP.Sky,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            GlassIconButton(onClick = { zoomInRequest++ }) {
                Icon(Icons.Rounded.Add, "放大", tint = PP.Text, modifier = Modifier.size(20.dp))
            }
            GlassIconButton(onClick = { zoomOutRequest++ }) {
                Icon(Icons.Rounded.Remove, "缩小", tint = PP.Text, modifier = Modifier.size(20.dp))
            }
            if (step == CalibrationStep.MARK && method in listOf(CalibrationMethod.MAP_CROSSHAIR, CalibrationMethod.WALK_CORNERS) && state.corners.isNotEmpty()) {
                GlassIconButton(onClick = viewModel::undoCorner) {
                    Icon(Icons.AutoMirrored.Rounded.Undo, "撤销上一角", tint = PP.Text, modifier = Modifier.size(19.dp))
                }
                GlassIconButton(onClick = viewModel::clearCorners) {
                    Icon(Icons.Rounded.ClearAll, "清空角标", tint = PP.Red, modifier = Modifier.size(19.dp))
                }
            }
        }

        // Bottom Floating Liquid Glass Guided Card
        LiquidGlassSurface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .animateContentSize(animationSpec = spring(dampingRatio = 0.8f, stiffness = 360f)),
            shape = RoundedCornerShape(26.dp),
        ) {
            when {
                step == CalibrationStep.VERIFY -> VerifyStepSheet(
                    state = state,
                    viewModel = viewModel,
                    fineTuneOpen = fineTuneOpen,
                    onToggleFineTune = { fineTuneOpen = !fineTuneOpen },
                    onRemark = {
                        viewModel.beginRemark()
                        walkSamples = emptyList()
                        step = CalibrationStep.MARK
                    },
                    onSave = viewModel::save,
                )
                method == CalibrationMethod.WATCH -> {
                    val result by viewModel.watchCalibration.collectAsStateWithLifecycle()
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("用手表新建球场", style = MaterialTheme.typography.titleMedium, color = PP.Text)
                        Text("在手表上打开「开始比赛 → 新建球场」，记录四个角旗或沿边线走完一圈。确认并保存后，可在手机球场列表查看。",
                            style = MaterialTheme.typography.bodySmall, color = PP.TextSecondary)
                        TextButton(onClick = onBack) { Text("返回球场列表", color = PP.Grass) }
                        result?.let { legacy ->
                            Text("旧版手表草稿 · ${legacy.points.size} 个定位点 · ${Formatters.dateTime(legacy.recordedAt)}",
                                style = MaterialTheme.typography.labelMedium, color = PP.Grass)
                            TextButton(
                                onClick = {
                                    if (viewModel.applyWatchCalibration()) step = CalibrationStep.VERIFY
                                },
                            ) { Text("校准旧版草稿", color = PP.Grass) }
                        }
                    }
                }
                method == CalibrationMethod.WALK_CORNERS -> WalkCornersSheet(
                    cornerCount = state.corners.size,
                    sampling = cornerSampling,
                    sampleCount = cornerSampleCount,
                    bestAccMeters = cornerSampleAcc,
                    onCollectCorner = { requestLocationAndRun("walkCorner") },
                )
                method == CalibrationMethod.WALK_PERIMETER -> WalkPerimeterSheet(
                    recording = walkingPerimeter,
                    elapsedMs = if (walkingPerimeter) (walkNow - walkStartedAt).coerceAtLeast(0L) else 0L,
                    sampleCount = walkSamples.size,
                    perimeterMeters = walkPerimeterMeters,
                    lastAccMeters = walkSamples.lastOrNull()?.accuracyMeters,
                    onStart = {
                        viewModel.beginRemark()
                        requestLocationAndRun("walkPerimeter")
                    },
                    onCancel = {
                        walkingPerimeter = false
                        walkSamples = emptyList()
                        walkError = null
                        if (state.isRemarking) viewModel.cancelRemark()
                    },
                    onFinishAndFit = {
                        val fitted = fitCornersFromPerimeter(walkSamples)
                        if (fitted == null) {
                            walkError = "采集点不足或未走出闭合球场（请沿四边走完闭环且精测点 ≥ 8 个，尺寸 ≥ 15 × 10 m）"
                        } else {
                            walkingPerimeter = false
                            walkError = null
                            viewModel.clearCorners()
                            fitted.forEach { c -> viewModel.onMapClick(c[0], c[1], MapLayer.ESRI.id) }
                            walkSamples = emptyList()
                            step = CalibrationStep.VERIFY
                        }
                    },
                )
                step == CalibrationStep.FIND -> FindStepSheet(
                    onStartMark = {
                        focusManager.clearFocus()
                        searchHits = emptyList()
                        step = CalibrationStep.MARK
                    },
                )
                else -> MarkStepSheet(
                    cornerCount = state.corners.size,
                    isRemarking = state.isRemarking,
                    tapToMark = state.fromMatch,
                    onBackToFind = { step = CalibrationStep.FIND },
                    onCancelRemark = {
                        viewModel.cancelRemark()
                        step = CalibrationStep.VERIFY
                    },
                    onLockCorner = { pickCenterRequest++ },
                )
            }
        }
    }
}

@Composable
private fun CenterCrosshairOverlay(
    nextCornerNumber: Int,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(54.dp)) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = 18.dp.toPx()
            val gap = 5.dp.toPx()
            val outer = 24.dp.toPx()

            drawCircle(Color.Black.copy(alpha = 0.45f), r, c, style = Stroke(4.dp.toPx()))
            drawCircle(PP.Grass, r, c, style = Stroke(2.dp.toPx()))

            val dirs = listOf(Offset(1f, 0f), Offset(-1f, 0f), Offset(0f, 1f), Offset(0f, -1f))
            dirs.forEach { d ->
                val p1 = Offset(c.x + d.x * gap, c.y + d.y * gap)
                val p2 = Offset(c.x + d.x * outer, c.y + d.y * outer)
                drawLine(Color.Black.copy(alpha = 0.5f), p1, p2, strokeWidth = 3.5.dp.toPx())
                drawLine(PP.Grass, p1, p2, strokeWidth = 1.6.dp.toPx())
            }
            drawCircle(Color.Black.copy(alpha = 0.65f), 4.dp.toPx(), c)
            drawCircle(PP.Grass, 2.5.dp.toPx(), c)
        }
        Surface(
            modifier = Modifier.offset(y = (-42).dp),
            shape = CircleShape,
            color = Color(0xD9141416),
            border = BorderStroke(0.8.dp, PP.Grass.copy(alpha = 0.7f)),
        ) {
            Text(
                "对准角旗 $nextCornerNumber/4",
                style = MaterialTheme.typography.labelSmall,
                color = PP.Grass,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun PlaceSearchOverlay(
    query: String,
    searching: Boolean,
    hits: List<PlaceSearchHit>,
    error: String?,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    onSelectHit: (PlaceSearchHit) -> Unit,
    onDismissError: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        LiquidGlassSurface(modifier = Modifier.fillMaxWidth(), shape = CircleShape) {
            Row(
                Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, null, tint = PP.Muted, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            "搜球场名 / 地名 / 坐标 (如 22.54, 113.94)",
                            style = MaterialTheme.typography.bodySmall,
                            color = PP.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(color = PP.Text, fontSize = 14.sp),
                        cursorBrush = SolidColor(PP.Grass),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    Icon(
                        Icons.Rounded.Close,
                        "清空",
                        tint = PP.Muted,
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onClear)
                            .padding(2.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Surface(
                    modifier = Modifier
                        .clip(CircleShape)
                        .applePressBounce(enabled = !searching && query.isNotBlank(), pressedScale = 0.94f, onClick = onSearch),
                    shape = CircleShape,
                    color = if (query.isNotBlank()) PP.Grass else PP.CardHigh,
                ) {
                    Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                        if (searching) {
                            CircularProgressIndicator(Modifier.size(14.dp), color = PP.Background, strokeWidth = 2.dp)
                        } else {
                            Text(
                                "搜索",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (query.isNotBlank()) PP.Background else PP.Muted,
                            )
                        }
                    }
                }
            }
        }

        if (hits.isNotEmpty()) {
            LiquidGlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    hits.forEachIndexed { idx, hit ->
                        if (idx > 0) HairlineDivider(Modifier.padding(horizontal = 14.dp))
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onSelectHit(hit) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Text(hit.title, style = MaterialTheme.typography.titleSmall, color = PP.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(hit.subtitle, style = MaterialTheme.typography.labelSmall, color = PP.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        if (error != null) {
            LiquidGlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(error, style = MaterialTheme.typography.labelSmall, color = PP.Amber, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text("关闭", style = MaterialTheme.typography.labelMedium, color = PP.TextSecondary, modifier = Modifier.clickable(onClick = onDismissError))
                }
            }
        }
    }
}

@Composable
private fun FindStepSheet(onStartMark: () -> Unit) {
    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("步骤 1/3 · 找到你的球场", style = MaterialTheme.typography.titleMedium, color = PP.Text)
            Tag("高德卫星", PP.Sky)
        }
        Text(
            "搜索球场名称或点击定位，拖动并缩放卫星图，或直接在上方切换「走四角 / 绕边线」实地 GPS 标定。",
            style = MaterialTheme.typography.bodySmall,
            color = PP.TextSecondary,
        )
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .applePressBounce(pressedScale = 0.97f, onClick = onStartMark),
            shape = CircleShape,
            color = PP.Grass,
        ) {
            Box(Modifier.padding(vertical = 13.dp), contentAlignment = Alignment.Center) {
                Text("已看到球场 · 开始标定四角", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PP.Background)
            }
        }
    }
}

@Composable
private fun MarkStepSheet(
    cornerCount: Int,
    isRemarking: Boolean,
    tapToMark: Boolean,
    onBackToFind: () -> Unit,
    onCancelRemark: () -> Unit,
    onLockCorner: () -> Unit,
) {
    val next = (cornerCount + 1).coerceAtMost(4)
    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(if (tapToMark) "标记四个角旗" else "步骤 2/3 · 准星锁定角旗",
                style = MaterialTheme.typography.titleMedium, color = PP.Text)
            CornerStepsRow(cornerCount)
        }
        Text(
            if (tapToMark) "直接点卫星图上的四个角旗，也可以用准星锁定。角标可长按拖动。"
            else "拖动卫星图将中心绿色准星对准第 $next 个角旗（任意顺序，不挡手指）；已落下的角标可直接长按拖拽微调。",
            style = MaterialTheme.typography.bodySmall,
            color = PP.TextSecondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (isRemarking) {
                Surface(
                    modifier = Modifier.clip(CircleShape).applePressBounce(pressedScale = 0.95f, onClick = onCancelRemark),
                    shape = CircleShape,
                    color = PP.CardHigh,
                    border = BorderStroke(0.5.dp, PP.Hairline),
                ) {
                    Text("取消重标", style = MaterialTheme.typography.labelLarge, color = PP.Amber, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
                }
            } else {
                Surface(
                    modifier = Modifier.clip(CircleShape).applePressBounce(pressedScale = 0.95f, onClick = onBackToFind),
                    shape = CircleShape,
                    color = PP.CardHigh,
                    border = BorderStroke(0.5.dp, PP.Hairline),
                ) {
                    Text("找球场", style = MaterialTheme.typography.labelLarge, color = PP.TextSecondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                }
            }
            Surface(
                modifier = Modifier.weight(1f).clip(CircleShape).applePressBounce(pressedScale = 0.97f, onClick = onLockCorner),
                shape = CircleShape,
                color = PP.Grass,
            ) {
                Box(Modifier.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (cornerCount < 3) "锁定第 $next 个角旗" else "锁定第 4 个角旗并生成球场",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = PP.Background,
                    )
                }
            }
        }
    }
}

@Composable
private fun WalkCornersSheet(
    cornerCount: Int,
    sampling: Boolean,
    sampleCount: Int,
    bestAccMeters: Float,
    onCollectCorner: () -> Unit,
) {
    val next = (cornerCount + 1).coerceAtMost(4)
    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("实地走四角打卡", style = MaterialTheme.typography.titleMedium, color = PP.Text)
            CornerStepsRow(cornerCount)
        }
        Text(
            "走到第 $next 个角旗后站稳，点击采集。每个角旗用多次合格的 GPS 定位取平均。",
            style = MaterialTheme.typography.bodySmall,
            color = PP.TextSecondary,
        )
        if (sampling) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = PP.GrassDim,
                border = BorderStroke(0.6.dp, PP.Grass.copy(alpha = 0.45f)),
            ) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadarPulseDot(PP.Grass, size = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (sampleCount > 0) "正在平均 GPS 坐标… 已采样 $sampleCount 点 · 精度 ±${Formatters.oneDecimal(bestAccMeters)} m"
                        else "正在请求高德/GPS 稳定定位，请保持站立约 3 秒…",
                        style = MaterialTheme.typography.labelMedium,
                        color = PP.Grass,
                    )
                }
            }
        }
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .applePressBounce(enabled = !sampling, pressedScale = 0.97f, onClick = onCollectCorner),
            shape = CircleShape,
            color = if (sampling) PP.CardHigh else PP.Grass,
        ) {
            Row(
                Modifier.padding(vertical = 13.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (sampling) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = PP.Grass, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("正在采集第 $next 个角旗…", style = MaterialTheme.typography.titleSmall, color = PP.Grass)
                } else {
                    Icon(Icons.Rounded.MyLocation, null, tint = PP.Background, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (cornerCount < 3) "采集第 $next 个角旗" else "采集第 4 个角旗并生成球场",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = PP.Background,
                    )
                }
            }
        }
    }
}

@Composable
private fun WalkPerimeterSheet(
    recording: Boolean,
    elapsedMs: Long,
    sampleCount: Int,
    perimeterMeters: Float,
    lastAccMeters: Float?,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onFinishAndFit: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (recording) {
                    RadarPulseDot(PP.Red, size = 16.dp)
                }
                Text(
                    if (recording) "正在沿边线行走录制" else "绕边线走一圈标定",
                    style = MaterialTheme.typography.titleMedium,
                    color = PP.Text,
                )
            }
            if (recording) {
                Text(Formatters.duration(elapsedMs), style = NumberStyle.Medium, color = PP.Text)
            } else {
                Tag("自动识别四角", PP.Cyan)
            }
        }

        if (!recording) {
            Text(
                "点击开始后手持手机沿球场四条边线慢走一圈；系统会实时绘制轨迹，结束后自动通过凸包外接矩形解算四角与朝向。",
                style = MaterialTheme.typography.bodySmall,
                color = PP.TextSecondary,
            )
            Surface(
                modifier = Modifier.fillMaxWidth().clip(CircleShape).applePressBounce(pressedScale = 0.97f, onClick = onStart),
                shape = CircleShape,
                color = PP.Grass,
            ) {
                Row(
                    Modifier.padding(vertical = 13.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.DirectionsWalk, null, tint = PP.Background, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("开始绕边线录制", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PP.Background)
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WalkMetricChip("轨迹点", "$sampleCount", "个", PP.Grass, Modifier.weight(1f))
                WalkMetricChip("已走周长", Formatters.meters(perimeterMeters), "m", PP.Cyan, Modifier.weight(1f))
                WalkMetricChip("GPS 精度", lastAccMeters?.let { "±${Formatters.oneDecimal(it)}" } ?: "--", "m", PP.Sky, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    modifier = Modifier.clip(CircleShape).applePressBounce(pressedScale = 0.95f, onClick = onCancel),
                    shape = CircleShape,
                    color = PP.CardHigh,
                    border = BorderStroke(0.5.dp, PP.Hairline),
                ) {
                    Text("取消", style = MaterialTheme.typography.labelLarge, color = PP.Muted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp))
                }
                Surface(
                    modifier = Modifier.weight(1f).clip(CircleShape).applePressBounce(pressedScale = 0.97f, onClick = onFinishAndFit),
                    shape = CircleShape,
                    color = PP.Grass,
                ) {
                    Box(Modifier.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text(
                            if (sampleCount >= 8) "走完了 · 识别四角" else "至少采集 8 个点 ($sampleCount/8)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = PP.Background,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WalkMetricChip(label: String, value: String, unit: String, accent: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = PP.CardHigh,
        border = BorderStroke(0.5.dp, PP.Hairline),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = PP.Muted)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, style = NumberStyle.Medium.copy(fontSize = 18.sp), color = accent)
                Text(" $unit", style = NumberStyle.Small.copy(fontSize = 10.sp), color = PP.Muted, modifier = Modifier.padding(bottom = 2.dp))
            }
        }
    }
}

@Composable
private fun CornerStepsRow(cornerCount: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        (1..4).forEach { idx ->
            val done = idx <= cornerCount
            val active = idx == cornerCount + 1
            Box(
                Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(if (done) PP.Grass else if (active) PP.GrassDim else PP.CardHigh)
                    .then(if (active) Modifier.border(1.dp, PP.Grass, CircleShape) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "$idx",
                    style = NumberStyle.Small.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                    color = if (done) PP.Background else if (active) PP.Grass else PP.Muted,
                )
            }
        }
    }
}

@Composable
private fun VerifyStepSheet(
    state: CalibrationUiState,
    viewModel: PitchCalibrationViewModel,
    fineTuneOpen: Boolean,
    onToggleFineTune: () -> Unit,
    onRemark: () -> Unit,
    onSave: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("步骤 3/3 · 核对并保存", style = MaterialTheme.typography.titleMedium, color = PP.Text)
                Text(
                    "${Formatters.oneDecimal(state.lengthMeters)} × ${Formatters.oneDecimal(state.widthMeters)} m · 朝向 ${Formatters.oneDecimal(state.bearingDegrees)}°",
                    style = NumberStyle.Small,
                    color = PP.Grass,
                )
            }
            Tag("${state.pitchType} 人制", PP.Grass)
        }
        Text(
            if (state.corners.size == 4) "核对白线与球门/中线是否贴合卫星草皮；如有偏差可直接拖动地图上的绿色角标微调。"
            else "已加载当前球场白线；可点击「重标四角」重新采集，或展开微调朝向与尺寸。",
            style = MaterialTheme.typography.labelSmall,
            color = PP.Muted,
        )
        state.maxCornerResidualMeters?.let { res ->
            val skew = state.skewDegrees ?: 0f
            val bgColor = if (state.calibrationWarning) PP.Amber.copy(alpha = 0.14f) else PP.Grass.copy(alpha = 0.12f)
            val fgColor = if (state.calibrationWarning) PP.Amber else PP.Grass
            val msg = if (state.calibrationWarning) {
                "四角拟合偏差较大（最大残差 ${Formatters.oneDecimal(res)} m · 夹角偏离 ${Formatters.oneDecimal(skew)}°），建议拖动绿色角标微调或重标"
            } else {
                "四角拟合良好（最大残差 ${Formatters.oneDecimal(res)} m · 夹角偏离 ${Formatters.oneDecimal(skew)}°）"
            }
            Surface(shape = RoundedCornerShape(12.dp), color = bgColor) {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelSmall,
                    color = fgColor,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 220.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            NameField(state, viewModel)
            TypeChips(state) { viewModel.setPitchType(it, applyDefaultSize = false) }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleFineTune)
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("精调朝向与尺寸", style = MaterialTheme.typography.labelLarge, color = PP.Grass)
                Icon(if (fineTuneOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = PP.Grass)
            }
            if (fineTuneOpen) {
                ResultSummary(state)
                LabeledSlider("朝向微调", state.bearingDegrees, 0f..359.9f, "°", viewModel::setBearing)
                LabeledSlider("长度", state.lengthMeters, 20f..130f, "m", viewModel::setLength)
                LabeledSlider("宽度", state.widthMeters, 12f..95f, "m", viewModel::setWidth)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(
                modifier = Modifier.clip(CircleShape).applePressBounce(pressedScale = 0.95f, onClick = onRemark),
                shape = CircleShape,
                color = PP.CardHigh,
                border = BorderStroke(0.5.dp, PP.Hairline),
            ) {
                Text("重标四角", style = MaterialTheme.typography.labelLarge, color = PP.TextSecondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            }
            Surface(
                modifier = Modifier.weight(1f).clip(CircleShape).applePressBounce(enabled = !state.saving, pressedScale = 0.97f, onClick = onSave),
                shape = CircleShape,
                color = PP.Grass,
            ) {
                Row(
                    Modifier.padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.saving) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = PP.Background, strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Check, null, tint = PP.Background, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("保存球场", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PP.Background)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBanner(
    message: String,
    showTileActions: Boolean,
    onRetryTiles: () -> Unit,
    onDismiss: () -> Unit,
) {
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CloudOff, null, tint = PP.Amber, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(message, style = MaterialTheme.typography.labelSmall, color = PP.Amber, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (showTileActions) {
                    Text("重试加载", style = MaterialTheme.typography.labelMedium, color = PP.Grass, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable(onClick = onRetryTiles))
                } else {
                    Text("知道了", style = MaterialTheme.typography.labelMedium, color = PP.TextSecondary, modifier = Modifier.clickable(onClick = onDismiss))
                }
            }
        }
    }
}

@Composable
private fun NameField(state: CalibrationUiState, viewModel: PitchCalibrationViewModel) {
    OutlinedTextField(
        value = state.name,
        onValueChange = viewModel::setName,
        label = { Text("球场名称") },
        placeholder = { Text("${state.pitchType} 人制球场") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = appleFieldColors(),
    )
}

@Composable
private fun appleFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = PP.Grass,
    unfocusedBorderColor = PP.Border,
    focusedLabelColor = PP.Grass,
    unfocusedLabelColor = PP.Muted,
    focusedTextColor = PP.Text,
    unfocusedTextColor = PP.Text,
    cursorColor = PP.Grass,
)

@Composable
private fun ResultSummary(state: CalibrationUiState) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = PP.Grass.copy(alpha = 0.14f),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text("解算结果", style = MaterialTheme.typography.labelMedium, color = PP.Grass, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(
                "${Formatters.oneDecimal(state.lengthMeters)} × ${Formatters.oneDecimal(state.widthMeters)} m · 朝向 ${Formatters.oneDecimal(state.bearingDegrees)}°",
                style = NumberStyle.Medium,
                color = PP.Text,
            )
            Text(
                String.format(Locale.US, "中心 %.6f, %.6f (WGS-84)", state.centerLat, state.centerLng),
                style = NumberStyle.Small.copy(fontSize = 11.sp),
                color = PP.TextSecondary,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TypeChips(state: CalibrationUiState, onSelect: (Int) -> Unit) {
    Column {
        Text("赛制", style = MaterialTheme.typography.labelLarge, color = PP.TextSecondary)
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PitchConfig.SUPPORTED_TYPES.forEach { t ->
                ApplePillChip("$t 人制", selected = state.pitchType == t, onClick = { onSelect(t) })
            }
        }
    }
}

@Composable
private fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, unit: String, onChange: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = PP.TextSecondary)
            Text("${Formatters.oneDecimal(value)} $unit", style = NumberStyle.Small, color = PP.Grass)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = PP.Grass, inactiveTrackColor = PP.CardHigh),
        )
    }
}

private fun hasLocationPermission(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    return fine || coarse
}

private fun hasFineLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

private fun isOnline(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}
