package com.pitchpulse.app.data.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.pitchpulse.app.data.model.MatchRecord
import com.pitchpulse.app.data.model.MatchStats
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.domain.algorithm.PitchMarkings
import com.pitchpulse.app.domain.algorithm.ProjectedPoint
import com.pitchpulse.app.ui.detail.MatchSegment
import com.pitchpulse.app.ui.detail.computePitchThirdShares
import com.pitchpulse.app.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.UUID
import kotlin.coroutines.resume

/** Renders the post-match report as one tall bitmap and saves it to the system gallery. */
object ReportExporter {

    private const val W = 1080
    private const val PAD = 48f

    private val BG = Color.parseColor("#000000")
    private val CARD = Color.parseColor("#1C1C1E")
    private val TRACK = Color.parseColor("#2C2C2E")
    private val GREEN = Color.parseColor("#30D158")
    private val CYAN = Color.parseColor("#64D2FF")
    private val SKY = Color.parseColor("#0A84FF")
    private val AMBER = Color.parseColor("#FF9F0A")
    private val HEART = Color.parseColor("#FF375F")
    private val TEXT = Color.parseColor("#FFFFFF")
    private val MUTED = Color.parseColor("#8E8E93")
    private val ZONE_COLORS = intArrayOf(
        CYAN, GREEN, Color.parseColor("#FFD60A"), AMBER, HEART,
    )

    data class Input(
        val match: MatchRecord,
        val pitch: PitchConfig,
        val stats: MatchStats,
        val segmentLabel: String,
        val swapEnabled: Boolean,
        val heatmap: Bitmap?,
        val sprintThresholdKmh: Float,
        val projected: List<ProjectedPoint> = emptyList(),
    )

