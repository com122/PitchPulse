package com.pitchpulse.app.data.repository

import com.pitchpulse.app.data.local.LiveSessionDao
import com.pitchpulse.app.data.local.LiveSessionEntity

/** Persists live in-progress matches across process restarts and links them with imported watch tracks. */
class LiveSessionRepository(
    private val dao: LiveSessionDao,
) {
    suspend fun getActive(): LiveSessionEntity? = dao.getActive()

    suspend fun getById(id: String): LiveSessionEntity? = dao.getById(id)

    fun observePendingImport() = dao.observePendingImport()

    suspend fun dismissPending(id: String) = dao.dismissPending(id)

    suspend fun save(session: LiveSessionEntity) {
        val current = dao.getById(session.id)
        if (current == null || current.status == STATUS_ACTIVE) dao.upsert(session)
    }

    /**
     * Finds the unique pending match covering at least half of both recorded time ranges.
     * Returns null when multiple ambiguous candidates exist.
     */
    suspend fun findUniquePendingMatch(startMs: Long, endMs: Long): LiveSessionEntity? {
        if (endMs <= startMs) return null
        val candidates = dao.getPendingImport().filter { s ->
            val sEnd = s.endedAt ?: return@filter false
            if (sEnd <= s.startedAt) return@filter false
            val overlap = minOf(endMs, sEnd) - maxOf(startMs, s.startedAt)
            overlap > 0 &&
                overlap.toDouble() / (endMs - startMs) >= 0.5 &&
                overlap.toDouble() / (sEnd - s.startedAt) >= 0.5
        }
        return candidates.singleOrNull()
    }

    companion object {
        const val STATUS_ACTIVE = "ACTIVE"
        const val STATUS_PENDING_IMPORT = "PENDING_IMPORT"
        const val STATUS_ARCHIVED = "ARCHIVED"
    }
}
