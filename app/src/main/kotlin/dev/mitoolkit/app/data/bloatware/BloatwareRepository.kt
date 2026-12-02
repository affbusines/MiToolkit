package dev.mitoolkit.app.data.bloatware

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.mitoolkit.app.data.adb.AdbSessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BloatwareRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val adbManager: AdbSessionManager
) {
    private val historyFile: File by lazy {
        File(context.filesDir, "bloatware_history.json")
    }

    suspend fun scanPackages(): Result<List<PackageEntry>> = withContext(Dispatchers.IO) {
        val systemRes = adbManager.runShell("pm list packages -s").getOrElse { return@withContext Result.failure(it) }
        val allRes = adbManager.runShell("pm list packages").getOrElse { return@withContext Result.failure(it) }
        val disabledRes = adbManager.runShell("pm list packages -d").getOrDefault("")

        val systemSet = parsePackageLines(systemRes)
        val disabledSet = parsePackageLines(disabledRes)
        val allSet = parsePackageLines(allRes)

        val entries = allSet.map { pkg ->
            val (safety, desc) = BloatwareSafetyDb.classify(pkg)
            PackageEntry(
                packageName = pkg,
                isSystem = systemSet.contains(pkg),
                isEnabled = !disabledSet.contains(pkg),
                safetyClass = safety,
                description = desc
            )
        }.sortedWith(
            compareBy<PackageEntry> { it.safetyClass.ordinal }
                .thenBy { it.packageName }
        )
        Result.success(entries)
    }

    suspend fun disablePackage(packageName: String): Result<String> {
        return adbManager.runShell("pm disable-user --user 0 $packageName").onSuccess {
            recordChange(PackageChangeRecord(packageName, "DISABLE"))
        }
    }

    suspend fun enablePackage(packageName: String): Result<String> {
        return adbManager.runShell("pm enable $packageName").onSuccess {
            removeHistoryRecord(packageName)
        }
    }

    suspend fun uninstallForUser(packageName: String): Result<String> {
        return adbManager.runShell("pm uninstall -k --user 0 $packageName").onSuccess {
            recordChange(PackageChangeRecord(packageName, "UNINSTALL"))
        }
    }

    suspend fun restoreForUser(packageName: String): Result<String> {
        return adbManager.runShell("cmd package install-existing $packageName").onSuccess {
            removeHistoryRecord(packageName)
        }
    }

    fun getChangeHistory(): List<PackageChangeRecord> {
        if (!historyFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(historyFile.readText())
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                PackageChangeRecord(
                    packageName = obj.getString("packageName"),
                    action = obj.getString("action"),
                    timestamp = obj.optLong("timestamp", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }

    fun exportProfileJson(records: List<PackageChangeRecord>): String {
        val arr = JSONArray()
        records.forEach { rec ->
            arr.put(
                JSONObject().apply {
                    put("packageName", rec.packageName)
                    put("action", rec.action)
                    put("timestamp", rec.timestamp)
                }
            )
        }
        return arr.toString(2)
    }

    fun parseProfileJson(json: String): List<PackageChangeRecord> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map { i ->
            val obj = arr.getJSONObject(i)
            PackageChangeRecord(
                packageName = obj.getString("packageName"),
                action = obj.optString("action", "DISABLE"),
                timestamp = obj.optLong("timestamp", System.currentTimeMillis())
            )
        }
    }

    private fun recordChange(record: PackageChangeRecord) {
        val current = getChangeHistory().filterNot { it.packageName == record.packageName }
        val updated = listOf(record) + current
        runCatching {
            historyFile.writeText(exportProfileJson(updated))
        }.onFailure { Timber.w(it, "Failed to write bloatware history") }
    }

    private fun removeHistoryRecord(packageName: String) {
        val updated = getChangeHistory().filterNot { it.packageName == packageName }
        runCatching {
            historyFile.writeText(exportProfileJson(updated))
        }
    }

    private fun parsePackageLines(raw: String): Set<String> {
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .filter { it.isNotBlank() }
            .toSet()
    }
}
