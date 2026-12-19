package com.enoogo.materialrecorder.v2.audio

import org.junit.Assert.*
import org.junit.Test

class AacPreviewTest {
    @Test fun hourOverviewAddsRealPacketsOnTheSameGrid() {
        val preview = AacPreview(-1024, 168751)
        fun targets(start: Long, end: Long, columns: Int, limit: Int): Set<Int> {
            val data = WaveformSamples(SampleRegion(start, end, columns), 48000, 1)
            val ids = mutableListOf<Int>()
            preview.select(data, limit) { ids.add(it) }
            assertTrue(ids.size <= limit + 1)
            assertTrue(ids.zipWithNext().all { it.first < it.second })
            return ids.toSet()
        }
        val coarse = targets(0, 3_600_000, 64, 32)
        val medium = targets(0, 3_600_000, 128, 224)
        val fine = targets(0, 3_600_000, 1080, 1536)
        assertTrue(medium.containsAll(coarse))
        assertTrue(fine.containsAll(medium))
        assertEquals(1319, fine.size)
        val zoom = targets(900_000, 2_700_000, 1080, 1536)
        val pan = targets(902_000, 2_702_000, 1080, 1536)
        val middle = fine.filter { it in 43000..126000 }
        assertTrue(middle.size > 600)
        assertTrue(zoom.containsAll(middle))
        assertTrue(pan.containsAll(middle))
    }

    @Test fun stereoPeaksAreNotReusedForPartialPacketsOrExactSamples() {
        val preview = AacPreview(0, 168750)
        val out = WaveformSamples(SampleRegion(0, 3_600_000, 1080), 48000, 2)
        val packet = ShortArray(2048)
        packet[0] = -32000
        packet[1] = 11000
        packet[2046] = 13000
        packet[2047] = -18000
        preview.add(50, packet, out)
        val zoom = WaveformSamples(SampleRegion(0, 1_800_000, 1080), 48000, 2)
        assertTrue(preview.reuse(50, zoom))
        assertEquals(-32000, zoom.low[0][0].toInt())
        assertEquals(13000, zoom.high[0][0].toInt())
        assertEquals(-18000, zoom.low[1][0].toInt())
        assertEquals(11000, zoom.high[1][0].toInt())
        assertFalse(preview.reuse(50, WaveformSamples(SampleRegion(0, 1070, 20), 48000, 2)))
        assertFalse(preview.reuse(50, WaveformSamples(SampleRegion(1066, 1088, 1080), 48000, 2)))
    }
}
