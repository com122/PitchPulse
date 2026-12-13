package com.pitchpulse.wear

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.goalCompassLabel
import com.pitchpulse.protocol.PitchFixResult
import com.pitchpulse.protocol.WearProtocol
import com.pitchpulse.protocol.WearMatchSummary
import com.pitchpulse.protocol.verifyPitchFix
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.coroutines.resume

class WearMainActivity : Activity() {
    private enum class Page { HOME, PICK, PITCHES, CALIBRATION, REVIEW, GPS, GPS_FAILED, OWN_HALF, HISTORY, RECAP }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private val sync get() = (application as WearApp).sync
    private val heartMonitor get() = (application as WearApp).heartMonitor
    private var jobs: List<Job> = emptyList()
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private var clock: TextView? = null
    private var heart: TextView? = null
    private var heartZone: TextView? = null
    private var distanceValue: TextView? = null
    private var pauseSlider: PauseSliderView? = null
    private var spotHeartCaption: TextView? = null
    private var resumed = false
    private var heartDashboardVisible = false
    private var caption: TextView? = null
    private var headline: TextView? = null
    private var page = Page.HOME
    private var recapId: String? = null
    private var recapHeat: Bitmap? = null
    private var heatJob: Job? = null
    private var handledMatchId: String? = null
    private var fieldId: String? = null
    private var fromStart = false
    private var toVerify: PhonePitch? = null
    private var gpsJob: Job? = null
    private var gpsError = ""
    private var savingField = false
    private var historyLimit = 12
    private var editingItemId: String? = null
    private var deletingItem = false
    private var renderedPage: Page? = null
    private var pendingAction: String? = null
    private var layoutKey: List<Any?>? = null

