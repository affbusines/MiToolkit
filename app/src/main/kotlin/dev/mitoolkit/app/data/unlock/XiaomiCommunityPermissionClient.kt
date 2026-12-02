package dev.mitoolkit.app.data.unlock

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import timber.log.Timber
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class CommunityPermissionStatus(
    val isReadyToApply: Boolean,
    val isApproved: Boolean,
    val message: String,
    val deadline: String?
)

data class LatencyMeasurement(
    val httpMs: Long,
    val tcpMs: Long,
    val avgMs: Long
)

/**
 * Kotlin implementation of Xiaomi Community HyperOS bootloader unlock permission tool
 * (matching AsInsideOut/miunlocktool protocol against official sgp-api.buy.mi.com).
 */
@Singleton
class XiaomiCommunityPermissionClient @Inject constructor(
    private val okHttpClient: OkHttpClient
) {
    companion object {
        private const val API_HOST = "sgp-api.buy.mi.com"
        private const val STATUS_URL = "https://$API_HOST/bbs/api/global/user/bl-switch/state"
        private const val APPLY_URL = "https://$API_HOST/bbs/api/global/apply/bl-auth"
        private val NTP_SERVERS = listOf("time.google.com", "time.cloudflare.com", "time.android.com")
    }

    /**
     * Queries SNTP (UDP port 123) and returns clock offset in milliseconds: (ntpTime - localTime).
     */
    suspend fun syncNtpOffsetMs(): Result<Pair<String, Long>> = withContext(Dispatchers.IO) {
        for (server in NTP_SERVERS) {
            val res = runCatching {
                val buf = ByteArray(48)
                buf[0] = 0x1B // LI=0, VN=3, Mode=3 (client)
                DatagramSocket().use { socket ->
                    socket.soTimeout = 3000
                    val addr = InetAddress.getByName(server)
                    val t1 = System.currentTimeMillis()
                    socket.send(DatagramPacket(buf, buf.size, addr, 123))
                    val resp = DatagramPacket(buf, buf.size)
                    socket.receive(resp)
                    val t4 = System.currentTimeMillis()

                    // Transmit Timestamp (bytes 40..47): seconds since 1900-01-01
                    val sec = ((buf[40].toLong() and 0xFF) shl 24) or
                        ((buf[41].toLong() and 0xFF) shl 16) or
                        ((buf[42].toLong() and 0xFF) shl 8) or
                        (buf[43].toLong() and 0xFF)
                    val frac = ((buf[44].toLong() and 0xFF) shl 24) or
                        ((buf[45].toLong() and 0xFF) shl 16) or
                        ((buf[46].toLong() and 0xFF) shl 8) or
                        (buf[47].toLong() and 0xFF)
                    val ntpMs = ((sec - 2208988800L) * 1000L) + ((frac * 1000L) / 0x100000000L)
                    val rtt = t4 - t1
                    val offset = ntpMs + (rtt / 2L) - t4
                    server to offset
                }
            }
            if (res.isSuccess) return@withContext res
        }
        Result.failure(IllegalStateException("Could not reach any NTP server"))
    }

    /**
     * Measures HTTP round-trip latency (ms) to sgp-api.buy.mi.com.
     */
    suspend fun measureApiRttMs(): Long = measureLatency().avgMs

    /**
     * Measures real HTTP HEAD and TCP port-443 handshake latency against Xiaomi API hosts.
     */
    suspend fun measureLatency(): LatencyMeasurement = withContext(Dispatchers.IO) {
        val httpHosts = listOf(
            "https://$API_HOST",
            "https://api.buy.mi.com",
            "https://account.xiaomi.com"
        )
        val tcpHosts = listOf(
            API_HOST to 443,
            "api.buy.mi.com" to 443,
            "account.xiaomi.com" to 443
        )

        val httpSamples = mutableListOf<Long>()
        for (url in httpHosts) {
            runCatching {
                val start = System.currentTimeMillis()
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) XiaomiUnlockTool")
                    .head()
                    .build()
                okHttpClient.newCall(req).execute().use { resp ->
                    if (resp.code < 500) {
                        httpSamples.add(System.currentTimeMillis() - start)
                    }
                }
            }
        }

        val tcpSamples = mutableListOf<Long>()
        for ((host, port) in tcpHosts) {
            runCatching {
                val start = System.currentTimeMillis()
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), 1500)
                }
                tcpSamples.add(System.currentTimeMillis() - start)
            }
        }

        val httpAvg = if (httpSamples.isNotEmpty()) httpSamples.average().toLong() else 450L
        val tcpAvg = if (tcpSamples.isNotEmpty()) tcpSamples.average().toLong() else 120L
        val combined = (httpAvg + tcpAvg) / 2L
        LatencyMeasurement(httpMs = httpAvg, tcpMs = tcpAvg, avgMs = combined)
    }

    suspend fun checkPermissionStatus(token: String): Result<CommunityPermissionStatus> = withContext(Dispatchers.IO) {
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("new_bbs_serviceToken is empty"))
        }

        val deviceId = generateDeviceId()
        val req = Request.Builder()
            .url(STATUS_URL)
            .get()
            .header("Cookie", cookieHeader(cleanToken, deviceId))
            .header("User-Agent", "okhttp/4.12.0")
            .build()

        runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = JSONObject(raw)
                val code = json.optInt("code", -1)
                if (code == 100004 || code == 10004) {
                    return@runCatching CommunityPermissionStatus(
                        isReadyToApply = false,
                        isApproved = false,
                        message = "Invalid or expired cookie (code $code). Please refresh new_bbs_serviceToken.",
                        deadline = null
                    )
                }

                val data = json.optJSONObject("data") ?: JSONObject()
                val isPass = data.optInt("is_pass", -1)
                val btnState = data.optInt("button_state", -1)
                val deadline = data.optString("deadline_format", "").takeIf { it.isNotBlank() }

                when {
                    isPass == 1 -> CommunityPermissionStatus(
                        isReadyToApply = false,
                        isApproved = true,
                        message = "Permission ALREADY APPROVED!${deadline?.let { " Valid until: $it" } ?: ""}",
                        deadline = deadline
                    )
                    isPass == 4 && btnState == 1 -> CommunityPermissionStatus(
                        isReadyToApply = true,
                        isApproved = false,
                        message = "Account is READY to apply for unlock quota!",
                        deadline = deadline
                    )
                    isPass == 4 && btnState == 2 -> CommunityPermissionStatus(
                        isReadyToApply = false,
                        isApproved = false,
                        message = "Quota limit / blocked.${deadline?.let { " Retry after: $it" } ?: ""}",
                        deadline = deadline
                    )
                    isPass == 4 && btnState == 3 -> CommunityPermissionStatus(
                        isReadyToApply = false,
                        isApproved = false,
                        message = "Account not ready (must be > 30 days old with Global region).",
                        deadline = deadline
                    )
                    else -> CommunityPermissionStatus(
                        isReadyToApply = false,
                        isApproved = false,
                        message = "Status code=$code (is_pass=$isPass, button_state=$btnState)",
                        deadline = deadline
                    )
                }
            }
        }
    }

    suspend fun applyForPermission(token: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanToken = token.trim()
        val deviceId = generateDeviceId()
        val body = """{"is_retry":true}""".toRequestBody("application/json; charset=utf-8".toMediaType())

        val req = Request.Builder()
            .url(APPLY_URL)
            .post(body)
            .header("Cookie", cookieHeader(cleanToken, deviceId))
            .header("User-Agent", "okhttp/4.12.0")
            .build()

        runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                Timber.i("Mi Community apply response: %s", raw)
                val json = JSONObject(raw)
                val code = json.optInt("code", -1)
                val msg = json.optString("message", "")
                val data = json.optJSONObject("data")
                val applyResult = data?.optInt("apply_result", -1) ?: -1
                val deadline = data?.optString("deadline_format", "").orEmpty()

                when {
                    code == 0 && applyResult == 1 ->
                        "SUCCESS! Unlock permission granted! (code=0, apply_result=1)"
                    code == 0 && applyResult == 3 ->
                        "Quota reached / not submitted. Retry after: ${deadline.ifBlank { "next UTC+8 midnight" }}"
                    code == 100003 ->
                        "Possibly approved (code=100003). Run Check Status to verify!"
                    code == 100004 || code == 10004 ->
                        "Cookie expired/invalid (code=$code). Re-login to Xiaomi Community."
                    code == 100001 ->
                        "Rejected by server (code=100001: $msg)"
                    else ->
                        "Response code=$code ($msg) $raw"
                }
            }
        }
    }

    private fun cookieHeader(token: String, deviceId: String): String =
        "new_bbs_serviceToken=$token;versionCode=500411;versionName=5.4.11;deviceId=$deviceId;"

    private fun generateDeviceId(): String {
        val raw = "${UUID.randomUUID()}_${System.nanoTime()}"
        return MessageDigest.getInstance("SHA-1")
            .digest(raw.toByteArray())
            .joinToString("") { "%02x".format(it) }
            .uppercase()
    }
}
