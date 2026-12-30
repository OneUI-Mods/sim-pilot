package dev.simpilot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (
            action !in
                setOf(
                    Intent.ACTION_BOOT_COMPLETED,
                    Intent.ACTION_LOCKED_BOOT_COMPLETED,
                    Intent.ACTION_MY_PACKAGE_REPLACED,
                )
        )
            return

        val pending = goAsync()
        val application = context.applicationContext
        bootWorker.execute {
            try {
                handleBoot(application, action)
            } finally {
                pending.finish()
            }
        }
    }

    private fun handleBoot(context: Context, action: String) {
        val preferences = AppPreferences(context)
        val config = preferences.load()
        val startMonitoring =
            config.needsService() &&
                (action == Intent.ACTION_MY_PACKAGE_REPLACED || preferences.startOnBoot)
        val restorePower = !config.powerSavingEnabled && preferences.hasPowerSavingSavedMasks()
        if (!startMonitoring && !restorePower) return
        val unlocked = context.getSystemService(UserManager::class.java).isUserUnlocked
        val forceCheck =
            startMonitoring &&
                unlocked &&
                action == Intent.ACTION_BOOT_COMPLETED &&
                preferences.claimUnlockCheck()
        DiagnosticLog.info(
            context,
            "system_event",
            context.getString(R.string.log_system_event),
            mapOf(
                "action" to action,
                "userUnlocked" to unlocked,
                "monitorEnabled" to config.enabled,
                "powerSavingEnabled" to config.powerSavingEnabled,
                "restorePowerSaving" to restorePower,
                "wifiRestoreEnabled" to config.wifiRestoreEnabled,
                "shizukuReady" to ShizukuBridge.isReady(),
                "forceCheck" to forceCheck,
            ),
        )
        runCatching {
            if (restorePower && !startMonitoring) MonitorService.restorePowerSavingAndStop(context)
            else
                MonitorService.start(
                    context,
                    testNow = forceCheck,
                    reason = "system:$action",
                    restorePowerSaving = restorePower,
                )
        }
            .onSuccess {
                DiagnosticLog.info(
                    context,
                    "service_start_requested",
                    context.getString(R.string.log_start_requested),
                )
            }
            .onFailure {
                DiagnosticLog.error(
                    context,
                    "service_start_failed",
                    context.getString(R.string.log_start_failed),
                    error = it,
                )
            }
    }

    private companion object {
        val bootWorker = BackgroundExecutors.serial("SimPilotBoot")
    }
}
