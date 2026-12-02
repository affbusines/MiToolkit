package dev.mitoolkit.app.ui.screens.extract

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
import dev.mitoolkit.app.data.download.DownloadRepository
import dev.mitoolkit.app.data.extract.ArchiveExtractor
import dev.mitoolkit.app.data.extract.PayloadBinExtractor
import dev.mitoolkit.app.data.extract.PayloadPartitionInfo
import dev.mitoolkit.app.data.extract.PayloadPartitionProgress
import dev.mitoolkit.app.data.extract.SparseImageConverter
import dev.mitoolkit.app.data.extract.SuperImageUnpacker
import dev.mitoolkit.app.data.extract.ZipChannelEntry
import dev.mitoolkit.app.data.extract.ZipChannelReader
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
import java.io.RandomAccessFile
import javax.inject.Inject

data class ExtractedFileItem(
    val file: File,
    val name: String,
    val sizeBytes: Long,
    val detectedType: String
)

data class SelectableExtractEntry(
    val id: String,
    val displayName: String,
    val sizeBytes: Long,
    val isImage: Boolean
)

sealed class SaveDestination {
    data class DirectFolder(val dir: File, val displayLabel: String) : SaveDestination()
    data class SafFolder(val treeUri: Uri, val displayLabel: String) : SaveDestination()
}

sealed class PendingExtractSource {
    abstract val title: String
    abstract val entries: List<SelectableExtractEntry>
    abstract val isPayload: Boolean

    data class PayloadZipUri(
        override val title: String,
        val uri: Uri,
        val payloadEntry: ZipChannelEntry,
        val partitions: List<PayloadPartitionInfo>
    ) : PendingExtractSource() {
        override val isPayload = true
        override val entries = partitions.map {
            SelectableExtractEntry(it.name, "${it.name}.img", it.sizeBytes, true)
        }
    }

    data class PayloadZipFile(
        override val title: String,
        val zipFile: File,
        val payloadEntry: ZipChannelEntry,
        val partitions: List<PayloadPartitionInfo>
    ) : PendingExtractSource() {
        override val isPayload = true
        override val entries = partitions.map {
            SelectableExtractEntry(it.name, "${it.name}.img", it.sizeBytes, true)
        }
    }

    data class PayloadFile(
        override val title: String,
        val file: File,
        val partitions: List<PayloadPartitionInfo>
    ) : PendingExtractSource() {
        override val isPayload = true
        override val entries = partitions.map {
            SelectableExtractEntry(it.name, "${it.name}.img", it.sizeBytes, true)
        }
    }

    data class PayloadUri(
        override val title: String,
        val uri: Uri,
        val partitions: List<PayloadPartitionInfo>
    ) : PendingExtractSource() {
        override val isPayload = true
        override val entries = partitions.map {
            SelectableExtractEntry(it.name, "${it.name}.img", it.sizeBytes, true)
        }
    }

    data class ZipUri(
        override val title: String,
        val uri: Uri,
        val zipEntries: List<ZipChannelEntry>
    ) : PendingExtractSource() {
        override val isPayload = false
        override val entries = zipEntries.filter { !it.isDirectory }.map {
            val lower = it.name.lowercase()
            SelectableExtractEntry(
                id = it.name,
                displayName = it.name,
                sizeBytes = it.uncompressedSize,
                isImage = lower.endsWith(".img") || lower.endsWith(".img.zst") || lower.endsWith(".bin")
            )
        }
    }

    data class ZipFileSource(
        override val title: String,
        val file: File,
        val zipEntries: List<ZipChannelEntry>
    ) : PendingExtractSource() {
        override val isPayload = false
        override val entries = zipEntries.filter { !it.isDirectory }.map {
            val lower = it.name.lowercase()
            SelectableExtractEntry(
                id = it.name,
                displayName = it.name,
                sizeBytes = it.uncompressedSize,
                isImage = lower.endsWith(".img") || lower.endsWith(".img.zst") || lower.endsWith(".bin")
            )
        }
    }

    data class SuperFile(
        override val title: String,
        val file: File,
        val partitions: List<PayloadPartitionInfo>
    ) : PendingExtractSource() {
        override val isPayload = false
        override val entries = partitions.map {
            SelectableExtractEntry(it.name, "${it.name}.img", it.sizeBytes, true)
        }
    }

