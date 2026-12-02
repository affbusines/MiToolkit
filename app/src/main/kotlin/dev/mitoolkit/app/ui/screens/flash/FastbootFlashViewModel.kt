package dev.mitoolkit.app.ui.screens.flash

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.mitoolkit.app.AppMode
import dev.mitoolkit.app.data.extract.ArchiveExtractor
import dev.mitoolkit.app.data.extract.PayloadBinExtractor
import dev.mitoolkit.app.data.fastboot.FastbootSessionManager
import dev.mitoolkit.app.data.flash.FastbootFlasher
import dev.mitoolkit.app.data.flash.FlashScriptParser
import dev.mitoolkit.app.data.local.preferences.AppPreferences
import dev.mitoolkit.app.data.usb.UsbDeviceMonitor
import dev.mitoolkit.app.domain.model.CheckStatus
import dev.mitoolkit.app.domain.model.DetectedFlashOption
import dev.mitoolkit.app.domain.model.FastbootDeviceInfo
import dev.mitoolkit.app.domain.model.FlashStep
import dev.mitoolkit.app.domain.model.FlashStepStatus
import dev.mitoolkit.app.domain.model.ParsedRomPlan
import dev.mitoolkit.app.domain.model.PreflightCheckItem
import dev.mitoolkit.app.domain.model.RomFlasherCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import javax.inject.Inject

