package com.pitchpulse.app.data.repository

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.pitchpulse.app.data.file.TrackFileStore
import com.pitchpulse.app.data.local.MatchDao
import com.pitchpulse.app.data.model.AttackSection
import com.pitchpulse.app.data.model.PitchConfig
import com.pitchpulse.app.data.model.TrackPoint
import com.pitchpulse.app.data.model.UserSettings
import com.pitchpulse.app.domain.algorithm.HeatmapGenerator
import com.pitchpulse.app.domain.algorithm.MatchStatsCalculator
import com.pitchpulse.app.domain.algorithm.PitchProjector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Mini heatmaps for the match list: memory LRU → PNG in `filesDir/thumbs` → generated on demand.
 * Thumbnails use half-time side-swap correction so both halves read in the same direction.
 */
class ThumbnailRepository(
    filesDir: File,
    private val trackStore: TrackFileStore,
    private val matchDao: MatchDao,
) {
    private val dir = File(filesDir, "thumbs_v3").apply { mkdirs() }
    private val cache = LruCache<String, Bitmap>(64)

    private val _version = MutableStateFlow(0)
    /** Bumped whenever thumbnails are invalidated so the UI can reload. */
    val version: StateFlow<Int> = _version.asStateFlow()

    private fun keyFor(
        matchId: String,
        swapSecondHalf: Boolean = true,
        invertAttackDirection: Boolean = false,
        attackSections: List<AttackSection> = emptyList(),
    ): String = "${matchId}_v4_s${if (swapSecondHalf) 1 else 0}_i${if (invertAttackDirection) 1 else 0}_a${attackSections.hashCode()}"

    private fun fileForKey(key: String) = File(dir, "$key.png")

    fun peek(
        matchId: String,
        swapSecondHalf: Boolean = true,
        invertAttackDirection: Boolean = false,
        attackSections: List<AttackSection> = emptyList(),
    ): Bitmap? = cache.get(keyFor(matchId, swapSecondHalf, invertAttackDirection, attackSections))

    suspend fun get(
        matchId: String,
        pitch: PitchConfig?,
        settings: UserSettings,
        swapSecondHalf: Boolean = true,
        invertAttackDirection: Boolean = false,
        attackSections: List<AttackSection> = emptyList(),
    ): Bitmap? {
        val key = keyFor(matchId, swapSecondHalf, invertAttackDirection, attackSections)
        cache.get(key)?.let { return it }
        val fromDisk = withContext(Dispatchers.IO) {
            val f = fileForKey(key)
            if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
        }
        if (fromDisk != null) {
            cache.put(key, fromDisk)
            return fromDisk
        }
        if (pitch == null) return null
        val match = matchDao.getById(matchId) ?: return null
        val points = trackStore.readFile(match.trackFileName)
        if (points.isEmpty()) return null
        return generate(matchId, pitch, points, settings, swapSecondHalf, invertAttackDirection, attackSections)
    }

    suspend fun generate(
        matchId: String,
        pitch: PitchConfig,
        points: List<TrackPoint>,
        settings: UserSettings,
        swapSecondHalf: Boolean = true,
        invertAttackDirection: Boolean = false,
        attackSections: List<AttackSection> = emptyList(),
    ): Bitmap {
        val key = keyFor(matchId, swapSecondHalf, invertAttackDirection, attackSections)
        val bmp = withContext(Dispatchers.Default) {
            val clean = MatchStatsCalculator(MatchStatsCalculator.Config.from(settings)).clean(points, pitch)
            val projected = PitchProjector(pitch).project(clean, swapSecondHalf, invertAttackDirection, attackSections)
            HeatmapGenerator.generate(projected, settings.heatmapSigma)
        }
        withContext(Dispatchers.IO) {
            val target = fileForKey(key)
            val tmp = File(dir, ".$key.tmp")
            val ok = tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (ok) {
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) tmp.delete()
            } else {
                tmp.delete()
            }
            Unit
        }
        cache.put(key, bmp)
        return bmp
    }

    fun invalidate(matchIds: Collection<String>) {
        if (matchIds.isEmpty()) return
        val keysToRemove = cache.snapshot().keys.filter { k ->
            matchIds.any { id -> k == id || k.startsWith("${id}_") }
        }
        for (k in keysToRemove) cache.remove(k)
        for (id in matchIds) {
            File(dir, "$id.png").delete()
            dir.listFiles { f -> f.name.startsWith("${id}_") && f.name.endsWith(".png") }
                ?.forEach { it.delete() }
        }
        _version.update { it + 1 }
    }
}
