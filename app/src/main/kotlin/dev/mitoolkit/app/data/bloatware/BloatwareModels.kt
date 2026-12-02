package dev.mitoolkit.app.data.bloatware

enum class PackageSafetyClass(val label: String) {
    SAFE("Safe"),
    CAUTION("Caution"),
    UNSAFE("Unsafe"),
    UNKNOWN("Unknown")
}

data class PackageEntry(
    val packageName: String,
    val isSystem: Boolean,
    val isEnabled: Boolean,
    val safetyClass: PackageSafetyClass,
    val description: String
)

data class PackageChangeRecord(
    val packageName: String,
    val action: String, // "DISABLE" or "UNINSTALL"
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * Curated safety classification for common Xiaomi / HyperOS / MIUI / Google packages.
 */
object BloatwareSafetyDb {

    private data class Rule(val safety: PackageSafetyClass, val desc: String)

    private val rules = mapOf(
        // Safe Xiaomi / MIUI bloatware
        "com.miui.analytics" to Rule(PackageSafetyClass.SAFE, "MIUI telemetry and analytics"),
        "com.miui.msa.global" to Rule(PackageSafetyClass.SAFE, "MIUI System Ads daemon"),
        "com.xiaomi.joyose" to Rule(PackageSafetyClass.SAFE, "Game/performance telemetry & ads"),
        "com.miui.daemon" to Rule(PackageSafetyClass.SAFE, "MIUI background data collector"),
        "com.miui.bugreport" to Rule(PackageSafetyClass.SAFE, "MIUI Feedback / Bug Report"),
        "com.miui.miservice" to Rule(PackageSafetyClass.SAFE, "Services & Feedback"),
        "com.xiaomi.mipicks" to Rule(PackageSafetyClass.SAFE, "GetApps store"),
        "com.miui.yellowpage" to Rule(PackageSafetyClass.SAFE, "Xiaomi Yellow Pages"),
        "com.miui.player" to Rule(PackageSafetyClass.SAFE, "Mi Music"),
        "com.miui.videoplayer" to Rule(PackageSafetyClass.SAFE, "Mi Video"),
        "com.mi.globalbrowser" to Rule(PackageSafetyClass.SAFE, "Mi Browser"),
        "com.android.browser" to Rule(PackageSafetyClass.SAFE, "Stock Browser"),
        "com.miui.hybrid" to Rule(PackageSafetyClass.SAFE, "Quick Apps Service Framework"),
        "com.miui.hybrid.accessory" to Rule(PackageSafetyClass.SAFE, "Quick Apps Accessory"),
        "com.xiaomi.glgm" to Rule(PackageSafetyClass.SAFE, "Xiaomi Games"),
        "com.miui.android.fashiongallery" to Rule(PackageSafetyClass.SAFE, "Wallpaper Carousel"),
        "com.mfashiongallery.emag" to Rule(PackageSafetyClass.SAFE, "Wallpaper Carousel (Global)"),
        "com.xiaomi.payment" to Rule(PackageSafetyClass.SAFE, "Mi Pay / Payment"),
        "com.mipay.wallet.in" to Rule(PackageSafetyClass.SAFE, "Mi Pay India"),
        "com.facebook.services" to Rule(PackageSafetyClass.SAFE, "Facebook App Services"),
        "com.facebook.system" to Rule(PackageSafetyClass.SAFE, "Facebook App Installer"),
        "com.facebook.appmanager" to Rule(PackageSafetyClass.SAFE, "Facebook App Manager"),

        // Safe Google bloatware
        "com.google.android.apps.tachyon" to Rule(PackageSafetyClass.SAFE, "Google Meet / Duo"),
        "com.google.android.apps.youtube.music" to Rule(PackageSafetyClass.SAFE, "YouTube Music"),
        "com.google.android.videos" to Rule(PackageSafetyClass.SAFE, "Google TV"),
        "com.google.android.apps.podcasts" to Rule(PackageSafetyClass.SAFE, "Google Podcasts"),
        "com.google.android.apps.subscriptions.red" to Rule(PackageSafetyClass.SAFE, "Google One"),

        // Caution (user may rely on these features)
        "com.miui.cloudservice" to Rule(PackageSafetyClass.CAUTION, "Xiaomi Cloud (needed for Find Device & backup)"),
        "com.miui.cloudbackup" to Rule(PackageSafetyClass.CAUTION, "Xiaomi Cloud Backup"),
        "com.xiaomi.account" to Rule(PackageSafetyClass.CAUTION, "Mi Account (needed for Bootloader Unlock)"),
        "com.miui.gallery" to Rule(PackageSafetyClass.CAUTION, "MIUI Gallery"),
        "com.miui.notes" to Rule(PackageSafetyClass.CAUTION, "MIUI Notes"),
        "com.miui.weather2" to Rule(PackageSafetyClass.CAUTION, "MIUI Weather"),
        "com.google.android.dialer" to Rule(PackageSafetyClass.CAUTION, "Google Dialer (keep another dialer first)"),
        "com.google.android.gms" to Rule(PackageSafetyClass.CAUTION, "Google Play Services (needed by Play Store)"),

        // Unsafe (critical system packages — removing can bootloop)
        "com.miui.securitycenter" to Rule(PackageSafetyClass.UNSAFE, "MIUI Security Center (CRITICAL: removing causes bootloop)"),
        "com.miui.home" to Rule(PackageSafetyClass.UNSAFE, "HyperOS / MIUI Launcher (needed for recents & home)"),
        "com.android.systemui" to Rule(PackageSafetyClass.UNSAFE, "Android System UI (CRITICAL)"),
        "com.android.settings" to Rule(PackageSafetyClass.UNSAFE, "Android Settings (CRITICAL)"),
        "com.android.phone" to Rule(PackageSafetyClass.UNSAFE, "Phone / Telephony Services (CRITICAL)"),
        "com.miui.powerkeeper" to Rule(PackageSafetyClass.UNSAFE, "Power & Performance (removing can cause issues on HyperOS)"),
        "com.xiaomi.finddevice" to Rule(PackageSafetyClass.UNSAFE, "Find Device (CRITICAL: removing causes bootloop on MIUI/HyperOS)")
    )

    fun classify(packageName: String): Pair<PackageSafetyClass, String> {
        val rule = rules[packageName]
        return if (rule != null) {
            rule.safety to rule.desc
        } else {
            PackageSafetyClass.UNKNOWN to "No curated classification"
        }
    }
}
