package com.enoogo.materialrecorder.v2.app

import com.enoogo.materialrecorder.v2.app.home.*
import com.enoogo.materialrecorder.v2.audio.SampleRegion
import com.enoogo.materialrecorder.v2.audio.WaveformSamples
import com.enoogo.materialrecorder.v2.data.model.WaveformMode
import org.junit.Assert.*
import org.junit.Test

class WaveformViewsTest {
    @Test fun outwardZoomUsesOnlyCompleteViewsEvenAfterCacheEviction() {
        val duration = 3_600_000L
        val cache = WaveformViews(duration)
        val full = WaveformSamples(SampleRegion(0, duration, 1080), 48000, 1)
        cache.publish(full)
        for (i in 1..50) {
            val start = i * 46000L
            val detail = WaveformSamples(SampleRegion(start, start + 30, 1080), 48000, 1)
            cache.publish(detail)
            val window = PlaybackWindow(duration, start, 30)
            assertSame(detail, cache.covering(window))
            assertSame(full, cache.covering(window.zoom(.9f, .5f)))
            assertSame(full, cache.covering(window.copy(start = start + 1)))
            assertSame(full, cache.covering(PlaybackWindow(duration)))
        }
    }

    @Test fun onlyDetailedPlayerScansLongViews() {
        for (mode in WaveformMode.entries) {
            assertFalse(mode.refine(3_600_000, compact = true))
            assertEquals(mode == WaveformMode.DETAILED, mode.refine(3_600_000, false))
            assertEquals(mode != WaveformMode.SINGLE, mode.refine(25, false))
        }
    }
}
