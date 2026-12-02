package dev.mitoolkit.app.data.extract

import com.github.luben.zstd.ZstdInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.tukaani.xz.XZInputStream
import timber.log.Timber
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream

enum class PartitionExtractStatus {
    PENDING,
    EXTRACTING,
    COMPLETED,
    FAILED
}

data class PayloadPartitionInfo(
    val name: String,
    val sizeBytes: Long
)

data class PayloadPartitionProgress(
    val name: String,
    val index: Int,
    val totalPartitions: Int,
    val totalBytes: Long,
    val writtenBytes: Long,
    val status: PartitionExtractStatus
) {
    val percent: Int
        get() = when {
            status == PartitionExtractStatus.COMPLETED -> 100
            totalBytes <= 0L -> 0
            else -> ((writtenBytes * 100L) / totalBytes).toInt().coerceIn(0, 99)
        }
}

/**
 * High-speed Android OTA `payload.bin` extractor.
 * - Supports reading standalone `payload.bin` OR reading directly from an uncompressed `STORED`
 *   `payload.bin` inside an OTA `.zip` via [FileChannel] + [baseOffset] (zero GB copy!).
 * - Supports selective partition extraction (e.g. `boot.img` / `init_boot.img` / `recovery.img` only).
 * - Uses memory-bounded workers + streaming fallback + `onFileReady` callback for immediate export/cleanup.
 */
object PayloadBinExtractor {

    private const val MAGIC = "CrAU"
    private const val OP_REPLACE = 0
    private const val OP_REPLACE_BZ = 1
    private const val OP_SOURCE_COPY = 4
    private const val OP_SOURCE_BSDIFF = 5
    private const val OP_ZERO = 6
    private const val OP_DISCARD = 7
    private const val OP_REPLACE_XZ = 8
    private const val OP_PUFFDIFF = 9
    private const val OP_BROTLI_BSDIFF = 10
    private const val OP_ZUCCHINI = 11
    private const val OP_LZ4DIFF_BSDIFF = 12
    private const val OP_LZ4DIFF_PUFFDIFF = 13
    private const val OP_ZSTD = 14

    // Bounded to 4 MB per parallel chunk so concurrent workers stay well under 24 MB total RAM
    private const val MAX_IN_MEMORY_OP_BYTES = 4L * 1024L * 1024L

    private data class InstallOp(
        val type: Int,
        val dataOffset: Long,
        val dataLength: Long,
        val dstExtents: List<Pair<Long, Long>>
    )

    private data class PartitionUpdate(
        val name: String,
        val newSizeBytes: Long,
        val operations: List<InstallOp>
    )

    private data class ParsedHeader(
        val blockSize: Int,
        val dataBlobStart: Long,
        val partitions: List<PartitionUpdate>
    )

    /**
     * Quickly reads only the payload manifest (< 50ms) and lists all partitions + sizes.
     */
    fun inspectPartitions(channel: FileChannel, baseOffset: Long = 0L): List<PayloadPartitionInfo> {
        val parsed = readHeaderAndManifest(channel, baseOffset)
        val blockSizeLong = parsed.blockSize.toLong()
        return parsed.partitions.map { part ->
            val extentBytes = part.operations.sumOf { op ->
                op.dstExtents.sumOf { it.second } * blockSizeLong
            }
            val size = if (part.newSizeBytes > 0L) part.newSizeBytes else extentBytes
            PayloadPartitionInfo(name = part.name, sizeBytes = size)
        }
    }

