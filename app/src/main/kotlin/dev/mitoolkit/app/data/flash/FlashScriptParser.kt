package dev.mitoolkit.app.data.flash

import dev.mitoolkit.app.domain.model.DetectedFlashOption
import dev.mitoolkit.app.domain.model.FlashMode
import dev.mitoolkit.app.domain.model.FlashStep
import dev.mitoolkit.app.domain.model.FlashStepAction
import dev.mitoolkit.app.domain.model.ParsedRomPlan
import dev.mitoolkit.app.domain.model.RomFlasherCategory
import java.io.File

/**
 * Parses Xiaomi Stock & Hybrid (Xiaomi.eu / HyperOS custom) fastboot ROM folders & BAT/SH scripts
 * into ordered [FlashStep] plans.
 */
object FlashScriptParser {

    private val HYBRID_UPDATE_SCRIPTS = listOf(
        "windows_fastboot_update_rom.bat",
        "linux_fastboot_update_rom.sh",
        "macos_fastboot_update_rom.sh",
        "update_rom.bat",
        "update_rom.sh",
        "flash_all_except_storage.bat",
        "flash_all_except_storage.sh",
        "flash_all_except_data_storage.bat",
        "flash_all_except_data_storage.sh"
    )

    private val HYBRID_CLEAN_SCRIPTS = listOf(
        "windows_fastboot_first_install_with_data_format.bat",
        "linux_fastboot_first_install_with_data_format.sh",
        "macos_fastboot_first_install_with_data_format.sh",
        "first_install.bat",
        "first_install.sh",
        "flash_all.bat",
        "flash_all.sh"
    )

    private val BOOTLOADER_PRIORITY = listOf(
        "xbl", "xbl_config", "abl", "aop", "tz", "hyp", "devcfg", "keymaster",
        "qupfw", "uefisecapp", "featenabler", "imagefv", "shrm", "cpucp",
        "dsp", "modem", "bluetooth", "preloader", "lk", "tee", "scp", "sspm",
        "spmfw", "mcupm", "gz", "cam_vpu", "dpm", "pi_img",
        "boot", "init_boot", "vendor_boot", "dtbo", "vbmeta", "vbmeta_system", "vbmeta_vendor"
    )

    private val DYNAMIC_PARTITIONS = setOf(
        "system", "system_ext", "vendor", "product", "odm", "mi_ext", "my_stock", "super"
    )

