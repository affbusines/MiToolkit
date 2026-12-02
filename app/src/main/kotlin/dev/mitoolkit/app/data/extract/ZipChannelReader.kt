package dev.mitoolkit.app.data.extract

import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

data class ZipChannelEntry(
    val name: String,
    val compressionMethod: Int,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val localHeaderOffset: Long,
    val dataOffset: Long,
    val isDirectory: Boolean
)

/**
 * Pure-Kotlin seekable ZIP / ZIP64 reader operating directly over a [FileChannel]
 * (e.g. SAF `ParcelFileDescriptor` or `RandomAccessFile.channel`) with zero full-file copying.
 */
object ZipChannelReader {

    private const val EOCD_SIG = 0x06054B50
    private const val ZIP64_EOCD_LOCATOR_SIG = 0x07064B50
    private const val ZIP64_EOCD_SIG = 0x06064B50
    private const val CD_HEADER_SIG = 0x02014B50
    private const val LOCAL_HEADER_SIG = 0x04034B50
    private const val ZIP64_EXTRA_ID = 0x0001

    fun listEntries(channel: FileChannel, fileSize: Long = channel.size()): List<ZipChannelEntry> {
        val searchLen = minOf(66_000L, fileSize).toInt()
        val tailStart = fileSize - searchLen
        val tail = readFully(channel, tailStart, searchLen)

        var eocdOffsetInTail = -1
        for (i in (tail.size - 22) downTo 0) {
            if (tail[i] == 0x50.toByte() &&
                tail[i + 1] == 0x4B.toByte() &&
                tail[i + 2] == 0x05.toByte() &&
                tail[i + 3] == 0x06.toByte()
            ) {
                val commentLen = ((tail[i + 20].toInt() and 0xFF) or ((tail[i + 21].toInt() and 0xFF) shl 8))
                if (i + 22 + commentLen == tail.size) {
                    eocdOffsetInTail = i
                    break
                }
            }
        }
        if (eocdOffsetInTail < 0) {
            throw IOException("ZIP End of Central Directory not found")
        }

        val eocdFileOffset = tailStart + eocdOffsetInTail
        val eocdBuf = ByteBuffer.wrap(tail, eocdOffsetInTail, 22).order(ByteOrder.LITTLE_ENDIAN)
        eocdBuf.int // sig
        eocdBuf.short // disk num
        eocdBuf.short // cd start disk
        eocdBuf.short // entries on disk
        var totalEntries = (eocdBuf.short.toInt() and 0xFFFF).toLong()
        var cdSize = eocdBuf.int.toLong() and 0xFFFFFFFFL
        var cdOffset = eocdBuf.int.toLong() and 0xFFFFFFFFL

        // Check ZIP64 if sentinel values are present
        if (totalEntries == 0xFFFFL || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
            val locOffset = eocdFileOffset - 20L
            if (locOffset >= 0L) {
                val locBuf = ByteBuffer.wrap(readFully(channel, locOffset, 20)).order(ByteOrder.LITTLE_ENDIAN)
                if (locBuf.int == ZIP64_EOCD_LOCATOR_SIG) {
                    locBuf.int // start disk
                    val z64Offset = locBuf.long
                    val z64Buf = ByteBuffer.wrap(readFully(channel, z64Offset, 56)).order(ByteOrder.LITTLE_ENDIAN)
                    if (z64Buf.int == ZIP64_EOCD_SIG) {
                        z64Buf.long // size of z64 eocd record
                        z64Buf.short // version made
                        z64Buf.short // version needed
                        z64Buf.int // disk num
                        z64Buf.int // cd disk
                        z64Buf.long // entries on disk
                        totalEntries = z64Buf.long
                        cdSize = z64Buf.long
                        cdOffset = z64Buf.long
                    }
                }
            }
        }

        if (cdSize <= 0L || cdSize > 64L * 1024L * 1024L) {
            throw IOException("Invalid ZIP Central Directory size: $cdSize")
        }

        val cdBytes = readFully(channel, cdOffset, cdSize.toInt())
        val cdBuf = ByteBuffer.wrap(cdBytes).order(ByteOrder.LITTLE_ENDIAN)
        val entries = ArrayList<ZipChannelEntry>(totalEntries.coerceAtMost(4096L).toInt())

        while (cdBuf.remaining() >= 46) {
            val sig = cdBuf.int
            if (sig != CD_HEADER_SIG) break
            cdBuf.short // version made
            cdBuf.short // version needed
            cdBuf.short // flags
            val method = cdBuf.short.toInt() and 0xFFFF
            cdBuf.short // mod time
            cdBuf.short // mod date
            cdBuf.int // crc32
            var compSize = cdBuf.int.toLong() and 0xFFFFFFFFL
            var uncompSize = cdBuf.int.toLong() and 0xFFFFFFFFL
            val nameLen = cdBuf.short.toInt() and 0xFFFF
            val extraLen = cdBuf.short.toInt() and 0xFFFF
            val commentLen = cdBuf.short.toInt() and 0xFFFF
            cdBuf.short // disk start
            cdBuf.short // internal attrs
            cdBuf.int // external attrs
            var localOff = cdBuf.int.toLong() and 0xFFFFFFFFL

            if (cdBuf.remaining() < nameLen + extraLen + commentLen) break
            val nameBytes = ByteArray(nameLen)
            cdBuf.get(nameBytes)
            val name = String(nameBytes, Charsets.UTF_8)

            val extraBytes = ByteArray(extraLen)
            cdBuf.get(extraBytes)
            if (commentLen > 0) cdBuf.position(cdBuf.position() + commentLen)

            if (compSize == 0xFFFFFFFFL || uncompSize == 0xFFFFFFFFL || localOff == 0xFFFFFFFFL) {
                val parsed = parseZip64Extra(extraBytes, uncompSize, compSize, localOff)
                uncompSize = parsed.first
                compSize = parsed.second
                localOff = parsed.third
            }

            entries.add(
                ZipChannelEntry(
                    name = name,
                    compressionMethod = method,
                    compressedSize = compSize,
                    uncompressedSize = uncompSize,
                    localHeaderOffset = localOff,
                    dataOffset = -1L,
                    isDirectory = name.endsWith("/")
                )
            )
        }
        return entries
    }

