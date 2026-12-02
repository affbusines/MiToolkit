package dev.mitoolkit.app.ui.screens.unlock

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.mitoolkit.app.data.fastboot.FastbootSessionManager
import dev.mitoolkit.app.data.unlock.BootloaderUnlockRepository
import dev.mitoolkit.app.data.unlock.MiForgeAuthSession
import dev.mitoolkit.app.data.unlock.MiForgeClearCheckResult
import dev.mitoolkit.app.data.unlock.MiForgeUnlockClient
import dev.mitoolkit.app.data.unlock.UnlockEligibility
import dev.mitoolkit.app.data.unlock.XiaomiCommunityPermissionClient
import dev.mitoolkit.app.data.unlock.XiaomiQrLoginClient
import dev.mitoolkit.app.data.unlock.QrPollResult
import dev.mitoolkit.app.data.usb.UsbDeviceMonitor
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneOffset
import javax.inject.Inject

/** Region selection for MiForge unlock server */
enum class UnlockRegion(val displayName: String) {
    SINGAPORE("Singapore"),
    CHINA("China"),
    INDIA("India"),
    RUSSIA("Russia"),
    EUROPE("Europe");

    companion object {
        fun fromZoneName(zone: String): UnlockRegion =
            entries.firstOrNull { it.displayName.equals(zone, ignoreCase = true) } ?: SINGAPORE
    }
}

data class QrLoginUiState(
    val isLoading: Boolean = false,
    val qrBitmap: Bitmap? = null,
    val loginUrl: String? = null,
    val statusMessage: String = "Initializing Xiaomi QR session...",
    val isExpired: Boolean = false,
    val isCompleted: Boolean = false
)