    fun extract(
        payloadFile: File,
        outputDir: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Int, Int) -> Unit = { _, _, _ -> }
    ): List<File> {
        return extractWithDetails(
            payloadFile = payloadFile,
            outputDir = outputDir,
            selectedPartitions = null,
            isCancelled = isCancelled,
            onOverallProgress = { activeName, doneBytes, totalBytes, doneCount, totalCount ->
                val pct = if (totalBytes > 0L) ((doneBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                onProgress("Extracting $activeName ($pct%)", doneCount, totalCount)
            },
            onPartitionsUpdated = {}
        )
    }

    fun extractWithDetails(
        payloadFile: File,
        outputDir: File,
        selectedPartitions: Set<String>? = null,
        isCancelled: () -> Boolean = { false },
        onOverallProgress: (
            activePartition: String,
            overallDoneBytes: Long,
            overallTotalBytes: Long,
            activeIndex: Int,
            totalPartitions: Int
        ) -> Unit = { _, _, _, _, _ -> },
        onPartitionsUpdated: (List<PayloadPartitionProgress>) -> Unit = {},
        onPartitionFileReady: ((String, File) -> Unit)? = null
    ): List<File> {
        RandomAccessFile(payloadFile, "r").use { raf ->
            return extractFromChannel(
                inChannel = raf.channel,
                baseOffset = 0L,
                outputDir = outputDir,
                selectedPartitions = selectedPartitions,
                isCancelled = isCancelled,
                onOverallProgress = onOverallProgress,
                onPartitionsUpdated = onPartitionsUpdated,
                onPartitionFileReady = onPartitionFileReady
            )
        }
    }

    fun extractFromChannel(
        inChannel: FileChannel,
        baseOffset: Long = 0L,
        outputDir: File,
        selectedPartitions: Set<String>? = null,
        isCancelled: () -> Boolean = { false },
        onOverallProgress: (
            activePartition: String,
            overallDoneBytes: Long,
            overallTotalBytes: Long,
            activeIndex: Int,
            totalPartitions: Int
        ) -> Unit = { _, _, _, _, _ -> },
        onPartitionsUpdated: (List<PayloadPartitionProgress>) -> Unit = {},
        onPartitionFileReady: ((String, File) -> Unit)? = null
    ): List<File> {
        outputDir.mkdirs()

        val parsed = readHeaderAndManifest(inChannel, baseOffset)
        val blockSizeLong = parsed.blockSize.toLong()
        val dataBlobStart = parsed.dataBlobStart

        val partitions = if (selectedPartitions.isNullOrEmpty()) {
            parsed.partitions
        } else {
            parsed.partitions.filter { selectedPartitions.contains(it.name) }
        }
        if (partitions.isEmpty()) {
            throw IOException("No matching partitions selected in payload.bin")
        }

        val partitionTotals = partitions.map { part ->
            val extentsBytes = part.operations.sumOf { op ->
                op.dstExtents.sumOf { it.second } * blockSizeLong
            }
            if (part.newSizeBytes > 0L) part.newSizeBytes else extentsBytes
        }
        val overallTotalBytes = partitionTotals.sum().coerceAtLeast(1L)
        var overallCompletedPartitionsBytes = 0L

        val progressList = partitions.mapIndexed { idx, part ->
            PayloadPartitionProgress(
                name = part.name,
                index = idx + 1,
                totalPartitions = partitions.size,
                totalBytes = partitionTotals[idx],
                writtenBytes = 0L,
                status = PartitionExtractStatus.PENDING
            )
        }.toMutableList()
        onPartitionsUpdated(progressList.toList())

        val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(2, 3)
        val executor = Executors.newFixedThreadPool(workerCount)
        val extracted = mutableListOf<File>()
        var lastUiNotifyMs = 0L

        fun notifyProgress(idx: Int, written: Long, force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (!force && now - lastUiNotifyMs < 150L) return
            lastUiNotifyMs = now
            val current = progressList[idx]
            progressList[idx] = current.copy(
                writtenBytes = written.coerceAtMost(current.totalBytes)
            )
            onPartitionsUpdated(progressList.toList())
            onOverallProgress(
                "${current.name}.img",
                overallCompletedPartitionsBytes + written.coerceAtMost(current.totalBytes),
                overallTotalBytes,
                idx + 1,
                partitions.size
            )
        }

        try {
            partitions.forEachIndexed { idx, part ->
                if (isCancelled()) throw InterruptedException("Cancelled")

                val partTargetSize = partitionTotals[idx]
                // Check free space on destination volume before writing huge partitions
                val avail = outputDir.usableSpace
                if (avail in 1 until (partTargetSize + 32L * 1024L * 1024L)) {
                    throw IOException(
                        "Insufficient free storage for ${part.name}.img " +
                            "(need ${"%.2f".format(partTargetSize / (1024.0 * 1024 * 1024))} GB, " +
                            "available ${"%.2f".format(avail / (1024.0 * 1024 * 1024))} GB)"
                    )
                }

                progressList[idx] = progressList[idx].copy(status = PartitionExtractStatus.EXTRACTING)
                notifyProgress(idx, 0L, force = true)

                val outFile = File(outputDir, "${part.name}.img")
                val writtenAtomic = AtomicLong(0L)

                RandomAccessFile(outFile, "rw").use { outRaf ->
                    outRaf.setLength(0L)
                    if (part.newSizeBytes > 0L) {
                        outRaf.setLength(part.newSizeBytes)
                    }

                    val activeOps = part.operations.filter { it.dstExtents.isNotEmpty() }
                    val batchSize = workerCount * 2
                    var opCursor = 0

                    while (opCursor < activeOps.size) {
                        if (isCancelled()) throw InterruptedException("Cancelled")
                        val batchEnd = minOf(opCursor + batchSize, activeOps.size)
                        val batch = activeOps.subList(opCursor, batchEnd)

                        val canParallelizeBatch = batch.all { op ->
                            val outBytes = op.dstExtents.sumOf { it.second } * blockSizeLong
                            (op.type == OP_REPLACE || op.type == OP_REPLACE_XZ ||
                                op.type == OP_REPLACE_BZ || op.type == OP_ZSTD ||
                                op.type == OP_ZERO || op.type == OP_DISCARD) &&
                                op.dataLength <= MAX_IN_MEMORY_OP_BYTES &&
                                outBytes <= MAX_IN_MEMORY_OP_BYTES
                        }

                        if (canParallelizeBatch && batch.size > 1) {
                            val futures: List<Future<Pair<InstallOp, ByteArray?>>> = batch.map { op ->
                                executor.submit(Callable {
                                    if (isCancelled()) throw InterruptedException("Cancelled")
                                    val expectedBytes = (op.dstExtents.sumOf { it.second } * blockSizeLong).toInt()
                                    op to decodeOpToByteArray(inChannel, dataBlobStart, op, expectedBytes, part.name)
                                })
                            }

                            val decodedResults = try {
                                futures.map { it.get() }
                            } catch (ee: ExecutionException) {
                                throw (ee.cause ?: ee)
                            }

                            for ((op, decodedBytes) in decodedResults) {
                                if (isCancelled()) throw InterruptedException("Cancelled")
                                val opOutBytes = op.dstExtents.sumOf { it.second } * blockSizeLong
                                if (decodedBytes != null) {
                                    writeByteArrayToExtents(outRaf, blockSizeLong, op.dstExtents, decodedBytes)
                                } else {
                                    handleZeroExtents(outRaf, part.newSizeBytes, blockSizeLong, op.dstExtents)
                                }
                                val totalWritten = writtenAtomic.addAndGet(opOutBytes)
                                notifyProgress(idx, totalWritten)
                            }
                        } else {
                            for (op in batch) {
                                if (isCancelled()) throw InterruptedException("Cancelled")
                                val opOutBytes = op.dstExtents.sumOf { it.second } * blockSizeLong
                                processSingleOpStreaming(
                                    inChannel = inChannel,
                                    dataBlobStart = dataBlobStart,
                                    outRaf = outRaf,
                                    partNewSizeBytes = part.newSizeBytes,
                                    blockSize = blockSizeLong,
                                    op = op,
                                    partName = part.name,
                                    isCancelled = isCancelled,
                                    onBytesWritten = { delta ->
                                        val totalWritten = writtenAtomic.addAndGet(delta)
                                        notifyProgress(idx, totalWritten)
                                    }
                                )
                                if (op.type == OP_ZERO || op.type == OP_DISCARD) {
                                    val totalWritten = writtenAtomic.addAndGet(opOutBytes)
                                    notifyProgress(idx, totalWritten)
                                }
                            }
                        }
                        opCursor = batchEnd
                    }

                    if (part.newSizeBytes > 0L) {
                        outRaf.setLength(part.newSizeBytes)
                    }
                }

                overallCompletedPartitionsBytes += partTargetSize
                progressList[idx] = progressList[idx].copy(
                    writtenBytes = partTargetSize,
                    status = PartitionExtractStatus.COMPLETED
                )
                onPartitionsUpdated(progressList.toList())
                onOverallProgress(
                    "${part.name}.img",
                    overallCompletedPartitionsBytes,
                    overallTotalBytes,
                    idx + 1,
                    partitions.size
                )

                if (onPartitionFileReady != null) {
                    onPartitionFileReady("${part.name}.img", outFile)
                } else {
                    extracted.add(outFile)
                }
            }
        } catch (t: Throwable) {
            val activeIdx = progressList.indexOfFirst { it.status == PartitionExtractStatus.EXTRACTING }
            if (activeIdx >= 0) {
                val active = progressList[activeIdx]
                if (t is InterruptedException) {
                    runCatching { File(outputDir, "${active.name}.img").delete() }
                } else {
                    progressList[activeIdx] = active.copy(status = PartitionExtractStatus.FAILED)
                    onPartitionsUpdated(progressList.toList())
                }
            }
            throw t
        } finally {
            executor.shutdownNow()
        }
        return extracted
    }

    private fun readHeaderAndManifest(channel: FileChannel, baseOffset: Long): ParsedHeader {
        val headerBytes = readExactFromChannel(channel, baseOffset, 24)
        val hb = ByteBuffer.wrap(headerBytes).order(ByteOrder.BIG_ENDIAN)
        val magic = ByteArray(4)
        hb.get(magic)
        if (String(magic, Charsets.US_ASCII) != MAGIC) {
            throw IOException("Not a valid OTA payload.bin (missing CrAU magic)")
        }

        val version = hb.long
        val manifestSizeLong = hb.long
        if (manifestSizeLong <= 0L || manifestSizeLong > 256L * 1024L * 1024L) {
            throw IOException("Invalid payload manifest size: $manifestSizeLong")
        }
        val manifestSize = manifestSizeLong.toInt()
        val metadataSigSize = if (version >= 2L) hb.int else 0
        val manifestStart = baseOffset + if (version >= 2L) 24L else 20L

        val manifestBytes = readExactFromChannel(channel, manifestStart, manifestSize)
        val dataBlobStart = manifestStart + manifestSize.toLong() + metadataSigSize.coerceAtLeast(0).toLong()
        val (blockSize, partitions) = parseManifest(manifestBytes)
        return ParsedHeader(blockSize, dataBlobStart, partitions)
    }

    private fun decodeOpToByteArray(
        inChannel: FileChannel,
        dataBlobStart: Long,
        op: InstallOp,
        expectedBytes: Int,
        partName: String
    ): ByteArray? {
        val hintSize = expectedBytes.coerceIn(4096, MAX_IN_MEMORY_OP_BYTES.toInt())
        return when (op.type) {
            OP_ZERO, OP_DISCARD -> null
            OP_REPLACE -> readExactFromChannel(inChannel, dataBlobStart + op.dataOffset, op.dataLength.toInt())
            OP_REPLACE_XZ -> {
                val compressed = readExactFromChannel(inChannel, dataBlobStart + op.dataOffset, op.dataLength.toInt())
                decompressXzSmart(compressed, hintSize, partName, op.dataOffset)
            }
            OP_REPLACE_BZ -> {
                val compressed = readExactFromChannel(inChannel, dataBlobStart + op.dataOffset, op.dataLength.toInt())
                BZip2CompressorInputStream(ByteArrayInputStream(compressed)).use { it.readAllBytesCompat(hintSize) }
            }
            OP_ZSTD -> {
                val compressed = readExactFromChannel(inChannel, dataBlobStart + op.dataOffset, op.dataLength.toInt())
                ZstdInputStream(ByteArrayInputStream(compressed)).use { it.readAllBytesCompat(hintSize) }
            }
            OP_SOURCE_COPY, OP_SOURCE_BSDIFF, OP_PUFFDIFF, OP_BROTLI_BSDIFF,
            OP_ZUCCHINI, OP_LZ4DIFF_BSDIFF, OP_LZ4DIFF_PUFFDIFF -> {
                throw IOException("Incremental/delta OTA operation (type=${op.type}) on $partName requires the original source image and cannot be extracted standalone.")
            }
            else -> ByteArray(0)
        }
    }

    private fun processSingleOpStreaming(
        inChannel: FileChannel,
        dataBlobStart: Long,
        outRaf: RandomAccessFile,
        partNewSizeBytes: Long,
        blockSize: Long,
        op: InstallOp,
        partName: String,
        isCancelled: () -> Boolean,
        onBytesWritten: (Long) -> Unit
    ) {
        when (op.type) {
            OP_REPLACE -> {
                val raw = ChannelBoundedInputStream(inChannel, dataBlobStart + op.dataOffset, op.dataLength)
                writeStreamToExtents(outRaf, blockSize, op.dstExtents, BufferedInputStream(raw, 256 * 1024), isCancelled, onBytesWritten)
            }
            OP_REPLACE_XZ -> {
                val raw = BufferedInputStream(
                    ChannelBoundedInputStream(inChannel, dataBlobStart + op.dataOffset, op.dataLength),
                    256 * 1024
                )
                raw.mark(16)
                val probe = ByteArray(8)
                val probeLen = raw.read(probe).coerceAtLeast(0)
                raw.reset()
                openXzOrFallbackStream(raw, probe, probeLen, partName, op.dataOffset, op.dataLength).use { dec ->
                    writeStreamToExtents(outRaf, blockSize, op.dstExtents, dec, isCancelled, onBytesWritten)
                }
            }
            OP_REPLACE_BZ -> {
                val raw = ChannelBoundedInputStream(inChannel, dataBlobStart + op.dataOffset, op.dataLength)
                BZip2CompressorInputStream(BufferedInputStream(raw, 256 * 1024)).use { bz ->
                    writeStreamToExtents(outRaf, blockSize, op.dstExtents, bz, isCancelled, onBytesWritten)
                }
            }
            OP_ZSTD -> {
                val raw = ChannelBoundedInputStream(inChannel, dataBlobStart + op.dataOffset, op.dataLength)
                ZstdInputStream(BufferedInputStream(raw, 256 * 1024)).use { zstd ->
                    writeStreamToExtents(outRaf, blockSize, op.dstExtents, zstd, isCancelled, onBytesWritten)
                }
            }
            OP_ZERO, OP_DISCARD -> {
                handleZeroExtents(outRaf, partNewSizeBytes, blockSize, op.dstExtents)
            }
            OP_SOURCE_COPY, OP_SOURCE_BSDIFF, OP_PUFFDIFF, OP_BROTLI_BSDIFF,
            OP_ZUCCHINI, OP_LZ4DIFF_BSDIFF, OP_LZ4DIFF_PUFFDIFF -> {
                throw IOException("Incremental/delta OTA operation (type=${op.type}) on $partName requires the original source image and cannot be extracted standalone.")
            }
            else -> Timber.w("Skipping unknown InstallOperation type %d on %s", op.type, partName)
        }
    }

    private fun handleZeroExtents(
        outRaf: RandomAccessFile,
        partNewSizeBytes: Long,
        blockSize: Long,
        extents: List<Pair<Long, Long>>
    ) {
        if (partNewSizeBytes > 0L) return
        var maxEnd = outRaf.length()
        for ((startBlock, numBlocks) in extents) {
            if (startBlock == -1L || numBlocks <= 0L) continue
            val end = (startBlock + numBlocks) * blockSize
            if (end > maxEnd) maxEnd = end
        }
        if (maxEnd > outRaf.length()) {
            outRaf.setLength(maxEnd)
        }
    }

    private fun writeByteArrayToExtents(
        outRaf: RandomAccessFile,
        blockSize: Long,
        extents: List<Pair<Long, Long>>,
        data: ByteArray
    ) {
        var offset = 0
        for ((startBlock, numBlocks) in extents) {
            val extentBytes = (numBlocks * blockSize).coerceAtMost((data.size - offset).toLong()).toInt()
            if (extentBytes <= 0) continue
            if (startBlock != -1L) {
                outRaf.seek(startBlock * blockSize)
                outRaf.write(data, offset, extentBytes)
            }
            offset += extentBytes
            if (offset >= data.size) break
        }
    }

    private fun writeStreamToExtents(
        outRaf: RandomAccessFile,
        blockSize: Long,
        extents: List<Pair<Long, Long>>,
        input: InputStream,
        isCancelled: () -> Boolean,
        onBytesWritten: (Long) -> Unit
    ) {
        val buf = ByteArray(256 * 1024)
        for ((startBlock, numBlocks) in extents) {
            var remaining = numBlocks * blockSize
            if (remaining <= 0L) continue

            if (startBlock == -1L) {
                while (remaining > 0L) {
                    if (isCancelled()) throw InterruptedException("Cancelled")
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                    if (n == -1) break
                    remaining -= n
                    onBytesWritten(n.toLong())
                }
                continue
            }

            outRaf.seek(startBlock * blockSize)
            while (remaining > 0L) {
                if (isCancelled()) throw InterruptedException("Cancelled")
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val n = input.read(buf, 0, toRead)
                if (n == -1) break
                outRaf.write(buf, 0, n)
                remaining -= n
                onBytesWritten(n.toLong())
            }
        }
    }

    private fun decompressXzSmart(
        compressed: ByteArray,
        hintSize: Int,
        partName: String,
        opOffset: Long
    ): ByteArray {
        val stream = openXzOrFallbackStream(
            ByteArrayInputStream(compressed),
            compressed,
            minOf(8, compressed.size),
            partName,
            opOffset,
            compressed.size.toLong()
        )
        return stream.use { it.readAllBytesCompat(hintSize) }
    }

    private fun openXzOrFallbackStream(
        input: InputStream,
        magic: ByteArray,
        magicLen: Int,
        partName: String,
        opOffset: Long,
        opLength: Long
    ): InputStream {
        val isXz = magicLen >= 6 &&
            magic[0] == 0xFD.toByte() && magic[1] == 0x37.toByte() &&
            magic[2] == 0x7A.toByte() && magic[3] == 0x58.toByte() &&
            magic[4] == 0x5A.toByte() && magic[5] == 0x00.toByte()
        if (isXz) return XZInputStream(input)

        val isZstd = magicLen >= 4 &&
            magic[0] == 0x28.toByte() && magic[1] == 0xB5.toByte() &&
            magic[2] == 0x2F.toByte() && magic[3] == 0xFD.toByte()
        if (isZstd) return ZstdInputStream(input)

        val isGzip = magicLen >= 2 &&
            magic[0] == 0x1F.toByte() && magic[1] == 0x8B.toByte()
        if (isGzip) return GZIPInputStream(input)

        val hex = (0 until magicLen).joinToString("") { "%02X".format(magic[it]) }
        val allZeros = magicLen > 0 && (0 until magicLen).all { magic[it] == 0.toByte() }
        if (allZeros) {
            throw IOException(
                "$partName.img corrupt/incomplete at blob offset $opOffset (all-zero bytes instead of XZ header). Re-download or check ROM zip MD5."
            )
        }
        throw IOException(
            "$partName.img: invalid XZ stream at blob offset $opOffset (len=$opLength, magic=$hex)."
        )
    }

    private fun readExactFromChannel(channel: FileChannel, offset: Long, length: Int): ByteArray {
        val out = ByteArray(length)
        val bb = ByteBuffer.wrap(out)
        var pos = offset
        while (bb.hasRemaining()) {
            val n = channel.read(bb, pos)
            if (n == -1) throw IOException("Unexpected EOF reading payload blob at offset $offset")
            pos += n
        }
        return out
    }

    private fun InputStream.readAllBytesCompat(initialCapacity: Int = 64 * 1024): ByteArray {
        val baos = ByteArrayOutputStream(initialCapacity)
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = read(buf)
            if (n == -1) break
            baos.write(buf, 0, n)
        }
        return baos.toByteArray()
    }

    private class ChannelBoundedInputStream(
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

    // ─── Protobuf wire parser for DeltaArchiveManifest ────────────────────────

    private fun parseManifest(bytes: ByteArray): Pair<Int, List<PartitionUpdate>> {
        val reader = ProtoReader(bytes, 0, bytes.size)
        var blockSize = 4096
        val partitions = mutableListOf<PartitionUpdate>()

        while (reader.hasNext()) {
            val tag = reader.readVarint().toInt()
            val field = tag ushr 3
            val wire = tag and 0x7
            when {
                field == 3 && wire == 0 -> blockSize = reader.readVarint().toInt()
                field == 13 && wire == 2 -> {
                    val len = reader.readLength()
                    partitions.add(parsePartitionUpdate(reader.slice(len)))
                }
                else -> reader.skip(wire)
            }
        }
        return blockSize to partitions
    }

    private fun parsePartitionUpdate(reader: ProtoReader): PartitionUpdate {
        var name = "unknown"
        var newSizeBytes = 0L
        val ops = mutableListOf<InstallOp>()
        while (reader.hasNext()) {
            val tag = reader.readVarint().toInt()
            val field = tag ushr 3
            val wire = tag and 0x7
            when {
                field == 1 && wire == 2 -> name = reader.readString()
                field == 7 && wire == 2 -> {
                    val len = reader.readLength()
                    newSizeBytes = parsePartitionInfoSize(reader.slice(len))
                }
                field == 8 && wire == 2 -> {
                    val len = reader.readLength()
                    ops.add(parseInstallOp(reader.slice(len)))
                }
                else -> reader.skip(wire)
            }
        }
        return PartitionUpdate(name, newSizeBytes, ops)
    }

    private fun parsePartitionInfoSize(reader: ProtoReader): Long {
        var size = 0L
        while (reader.hasNext()) {
            val tag = reader.readVarint().toInt()
            val field = tag ushr 3
            val wire = tag and 0x7
            when {
                field == 1 && wire == 0 -> size = reader.readVarint()
                else -> reader.skip(wire)
            }
        }
        return size
    }

    private fun parseInstallOp(reader: ProtoReader): InstallOp {
        var type = 0
        var dataOffset = 0L
        var dataLength = 0L
        val dstExtents = mutableListOf<Pair<Long, Long>>()
        while (reader.hasNext()) {
            val tag = reader.readVarint().toInt()
            val field = tag ushr 3
            val wire = tag and 0x7
            when {
                field == 1 && wire == 0 -> type = reader.readVarint().toInt()
                field == 2 && wire == 0 -> dataOffset = reader.readVarint()
                field == 3 && wire == 0 -> dataLength = reader.readVarint()
                field == 6 && wire == 2 -> {
                    val len = reader.readLength()
                    dstExtents.add(parseExtent(reader.slice(len)))
                }
                else -> reader.skip(wire)
            }
        }
        return InstallOp(type, dataOffset, dataLength, dstExtents)
    }

    private fun parseExtent(reader: ProtoReader): Pair<Long, Long> {
        var startBlock = 0L
        var numBlocks = 0L
        while (reader.hasNext()) {
            val tag = reader.readVarint().toInt()
            val field = tag ushr 3
            val wire = tag and 0x7
            when {
                field == 1 && wire == 0 -> startBlock = reader.readVarint()
                field == 2 && wire == 0 -> numBlocks = reader.readVarint()
                else -> reader.skip(wire)
            }
        }
        return startBlock to numBlocks
    }

    private class ProtoReader(private val buf: ByteArray, private var pos: Int, private val end: Int) {
        fun hasNext(): Boolean = pos < end

        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (pos < end) {
                val b = buf[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
                if (shift >= 70) throw IOException("Malformed protobuf varint")
            }
            throw IOException("Truncated protobuf varint")
        }

        fun readLength(): Int {
            val len = readVarint()
            if (len < 0L || len > (end - pos).toLong()) {
                throw IOException("Invalid protobuf length $len (remaining=${end - pos})")
            }
            return len.toInt()
        }

        fun readString(): String {
            val len = readLength()
            val str = String(buf, pos, len, Charsets.UTF_8)
            pos += len
            return str
        }

        fun slice(len: Int): ProtoReader {
            if (len < 0 || pos + len > end) {
                throw IOException("Invalid protobuf slice length $len (remaining=${end - pos})")
            }
            val sub = ProtoReader(buf, pos, pos + len)
            pos += len
            return sub
        }

        fun skip(wire: Int) {
            when (wire) {
                0 -> readVarint()
                1 -> {
                    if (pos + 8 > end) throw IOException("Truncated fixed64 field")
                    pos += 8
                }
                2 -> {
                    val len = readLength()
                    pos += len
                }
                5 -> {
                    if (pos + 4 > end) throw IOException("Truncated fixed32 field")
                    pos += 4
                }
                else -> throw IOException("Unsupported protobuf wire type $wire")
            }
        }
    }
}
