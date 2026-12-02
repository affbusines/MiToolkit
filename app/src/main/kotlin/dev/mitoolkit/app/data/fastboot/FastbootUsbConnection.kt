package dev.mitoolkit.app.data.fastboot

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Low-level Fastboot-over-USB transport (Google/Xiaomi Fastboot protocol).
 */
class FastbootUsbConnection private constructor(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val inEndpoint: UsbEndpoint,
    private val outEndpoint: UsbEndpoint
) {
    companion object {
        private const val USB_CLASS_VENDOR_SPEC = 0xFF
        private const val FASTBOOT_SUBCLASS = 0x42
        private const val FASTBOOT_PROTOCOL = 0x03
        private const val IO_TIMEOUT_MS = 10_000
        private const val PACKET_BUFFER_SIZE = 256

        fun open(usbManager: UsbManager, device: UsbDevice): FastbootUsbConnection {
            val iface = findFastbootInterface(device)
                ?: throw IOException("No Fastboot USB interface found on ${device.deviceName}")

            var inEp: UsbEndpoint? = null
            var outEp: UsbEndpoint? = null
            for (i in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(i)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) inEp = ep
                    else if (ep.direction == UsbConstants.USB_DIR_OUT) outEp = ep
                }
            }
            if (inEp == null || outEp == null) {
                throw IOException("Fastboot bulk endpoints missing on ${device.deviceName}")
            }

            val conn = usbManager.openDevice(device)
                ?: throw IOException("Failed to open Fastboot USB device (permission missing?)")

            if (!conn.claimInterface(iface, true)) {
                conn.close()
                throw IOException("Failed to claim Fastboot USB interface")
            }

            return FastbootUsbConnection(conn, iface, inEp, outEp)
        }

        private fun findFastbootInterface(device: UsbDevice): UsbInterface? {
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                if (iface.interfaceClass == USB_CLASS_VENDOR_SPEC &&
                    iface.interfaceSubclass == FASTBOOT_SUBCLASS &&
                    iface.interfaceProtocol == FASTBOOT_PROTOCOL
                ) {
                    return iface
                }
            }
            return null
        }
    }

    data class Response(
        val status: String,
        val message: String,
        val infoLines: List<String>
    )

    private val ioLock = Any()

    fun command(cmd: String, timeoutMs: Int = IO_TIMEOUT_MS): Response = synchronized(ioLock) {
        val bytes = cmd.toByteArray(Charsets.UTF_8)
        val sent = connection.bulkTransfer(outEndpoint, bytes, bytes.size, timeoutMs)
        if (sent < 0) {
            throw IOException("Fastboot USB write failed for '$cmd'")
        }
        readResponse(timeoutMs)
    }

    fun getVar(name: String): String {
        val resp = command("getvar:$name")
        return if (name == "all" && resp.infoLines.isNotEmpty()) {
            resp.infoLines.joinToString("\n")
        } else {
            resp.message
        }
    }

    /**
     * Sends raw payload bytes after receiving DATA<hex_size> (groundwork for Phase 6 flashing).
     */
    fun downloadData(data: ByteArray, onProgress: (Int, Int) -> Unit = { _, _ -> }): Response = synchronized(ioLock) {
        val cmd = "download:%08x".format(data.size)
        val cmdBytes = cmd.toByteArray(Charsets.UTF_8)
        if (connection.bulkTransfer(outEndpoint, cmdBytes, cmdBytes.size, IO_TIMEOUT_MS) < 0) {
            throw IOException("Fastboot download header write failed")
        }

        val dataAck = readPacketString(IO_TIMEOUT_MS)
        if (!dataAck.startsWith("DATA")) {
            val err = dataAck.removePrefix("FAIL")
            throw IOException("Fastboot rejected download: $err")
        }

        var offset = 0
        while (offset < data.size) {
            val chunk = minOf(16384, data.size - offset)
            val sent = connection.bulkTransfer(outEndpoint, data, offset, chunk, IO_TIMEOUT_MS)
            if (sent < 0) {
                throw IOException("Fastboot data transfer failed at offset $offset")
            }
            offset += sent
            onProgress(offset, data.size)
        }

        readResponse(IO_TIMEOUT_MS)
    }

    /**
     * Streams a file (or sparse-split chunks if larger than [maxDownloadSize]) and flashes [partition].
     */
    fun flashImage(
        partition: String,
        imageFile: File,
        maxDownloadSize: Long = 512L * 1024L * 1024L,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Response {
        val fileLen = imageFile.length()
        if (fileLen <= maxDownloadSize) {
            streamDownload(imageFile, fileLen, onProgress)
            return command("flash:$partition", timeoutMs = 120_000)
        }

        // Large image: check if sparse, then split into valid sparse sub-images
        if (dev.mitoolkit.app.data.extract.SparseImageConverter.isSparseImage(imageFile)) {
            return flashLargeSparseImage(partition, imageFile, maxDownloadSize, onProgress)
        }

        throw IOException(
            "${imageFile.name} (${fileLen / (1024 * 1024)} MB) exceeds max-download-size (${maxDownloadSize / (1024 * 1024)} MB) and is not a sparse image."
        )
    }

    /**
     * Downloads and temporarily boots an image (`fastboot boot <img_file>`).
     */
    fun bootImage(
        imageFile: File,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Response {
        streamDownload(imageFile, imageFile.length(), onProgress)
        return command("boot", timeoutMs = 60_000)
    }

    private fun streamDownload(
        file: File,
        length: Long,
        onProgress: (Long, Long) -> Unit
    ) = synchronized(ioLock) {
        val cmd = "download:%08x".format(length)
        val cmdBytes = cmd.toByteArray(Charsets.UTF_8)
        if (connection.bulkTransfer(outEndpoint, cmdBytes, cmdBytes.size, IO_TIMEOUT_MS) < 0) {
            throw IOException("Fastboot download header write failed")
        }

        val dataAck = readPacketString(IO_TIMEOUT_MS)
        if (!dataAck.startsWith("DATA")) {
            throw IOException("Fastboot rejected download: ${dataAck.removePrefix("FAIL")}")
        }

        val buf = ByteArray(16384)
        var sentTotal = 0L
        FileInputStream(file).use { fis ->
            while (sentTotal < length) {
                val n = fis.read(buf)
                if (n == -1) break
                val sent = connection.bulkTransfer(outEndpoint, buf, 0, n, IO_TIMEOUT_MS)
                if (sent < 0) throw IOException("Fastboot USB write failed at $sentTotal")
                sentTotal += sent
                onProgress(sentTotal, length)
            }
        }
        readResponse(IO_TIMEOUT_MS)
    }

    private fun flashLargeSparseImage(
        partition: String,
        sparseFile: File,
        maxDownloadSize: Long,
        onProgress: (Long, Long) -> Unit
    ): Response {
        val totalSize = sparseFile.length()
        var overallDone = 0L

        FileInputStream(sparseFile).use { fis ->
            val hdr = ByteArray(28)
            if (fis.read(hdr) != 28) throw IOException("Truncated sparse header")
            val hb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
            hb.int // magic
            val major = hb.short.toInt() and 0xFFFF
            val minor = hb.short.toInt() and 0xFFFF
            val fileHdrSz = hb.short.toInt() and 0xFFFF
            val chunkHdrSz = hb.short.toInt() and 0xFFFF
            val blkSz = hb.int
            val totalBlks = hb.int
            val totalChunks = hb.int
            hb.int // checksum
            if (fileHdrSz > 28) fis.skip((fileHdrSz - 28).toLong())

            val limit = (maxDownloadSize * 9L / 10L).coerceAtLeast(16L * 1024L * 1024L)
            var currentOut = java.io.ByteArrayOutputStream()
            var partBlks = 0
            var partChunks = 0
            var skippedBlksBefore = 0

            fun flushSubImage() {
                if (partChunks == 0) return
                val payload = currentOut.toByteArray()
                val full = ByteArray(28 + payload.size)
                val outHdr = ByteBuffer.wrap(full, 0, 28).order(ByteOrder.LITTLE_ENDIAN)
                outHdr.putInt(0xED26FF3A.toInt())
                outHdr.putShort(major.toShort())
                outHdr.putShort(minor.toShort())
                outHdr.putShort(28.toShort())
                outHdr.putShort(12.toShort())
                outHdr.putInt(blkSz)
                outHdr.putInt(totalBlks)
                outHdr.putInt(partChunks + if (skippedBlksBefore > 0) 1 else 0)
                outHdr.putInt(0)

                val bufToSend = if (skippedBlksBefore > 0) {
                    val dontCare = ByteArray(12)
                    ByteBuffer.wrap(dontCare).order(ByteOrder.LITTLE_ENDIAN).apply {
                        putShort(0xCAC3.toShort())
                        putShort(0)
                        putInt(skippedBlksBefore)
                        putInt(12)
                    }
                    ByteArray(28 + 12 + payload.size).also { arr ->
                        System.arraycopy(full, 0, arr, 0, 28)
                        System.arraycopy(dontCare, 0, arr, 28, 12)
                        System.arraycopy(payload, 0, arr, 40, payload.size)
                    }
                } else {
                    System.arraycopy(payload, 0, full, 28, payload.size)
                    full
                }

                downloadData(bufToSend)
                command("flash:$partition", timeoutMs = 120_000)
                skippedBlksBefore += partBlks
                currentOut = java.io.ByteArrayOutputStream()
                partBlks = 0
                partChunks = 0
            }

            val chBuf = ByteArray(chunkHdrSz)
            for (i in 0 until totalChunks) {
                var read = 0
                while (read < chunkHdrSz) {
                    val n = fis.read(chBuf, read, chunkHdrSz - read)
                    if (n <= 0) break
                    read += n
                }
                val ch = ByteBuffer.wrap(chBuf).order(ByteOrder.LITTLE_ENDIAN)
                val cType = ch.short.toInt() and 0xFFFF
                val cRes = ch.short
                val cBlks = ch.int
                val cTotalSz = ch.int
                val dataLen = (cTotalSz - chunkHdrSz).coerceAtLeast(0)
                val chunkData = ByteArray(dataLen)
                var dRead = 0
                while (dRead < dataLen) {
                    val n = fis.read(chunkData, dRead, dataLen - dRead)
                    if (n <= 0) break
                    dRead += n
                }

                if (currentOut.size() + 12 + dataLen > limit && partChunks > 0) {
                    flushSubImage()
                }

                val outCh = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putShort(cType.toShort())
                    putShort(cRes)
                    putInt(cBlks)
                    putInt(12 + dataLen)
                }
                currentOut.write(outCh.array())
                currentOut.write(chunkData)
                partBlks += cBlks
                partChunks++

                overallDone += chunkHdrSz + dataLen
                onProgress(minOf(overallDone, totalSize), totalSize)
            }
            flushSubImage()
        }

        return Response("OKAY", "Sparse flash complete", emptyList())
    }

    fun close() {
        runCatching { connection.releaseInterface(usbInterface) }
        runCatching { connection.close() }
    }

    private fun readResponse(timeoutMs: Int): Response {
        val infoLines = mutableListOf<String>()
        while (true) {
            val raw = readPacketString(timeoutMs)
            when {
                raw.startsWith("INFO") -> {
                    val info = raw.removePrefix("INFO")
                    infoLines.add(info)
                    Timber.d("Fastboot INFO: %s", info)
                }
                raw.startsWith("OKAY") -> {
                    return Response("OKAY", raw.removePrefix("OKAY"), infoLines)
                }
                raw.startsWith("FAIL") -> {
                    val err = raw.removePrefix("FAIL")
                    throw IOException("Fastboot remote error: $err")
                }
                else -> {
                    return Response("UNKNOWN", raw, infoLines)
                }
            }
        }
    }

    private fun readPacketString(timeoutMs: Int): String {
        val buf = ByteArray(PACKET_BUFFER_SIZE)
        val read = connection.bulkTransfer(inEndpoint, buf, buf.size, timeoutMs)
        if (read < 0) {
            throw IOException("Fastboot USB read timed out or disconnected")
        }
        return String(buf, 0, read, Charsets.UTF_8).trimEnd('\u0000')
    }
}