    /**
     * Scans [romDir] and returns ONLY the flash options whose scripts (or image layout) actually exist.
     */
    fun detectAvailableOptions(romDir: File, category: RomFlasherCategory): List<DetectedFlashOption> {
        val effectiveDir = resolveEffectiveRomDir(romDir)
        if (!effectiveDir.exists() || !effectiveDir.isDirectory) return emptyList()

        val options = mutableListOf<DetectedFlashOption>()
        val usedFiles = mutableSetOf<String>()

        if (category == RomFlasherCategory.STOCK) {
            for (mode in FlashMode.entries) {
                val script = mode.scriptNames
                    .map { File(effectiveDir, it) }
                    .firstOrNull { it.exists() && it.isFile }
                if (script != null) {
                    usedFiles.add(script.name.lowercase())
                    options.add(
                        DetectedFlashOption(
                            id = mode.name,
                            label = mode.label,
                            scriptFile = script,
                            modeHint = mode,
                            isDataWipe = mode != FlashMode.SAVE_USER_DATA,
                            isLockBootloader = mode == FlashMode.CLEAN_ALL_AND_LOCK
                        )
                    )
                }
            }
            return options
        }

        // ── HYBRID ROM scripts ────────────────────────────────────────────────
        val updateScript = findFirstScript(effectiveDir, HYBRID_UPDATE_SCRIPTS)
            ?: findMatchingScript(effectiveDir) { n ->
                (n.contains("update") || n.contains("except")) && isFastbootScriptFile(effectiveDir, n)
            }
        if (updateScript != null) {
            usedFiles.add(updateScript.name.lowercase())
            options.add(
                DetectedFlashOption(
                    id = "hybrid_update",
                    label = "Update ROM (Keep Data)",
                    scriptFile = updateScript,
                    modeHint = FlashMode.SAVE_USER_DATA,
                    isDataWipe = false,
                    isLockBootloader = false
                )
            )
        }

        val cleanScript = findFirstScript(effectiveDir, HYBRID_CLEAN_SCRIPTS)
            ?: findMatchingScript(effectiveDir) { n ->
                (n.contains("first_install") || n.contains("format") || n == "flash_all.bat" || n == "flash_all.sh") &&
                    !n.contains("lock") &&
                    isFastbootScriptFile(effectiveDir, n)
            }
        if (cleanScript != null) {
            usedFiles.add(cleanScript.name.lowercase())
            options.add(
                DetectedFlashOption(
                    id = "hybrid_clean",
                    label = "First Install (Format Data)",
                    scriptFile = cleanScript,
                    modeHint = FlashMode.CLEAN_ALL,
                    isDataWipe = true,
                    isLockBootloader = false
                )
            )
        }

        val lockScript = findFirstScript(effectiveDir, FlashMode.CLEAN_ALL_AND_LOCK.scriptNames)
        if (lockScript != null) {
            usedFiles.add(lockScript.name.lowercase())
            options.add(
                DetectedFlashOption(
                    id = "hybrid_lock",
                    label = "Clean all & lock",
                    scriptFile = lockScript,
                    modeHint = FlashMode.CLEAN_ALL_AND_LOCK,
                    isDataWipe = true,
                    isLockBootloader = true
                )
            )
        }

        // Discover any additional custom .bat / .sh fastboot scripts in Hybrid ROMs
        effectiveDir.listFiles()
            ?.filter {
                it.isFile &&
                    (it.extension.equals("bat", true) || it.extension.equals("sh", true)) &&
                    !usedFiles.contains(it.name.lowercase()) &&
                    !it.name.lowercase().startsWith("macos_") &&
                    runCatching { it.readText().contains("fastboot", ignoreCase = true) }.getOrDefault(false)
            }
            ?.sortedBy { it.name }
            ?.forEach { extra ->
                val lower = extra.name.lowercase()
                val wipes = lower.contains("format") || lower.contains("clean") || lower.contains("wipe")
                val locks = lower.contains("lock")
                options.add(
                    DetectedFlashOption(
                        id = "script_${extra.name}",
                        label = extra.nameWithoutExtension.replace('_', ' '),
                        scriptFile = extra,
                        modeHint = when {
                            locks -> FlashMode.CLEAN_ALL_AND_LOCK
                            wipes -> FlashMode.CLEAN_ALL
                            else -> FlashMode.SAVE_USER_DATA
                        },
                        isDataWipe = wipes,
                        isLockBootloader = locks
                    )
                )
            }

        // If no script exists, check if images/ folder has flashable images
        val imagesDir = File(effectiveDir, "images").takeIf { it.isDirectory } ?: effectiveDir
        val hasImgs = imagesDir.listFiles()?.any { isFlashableImage(it) } == true
        if (options.isEmpty() && hasImgs) {
            options.add(
                DetectedFlashOption(
                    id = "hybrid_auto_update",
                    label = "Auto-Flash Images (Keep Data)",
                    scriptFile = null,
                    modeHint = FlashMode.SAVE_USER_DATA,
                    isDataWipe = false
                )
            )
            options.add(
                DetectedFlashOption(
                    id = "hybrid_auto_clean",
                    label = "Auto-Flash Images (Format Data)",
                    scriptFile = null,
                    modeHint = FlashMode.CLEAN_ALL,
                    isDataWipe = true
                )
            )
        }

        return options
    }

    fun hasPayloadBin(romDir: File): Boolean {
        val effectiveDir = resolveEffectiveRomDir(romDir)
        return File(effectiveDir, "payload.bin").exists()
    }

    fun parseRomDirectory(romDir: File, mode: FlashMode): ParsedRomPlan {
        val effectiveDir = resolveEffectiveRomDir(romDir)
        val scriptFile = mode.scriptNames
            .map { File(effectiveDir, it) }
            .firstOrNull { it.exists() && it.isFile }
        val option = DetectedFlashOption(
            id = mode.name,
            label = mode.label,
            scriptFile = scriptFile,
            modeHint = mode,
            isDataWipe = mode != FlashMode.SAVE_USER_DATA,
            isLockBootloader = mode == FlashMode.CLEAN_ALL_AND_LOCK
        )
        return parseRomOption(effectiveDir, option, RomFlasherCategory.STOCK)
    }

