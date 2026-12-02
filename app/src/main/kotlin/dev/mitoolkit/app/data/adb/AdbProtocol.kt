package dev.mitoolkit.app.data.adb

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Low-level ADB wire protocol packet definitions and codec.
 */
object AdbProtocol {
    const val A_SYNC = 0x434e5953
    const val A_CNXN = 0x4e584e43
    const val A_OPEN = 0x4e45504f
    const val A_OKAY = 0x59414b4f
    const val A_CLSE = 0x45534c43
    const val A_WRTE = 0x45545257
    const val A_AUTH = 0x48545541

    const val AUTH_TOKEN = 1
    const val AUTH_SIGNATURE = 2
    const val AUTH_RSAPUBLICKEY = 3

    const val CONNECT_VERSION = 0x01000001
    const val CONNECT_MAXDATA = 256 * 1024
    const val HEADER_SIZE = 24

    data class Packet(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val payload: ByteArray = ByteArray(0)
    ) {
        fun toHeaderBytes(): ByteArray {
            val buf = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(command)
            buf.putInt(arg0)
            buf.putInt(arg1)
            buf.putInt(payload.size)
            buf.putInt(checksum(payload))
            buf.putInt(command xor -1)
            return buf.array()
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Packet) return false
            return command == other.command && arg0 == other.arg0 &&
                arg1 == other.arg1 && payload.contentEquals(other.payload)
        }

        override fun hashCode(): Int {
            var result = command
            result = 31 * result + arg0
            result = 31 * result + arg1
            result = 31 * result + payload.contentHashCode()
            return result
        }
    }

    data class Header(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val dataLength: Int,
        val dataCheck: Int,
        val magic: Int
    ) {
        val isValid: Boolean
            get() = magic == (command xor -1) && dataLength >= 0 && dataLength <= CONNECT_MAXDATA
    }

    fun parseHeader(bytes: ByteArray): Header {
        require(bytes.size >= HEADER_SIZE) { "Header must be at least $HEADER_SIZE bytes" }
        val buf = ByteBuffer.wrap(bytes, 0, HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        return Header(
            command = buf.int,
            arg0 = buf.int,
            arg1 = buf.int,
            dataLength = buf.int,
            dataCheck = buf.int,
            magic = buf.int
        )
    }

    fun checksum(data: ByteArray): Int {
        var sum = 0
        for (b in data) {
            sum += b.toInt() and 0xFF
        }
        return sum
    }

    fun cnxnPacket(): Packet = Packet(
        command = A_CNXN,
        arg0 = CONNECT_VERSION,
        arg1 = CONNECT_MAXDATA,
        payload = "host::\u0000".toByteArray(Charsets.UTF_8)
    )
}