    data class TgzSource(
        override val title: String,
        val file: File?,
        val uri: Uri?,
        val sizeBytes: Long
    ) : PendingExtractSource() {
        override val isPayload = false
        override val entries = listOf(
            SelectableExtractEntry("IMAGES_ONLY", "Extract Images Only (.img / .bin)", sizeBytes, true),
            SelectableExtractEntry("ALL_FILES", "Extract All Files", sizeBytes, false)
        )
    }
}

@HiltViewModel
class ExtractToolsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    downloadRepo: DownloadRepository
) : ViewModel() {

    companion object {
        private const val PREFS_NAME = "extract_tools_prefs"
        private const val KEY_SAVE_TREE_URI = "save_tree_uri"
        private val ESSENTIAL_PARTITIONS = setOf(
            "boot", "init_boot", "vendor_boot", "recovery", "dtbo", "vbmeta", "vbmeta_system"
        )
    }

    val downloadedFiles = downloadRepo.downloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val extractedRootDir: File by lazy {
        File(context.filesDir, "extracted").apply { mkdirs() }
    }

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val _saveDestination = MutableStateFlow<SaveDestination>(resolveDefaultSaveDestination())
    val saveDestination = _saveDestination.asStateFlow()

    private val _appExtractBytes = MutableStateFlow(0L)
    val appExtractBytes = _appExtractBytes.asStateFlow()

    private val _pendingSource = MutableStateFlow<PendingExtractSource?>(null)
    val pendingSource = _pendingSource.asStateFlow()

    private val _selectedEntryIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedEntryIds = _selectedEntryIds.asStateFlow()

    private val _entryFilter = MutableStateFlow("")
    val entryFilter = _entryFilter.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning = _isRunning.asStateFlow()

    private val _progressText = MutableStateFlow<String?>(null)
    val progressText = _progressText.asStateFlow()

    private val _progressFraction = MutableStateFlow(0f)
    val progressFraction = _progressFraction.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage = _statusMessage.asStateFlow()

    private val _freeSpaceWarning = MutableStateFlow<String?>(null)
    val freeSpaceWarning = _freeSpaceWarning.asStateFlow()

    private val _extractedFiles = MutableStateFlow<List<ExtractedFileItem>>(emptyList())
    val extractedFiles = _extractedFiles.asStateFlow()

    private val _currentOutputDir = MutableStateFlow<File?>(null)
    val currentOutputDir = _currentOutputDir.asStateFlow()

    private val _partitionProgress = MutableStateFlow<List<PayloadPartitionProgress>>(emptyList())
    val partitionProgress = _partitionProgress.asStateFlow()

    private var activeJob: Job? = null
    @Volatile
    private var cancelled = false

    init {
        refreshStorageAndFiles()
    }

    fun refreshStorageAndFiles() {
        val dest = _saveDestination.value
        val scanDir = if (dest is SaveDestination.DirectFolder && dest.dir.exists()) dest.dir else extractedRootDir
        scanExtractedFolder(scanDir)
        viewModelScope.launch(Dispatchers.IO) {
            _appExtractBytes.value = computeAppExtractUsage()
        }
    }

    fun setCustomSaveFolder(treeUri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        prefs.edit().putString(KEY_SAVE_TREE_URI, treeUri.toString()).apply()
        _saveDestination.value = destinationFromTreeUri(treeUri)
        _statusMessage.value = "Save folder updated -> ${_saveDestination.value.let { if (it is SaveDestination.DirectFolder) it.displayLabel else (it as SaveDestination.SafFolder).displayLabel }}"
        refreshStorageAndFiles()
    }

    fun resetSaveFolder() {
        prefs.edit().remove(KEY_SAVE_TREE_URI).apply()
        _saveDestination.value = resolveDefaultSaveDestination()
        refreshStorageAndFiles()
    }

    fun clearAppExtractData() {
        if (_isRunning.value) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                extractedRootDir.listFiles()?.forEach { it.deleteRecursively() }
                context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
            }
            _appExtractBytes.value = computeAppExtractUsage()
            _partitionProgress.value = emptyList()
            _statusMessage.value = "Cleared app extracted/cache data."
            refreshStorageAndFiles()
        }
    }

    fun deleteExtractedFile(item: ExtractedFileItem) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { item.file.delete() }
            refreshStorageAndFiles()
        }
    }

    fun exportFileToSaveFolder(item: ExtractedFileItem) {
        val dest = _saveDestination.value
        viewModelScope.launch {
            _isRunning.value = true
            _progressText.value = "Saving ${item.name}..."
            runCatching {
                withContext(Dispatchers.IO) {
                    val fileName = item.file.name
                    when (dest) {
                        is SaveDestination.DirectFolder -> {
                            dest.dir.mkdirs()
                            val target = File(dest.dir, fileName)
                            if (target.absolutePath != item.file.absolutePath) {
                                FileInputStream(item.file).use { src ->
                                    FileOutputStream(target).use { dst -> src.copyTo(dst, 128 * 1024) }
                                }
                            }
                            target.absolutePath
                        }
                        is SaveDestination.SafFolder -> {
                            copyFileToSafTree(dest.treeUri, fileName, item.file)
                            "${dest.displayLabel}/$fileName"
                        }
                    }
                }
            }.onSuccess { outPath ->
                _statusMessage.value = "Saved -> $outPath"
                refreshStorageAndFiles()
            }.onFailure { err ->
                _statusMessage.value = "Error: ${err.message}"
            }
            _isRunning.value = false
            _progressText.value = null
        }
    }

    // ─── Inspect Selected File (Zero-Copy!) ───────────────────────────────────

    fun inspectUri(uri: Uri) {
        val (displayName, knownSize) = queryFileMeta(uri)
        val name = File(displayName ?: "selected_file").name
        _entryFilter.value = ""
        _statusMessage.value = null
        _partitionProgress.value = emptyList()

        // If it resolves cleanly to a readable local File, inspect directly as File
        resolveDirectReadableFile(uri)?.let { localFile ->
            inspectLocalFile(localFile)
            return
        }

        viewModelScope.launch {
            _isRunning.value = true
            _progressText.value = "Inspecting $name..."
            _progressFraction.value = 0f

            runCatching {
                withContext(Dispatchers.IO) {
                    val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                        ?: throw IllegalStateException("Cannot open selected file")
                    pfd.use {
                        FileInputStream(it.fileDescriptor).channel.use { channel ->
                            val fileSize = runCatching { channel.size() }.getOrDefault(-1L)
                            if (fileSize <= 0L) {
                                // Non-seekable stream (e.g. cloud provider): copy to temp and inspect
                                val tmp = File(context.cacheDir, "inspect_${System.currentTimeMillis()}_$name")
                                context.contentResolver.openInputStream(uri)?.use { src ->
                                    FileOutputStream(tmp).use { dst -> src.copyTo(dst, 128 * 1024) }
                                }
                                inspectLocalFileInternal(tmp)
                            } else {
                                inspectSeekableChannel(name, fileSize, uri = uri, file = null, channel = channel)
                            }
                        }
                    }
                }
            }.onSuccess { pending ->
                if (pending != null) {
                    applyPendingSource(pending)
                }
            }.onFailure { err ->
                Timber.e(err, "Inspection failed")
                _statusMessage.value = "Error: ${err.message}"
            }
            _isRunning.value = false
            _progressText.value = null
        }
    }

    fun inspectLocalFile(sourceFile: File) {
        if (!sourceFile.exists()) {
            _statusMessage.value = "Error: File not found (${sourceFile.name})"
            return
        }
        _entryFilter.value = ""
        _statusMessage.value = null
        _partitionProgress.value = emptyList()

        viewModelScope.launch {
            _isRunning.value = true
            _progressText.value = "Inspecting ${sourceFile.name}..."
            _progressFraction.value = 0f

            runCatching {
                withContext(Dispatchers.IO) {
                    inspectLocalFileInternal(sourceFile)
                }
            }.onSuccess { pending ->
                if (pending != null) {
                    applyPendingSource(pending)
                }
            }.onFailure { err ->
                Timber.e(err, "Local inspection failed")
                _statusMessage.value = "Error: ${err.message}"
            }
            _isRunning.value = false
            _progressText.value = null
        }
    }

    private fun inspectLocalFileInternal(file: File): PendingExtractSource? {
        val lower = file.name.lowercase()
        val magic = readMagicHeader(file)
        val isZip = lower.endsWith(".zip") || (magic.size >= 2 && magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte())
        val isGzip = lower.endsWith(".tgz") || lower.endsWith(".tar.gz") || (magic.size >= 2 && magic[0] == 0x1F.toByte() && magic[1] == 0x8B.toByte())
        val isPayload = lower == "payload.bin" || lower.endsWith(".bin") ||
            (magic.size >= 4 && magic[0] == 'C'.code.toByte() && magic[1] == 'r'.code.toByte() &&
                magic[2] == 'A'.code.toByte() && magic[3] == 'U'.code.toByte())

        return when {
            isPayload || isZip -> {
                RandomAccessFile(file, "r").use { raf ->
                    inspectSeekableChannel(file.name, file.length(), uri = null, file = file, channel = raf.channel)
                }
            }
            isGzip -> {
                PendingExtractSource.TgzSource(file.name, file = file, uri = null, sizeBytes = file.length())
            }
            lower.contains("super") && lower.endsWith(".img") -> {
                val parts = SuperImageUnpacker.inspectPartitions(file)
                if (parts.isNotEmpty()) {
                    PendingExtractSource.SuperFile(file.name, file, parts)
                } else {
                    // Sparse super.img — extract directly via standard flow
                    runDirectSuperUnpack(file)
                    null
                }
            }
            lower.endsWith(".img") && SparseImageConverter.isSparseImage(file) -> {
                runDirectSparseConvert(file)
                null
            }
            else -> throw IllegalArgumentException("Unsupported format: ${file.name}")
        }
    }

    private fun inspectSeekableChannel(
        name: String,
        fileSize: Long,
        uri: Uri?,
        file: File?,
        channel: java.nio.channels.FileChannel
    ): PendingExtractSource? {
        val header = ByteArray(4)
        val bb = java.nio.ByteBuffer.wrap(header)
        channel.read(bb, 0L)

        val isPayloadMagic = header[0] == 'C'.code.toByte() && header[1] == 'r'.code.toByte() &&
            header[2] == 'A'.code.toByte() && header[3] == 'U'.code.toByte()
        val isZipMagic = header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()
        val isGzipMagic = header[0] == 0x1F.toByte() && header[1] == 0x8B.toByte()

        return when {
            isPayloadMagic -> {
                val parts = PayloadBinExtractor.inspectPartitions(channel, 0L)
                if (file != null) PendingExtractSource.PayloadFile(name, file, parts)
                else PendingExtractSource.PayloadUri(name, uri!!, parts)
            }
            isZipMagic || name.lowercase().endsWith(".zip") -> {
                val entries = ZipChannelReader.listEntries(channel, fileSize)
                val payloadEntry = entries.firstOrNull {
                    !it.isDirectory &&
                        (it.name.equals("payload.bin", true) || it.name.lowercase().endsWith("/payload.bin")) &&
                        it.compressionMethod == 0
                }
                if (payloadEntry != null) {
                    val dataOffset = ZipChannelReader.resolveDataOffset(channel, payloadEntry)
                    val entryWithOffset = payloadEntry.copy(dataOffset = dataOffset)
                    val parts = PayloadBinExtractor.inspectPartitions(channel, dataOffset)
                    if (file != null) PendingExtractSource.PayloadZipFile(name, file, entryWithOffset, parts)
                    else PendingExtractSource.PayloadZipUri(name, uri!!, entryWithOffset, parts)
                } else {
                    if (file != null) PendingExtractSource.ZipFileSource(name, file, entries)
                    else PendingExtractSource.ZipUri(name, uri!!, entries)
                }
            }
            isGzipMagic || name.lowercase().endsWith(".tgz") || name.lowercase().endsWith(".tar.gz") -> {
                PendingExtractSource.TgzSource(name, file = file, uri = uri, sizeBytes = fileSize)
            }
            else -> throw IllegalArgumentException("Unsupported format: $name")
        }
    }

    private fun applyPendingSource(source: PendingExtractSource) {
        _pendingSource.value = source
        val defaults = when {
            source.isPayload -> {
                val essentials = source.entries
                    .filter { ESSENTIAL_PARTITIONS.contains(it.id.lowercase()) }
                    .map { it.id }
                    .toSet()
                essentials.ifEmpty { source.entries.take(5).map { it.id }.toSet() }
            }
            source is PendingExtractSource.TgzSource -> setOf("IMAGES_ONLY")
            else -> {
                val imgs = source.entries.filter { it.isImage }.map { it.id }.toSet()
                imgs.ifEmpty { source.entries.map { it.id }.toSet() }
            }
        }
        _selectedEntryIds.value = defaults
    }

    // ─── Selection Controls ───────────────────────────────────────────────────

    fun onEntryFilterChange(q: String) {
        _entryFilter.value = q
    }

    fun toggleEntrySelection(id: String) {
        val current = _selectedEntryIds.value
        val src = _pendingSource.value
        if (src is PendingExtractSource.TgzSource) {
            _selectedEntryIds.value = setOf(id)
            return
        }
        _selectedEntryIds.value = if (current.contains(id)) current - id else current + id
    }

    fun selectEssentialPreset() {
        val src = _pendingSource.value ?: return
        _selectedEntryIds.value = src.entries
            .filter { ESSENTIAL_PARTITIONS.contains(it.id.lowercase()) || it.isImage }
            .filter {
                if (src.isPayload) ESSENTIAL_PARTITIONS.contains(it.id.lowercase())
                else it.isImage
            }
            .map { it.id }
            .toSet()
    }

    fun selectAllEntries() {
        val src = _pendingSource.value ?: return
        _selectedEntryIds.value = src.entries.map { it.id }.toSet()
    }

    fun clearSelectedEntries() {
        _selectedEntryIds.value = emptySet()
    }

    fun dismissPendingSource() {
        _pendingSource.value = null
        _selectedEntryIds.value = emptySet()
    }

    // ─── Execute Selective Extraction to User's Chosen Folder ─────────────────

    fun startSelectedExtraction() {
        val src = _pendingSource.value ?: return
        val selected = _selectedEntryIds.value
        if (selected.isEmpty()) {
            _statusMessage.value = "Error: Select at least one file/image to extract."
            return
        }

        val totalSelectedBytes = if (src is PendingExtractSource.TgzSource) {
            src.sizeBytes
        } else {
            src.entries.filter { selected.contains(it.id) }.sumOf { it.sizeBytes }
        }
        checkFreeSpace(totalSelectedBytes)

        cancelled = false
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            _isRunning.value = true
            _statusMessage.value = null
            _partitionProgress.value = emptyList()
            _progressFraction.value = 0f
            _progressText.value = "Preparing extraction..."

            val dest = _saveDestination.value
            val useDirectDir = dest is SaveDestination.DirectFolder
            val stageDir = if (useDirectDir) {
                (dest as SaveDestination.DirectFolder).dir.apply { mkdirs() }
            } else {
                File(context.cacheDir, "saf_stage_${System.currentTimeMillis()}").apply { mkdirs() }
            }

            val onSafReady: ((String, File) -> Unit)? = if (dest is SaveDestination.SafFolder) {
                { outName, tmpFile ->
                    _progressText.value = "Saving $outName to chosen folder..."
                    copyFileToSafTree(dest.treeUri, outName, tmpFile)
                    tmpFile.delete()
                }
            } else null

            runCatching {
                withContext(Dispatchers.IO) {
                    when (src) {
                        is PendingExtractSource.PayloadFile -> {
                            PayloadBinExtractor.extractWithDetails(
                                payloadFile = src.file,
                                outputDir = stageDir,
                                selectedPartitions = selected,
                                isCancelled = { cancelled },
                                onOverallProgress = ::handlePayloadOverall,
                                onPartitionsUpdated = { _partitionProgress.value = it },
                                onPartitionFileReady = onSafReady
                            )
                        }
                        is PendingExtractSource.PayloadUri -> {
                            val pfd = context.contentResolver.openFileDescriptor(src.uri, "r")
                                ?: error("Cannot open payload.bin")
                            pfd.use {
                                FileInputStream(it.fileDescriptor).channel.use { ch ->
                                    PayloadBinExtractor.extractFromChannel(
                                        inChannel = ch,
                                        baseOffset = 0L,
                                        outputDir = stageDir,
                                        selectedPartitions = selected,
                                        isCancelled = { cancelled },
                                        onOverallProgress = ::handlePayloadOverall,
                                        onPartitionsUpdated = { _partitionProgress.value = it },
                                        onPartitionFileReady = onSafReady
                                    )
                                }
                            }
                        }
                        is PendingExtractSource.PayloadZipFile -> {
                            RandomAccessFile(src.zipFile, "r").use { raf ->
                                PayloadBinExtractor.extractFromChannel(
                                    inChannel = raf.channel,
                                    baseOffset = src.payloadEntry.dataOffset,
                                    outputDir = stageDir,
                                    selectedPartitions = selected,
                                    isCancelled = { cancelled },
                                    onOverallProgress = ::handlePayloadOverall,
                                    onPartitionsUpdated = { _partitionProgress.value = it },
                                    onPartitionFileReady = onSafReady
                                )
                            }
                        }
                        is PendingExtractSource.PayloadZipUri -> {
                            val pfd = context.contentResolver.openFileDescriptor(src.uri, "r")
                                ?: error("Cannot open ZIP file")
                            pfd.use {
                                FileInputStream(it.fileDescriptor).channel.use { ch ->
                                    PayloadBinExtractor.extractFromChannel(
                                        inChannel = ch,
                                        baseOffset = src.payloadEntry.dataOffset,
                                        outputDir = stageDir,
                                        selectedPartitions = selected,
                                        isCancelled = { cancelled },
                                        onOverallProgress = ::handlePayloadOverall,
                                        onPartitionsUpdated = { _partitionProgress.value = it },
                                        onPartitionFileReady = onSafReady
                                    )
                                }
                            }
                        }
                        is PendingExtractSource.ZipFileSource -> {
                            RandomAccessFile(src.file, "r").use { raf ->
                                extractSelectedZipFromChannel(
                                    channel = raf.channel,
                                    entries = src.zipEntries,
                                    selectedIds = selected,
                                    outputDir = stageDir,
                                    flattenImages = selected.size <= 10,
                                    onReady = onSafReady
                                )
                            }
                        }
                        is PendingExtractSource.ZipUri -> {
                            val pfd = context.contentResolver.openFileDescriptor(src.uri, "r")
                                ?: error("Cannot open ZIP file")
                            pfd.use {
                                FileInputStream(it.fileDescriptor).channel.use { ch ->
                                    extractSelectedZipFromChannel(
                                        channel = ch,
                                        entries = src.zipEntries,
                                        selectedIds = selected,
                                        outputDir = stageDir,
                                        flattenImages = selected.size <= 10,
                                        onReady = onSafReady
                                    )
                                }
                            }
                        }
                        is PendingExtractSource.SuperFile -> {
                            SuperImageUnpacker.unpack(
                                superImg = src.file,
                                outputDir = stageDir,
                                selectedPartitions = selected,
                                isCancelled = { cancelled },
                                onProgress = { msg, idx, tot ->
                                    _progressText.value = "$msg ($idx/$tot)"
                                    _progressFraction.value = idx.toFloat() / tot.coerceAtLeast(1)
                                },
                                onPartitionFileReady = onSafReady
                            )
                        }
                        is PendingExtractSource.TgzSource -> {
                            val onlyImages = selected.contains("IMAGES_ONLY")
                            val rawStream = if (src.file != null) {
                                FileInputStream(src.file)
                            } else {
                                context.contentResolver.openInputStream(src.uri!!)
                                    ?: error("Cannot open TGZ file")
                            }
                            rawStream.use { stream ->
                                ArchiveExtractor.extractTgzStream(
                                    rawStream = stream,
                                    approxTotalBytes = src.sizeBytes * 2L,
                                    outputDir = stageDir,
                                    onlyImages = onlyImages,
                                    isCancelled = { cancelled },
                                    onProgress = { name, done, total ->
                                        _progressText.value = "Extracting $name"
                                        _progressFraction.value = (done.toFloat() / total.coerceAtLeast(1L)).coerceIn(0f, 1f)
                                    },
                                    onFileReady = onSafReady
                                )
                            }
                        }
                    }
                }
            }.onSuccess {
                if (!useDirectDir) stageDir.deleteRecursively()
                val label = when (dest) {
                    is SaveDestination.DirectFolder -> dest.displayLabel
                    is SaveDestination.SafFolder -> dest.displayLabel
                }
                _statusMessage.value = "Completed! Saved to $label"
                _pendingSource.value = null
                refreshStorageAndFiles()
            }.onFailure { err ->
                if (!useDirectDir) stageDir.deleteRecursively()
                if (err !is InterruptedException) {
                    Timber.e(err, "Extraction failed")
                    _statusMessage.value = "Error: ${err.message ?: err.javaClass.simpleName}"
                }
                refreshStorageAndFiles()
            }

            _isRunning.value = false
            _progressText.value = null
        }
    }

    private fun extractSelectedZipFromChannel(
        channel: java.nio.channels.FileChannel,
        entries: List<ZipChannelEntry>,
        selectedIds: Set<String>,
        outputDir: File,
        flattenImages: Boolean,
        onReady: ((String, File) -> Unit)?
    ) {
        val chosen = entries.filter { !it.isDirectory && selectedIds.contains(it.name) }
        val totalBytes = chosen.sumOf { it.uncompressedSize.coerceAtLeast(0L) }.coerceAtLeast(1L)
        var doneBytes = 0L
        val buf = ByteArray(128 * 1024)

        for (entry in chosen) {
            if (cancelled) throw InterruptedException("Cancelled")
            val outName = if (flattenImages && entry.name.contains('/')) {
                File(entry.name).name
            } else {
                entry.name
            }
            val outFile = File(outputDir, outName)
            outFile.parentFile?.mkdirs()

            ZipChannelReader.openEntryStream(channel, entry).use { zin ->
                FileOutputStream(outFile).use { fos ->
                    while (true) {
                        if (cancelled) throw InterruptedException("Cancelled")
                        val n = zin.read(buf)
                        if (n == -1) break
                        fos.write(buf, 0, n)
                        doneBytes += n
                        _progressText.value = "Extracting ${outFile.name}"
                        _progressFraction.value = (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
                    }
                }
            }
            onReady?.invoke(outFile.name, outFile)
        }
    }

    private fun runDirectSuperUnpack(file: File) {
        viewModelScope.launch {
            _isRunning.value = true
            _progressText.value = "Unpacking ${file.name}..."
            val dest = _saveDestination.value
            val stageDir = if (dest is SaveDestination.DirectFolder) {
                dest.dir.apply { mkdirs() }
            } else {
                File(context.cacheDir, "saf_stage_${System.currentTimeMillis()}").apply { mkdirs() }
            }
            val onReady: ((String, File) -> Unit)? = if (dest is SaveDestination.SafFolder) {
                { name, f -> copyFileToSafTree(dest.treeUri, name, f); f.delete() }
            } else null

            runCatching {
                withContext(Dispatchers.IO) {
                    SuperImageUnpacker.unpack(
                        superImg = file,
                        outputDir = stageDir,
                        isCancelled = { cancelled },
                        onProgress = { msg, idx, tot ->
                            _progressText.value = "$msg ($idx/$tot)"
                            _progressFraction.value = idx.toFloat() / tot.coerceAtLeast(1)
                        },
                        onPartitionFileReady = onReady
                    )
                }
            }.onSuccess {
                _statusMessage.value = "Completed super.img unpack!"
                refreshStorageAndFiles()
            }.onFailure { err ->
                if (err !is InterruptedException) _statusMessage.value = "Error: ${err.message}"
            }
            if (dest is SaveDestination.SafFolder) stageDir.deleteRecursively()
            _isRunning.value = false
            _progressText.value = null
        }
    }

    private fun runDirectSparseConvert(file: File) {
        viewModelScope.launch {
            _isRunning.value = true
            _progressText.value = "Converting ${file.name}..."
            val dest = _saveDestination.value
            val outName = "${file.nameWithoutExtension}_raw.img"
            runCatching {
                withContext(Dispatchers.IO) {
                    val tmpOut = if (dest is SaveDestination.DirectFolder) {
                        dest.dir.mkdirs()
                        File(dest.dir, outName)
                    } else {
                        File(context.cacheDir, outName)
                    }
                    SparseImageConverter.convertToRaw(
                        sparseFile = file,
                        rawFile = tmpOut,
                        isCancelled = { cancelled },
                        onProgress = { done, total ->
                            _progressText.value = "Converting -> $outName"
                            _progressFraction.value = (done.toFloat() / total.coerceAtLeast(1L)).coerceIn(0f, 1f)
                        }
                    )
                    if (dest is SaveDestination.SafFolder) {
                        copyFileToSafTree(dest.treeUri, outName, tmpOut)
                        tmpOut.delete()
                    }
                }
            }.onSuccess {
                _statusMessage.value = "Completed -> $outName"
                refreshStorageAndFiles()
            }.onFailure { err ->
                if (err !is InterruptedException) _statusMessage.value = "Error: ${err.message}"
            }
            _isRunning.value = false
            _progressText.value = null
        }
    }

    private fun handlePayloadOverall(
        activeName: String,
        doneBytes: Long,
        totalBytes: Long,
        activeIdx: Int,
        totalCount: Int
    ) {
        val pct = if (totalBytes > 0L) ((doneBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
        _progressText.value = "Extracting $activeName ($activeIdx/$totalCount) • $pct%"
        _progressFraction.value = (doneBytes.toFloat() / totalBytes.coerceAtLeast(1L)).coerceIn(0f, 1f)
    }

    fun cancelExtraction() {
        cancelled = true
        activeJob?.cancel()
        _isRunning.value = false
        _progressText.value = null
        _statusMessage.value = "Extraction cancelled"
        refreshStorageAndFiles()
    }

    fun scanExtractedFolder(dir: File) {
        viewModelScope.launch(Dispatchers.IO) {
            _currentOutputDir.value = dir
            val items = dir.walkTopDown()
                .filter { it.isFile && !it.name.startsWith(".tmp_") }
                .map { file ->
                    ExtractedFileItem(
                        file = file,
                        name = file.relativeTo(dir).path,
                        sizeBytes = file.length(),
                        detectedType = detectFileType(file)
                    )
                }
                .sortedBy { it.name }
                .toList()
            _extractedFiles.value = items
        }
    }

    // ─── Storage & SAF Helpers ────────────────────────────────────────────────

    private fun resolveDefaultSaveDestination(): SaveDestination {
        val savedUriStr = prefs.getString(KEY_SAVE_TREE_URI, null)
        if (!savedUriStr.isNullOrBlank()) {
            return destinationFromTreeUri(Uri.parse(savedUriStr))
        }
        val publicDl = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "MiToolkit_Extracted"
        )
        if (runCatching { publicDl.mkdirs(); publicDl.canWrite() }.getOrDefault(false)) {
            return SaveDestination.DirectFolder(publicDl, "Download/MiToolkit_Extracted")
        }
        return SaveDestination.DirectFolder(extractedRootDir, "App Data (Tap to change folder)")
    }

    private fun destinationFromTreeUri(treeUri: Uri): SaveDestination {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (docId != null && docId.startsWith("primary:")) {
            val rel = docId.removePrefix("primary:").trimStart('/')
            val direct = File(Environment.getExternalStorageDirectory(), rel)
            if (runCatching { direct.mkdirs(); direct.canWrite() }.getOrDefault(false)) {
                return SaveDestination.DirectFolder(direct, "Internal/$rel")
            }
            return SaveDestination.SafFolder(treeUri, "Internal/$rel")
        }
        return SaveDestination.SafFolder(treeUri, docId ?: "Custom Folder")
    }

    private fun resolveDirectReadableFile(uri: Uri): File? {
        if (uri.scheme == "file") {
            return uri.path?.let(::File)?.takeIf { it.exists() && it.canRead() }
        }
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        if (docId.startsWith("primary:")) {
            val rel = docId.removePrefix("primary:").trimStart('/')
            val f = File(Environment.getExternalStorageDirectory(), rel)
            if (f.exists() && f.isFile && f.canRead()) return f
        }
        return null
    }

    private fun copyFileToSafTree(treeUri: Uri, fileName: String, sourceFile: File) {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val createdUri = DocumentsContract.createDocument(
            context.contentResolver,
            parentDocUri,
            "application/octet-stream",
            fileName
        ) ?: throw IllegalStateException("Cannot create $fileName in selected folder")

        context.contentResolver.openOutputStream(createdUri)?.use { out ->
            FileInputStream(sourceFile).use { src ->
                src.copyTo(out, 128 * 1024)
            }
        } ?: throw IllegalStateException("Cannot write $fileName to selected folder")
    }

    private fun computeAppExtractUsage(): Long {
        fun dirSize(f: File): Long =
            if (!f.exists()) 0L
            else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return dirSize(extractedRootDir) + dirSize(context.cacheDir)
    }

    private fun checkFreeSpace(neededBytes: Long) {
        val checkDir = when (val d = _saveDestination.value) {
            is SaveDestination.DirectFolder -> d.dir
            is SaveDestination.SafFolder -> context.cacheDir
        }
        val avail = ArchiveExtractor.getAvailableBytes(checkDir)
        if (neededBytes > 0L && avail < neededBytes) {
            val needGb = "%.2f GB".format(neededBytes / (1024.0 * 1024 * 1024))
            val availGb = "%.2f GB".format(avail / (1024.0 * 1024 * 1024))
            _freeSpaceWarning.value = "Low storage warning: selected files need $needGb, available $availGb."
        } else {
            _freeSpaceWarning.value = null
        }
    }

    private fun detectFileType(file: File): String {
        val lower = file.name.lowercase()
        return when {
            lower.endsWith(".bat") || lower.endsWith(".sh") -> "Flash Script"
            lower == "payload.bin" -> "OTA Payload"
            lower.endsWith(".img") && SparseImageConverter.isSparseImage(file) -> "Sparse IMG"
            lower.endsWith(".img") -> "Raw IMG"
            lower.endsWith(".apk") -> "APK"
            else -> "File"
        }
    }

    private fun readMagicHeader(file: File): ByteArray = runCatching {
        val buf = ByteArray(4)
        FileInputStream(file).use { fis ->
            val n = fis.read(buf)
            if (n > 0) buf.copyOf(n) else ByteArray(0)
        }
    }.getOrDefault(ByteArray(0))

    private fun queryFileMeta(uri: Uri): Pair<String?, Long> {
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
}