@HiltViewModel
class FastbootFlashViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val usbMonitor: UsbDeviceMonitor,
    private val fastbootManager: FastbootSessionManager,
    private val flasher: FastbootFlasher,
    prefs: AppPreferences
) : ViewModel() {

    val connectionState = usbMonitor.connectionState
    val appMode = prefs.appMode.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppMode.ADVANCED)

    private val romFlasherRoot: File by lazy {
        File(context.filesDir, "rom_flasher").apply { mkdirs() }
    }

    private fun categoryDir(cat: RomFlasherCategory): File =
        File(romFlasherRoot, cat.name.lowercase()).apply { mkdirs() }

    private val _category = MutableStateFlow(RomFlasherCategory.STOCK)
    val category = _category.asStateFlow()

    private val _availableRomDirs = MutableStateFlow<List<File>>(emptyList())
    val availableRomDirs = _availableRomDirs.asStateFlow()

    private val _selectedRomDir = MutableStateFlow<File?>(null)
    val selectedRomDir = _selectedRomDir.asStateFlow()

    private val _availableOptions = MutableStateFlow<List<DetectedFlashOption>>(emptyList())
    val availableOptions = _availableOptions.asStateFlow()

    private val _selectedOption = MutableStateFlow<DetectedFlashOption?>(null)
    val selectedOption = _selectedOption.asStateFlow()

    private val _hasPayloadBin = MutableStateFlow(false)
    val hasPayloadBin = _hasPayloadBin.asStateFlow()

    private val _plan = MutableStateFlow<ParsedRomPlan?>(null)
    val plan = _plan.asStateFlow()

    private val _steps = MutableStateFlow<List<FlashStep>>(emptyList())
    val steps = _steps.asStateFlow()

    private val _preflightChecks = MutableStateFlow<List<PreflightCheckItem>>(emptyList())
    val preflightChecks = _preflightChecks.asStateFlow()

    private val _fbInfo = MutableStateFlow<FastbootDeviceInfo?>(null)
    val fbInfo = _fbInfo.asStateFlow()

    private val _isPreparing = MutableStateFlow(false)
    val isPreparing = _isPreparing.asStateFlow()

    private val _prepText = MutableStateFlow<String?>(null)
    val prepText = _prepText.asStateFlow()

    private val _prepFraction = MutableStateFlow(0f)
    val prepFraction = _prepFraction.asStateFlow()

    private val _isFlashing = MutableStateFlow(false)
    val isFlashing = _isFlashing.asStateFlow()

    private val _pausedOnErrorIdx = MutableStateFlow<Int?>(null)
    val pausedOnErrorIdx = _pausedOnErrorIdx.asStateFlow()

    private val _needsAllFilesAccess = MutableStateFlow(false)
    val needsAllFilesAccess = _needsAllFilesAccess.asStateFlow()

    private val _pendingSafFolderHint = MutableStateFlow<String?>(null)
    val pendingSafFolderHint = _pendingSafFolderHint.asStateFlow()

    private var pendingTreeUri: Uri? = null

    private val _logs = MutableStateFlow("Select an extracted ROM folder or pick a ROM .zip/.tgz archive.")
    val logs = _logs.asStateFlow()

    private var prepJob: Job? = null
    @Volatile
    private var prepCancelled = false

    init {
        refreshRomDirs()
    }

    fun setCategory(newCategory: RomFlasherCategory) {
        if (_category.value == newCategory || _isFlashing.value || _isPreparing.value) return
        _category.value = newCategory
        _selectedRomDir.value = null
        _availableOptions.value = emptyList()
        _selectedOption.value = null
        _hasPayloadBin.value = false
        _plan.value = null
        _steps.value = emptyList()
        _preflightChecks.value = emptyList()
        _needsAllFilesAccess.value = false
        _pendingSafFolderHint.value = null
        pendingTreeUri = null
        refreshRomDirs()
        appendLog("Switched to ${newCategory.label}.")
    }

    fun refreshRomDirs() {
        val dir = categoryDir(_category.value)
        _availableRomDirs.value = dir.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    fun selectRomDir(dir: File) {
        _needsAllFilesAccess.value = false
        _pendingSafFolderHint.value = null
        pendingTreeUri = null
        _selectedRomDir.value = dir
        scanSelectedRomFolder(dir)
    }

    fun selectFlashOption(option: DetectedFlashOption) {
        if (option.isLockBootloader && appMode.value == AppMode.BEGINNER) {
            appendLog("Clean all & lock is blocked in Beginner mode.")
            return
        }
        _selectedOption.value = option
        rebuildPlan()
    }

    /**
     * Picks an already-unzipped ROM folder via SAF OpenDocumentTree.
     * Uses direct File access (zero-copy) on background IO; prompts for All Files Access
     * instead of copying multi-GB ROMs when scoped storage blocks direct File reads.
     */
    fun importRomFolderFromTreeUri(treeUri: Uri) {
        viewModelScope.launch {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }

            val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            if (docId != null && docId.startsWith("primary:")) {
                val rel = docId.removePrefix("primary:").trimStart('/')
                val directDir = File(Environment.getExternalStorageDirectory(), rel)
                val readable = withContext(Dispatchers.IO) { verifyDirectDirReadable(directDir) }
                if (readable) {
                    _needsAllFilesAccess.value = false
                    _pendingSafFolderHint.value = null
                    pendingTreeUri = null
                    appendLog("Selected ROM folder: ${directDir.absolutePath}")
                    selectRomDir(directDir)
                    return@launch
                }

                // Scoped storage blocked direct File access to /storage/emulated/0/...
                // Do NOT blindly copy 8–10 GB into app storage; ask for All Files Access for zero-copy load!
                pendingTreeUri = treeUri
                _pendingSafFolderHint.value = directDir.absolutePath
                _needsAllFilesAccess.value = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()
                if (!_needsAllFilesAccess.value) {
                    appendLog("Cannot read ${directDir.absolutePath} directly. Tap 'Copy ROM Folder' if needed.")
                } else {
                    appendLog("All Files Access required for zero-copy loading of ${directDir.name}. Tap 'Grant All Files Access' above.")
                }
                return@launch
            }

            // Non-primary storage (e.g. OTG/SD): import via user-confirmed SAF copy
            pendingTreeUri = treeUri
            _pendingSafFolderHint.value = docId?.substringAfterLast('/') ?: "Selected SAF Folder"
            _needsAllFilesAccess.value = false
            appendLog("Non-internal storage folder picked. Tap 'Copy Folder to Workspace' to import.")
        }
    }

    fun onResumeRefreshPermission() {
        val uri = pendingTreeUri ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()) {
            importRomFolderFromTreeUri(uri)
        }
    }

    fun copyPendingSafTreeToWorkspace() {
        val treeUri = pendingTreeUri ?: return
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()

        prepCancelled = false
        prepJob?.cancel()
        prepJob = viewModelScope.launch {
            _isPreparing.value = true
            _prepFraction.value = 0f
            _prepText.value = "Importing ROM folder..."
            val folderName = (docId?.substringAfterLast('/')?.ifBlank { "rom_folder" } ?: "rom_folder")
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val destDir = File(categoryDir(_category.value), folderName).apply { mkdirs() }

            runCatching {
                withContext(Dispatchers.IO) {
                    copyTreeRecursively(treeUri, docId, destDir)
                }
            }.onSuccess {
                _needsAllFilesAccess.value = false
                _pendingSafFolderHint.value = null
                pendingTreeUri = null
                refreshRomDirs()
                appendLog("Imported ROM folder -> ${destDir.absolutePath}")
                selectRomDir(destDir)
            }.onFailure { err ->
                if (err !is InterruptedException) {
                    Timber.e(err, "Folder import failed")
                    appendLog("Folder import failed: ${err.message}")
                } else {
                    appendLog("Folder import cancelled.")
                }
            }

            _isPreparing.value = false
            _prepText.value = null
        }
    }

    /**
     * Picks a `.zip` / `.tgz` / `.tar.gz` ROM archive directly, extracts it to an isolated
     * ROM Flasher folder in a single zero-copy streaming pass, and automatically selects it.
     */
    fun extractAndSelectRomArchive(uri: Uri) {
        val (displayName, knownSize) = queryUriMeta(uri)
        val rawName = File(displayName ?: "rom_package.zip").name
        val folderName = rawName
            .removeSuffix(".tar.gz")
            .substringBeforeLast('.')
            .ifBlank { "rom_${System.currentTimeMillis()}" }
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")

        val outDir = File(categoryDir(_category.value), folderName)
        prepCancelled = false
        prepJob?.cancel()
        prepJob = viewModelScope.launch {
            _isPreparing.value = true
            _prepFraction.value = 0f
            _prepText.value = "Opening $rawName..."
            appendLog("Preparing archive (fast streaming): $rawName")

            var tempZipFallback: File? = null
            runCatching {
                withContext(Dispatchers.IO) {
                    if (outDir.exists()) outDir.deleteRecursively()
                    outDir.mkdirs()

                    val lower = rawName.lowercase()
                    val directFile = resolveDirectReadableFile(uri)

                    if (directFile != null) {
                        val header = readMagicHeader(directFile)
                        val isZip = lower.endsWith(".zip") ||
                            (header.size >= 2 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte())
                        val isGzip = lower.endsWith(".tgz") || lower.endsWith(".tar.gz") ||
                            (header.size >= 2 && header[0] == 0x1F.toByte() && header[1] == 0x8B.toByte())

                        when {
                            isZip -> {
                                ArchiveExtractor.extractZip(
                                    zipFile = directFile,
                                    outputDir = outDir,
                                    isCancelled = { prepCancelled },
                                    onProgress = { entryName, done, total ->
                                        val pct = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else 0
                                        _prepText.value = if (entryName.isNotEmpty()) "Unzipping $entryName ($pct%)" else "Finishing..."
                                        _prepFraction.value = (done.toFloat() / total.coerceAtLeast(1L)).coerceIn(0f, 1f)
                                    }
                                )
                            }
                            isGzip -> {
                                ArchiveExtractor.extractTgz(
                                    tgzFile = directFile,
                                    outputDir = outDir,
                                    isCancelled = { prepCancelled },
                                    onProgress = { entryName, done, total ->
                                        val pct = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else 0
                                        _prepText.value = if (entryName.isNotEmpty()) "Extracting $entryName ($pct%)" else "Finishing..."
                                        _prepFraction.value = (done.toFloat() / total.coerceAtLeast(1L)).coerceIn(0f, 1f)
                                    }
                                )
                            }
                            else -> throw IllegalArgumentException("Unsupported archive format: $rawName (use .zip, .tgz, or .tar.gz)")
                        }
                    } else {
                        // Zero-copy SAF streaming: peek magic bytes without pre-copying multi-GB archive to cacheDir!
                        val input = context.contentResolver.openInputStream(uri)
                            ?: throw IllegalStateException("Cannot open selected archive")
                        java.io.BufferedInputStream(input, 1024 * 1024).use { bis ->
                            bis.mark(16)
                            val header = ByteArray(4)
                            val hRead = bis.read(header)
                            bis.reset()

                            val isZip = lower.endsWith(".zip") ||
                                (hRead >= 2 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte())
                            val isGzip = lower.endsWith(".tgz") || lower.endsWith(".tar.gz") ||
                                (hRead >= 2 && header[0] == 0x1F.toByte() && header[1] == 0x8B.toByte())

                            when {
                                isGzip -> {
                                    ArchiveExtractor.extractTgzStream(
                                        rawStream = bis,
                                        approxTotalBytes = if (knownSize > 0L) knownSize * 2L else 1L,
                                        compressedTotalBytes = knownSize,
                                        outputDir = outDir,
                                        onlyImages = false,
                                        isCancelled = { prepCancelled },
                                        onProgress = { entryName, done, total ->
                                            val pct = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else 0
                                            _prepText.value = if (entryName.isNotEmpty()) "Extracting $entryName ($pct%)" else "Finishing..."
                                            _prepFraction.value = (done.toFloat() / total.coerceAtLeast(1L)).coerceIn(0f, 1f)
                                        }
                                    )
                                }
                                isZip -> {
                                    try {
                                        ArchiveExtractor.extractZipStream(
                                            rawStream = bis,
                                            totalSizeHint = knownSize,
                                            outputDir = outDir,
                                            isCancelled = { prepCancelled },
                                            onProgress = { entryName, done, total ->
                                                val pct = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else 0
                                                _prepText.value = if (entryName.isNotEmpty()) "Unzipping $entryName ($pct%)" else "Finishing..."
                                                _prepFraction.value = (done.toFloat() / total.coerceAtLeast(1L)).coerceIn(0f, 1f)
                                            }
                                        )
                                    } catch (zipErr: java.util.zip.ZipException) {
                                        Timber.w(zipErr, "Streaming zip failed, falling back to Central Directory temp copy")
                                        if (outDir.exists()) outDir.deleteRecursively()
                                        outDir.mkdirs()
                                        val fallback = File(context.cacheDir, "flash_import_${System.currentTimeMillis()}_$rawName")
                                        tempZipFallback = fallback
                                        val retryInput = context.contentResolver.openInputStream(uri)
                                            ?: throw zipErr
                                        retryInput.use { src ->
                                            java.io.BufferedOutputStream(FileOutputStream(fallback), 1024 * 1024).use { dst ->
                                                src.copyTo(dst, 1024 * 1024)
                                            }
                                        }
                                        ArchiveExtractor.extractZip(
                                            zipFile = fallback,
                                            outputDir = outDir,
                                            isCancelled = { prepCancelled },
                                            onProgress = { entryName, done, total ->
                                                val pct = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else 0
                                                _prepText.value = if (entryName.isNotEmpty()) "Unzipping $entryName ($pct%)" else "Finishing..."
                                                _prepFraction.value = (done.toFloat() / total.coerceAtLeast(1L)).coerceIn(0f, 1f)
                                            }
                                        )
                                    }
                                }
                                else -> throw IllegalArgumentException("Unsupported archive format: $rawName (use .zip, .tgz, or .tar.gz)")
                            }
                        }
                    }
                }
            }.onSuccess {
                tempZipFallback?.delete()
                refreshRomDirs()
                appendLog("Extracted -> ${outDir.absolutePath}")
                selectRomDir(outDir)
            }.onFailure { err ->
                tempZipFallback?.delete()
                if (err is InterruptedException) {
                    outDir.deleteRecursively()
                    appendLog("Archive extraction cancelled.")
                } else {
                    Timber.e(err, "ROM archive extraction failed")
                    appendLog("Archive error: ${err.message}")
                }
            }

            _isPreparing.value = false
            _prepText.value = null
        }
    }

    private fun resolveDirectReadableFile(uri: Uri): File? = runCatching {
        if (uri.scheme == "file") {
            return@runCatching uri.path?.let(::File)?.takeIf { it.exists() && it.isFile && it.canRead() }
        }
        val docId = DocumentsContract.getDocumentId(uri) ?: return@runCatching null
        if (docId.startsWith("primary:")) {
            val rel = docId.removePrefix("primary:").trimStart('/')
            val f = File(Environment.getExternalStorageDirectory(), rel)
            if (f.exists() && f.isFile && f.canRead()) {
                f.inputStream().use { it.read() }
                return@runCatching f
            }
        }
        null
    }.getOrNull()

    /**
     * For Hybrid ROMs containing `payload.bin`, unpacks partitions into `<effectiveDir>/images/`
     * so they can be flashed directly in Hybrid ROM Flasher.
     */
    fun unpackHybridPayloadInRomDir() {
        val dir = _selectedRomDir.value ?: return
        val effectiveDir = FlashScriptParser.resolveEffectiveRomDir(dir)
        val payloadFile = File(effectiveDir, "payload.bin")
        if (!payloadFile.exists()) {
            appendLog("payload.bin not found in ${effectiveDir.name}")
            return
        }

        val imagesOut = File(effectiveDir, "images").apply { mkdirs() }
        prepCancelled = false
        prepJob?.cancel()
        prepJob = viewModelScope.launch {
            _isPreparing.value = true
            _prepFraction.value = 0f
            _prepText.value = "Unpacking payload.bin..."
            appendLog("Unpacking payload.bin -> ${imagesOut.absolutePath}")

            runCatching {
                withContext(Dispatchers.IO) {
                    PayloadBinExtractor.extractWithDetails(
                        payloadFile = payloadFile,
                        outputDir = imagesOut,
                        isCancelled = { prepCancelled },
                        onOverallProgress = { activeName, doneBytes, totalBytes, activeIdx, totalCount ->
                            val pct = if (totalBytes > 0L) ((doneBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                            _prepText.value = "Unpacking $activeName ($activeIdx/$totalCount) • $pct%"
                            _prepFraction.value = (doneBytes.toFloat() / totalBytes.coerceAtLeast(1L)).coerceIn(0f, 1f)
                        }
                    )
                }
            }.onSuccess {
                appendLog("Unpacked payload.bin into images/ successfully.")
                scanSelectedRomFolder(dir)
            }.onFailure { err ->
                if (err !is InterruptedException) {
                    appendLog("Payload unpack failed: ${err.message}")
                } else {
                    appendLog("Payload unpack cancelled.")
                }
            }

            _isPreparing.value = false
            _prepText.value = null
        }
    }

    fun cancelPreparation() {
        prepCancelled = true
        prepJob?.cancel()
        _isPreparing.value = false
        _prepText.value = null
    }

    private fun verifyDirectDirReadable(dir: File): Boolean = runCatching {
        if (!dir.exists() || !dir.isDirectory || !dir.canRead()) return@runCatching false
        val effective = FlashScriptParser.resolveEffectiveRomDir(dir)
        val files = effective.listFiles() ?: dir.listFiles() ?: return@runCatching false
        val imagesFiles = File(effective, "images").takeIf { it.isDirectory }?.listFiles().orEmpty()
        val probeFile = files.firstOrNull {
            it.isFile && (it.extension.equals("sh", true) || it.extension.equals("bat", true))
        } ?: imagesFiles.firstOrNull { it.isFile }
            ?: files.firstOrNull { it.isFile }
            ?: return@runCatching false
        if (!probeFile.canRead()) return@runCatching false
        probeFile.inputStream().use { it.read() }
        true
    }.getOrDefault(false)

    private fun scanSelectedRomFolder(dir: File) {
        viewModelScope.launch {
            val currentCat = _category.value
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val options = FlashScriptParser.detectAvailableOptions(dir, currentCat)
                    val hasPayload = FlashScriptParser.hasPayloadBin(dir)
                    val defaultOpt = options.firstOrNull { !it.isLockBootloader } ?: options.firstOrNull()
                    val parsed = if (options.isNotEmpty()) {
                        FlashScriptParser.parseRomOption(dir, defaultOpt, currentCat)
                    } else null
                    Triple(options, hasPayload, defaultOpt to parsed)
                }
            }.getOrElse { err ->
                Timber.e(err, "Failed scanning ROM folder: ${dir.absolutePath}")
                _availableOptions.value = emptyList()
                _hasPayloadBin.value = false
                _selectedOption.value = null
                _plan.value = null
                _steps.value = emptyList()
                _preflightChecks.value = emptyList()
                appendLog("Failed reading ROM folder: ${err.message}")
                return@launch
            }

            val (options, hasPayload, optAndPlan) = result
            val (defaultOpt, parsed) = optAndPlan
            _availableOptions.value = options
            _hasPayloadBin.value = hasPayload
            _selectedOption.value = defaultOpt
            _preflightChecks.value = emptyList()

            if (options.isEmpty() || parsed == null) {
                _plan.value = null
                _steps.value = emptyList()
                if (hasPayload && currentCat == RomFlasherCategory.HYBRID) {
                    appendLog("Found payload.bin in ${dir.name}. Tap 'Unpack payload.bin to images/' to prepare Hybrid flash.")
                } else {
                    appendLog("No compatible ${currentCat.label} scripts found in ${dir.name}.")
                }
            } else {
                _plan.value = parsed
                _steps.value = parsed.steps
                appendLog("Loaded ${parsed.steps.size} steps from ${parsed.scriptUsed ?: "ROM folder"} (codename: ${parsed.detectedCodename ?: "unknown"})")
            }
        }
    }

    fun runPreflight() {
        val currentPlan = _plan.value ?: return
        viewModelScope.launch {
            appendLog("Querying target via Fastboot...")
            val info = fastbootManager.readDeviceInfo().getOrNull()
            _fbInfo.value = info
            val checks = flasher.runPreflightChecks(currentPlan, info, _selectedOption.value)
            _preflightChecks.value = checks
            checks.forEach { c ->
                appendLog("[${c.status.name}] ${c.title}: ${c.detail}")
            }
        }
    }

    fun startFlashing() {
        val currentPlan = _plan.value ?: return
        val hasFail = _preflightChecks.value.any { it.status == CheckStatus.FAIL }
        if (hasFail) {
            appendLog("ABORTED: Resolve all FAIL pre-flight checks before flashing.")
            return
        }
        runStepsFrom(0, currentPlan)
    }

    fun retryFailedStep() {
        val idx = _pausedOnErrorIdx.value ?: return
        val currentPlan = _plan.value ?: return
        _pausedOnErrorIdx.value = null
        runStepsFrom(idx, currentPlan)
    }

    fun skipFailedStep() {
        val idx = _pausedOnErrorIdx.value ?: return
        val currentPlan = _plan.value ?: return
        _pausedOnErrorIdx.value = null
        updateStepStatus(idx, FlashStepStatus.SKIPPED, "Skipped by user")
        runStepsFrom(idx + 1, currentPlan)
    }

    fun abortFlashing() {
        _pausedOnErrorIdx.value = null
        _isFlashing.value = false
        appendLog("ABORTED by user. Recovery guide: Hold Power + Vol Down to re-enter Fastboot and retry.")
    }

    private fun runStepsFrom(startIndex: Int, currentPlan: ParsedRomPlan) {
        viewModelScope.launch {
            _isFlashing.value = true
            val maxDl = parseMaxDownloadSize(_fbInfo.value?.maxDownloadSize)
            val list = _steps.value.toMutableList()

            for (i in startIndex until list.size) {
                val step = list[i]
                updateStepStatus(i, FlashStepStatus.RUNNING, null)
                appendLog("-> [${i + 1}/${list.size}] ${step.rawCommand}")

                val res = flasher.executeStep(step, maxDl, false) { _, _ -> }
                if (res.isSuccess) {
                    val out = res.getOrDefault("OKAY")
                    updateStepStatus(i, FlashStepStatus.SUCCESS, out)
                    appendLog("   OK: $out")
                } else {
                    val err = res.exceptionOrNull()?.message ?: "Unknown error"
                    updateStepStatus(i, FlashStepStatus.FAILED, err)
                    appendLog("   FAILED: $err")
                    _pausedOnErrorIdx.value = i
                    _isFlashing.value = false
                    return@launch
                }
            }

            val label = _selectedOption.value?.label ?: _category.value.label
            val report = flasher.saveFlashReport(currentPlan.romDir, label, _steps.value)
            appendLog("Flash complete! Report saved: ${report.name}")
            _isFlashing.value = false
        }
    }

    private fun rebuildPlan() {
        val dir = _selectedRomDir.value ?: return
        val option = _selectedOption.value
        val currentCat = _category.value
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    FlashScriptParser.parseRomOption(dir, option, currentCat)
                }
            }.onSuccess { parsed ->
                _plan.value = parsed
                _steps.value = parsed.steps
                _preflightChecks.value = emptyList()
                appendLog("Loaded ${parsed.steps.size} steps from ${parsed.scriptUsed ?: "ROM folder"} (codename: ${parsed.detectedCodename ?: "unknown"})")
            }.onFailure { err ->
                Timber.e(err, "Failed parsing ROM script")
                appendLog("Script parse failed: ${err.message}")
            }
        }
    }

    private fun updateStepStatus(idx: Int, status: FlashStepStatus, msg: String?) {
        val updated = _steps.value.toMutableList()
        if (idx in updated.indices) {
            updated[idx] = updated[idx].copy(status = status, message = msg)
            _steps.value = updated
        }
    }

    private fun copyTreeRecursively(treeUri: Uri, parentDocId: String?, targetDir: File) {
        val docId = parentDocId ?: DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            if (idIdx < 0 || nameIdx < 0) return
            while (cursor.moveToNext()) {
                if (prepCancelled) throw InterruptedException("Cancelled")
                val childId = if (!cursor.isNull(idIdx)) cursor.getString(idIdx) else continue
                val name = if (!cursor.isNull(nameIdx)) cursor.getString(nameIdx) else continue
                val mime = if (mimeIdx >= 0 && !cursor.isNull(mimeIdx)) cursor.getString(mimeIdx) else ""
                if (childId.isNullOrBlank() || name.isNullOrBlank()) continue
                val outChild = File(targetDir, name)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    outChild.mkdirs()
                    copyTreeRecursively(treeUri, childId, outChild)
                } else {
                    _prepText.value = "Importing $name..."
                    val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                    context.contentResolver.openInputStream(fileUri)?.use { src ->
                        FileOutputStream(outChild).use { dst ->
                            src.copyTo(dst, 128 * 1024)
                        }
                    }
                }
            }
        }
    }

    private fun queryUriMeta(uri: Uri): Pair<String?, Long> {
        var name: String? = null
        var size = -1L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0) name = cursor.getString(nameIdx)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
        return name to size
    }

    private fun readMagicHeader(file: File): ByteArray = runCatching {
        val buf = ByteArray(4)
        FileInputStream(file).use { fis ->
            val n = fis.read(buf)
            if (n > 0) buf.copyOf(n) else ByteArray(0)
        }
    }.getOrDefault(ByteArray(0))

    private fun parseMaxDownloadSize(raw: String?): Long {
        if (raw.isNullOrBlank()) return 512L * 1024L * 1024L
        val cleaned = raw.trim().lowercase()
        return if (cleaned.startsWith("0x")) {
            cleaned.removePrefix("0x").toLongOrNull(16) ?: (512L * 1024L * 1024L)
        } else {
            cleaned.toLongOrNull() ?: (512L * 1024L * 1024L)
        }
    }

    private fun appendLog(line: String) {
        _logs.value = "${_logs.value}\n$line"
    }
}
