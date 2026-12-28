package dev.simpilot

import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.IBinder
import android.telephony.TelephonyManager
import androidx.annotation.Keep
import org.json.JSONObject
import rikka.shizuku.SystemServiceHelper

internal const val USAGE_SUMMARY_MISSING = "usage_summary_missing"

private class MissingUsageSummary : IllegalStateException("Mobile usage summary not found")

class ShellUserService : IShellService.Stub {
    private var serviceContext: Context? = null

    constructor()

    @Keep
    constructor(context: Context) {
        serviceContext = context
    }

    override fun describeBackend(): String = resolution().toJson().toString()

    override fun setDefault(role: String, subId: Int): String {
        require(subId >= -1) { "Invalid subscription" }
        val normalizedRole = role.lowercase()
        val backend = resolution()
        val transactionCode =
            backend.transactions[normalizedRole]
                ?: return "ERROR:unsupported_role:$normalizedRole:${backend.id}"
        val switchResult =
            runCommand(
                "/system/bin/service",
                "call",
                "isub",
                transactionCode.toString(),
                "i32",
                subId.toString(),
            )
        return if (switchResult.startsWith("OK:") && switchResult.contains("Parcel")) {
            "OK:${backend.id}:transaction=$transactionCode"
        } else {
            "ERROR:${backend.id}:transaction=$transactionCode:$switchResult"
        }
    }

    @Suppress("DEPRECATION", "MissingPermission")
    override fun mobileUsage(subId: Int, startTime: Long, endTime: Long): String = runCatching {
        require(subId >= 0 && startTime >= 0 && endTime >= startTime)
        val context = checkNotNull(serviceContext) { "UserService context unavailable" }
        val shellContext = runCatching {
            context.createPackageContext("com.android.shell", Context.CONTEXT_IGNORE_SECURITY)
        }
            .getOrDefault(context)
        val apiBytes = runCatching {
            val telephony =
                shellContext
                    .getSystemService(TelephonyManager::class.java)
                    .createForSubscriptionId(subId)
            val subscriberId = checkNotNull(telephony.subscriberId)
            val stats =
                shellContext
                    .getSystemService(NetworkStatsManager::class.java)
                    .querySummaryForDevice(
                        ConnectivityManager.TYPE_MOBILE,
                        subscriberId,
                        startTime,
                        endTime,
                    )
            stats.rxBytes + stats.txBytes
        }
            .getOrNull()
        val totalBytes = apiBytes ?: usageFromNetstatsDump(subId, startTime, endTime)
        JSONObject()
            .apply {
                put("subId", subId)
                put("totalBytes", totalBytes)
                put("startTime", startTime)
                put("endTime", endTime)
                put("source", if (apiBytes != null) "network_stats_api" else "netstats_shell")
            }
            .toString()
    }
        .getOrElse { error ->
            JSONObject()
                .apply {
                    put("subId", subId)
                    if (error is MissingUsageSummary) put("errorCode", USAGE_SUMMARY_MISSING)
                    put("error", error.javaClass.simpleName + ": " + error.message.orEmpty())
                }
                .toString()
        }

    private fun usageFromNetstatsDump(subId: Int, startTime: Long, endTime: Long): Long {
        val output = runRawCommand("/system/bin/dumpsys", "netstats", "--full")
        return NetstatsDumpParser.parseMobileUsageBytes(output, subId, startTime, endTime)
            ?: throw MissingUsageSummary()
    }

    private fun resolution(): BackendResolution {
        val runtime =
            SwitchBackendResolver.roles
                .mapNotNull { (role, method) ->
                    dynamicTransaction(method)?.let { role to it }
                }
                .toMap()
        return SwitchBackendResolver.resolve(isPrimarySamsung(), runtime)
    }

    @Suppress("DEPRECATION")
    private fun dynamicTransaction(methodName: String): Int? {
        val code = runCatching {
            SystemServiceHelper.getTransactionCode(ISUB_STUB, methodName)
        }
            .getOrNull()
        if (code != null && code > 0) return code

        // TRANSACTION_* フィールドを読めない場合は、AIDLが生成したメソッド名から逆引きする。
        return runCatching {
            val transactionName =
                Class.forName(ISUB_STUB)
                    .getMethod("getDefaultTransactionName", Int::class.javaPrimitiveType)
            (IBinder.FIRST_CALL_TRANSACTION..MAX_TRANSACTION_SCAN).firstOrNull { candidate ->
                transactionName.invoke(null, candidate) == methodName
            }
        }
            .getOrNull()
    }

    private fun isPrimarySamsung(): Boolean =
        Build.MANUFACTURER.equals("samsung", ignoreCase = true) &&
            Build.MODEL.equals("SM-S948Q", ignoreCase = true) &&
            Build.VERSION.SDK_INT == 36

    private fun runCommand(vararg command: String): String {
        return runCatching { "OK:${runRawCommand(*command)}" }
            .getOrElse { "ERROR:${it.message.orEmpty()}" }
    }

    private fun runRawCommand(vararg command: String): String {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val response = CommandOutput.collect(process, 20_000, 8_388_608)
        check(response.code == 0) { "Command failed: ${response.code}" }
        return response.text.trim()
    }

    override fun destroy() {
        System.exit(0)
    }

    companion object {
        private const val ISUB_STUB = "com.android.internal.telephony.ISub\$Stub"
        private const val MAX_TRANSACTION_SCAN = 256
    }
}

private fun BackendResolution.toJson(): JSONObject =
    JSONObject().apply {
        put("id", id)
        put("manufacturer", Build.MANUFACTURER)
        put("model", Build.MODEL)
        put("sdk", Build.VERSION.SDK_INT)
        put("primaryDevice", primaryDevice)
        put("transactions", JSONObject(transactions))
        put("runtimeTransactions", JSONObject(runtimeTransactions))
    }
