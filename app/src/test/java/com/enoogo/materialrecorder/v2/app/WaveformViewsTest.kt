package com.enoogo.materialrecorder.v2.app

import com.enoogo.materialrecorder.v2.app.home.*
import com.enoogo.materialrecorder.v2.audio.SampleRegion
import com.enoogo.materialrecorder.v2.audio.WaveformSamples
import com.enoogo.materialrecorder.v2.data.model.WaveformMode
import org.junit.Assert.*
import org.junit.Test

class WaveformViewsTest {
    @Test fun zoomOutKeepsDetailAndReadsOnlyTheEdgesFromAWiderView() {
        val duration = 3_600_000L
        for (span in listOf(1L, 40L, 1000L, 34_000L, 300_000L)) {
            for (start in listOf(0L, 1_234_567L, duration - span)) {
                val cache = WaveformViews(duration)
                val view = PlaybackWindow(duration, start, span)
                val full = WaveformSamples(SampleRegion(0, duration, 1080), 48000, 1)
                val detail = WaveformSamples(SampleRegion(start, view.end, 1080), 48000, 1)
                cache.publish(full)
                cache.publish(detail)
                val wider = view.zoom(.8f, .5f)
                if (wider == view) continue
                assertSame(detail, cache.detail(wider, full, 1080))
                val area = requireNotNull(view.surround(1080))
                assertTrue(area.columns <= 384)
                val nearby = WaveformSamples(area, 48000, 1)
                cache.surround = nearby
                val best = if (nearby.stride < full.stride) nearby else full
                assertSame(best, cache.covering(wider))
                assertSame(full, cache.covering(PlaybackWindow(duration)))
                assertSame(detail, cache.covering(view))
            }
        }
    }

    @Test fun deepZoomKeepsUsefulDetailForLargeOutwardJumps() {
        val duration = 3_600_000L
        val view = PlaybackWindow(duration, 1_800_000, 50)
        val levels = view.zoomOutPreviews(1080)
        assertTrue(levels.size in 1..6)
        assertTrue(PlaybackWindow(duration).zoomOutPreviews(1080).isEmpty())
        assertEquals(levels, view.copy(span = 60).zoomOutPreviews(1080))
        val cache = WaveformViews(duration)
        cache.publish(WaveformSamples(SampleRegion(0, duration, 1080), 48000, 1))
        val detail = WaveformSamples(SampleRegion(view.start, view.end, 1080), 48000, 1)
        cache.publish(detail)
        for (area in levels) {
            assertTrue(area.columns <= 384)
            cache.publish(WaveformSamples(area, 48000, 1))
        }
        assertSame(detail, cache.covering(view))
        for (span in listOf(12_000L, 120_000L, 1_300_000L)) {
            val wider = PlaybackWindow(duration, (duration - span) / 2, span)
            val data = requireNotNull(cache.covering(wider))
            assertTrue(wider.span * data.rate / (1000.0 * data.stride) >= 1080 / 20)
        }
    }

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
            assertTrue(mode.refine(25, false))
        }
    }
}
