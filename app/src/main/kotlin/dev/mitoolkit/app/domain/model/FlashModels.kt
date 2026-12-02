package dev.mitoolkit.app.domain.model

import java.io.File

enum class RomFlasherCategory(val label: String, val subtitle: String) {
    STOCK("Stock ROM Flasher", "Official Xiaomi Fastboot ROMs (flash_all / save data / lock)"),
    HYBRID("Hybrid ROM Flasher", "Xiaomi.eu & custom Hybrid Fastboot/Fastbootd ROMs")
}

enum class FlashMode(val label: String, val scriptNames: List<String>) {
    SAVE_USER_DATA(
        "Save user data",
        listOf(
            "flash_all_except_storage.bat",
            "flash_all_except_storage.sh",
            "flash_all_except_data_storage.bat",
            "flash_all_except_data_storage.sh"
        )
    ),
    CLEAN_ALL(
        "Clean all",
        listOf("flash_all.bat", "flash_all.sh")
    ),
    CLEAN_ALL_AND_LOCK(
        "Clean all & lock",
        listOf("flash_all_lock.bat", "flash_all_lock.sh")
    )
}

/**
 * Represents a concrete flash script or auto-detected flash option actually present inside
 * the selected ROM directory.
 */
data class DetectedFlashOption(
    val id: String,
    val label: String,
    val scriptFile: File?,
    val modeHint: FlashMode,
    val isDataWipe: Boolean = false,
    val isLockBootloader: Boolean = false
)

enum class FlashStepAction {
    FLASH,
    ERASE,
    SET_ACTIVE,
    OEM,
    REBOOT,
    RAW_FASTBOOT
}

enum class FlashStepStatus {
    PENDING,
    RUNNING,
    SUCCESS,
    FAILED,
    SKIPPED
}

data class FlashStep(
    val index: Int,
    val rawCommand: String,
    val action: FlashStepAction,
    val partition: String? = null,
    val imageFile: File? = null,
    val waitReconnect: Boolean = false,
    val status: FlashStepStatus = FlashStepStatus.PENDING,
    val message: String? = null
)

enum class CheckStatus { PASS, WARN, FAIL }

data class PreflightCheckItem(
    val title: String,
    val status: CheckStatus,
    val detail: String
)

data class ParsedRomPlan(
    val romDir: File,
    val detectedCodename: String?,
    val scriptUsed: String?,
    val hasPayloadBin: Boolean = false,
    val steps: List<FlashStep>
)
