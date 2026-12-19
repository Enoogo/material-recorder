package com.enoogo.materialrecorder.v2.audio

/** Optional counters for the on-device benchmark. No active profiler in normal playback. */
internal class WaveformStats(val platformOnly: Boolean = false) {
    var opens = 0
    var codecs = 0
    var seeks = 0
    var indexBytes = 0
    var reads = 0
    var flushes = 0
    var queued = 0
    var reusedFrames = 0L
    var peakBytes = 0
    var setupNs = 0L
    var seekNs = 0L
    var inputNs = 0L
    var outputNs = 0L

    override fun toString() =
        "open=$opens codec=$codecs seek=$seeks reads=$reads index=$indexBytes flush=$flushes packets=$queued reused=$reusedFrames pcm=$peakBytes " +
            "setupUs=${setupNs / 1000} seekUs=${seekNs / 1000} inUs=${inputNs / 1000} outUs=${outputNs / 1000}"
}
