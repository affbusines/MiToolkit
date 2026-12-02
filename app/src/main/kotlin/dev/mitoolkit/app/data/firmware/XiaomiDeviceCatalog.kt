package dev.mitoolkit.app.data.firmware

/**
 * Local offline fallback catalog + multi-token search helper for Xiaomi / Redmi / POCO devices.
 * Live suggestions are also built dynamically from XiaomiFirmwareUpdater's tracker.
 */
data class XiaomiDeviceModel(
    val codename: String,
    val marketingName: String,
    val modelNumbers: List<String> = emptyList()
)

object XiaomiDeviceCatalog {
    val devices = listOf(
        // Xiaomi flagship & T series
        XiaomiDeviceModel("houji", "Xiaomi 14", listOf("23127PN0CG", "23127PN0CC")),
        XiaomiDeviceModel("shennong", "Xiaomi 14 Pro", listOf("23116PN5BC")),
        XiaomiDeviceModel("aurora", "Xiaomi 14 Ultra", listOf("24030PN60G")),
        XiaomiDeviceModel("dada", "Xiaomi 15", listOf("24129PN74G", "24129PN74C")),
        XiaomiDeviceModel("haotian", "Xiaomi 15 Pro", listOf("24101PNB7C")),
        XiaomiDeviceModel("xuanyuan", "Xiaomi 15 Ultra", listOf("25010PN30G")),
        XiaomiDeviceModel("degas", "Xiaomi 14T", listOf("2406APNFAG")),
        XiaomiDeviceModel("rothko", "Xiaomi 14T Pro / Redmi K70 Ultra", listOf("2407FPN8EG")),
        XiaomiDeviceModel("fuxi", "Xiaomi 13", listOf("2211133G", "2211133C")),
        XiaomiDeviceModel("nuwa", "Xiaomi 13 Pro", listOf("2210132G")),
        XiaomiDeviceModel("ishtar", "Xiaomi 13 Ultra", listOf("2304FPN6DG")),
        XiaomiDeviceModel("aristotle", "Xiaomi 13T", listOf("2306EPN60G")),
        XiaomiDeviceModel("corot", "Xiaomi 13T Pro", listOf("23078PND5G")),
        XiaomiDeviceModel("cupid", "Xiaomi 12", listOf("2201123G")),
        XiaomiDeviceModel("zeus", "Xiaomi 12 Pro", listOf("2201122G")),
        XiaomiDeviceModel("diting", "Xiaomi 12T Pro", listOf("22081212UG")),
        XiaomiDeviceModel("lisa", "Xiaomi 11 Lite 5G NE", listOf("2109119DG")),

        // Redmi Note 15 / 14 / 13 / 12 / 11 / 10 series
        XiaomiDeviceModel("kunzite", "Redmi Note 15 5G / POCO M8 5G", listOf("kunzite")),
        XiaomiDeviceModel("amethyst", "Redmi Note 14 Pro+ 5G", listOf("24115RA8EG")),
        XiaomiDeviceModel("malachite", "Redmi Note 14 Pro 5G / POCO X7", listOf("24090RA29G")),
        XiaomiDeviceModel("beryl", "Redmi Note 14 5G / POCO M7 Pro 5G", listOf("24094RAD4G")),
        XiaomiDeviceModel("tanzanite", "Redmi Note 14 4G", listOf("24117RN76G")),
        XiaomiDeviceModel("garnet", "Redmi Note 13 Pro 5G / POCO X6", listOf("2312DRA50G", "23122PCD1G")),
        XiaomiDeviceModel("zircon", "Redmi Note 13 Pro+ 5G", listOf("23090RA98G")),
        XiaomiDeviceModel("sapphire", "Redmi Note 13 4G", listOf("23129RAA4G")),
        XiaomiDeviceModel("ruby", "Redmi Note 12 Pro / Pro+ 5G", listOf("22101316G")),
        XiaomiDeviceModel("tapas", "Redmi Note 12 4G", listOf("23021RAAEG")),
        XiaomiDeviceModel("spes", "Redmi Note 11", listOf("2201117TG")),
        XiaomiDeviceModel("sweet", "Redmi Note 10 Pro", listOf("M2101K6G")),

        // POCO & Redmi K series
        XiaomiDeviceModel("rodin", "POCO X7 Pro / Redmi Turbo 4", listOf("2412DPC0AG")),
        XiaomiDeviceModel("onyx", "POCO F7 / Redmi Turbo 4 Pro", listOf("onyx")),
        XiaomiDeviceModel("zorn", "POCO F7 Pro / Redmi K80", listOf("24117RK2CG")),
        XiaomiDeviceModel("miro", "POCO F7 Ultra / Redmi K80 Pro", listOf("24122RKC7G")),
        XiaomiDeviceModel("peridot", "POCO F6", listOf("24069PC21G", "24069PC21I")),
        XiaomiDeviceModel("vermeer", "POCO F6 Pro / Redmi K70", listOf("23113RKC6G")),
        XiaomiDeviceModel("marble", "POCO F5 / Redmi Note 12 Turbo", listOf("23049PCD8G", "23049PCD8I")),
        XiaomiDeviceModel("mondrian", "POCO F5 Pro / Redmi K60", listOf("23013PC75G")),
        XiaomiDeviceModel("duchamp", "POCO X6 Pro / Redmi K70E", listOf("2311DRK48G")),
        XiaomiDeviceModel("munch", "POCO F4 / Redmi K40S", listOf("22021211RG")),
        XiaomiDeviceModel("alioth", "POCO F3 / Redmi K40", listOf("M2012K11AG"))
    )

    fun search(
        query: String,
        pool: List<XiaomiDeviceModel> = devices,
        limit: Int = 12
    ): List<XiaomiDeviceModel> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return pool.take(limit)
        val tokens = q.split(Regex("\\s+")).filter { it.isNotBlank() }

        return pool.mapNotNull { d ->
            val nameLower = d.marketingName.lowercase()
            val codeLower = d.codename.lowercase()
            val modelsLower = d.modelNumbers.joinToString(" ").lowercase()
            val combined = "$nameLower $codeLower $modelsLower"

            val matchesAllTokens = tokens.all { token -> combined.contains(token) }
            if (!matchesAllTokens) return@mapNotNull null

            val score = when {
                codeLower == q -> 0
                nameLower == q -> 1
                codeLower.startsWith(q) -> 2
                nameLower.contains(q) -> 3
                else -> 4
            }
            score to d
        }
            .sortedWith(compareBy<Pair<Int, XiaomiDeviceModel>> { it.first }.thenBy { it.second.marketingName.length })
            .map { it.second }
            .take(limit)
    }

    fun findByCodename(codename: String): XiaomiDeviceModel? =
        devices.firstOrNull { it.codename.equals(codename.trim(), ignoreCase = true) }
}