@HiltViewModel
class BootloaderUnlockViewModel @Inject constructor(
    private val repo: BootloaderUnlockRepository,
    private val permissionClient: XiaomiCommunityPermissionClient,
    private val qrLoginClient: XiaomiQrLoginClient,
    private val miForgeClient: MiForgeUnlockClient,
    private val fastbootSessionManager: FastbootSessionManager,
    private val usbMonitor: UsbDeviceMonitor
) : ViewModel() {

    val connectionState = usbMonitor.connectionState

    // ── Community Permission (AsInsideOut/miunlocktool) ──────────────────────
    private val _bbsToken = MutableStateFlow("")
    val bbsToken = _bbsToken.asStateFlow()

    private val _permissionStatus = MutableStateFlow<String?>(null)
    val permissionStatus = _permissionStatus.asStateFlow()

    private val _isPermissionApproved = MutableStateFlow(false)
    val isPermissionApproved = _isPermissionApproved.asStateFlow()

    private val _isScheduled = MutableStateFlow(false)
    val isScheduled = _isScheduled.asStateFlow()

    // ── QR Auth modal state ───────────────────────────────────────────────────
    private val _qrState = MutableStateFlow(QrLoginUiState())
    val qrState = _qrState.asStateFlow()

    // ── NTP clock & latency ───────────────────────────────────────────────────
    private var ntpOffsetMs: Long = 0L
    private var apiAvgRttMs: Long = 150L
    private var manualLeadOffsetMs: Long = 0L

    private val _ntpSynced = MutableStateFlow(false)
    val ntpSynced = _ntpSynced.asStateFlow()

    private val _beijingClock = MutableStateFlow("--:--:--.---")
    val beijingClock = _beijingClock.asStateFlow()

    private val _countdown = MutableStateFlow("--:--:--.---")
    val countdown = _countdown.asStateFlow()

    private val _latencyLine = MutableStateFlow("")
    val latencyLine = _latencyLine.asStateFlow()

    private val _calculatedLine = MutableStateFlow("")
    val calculatedLine = _calculatedLine.asStateFlow()

    private val _manualOffsetMs = MutableStateFlow(0L)
    val manualOffsetMs = _manualOffsetMs.asStateFlow()

    // ── MiForge Unlock (MiForge/MiUnlockTool & MiTools) ───────────────────────
    private val _miForgeSession = MutableStateFlow<MiForgeAuthSession?>(null)
    val miForgeSession = _miForgeSession.asStateFlow()

    private val _selectedRegion = MutableStateFlow(UnlockRegion.SINGAPORE)
    val selectedRegion = _selectedRegion.asStateFlow()

    private val _clearCheckResult = MutableStateFlow<MiForgeClearCheckResult?>(null)
    val clearCheckResult = _clearCheckResult.asStateFlow()

    private val _deviceTokenPreview = MutableStateFlow<String?>(null)
    val deviceTokenPreview = _deviceTokenPreview.asStateFlow()

    // ── Shared Fastboot & Logs ────────────────────────────────────────────────
    private val _eligibility = MutableStateFlow<UnlockEligibility?>(null)
    val eligibility = _eligibility.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy = _isBusy.asStateFlow()

    private val _logs = MutableStateFlow("")
    val logs = _logs.asStateFlow()

    private var midnightJob: Job? = null
    private var clockJob: Job? = null
    private var qrPollJob: Job? = null

    init {
        startClockTick()
    }

    // ─── Live Beijing Clock ───────────────────────────────────────────────────

    private fun startClockTick() {
        clockJob?.cancel()
        clockJob = viewModelScope.launch {
            val bjZone = ZoneOffset.ofHours(8)
            while (isActive) {
                val nowMs = System.currentTimeMillis() + ntpOffsetMs
                val bjInstant = Instant.ofEpochMilli(nowMs).atZone(bjZone)
                val ms = bjInstant.nano / 1_000_000
                _beijingClock.value = "%02d:%02d:%02d.%03d".format(
                    bjInstant.hour, bjInstant.minute, bjInstant.second, ms
                )

                val startOfTomorrow = bjInstant.toLocalDate().plusDays(1).atStartOfDay(bjZone)
                val remMs = startOfTomorrow.toInstant().toEpochMilli() - nowMs
                if (remMs > 0) {
                    val rh = remMs / 3_600_000
                    val rm = (remMs % 3_600_000) / 60_000
                    val rs = (remMs % 60_000) / 1_000
                    val rms = remMs % 1_000
                    _countdown.value = "%02d:%02d:%02d.%03d".format(rh, rm, rs, rms)
                } else {
                    _countdown.value = "00:00:00.000"
                }
                delay(50L)
            }
        }
    }

    // ─── QR Login Flow (AsInsideOut/miunlocktool) ─────────────────────────────

    fun startQrLogin() {
        qrPollJob?.cancel()
        qrPollJob = viewModelScope.launch {
            _qrState.value = QrLoginUiState(
                isLoading = true,
                statusMessage = "Connecting to Xiaomi Account..."
            )
            val initRes = qrLoginClient.initiateAuth()
            initRes.onFailure { err ->
                _qrState.value = QrLoginUiState(
                    isLoading = false,
                    statusMessage = "QR fetch error: ${err.message}",
                    isExpired = true
                )
                appendLog("QR login init failed: ${err.message}")
                return@launch
            }

            val session = initRes.getOrThrow()
            val bmp = qrLoginClient.fetchQrBitmap(session.qrUrl)
            _qrState.value = QrLoginUiState(
                isLoading = false,
                qrBitmap = bmp,
                loginUrl = session.loginUrl,
                statusMessage = "Waiting for authorization confirmation..."
            )

            var retries = 0
            while (isActive && retries < 120) {
                when (val poll = qrLoginClient.pollOnce(session.lpUrl)) {
                    is QrPollResult.Success -> {
                        _bbsToken.value = poll.token
                        _qrState.value = _qrState.value.copy(
                            isCompleted = true,
                            statusMessage = "Authorization successful!"
                        )
                        appendLog("new_bbs_serviceToken extracted via Xiaomi QR authorization.")
                        return@launch
                    }
                    is QrPollResult.Waiting -> {
                        retries++
                    }
                    is QrPollResult.Error -> {
                        retries++
                        _qrState.value = _qrState.value.copy(statusMessage = poll.message)
                        delay(2000L)
                    }
                    QrPollResult.Expired -> {
                        _qrState.value = _qrState.value.copy(
                            isExpired = true,
                            statusMessage = "QR code expired. Tap Refresh to generate a new code."
                        )
                        return@launch
                    }
                }
            }
        }
    }

    fun stopQrLogin() {
        qrPollJob?.cancel()
        qrPollJob = null
    }

    // ─── HyperOS Community Permission ─────────────────────────────────────────

    fun setBbsToken(token: String) {
        _bbsToken.value = token
    }

    fun setManualOffsetMs(offsetMs: Long) {
        manualLeadOffsetMs = offsetMs
        _manualOffsetMs.value = offsetMs
        if (_ntpSynced.value) {
            updateCalculatedLine()
        }
    }

    fun syncNtpAndPing() {
        viewModelScope.launch {
            _isBusy.value = true
            appendLog("Connecting to NTP server: time.google.com...")
            val ntpRes = permissionClient.syncNtpOffsetMs()
            ntpRes.onSuccess { (server, offset) ->
                ntpOffsetMs = offset
                _ntpSynced.value = true
                val bjNow = Instant.ofEpochMilli(System.currentTimeMillis() + offset)
                    .atZone(ZoneOffset.ofHours(8))
                val ms = bjNow.nano / 1_000_000
                val fmt = "%02d:%02d:%02d.%03d".format(bjNow.hour, bjNow.minute, bjNow.second, ms)
                appendLog("NTP Synchronized ($server)! Beijing Time: $fmt (Offset: ${offset} ms)")
            }.onFailure { err ->
                appendLog("NTP sync failed: ${err.message}")
            }

            appendLog("Measuring latency to Xiaomi API...")
            val latency = permissionClient.measureLatency()
            apiAvgRttMs = latency.avgMs
            _latencyLine.value = "HTTP: ${latency.httpMs} ms | TCP: ${latency.tcpMs} ms"
            updateCalculatedLine()

            appendLog("Latency: HTTP: ${latency.httpMs} ms | TCP: ${latency.tcpMs} ms (Avg: ${latency.avgMs} ms)")
            appendLog(_calculatedLine.value)
            _isBusy.value = false
        }
    }

    private fun updateCalculatedLine() {
        val bjZone = ZoneOffset.ofHours(8)
        val nowMs = System.currentTimeMillis() + ntpOffsetMs
        val bjInstant = Instant.ofEpochMilli(nowMs).atZone(bjZone)
        val midnightMs = bjInstant.toLocalDate().plusDays(1).atStartOfDay(bjZone).toInstant().toEpochMilli()
        val leadMs = (apiAvgRttMs / 2L) + manualLeadOffsetMs
        val triggerMs = midnightMs - leadMs
        val trig = Instant.ofEpochMilli(triggerMs).atZone(bjZone)
        val trigFmt = "%02d:%02d:%02d.%03d".format(trig.hour, trig.minute, trig.second, trig.nano / 1_000_000)
        _calculatedLine.value = "Calculated time: $trigFmt (Avg ${apiAvgRttMs} ms)"
    }

    fun checkCommunityPermission() {
        if (_bbsToken.value.isBlank()) {
            appendLog("Please enter or capture new_bbs_serviceToken first.")
            _permissionStatus.value = "Not checked yet"
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            _permissionStatus.value = "Checking status..."
            appendLog("Checking Xiaomi Community unlock permission status...")
            permissionClient.checkPermissionStatus(_bbsToken.value)
                .onSuccess { st ->
                    _permissionStatus.value = st.message
                    _isPermissionApproved.value = st.isApproved
                    appendLog("Status: ${st.message}")
                }
                .onFailure { e ->
                    _permissionStatus.value = "Error: ${e.message}"
                    appendLog("Status error: ${e.message}")
                }
            _isBusy.value = false
        }
    }

    fun toggleScheduledApplication() {
        if (_isScheduled.value) {
            cancelScheduledSubmit()
            return
        }
        if (_bbsToken.value.isBlank()) {
            appendLog("Token required. Use 'Log In to Account' or paste new_bbs_serviceToken.")
            return
        }
        viewModelScope.launch {
            if (!_ntpSynced.value) {
                syncNtpAndPingInternal()
            }
            scheduleMidnightSubmit()
        }
    }

    private suspend fun syncNtpAndPingInternal() {
        appendLog("Connecting to NTP server: time.google.com...")
        permissionClient.syncNtpOffsetMs().onSuccess { (server, offset) ->
            ntpOffsetMs = offset
            _ntpSynced.value = true
            appendLog("NTP Synchronized ($server), Offset: ${offset} ms")
        }
        appendLog("Measuring latency to Xiaomi API...")
        val latency = permissionClient.measureLatency()
        apiAvgRttMs = latency.avgMs
        _latencyLine.value = "HTTP: ${latency.httpMs} ms | TCP: ${latency.tcpMs} ms"
        updateCalculatedLine()
    }

    private fun scheduleMidnightSubmit() {
        midnightJob?.cancel()
        _isScheduled.value = true
        midnightJob = viewModelScope.launch {
            val bjZone = ZoneOffset.ofHours(8)
            val nowMs = System.currentTimeMillis() + ntpOffsetMs
            val bjInstant = Instant.ofEpochMilli(nowMs).atZone(bjZone)
            val midnightMs = bjInstant.toLocalDate().plusDays(1).atStartOfDay(bjZone).toInstant().toEpochMilli()
            val leadMs = ((apiAvgRttMs / 2L) + manualLeadOffsetMs).coerceAtLeast(0L)
            val targetMs = midnightMs - leadMs

            appendLog("Scheduled auto-submit (${_calculatedLine.value.ifBlank { "lead=${leadMs}ms" }})")

            while (isActive) {
                val remMs = targetMs - (System.currentTimeMillis() + ntpOffsetMs)
                if (remMs <= 0L) break
                delay(if (remMs > 1500L) 150L else 5L)
            }

            if (!isActive) return@launch
            appendLog(">>> Submitting unlock permission request NOW <<<")
            permissionClient.applyForPermission(_bbsToken.value)
                .onSuccess { msg ->
                    appendLog("Result: $msg")
                    _permissionStatus.value = msg
                }
                .onFailure { e ->
                    appendLog("Apply error: ${e.message}")
                    _permissionStatus.value = "Error: ${e.message}"
                }
            _isScheduled.value = false
        }
    }

    fun applyPermissionNow() {
        if (_bbsToken.value.isBlank()) {
            appendLog("Enter or capture new_bbs_serviceToken first.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            appendLog("Submitting unlock permission request to sgp-api.buy.mi.com...")
            permissionClient.applyForPermission(_bbsToken.value)
                .onSuccess { msg ->
                    appendLog("Result: $msg")
                    _permissionStatus.value = msg
                }
                .onFailure { e ->
                    appendLog("Apply error: ${e.message}")
                }
            _isBusy.value = false
        }
    }

    fun cancelScheduledSubmit() {
        midnightJob?.cancel()
        midnightJob = null
        _isScheduled.value = false
        appendLog("Cancelled scheduled midnight submission.")
    }

    fun setCommunityWebViewToken(token: String) {
        if (token.isNotBlank()) {
            _bbsToken.value = token
            appendLog("new_bbs_serviceToken captured from WebView.")
        }
    }

    // ─── MiForge Token-Based Unlock (MiForge/MiUnlockTool & MiTools) ──────────

    fun authorizeMiForgeCredentials(passToken: String, deviceId: String, userId: String) {
        viewModelScope.launch {
            _isBusy.value = true
            appendLog("Authorizing Mi Account (${userId.take(4)}••••) & detecting server region...")
            miForgeClient.authorizeSession(passToken, deviceId, userId)
                .onSuccess { session ->
                    _miForgeSession.value = session
                    _selectedRegion.value = UnlockRegion.fromZoneName(session.zone)
                    appendLog("MiForge authorized! Region: ${session.regionCode} -> ${session.zone} (${session.host})")
                }
                .onFailure { err ->
                    appendLog("MiForge auth exchange failed: ${err.message}")
                }
            _isBusy.value = false
        }
    }

    fun clearMiForgeSession() {
        _miForgeSession.value = null
        _clearCheckResult.value = null
        _deviceTokenPreview.value = null
        appendLog("MiForge session cleared.")
    }

    fun setRegion(region: UnlockRegion) {
        _selectedRegion.value = region
        appendLog("Unlock server region set to ${region.displayName} (${MiForgeUnlockClient.DOMAIN_MAP[region.displayName]})")
    }

    /**
     * Reads connected Fastboot phone variables + device token, then queries Xiaomi's
     * `/api/v2/nonce` & `/api/v2/unlock/device/clear` to check unlock notice/wipe policy.
     */
    fun checkMiForgeClearStatus() {
        val session = _miForgeSession.value
        if (session == null) {
            appendLog("ERROR: Log in to Mi Account (MiForge) first.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val domain = MiForgeUnlockClient.DOMAIN_MAP[_selectedRegion.value.displayName] ?: session.host

            appendLog("Reading device info via Fastboot USB-OTG...")
            val fbInfo = fastbootSessionManager.readDeviceInfo().getOrElse {
                appendLog("Fastboot error: ${it.message}")
                _isBusy.value = false
                return@launch
            }
            appendLog("Product: ${fbInfo.product} | State: ${fbInfo.unlocked}")

            appendLog("Reading Fastboot device token...")
            val devToken = fastbootSessionManager.readDeviceToken().getOrElse {
                appendLog("Token read failed: ${it.message}")
                _isBusy.value = false
                return@launch
            }
            _deviceTokenPreview.value = devToken
            appendLog("Device token obtained (${devToken.length} chars)")

            appendLog("Requesting server nonce from $domain...")
            val nonce = miForgeClient.fetchNonce(domain, session.ssecurity, session.serviceTokenCookie)
                .getOrElse {
                    appendLog("Nonce error: ${it.message}")
                    _isBusy.value = false
                    return@launch
                }

            appendLog("Checking /api/v2/unlock/device/clear for ${fbInfo.product}...")
            miForgeClient.deviceClear(domain, session.ssecurity, session.serviceTokenCookie, fbInfo.product, nonce)
                .onSuccess { res ->
                    _clearCheckResult.value = res
                    appendLog("Notice: ${res.notice}")
                    appendLog(
                        if (res.cleanOrNot == 1) "Warning: Unlocking WILL wipe user data."
                        else "Info: Server indicates user data will not be erased."
                    )
                }
                .onFailure { err ->
                    appendLog("Clear check failed: ${err.message}")
                }
            _isBusy.value = false
        }
    }

    /**
     * Full MiForge unlock execution:
     *   product + deviceToken -> fresh nonce -> /api/v3/ahaUnlock -> encryptData -> fastboot stage + oem unlock.
     */
    fun runMiForgeUnlock() {
        val session = _miForgeSession.value
        if (session == null) {
            appendLog("ERROR: Log in to Mi Account (MiForge) first.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val domain = MiForgeUnlockClient.DOMAIN_MAP[_selectedRegion.value.displayName] ?: session.host

            appendLog("Reading Fastboot product & deviceToken...")
            val fbInfo = fastbootSessionManager.readDeviceInfo().getOrElse {
                appendLog("Fastboot error: ${it.message}")
                _isBusy.value = false
                return@launch
            }
            val devToken = fastbootSessionManager.readDeviceToken().getOrElse {
                appendLog("Device token read error: ${it.message}")
                _isBusy.value = false
                return@launch
            }
            _deviceTokenPreview.value = devToken

            // Pre-flight clear (consumes nonce1)
            appendLog("Requesting nonce for pre-flight check...")
            val nonce1 = miForgeClient.fetchNonce(domain, session.ssecurity, session.serviceTokenCookie)
                .getOrElse {
                    appendLog("Nonce error: ${it.message}")
                    _isBusy.value = false
                    return@launch
                }
            val clearRes = miForgeClient.deviceClear(
                domain, session.ssecurity, session.serviceTokenCookie, fbInfo.product, nonce1
            ).getOrElse {
                appendLog("Pre-flight clear error: ${it.message}")
                _isBusy.value = false
                return@launch
            }
            _clearCheckResult.value = clearRes
            appendLog("Server notice: ${clearRes.notice}")

            // Fresh single-use nonce for /api/v3/ahaUnlock
            appendLog("Requesting fresh nonce for /api/v3/ahaUnlock...")
            val nonce2 = miForgeClient.fetchNonce(domain, session.ssecurity, session.serviceTokenCookie)
                .getOrElse {
                    appendLog("Fresh nonce error: ${it.message}")
                    _isBusy.value = false
                    return@launch
                }

            appendLog("Requesting signed encryptData from Xiaomi server...")
            val encryptHex = miForgeClient.fetchEncryptData(
                domain = domain,
                ssecurity = session.ssecurity,
                cookieHeader = session.serviceTokenCookie,
                product = fbInfo.product,
                deviceToken = devToken,
                deviceId = session.deviceId,
                userId = session.userId,
                nonce = nonce2
            ).getOrElse {
                appendLog("Server unlock rejected: ${it.message}")
                _isBusy.value = false
                return@launch
            }

            appendLog("Signed encryptData received (${encryptHex.length / 2} bytes). Staging via Fastboot USB...")
            val encryptBytes = encryptHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            fastbootSessionManager.stageAndUnlock(encryptBytes)
                .onSuccess { out ->
                    appendLog("✓ Bootloader Unlock SUCCEEDED! Output: $out")
                    checkStatus()
                }
                .onFailure { err ->
                    appendLog("Fastboot stage/unlock failed: ${err.message}")
                }
            _isBusy.value = false
        }
    }

    // ─── Direct Fastboot Utilities ────────────────────────────────────────────

    fun checkStatus() {
        viewModelScope.launch {
            _isBusy.value = true
            repo.checkEligibility()
                .onSuccess { elig ->
                    _eligibility.value = elig
                    elig.deviceToken?.let { _deviceTokenPreview.value = it }
                    appendLog("Product: ${elig.fastbootInfo.product} | State: ${elig.fastbootInfo.unlocked}")
                }
                .onFailure { appendLog("Check failed: ${it.message}") }
            _isBusy.value = false
        }
    }

    fun runDryRun() {
        viewModelScope.launch {
            _isBusy.value = true
            repo.runDryRunTokenCheck()
                .onSuccess { appendLog(it) }
                .onFailure { appendLog("Dry-run failed: ${it.message}") }
            _isBusy.value = false
        }
    }

    fun applyUnlock() {
        viewModelScope.launch {
            _isBusy.value = true
            appendLog("Sending fastboot flashing/oem unlock command...")
            repo.attemptFastbootUnlock()
                .onSuccess { appendLog("Unlock response: $it") }
                .onFailure {
                    appendLog("Unlock failed: ${it.message}")
                    appendLog("Tip: On locked Xiaomi devices, use MiForge Server Token Unlock or HyperOS Permission first.")
                }
            _isBusy.value = false
        }
    }

    fun clearLog() {
        _logs.value = ""
    }

    private fun appendLog(line: String) {
        val nowMs = System.currentTimeMillis() + ntpOffsetMs
        val bjInstant = Instant.ofEpochMilli(nowMs).atZone(ZoneOffset.ofHours(8))
        val ts = "%02d:%02d:%02d".format(bjInstant.hour, bjInstant.minute, bjInstant.second)
        _logs.value = "${_logs.value}[$ts] $line\n"
    }

    override fun onCleared() {
        super.onCleared()
        midnightJob?.cancel()
        clockJob?.cancel()
        qrPollJob?.cancel()
    }
}