    suspend fun render(input: Input): Bitmap = withContext(Dispatchers.Default) {
        val pitchW = W - 2 * PAD
        val aspect = (input.pitch.widthMeters / input.pitch.lengthMeters).coerceIn(0.4f, 0.9f)
        val pitchH = pitchW * aspect
        val zonesH = 5 * 64f + 90f
        val chartH = 420f
        val metricsH = 2 * 170f + 20f
        val thirdsH = 210f
        val speedH = 210f
        val legendH = 24f
        val hasProjected = input.projected.isNotEmpty()
        val extraH = if (hasProjected) (thirdsH + 40f + speedH + 40f) else 0f
        val height = (PAD + 190f + pitchH + 50f + legendH + metricsH + 40f + extraH + zonesH + 40f + chartH + 130f).toInt()

        val bmp = Bitmap.createBitmap(W, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(BG)

        val title = paint(TEXT, 54f, bold = true)
        val sub = paint(MUTED, 30f)
        val mono = paint(TEXT, 56f, bold = true, mono = true)
        val label = paint(MUTED, 28f)

        // Header
        var y = PAD + 50f
        c.drawText("PitchPulse 赛后战报", PAD, y, title)
        y += 52f
        val r = input.match
        c.drawText("${Formatters.dateTime(r.startTime)} · ${input.pitch.name}", PAD, y, sub)
        y += 42f
        val tags = buildList {
            add("${input.pitch.pitchType} 人制")
            r.position?.let { add(it.label) }
            add(input.segmentLabel)
            if (input.swapEnabled) add("换边校正")
        }.joinToString(" · ")
        c.drawText(tags, PAD, y, paint(GREEN, 30f, bold = true))
        y += 46f

        // Pitch + heatmap
        val pitchRect = RectF(PAD, y, PAD + pitchW, y + pitchH)
        AndroidPitchPainter.drawGrass(c, pitchRect)
        input.heatmap?.let {
            val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            c.drawBitmap(it, null, pitchRect, p)
        }
        val pitchMarkings = PitchMarkings.forPitch(input.pitch.pitchType, input.pitch.lengthMeters, input.pitch.widthMeters)
        AndroidPitchPainter.drawLines(c, pitchRect, pitchMarkings)
        AndroidPitchPainter.drawHeatmapLegendBar(c, RectF(PAD, y + pitchH + 14f, PAD + pitchW, y + pitchH + 32f))
        y += pitchH + 74f

        // Metrics 2 x 4
        val s = input.stats
        val metrics = listOf(
            "总里程" to "${Formatters.km(s.totalDistanceMeters)} km",
            "消耗热量" to "${s.caloriesKcal} kcal",
            "平均心率" to if (s.avgHr > 0) "${s.avgHr} bpm" else "无数据",
            "最高心率" to if (s.maxHr > 0) "${s.maxHr} bpm" else "无数据",
            "血氧 SpO2" to if (s.avgSpo2 > 0) "${s.avgSpo2}%" else "静息测",
            "最高时速" to "${Formatters.oneDecimal(s.maxSpeedKmh)} km/h",
            "冲刺次数" to "${s.sprintCount} 次",
            "高强度跑" to "${Formatters.meters(s.highIntensityDistanceMeters)} m",
        )
        val cellGap = 20f
        val cellW = (W - 2 * PAD - 3 * cellGap) / 4f
        val cellH = 170f
        metrics.forEachIndexed { i, (k, v) ->
            val col = i % 4
            val row = i / 4
            val left = PAD + col * (cellW + cellGap)
            val top = y + row * (cellH + cellGap)
            card(c, RectF(left, top, left + cellW, top + cellH))
            c.drawText(k, left + 22f, top + 52f, label)
            fitText(c, v, left + 22f, top + 124f, cellW - 44f, mono)
        }
        y += metricsH + 40f

        if (hasProjected) {
            val shares = computePitchThirdShares(input.projected, pitchMarkings)
            card(c, RectF(PAD, y, W - PAD, y + thirdsH))
            c.drawText("球场三区活动占比（按大禁区矩形划分）", PAD + 28f, y + 56f, paint(TEXT, 32f, bold = true))
            drawSegmentedBreakdown(
                c = c,
                top = y,
                items = listOf(
                    SegmentSlice("己方禁区", shares.own, SKY),
                    SegmentSlice("禁区外", shares.midfield, GREEN),
                    SegmentSlice("对方禁区", shares.attack, AMBER),
                ),
            )
            y += thirdsH + 40f

            // Speed intensity distribution
            val sprintSpeedMs = (input.sprintThresholdKmh / 3.6f).coerceAtLeast(4.1f)
            var walkW = 0f
            var jogW = 0f
            var highW = 0f
            var sprintW = 0f
            for (pt in input.projected) {
                val w = pt.weight.coerceIn(0.2f, 5.0f)
                when {
                    pt.speedMs < 2.0f -> walkW += w
                    pt.speedMs < 4.0f -> jogW += w
                    pt.speedMs < sprintSpeedMs -> highW += w
                    else -> sprintW += w
                }
            }
            val speedTotal = (walkW + jogW + highW + sprintW).coerceAtLeast(1f)
            card(c, RectF(PAD, y, W - PAD, y + speedH))
            c.drawText("速度强度分布", PAD + 28f, y + 56f, paint(TEXT, 32f, bold = true))
            drawSegmentedBreakdown(
                c = c,
                top = y,
                items = listOf(
                    SegmentSlice("走动", walkW / speedTotal, MUTED),
                    SegmentSlice("慢跑", jogW / speedTotal, CYAN),
                    SegmentSlice("高速跑", highW / speedTotal, GREEN),
                    SegmentSlice("冲刺", sprintW / speedTotal, AMBER),
                ),
            )
            y += speedH + 40f
        }

        // HR zones
        card(c, RectF(PAD, y, W - PAD, y + zonesH))
        c.drawText("心率区间分布（最大心率百分比）", PAD + 28f, y + 56f, paint(TEXT, 32f, bold = true))
        var zy = y + 100f
        val barLeft = PAD + 150f
        val barRight = W - PAD - 230f
        val names = listOf("Z1 50-60%", "Z2 60-70%", "Z3 70-80%", "Z4 80-90%", "Z5 90%+")
        for (i in 4 downTo 0) {
            val share = s.hrZones.share(i)
            c.drawText(names[i].substring(0, 2), PAD + 28f, zy + 30f, paint(ZONE_COLORS[i], 30f, bold = true))
            val track = RectF(barLeft, zy + 2f, barRight, zy + 36f)
            c.drawRoundRect(track, 17f, 17f, paint(TRACK, 0f))
            val fillW = (barRight - barLeft) * share
            val fillRight = if (share > 0f) (barLeft + fillW).coerceAtLeast(barLeft + 34f).coerceAtMost(barRight) else barLeft
            if (share > 0f) {
                c.drawRoundRect(RectF(barLeft, zy + 2f, fillRight, zy + 36f), 17f, 17f, paint(ZONE_COLORS[i], 0f))
            }
            val pctStr = Formatters.percent(share)
            if (fillW >= 96f) {
                val onBarCol = if (i == 1 || i == 2) Color.parseColor("#0A0D0B") else TEXT
                val pctPaint = paint(onBarCol, 22f, bold = true, mono = true).apply { textAlign = Paint.Align.RIGHT }
                c.drawText(pctStr, fillRight - 14f, zy + 27f, pctPaint)
            } else {
                val afterX = (if (share > 0f) fillRight else barLeft) + 12f
                c.drawText(pctStr, afterX, zy + 27f, paint(TEXT, 22f, bold = true, mono = true))
            }
            val txt = "${Formatters.minutes(s.hrZones.zonesMs[i])} 分钟"
            c.drawText(txt, barRight + 20f, zy + 30f, paint(TEXT, 26f, mono = true))
            zy += 64f
        }
        y += zonesH + 40f

        // 5-minute distance chart
        card(c, RectF(PAD, y, W - PAD, y + chartH))
        val chartTitle = if (input.segmentLabel.startsWith(MatchSegment.FULL.label)) "每 5 分钟跑动距离" else "全场每 5 分钟跑动距离"
        c.drawText(chartTitle, PAD + 28f, y + 56f, paint(TEXT, 32f, bold = true))
        val segs = s.segments
        if (segs.isNotEmpty()) {
            val chartLeft = PAD + 115f
            val chartRight = W - PAD - 28f
            val chartTop = y + 96f
            val chartBottom = y + chartH - 64f
            val maxV = ((segs.maxOf { it.distanceMeters }.coerceAtLeast(100f) / 100f).toInt() + 1) * 100f
            val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = TRACK
                strokeWidth = 2f
            }
            val yLabPaint = paint(MUTED, 22f, mono = true)
            for (k in 0..2) {
                val frac = k / 2f
                val gy = chartBottom - (chartBottom - chartTop) * frac
                c.drawLine(chartLeft, gy, chartRight, gy, gridPaint)
                val vStr = "${(maxV * frac).toInt()}m"
                c.drawText(vStr, PAD + 24f, gy + 8f, yLabPaint)
            }
            val slot = (chartRight - chartLeft) / segs.size
            segs.forEachIndexed { i, seg ->
                val h = (chartBottom - chartTop) * seg.distanceMeters / maxV
                val left = chartLeft + i * slot + slot * 0.15f
                c.drawRoundRect(RectF(left, chartBottom - h, left + slot * 0.7f, chartBottom), 6f, 6f, paint(GREEN, 0f))
                val step = if (segs.size > 12) 2 else 1
                if (i % step == 0) {
                    c.drawText("${seg.startMinute}'", left, chartBottom + 36f, paint(MUTED, 22f, mono = true))
                }
            }
        }
        y += chartH + 60f

        c.drawText(
            "有效时长 ${Formatters.duration(s.effectiveDurationMs)} · 冲刺阈值 ${Formatters.oneDecimal(input.sprintThresholdKmh)} km/h · 生成于 PitchPulse",
            PAD, y, paint(MUTED, 24f),
        )
        bmp
    }

