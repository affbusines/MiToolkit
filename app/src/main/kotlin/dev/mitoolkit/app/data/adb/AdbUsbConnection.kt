package dev.mitoolkit.app.data.adb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Single active ADB-over-USB session bound to a claimed [UsbDeviceConnection].
 */
class AdbUsbConnection private constructor(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val inEndpoint: UsbEndpoint,
    private val outEndpoint: UsbEndpoint,
    private val keyManager: AdbKeyManager
) {
    companion object {
        private const val USB_CLASS_VENDOR_SPEC = 0xFF
        private const val ADB_SUBCLASS = 0x42
        private const val ADB_PROTOCOL = 0x01
        private const val IO_TIMEOUT_MS = 5_000
        private const val AUTH_USER_PROMPT_TIMEOUT_MS = 60_000

        fun open(usbManager: UsbManager, device: UsbDevice, keyManager: AdbKeyManager): AdbUsbConnection {
            val iface = findAdbInterface(device)
                ?: throw IOException("No ADB USB interface found on ${device.deviceName}")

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
                throw IOException("ADB bulk endpoints missing on ${device.deviceName}")
            }

            val conn = usbManager.openDevice(device)
                ?: throw IOException("Failed to open USB device (permission missing?)")

            if (!conn.claimInterface(iface, true)) {
                conn.close()
                throw IOException("Failed to claim ADB USB interface")
            }

            return AdbUsbConnection(conn, iface, inEp, outEp, keyManager)
        }

        private fun findAdbInterface(device: UsbDevice): UsbInterface? {
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                if (iface.interfaceClass == USB_CLASS_VENDOR_SPEC &&
                    iface.interfaceSubclass == ADB_SUBCLASS &&
                    iface.interfaceProtocol == ADB_PROTOCOL
                ) {
                    return iface
                }
            }
            return null
        }
    }

    private val nextLocalId = AtomicInteger(1)
    private val ioLock = Any()

    @Volatile
    var isConnected: Boolean = false
        private set

    /**
     * Performs ADB CNXN + RSA AUTH handshake.
     * Returns the target banner (e.g. "device::ro.product.name=...").
     */
    fun connect(): String = synchronized(ioLock) {
        writePacket(AdbProtocol.cnxnPacket())

        var sentPublicKey = false
        var connectedBanner: String? = null
        var stalePacketsSkipped = 0
        while (connectedBanner == null) {
            val timeout = if (sentPublicKey) AUTH_USER_PROMPT_TIMEOUT_MS else IO_TIMEOUT_MS
            val pkt = readPacket(timeout)

            when (pkt.command) {
                AdbProtocol.A_CNXN -> {
                    isConnected = true
                    val banner = pkt.payload.toString(Charsets.UTF_8).trimEnd('\u0000')
                    Timber.i("ADB connected: %s", banner)
                    connectedBanner = banner
                }
                AdbProtocol.A_AUTH -> {
                    if (pkt.arg0 != AdbProtocol.AUTH_TOKEN) {
                        throw IOException("Unexpected ADB AUTH type: ${pkt.arg0}")
                    }
                    if (!sentPublicKey) {
                        // First try signing the token with our existing key
                        val signature = keyManager.signToken(pkt.payload)
                        writePacket(
                            AdbProtocol.Packet(
                                command = AdbProtocol.A_AUTH,
                                arg0 = AdbProtocol.AUTH_SIGNATURE,
                                arg1 = 0,
                                payload = signature
                            )
                        )
                        // If rejected, the next packet will be another AUTH_TOKEN and we send public key
                        val next = readPacket(IO_TIMEOUT_MS)
                        if (next.command == AdbProtocol.A_CNXN) {
                            isConnected = true
                            val banner = next.payload.toString(Charsets.UTF_8).trimEnd('\u0000')
                            Timber.i("ADB connected with existing key: %s", banner)
                            connectedBanner = banner
                        } else if (next.command == AdbProtocol.A_AUTH && next.arg0 == AdbProtocol.AUTH_TOKEN) {
                            Timber.i("Target did not recognize key; sending public key for user authorization")
                            sentPublicKey = true
                            writePacket(
                                AdbProtocol.Packet(
                                    command = AdbProtocol.A_AUTH,
                                    arg0 = AdbProtocol.AUTH_RSAPUBLICKEY,
                                    arg1 = 0,
                                    payload = keyManager.getAdbPublicKeyPayload()
                                )
                            )
                        } else {
                            throw IOException("Unexpected ADB packet after signature: 0x%08X".format(next.command))
                        }
                    } else {
                        throw IOException("Target rejected ADB public key")
                    }
                }
                AdbProtocol.A_CLSE, AdbProtocol.A_OKAY, AdbProtocol.A_WRTE, AdbProtocol.A_SYNC -> {
                    // Drain stale packets from an interrupted prior session on the same USB interface
                    if (++stalePacketsSkipped > 4) {
                        throw IOException("Too many stale ADB packets during handshake")
                    }
                    Timber.w("Ignoring stale ADB handshake packet: 0x%08X", pkt.command)
                }
                else -> throw IOException("Unexpected ADB handshake packet: 0x%08X".format(pkt.command))
            }
        }
        connectedBanner
    }

    /**
     * Executes a shell command on the target and returns stdout+stderr output.
     */
    fun shell(command: String): String = synchronized(ioLock) {
        if (!isConnected) throw IOException("ADB session is not connected")

        val localId = nextLocalId.getAndIncrement()
        writePacket(
            AdbProtocol.Packet(
                command = AdbProtocol.A_OPEN,
                arg0 = localId,
                arg1 = 0,
                payload = "shell:$command\u0000".toByteArray(Charsets.UTF_8)
            )
        )

        var remoteId = 0
        val output = ByteArrayOutputStream()

        while (true) {
            val pkt = readPacket(IO_TIMEOUT_MS)
            when (pkt.command) {
                AdbProtocol.A_OKAY -> {
                    if (pkt.arg1 == localId && remoteId == 0) {
                        remoteId = pkt.arg0
                    }
                }
                AdbProtocol.A_WRTE -> {
                    if (pkt.arg1 == localId) {
                        output.write(pkt.payload)
                        val ackTarget = if (remoteId != 0) remoteId else pkt.arg0
                        writePacket(
                            AdbProtocol.Packet(
                                command = AdbProtocol.A_OKAY,
                                arg0 = localId,
                                arg1 = ackTarget
                            )
                        )
                    }
                }
                AdbProtocol.A_CLSE -> {
                    if (pkt.arg1 == localId) {
                        val closeTarget = if (remoteId != 0) remoteId else pkt.arg0
                        runCatching {
                            writePacket(
                                AdbProtocol.Packet(
                                    command = AdbProtocol.A_CLSE,
                                    arg0 = localId,
                                    arg1 = closeTarget
                                )
                            )
                        }
                        break
                    }
                }
            }
        }

        return@synchronized output.toString(Charsets.UTF_8.name())
    }

    /**
     * Pushes a local file to [remotePath] on the target using ADB's SYNC protocol.
     */
    fun pushFile(
        localFile: File,
        remotePath: String,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ) {
        synchronized(ioLock) {
        if (!isConnected) throw IOException("ADB session is not connected")
        if (!localFile.exists()) throw IOException("Local file not found: ${localFile.absolutePath}")

        val localId = nextLocalId.getAndIncrement()
        writePacket(
            AdbProtocol.Packet(
                command = AdbProtocol.A_OPEN,
                arg0 = localId,
                arg1 = 0,
                payload = "sync:\u0000".toByteArray(Charsets.UTF_8)
            )
        )

        var remoteId = 0
        while (remoteId == 0) {
            val pkt = readPacket(IO_TIMEOUT_MS)
            if (pkt.command == AdbProtocol.A_OKAY && pkt.arg1 == localId) {
                remoteId = pkt.arg0
            } else if (pkt.command == AdbProtocol.A_CLSE && pkt.arg1 == localId) {
                throw IOException("Target closed sync channel")
            }
        }

        fun writeSyncChunk(bytes: ByteArray) {
            writePacket(
                AdbProtocol.Packet(
                    command = AdbProtocol.A_WRTE,
                    arg0 = localId,
                    arg1 = remoteId,
                    payload = bytes
                )
            )
            while (true) {
                val ack = readPacket(IO_TIMEOUT_MS)
                if (ack.command == AdbProtocol.A_OKAY && ack.arg1 == localId) break
                if (ack.command == AdbProtocol.A_CLSE && ack.arg1 == localId) {
                    throw IOException("Sync channel closed during transfer")
                }
            }
        }

        // 1. SEND header
        val pathMode = "$remotePath,33188".toByteArray(Charsets.UTF_8)
        val sendBuf = ByteBuffer.allocate(8 + pathMode.size).order(ByteOrder.LITTLE_ENDIAN)
        sendBuf.put("SEND".toByteArray(Charsets.US_ASCII))
        sendBuf.putInt(pathMode.size)
        sendBuf.put(pathMode)
        writeSyncChunk(sendBuf.array())

        // 2. DATA chunks (max 64KB)
        val total = localFile.length()
        var sentBytes = 0L
        val readBuf = ByteArray(64 * 1024)
        FileInputStream(localFile).use { fis ->
            while (true) {
                val read = fis.read(readBuf)
                if (read == -1) break
                val dataPacket = ByteBuffer.allocate(8 + read).order(ByteOrder.LITTLE_ENDIAN)
                dataPacket.put("DATA".toByteArray(Charsets.US_ASCII))
                dataPacket.putInt(read)
                dataPacket.put(readBuf, 0, read)
                writeSyncChunk(dataPacket.array())
                sentBytes += read
                onProgress(sentBytes, total)
            }
        }

        // 3. DONE header
        val doneBuf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        doneBuf.put("DONE".toByteArray(Charsets.US_ASCII))
        doneBuf.putInt((localFile.lastModified() / 1000L).toInt())
        writeSyncChunk(doneBuf.array())

        // 4. Read SYNC OKAY/FAIL status and close
        while (true) {
            val pkt = readPacket(IO_TIMEOUT_MS)
            if (pkt.command == AdbProtocol.A_WRTE && pkt.arg1 == localId) {
                writePacket(AdbProtocol.Packet(AdbProtocol.A_OKAY, localId, remoteId))
                val tag = if (pkt.payload.size >= 4) String(pkt.payload, 0, 4, Charsets.US_ASCII) else ""
                if (tag == "FAIL") {
                    val reason = if (pkt.payload.size > 8) {
                        String(pkt.payload, 8, pkt.payload.size - 8, Charsets.UTF_8)
                    } else "Unknown sync error"
                    throw IOException("ADB push failed: $reason")
                }
                break
            } else if (pkt.command == AdbProtocol.A_CLSE && pkt.arg1 == localId) {
                break
            }
        }

        runCatching {
            writePacket(AdbProtocol.Packet(AdbProtocol.A_CLSE, localId, remoteId))
        }
        }
    }

    /**
     * Sideloads an OTA/Recovery ZIP package using ADB's `sideload-host` protocol.
     */
    fun sideloadZip(
        zipFile: File,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ) {
        synchronized(ioLock) {
            if (!isConnected) throw IOException("ADB session is not connected")
            if (!zipFile.exists()) throw IOException("ZIP file not found: ${zipFile.absolutePath}")

            val fileSize = zipFile.length()
            val blockSize = 65536
            val localId = nextLocalId.getAndIncrement()

            writePacket(
                AdbProtocol.Packet(
                    command = AdbProtocol.A_OPEN,
                    arg0 = localId,
                    arg1 = 0,
                    payload = "sideload-host:$fileSize:$blockSize\u0000".toByteArray(Charsets.UTF_8)
                )
            )

            var remoteId = 0
            while (remoteId == 0) {
                val pkt = readPacket(IO_TIMEOUT_MS)
                if (pkt.command == AdbProtocol.A_OKAY && pkt.arg1 == localId) {
                    remoteId = pkt.arg0
                } else if (pkt.command == AdbProtocol.A_CLSE && pkt.arg1 == localId) {
                    throw IOException("Recovery rejected sideload-host channel")
                }
            }

            java.io.RandomAccessFile(zipFile, "r").use { raf ->
                val blockBuf = ByteArray(blockSize)
                var totalSent = 0L

                while (true) {
                    val pkt = readPacket(60_000)
                    when (pkt.command) {
                        AdbProtocol.A_WRTE -> {
                            if (pkt.arg1 != localId) continue
                            writePacket(AdbProtocol.Packet(AdbProtocol.A_OKAY, localId, remoteId))
                            val reqStr = pkt.payload.toString(Charsets.US_ASCII).trimEnd('\u0000')
                            if (reqStr == "DONEDONE") {
                                onProgress(fileSize, fileSize)
                                break
                            }
                            if (reqStr.startsWith("FAIL")) {
                                throw IOException("Recovery sideload failed: $reqStr")
                            }
                            val blockIndex = reqStr.toLongOrNull()
                                ?: throw IOException("Unexpected sideload request: $reqStr")
                            val offset = blockIndex * blockSize
                            raf.seek(offset)
                            val toRead = minOf(blockSize.toLong(), fileSize - offset).toInt()
                            var read = 0
                            while (read < toRead) {
                                val n = raf.read(blockBuf, read, toRead - read)
                                if (n <= 0) break
                                read += n
                            }
                            val chunk = if (read == blockSize) blockBuf else blockBuf.copyOf(read)
                            writePacket(
                                AdbProtocol.Packet(
                                    command = AdbProtocol.A_WRTE,
                                    arg0 = localId,
                                    arg1 = remoteId,
                                    payload = chunk
                                )
                            )
                            totalSent = minOf(totalSent + read, fileSize)
                            onProgress(totalSent, fileSize)
                        }
                        AdbProtocol.A_CLSE -> break
                    }
                }
            }

            runCatching {
                writePacket(AdbProtocol.Packet(AdbProtocol.A_CLSE, localId, remoteId))
            }
        }
    }

    fun close() {
        isConnected = false
        runCatching { connection.releaseInterface(usbInterface) }
        runCatching { connection.close() }
    }

    private fun writePacket(packet: AdbProtocol.Packet) {
        bulkWriteAll(packet.toHeaderBytes())
        if (packet.payload.isNotEmpty()) {
            bulkWriteAll(packet.payload)
        }
    }

    private fun readPacket(timeoutMs: Int): AdbProtocol.Packet {
        val headerBytes = bulkReadExact(AdbProtocol.HEADER_SIZE, timeoutMs)
        val header = AdbProtocol.parseHeader(headerBytes)
        if (!header.isValid) {
            throw IOException("Invalid ADB packet header (cmd=0x%08X len=%d)".format(header.command, header.dataLength))
        }
        val payload = if (header.dataLength > 0) {
            bulkReadExact(header.dataLength, IO_TIMEOUT_MS)
        } else {
            ByteArray(0)
        }
        return AdbProtocol.Packet(header.command, header.arg0, header.arg1, payload)
    }

    private fun bulkWriteAll(data: ByteArray) {
        var offset = 0
        while (offset < data.size) {
            val chunkSize = minOf(16384, data.size - offset)
            val sent = connection.bulkTransfer(outEndpoint, data, offset, chunkSize, IO_TIMEOUT_MS)
            if (sent < 0) {
                throw IOException("USB bulk write failed")
            }
            offset += sent
        }
        val maxPkt = outEndpoint.maxPacketSize
        if (data.isNotEmpty() && maxPkt > 0 && data.size % maxPkt == 0) {
            connection.bulkTransfer(outEndpoint, data, 0, 0, IO_TIMEOUT_MS)
        }
    }

    private fun bulkReadExact(length: Int, timeoutMs: Int): ByteArray {
        val result = ByteArray(length)
        var offset = 0
        var zeroReads = 0
        while (offset < length) {
            val read = connection.bulkTransfer(inEndpoint, result, offset, length - offset, timeoutMs)
            if (read < 0) {
                throw IOException("USB bulk read timed out or failed")
            }
            if (read == 0) {
                if (++zeroReads > 10) {
                    throw IOException("USB bulk read stalled (zero-length reads)")
                }
                continue
            }
            zeroReads = 0
            offset += read
        }
        return result
    }
}
