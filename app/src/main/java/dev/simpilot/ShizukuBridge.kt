package dev.simpilot

import android.content.pm.PackageManager
import android.os.SystemClock
import org.json.JSONObject
import rikka.shizuku.Shizuku

object ShizukuBridge {
    fun isReady(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun isGranted(): Boolean =
        isReady() &&
            runCatching {
                    Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                }
                .getOrDefault(false)

    fun requestPermission(requestCode: Int): Result<Unit> = runCatching {
        if (!isReady()) throw LocalizedAppException(R.string.error_shizuku_disconnected)
        Shizuku.requestPermission(requestCode)
    }

    fun backendInfo(): Result<SwitchBackendInfo> = runCatching {
        requireAccess()
        val raw = ShellUserServiceManager.requireService().describeBackend()
        val json = JSONObject(raw)
        val id = json.getString("id")
        val manufacturer =
            json.optString("manufacturer", "Android").replaceFirstChar {
                if (it.isLowerCase()) it.titlecase() else it.toString()
            }
        val transactions = json.getJSONObject("transactions")
        val roles =
            SimRole.entries.filterTo(linkedSetOf()) { transactions.has(it.name.lowercase()) }
        SwitchBackendInfo(
            id = id,
            manufacturer = manufacturer,
            supportedRoles = roles,
            raw = raw,
        )
    }

    fun setDefault(role: SimRole, subId: Int, beforeCommand: () -> Unit = {}): Result<Unit> =
        runCatching {
            requireAccess()
            val service = ShellUserServiceManager.requireService()
            beforeCommand()
            val response = service.setDefault(role.name.lowercase(), subId)
            if (!response.startsWith("OK:"))
                throw LocalizedAppException(R.string.error_switch_role, role, response.take(160))
            val deadline = SystemClock.elapsedRealtime() + VERIFY_TIMEOUT_MS
            while (
                SwitchAudit.currentDefault(role) != subId &&
                    SystemClock.elapsedRealtime() < deadline
            ) {
                Thread.sleep(VERIFY_INTERVAL_MS)
            }
            if (SwitchAudit.currentDefault(role) != subId) {
                throw LocalizedAppException(
                    R.string.error_switch_unconfirmed,
                    role,
                    subId,
                    response.take(120),
                )
            }
        }

    fun mobileUsageBytes(subId: Int, startTime: Long, endTime: Long): Result<Long> = runCatching {
        requireAccess()
        val json =
            JSONObject(
                ShellUserServiceManager.requireService().mobileUsage(subId, startTime, endTime),
            )
        if (json.has("error")) {
            val messageRes =
                if (json.optString("errorCode") == USAGE_SUMMARY_MISSING)
                    R.string.error_usage_summary
                else R.string.error_usage
            throw LocalizedAppException(messageRes).apply {
                initCause(IllegalStateException(json.optString("error")))
            }
        }
        json.getLong("totalBytes")
    }

    fun servingCells(subIds: Collection<Int>): Result<Map<Int, String>> = runCatching {
        require(subIds.all { it >= 0 })
        if (subIds.isEmpty()) return@runCatching emptyMap()
        requireAccess()
        val json =
            JSONObject(ShellUserServiceManager.requireService().servingCells(subIds.toIntArray()))
        check(json.optBoolean("ok")) { json.optString("error").take(200) }
        val cells = json.getJSONObject("cells")
        buildMap {
            for (id in subIds) {
                val key = cells.opt(id.toString()) as? String ?: continue
                if (key.isNotBlank()) put(id, key)
            }
        }
    }

    fun getAllowedNetworkTypes(
        subId: Int,
        reason: Int = PowerSavingPolicy.ALLOWED_NETWORK_TYPES_REASON_POWER,
    ): Result<Long> = networkTypes(subId, reason, null)

    fun setAllowedNetworkTypes(
        subId: Int,
        bitmask: Long,
        reason: Int = PowerSavingPolicy.ALLOWED_NETWORK_TYPES_REASON_POWER,
    ): Result<Long> = networkTypes(subId, reason, bitmask)

    private fun networkTypes(subId: Int, reason: Int, requested: Long?): Result<Long> =
        runCatching {
            require(subId >= 0 && reason == PowerSavingPolicy.ALLOWED_NETWORK_TYPES_REASON_POWER)
            require(requested != 0L)
            requireAccess()
            val service = ShellUserServiceManager.requireService()
            val response =
                if (requested == null) service.getAllowedNetworkTypes(subId, reason)
                else service.setAllowedNetworkTypes(subId, reason, requested)
            val json = JSONObject(response)
            check(json.getInt("subId") == subId && json.getInt("reason") == reason)
            check(json.optBoolean("ok")) { json.optString("error").take(200) }
            val actual = json.getLong("bitmask")
            check(PowerSavingPolicy.matchesReadback(requested, actual)) { "mask_mismatch" }
            actual
        }

    private fun requireAccess() {
        if (!isReady()) throw LocalizedAppException(R.string.error_shizuku_not_running)
        if (!isGranted()) throw LocalizedAppException(R.string.error_shizuku_permission)
    }

    private const val VERIFY_TIMEOUT_MS = 6_000L
    private const val VERIFY_INTERVAL_MS = 200L
}
