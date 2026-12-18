package com.enoogo.materialrecorder.v2.app

import com.enoogo.materialrecorder.v2.app.home.ClipMarkers
import com.enoogo.materialrecorder.v2.app.home.PlaybackWindow
import org.junit.Assert.*
import org.junit.Test

class PlaybackWindowTest {
    @Test fun pinchAndSliderUseSameBounds() {
        val full = PlaybackWindow(60_000)
        val zoom = full.zoom(4f, .5f)
        assertEquals(22500L, zoom.time(0f))
        assertEquals(37500L, zoom.time(1f))
        assertEquals(30000L, zoom.time(.5f))
        assertEquals(full, zoom.zoom(.1f, .9f))
        assertEquals(60_000L, zoom.follow(59_500).end)
        assertEquals(0L, zoom.follow(0).start)
        assertEquals(48000L, full.zoom(100000f, .8f).time(.8f))
        assertEquals(45000L, full.zoom(4f, 1f).start)
        assertEquals(0L, full.zoom(4f, 0f).start)
    }

    @Test fun aMillisecondAtTheEndOfALongFile() {
        val full = PlaybackWindow(7_200_000)
        val span = full.zoom(9_000_000f, 1f)
        assertEquals(7_199_999L, span.start)
        assertEquals(full.duration, span.time(1f))
        assertEquals(48L, (span.end - span.start) * 48000 / 1000)
        assertEquals(2, span.zoom(.5f, .5f).span)
    }

    @Test fun samplesAcrossZoomLevelsAndLongRecordings() {
        assertEquals(172_800_000L, PlaybackWindow(3_600_000).samplesPerChannel(48000))
        assertEquals(4_147_200_000L, PlaybackWindow(86_400_000).samplesPerChannel(48000))
        assertEquals(2400L, PlaybackWindow(3600000, 734500, 50).samplesPerChannel(48000))
        // At fractional rates, adjacent windows must partition exactly without double counting.
        val total = (0L..9L).sumOf { PlaybackWindow(10, it, 1).samplesPerChannel(44100) }
        assertEquals(441L, total)
    }

    @Test fun marksExpireInInsertionOrder() {
        val marks = ClipMarkers().add(2000).add(500)
        assertEquals(500L..2000L, marks.range)
        assertEquals(ClipMarkers(500, 4000), marks.add(4000))
        assertNull(marks.add(500).range)
    }
}
