package com.enoogo.materialrecorder.v2.app

import com.enoogo.materialrecorder.v2.app.home.ClipMarkers
import com.enoogo.materialrecorder.v2.app.home.PlaybackWindow
import org.junit.Assert.*
import org.junit.Test

class PlaybackWindowTest {
    @Test fun pinchAndSliderUseSameBounds() {
        val full = PlaybackWindow(60_000)
        val zoom = full.zoom(4f, .5f, 30_000)
        assertEquals(22500L, zoom.time(0f))
        assertEquals(37500L, zoom.time(1f))
        assertEquals(30000L, zoom.time(.5f))
        assertEquals(full, zoom.zoom(.1f, .9f, 30000))
        assertEquals(60_000L, zoom.follow(59_500).end)
        assertEquals(0L, zoom.follow(0).start)
        assertEquals(100L, full.zoom(5000f, .8f, 0).end)
    }

    @Test fun marksExpireInInsertionOrder() {
        val marks = ClipMarkers().add(2000).add(500)
        assertEquals(500L..2000L, marks.range)
        assertEquals(ClipMarkers(500, 4000), marks.add(4000))
        assertNull(marks.add(500).range)
    }
}
