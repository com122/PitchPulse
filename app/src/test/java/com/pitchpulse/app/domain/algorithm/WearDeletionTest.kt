package com.pitchpulse.app.domain.algorithm

import com.pitchpulse.protocol.WearDeletion
import com.pitchpulse.protocol.WearDeletionKind
import com.pitchpulse.protocol.WearProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class WearDeletionTest {
    private val phoneId = "aaaaaaaa-aaaa-4aaa-aaaa-aaaaaaaaaaaa"
    private val watchId = "bbbbbbbb-bbbb-4bbb-bbbb-bbbbbbbbbbbb"

    @Test fun phoneAndWatchUseOriginalWatchIdForImportedMatch() {
        assertEquals(watchId, WearProtocol.matchId(phoneId, WearProtocol.MATCH_EXTERNAL_PREFIX + watchId))
        assertEquals(phoneId, WearProtocol.matchId(phoneId, "samsung-health:123"))
        assertEquals(phoneId, WearProtocol.matchId(phoneId, WearProtocol.MATCH_EXTERNAL_PREFIX + "invalid"))
    }

    @Test fun deletionPathsKeepMatchAndPitchIndependent() {
        val pitch = WearDeletion(WearDeletionKind.PITCH, watchId)
        val match = WearDeletion(WearDeletionKind.MATCH, watchId)
        val legacyPitch = WearDeletion(WearDeletionKind.PITCH, "demo-pitch-7")
        for (deletion in listOf(pitch, match, legacyPitch)) {
            assertEquals(deletion, WearDeletion.fromPath(deletion.path))
        }
        assertNull(WearDeletion.fromPath(WearProtocol.TRACK + watchId))
        assertNull(WearDeletion.fromPath(WearDeletionKind.MATCH.prefix + "demo-pitch-7"))
        assertNull(WearDeletion.fromPath(WearDeletionKind.PITCH.prefix + "../demo-pitch-7"))
    }

    @Test fun deferredTrackHasAPathOlderPhonesIgnore() {
        val pending = WearProtocol.TRACK_PENDING_PITCH + watchId
        assertFalse(pending.startsWith(WearProtocol.TRACK))
        assertEquals(WearProtocol.TRACK_PENDING_PITCH, WearProtocol.trackPrefix(pending))
        assertEquals(WearProtocol.TRACK, WearProtocol.trackPrefix(WearProtocol.TRACK + watchId))
        assertEquals(watchId, pending.substringAfterLast('/'))
        assertNull(WearProtocol.trackPrefix(WearProtocol.CALIBRATION + watchId))
    }
}
