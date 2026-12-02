package dev.mitoolkit.app.data.adb

import android.content.Context
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages the host's 2048-bit RSA keypair in app-private storage for ADB authentication.
 */
@Singleton
class AdbKeyManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val KEY_BITS = 2048
        private const val KEY_WORDS = KEY_BITS / 32 // 64
        private const val STRUCT_SIZE = 4 + 4 + (KEY_WORDS * 4) + (KEY_WORDS * 4) + 4 // 524 bytes

        // ASN.1 DER DigestInfo prefix for SHA-1 (15 bytes) expected by adbd's RSA_sign(NID_sha1, ...)
        private val SHA1_DIGEST_INFO_PREFIX = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        )
    }

    private val keyDir: File by lazy {
        File(context.filesDir, "adb").apply { mkdirs() }
    }
    private val privateKeyFile: File get() = File(keyDir, "adbkey.der")
    private val publicKeyFile: File get() = File(keyDir, "adbkey.pub.der")

    @Volatile
    private var cachedKeyPair: KeyPair? = null

    fun getOrCreateKeyPair(): KeyPair {
        cachedKeyPair?.let { return it }
        synchronized(this) {
            cachedKeyPair?.let { return it }
            val loaded = loadExistingKeyPair()
            if (loaded != null) {
                cachedKeyPair = loaded
                return loaded
            }
            Timber.i("Generating new 2048-bit RSA keypair for ADB")
            val generator = KeyPairGenerator.getInstance("RSA").apply {
                initialize(KEY_BITS)
            }
            val pair = generator.generateKeyPair()
            saveKeyPair(pair)
            cachedKeyPair = pair
            return pair
        }
    }

    /**
     * Signs the 20-byte ADB AUTH token directly using PKCS#1 v1.5 with SHA-1 DigestInfo prefix.
     */
    fun signToken(token: ByteArray): ByteArray {
        val pair = getOrCreateKeyPair()
        val digestInfo = SHA1_DIGEST_INFO_PREFIX + token
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, pair.private)
        return cipher.doFinal(digestInfo)
    }

    /**
     * Encodes the public key in Android ADB's RSAPublicKey wire format (Base64 + identifier + NUL).
     */
    fun getAdbPublicKeyPayload(): ByteArray {
        val rsaPub = getOrCreateKeyPair().public as RSAPublicKey
        val rawStruct = encodeAdbPublicKeyStruct(rsaPub)
        val b64 = Base64.encodeToString(rawStruct, Base64.NO_WRAP)
        return "$b64 mitoolkit@android\u0000".toByteArray(Charsets.UTF_8)
    }

    private fun encodeAdbPublicKeyStruct(pub: RSAPublicKey): ByteArray {
        val modulus = pub.modulus
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = modulus.mod(r32).modInverse(r32).negate().mod(r32).toLong()
        val r = BigInteger.ONE.shiftLeft(KEY_BITS)
        val rr = r.multiply(r).mod(modulus)

        val buf = ByteBuffer.allocate(STRUCT_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(KEY_WORDS)
        buf.putInt(n0inv.toInt())
        putBigIntLittleEndianWords(buf, modulus, KEY_WORDS)
        putBigIntLittleEndianWords(buf, rr, KEY_WORDS)
        buf.putInt(pub.publicExponent.toInt())
        return buf.array()
    }

    private fun putBigIntLittleEndianWords(buf: ByteBuffer, value: BigInteger, words: Int) {
        var rem = value
        val mask = BigInteger.valueOf(0xFFFFFFFFL)
        repeat(words) {
            buf.putInt(rem.and(mask).toInt())
            rem = rem.shiftRight(32)
        }
    }

    private fun loadExistingKeyPair(): KeyPair? {
        if (!privateKeyFile.exists() || !publicKeyFile.exists()) return null
        return runCatching {
            val kf = KeyFactory.getInstance("RSA")
            val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privateKeyFile.readBytes()))
            val pub = kf.generatePublic(X509EncodedKeySpec(publicKeyFile.readBytes()))
            KeyPair(pub, priv)
        }.onFailure {
            Timber.w(it, "Failed to load existing ADB keypair; regenerating")
        }.getOrNull()
    }

    private fun saveKeyPair(pair: KeyPair) {
        privateKeyFile.writeBytes(pair.private.encoded)
        publicKeyFile.writeBytes(pair.public.encoded)
    }
}