    private data class SegmentSlice(val label: String, val share: Float, val color: Int)

    private fun drawSegmentedBreakdown(c: Canvas, top: Float, items: List<SegmentSlice>) {
        val barLeft = PAD + 28f
        val barRight = W - PAD - 28f
        val barTop = top + 92f
        val barBottom = top + 120f
        val gap = 6f
        val nonZero = items.filter { it.share > 0.005f }
        c.drawRoundRect(RectF(barLeft, barTop, barRight, barBottom), 14f, 14f, paint(TRACK, 0f))
        if (nonZero.isNotEmpty()) {
            val totalGap = gap * (nonZero.size - 1)
            val usableW = (barRight - barLeft - totalGap).coerceAtLeast(0f)
            val shareSum = nonZero.sumOf { it.share.toDouble() }.toFloat().coerceAtLeast(1e-5f)
            var x = barLeft
            nonZero.forEachIndexed { idx, item ->
                val segW = if (idx == nonZero.lastIndex) (barRight - x).coerceAtLeast(0f) else usableW * (item.share / shareSum)
                if (segW > 2f) {
                    c.drawRoundRect(RectF(x, barTop, x + segW, barBottom), 12f, 12f, paint(item.color, 0f))
                }
                x += segW + gap
            }
        }
        val colW = (barRight - barLeft) / items.size.coerceAtLeast(1)
        items.forEachIndexed { i, item ->
            val lx = barLeft + i * colW
            c.drawCircle(lx + 9f, top + 162f, 8f, paint(item.color, 0f))
            val text = "${item.label} ${Formatters.percent(item.share)}"
            fitText(c, text, lx + 26f, top + 171f, colW - 32f, paint(TEXT, 25f, mono = true))
        }
    }

