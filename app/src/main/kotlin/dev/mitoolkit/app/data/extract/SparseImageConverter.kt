package dev.mitoolkit.app.data.extract

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin Android sparse image (`0xED26FF3A`) to raw image converter (simg2img equivalent).
 */
object SparseImageConverter {

    private const val SPARSE_HEADER_MAGIC = 0xED26FF3A.toInt()
    private const val CHUNK_TYPE_RAW = 0xCAC1
    private const val CHUNK_TYPE_FILL = 0xCAC2
    private const val CHUNK_TYPE_DONT_CARE = 0xCAC3
    private const val CHUNK_TYPE_CRC32 = 0xCAC4

    fun isSparseImage(file: File): Boolean {
        if (!file.exists() || file.length() < 28) return false
        return runCatching {
            FileInputStream(file).use { fis ->
                val buf = ByteArray(4)
                if (fis.read(buf) != 4) return@use false
                ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN).int == SPARSE_HEADER_MAGIC
            }
        }.getOrDefault(false)
    }

    fun convertToRaw(
        sparseFile: File,
        rawFile: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ) {
        BufferedInputStream(FileInputStream(sparseFile), 64 * 1024).use { input ->
            val hdrBytes = ByteArray(28)
            if (readExact(input, hdrBytes) < 28) throw IOException("Truncated sparse header")
            val hdr = ByteBuffer.wrap(hdrBytes).order(ByteOrder.LITTLE_ENDIAN)

            val magic = hdr.int
            if (magic != SPARSE_HEADER_MAGIC) {
                throw IOException("Not an Android sparse image (magic=0x%08X)".format(magic))
            }
            val major = hdr.short.toInt() and 0xFFFF
            val minor = hdr.short.toInt() and 0xFFFF
            val fileHdrSz = hdr.short.toInt() and 0xFFFF
            val chunkHdrSz = hdr.short.toInt() and 0xFFFF
            val blkSz = hdr.int
            val totalBlks = hdr.int.toLong() and 0xFFFFFFFFL
            val totalChunks = hdr.int.toLong() and 0xFFFFFFFFL
            hdr.int // imageChecksum

            if (major != 1 || fileHdrSz < 28 || chunkHdrSz < 12) {
                throw IOException("Unsupported sparse format v$major.$minor")
            }
            if (fileHdrSz > 28) {
                skipExact(input, (fileHdrSz - 28).toLong())
            }

            val totalOutBytes = totalBlks * blkSz.toLong()
            var writtenBytes = 0L
            val zeroBlock = ByteArray(blkSz)
            val copyBuf = ByteArray(64 * 1024)

            rawFile.parentFile?.mkdirs()
            BufferedOutputStream(FileOutputStream(rawFile), 64 * 1024).use { out ->
                val chunkHdrBytes = ByteArray(chunkHdrSz)
                for (c in 0 until totalChunks) {
                    if (isCancelled()) throw InterruptedException("Cancelled")
                    if (readExact(input, chunkHdrBytes) < chunkHdrSz) {
                        throw IOException("Unexpected EOF at chunk $c")
                    }
                    val ch = ByteBuffer.wrap(chunkHdrBytes).order(ByteOrder.LITTLE_ENDIAN)
                    val chunkType = ch.short.toInt() and 0xFFFF
                    ch.short // reserved
                    val chunkBlks = ch.int.toLong() and 0xFFFFFFFFL
                    val totalSz = ch.int.toLong() and 0xFFFFFFFFL
                    val payloadSz = totalSz - chunkHdrSz

                    when (chunkType) {
                        CHUNK_TYPE_RAW -> {
                            var rem = payloadSz
                            while (rem > 0) {
                                val toRead = minOf(copyBuf.size.toLong(), rem).toInt()
                                val n = input.read(copyBuf, 0, toRead)
                                if (n <= 0) throw IOException("Unexpected EOF in RAW chunk")
                                out.write(copyBuf, 0, n)
                                rem -= n
                                writtenBytes += n
                            }
                        }
                        CHUNK_TYPE_FILL -> {
                            val fillBytes = ByteArray(4)
                            if (readExact(input, fillBytes) < 4) throw IOException("EOF in FILL chunk")
                            if (payloadSz > 4) skipExact(input, payloadSz - 4)
                            val fillBlock = ByteArray(blkSz)
                            for (i in 0 until blkSz step 4) {
                                fillBlock[i] = fillBytes[0]
                                if (i + 1 < blkSz) fillBlock[i + 1] = fillBytes[1]
                                if (i + 2 < blkSz) fillBlock[i + 2] = fillBytes[2]
                                if (i + 3 < blkSz) fillBlock[i + 3] = fillBytes[3]
                            }
                            repeat(chunkBlks.toInt()) {
                                out.write(fillBlock)
                                writtenBytes += blkSz
                            }
                        }
                        CHUNK_TYPE_DONT_CARE -> {
                            if (payloadSz > 0) skipExact(input, payloadSz)
                            repeat(chunkBlks.toInt()) {
                                out.write(zeroBlock)
                                writtenBytes += blkSz
                            }
                        }
                        CHUNK_TYPE_CRC32 -> {
                            if (payloadSz > 0) skipExact(input, payloadSz)
                        }
                        else -> throw IOException("Unknown sparse chunk type 0x%04X".format(chunkType))
                    }
                    onProgress(writtenBytes, totalOutBytes)
                }
            }
        }
    }

    private fun readExact(input: BufferedInputStream, dst: ByteArray): Int {
        var off = 0
        while (off < dst.size) {
            val n = input.read(dst, off, dst.size - off)
            if (n <= 0) break
            off += n
        }
        return off
    }

    private fun skipExact(input: BufferedInputStream, count: Long) {
        var rem = count
        while (rem > 0) {
            val skipped = input.skip(rem)
            if (skipped <= 0) {
                if (input.read() == -1) break
                rem--
            } else {
                rem -= skipped
            }
        }
    }
}
