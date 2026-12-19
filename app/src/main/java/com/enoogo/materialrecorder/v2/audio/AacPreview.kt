package com.enoogo.materialrecorder.v2.audio

// Leave the existing minute-scale preview (including its viewport margins) alone.
internal const val LONG_PREVIEW_MS = 75_000L

/**
 * Select one real AAC packet per aligned time interval. Each packet has a fixed
 * priority independent of zoom and pan. Splitting an interval in two therefore
 * keeps its winner in one of the children. Only the packet table is scanned.
 */
internal class AacPreview(private val origin: Long, private val count: Int) {
    private val peaks = object : LinkedHashMap<Int, ShortArray>(512, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ShortArray>) = size > 4096
    }

    fun select(out: WaveformSamples, limit: Int, request: (Int) -> Unit) {
        var step = maxOf(2048L, out.stride.toLong())
        while (out.endFrame - out.firstFrame > step * limit) step *= 2
        var start = out.firstFrame / step * step
        var last = -1
        while (start < out.endFrame) {
            val first = maxOf(start, out.firstFrame)
            val end = minOf(start + step, out.endFrame)
            // Prefer complete packets. A clipped last packet can still supply a short tail.
            val left = ((first - origin + 1023) / 1024).toInt()
            val right = minOf(count, ((end - origin) / 1024).toInt())
            var winner = ((first - origin) / 1024).toInt()
            var best = -1
            for (id in left until right) {
                val hash = id * -1640531527
                val rank = (hash xor (hash ushr 16)) and Int.MAX_VALUE
                if (rank > best) {
                    best = rank
                    winner = id
                }
            }
            if (winner > last && winner < count) {
                request(winner)
                last = winner
            }
            start += step
        }
    }

    /** Sparse decodes have only one warm-up packet. Cache their extrema separately
     * from exact PCM and only reuse them when the whole packet fits in one bin. */
    fun reuse(id: Int, out: WaveformSamples): Boolean {
        val values = peaks[id] ?: return false
        val bin = wholeBin(id, out) ?: return false
        for (c in 0 until out.channels) {
            out.low[c][bin] = minOf(out.low[c][bin], values[2 * c])
            out.high[c][bin] = maxOf(out.high[c][bin], values[2 * c + 1])
        }
        return true
    }

    fun add(id: Int, pcm: ShortArray, out: WaveformSamples) {
        val bin = wholeBin(id, out)
        val empty = bin != null && out.low[0][bin] > out.high[0][bin]
        out.addPacket(pcm, origin + id * 1024L)
        if (empty && bin != null) {
            peaks[id] = ShortArray(2 * out.channels) { i ->
                if (i % 2 == 0) out.low[i / 2][bin] else out.high[i / 2][bin]
            }
        }
    }

    private fun wholeBin(id: Int, out: WaveformSamples): Int? {
        val frame = origin + id * 1024L
        if (frame < out.firstFrame || frame + 1024 > out.endFrame) return null
        val bin = ((frame - out.firstFrame) / out.stride).toInt()
        return bin.takeIf { frame + 1024 <= out.frame(it + 1) }
    }
}
