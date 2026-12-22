package com.enoogo.materialrecorder.v2.audio

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class RollingPcmTest {
    private fun RollingPcm.feed(bytes: ByteArray, chunk: Int) {
        for (i in bytes.indices step chunk) {
            val part = bytes.copyOfRange(i, minOf(i + chunk, bytes.size))
            offer(part, part.size)
        }
    }

    private fun RollingPcm.drain(): ByteArray {
        val out = ByteArrayOutputStream()
        val block = ByteArray(53)
        while (true) {
            val n = read(block, block.size)
            if (n == 0) return out.toByteArray()
            check(n > 0)
            out.write(block, 0, n)
        }
    }

    @Test fun newestMinuteSurvivesRepeatedWrapsAndStopBeforeWriting() {
        val pipe = RollingPcm(101, 60)
        val history = ByteArray(101 * 425 + 37) { (it * 17).toByte() }
        pipe.feed(history, 83)
        assertEquals(60_000, pipe.promote())
        val live = ByteArray(623) { (it + 3).toByte() }
        pipe.feed(live, 39)
        pipe.pause(true)
        pipe.feed(ByteArray(300), 27)
        pipe.pause(false)
        pipe.offer(byteArrayOf(41), 1)
        pipe.finish()
        pipe.offer(byteArrayOf(13), 1)
        assertArrayEquals(history.copyOfRange(history.size - 6060, history.size) + live + 41.toByte(), pipe.drain())
    }

    @Test fun growingThenShrinkingKeepsNewestBytesAcrossBlockBoundaries() {
        val pipe = RollingPcm(20, 60)
        val data = ByteArray(5217) { (it % 233).toByte() }
        pipe.feed(data.copyOfRange(0, 1619), 27)
        pipe.resize(300)
        pipe.feed(data.copyOfRange(1619, 5016), 33)
        pipe.resize(120)
        pipe.feed(data.copyOfRange(5016, data.size), 7)
        assertEquals(120_000, pipe.promote())
        pipe.finish()
        assertArrayEquals(data.copyOfRange(data.size - 2400, data.size), pipe.drain())
    }

    @Test fun exactSecondWindowsKeepTheTailWhenResizedMidBlock() {
        for (seconds in listOf(1, 7, 30, 47, 299, 300)) {
            val pipe = RollingPcm(100, 300)
            val data = ByteArray(30237) { (it % 251).toByte() }
            pipe.feed(data, 37)
            pipe.resize(seconds)
            assertEquals(seconds * 1000L, pipe.promote())
            pipe.finish()
            assertArrayEquals(data.copyOfRange(data.size - seconds * 100, data.size), pipe.drain())
        }
    }

    @Test fun noPaddingAndNoOverwriteOnWriterStall() {
        val pipe = RollingPcm(10, 1)
        pipe.offer(byteArrayOf(1, 2, 3), 3)
        assertEquals(300, pipe.promote())
        pipe.feed(ByteArray(151) { 4 }, 10)
        val result = ByteArray(200)
        assertEquals(3, pipe.read(result, result.size))
        assertEquals(150, pipe.read(result, result.size))
        assertEquals(-1, pipe.read(result, result.size))
    }

    @Test fun inFlightPartOfTheNextReadCountsTowardTheMinute() {
        val pipe = RollingPcm(100, 60)
        val data = ByteArray(6051) { it.toByte() }
        pipe.feed(data.copyOfRange(0, 6031), 20)
        assertEquals(60_000, pipe.promote(inFlightBytes = 13))
        pipe.feed(data.copyOfRange(6031, data.size), 20)
        pipe.finish()
        assertArrayEquals(data.copyOfRange(44, 6051), pipe.drain())
    }

    @Test fun resizeRepeatedlyMatchesAnUnboundedReference() {
        val random = kotlin.random.Random(240)
        repeat(10) {
            val pipe = RollingPcm(53, 1)
            var expected = byteArrayOf()
            repeat(80) {
                val seconds = random.nextInt(1, 301)
                pipe.resize(seconds)
                val next = random.nextBytes(random.nextInt(10, 3000))
                pipe.feed(next, 41)
                val all = expected + next
                expected = all.copyOfRange((all.size - 53 * seconds).coerceAtLeast(0), all.size)
            }
            pipe.promote()
            pipe.finish()
            assertArrayEquals(expected, pipe.drain())
        }
    }

    @Test fun closingUnclaimedInputDiscardsIt() {
        val pipe = RollingPcm(10, 1)
        pipe.offer(byteArrayOf(1, 2), 2)
        pipe.finish()
        assertFalse(pipe.buffering)
        assertTrue(runCatching { pipe.promote() }.isFailure)
    }
}
