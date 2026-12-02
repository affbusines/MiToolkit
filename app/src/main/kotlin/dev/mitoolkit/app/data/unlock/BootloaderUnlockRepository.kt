package dev.mitoolkit.app.data.unlock

import dev.mitoolkit.app.data.fastboot.FastbootSessionManager
import dev.mitoolkit.app.domain.model.FastbootDeviceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class UnlockEligibility(
    val fastbootInfo: FastbootDeviceInfo,
    val alreadyUnlocked: Boolean,
    val deviceToken: String?
)

@Singleton
class BootloaderUnlockRepository @Inject constructor(
    private val fastbootManager: FastbootSessionManager
) {
    suspend fun checkEligibility(): Result<UnlockEligibility> = withContext(Dispatchers.IO) {
        val info = fastbootManager.readDeviceInfo().getOrElse {
            return@withContext Result.failure(it)
        }
        val alreadyUnlocked = info.unlocked.contains("Unlocked", ignoreCase = true)
        val token = fastbootManager.runCommand("getvar token")
            .getOrNull()
            ?.removeSuffix("OKAY")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: fastbootManager.runCommand("oem get_token").getOrNull()
                ?.removeSuffix("OKAY")
                ?.trim()
                ?.takeIf { it.isNotBlank() }

        Result.success(
            UnlockEligibility(
                fastbootInfo = info,
                alreadyUnlocked = alreadyUnlocked,
                deviceToken = token
            )
        )
    }

    suspend fun runDryRunTokenCheck(): Result<String> {
        return checkEligibility().map { elig ->
            buildString {
                appendLine("[DRY-RUN] Bootloader Unlock Request Preview")
                appendLine("Product : ${elig.fastbootInfo.product}")
                appendLine("State   : ${elig.fastbootInfo.unlocked}")
                appendLine("Token   : ${elig.deviceToken ?: "Not returned (use Mi Unlock official tool / HyperOS Community)"}")
                appendLine("Action  : Nothing was modified on the device.")
            }
        }
    }

    suspend fun attemptFastbootUnlock(): Result<String> {
        // Standard fastboot flashing unlock (or Xiaomi oem unlock if authorized)
        val res = fastbootManager.runCommand("flashing unlock")
        return if (res.isSuccess) res else fastbootManager.runCommand("oem unlock")
    }
}