    /** Saves a PNG into Pictures/PitchPulse. Pre-Android 10 requires WRITE_EXTERNAL_STORAGE. */
    suspend fun saveToGallery(context: Context, bitmap: Bitmap, displayName: String): Uri = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "$displayName.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/PitchPulse")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("无法在相册中创建图片")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    val encoded = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.flush()
                    if (!encoded) error("战报 PNG 编码失败")
                } ?: error("无法打开图片输出流")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                val updated = resolver.update(uri, values, null, null)
                if (updated <= 0) error("无法发布图片到系统相册")
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            uri
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "PitchPulse")
            if (!dir.exists() && !dir.mkdirs()) error("无法创建相册目录 PitchPulse")
            val file = File(dir, "$displayName-${UUID.randomUUID().toString().take(8)}.png")
            val tmp = File.createTempFile(".pitchpulse-", ".tmp", dir)
            try {
                FileOutputStream(tmp).use { fos ->
                    val encoded = bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    fos.flush()
                    if (!encoded) error("战报 PNG 编码失败")
                    fos.fd.sync()
                }
                Files.move(tmp.toPath(), file.toPath())
            } catch (e: Exception) {
                tmp.delete()
                throw e
            }
            withTimeoutOrNull(15_000L) {
                suspendCancellableCoroutine<Uri?> { continuation ->
                    MediaScannerConnection.scanFile(
                        context, arrayOf(file.absolutePath), arrayOf("image/png"),
                    ) { _, uri -> continuation.resume(uri) }
                }
            } ?: error("图片已写入 Pictures/PitchPulse，但系统未确认相册登记")
        }
    }

    private fun card(c: Canvas, rect: RectF) {
        c.drawRoundRect(rect, 28f, 28f, paint(CARD, 0f))
    }

    private fun fitText(c: Canvas, text: String, x: Float, y: Float, maxWidth: Float, base: Paint) {
        val p = Paint(base)
        while (p.measureText(text) > maxWidth && p.textSize > 20f) p.textSize -= 2f
        c.drawText(text, x, y, p)
    }

    private fun paint(color: Int, size: Float, bold: Boolean = false, mono: Boolean = false) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = size
            typeface = Typeface.create(if (mono) Typeface.MONOSPACE else Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
}
