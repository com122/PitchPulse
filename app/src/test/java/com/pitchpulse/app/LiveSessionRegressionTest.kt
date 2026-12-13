package com.pitchpulse.app

import com.pitchpulse.app.data.local.LiveSessionDao
import com.pitchpulse.app.data.local.LiveSessionEntity
import com.pitchpulse.app.data.model.AttackSection
import com.pitchpulse.app.data.model.PlayerPosition
import com.pitchpulse.app.data.model.decodedAttackSections
import com.pitchpulse.app.data.model.withinRecording
import com.pitchpulse.app.data.repository.LiveSessionRepository
import com.pitchpulse.app.service.ActiveMatchController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveSessionRegressionTest {
    @Test
    fun delayedStartCannotOverwriteFinishedMatch() = runTest {
        val dao = SessionDao()
        val repo = LiveSessionRepository(dao)
        val start = 1_732_070_400_000L
        val end = start + 30 * 60_000L
        ActiveMatchController.attachRepository(repo, this)
        runCurrent()
        assertTrue(ActiveMatchController.start("field-A", "A", PlayerPosition.MIDFIELDER, start))
        runCurrent()
        ActiveMatchController.pause(start + 5 * 60_000L)
        ActiveMatchController.resume(enterSecondHalf = true, swappedSides = true, now = start + 10 * 60_000L)
        ActiveMatchController.finish(end)
        runCurrent()
        assertTrue(ActiveMatchController.state.value.finishing)
        assertNull(dao.saved)

        dao.allowWrite.complete(Unit)
        runCurrent()
        val finished = requireNotNull(dao.saved)
        assertFalse(ActiveMatchController.state.value.active)
        assertEquals(LiveSessionRepository.STATUS_PENDING_IMPORT, finished.status)
        assertEquals(end, finished.endedAt)
        assertEquals(25 * 60_000L, finished.accumulatedMs)
        assertEquals(2, finished.halfPhase)
        assertTrue(finished.swappedSides)
        repo.save(finished.copy(status = LiveSessionRepository.STATUS_ACTIVE))
        assertEquals(LiveSessionRepository.STATUS_PENDING_IMPORT, dao.saved?.status)

        assertNull(repo.findUniquePendingMatch(end + 15 * 60_000L, end + 19 * 60_000L))
        assertNull(repo.findUniquePendingMatch(end - 2 * 60_000L, end + 2 * 60_000L))
        assertEquals(finished.id, repo.findUniquePendingMatch(start - 60_000L, end + 60_000L)?.id)

        assertEquals(0, repo.dismissPending("other-session"))
        assertEquals(1, repo.dismissPending(finished.id))
        assertNull(repo.findUniquePendingMatch(start - 60_000L, end + 60_000L))
        repo.save(finished)
        assertEquals("DISMISSED", dao.saved?.status)
        assertEquals(0, repo.dismissPending(finished.id))
    }

    @Test
    fun selectedHalfAndEachResumeSurviveRestoration() = runTest {
        val dao = SessionDao()
        dao.allowWrite.complete(Unit)
        val repo = LiveSessionRepository(dao)
        val start = 1_732_070_400_000L
        ActiveMatchController.attachRepository(repo, this)
        runCurrent()
        assertTrue(ActiveMatchController.start("field-A", "A", PlayerPosition.MIDFIELDER, start, ownHalfOnRight = true))
        ActiveMatchController.pause(start + 1_000L)
        ActiveMatchController.resume(now = start + 2_000L)
        ActiveMatchController.pause(start + 3_000L)
        ActiveMatchController.resume(enterSecondHalf = true, swappedSides = true, now = start + 4_000L)
        runCurrent()

        ActiveMatchController.attachRepository(repo, this)
        runCurrent()
        assertEquals(
            listOf(AttackSection(start, true), AttackSection(start + 2_000L, true), AttackSection(start + 4_000L, false)),
            ActiveMatchController.state.value.attackSections,
        )
        ActiveMatchController.pause(start + 5_000L)
        ActiveMatchController.resume(swappedSides = false, now = start + 6_000L)
        ActiveMatchController.finish(start + 7_000L)
        runCurrent()

        val saved = requireNotNull(dao.saved).attackSectionsJson.decodedAttackSections()
        assertEquals(AttackSection(start + 6_000L, true), saved.last())
        assertEquals(
            listOf(AttackSection(start + 4_500L, false), AttackSection(start + 6_000L, true)),
            saved.withinRecording(start + 4_500L, start + 7_000L),
        )
    }

    private class SessionDao : LiveSessionDao {
        var saved: LiveSessionEntity? = null
        val allowWrite = CompletableDeferred<Unit>()

        override suspend fun getActive() = saved?.takeIf { it.status == LiveSessionRepository.STATUS_ACTIVE }

        override suspend fun getPendingImport() =
            listOfNotNull(saved?.takeIf { it.status == LiveSessionRepository.STATUS_PENDING_IMPORT })

        override fun observePendingImport() = flow { emit(getPendingImport()) }

        override suspend fun getById(id: String) = saved?.takeIf { it.id == id }

        override suspend fun hasActivePitch(pitchId: String) = getActive()?.pitchId == pitchId

        override suspend fun deleteFinishedByPitch(pitchId: String) {
            saved = saved?.takeUnless { it.pitchId == pitchId && it.status != LiveSessionRepository.STATUS_ACTIVE }
        }

        override suspend fun upsert(session: LiveSessionEntity) {
            allowWrite.await()
            saved = session
        }

        override suspend fun markArchived(id: String, matchId: String): Int =
            error("Archive is performed by the import transaction")

        override suspend fun dismissPending(id: String): Int {
            val session = saved ?: return 0
            if (session.id != id || session.status != LiveSessionRepository.STATUS_PENDING_IMPORT ||
                session.matchedMatchId != null) return 0
            saved = session.copy(status = "DISMISSED")
            return 1
        }
    }
}
