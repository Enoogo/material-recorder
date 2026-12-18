package com.enoogo.materialrecorder.v2.audio

/** A recorder measures active audio time (pauses excluded) and restarts its clock per file. */
internal class RecordingLimits(private val splitMs: Int, private var remainingMs: Int?) {
    val nextLimitMs: Int
        get() = remainingMs?.let { minOf(it, splitMs.takeIf { ms -> ms > 0 } ?: it) } ?: splitMs

    /** Called only for a duration or container limit, never for a manual stop. */
    fun shouldContinue(recordedMs: Long, containerFull: Boolean): Boolean {
        val remaining = remainingMs ?: return true
        // Codec timestamps can round down. An early WAV size rollover really can be shorter.
        val elapsed = if (containerFull) recordedMs else maxOf(nextLimitMs.toLong(), recordedMs)
        remainingMs = (remaining - elapsed).coerceAtLeast(0).toInt()
        return elapsed > 0 && remainingMs != 0
    }
}