    fun resolveDataOffset(channel: FileChannel, entry: ZipChannelEntry): Long {
        if (entry.dataOffset >= 0L) return entry.dataOffset
        val lh = ByteBuffer.wrap(readFully(channel, entry.localHeaderOffset, 30)).order(ByteOrder.LITTLE_ENDIAN)
        if (lh.int != LOCAL_HEADER_SIG) {
            throw IOException("Invalid local ZIP header for ${entry.name}")
        }
        lh.position(26)
        val nameLen = lh.short.toInt() and 0xFFFF
        val extraLen = lh.short.toInt() and 0xFFFF
        return entry.localHeaderOffset + 30L + nameLen + extraLen
    }

    fun openEntryStream(channel: FileChannel, entry: ZipChannelEntry): InputStream {
        val dataOff = resolveDataOffset(channel, entry)
        val bounded = ChannelSliceInputStream(channel, dataOff, entry.compressedSize)
        return when (entry.compressionMethod) {
            0 -> bounded // STORED
            8 -> object : InflaterInputStream(bounded, Inflater(true), 64 * 1024) {
                override fun close() {
                    try {
                        super.close()
                    } finally {
                        inf.end()
                    }
                }
            }
            else -> throw IOException("Unsupported ZIP compression method ${entry.compressionMethod} for ${entry.name}")
        }
    }

    private fun parseZip64Extra(
        extra: ByteArray,
        origUncomp: Long,
        origComp: Long,
        origLocalOff: Long
    ): Triple<Long, Long, Long> {
        var uncomp = origUncomp
        var comp = origComp
        var localOff = origLocalOff
        val buf = ByteBuffer.wrap(extra).order(ByteOrder.LITTLE_ENDIAN)
        while (buf.remaining() >= 4) {
            val id = buf.short.toInt() and 0xFFFF
            val size = buf.short.toInt() and 0xFFFF
            if (buf.remaining() < size) break
            if (id == ZIP64_EXTRA_ID) {
                var rem = size
                if (origUncomp == 0xFFFFFFFFL && rem >= 8) {
                    uncomp = buf.long; rem -= 8
                }
                if (origComp == 0xFFFFFFFFL && rem >= 8) {
                    comp = buf.long; rem -= 8
                }
                if (origLocalOff == 0xFFFFFFFFL && rem >= 8) {
                    localOff = buf.long; rem -= 8
                }
                if (rem > 0) buf.position(buf.position() + rem)
                break
            } else {
                buf.position(buf.position() + size)
            }
        }
        return Triple(uncomp, comp, localOff)
    }

    private fun readFully(channel: FileChannel, offset: Long, len: Int): ByteArray {
        val out = ByteArray(len)
        val bb = ByteBuffer.wrap(out)
        var pos = offset
        while (bb.hasRemaining()) {
            val n = channel.read(bb, pos)
            if (n <= 0) throw IOException("Unexpected EOF reading ZIP at offset $offset")
            pos += n
        }
        return out
    }

    private class ChannelSliceInputStream(
        private val channel: FileChannel,
        private var pos: Long,
        private var remaining: Long
    ) : InputStream() {
        private val single = ByteArray(1)

        override fun read(): Int {
            val n = read(single, 0, 1)
            return if (n == -1) -1 else single[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val bb = ByteBuffer.wrap(b, off, toRead)
            val n = channel.read(bb, pos)
            if (n > 0) {
                pos += n
                remaining -= n
            }
            return n
        }
    }
}
