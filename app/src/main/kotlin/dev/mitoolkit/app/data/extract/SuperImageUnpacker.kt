package dev.mitoolkit.app.data.extract

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin Android Dynamic Partition (`super.img`) unpacker (lpunpack equivalent).
 * Handles both sparse and raw super images.
 */
object SuperImageUnpacker {

    private const val LP_METADATA_GEOMETRY_MAGIC = 0x616C4467
    private const val LP_METADATA_HEADER_MAGIC = 0x414C5030
    private const val LP_METADATA_GEOMETRY_OFFSET = 4096L
    private const val LP_METADATA_OFFSET = 4096L + 4096L // primary geometry (4K) + backup (4K)? Wait: in AOSP primary metadata starts at 4096+4096 = 8192? Actually geometry is 4096 at 4096, backup geometry at 8192, metadata at 12288! Let's scan at 4096, 8192, 12288 to be 100% safe!
    private const val LP_SECTOR_SIZE = 512L

    private data class PartitionEntry(
        val name: String,
        val firstExtentIdx: Int,
        val numExtents: Int
    )

    private data class ExtentEntry(
        val numSectors: Long,
        val targetType: Int,
        val targetData: Long
    )

    fun inspectPartitions(superImg: File): List<PayloadPartitionInfo> {
        // For raw super.img we can read metadata directly without touching disk;
        // for sparse super.img unpack first 1 MB chunk in memory if needed, or return empty to unpack directly.
        if (SparseImageConverter.isSparseImage(superImg)) {
            return emptyList()
        }
        RandomAccessFile(superImg, "r").use { raf ->
            val metaOffset = findMetadataOffset(raf) ?: return emptyList()
            raf.seek(metaOffset)
            val hdrBytes = ByteArray(256)
            raf.readFully(hdrBytes)
            val hdr = ByteBuffer.wrap(hdrBytes).order(ByteOrder.LITTLE_ENDIAN)
            if (hdr.int != LP_METADATA_HEADER_MAGIC) return emptyList()
            hdr.short; hdr.short // major/minor
            val headerSize = hdr.int
            hdr.position(hdr.position() + 32)
            val tablesSize = hdr.int
            hdr.position(hdr.position() + 32)
            val partOffset = hdr.int; val partCount = hdr.int; val partEntrySize = hdr.int
            val extOffset = hdr.int; val extCount = hdr.int; val extEntrySize = hdr.int

            val tableBytes = ByteArray(tablesSize)
            raf.seek(metaOffset + headerSize)
            raf.readFully(tableBytes)

            val extents = (0 until extCount).map { i ->
                val base = extOffset + i * extEntrySize
                val buf = ByteBuffer.wrap(tableBytes, base, extEntrySize).order(ByteOrder.LITTLE_ENDIAN)
                buf.long
            }

            val out = mutableListOf<PayloadPartitionInfo>()
            for (i in 0 until partCount) {
                val base = partOffset + i * partEntrySize
                val buf = ByteBuffer.wrap(tableBytes, base, partEntrySize).order(ByteOrder.LITTLE_ENDIAN)
                val nameBytes = ByteArray(36)
                buf.get(nameBytes)
                val name = nameBytes.takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8)
                buf.int // attributes
                val firstExt = buf.int
                val numExt = buf.int
                if (name.isNotBlank() && numExt > 0) {
                    var sectors = 0L
                    for (e in firstExt until minOf(firstExt + numExt, extents.size)) {
                        sectors += extents[e]
                    }
                    out.add(PayloadPartitionInfo(name = name, sizeBytes = sectors * LP_SECTOR_SIZE))
                }
            }
            return out
        }
    }

    fun unpack(
        superImg: File,
        outputDir: File,
        selectedPartitions: Set<String>? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Int, Int) -> Unit = { _, _, _ -> },
        onPartitionFileReady: ((String, File) -> Unit)? = null
    ): List<File> {
        outputDir.mkdirs()

        // If sparse, convert to temporary raw file first
        var tempRaw: File? = null
        val rawSuper = if (SparseImageConverter.isSparseImage(superImg)) {
            onProgress("Converting sparse super.img to raw...", 0, 100)
            File(outputDir, ".tmp_super_raw.img").also { tmp ->
                tempRaw = tmp
                SparseImageConverter.convertToRaw(superImg, tmp, isCancelled)
            }
        } else {
            superImg
        }

        try {
            RandomAccessFile(rawSuper, "r").use { raf ->
                val metaOffset = findMetadataOffset(raf)
                    ?: throw IOException("LP metadata header (0x414C5030) not found in ${superImg.name}")

                raf.seek(metaOffset)
                val hdrBytes = ByteArray(256)
                raf.readFully(hdrBytes)
                val hdr = ByteBuffer.wrap(hdrBytes).order(ByteOrder.LITTLE_ENDIAN)

                val magic = hdr.int
                if (magic != LP_METADATA_HEADER_MAGIC) {
                    throw IOException("Invalid LP metadata magic")
                }
                val major = hdr.short.toInt() and 0xFFFF
                val minor = hdr.short.toInt() and 0xFFFF
                val headerSize = hdr.int
                hdr.position(hdr.position() + 32) // header_checksum
                val tablesSize = hdr.int
                hdr.position(hdr.position() + 32) // tables_checksum

                // Table descriptors (16 bytes each: offset, num_entries, entry_size)
                val partOffset = hdr.int; val partCount = hdr.int; val partEntrySize = hdr.int
                val extOffset = hdr.int; val extCount = hdr.int; val extEntrySize = hdr.int
                // skip groups, block_devices

                val tablesBase = metaOffset + headerSize
                val tableBytes = ByteArray(tablesSize)
                raf.seek(tablesBase)
                raf.readFully(tableBytes)

                val partitions = mutableListOf<PartitionEntry>()
                for (i in 0 until partCount) {
                    val base = partOffset + i * partEntrySize
                    val buf = ByteBuffer.wrap(tableBytes, base, partEntrySize).order(ByteOrder.LITTLE_ENDIAN)
                    val nameBytes = ByteArray(36)
                    buf.get(nameBytes)
                    val name = nameBytes.takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8)
                    buf.int // attributes
                    val firstExt = buf.int
                    val numExt = buf.int
                    if (name.isNotBlank() && numExt > 0 &&
                        (selectedPartitions.isNullOrEmpty() || selectedPartitions.contains(name))
                    ) {
                        partitions.add(PartitionEntry(name, firstExt, numExt))
                    }
                }

                val extents = mutableListOf<ExtentEntry>()
                for (i in 0 until extCount) {
                    val base = extOffset + i * extEntrySize
                    val buf = ByteBuffer.wrap(tableBytes, base, extEntrySize).order(ByteOrder.LITTLE_ENDIAN)
                    val numSectors = buf.long
                    val targetType = buf.int
                    val targetData = buf.long
                    extents.add(ExtentEntry(numSectors, targetType, targetData))
                }

                val extractedFiles = mutableListOf<File>()
                val copyBuf = ByteArray(128 * 1024)

                partitions.forEachIndexed { idx, part ->
                    if (isCancelled()) throw InterruptedException("Cancelled")
                    onProgress("Unpacking ${part.name}.img", idx + 1, partitions.size)
                    val outFile = File(outputDir, "${part.name}.img")
                    FileOutputStream(outFile).use { fos ->
                        for (eIdx in part.firstExtentIdx until (part.firstExtentIdx + part.numExtents)) {
                            val ext = extents[eIdx]
                            val byteLen = ext.numSectors * LP_SECTOR_SIZE
                            if (ext.targetType == 0) { // LP_TARGET_TYPE_LINEAR
                                raf.seek(ext.targetData * LP_SECTOR_SIZE)
                                var rem = byteLen
                                while (rem > 0) {
                                    if (isCancelled()) throw InterruptedException("Cancelled")
                                    val toRead = minOf(copyBuf.size.toLong(), rem).toInt()
                                    val n = raf.read(copyBuf, 0, toRead)
                                    if (n <= 0) break
                                    fos.write(copyBuf, 0, n)
                                    rem -= n
                                }
                            } else {
                                // LP_TARGET_TYPE_ZERO
                                var rem = byteLen
                                val zeros = ByteArray(128 * 1024)
                                while (rem > 0) {
                                    if (isCancelled()) throw InterruptedException("Cancelled")
                                    val toWrite = minOf(zeros.size.toLong(), rem).toInt()
                                    fos.write(zeros, 0, toWrite)
                                    rem -= toWrite
                                }
                            }
                        }
                    }
                    if (onPartitionFileReady != null) {
                        onPartitionFileReady("${part.name}.img", outFile)
                    } else {
                        extractedFiles.add(outFile)
                    }
                }

                return extractedFiles
            }
        } finally {
            tempRaw?.delete()
        }
    }

    private fun findMetadataOffset(raf: RandomAccessFile): Long? {
        val candidates = listOf(12288L, 8192L, 4096L, 16384L)
        val buf = ByteArray(4)
        for (offset in candidates) {
            if (raf.length() <= offset + 4) continue
            raf.seek(offset)
            raf.readFully(buf)
            val magic = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN).int
            if (magic == LP_METADATA_HEADER_MAGIC) return offset
        }
        return null
    }
}