    fun parseRomOption(
        romDir: File,
        option: DetectedFlashOption?,
        category: RomFlasherCategory
    ): ParsedRomPlan {
        val effectiveDir = resolveEffectiveRomDir(romDir)
        val imagesDir = File(effectiveDir, "images").takeIf { it.isDirectory } ?: effectiveDir
        val hasPayload = File(effectiveDir, "payload.bin").exists()

        val scriptFile = option?.scriptFile?.takeIf { it.exists() && it.isFile }
        if (scriptFile != null) {
            return parseScript(effectiveDir, imagesDir, scriptFile, hasPayload)
        }

        if (option != null && !hasPayload) {
            val autoSteps = buildAutoMappedSteps(imagesDir, option.isDataWipe)
            return ParsedRomPlan(
                romDir = effectiveDir,
                detectedCodename = inferCodenameFromDirName(effectiveDir.name),
                scriptUsed = "Auto-mapped images/",
                hasPayloadBin = false,
                steps = autoSteps
            )
        }

        return ParsedRomPlan(
            romDir = effectiveDir,
            detectedCodename = inferCodenameFromDirName(effectiveDir.name),
            scriptUsed = null,
            hasPayloadBin = hasPayload,
            steps = emptyList()
        )
    }

    private fun buildAutoMappedSteps(imagesDir: File, wipeData: Boolean): List<FlashStep> {
        val imgs = imagesDir.listFiles()
            ?.filter { isFlashableImage(it) }
            ?.sortedWith(
                compareBy<File> { file ->
                    val part = partitionNameFromImage(file)
                    val pIdx = BOOTLOADER_PRIORITY.indexOf(part)
                    when {
                        pIdx >= 0 -> pIdx
                        part == "super" -> 500
                        DYNAMIC_PARTITIONS.contains(part) -> 400
                        else -> 200
                    }
                }.thenBy { it.name }
            ) ?: emptyList()

        val steps = mutableListOf<FlashStep>()
        var enteredFastbootd = false
        for (file in imgs) {
            val part = partitionNameFromImage(file)
            if (!enteredFastbootd && (DYNAMIC_PARTITIONS.contains(part) && part != "super")) {
                steps.add(
                    FlashStep(
                        index = steps.size,
                        rawCommand = "fastboot reboot fastboot",
                        action = FlashStepAction.RAW_FASTBOOT,
                        partition = "reboot fastboot",
                        waitReconnect = true
                    )
                )
                enteredFastbootd = true
            }
            steps.add(
                FlashStep(
                    index = steps.size,
                    rawCommand = "fastboot flash $part ${file.name}",
                    action = FlashStepAction.FLASH,
                    partition = part,
                    imageFile = file
                )
            )
        }
        if (wipeData && steps.isNotEmpty()) {
            steps.add(
                FlashStep(
                    index = steps.size,
                    rawCommand = "fastboot erase userdata",
                    action = FlashStepAction.ERASE,
                    partition = "userdata"
                )
            )
            steps.add(
                FlashStep(
                    index = steps.size,
                    rawCommand = "fastboot erase metadata",
                    action = FlashStepAction.ERASE,
                    partition = "metadata"
                )
            )
        }
        return steps
    }

    private fun parseScript(
        romDir: File,
        imagesDir: File,
        scriptFile: File,
        hasPayload: Boolean
    ): ParsedRomPlan {
        val lines = readLinesSafely(scriptFile)
        var detectedCodename: String? = null
        val steps = mutableListOf<FlashStep>()

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("::") ||
                line.startsWith("rem ", ignoreCase = true) ||
                line.startsWith("echo", ignoreCase = true) ||
                line.startsWith("@echo", ignoreCase = true)
            ) {
                continue
            }

            if (detectedCodename == null) {
                detectedCodename = extractCodenameFromLine(line)
            }

            if (!line.contains("fastboot", ignoreCase = true)) continue

            val cleaned = line
                .substringBefore("||")
                .substringBefore("&&")
                .substringBefore("2>")
                .replace("%*", "")
                .replace("\$*", "")
                .replace("`dirname \$0`/", "")
                .replace("\$(dirname \$0)/", "")
                .replace("%~dp0", "")
                .replace("\"", "")
                .replace("\\", "/")
                .trim()

            val tokens = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
            val fbIdx = tokens.indexOfFirst {
                it.endsWith("fastboot", ignoreCase = true) || it.endsWith("fastboot.exe", ignoreCase = true)
            }
            if (fbIdx == -1 || fbIdx + 1 >= tokens.size) continue

            // Strip leading global flags like -s <serial>, --slot=all, --disable-verity, etc.
            val args = stripFastbootFlags(tokens.drop(fbIdx + 1))
            if (args.isEmpty()) continue

