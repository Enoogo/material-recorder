package com.enoogo.materialrecorder.v2.audio

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.RandomAccessFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AacPacketIndexTest {
    @get:Rule val folder = TemporaryFolder()

    private fun ints(vararg values: Int) = ByteArrayOutputStream().apply {
        val sink = DataOutputStream(this)
        values.forEach { sink.writeInt(it) }
    }.toByteArray()

    private fun box(type: String, body: ByteArray) =
        ints(body.size + 8) + type.toByteArray(Charsets.US_ASCII) + body

    private fun track(offset: Int = 8, size: Int = 4, count: Int = 3, duration: Int = 1024): ByteArray {
        val sampleTable =
            box("stsd", ints(0, 1, 8, 0x6d703461)) +
            box("stts", ints(0, 2, 2, duration, 1, 512)) +
            box("stsc", ints(0, 2, 1, 2, 1, 2, 1, 1)) +
            box("stsz", ints(0, 0, count, 2, 3, size)) +
            box("stco", ints(0, 2, offset, 13))
        val mdia = box("mdhd", ints(0, 0, 0, 48000)) + box("minf", box("stbl", sampleTable))
        return box("mdat", ByteArray(9)) + box("moov", box("trak", box("mdia", mdia)))
    }

    private suspend fun parse(bytes: ByteArray): AacPacketIndex {
        val file = folder.newFile()
        file.writeBytes(bytes)
        return RandomAccessFile(file, "r").use { AacPacketIndex.read(it, 48000) }
    }

    @Test fun exactOffsetsAndFinalShortPacket() = runBlocking {
        val index = parse(track())
        assertEquals(3, index.count)
        assertEquals(listOf(8L, 10L, 13L, 17L), (0..3).map { index.offset(it) })
        assertEquals(4, index.size(2))
    }

    @Test fun unsupportedOrInvalidLayoutsCannotBeUsedAsAacPackets() = runBlocking {
        for (file in listOf(
            track(offset = 2), track(offset = 9), track(size = 500), track(count = Int.MAX_VALUE),
            track(duration = 960), track().copyOf(20), track() + box("moof", ByteArray(0)),
            track() + track(), ints(1, 0x6d6f6f76, -1, -1),
        )) {
            assertTrue(runCatching { parse(file) }.isFailure)
        }
    }
}
