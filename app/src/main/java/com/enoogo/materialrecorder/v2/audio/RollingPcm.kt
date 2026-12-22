package com.enoogo.materialrecorder.v2.audio

import com.enoogo.materialrecorder.v2.DefaultValues
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Only the capture thread writes. Before the tap, replace the oldest PCM in place.
 * At the tap freeze the read position, then queue live PCM separately while the file
 * is opened and the prefix is written. A slow writer must never overwrite saved audio.
 */
internal class RollingPcm(private val bytesPerSecond: Int, seconds: Int) {
    private val lock = ReentrantLock()
    private val ready = lock.newCondition()
    private var history: Ring? = Ring(seconds.coerceIn(DefaultValues.PRE_RECORD_SECONDS_RANGE))
    private var live: Ring? = null
    private var claimed = false
    private var closed = false
    private var failed = false
    private var paused = false
    val buffering get() = lock.withLock { !claimed && !closed }
    val finished get() = lock.withLock { closed }

    fun resize(requestedSeconds: Int) = lock.withLock {
        val old = history ?: return@withLock
        val seconds = requestedSeconds.coerceIn(DefaultValues.PRE_RECORD_SECONDS_RANGE)
        if (!claimed && !closed && seconds != old.seconds) {
            history = Ring(seconds).also { old.moveNewestTo(it) }
        }
    }

    fun promote(inFlightBytes: Int = 0): Long = lock.withLock {
        check(!claimed && !closed)
        claimed = true
        val prefix = checkNotNull(history)
        // The next blocking read straddles the tap. Its first frames still belong
        // to the window, so leave room for those before the writer takes the head.
        prefix.skip((inFlightBytes - prefix.free).coerceAtLeast(0))
        (prefix.size + inFlightBytes) * 1000L / bytesPerSecond
    }

    fun pause(value: Boolean) = lock.withLock { paused = value }

    fun offer(data: ByteArray, count: Int): Unit = lock.withLock {
        if (closed || paused) return
        if (!claimed) {
            checkNotNull(history).append(data, count)
        } else {
            // No allocation per audio block. The writer normally catches up within
            // seconds. Fail explicitly on a stalled encoder/disk instead of losing data.
            val queue = live ?: Ring(15).also { live = it }
            if (count > queue.free) {
                finish(error = true)
                return
            }
            queue.append(data, count)
            ready.signal()
        }
    }

    fun finish(error: Boolean = false) = lock.withLock {
        if (!closed) {
            closed = true
            failed = error
            if (!claimed) history = null
            ready.signalAll()
        }
    }

    /** A normal end returns zero after the final queued frame. A hardware failure returns -1. */
    fun read(target: ByteArray, length: Int): Int = lock.withLock {
        check(claimed)
        history?.let { prefix ->
            val n = prefix.take(target, length)
            if (prefix.size == 0) history = null
            if (n > 0) return n
        }
        while (!closed && (live?.size ?: 0) == 0) ready.await()
        val count = live?.take(target, length) ?: 0
        if (count == 0 && failed) -1 else count
    }

    // Allocate one second at a time as needed. Even stereo at 48 kHz never
    // requires a large contiguous allocation or a second copy on promotion.
    private inner class Ring(val seconds: Int) {
        private val blocks = arrayOfNulls<ByteArray>(seconds)
        private val capacity = seconds * bytesPerSecond
        private var head = 0
        var size = 0
            private set
        val free get() = capacity - size

        fun append(data: ByteArray, length: Int) {
            require(length <= capacity)
            var offset = 0
            while (offset < length) {
                val pos = (head + size) % capacity
                val index = pos / bytesPerSecond
                val block = blocks[index] ?: ByteArray(bytesPerSecond).also { blocks[index] = it }
                val start = pos % bytesPerSecond
                val n = minOf(length - offset, bytesPerSecond - start)
                data.copyInto(block, start, offset, offset + n)
                skip((n - free).coerceAtLeast(0))
                size += n
                offset += n
            }
        }

        fun skip(bytes: Int) {
            head = (head + bytes) % capacity
            size -= bytes
        }

        fun take(target: ByteArray, length: Int): Int {
            val count = minOf(length, size)
            var offset = 0
            while (offset < count) {
                val start = head % bytesPerSecond
                val n = minOf(count - offset, bytesPerSecond - start)
                blocks[head / bytesPerSecond]!!.copyInto(target, offset, start, start + n)
                skip(n)
                offset += n
            }
            // During normal live recording the writer usually empties the
            // queue on each read. Reuse the first block instead of growing it.
            if (size == 0) head = 0
            return count
        }

        fun moveNewestTo(other: Ring) {
            skip((size - other.capacity).coerceAtLeast(0))
            // Rotate references instead of allocating another multi-minute buffer.
            // Only the partial second crossing a ring boundary needs a copy.
            val first = head / bytesPerSecond
            val pages = minOf(seconds, other.seconds)
            other.head = head % bytesPerSecond
            other.size = size
            for (i in 0 until pages) other.blocks[i] = blocks[(first + i) % seconds]
            val wrap = other.head + size - pages * bytesPerSecond
            if (wrap > 0) {
                val last = pages % other.seconds
                val dst = other.blocks[last] ?: ByteArray(bytesPerSecond).also { other.blocks[last] = it }
                blocks[(first + pages) % seconds]!!.copyInto(dst, 0, 0, wrap)
            }
        }
    }
}