    private val releaseHeartScreen = Runnable {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private val seconds = object : Runnable {
        override fun run() {
            if (!needsTick()) return
            val state = WearRecordingService.state.value
            spotHeartCaption.refreshText(heartMonitor.dashboardLabel())
            if (state.mode == RecordingMode.MATCH && !state.starting) {
                updateMatchReadings(state)
            }
            handler.postDelayed(this, 1000L)
        }
    }

    private fun needsTick() = resumed && (clock != null || spotHeartCaption != null)

    private fun TextView?.refreshText(value: String) {
        if (this != null && text.toString() != value) text = value
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            setBackgroundColor(Color.BLACK)
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val side = dp(if (resources.configuration.isScreenRound) 30 else 18)
            setPadding(side, dp(22), side, dp(22))
        }
        scroll.addView(content, android.widget.FrameLayout.LayoutParams(-1, -2))
        setContentView(scroll)
        scroll.post { scroll.windowInsetsController?.hide(WindowInsets.Type.statusBars()) }
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH)) {
            addLabel("PitchPulse", 22f, GRASS)
            addLabel("请将此版本安装到 Wear OS 手表", 14f, TEXT)
        }
    }

    override fun onStart() {
        super.onStart()
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH)) return
        jobs = listOf(
            scope.launch { WearRecordingService.state.collect(::render) },
            scope.launch { sync.pitch.collect { render(WearRecordingService.state.value) } },
            scope.launch { sync.message.collect { render(WearRecordingService.state.value) } },
            scope.launch { sync.pitches.collect { render(WearRecordingService.state.value) } },
            scope.launch { sync.history.collect { render(WearRecordingService.state.value) } },
            scope.launch { sync.draftPitch.collect { render(WearRecordingService.state.value) } },
            scope.launch { sync.heatUpdates.collect { loadCurrentHeat() } },
        )
        sync.refresh(sendPending = true)
    }

    override fun onStop() {
        handler.removeCallbacks(seconds)
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        gpsJob?.cancel()
        if (page == Page.GPS) page = Page.PICK
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH)) return
        resumed = true
        render(WearRecordingService.state.value)
        if (page == Page.HOME && !canReadWearHeart()) {
            val preferences = getPreferences(MODE_PRIVATE)
            if (!preferences.getBoolean("askedHeartPermission", false)) {
                preferences.edit().putBoolean("askedHeartPermission", true).apply()
                requestPermissions(arrayOf(wearHeartPermission), 42)
            }
        }
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(seconds)
        updateHeartDashboard(false)
        super.onPause()
    }

    private fun updateHeartDashboard(visible: Boolean) {
        val canCapture = visible && canReadWearHeart()
        heartMonitor.showDashboard(canCapture)
        if (canCapture == heartDashboardVisible) return
        heartDashboardVisible = canCapture
        handler.removeCallbacks(releaseHeartScreen)
        if (canCapture) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            handler.postDelayed(releaseHeartScreen, 22_000L)
        } else releaseHeartScreen.run()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @Deprecated("Activity back navigation")
    override fun onBackPressed() {
        if (pauseSlider?.collapse() == true) return
        if (page != Page.HOME && WearRecordingService.state.value.mode == RecordingMode.IDLE) {
            back()
        } else super.onBackPressed()
    }

    private fun render(state: RecordingState) {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH)) return
        if (state.mode == RecordingMode.IDLE) {
            if (page == Page.CALIBRATION && sync.draftPitch.value != null) page = Page.REVIEW
            val saved = state.savedMatchId
            if (saved != null && saved != handledMatchId) {
                handledMatchId = saved
                if (sync.history.value.any { it.id == saved }) {
                    openRecap(saved)
                    return
                }
            }
        }
        val menu = when (page) {
            Page.PICK, Page.PITCHES -> sync.pitches.value
            Page.HISTORY, Page.RECAP -> sync.history.value
            else -> null
        }
        val key = listOf(state.mode, state.recordId, state.starting, state.ending, state.paused, state.capturingCorner,
            page, menu, recapId, historyLimit, fieldId, recapHeat, savingField, editingItemId, deletingItem,
            if (state.mode == RecordingMode.IDLE && page == Page.HOME) canReadWearHeart() else null)
        if (layoutKey != key) {
            val sameList = state.mode == RecordingMode.IDLE && page == renderedPage &&
                (page == Page.HISTORY || page == Page.PITCHES)
            val scrollY = if (sameList) scroll.scrollY else 0
            val animate = !sameList && layoutKey != null && ValueAnimator.areAnimatorsEnabled()
            layoutKey = key
            renderedPage = page.takeIf { state.mode == RecordingMode.IDLE }
            content.animate().cancel()
            content.alpha = 1f
            content.translationY = 0f
            content.removeAllViews()
            val dashboard = state.mode == RecordingMode.MATCH || (state.mode == RecordingMode.IDLE && page == Page.HOME)
            val side = dp(if (!resources.configuration.isScreenRound) 18 else if (dashboard) 25 else 30)
            content.setPadding(side, dp(if (dashboard) 15 else 22), side, dp(if (dashboard) 15 else 22))
            scroll.setBackgroundColor(if (dashboard) DASHBOARD else Color.BLACK)
            clock = null
            heart = null
            heartZone = null
            distanceValue = null
            pauseSlider = null
            spotHeartCaption = null
            caption = null
            headline = null
            when (state.mode) {
                RecordingMode.IDLE -> when (page) {
                    Page.HOME -> home()
                    Page.CALIBRATION -> calibrationMenu()
                    Page.REVIEW -> calibrationReview()
                    Page.PICK, Page.PITCHES -> pitchMenu()
                    Page.GPS -> gpsCheck()
                    Page.GPS_FAILED -> gpsFailed()
                    Page.OWN_HALF -> chooseOwnHalf()
                    Page.HISTORY -> historyMenu()
                    Page.RECAP -> recap()
                }
                RecordingMode.MATCH -> match(state)
                RecordingMode.CORNERS, RecordingMode.PERIMETER -> calibration(state)
            }
            if (sameList) {
                scroll.post { if (layoutKey == key) scroll.scrollTo(0, scrollY) }
            } else scroll.scrollTo(0, 0)
            if (animate) {
                content.alpha = .76f
                content.animate().alpha(1f).setDuration(150L)
                    .setInterpolator(android.view.animation.PathInterpolator(0.23f, 1f, 0.32f, 1f)).start()
            }
        }
        updateHeartDashboard(resumed && state.mode == RecordingMode.IDLE && page == Page.HOME)
        if (needsTick()) {
            if (!handler.hasCallbacks(seconds)) handler.post(seconds)
        } else handler.removeCallbacks(seconds)
        when (state.mode) {
            RecordingMode.IDLE -> {
                if (page == Page.HOME) {
                    val message = sync.message.value.ifBlank { state.message }
                    caption?.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
                    caption.refreshText(message)
                }
                if (page == Page.CALIBRATION) caption.refreshText(state.message)
            }
            RecordingMode.MATCH -> {
                updateMatchReadings(state)
                caption.refreshText(state.message.ifBlank {
                    when {
                        state.ending -> "正在保存"
                        state.paused -> "计时已停止"
                        state.fixes == 0 -> "等待 GPS 定位"
                        else -> "GPS 已采集 · ${state.fixes} 点"
                    }
                })
            }
            else -> {
                headline.refreshText(if (state.mode == RecordingMode.CORNERS) "${state.fixes} / 4" else "${state.fixes} 个点")
                caption.refreshText(state.message.ifBlank {
                    state.accuracy?.let { "GPS %.1f m".format(Locale.getDefault(), it) } ?: "正在搜星"
                })
            }
        }
    }

    private fun home() {
        val brand = LinearLayout(this).apply { gravity = Gravity.CENTER }
        brand.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_watch_pitch)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        brand.addView(label("PitchPulse", 24f, TEXT, bold = true).apply { letterSpacing = -.04f })
        content.addView(brand, LinearLayout.LayoutParams(-1, -2))
        if (canReadWearHeart()) {
            spotHeartCaption = addLabel(heartMonitor.dashboardLabel(), 12f, MUTED)
        } else {
            addButton("开启心率", DASHBOARD_CARD) { requestPermissions(arrayOf(wearHeartPermission), 42) }
        }
        addDashboardButton("直接记录", primary = true) { permissionThen(WearRecordingService.START_MATCH_PENDING_PITCH) }
        addDashboardButton("选场开赛") { show(Page.PICK) }
        dashboardButtons("我的球场", "比赛记录", { show(Page.PITCHES) }, { openHistory(null) })
        caption = addLabel("", 12f, MUTED, margin = 4)
    }

    private fun calibrationMenu() {
        addLabel("新建球场", 19f, TEXT, bold = true)
        addButton("角旗四点", GRASS) { permissionThen(WearRecordingService.START_CORNERS) }
        addButton("绕边线一圈", CARD) { permissionThen(WearRecordingService.START_PERIMETER) }
        caption = addLabel("", 12f, MUTED, margin = 4)
        addButton("返回", CARD, ::back)
    }

    private fun pitchMenu() {
        val picking = page == Page.PICK
        addLabel(if (picking) "选择球场" else "我的球场", 19f, TEXT, bold = true)
        if (picking) addButton("直接记录，赛后定场", CARD) { permissionThen(WearRecordingService.START_MATCH_PENDING_PITCH) }
        val catalog = sync.pitches.value
        if (catalog.isEmpty()) addLabel("还没有已保存的球场", 12f, MUTED, margin = 5)
        for (field in catalog) {
            if (picking) addButton(field.name, CARD) { verify(field) }
            else addEditableRow(field.id, field.name, { openHistory(field.id) }) { confirmPitchDelete(field) }
        }
        addButton("新建球场", GRASS) {
            fromStart = picking
            sync.draftPitch.value = null
            show(Page.CALIBRATION)
        }
        addButton(if (editingItemId == null) "返回" else "完成编辑", CARD, ::back)
    }

    private fun calibrationReview() {
        val field = sync.draftPitch.value ?: return
        val pitch = field.geometry ?: return
        addLabel("确认球场", 17f, TEXT, bold = true)
        addPitchDiagram()
        addLabel("%d × %d 米 · %d 人制".format(pitch.lengthMeters.toInt(), pitch.widthMeters.toInt(), pitch.pitchType),
            12f, MUTED, margin = 4)
        addButton(if (savingField) "正在保存" else if (fromStart) "保存并核验" else "保存球场", GRASS) {
            savingField = true
            render(WearRecordingService.state.value)
            scope.launch {
                val saved = runCatching { sync.savePitch(field) }.getOrDefault(false)
                savingField = false
                if (saved) {
                    if (fromStart) verify(field) else openHistory(field.id)
                    sync.draftPitch.value = null
                } else {
                    render(WearRecordingService.state.value)
                    AlertDialog.Builder(this@WearMainActivity).setMessage("无法保存球场，请检查剩余空间。")
                        .setPositiveButton("知道了", null).show()
                }
            }
        }.isEnabled = !savingField
        addButton("重新标定", CARD, ::back).isEnabled = !savingField
    }

    private fun verify(field: PhonePitch) {
        toVerify = field
        if (field.geometry == null) showGpsFailure("球场范围待手机同步")
        else permissionThen(WearRecordingService.START_MATCH)
    }

    private fun gpsCheck() {
        addLabel("核验球场", 17f, TEXT, bold = true)
        addLabel(toVerify?.name.orEmpty(), 13f, GRASS, margin = 5)
        addLabel("正在读取手表 GPS", 12f, MUTED, margin = 5)
        addButton("返回选场", CARD, ::back)
    }

    private fun gpsFailed() {
        addLabel("选择球场失败", 17f, TEXT, bold = true)
        addLabel(gpsError, 13f, MUTED, margin = 6)
        addButton("重新核验", GRASS) {
            val field = sync.pitches.value.firstOrNull { it.id == toVerify?.id }
            if (field != null) verify(field) else show(Page.PICK)
        }
        addButton("返回选场", CARD, ::back)
    }

    private fun chooseOwnHalf() {
        val field = toVerify ?: return
        val pitch = field.geometry ?: return
        addLabel("点选我方半场", 17f, TEXT, bold = true)
        addLabel(field.name, 13f, MUTED, margin = 5)
        addPitchDiagram(pitch = pitch) { onRight ->
            if (sync.pitches.value.none { it.geometry == pitch }) {
                showGpsFailure("球场范围已更新，请重新选择")
                return@addPitchDiagram
            }
            fieldId = null
            historyLimit = 12
            show(Page.HOME)
            launchRecording(WearRecordingService.START_MATCH, field.id, onRight)
        }
        addButton("返回选场", CARD, ::back)
    }

    private fun showGpsFailure(reason: String) {
        gpsError = reason
        layoutKey = null
        show(Page.GPS_FAILED)
    }

    private fun openHistory(pitchId: String?) {
        fieldId = pitchId
        historyLimit = 12
        editingItemId = null
        show(Page.HISTORY)
    }

    private fun historyMenu() {
        addLabel(sync.pitches.value.firstOrNull { it.id == fieldId }?.name ?: "比赛记录", 18f, TEXT, bold = true)
        val history = sync.history.value.filter { fieldId == null || it.pitchId == fieldId }
        if (history.isEmpty()) addLabel("还没有已保存的比赛", 12f, MUTED, margin = 5)
        for (item in history.take(historyLimit)) addHistoryRow(item)
        if (history.size > historyLimit) addButton("更早记录", CARD) { historyLimit += 12; show(Page.HISTORY) }
        addButton(if (editingItemId == null) "返回" else "完成编辑", CARD, ::back)
    }

    private fun addHistoryRow(item: WearMatchSummary) {
        val timeLabel = "${shortDate(item.start)} · ${formatTime(item.duration)}"
        addEditableRow(item.id, timeLabel, { openRecap(item.id) }) {
            val name = item.pitch.ifBlank { "比赛记录" }
            confirmDeletion("删除这场比赛？", "$name · $timeLabel\n手表立即移除，手机连接并同步后也会移除。") {
                sync.deleteFromWatch(item.id)
            }
        }
    }

    private fun addEditableRow(id: String, label: String, open: () -> Unit, delete: () -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        content.addView(row, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(5) })
        val entry = button(label, CARD) { if (!deletingItem) open() }
        entry.setOnLongClickListener {
            if (!deletingItem) {
                editingItemId = id
                render(WearRecordingService.state.value)
            }
            true
        }
        row.addView(entry, LinearLayout.LayoutParams(0, -1, 1f))
        if (editingItemId == id) {
            val trash = ImageButton(this).apply {
                setImageResource(android.R.drawable.ic_menu_delete)
                imageTintList = ColorStateList.valueOf(DELETE_RED)
                background = RippleDrawable(ColorStateList.valueOf(0x40FF5759), GradientDrawable().apply {
                    setColor(0xFF3B181B.toInt())
                    cornerRadius = dp(24).toFloat()
                }, null)
                contentDescription = "删除 $label"
                isEnabled = !deletingItem
                setOnClickListener { delete() }
            }
            row.addView(trash, LinearLayout.LayoutParams(dp(48), -1).apply { marginStart = dp(5) })
        }
    }

    private fun confirmPitchDelete(field: PhonePitch) {
        val count = sync.history.value.count { it.pitchId == field.id }
        val details = if (count == 0) "球场和该球场的比赛记录会在两端删除。"
            else "将删除球场及手表上的 $count 场关联比赛。手机同步后也会删除该球场及关联比赛。"
        confirmDeletion("删除这个球场？", "${field.name}\n$details") {
            sync.deletePitchFromWatch(field.id)
        }
    }

    private fun confirmDeletion(title: String, message: String, delete: suspend () -> Unit) {
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton("取消", null)
            .setPositiveButton("确认删除") { _, _ ->
                deletingItem = true
                render(WearRecordingService.state.value)
                scope.launch {
                    val removed = runCatching { delete() }.isSuccess
                    deletingItem = false
                    if (removed) editingItemId = null
                    else Toast.makeText(this@WearMainActivity, "暂时无法删除，请重试", Toast.LENGTH_SHORT).show()
                    render(WearRecordingService.state.value)
                }
            }.show()
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE).requestFocus()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setTextColor(DELETE_RED)
    }

    private fun openRecap(id: String) {
        recapId = id
        recapHeat = null
        show(Page.RECAP)
        loadCurrentHeat()
        sync.requestHeat(id)
    }

    private fun loadCurrentHeat() {
        val id = recapId ?: return
        if (page != Page.RECAP) return
        heatJob?.cancel()
        heatJob = scope.launch {
            val image = sync.loadHeat(id)
            if (id == recapId && page == Page.RECAP && (image != null || recapHeat != null)) {
                recapHeat = image
                render(WearRecordingService.state.value)
            }
        }
    }

    private fun recap() {
        val item = sync.history.value.firstOrNull { it.id == recapId }
        addLabel(item?.pitch?.ifBlank { "本场比赛" } ?: "本场比赛", 16f, TEXT, bold = true)
        if (item != null) {
            addLabel(shortDate(item.start) + " · " + formatTime(item.duration), 13f, GRASS, margin = 6)
            val image = recapHeat
            if (image != null) {
                addLabel("活动热区", 12f, TEXT, bold = true, margin = 6)
                if (item.directionsAligned) addLabel("我方在左 · 向右进攻", 11f, MUTED, margin = 4)
                addPitchDiagram(image)
            } else {
                val heatStatus = when {
                    item.heatAvailable -> "活动热区 · 等待手机同步"
                    item.pitchId == null && !item.needsMoreFixes -> "同步后在手机上选球场"
                    else -> "暂无可用热区"
                }
                addLabel(heatStatus, 12f, MUTED, margin = 6)
            }
            addLabel("平均心率 ${item.heart.takeIf { it > 0 } ?: "—"}", 13f, TEXT, margin = 5)
            addLabel("最高心率 ${item.maxHeart.takeIf { it > 0 } ?: "—"}", 13f, TEXT)
            addLabel(item.meters?.let { "%.2f km · %d 次冲刺".format(Locale.ROOT, it / 1000, item.sprints ?: 0) }
                ?: "暂无跑动统计", 12f, MUTED, margin = 6)
            item.speedKmh?.let { addLabel("最高 %.1f km/h".format(Locale.ROOT, it), 12f, MUTED) }
            if (item.needsMoreFixes) addLabel("GPS 点不足，记录保存在手表", 11f, MUTED, margin = 5)
        }
        addButton("返回记录", CARD) { show(Page.HISTORY) }
    }

    private fun back() {
        when (page) {
            Page.CALIBRATION -> show(if (fromStart) Page.PICK else Page.PITCHES)
            Page.REVIEW -> if (!savingField) {
                sync.draftPitch.value = null
                show(Page.CALIBRATION)
            }
            Page.GPS, Page.GPS_FAILED, Page.OWN_HALF -> {
                gpsJob?.cancel()
                show(Page.PICK)
            }
            Page.HISTORY, Page.PITCHES -> {
                if (editingItemId != null) {
                    editingItemId = null
                    render(WearRecordingService.state.value)
                } else show(if (page == Page.HISTORY && fieldId != null) Page.PITCHES else Page.HOME)
            }
            Page.RECAP -> show(Page.HISTORY)
            else -> show(Page.HOME)
        }
    }

    private fun show(next: Page) {
        if (next != page) editingItemId = null
        page = next
        render(WearRecordingService.state.value)
    }

    private fun match(state: RecordingState) {
        val status = when {
            state.starting -> "正在启动"
            state.ending -> "正在保存"
            state.paused -> "已暂停"
            else -> "比赛中"
        }
        val statusColor = if (state.paused) HONEY else MINT
        val chip = label("$status · " + when {
            state.pitchId == null && state.half == 1 -> "待定球场"
            state.half == 2 -> "下半场"
            else -> "上半场"
        }, 11f, statusColor, bold = true).apply {
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = dashboardShape(if (state.paused) 0xFF332A19.toInt() else DASHBOARD_CARD, 30)
        }
        content.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        clock = addLabel("0:00", 46f, TEXT, bold = true, numeric = true, margin = 2)
        caption = addLabel("", 11f, MUTED, margin = 3)
        val metrics = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val distanceColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val heartColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        metrics.addView(distanceColumn, LinearLayout.LayoutParams(0, -2, 1f))
        metrics.addView(View(this).apply { setBackgroundColor(DASHBOARD_BORDER) }, LinearLayout.LayoutParams(dp(1), dp(34)))
        metrics.addView(heartColumn, LinearLayout.LayoutParams(0, -2, 1f))
        distanceColumn.addView(label("实时里程 · km", 10f, MUTED))
        distanceValue = label("—", 23f, TEXT, bold = true, numeric = true).also { distanceColumn.addView(it) }
        heartZone = label("心率", 10f, MUTED).also { heartColumn.addView(it) }
        heart = label("—", 23f, TEXT, bold = true, numeric = true).also { heartColumn.addView(it) }
        content.addView(metrics, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
        if (state.starting) {
            addDashboardButton("取消") { command(WearRecordingService.CANCEL) }
        } else if (!state.ending && state.paused) {
            dashboardButtons("继续", "结束",
                { chooseResumeDirection(WearRecordingService.RESUME) },
                { confirm("结束本场？", "保存并同步") { command(WearRecordingService.SAVE) } },
                firstPrimary = true)
            if (state.half == 1) addDashboardButton("进入下半场") {
                chooseResumeDirection(WearRecordingService.SECOND_HALF)
            }
        } else if (!state.ending) {
            val slider = PauseSliderView(this,
                confirmPause = { confirm("暂停比赛？", "暂停") { command(WearRecordingService.PAUSE) } },
                onPause = { command(WearRecordingService.PAUSE) },
            )
            pauseSlider = slider
            content.addView(slider, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(5) })
        }
    }

    private fun updateMatchReadings(state: RecordingState) {
        val bpm = state.currentHeartRate()
        val intensity = heartIntensity(bpm)
        clock.refreshText(formatTime(state.elapsedNow()))
        heart.refreshText(if (bpm > 0) bpm.toString() else "—")
        heartZone.refreshText(intensity.label)
        heart?.let { if (it.currentTextColor != intensity.color) it.setTextColor(intensity.color) }
        heartZone?.let {
            val color = if (intensity == HeartIntensity.UNKNOWN) MUTED else intensity.color
            if (it.currentTextColor != color) it.setTextColor(color)
        }
        distanceValue.refreshText(state.distanceMeters?.let { "%.2f".format(Locale.ROOT, it / 1000.0) } ?: "—")
    }

    private fun chooseResumeDirection(action: String) {
        AlertDialog.Builder(this).setTitle("继续比赛")
            .setItems(arrayOf("保持原样", "已换边")) { _, selected -> command(action, switchedEnds = selected == 1) }
            .setNegativeButton("返回", null)
            .show()
    }

    private fun calibration(state: RecordingState) {
        val corners = state.mode == RecordingMode.CORNERS
        addLabel(if (corners) "四角标定" else "绕边线标定", 16f, TEXT, bold = true)
        headline = addLabel("", 26f, GRASS, numeric = true)
        caption = addLabel("", 12f, MUTED)
        if (!state.ending) {
            if (corners) {
                addButton(if (state.capturingCorner) "采集中" else "记下角旗", GRASS) { command(WearRecordingService.CORNER) }
                    .isEnabled = !state.capturingCorner
            } else {
                addButton("完成一圈", GRASS) { command(WearRecordingService.SAVE) }
            }
            addButton("取消", CARD) { confirm("取消本次标定？", "取消标定") { command(WearRecordingService.CANCEL) } }
        }
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false, numeric: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            gravity = Gravity.CENTER
            setTextColor(color)
            typeface = Typeface.create(if (numeric) "sans-serif-condensed" else "sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
            includeFontPadding = false
        }

    private fun addLabel(text: String, size: Float, color: Int, bold: Boolean = false, numeric: Boolean = false, margin: Int = 0) =
        label(text, size, color, bold, numeric).also {
            content.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(margin) })
        }

    private fun dashboardShape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (color != MINT) setStroke(dp(1), DASHBOARD_BORDER)
    }

    private fun dashboardButton(text: String, primary: Boolean, click: () -> Unit) =
        button(text, if (primary) GRASS else CARD, click).apply {
            background = RippleDrawable(
                ColorStateList.valueOf(if (primary) 0x30111D14 else 0x30D8F6DE),
                dashboardShape(if (primary) MINT else DASHBOARD_CARD, 13),
                null,
            )
            if (primary) setTextColor(0xFF112419.toInt())
        }

    private fun addDashboardButton(text: String, primary: Boolean = false, click: () -> Unit) {
        content.addView(dashboardButton(text, primary, click), LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(4) })
    }

    private fun dashboardButtons(first: String, second: String, left: () -> Unit, right: () -> Unit, firstPrimary: Boolean = false) {
        val row = LinearLayout(this)
        row.addView(dashboardButton(first, firstPrimary, left), LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(3) })
        row.addView(dashboardButton(second, false, right), LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(3) })
        content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
    }

    private fun addButton(label: String, color: Int, click: () -> Unit): Button =
        button(label, color, click).also {
            content.addView(it, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(5) })
        }

    private fun button(label: String, color: Int, click: () -> Unit) = Button(this).apply {
        text = label
        textSize = 13f
        isAllCaps = false
        setPadding(dp(4), 0, dp(4), 0)
        setTextColor(if (color == GRASS) Color.BLACK else TEXT)
        background = RippleDrawable(ColorStateList.valueOf(0x33ffffff), GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(30).toFloat()
        }, null)
        setOnClickListener { click() }
    }

    private fun permissionThen(action: String) {
        pendingAction = action
        val wanted = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (action == WearRecordingService.START_MATCH || action == WearRecordingService.START_MATCH_PENDING_PITCH) {
            wanted += Manifest.permission.ACTIVITY_RECOGNITION
            wanted += wearHeartPermission
        }
        if (wanted.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) requestPermissions(wanted.toTypedArray(), 41)
        else startRequested()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 41) startRequested()
        if (requestCode == 42) render(WearRecordingService.state.value)
    }

    private fun startRequested() {
        val action = pendingAction ?: return
        pendingAction = null
        if ((action == WearRecordingService.START_MATCH || action == WearRecordingService.START_MATCH_PENDING_PITCH) &&
            checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
            AlertDialog.Builder(this).setMessage("请允许身体活动权限，手表才能开始比赛记录。")
                .setPositiveButton("知道了", null).show()
            return
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            sync.message.value = ""
            if (action == WearRecordingService.START_MATCH) {
                val field = toVerify ?: return
                val pitch = field.geometry ?: return
                show(Page.GPS)
                gpsJob?.cancel()
                gpsJob = scope.launch {
                    val problem = verifyCurrentPosition(pitch)
                    if (problem != null) {
                        showGpsFailure(problem)
                    } else if (sync.pitches.value.none { it.geometry == pitch }) {
                        showGpsFailure("球场范围已更新，请重新选择")
                    } else {
                        show(Page.OWN_HALF)
                    }
                }
            } else {
                launchRecording(action)
            }
        } else {
            if (action == WearRecordingService.START_MATCH) showGpsFailure("请允许手表精确定位")
            else AlertDialog.Builder(this).setMessage("请允许精确定位，才能记录 GPS。")
                .setPositiveButton("知道了", null).show()
        }
    }

    private fun launchRecording(action: String, pitchId: String? = null, ownHalfOnRight: Boolean = false) {
        val intent = Intent(this, WearRecordingService::class.java).setAction(action)
            .putExtra(WearRecordingService.OWN_HALF_ON_RIGHT, ownHalfOnRight)
        if (pitchId != null) intent.putExtra(WearProtocol.PITCH_ID, pitchId)
        runCatching { startForegroundService(intent) }.onFailure {
            if (pitchId != null) showGpsFailure("运动服务启动失败，请重试")
            else AlertDialog.Builder(this).setMessage("无法启动定位，请重试。").setPositiveButton("知道了", null).show()
        }
    }

    private suspend fun verifyCurrentPosition(pitch: PitchConfig): String? {
        val locations = getSystemService(LocationManager::class.java)
        if (!locations.isProviderEnabled(LocationManager.GPS_PROVIDER)) return "请在手表上开启定位"
        var nearBoundary = false
        val result = withTimeoutOrNull(18_000L) {
            suspendCancellableCoroutine<PitchFixResult?> { continuation ->
                val startedAt = SystemClock.elapsedRealtimeNanos()
                var previousTime = startedAt
                var lastResult = PitchFixResult.UNCERTAIN
                var consecutive = 0
                val listener = object : LocationListener {
                    override fun onLocationChanged(fix: Location) {
                        if (!continuation.isActive || fix.elapsedRealtimeNanos <= previousTime ||
                            SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos > 5_000_000_000L || !fix.hasAccuracy()) return
                        previousTime = fix.elapsedRealtimeNanos
                        val current = verifyPitchFix(pitch, fix.latitude, fix.longitude, fix.accuracy)
                        if (current == PitchFixResult.UNCERTAIN && fix.accuracy <= WearProtocol.MAX_FIX_ACCURACY_METERS) nearBoundary = true
                        consecutive = if (current == lastResult) consecutive + 1 else 1
                        lastResult = current
                        if (current != PitchFixResult.UNCERTAIN && consecutive >= 2) {
                            locations.removeUpdates(this)
                            continuation.resume(current)
                        }
                    }
                }
                continuation.invokeOnCancellation { locations.removeUpdates(listener) }
                try {
                    locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper())
                } catch (_: SecurityException) {
                    continuation.resume(null)
                }
            }
        }
        return when (result) {
            PitchFixResult.INSIDE -> null
            PitchFixResult.OUTSIDE -> "当前位置不在球场范围内"
            else -> if (nearBoundary) "靠近球场边线，请走入场内再核验" else "GPS 精度不足，请到开阔处重试"
        }
    }

    private fun addPitchDiagram(
        heat: Bitmap? = null,
        pitch: PitchConfig? = null,
        onChooseHalf: ((Boolean) -> Unit)? = null,
    ) {
        val diagram = object : View(this@WearMainActivity) {
            private val field = RectF()
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val margin = dp(3).toFloat()
                field.set(margin, margin, width - margin, height - margin)
                paint.style = Paint.Style.FILL
                paint.color = 0xFF142B20.toInt()
                canvas.drawRect(field, paint)
                heat?.let { canvas.drawBitmap(it, null, field, paint) }
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1).toFloat()
                paint.color = 0xCCBDE9CA.toInt()
                canvas.drawRect(field, paint)
                canvas.drawLine(field.centerX(), field.top, field.centerX(), field.bottom, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(field.centerX(), field.centerY(), dp(2).toFloat(), paint)
                paint.style = Paint.Style.STROKE
                canvas.drawCircle(field.centerX(), field.centerY(), field.height() * 0.14f, paint)
                val depth = field.width() * 0.16f
                val halfBox = field.height() * 0.30f
                canvas.drawRect(field.left, field.centerY() - halfBox, field.left + depth, field.centerY() + halfBox, paint)
                canvas.drawRect(field.right - depth, field.centerY() - halfBox, field.right, field.centerY() + halfBox, paint)
            }
        }
        diagram.contentDescription = if (heat == null) "球场范围示意图" else "本场球员活动热区图"
        val fieldView = if (pitch != null && onChooseHalf != null) FrameLayout(this).apply {
            addView(diagram, FrameLayout.LayoutParams(-1, -1))
            diagram.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(LinearLayout(this@WearMainActivity).apply {
                setPadding(dp(5), dp(8), dp(5), dp(8))
                for (onRight in listOf(false, true)) {
                    val end = pitch.goalCompassLabel(onRight)
                    val side = if (onRight) "右" else "左"
                    addView(button("$side 半场\n${end}端", CARD) { onChooseHalf(onRight) }.apply {
                        contentDescription = "${side}半场，${end}端，设为我方半场"
                        background.alpha = 205
                    }, LinearLayout.LayoutParams(0, -1, 1f).apply {
                        marginStart = dp(4)
                        marginEnd = dp(4)
                    })
                }
            }, FrameLayout.LayoutParams(-1, -1))
        } else diagram
        content.addView(fieldView, LinearLayout.LayoutParams(-1, dp(86)).apply { topMargin = dp(4) })
    }

    private fun command(action: String, switchedEnds: Boolean = false) =
        startService(Intent(this, WearRecordingService::class.java).setAction(action)
            .putExtra(WearRecordingService.SWITCHED_ENDS, switchedEnds))
    private fun confirm(title: String, action: String, click: () -> Unit) {
        AlertDialog.Builder(this).setMessage(title).setPositiveButton(action) { _, _ -> click() }
            .setNegativeButton("返回", null).show()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun formatTime(ms: Long) = "%d:%02d".format(Locale.ROOT, ms / 60_000, ms / 1000 % 60)
    private fun shortDate(ms: Long) = SimpleDateFormat("MM-dd", Locale.ROOT).format(Date(ms))

    private companion object {
        const val GRASS = 0xFF30D158.toInt()
        const val TEXT = 0xFFF5F6F5.toInt()
        const val MUTED = 0xFF9CA6A1.toInt()
        const val CARD = 0xFF1B1D1C.toInt()
        const val HEART = 0xFFFF5376.toInt()
        const val DELETE_RED = 0xFFFF6668.toInt()
        const val DASHBOARD = 0xFF0D1510.toInt()
        const val DASHBOARD_CARD = 0xFF1A2B21.toInt()
        const val DASHBOARD_BORDER = 0xFF3B5343.toInt()
        const val MINT = 0xFFB5F59C.toInt()
        const val HONEY = 0xFFFFD88D.toInt()
    }
}
