package com.enoogo.materialrecorder.v2.audio

import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Compact index for a single, contiguous, constant-duration AAC-LC track. Table reads
 * are bounded even for imported files. Anything outside this subset goes through the
 * ordinary MediaExtractor path. No compressed audio or PCM is kept in this table.
 */
internal class AacPacketIndex private constructor(private val offsets: IntArray) {
    val count get() = offsets.size - 1
    val bytes get() = offsets.size * 4
    fun offset(i: Int) = offsets[i].toLong() and 0xffffffffL
    fun size(i: Int) = (offset(i + 1) - offset(i)).toInt()

    private data class Box(val type: Int, val begin: Long, val end: Long) {
        fun children(file: RandomAccessFile): List<Box> {
            val result = ArrayList<Box>()
            var pos = begin
            while (pos < end) {
                require(result.size < 256 && end - pos >= 8)
                file.seek(pos)
                val size = file.readInt().toLong() and 0xffffffffL
                val kind = file.readInt()
                val length = when (size) {
                    0L -> end - pos
                    1L -> file.readLong()
                    else -> size
                }
                require(length in (file.filePointer - pos)..(end - pos))
                pos += length
                result.add(Box(kind, file.filePointer, pos))
            }
            return result
        }

        fun payload(file: RandomAccessFile, max: Int): ByteBuffer {
            require(end - begin in 1..max.toLong())
            file.seek(begin)
            return ByteBuffer.wrap(ByteArray((end - begin).toInt()).also { file.readFully(it) })
        }
    }

    companion object {
        // One entry per access unit. A two-hour 48 kHz track takes about 1.29 MiB.
        private const val MAX_PACKETS = 1_048_575
        private const val MAX_TABLE = 4 * 1024 * 1024

        suspend fun read(file: RandomAccessFile, rate: Int): AacPacketIndex {
            val ctx = currentCoroutineContext()
            require(file.length() in 32..0xffffffffL)
            val top = Box(0, 0, file.length()).children(file)
            require(top.none { it.type == 0x6d6f6f66 }) // moof
            val media = top.single { it.type == 0x6d646174 } // mdat
            val movie = top.single { it.type == 0x6d6f6f76 }.children(file)
            val track = movie.single { it.type == 0x7472616b }.children(file)
            val edit = track.singleOrNull { it.type == 0x65647473 }
            if (edit != null) {
                val list = edit.children(file).single { it.type == 0x656c7374 }.payload(file, 32)
                val version = list.int ushr 24
                require(version in 0..1 && list.int == 1)
                if (version == 1) list.long else list.int
                val skip = if (version == 1) list.long else list.int.toLong()
                require(skip in 0..4096 && list.int == 65536)
            }
            val mdia = track.single { it.type == 0x6d646961 }.children(file)
            val header = mdia.single { it.type == 0x6d646864 }.payload(file, 64)
            require(header.getInt(if (header.get(0).toInt() == 1) 20 else 12) == rate)
            val minf = mdia.single { it.type == 0x6d696e66 }.children(file)
            val boxes = minf.single { it.type == 0x7374626c }.children(file)
            require(boxes.none { it.type == 0x63747473 || it.type == 0x73656e63 }) // ctts, senc
            val desc = boxes.single { it.type == 0x73747364 }.payload(file, 64 * 1024)
            require(desc.getInt(4) == 1 && desc.getInt(12) == 0x6d703461) // mp4a
            val times = boxes.single { it.type == 0x73747473 }.payload(file, 24)
            val groups = times.getInt(4)
            val normal = times.getInt(8)
            require(groups in 1..2 && normal in 1..MAX_PACKETS && times.getInt(12) == 1024)
            if (groups == 2) require(times.getInt(16) == 1 && times.getInt(20) in 1..1024)
            val count = normal + groups - 1
            require(count <= MAX_PACKETS)
            val offsets = IntArray(count + 1)
            val sizes = boxes.single { it.type == 0x7374737a }.payload(file, MAX_TABLE + 12)
            val fixed = sizes.getInt(4)
            require(sizes.getInt(8) == count && fixed in 0..8192)
            if (fixed == 0) {
                require(sizes.remaining() == 12 + count * 4)
                sizes.position(12)
                sizes.asIntBuffer().get(offsets, 0, count)
            } else offsets.fill(fixed)
            val chunks = boxes.single { it.type == 0x7374636f || it.type == 0x636f3634 }
            val starts = chunks.payload(file, MAX_TABLE + 8)
            val n = starts.getInt(4)
            require(n in 1..count)
            val layout = boxes.single { it.type == 0x73747363 }.payload(file, MAX_TABLE)
            val changes = layout.getInt(4)
            require(changes in 1..n && layout.getInt(8) == 1)
            var rule = 0
            var packet = 0
            var pos = -1L
            for (chunk in 0 until n) {
                if (chunk and 2047 == 0) ctx.ensureActive()
                val address = if (chunks.type == 0x7374636f) {
                    starts.getInt(8 + 4 * chunk).toLong() and 0xffffffffL
                } else starts.getLong(8 + 8 * chunk)
                if (chunk == 0) pos = address
                require(address == pos && pos >= media.begin)
                if (rule + 1 < changes && layout.getInt(20 + 12 * rule) == chunk + 1) rule++
                val run = layout.getInt(12 + 12 * rule)
                require(run in 1..(count - packet) && layout.getInt(16 + 12 * rule) == 1)
                repeat(run) {
                    if (packet and 4095 == 0) ctx.ensureActive()
                    val length = offsets[packet]
                    require(length in 1..8192)
                    offsets[packet++] = pos.toInt()
                    pos += length
                }
                require(pos <= media.end)
            }
            require(packet == count && rule + 1 == changes)
            offsets[count] = pos.toInt()
            return AacPacketIndex(offsets)
        }
    }
}
