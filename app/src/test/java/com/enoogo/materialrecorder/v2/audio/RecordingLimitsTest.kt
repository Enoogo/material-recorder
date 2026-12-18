package com.enoogo.materialrecorder.v2.audio

import org.junit.Assert.*
import org.junit.Test

class RecordingLimitsTest {
    @Test fun disabledContinuesSplitting() {
        val limits = RecordingLimits(60000, null)
        repeat(3) {
            assertEquals(60000, limits.nextLimitMs)
            assertTrue(limits.shouldContinue(60000, false))
        }
    }

    @Test fun stopsAcrossFilesAndAccountsForWavSizeLimit() {
        val limits = RecordingLimits(120000, 180000)
        assertEquals(120000, limits.nextLimitMs)
        assertTrue(limits.shouldContinue(50000, true))
        assertTrue(limits.shouldContinue(120004, false))
        assertEquals(9996, limits.nextLimitMs)
        assertFalse(limits.shouldContinue(9996, false))
    }

    @Test fun noExtraFileWhenLimitsCoincideOrCodecRoundsDown() {
        for (split in listOf(0, 60000, 120000)) {
            val limits = RecordingLimits(split, 60000)
            assertEquals(60000, limits.nextLimitMs)
            assertFalse(limits.shouldContinue(59999, false))
        }
    }
}