            val cmd = args[0].lowercase()
            when {
                cmd == "-w" -> {
                    steps.add(
                        FlashStep(
                            index = steps.size,
                            rawCommand = "fastboot erase userdata",
                            action = FlashStepAction.ERASE,
                            partition = "userdata"
                        )
                    )
                    steps.add(
                        FlashStep(
                            index = steps.size,
                            rawCommand = "fastboot erase metadata",
                            action = FlashStepAction.ERASE,
                            partition = "metadata"
                        )
                    )
                }
                (cmd == "flash" || cmd.startsWith("flash:")) && args.size >= 3 -> {
                    val partition = args[1]
                    val imgRelPath = args[2]
                    val resolvedFile = resolveImageFile(romDir, imagesDir, imgRelPath)
                    steps.add(
                        FlashStep(
                            index = steps.size,
                            rawCommand = "fastboot flash $partition ${resolvedFile?.name ?: imgRelPath}",
                            action = FlashStepAction.FLASH,
                            partition = partition,
                            imageFile = resolvedFile
                        )
                    )
                }
                cmd == "erase" && args.size >= 2 -> {
                    steps.add(
                        FlashStep(
                            index = steps.size,
                            rawCommand = "fastboot erase ${args[1]}",
                            action = FlashStepAction.ERASE,
                            partition = args[1]
                        )
                    )
                }
                cmd == "set_active" && args.size >= 2 -> {
                    steps.add(
                        FlashStep(
                            index = steps.size,
                            rawCommand = "fastboot set_active ${args[1]}",
                            action = FlashStepAction.SET_ACTIVE,
                            partition = args[1]
                        )
                    )
                }
                cmd == "oem" && args.size >= 2 -> {
                    val oemArg = args.drop(1).joinToString(" ")
                    steps.add(
                        FlashStep(
                            index = steps.size,
                            rawCommand = "fastboot oem $oemArg",
                            action = FlashStepAction.OEM,
                            partition = oemArg
                        )
                    )
                }
                cmd == "reboot" || cmd.startsWith("reboot-") -> {
                    val sub = if (cmd.startsWith("reboot-")) cmd else args.drop(1).joinToString(" ").lowercase()
                    if (sub.contains("fastboot") || sub.contains("bootloader") || sub.contains("recovery")) {
                        val cmdStr = if (sub.startsWith("reboot")) sub else "reboot $sub"
                        steps.add(
                            FlashStep(
                                index = steps.size,
                                rawCommand = "fastboot $cmdStr",
                                action = FlashStepAction.RAW_FASTBOOT,
                                partition = cmdStr,
                                waitReconnect = true
                            )
                        )
                    } else {
                        steps.add(
                            FlashStep(
                                index = steps.size,
                                rawCommand = "fastboot reboot",
                                action = FlashStepAction.REBOOT
                            )
                        )
                    }
                }
                cmd == "delete-logical-partition" ||
                    cmd == "create-logical-partition" ||
                    cmd == "resize-logical-partition" ||
                    cmd == "update-super" -> {
                    val raw = args.joinToString(" ")
                    steps.add(
                        FlashStep(
                            index = steps.size,
                            rawCommand = "fastboot $raw",
                            action = FlashStepAction.RAW_FASTBOOT,
                            partition = raw
                        )
                    )
                }
            }
        }

        if (detectedCodename == null) {
            detectedCodename = scanSiblingFilesForCodename(romDir)
                ?: inferCodenameFromDirName(romDir.name)
        }

        return ParsedRomPlan(
            romDir = romDir,
            detectedCodename = detectedCodename,
            scriptUsed = scriptFile.name,
            hasPayloadBin = hasPayload,
            steps = steps
        )
    }

    private fun stripFastbootFlags(rawArgs: List<String>): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < rawArgs.size) {
            val tok = rawArgs[i]
            when {
                tok == "-w" -> {
                    out.add(tok)
                    i++
                }
                tok == "-s" || tok == "-S" || tok == "--slot" -> {
                    i += 2
                }
                tok.startsWith("--") || (tok.startsWith("-") && tok.length == 2) -> {
                    i++
                }
                else -> {
                    out.addAll(rawArgs.subList(i, rawArgs.size))
                    break
                }
            }
        }
        return out
    }

    fun resolveEffectiveRomDir(dir: File): File {
        if (looksLikeRomRoot(dir)) return dir
        val sub1 = dir.listFiles()?.firstOrNull { it.isDirectory && looksLikeRomRoot(it) }
        if (sub1 != null) return sub1
        // Handle double-nested folders sometimes created on unzip
        dir.listFiles()?.filter { it.isDirectory }?.forEach { child ->
            val sub2 = child.listFiles()?.firstOrNull { it.isDirectory && looksLikeRomRoot(it) }
            if (sub2 != null) return sub2
        }
        return dir
    }

    private fun looksLikeRomRoot(dir: File): Boolean {
        val files = dir.listFiles() ?: return false
        return files.any {
            (it.isFile && (it.extension.equals("bat", true) || it.extension.equals("sh", true) || it.name.equals("payload.bin", true))) ||
                (it.isDirectory && it.name.equals("images", true))
        }
    }

    private fun findFirstScript(dir: File, names: List<String>): File? =
        names.map { File(dir, it) }.firstOrNull { it.exists() && it.isFile }

    private fun findMatchingScript(dir: File, predicate: (String) -> Boolean): File? =
        dir.listFiles()
            ?.filter { it.isFile && (it.extension.equals("bat", true) || it.extension.equals("sh", true)) }
            ?.sortedBy { if (it.extension.equals("sh", true)) 0 else 1 }
            ?.firstOrNull { predicate(it.name.lowercase()) }

    private fun isFastbootScriptFile(dir: File, name: String): Boolean {
        val f = File(dir, name)
        return f.isFile && runCatching { f.readText().contains("fastboot", ignoreCase = true) }.getOrDefault(false)
    }

    private fun isFlashableImage(file: File): Boolean {
        if (!file.isFile) return false
        val lower = file.name.lowercase()
        return lower.endsWith(".img") || lower.endsWith(".img.zst") ||
            lower.endsWith(".bin") || lower.endsWith(".elf") || lower.endsWith(".mbn")
    }

    private fun partitionNameFromImage(file: File): String {
        val lower = file.name.lowercase()
        return if (lower.endsWith(".img.zst")) lower.removeSuffix(".img.zst")
        else file.nameWithoutExtension.lowercase()
    }

    private fun resolveImageFile(romDir: File, imagesDir: File, relPath: String): File? {
        val cleanRel = relPath.trimStart('.', '/')
        val candidates = listOf(
            File(romDir, cleanRel),
            File(imagesDir, cleanRel.substringAfterLast('/')),
            File(romDir, cleanRel.substringAfterLast('/')),
            File(imagesDir, "${cleanRel.substringAfterLast('/')}.zst")
        )
        return candidates.firstOrNull { it.exists() && it.isFile }
    }

    private fun readLinesSafely(file: File): List<String> = runCatching {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE)
        java.io.BufferedReader(java.io.InputStreamReader(file.inputStream(), decoder)).use { it.readLines() }
    }.getOrDefault(emptyList())

    private fun extractCodenameFromLine(line: String): String? {
        val productRegex = Regex("""product:(?:\\s\*|[\s*.])*([a-zA-Z0-9_]{3,24})""", RegexOption.IGNORE_CASE)
        val deviceRegex = Regex("""(?:CURRENT_DEVICE|TARGET_DEVICE|DEVICE_NAME|PRODUCT)["']?\s*(?:==|=|!=)\s*["']?([a-zA-Z0-9_]{3,24})""", RegexOption.IGNORE_CASE)
        val raw = productRegex.find(line)?.groupValues?.getOrNull(1)
            ?: deviceRegex.find(line)?.groupValues?.getOrNull(1)
            ?: return null
        val lower = raw.lowercase()
        if (lower in setOf("unknown", "null", "true", "false", "product", "device", "error", "fastboot")) return null
        return raw
    }

    private fun scanSiblingFilesForCodename(romDir: File): String? {
        val candidates = romDir.listFiles()
            ?.filter {
                it.isFile && (it.extension.equals("sh", true) || it.extension.equals("bat", true) || it.name.equals("misc.txt", true))
            }
            ?.sortedBy { if (it.extension.equals("sh", true)) 0 else 1 }
            ?: return null
        for (file in candidates) {
            val lines = readLinesSafely(file)
            for (rawLine in lines) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("::") || line.startsWith("rem ", ignoreCase = true)) continue
                extractCodenameFromLine(line)?.let { return it }
            }
        }
        return null
    }

    private fun inferCodenameFromDirName(name: String): String? {
        val cleaned = name.lowercase()
            .removePrefix("xiaomi.eu_")
            .removePrefix("hyperos_")
            .removePrefix("miui_")
        val token = cleaned.substringBefore("_global").substringBefore("_images").substringBefore("_")
        return token.takeIf { it.length in 3..16 && it.all { c -> c.isLetterOrDigit() } }
    }
}
