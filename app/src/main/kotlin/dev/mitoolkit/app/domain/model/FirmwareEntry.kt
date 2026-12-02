package dev.mitoolkit.app.domain.model

enum class FirmwareType(val label: String) {
    FASTBOOT("Fastboot"),
    RECOVERY("Recovery")
}

enum class FirmwareRegion(val label: String, val code: String) {
    ALL("All Regions", ""),
    GLOBAL("Global", "MI"),
    INDIA("India", "IN"),
    EEA("EEA (Europe)", "EU"),
    CHINA("China", "CN"),
    INDONESIA("Indonesia", "ID"),
    RUSSIA("Russia", "RU"),
    TAIWAN("Taiwan", "TW"),
    TURKEY("Turkey", "TR")
}

data class FirmwareEntry(
    val id: String,
    val deviceName: String,
    val codename: String,
    val version: String,
    val androidVersion: String,
    val type: FirmwareType,
    val region: FirmwareRegion,
    val sizeBytes: Long,
    val sizeLabel: String,
    val hash: String?,
    val releaseDate: String,
    val downloadUrl: String,
    val sourceName: String,
    val isRecommended: Boolean = false,
    val regionLabel: String? = null
)
