package dev.mitoolkit.app.data.unlock

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class QrAuthSessionInfo(
    val loginUrl: String,
    val lpUrl: String,
    val qrUrl: String,
    val timeoutSeconds: Int
)

sealed class QrPollResult {
    data class Success(val token: String, val userId: String?) : QrPollResult()
    data class Waiting(val message: String) : QrPollResult()
    data class Error(val message: String) : QrPollResult()
    data object Expired : QrPollResult()
}

/**
 * Xiaomi Account QR long-polling login client for Xiaomi Community (`18n_bbs_global`),
 * automatically extracting `new_bbs_serviceToken` (AsInsideOut/miunlocktool protocol).
 */
@Singleton
class XiaomiQrLoginClient @Inject constructor() {

    companion object {
        private const val LONGPOLLING_URL = "https://account.xiaomi.com/longPolling/loginUrl"
        private const val SERVICELOGIN_URL = "https://account.xiaomi.com/pass/serviceLogin"
        private const val SID = "18n_bbs_global"
        private const val CALLBACK_URL = "https://sgp-api.buy.mi.com/bbs/api/global/user/login-back"
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }

    private class SessionCookieJar : CookieJar {
        private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val list = store.getOrPut(url.host) { mutableListOf() }
            synchronized(list) {
                cookies.forEach { cookie ->
                    list.removeAll { it.name == cookie.name }
                    list.add(cookie)
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val all = mutableListOf<Cookie>()
            store.values.forEach { list ->
                synchronized(list) { all.addAll(list) }
            }
            return all
        }

        fun getCookie(name: String): String? {
            store.values.forEach { list ->
                synchronized(list) {
                    list.firstOrNull { it.name == name }?.let { return it.value }
                }
            }
            return null
        }

        fun clear() = store.clear()
    }

    private val cookieJar = SessionCookieJar()

    private val client = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun initiateAuth(): Result<QrAuthSessionInfo> = withContext(Dispatchers.IO) {
        runCatching {
            cookieJar.clear()
            val url = "$LONGPOLLING_URL?sid=$SID&_json=false&callback=${URLEncoder.encode(CALLBACK_URL, "UTF-8")}"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json;charset=UTF-8")
                .build()

            client.newCall(req).execute().use { resp ->
                var body = resp.body?.string() ?: error("Empty response from Xiaomi Account")
                if (body.startsWith("&&&START&&&")) {
                    body = body.removePrefix("&&&START&&&")
                }
                val json = JSONObject(body)
                val loginUrl = json.optString("loginUrl")
                val lpUrl = json.optString("lp")
                val qrUrl = json.optString("qr")
                val timeout = json.optInt("timeout", 300)
                if (loginUrl.isBlank() || lpUrl.isBlank()) {
                    error("Missing loginUrl/lp in Xiaomi response")
                }
                QrAuthSessionInfo(loginUrl, lpUrl, qrUrl, timeout)
            }
        }
    }

    suspend fun fetchQrBitmap(qrUrl: String): Bitmap? = withContext(Dispatchers.IO) {
        if (qrUrl.isBlank()) return@withContext null
        runCatching {
            val req = Request.Builder()
                .url(qrUrl)
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(req).execute().use { resp ->
                val bytes = resp.body?.bytes() ?: return@use null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        }.getOrNull()
    }

    suspend fun pollOnce(lpUrl: String): QrPollResult = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(lpUrl)
                .header("User-Agent", USER_AGENT)
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext QrPollResult.Waiting("HTTP ${resp.code}")
                }
                var body = resp.body?.string() ?: return@withContext QrPollResult.Waiting("Polling...")
                if (body.startsWith("&&&START&&&")) {
                    body = body.removePrefix("&&&START&&&")
                }
                val json = JSONObject(body)
                when (val code = json.optInt("code", -1)) {
                    0 -> {
                        val token = finalizeAuth(json)
                        val uid = cookieJar.getCookie("userId")
                        if (!token.isNullOrBlank()) {
                            QrPollResult.Success(token, uid)
                        } else {
                            QrPollResult.Error("Authorized, but new_bbs_serviceToken was not returned")
                        }
                    }
                    70016, 87001 -> {
                        QrPollResult.Waiting(json.optString("description", "Waiting for authorization confirmation..."))
                    }
                    70002, 70022 -> QrPollResult.Expired
                    else -> {
                        QrPollResult.Waiting(json.optString("description", "Waiting (code $code)..."))
                    }
                }
            }
        } catch (_: SocketTimeoutException) {
            QrPollResult.Waiting("Waiting for authorization confirmation...")
        } catch (e: Exception) {
            QrPollResult.Error(e.localizedMessage ?: "Network error during polling")
        }
    }

    private fun finalizeAuth(authData: JSONObject): String? {
        return runCatching {
            val nonce = authData.optString("nonce")
            val ssecurity = authData.optString("ssecurity")
            val location = authData.optString("location")

            if (location.isNotEmpty() && nonce.isNotEmpty() && ssecurity.isNotEmpty()) {
                executeSignedLocation(location, nonce, ssecurity)
            } else {
                val req = Request.Builder()
                    .url("$SERVICELOGIN_URL?sid=$SID&_json=true")
                    .header("User-Agent", USER_AGENT)
                    .build()
                client.newCall(req).execute().use { resp ->
                    var text = resp.body?.string().orEmpty()
                    if (text.startsWith("&&&START&&&")) {
                        text = text.removePrefix("&&&START&&&")
                    }
                    val resJson = JSONObject(text)
                    val fNonce = resJson.optString("nonce")
                    val fSsecurity = resJson.optString("ssecurity")
                    val fLocation = resJson.optString("location")
                    if (fNonce.isNotEmpty() && fSsecurity.isNotEmpty() && fLocation.isNotEmpty()) {
                        executeSignedLocation(fLocation, fNonce, fSsecurity)
                    }
                }
            }

            cookieJar.getCookie("new_bbs_serviceToken")
                ?: cookieJar.getCookie("serviceToken")
        }.getOrNull()
    }

    private fun executeSignedLocation(location: String, nonce: String, ssecurity: String) {
        val toHash = "nonce=$nonce&$ssecurity".toByteArray(Charsets.UTF_8)
        val sha1 = MessageDigest.getInstance("SHA-1").digest(toHash)
        val base64 = Base64.encodeToString(sha1, Base64.NO_WRAP)
        val clientSign = URLEncoder.encode(base64, "UTF-8")
        val separator = if (location.contains("?")) "&" else "?"
        val finalUrl = "$location${separator}clientSign=$clientSign"
        val req = Request.Builder()
            .url(finalUrl)
            .header("User-Agent", USER_AGENT)
            .build()
        client.newCall(req).execute().close()
    }
}
