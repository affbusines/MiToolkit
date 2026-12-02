package dev.mitoolkit.app.data.extract

import android.os.StatFs
import android.os.SystemClock
import timber.log.Timber
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Extracts ZIP and TAR.GZ / TGZ archives with large I/O buffers, throttled progress callbacks,
 * cancellation support, and path-traversal guards.
 */
object ArchiveExtractor {

    private const val IO_BUFFER_SIZE = 1024 * 1024 // 1 MB
    private const val GZIP_BUFFER_SIZE = 512 * 1024 // 512 KB JNI zlib buffer (avoids default 512-byte bottleneck)
    private const val PROGRESS_INTERVAL_MS = 150L

    fun getAvailableBytes(dir: File): Long {
        dir.mkdirs()
        return StatFs(dir.absolutePath).availableBytes
    }

    /**
     * Extracts a ZIP archive from a local [File].
     * Uses [ZipFile] (Central Directory) first to avoid `ZipInputStream` local-header CRC/DataDescriptor
     * failures on Xiaomi/Android ZIP packages, falling back to streaming [extractZipStream] if needed.
     */
    fun extractZip(
        zipFile: File,
        outputDir: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> }
    ): List<File> {
        outputDir.mkdirs()
        val canonicalOut = outputDir.canonicalPath
        val canonicalRoot = if (canonicalOut.endsWith(File.separator)) canonicalOut else "$canonicalOut${File.separator}"

        return try {
            extractZipWithCentralDirectory(zipFile, outputDir, canonicalOut, canonicalRoot, isCancelled, onProgress)
        } catch (e: InterruptedException) {
            throw e
        } catch (e: SecurityException) {
            throw e
        } catch (zipErr: ZipException) {
            Timber.w(zipErr, "ZipFile failed (%s), falling back to sequential ZipInputStream", zipErr.message)
            FileInputStream(zipFile).use { fis ->
                extractZipStream(
                    rawStream = fis,
                    totalSizeHint = zipFile.length(),
                    outputDir = outputDir,
                    isCancelled = isCancelled,
                    onProgress = onProgress
                )
            }
        }
    }

    private fun extractZipWithCentralDirectory(
        zipFile: File,
        outputDir: File,
        canonicalOut: String,
        canonicalRoot: String,
        isCancelled: () -> Boolean,
        onProgress: (String, Long, Long) -> Unit
    ): List<File> {
        val extracted = mutableListOf<File>()
        val buf = ByteArray(IO_BUFFER_SIZE)
        var processed = 0L
        var lastReportMs = 0L

        ZipFile(zipFile).use { zip ->
            val entries = zip.entries().toList()
            val totalBytes = entries
                .sumOf { it.size.coerceAtLeast(0L) }
                .coerceAtLeast(zipFile.length())
                .coerceAtLeast(1L)

            for (entry in entries) {
                if (isCancelled()) throw InterruptedException("Cancelled")
                val outFile = safeOutputFile(outputDir, canonicalOut, canonicalRoot, entry.name)

                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    onProgress(entry.name, minOf(processed, totalBytes), totalBytes)
                    zip.getInputStream(entry).use { zis ->
                        BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { fos ->
                            while (true) {
                                if (isCancelled()) throw InterruptedException("Cancelled")
                                val n = zis.read(buf)
                                if (n == -1) break
                                fos.write(buf, 0, n)
                                processed += n
                                val now = SystemClock.uptimeMillis()
                                if (now - lastReportMs >= PROGRESS_INTERVAL_MS) {
                                    lastReportMs = now
                                    onProgress(entry.name, minOf(processed, totalBytes), totalBytes)
                                }
                            }
                        }
                    }
                    extracted.add(outFile)
                }
            }
            onProgress("", totalBytes, totalBytes)
        }
        return extracted
    }

    /**
     * Streams a ZIP archive directly from an [InputStream] without copying it to a temp file first.
     */
    fun extractZipStream(
        rawStream: InputStream,
        totalSizeHint: Long = -1L,
        outputDir: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> }
    ): List<File> {
        outputDir.mkdirs()
        val canonicalOut = outputDir.canonicalPath
        val canonicalRoot = if (canonicalOut.endsWith(File.separator)) canonicalOut else "$canonicalOut${File.separator}"
        val extracted = mutableListOf<File>()
        val counting = CountingInputStream(BufferedInputStream(rawStream, IO_BUFFER_SIZE))
        val hasCompressedTotal = totalSizeHint > 0L
        val totalSize = if (hasCompressedTotal) totalSizeHint else 1L
        var uncompressedRead = 0L
        val buf = ByteArray(IO_BUFFER_SIZE)
        var lastReportMs = 0L

        ZipInputStream(counting).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (isCancelled()) throw InterruptedException("Cancelled")
                val outFile = safeOutputFile(outputDir, canonicalOut, canonicalRoot, entry.name)

                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    val currentDone = if (hasCompressedTotal) counting.bytesRead else uncompressedRead
                    onProgress(entry.name, minOf(currentDone, totalSize), totalSize)

                    BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { fos ->
                        try {
                            while (true) {
                                if (isCancelled()) throw InterruptedException("Cancelled")
                                val n = zis.read(buf)
                                if (n == -1) break
                                fos.write(buf, 0, n)
                                uncompressedRead += n
                                val now = SystemClock.uptimeMillis()
                                if (now - lastReportMs >= PROGRESS_INTERVAL_MS) {
                                    lastReportMs = now
                                    val done = if (hasCompressedTotal) minOf(counting.bytesRead, totalSize) else uncompressedRead
                                    val tot = if (hasCompressedTotal) totalSize else maxOf(uncompressedRead, 1L)
                                    onProgress(entry.name, done, tot)
                                }
                            }
                        } catch (crcErr: ZipException) {
                            if (crcErr.message?.contains("invalid entry CRC", ignoreCase = true) == true) {
                                Timber.w(crcErr, "Ignoring local-header CRC mismatch for %s", entry.name)
                            } else {
                                throw crcErr
                            }
                        }
                    }
                    extracted.add(outFile)
                }
                try {
                    zis.closeEntry()
                } catch (crcErr: ZipException) {
                    if (crcErr.message?.contains("invalid entry CRC", ignoreCase = true) == true) {
                        Timber.w(crcErr, "Ignoring closeEntry CRC mismatch for %s", entry.name)
                    } else {
                        throw crcErr
                    }
                }
                entry = zis.nextEntry
            }
            onProgress("", totalSize, totalSize)
        }
        return extracted
    }

    fun extractTgz(
        tgzFile: File,
        outputDir: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> }
    ): List<File> {
        return FileInputStream(tgzFile).use { fis ->
            extractTgzStream(
                rawStream = fis,
                approxTotalBytes = (tgzFile.length() * 2L).coerceAtLeast(1L),
                compressedTotalBytes = tgzFile.length(),
                outputDir = outputDir,
                onlyImages = false,
                isCancelled = isCancelled,
                onProgress = onProgress
            )
        }
    }

    fun extractTgzStream(
        rawStream: InputStream,
        approxTotalBytes: Long,
        outputDir: File,
        onlyImages: Boolean = false,
        compressedTotalBytes: Long = -1L,
        isCancelled: () -> Boolean = { false },
        onProgress: (String, Long, Long) -> Unit = { _, _, _ -> },
        onFileReady: ((String, File) -> Unit)? = null
    ): List<File> {
        outputDir.mkdirs()
        val canonicalOut = outputDir.canonicalPath
        val canonicalRoot = if (canonicalOut.endsWith(File.separator)) canonicalOut else "$canonicalOut${File.separator}"
        val extracted = mutableListOf<File>()
        val header = ByteArray(512)
        val buf = ByteArray(IO_BUFFER_SIZE)
        val skipBuf = ByteArray(128 * 1024)
        val counting = CountingInputStream(BufferedInputStream(rawStream, IO_BUFFER_SIZE))
        val useCompressedProgress = compressedTotalBytes > 0L
        val totalForProgress = if (useCompressedProgress) compressedTotalBytes else approxTotalBytes.coerceAtLeast(1L)
        var totalUncompressed = 0L
        var lastReportMs = 0L
        var gnuLongName: String? = null

        GZIPInputStream(counting, GZIP_BUFFER_SIZE).use { gzis ->
            while (true) {
                if (isCancelled()) throw InterruptedException("Cancelled")
                val hRead = readExact(gzis, header)
                if (hRead < 512 || header.all { it == 0.toByte() }) break

                val rawName = parseTarName(header)
                val fileSize = parseTarSize(header)
                val typeFlag = header[156].toInt().toChar()

                // GNU tar long-name metadata block ('L')
                if (typeFlag == 'L' && fileSize in 1L..65536L) {
                    val nameBytes = ByteArrayOutputStream(fileSize.toInt())
                    var rem = fileSize
                    while (rem > 0) {
                        val n = gzis.read(skipBuf, 0, minOf(skipBuf.size.toLong(), rem).toInt())
                        if (n == -1) break
                        nameBytes.write(skipBuf, 0, n)
                        rem -= n
                    }
                    gnuLongName = nameBytes.toByteArray()
                        .toString(Charsets.UTF_8)
                        .trimEnd('\u0000', '\n', '\r')
                    val pad = (512 - (fileSize % 512)) % 512
                    if (pad > 0) skipFully(gzis, pad, skipBuf)
                    continue
                }

                // PAX extended header ('x' / 'g') — skip metadata safely
                if (typeFlag == 'x' || typeFlag == 'g') {
                    skipFully(gzis, fileSize, skipBuf)
                    val pad = (512 - (fileSize % 512)) % 512
                    if (pad > 0) skipFully(gzis, pad, skipBuf)
                    continue
                }

                val name = (gnuLongName ?: rawName).trim()
                gnuLongName = null

                val isWanted = !onlyImages || name.lowercase().let {
                    it.endsWith(".img") || it.endsWith(".img.zst") || it.endsWith(".bin")
                }

                if (name.isNotBlank() && isWanted) {
                    val targetRel = if (onlyImages) File(name).name else name
                    val outFile = safeOutputFile(outputDir, canonicalOut, canonicalRoot, targetRel)
                    if (typeFlag == '5' || name.endsWith("/")) {
                        if (!onlyImages) outFile.mkdirs()
                    } else if (typeFlag == '0' || typeFlag == '\u0000') {
                        outFile.parentFile?.mkdirs()
                        val initialDone = if (useCompressedProgress) counting.bytesRead else totalUncompressed
                        onProgress(name, minOf(initialDone, totalForProgress), totalForProgress)

                        BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { fos ->
                            var rem = fileSize
                            while (rem > 0) {
                                if (isCancelled()) throw InterruptedException("Cancelled")
                                val toRead = minOf(buf.size.toLong(), rem).toInt()
                                val n = gzis.read(buf, 0, toRead)
                                if (n == -1) throw IOException("Unexpected EOF in tar entry $name")
                                fos.write(buf, 0, n)
                                rem -= n
                                totalUncompressed += n
                                val now = SystemClock.uptimeMillis()
                                if (now - lastReportMs >= PROGRESS_INTERVAL_MS) {
                                    lastReportMs = now
                                    val done = if (useCompressedProgress) counting.bytesRead else totalUncompressed
                                    onProgress(name, minOf(done, totalForProgress), totalForProgress)
                                }
                            }
                        }
                        if (onFileReady != null) {
                            onFileReady(outFile.name, outFile)
                        } else {
                            extracted.add(outFile)
                        }
                    } else {
                        skipFully(gzis, fileSize, skipBuf)
                    }
                } else {
                    skipFully(gzis, fileSize, skipBuf)
                }

                val pad = (512 - (fileSize % 512)) % 512
                if (pad > 0) skipFully(gzis, pad, skipBuf)
            }
            onProgress("", totalForProgress, totalForProgress)
        }
        return extracted
    }

    private fun safeOutputFile(
        outputDir: File,
        canonicalOut: String,
        canonicalRoot: String,
        relName: String
    ): File {
        val outFile = File(outputDir, relName)
        val outCanonical = outFile.canonicalPath
        if (outCanonical != canonicalOut && !outCanonical.startsWith(canonicalRoot)) {
            throw SecurityException("Blocked archive path traversal: $relName")
        }
        return outFile
    }

    private fun parseTarName(header: ByteArray): String {
        val nameLen = (0 until 100).firstOrNull { header[it] == 0.toByte() } ?: 100
        val base = String(header, 0, nameLen, Charsets.UTF_8).trim()
        // USTAR prefix bytes [345..499]
        val prefixLen = (345 until 500).firstOrNull { header[it] == 0.toByte() }?.minus(345) ?: 155
        if (prefixLen > 0) {
            val prefix = String(header, 345, prefixLen, Charsets.UTF_8).trim()
            if (prefix.isNotEmpty()) return "$prefix/$base"
        }
        return base
    }

    private fun parseTarSize(header: ByteArray): Long {
        // GNU base-256 size support (> 8 GB entries)
        if ((header[124].toInt() and 0x80) != 0) {
            var value = 0L
            for (i in 125 until 136) {
                value = (value shl 8) or (header[i].toLong() and 0xFF)
            }
            return value
        }
        val sizeStr = buildString(12) {
            for (i in 124 until 136) {
                val b = header[i]
                if (b == 0.toByte() || b == ' '.code.toByte()) {
                    if (isNotEmpty()) break
                } else {
                    append(b.toInt().toChar())
                }
            }
        }.trim()
        return sizeStr.toLongOrNull(8) ?: 0L
    }

    private fun readExact(input: InputStream, dst: ByteArray): Int {
        var off = 0
        while (off < dst.size) {
            val n = input.read(dst, off, dst.size - off)
            if (n == -1) break
            off += n
        }
        return off
    }

    private fun skipFully(input: InputStream, count: Long, tmp: ByteArray) {
        var rem = count
        while (rem > 0) {
            val n = input.read(tmp, 0, minOf(tmp.size.toLong(), rem).toInt())
            if (n == -1) break
            rem -= n
        }
    }

    private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
        @Volatile
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val r = super.read()
            if (r >= 0) bytesRead++
            return r
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) bytesRead += n
            return n
        }

        override fun skip(n: Long): Long {
            val s = super.skip(n)
            if (s > 0) bytesRead += s
            return s
        }
    }
}
