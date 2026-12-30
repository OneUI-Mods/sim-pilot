package dev.simpilot

import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class AppPreferences private constructor(private val source: Context) {
    private val storage = source.createDeviceProtectedStorageContext()
    @Volatile private var prefs = storage.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val mutableConfig = MutableStateFlow(readConfig())
    val config = mutableConfig.asStateFlow()
    private val configListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key in CONFIG_KEYS)
            synchronized(this) {
                mutableConfig.value = readConfig()
            }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(configListener)
    }

    @Synchronized
    fun migrateIfUnlocked() {
        if (!storage.getSystemService(UserManager::class.java).isUserUnlocked) return
        if (prefs.getBoolean(MIGRATION_DONE, false)) return
        // 既に端末保護領域で設定済みなら、古い設定で上書きしない。
        if (prefs.all.isEmpty()) {
            if (!storage.moveSharedPreferencesFrom(source, PREFS_NAME)) return
            prefs.unregisterOnSharedPreferenceChangeListener(configListener)
            prefs = storage.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.registerOnSharedPreferenceChangeListener(configListener)
        }
        prefs.edit().putBoolean(MIGRATION_DONE, true).apply()
        mutableConfig.value = readConfig()
    }

    fun load(): MonitorConfig = config.value

    @Synchronized
    fun updateConfig(change: (MonitorConfig) -> MonitorConfig): MonitorConfig {
        val latest = readConfig()
        val changed = change(latest)
        val next =
            changed.copy(
                powerSavingMobilityThreshold = changed.powerSavingMobilityThreshold.coerceIn(2..6),
            )
        if (next != latest) save(next)
        mutableConfig.value = next
        return next
    }

    var startOnBoot: Boolean
        get() = prefs.getBoolean("start_on_boot", true)
        set(value) {
            prefs.edit().putBoolean("start_on_boot", value).apply()
        }

    private fun readConfig(): MonitorConfig {
        val qualityV2 = prefs.getBoolean("quality_v2", false)
        return MonitorConfig(
            enabled = prefs.getBoolean("enabled", false),
            followVoice = prefs.getBoolean("follow_voice", false),
            followSms = prefs.getBoolean("follow_sms", false),
            wifiRestoreEnabled = prefs.getBoolean("wifi_restore_enabled", false),
            wifiDataEnabled = prefs.getBoolean("wifi_data_enabled", true),
            wifiDataSubId = prefs.getInt("wifi_data_sub_id", -1),
            wifiVoiceEnabled = prefs.getBoolean("wifi_voice_enabled", false),
            wifiVoiceSubId = prefs.getInt("wifi_voice_sub_id", -1),
            wifiSmsEnabled = prefs.getBoolean("wifi_sms_enabled", false),
            wifiSmsSubId = prefs.getInt("wifi_sms_sub_id", -1),
            intervalSeconds = prefs.getInt("interval", 30),
            latencyThresholdMs = prefs.getInt("latency", 1200),
            speedThresholdKbps = if (qualityV2) prefs.getInt("speed", 5_000) else 5_000,
            weakSignalDbm = prefs.getInt("weak_signal_dbm", -114),
            consecutiveFailures = prefs.getInt("failures", 3),
            powerSavingEnabled = prefs.getBoolean("power_saving_enabled", false),
            powerSavingOnWifi = prefs.getBoolean("power_saving_on_wifi", true),
            powerSavingOnScreenOff = prefs.getBoolean("power_saving_on_screen_off", true),
            powerSavingOnHighMobility = prefs.getBoolean("power_saving_on_high_mobility", true),
            powerSavingOnLowBattery = prefs.getBoolean("power_saving_on_low_battery", true),
            powerSavingReduceProbes = prefs.getBoolean("power_saving_reduce_probes", true),
            powerSavingMobilityThreshold =
                prefs.getInt("power_saving_mobility_threshold", 3).coerceIn(2..6),
            powerSavingTarget =
                PowerSavingTarget.entries.firstOrNull {
                    it.name == prefs.getString("power_saving_target", null)
                } ?: PowerSavingTarget.ALL_ACTIVE,
            cooldownMinutes = prefs.getInt("cooldown", 5),
        )
    }

    private fun save(config: MonitorConfig) {
        prefs
            .edit()
            .putBoolean("enabled", config.enabled)
            .putBoolean("follow_voice", config.followVoice)
            .putBoolean("follow_sms", config.followSms)
            .putBoolean("wifi_restore_enabled", config.wifiRestoreEnabled)
            .putBoolean("wifi_data_enabled", config.wifiDataEnabled)
            .putInt("wifi_data_sub_id", config.wifiDataSubId)
            .putBoolean("wifi_voice_enabled", config.wifiVoiceEnabled)
            .putInt("wifi_voice_sub_id", config.wifiVoiceSubId)
            .putBoolean("wifi_sms_enabled", config.wifiSmsEnabled)
            .putInt("wifi_sms_sub_id", config.wifiSmsSubId)
            .putInt("interval", config.intervalSeconds)
            .putInt("latency", config.latencyThresholdMs)
            .putInt("speed", config.speedThresholdKbps)
            .putInt("weak_signal_dbm", config.weakSignalDbm)
            .putBoolean("quality_v2", true)
            .putInt("failures", config.consecutiveFailures)
            .putBoolean("power_saving_enabled", config.powerSavingEnabled)
            .putBoolean("power_saving_on_wifi", config.powerSavingOnWifi)
            .putBoolean("power_saving_on_screen_off", config.powerSavingOnScreenOff)
            .putBoolean("power_saving_on_high_mobility", config.powerSavingOnHighMobility)
            .putBoolean("power_saving_on_low_battery", config.powerSavingOnLowBattery)
            .putBoolean("power_saving_reduce_probes", config.powerSavingReduceProbes)
            .putInt("power_saving_mobility_threshold", config.powerSavingMobilityThreshold)
            .putString("power_saving_target", config.powerSavingTarget.name)
            .putInt("cooldown", config.cooldownMinutes)
            .apply()
    }

    @Synchronized
    fun loadPowerSavingSavedMasks(): Map<Int, Long> {
        val json = JSONObject(prefs.getString(POWER_SAVING_MASKS, null) ?: return emptyMap())
        return json.keys().asSequence().associate { key ->
            val id = key.toInt()
            val mask = json.getLong(key)
            check(id >= 0 && mask != 0L && PowerSavingPolicy.isNrAllowed(mask))
            id to mask
        }
    }

    @Synchronized
    fun savePowerSavingSavedMasks(masks: Map<Int, Long>): Boolean {
        val previous = prefs.getString(POWER_SAVING_MASKS, null)
        val encoded =
            if (masks.isEmpty()) null
            else
                JSONObject()
                    .apply {
                        masks.forEach { (id, mask) -> put(id.toString(), mask) }
                    }
                    .toString()
        if (prefs.edit().putString(POWER_SAVING_MASKS, encoded).commit()) return true
        // 保存に失敗してもメモリ上は更新されるため、未保存の値を次の操作で使わせない。
        check(prefs.edit().putString(POWER_SAVING_MASKS, previous).commit()) {
            "power_mask_rollback_failed"
        }
        return false
    }

    @Synchronized fun hasPowerSavingSavedMasks(): Boolean = prefs.contains(POWER_SAVING_MASKS)

    fun loadPlans(): List<SimPlanConfig> = runCatching {
        val array = JSONArray(prefs.getString("data_plans", "[]") ?: "[]")
        buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                val allowancesJson = item.optJSONArray("allowances") ?: JSONArray()
                val allowances = buildList {
                    for (allowanceIndex in 0 until allowancesJson.length()) {
                        val allowance = allowancesJson.getJSONObject(allowanceIndex)
                        add(
                            DataAllowance(
                                id = allowance.getLong("id"),
                                name = allowance.optString("name", ""),
                                capacityBytes = allowance.getLong("capacityBytes"),
                                startEpochDay = allowance.getLong("startEpochDay"),
                                endEpochDay = allowance.getLong("endEpochDay"),
                            ),
                        )
                    }
                }
                add(
                    SimPlanConfig(
                        subId = item.getInt("subId"),
                        enabled = item.optBoolean("enabled", false),
                        type =
                            runCatching { DataPlanType.valueOf(item.optString("type")) }
                                .getOrDefault(DataPlanType.MONTHLY),
                        capacityBytes = item.optLong("capacityBytes", 20L * GB),
                        billingDay = item.optInt("billingDay", 1),
                        startEpochDay =
                            item.optLong("startEpochDay", java.time.LocalDate.now().toEpochDay()),
                        endEpochDay =
                            item.optLong(
                                "endEpochDay",
                                java.time.LocalDate.now().plusMonths(1).minusDays(1).toEpochDay(),
                            ),
                        allowances = allowances,
                        manualRemainingBytes =
                            if (
                                item.has("manualRemainingBytes") &&
                                    !item.isNull("manualRemainingBytes")
                            ) {
                                item.getLong("manualRemainingBytes")
                            } else null,
                    ),
                )
            }
        }
    }
        .getOrDefault(emptyList())

    fun savePlans(plans: List<SimPlanConfig>) {
        val array = JSONArray()
        plans.forEach { plan ->
            array.put(
                JSONObject().apply {
                    put("subId", plan.subId)
                    put("enabled", plan.enabled)
                    put("type", plan.type.name)
                    put("capacityBytes", plan.capacityBytes)
                    put("billingDay", plan.billingDay)
                    put("startEpochDay", plan.startEpochDay)
                    put("endEpochDay", plan.endEpochDay)
                    put("manualRemainingBytes", plan.manualRemainingBytes ?: JSONObject.NULL)
                    put(
                        "allowances",
                        JSONArray().apply {
                            plan.allowances.forEach { allowance ->
                                put(
                                    JSONObject().apply {
                                        put("id", allowance.id)
                                        put("name", allowance.name)
                                        put("capacityBytes", allowance.capacityBytes)
                                        put("startEpochDay", allowance.startEpochDay)
                                        put("endEpochDay", allowance.endEpochDay)
                                    },
                                )
                            }
                        },
                    )
                },
            )
        }
        prefs.edit().putString("data_plans", array.toString()).apply()
    }

    var lastSwitchAt: Long
        get() = prefs.getLong("last_switch_at", 0L)
        set(value) = prefs.edit().putLong("last_switch_at", value).apply()

    val lastManualSwitchAt: Long
        get() = prefs.getLong("last_manual_switch_at", Long.MIN_VALUE)

    @Synchronized
    fun recordManualSwitch(now: Long) {
        prefs
            .edit()
            .putLong("last_manual_switch_at", now)
            .putLong("last_switch_at", now)
            .remove(TRANSACTION_ID)
            .remove(ORIGINAL_SIM)
            .remove(CANDIDATE_SIM)
            .apply()
    }

    @Synchronized
    internal fun pendingTransaction(): SwitchTransaction? {
        val id = prefs.getString(TRANSACTION_ID, null) ?: return null
        return SwitchTransaction(
            prefs.getInt(ORIGINAL_SIM, -1),
            prefs.getInt(CANDIDATE_SIM, -1),
            id,
        )
    }

    @Synchronized
    internal fun beginTransaction(transaction: SwitchTransaction): Boolean {
        if (pendingTransaction() != null) return false
        return prefs
            .edit()
            .putString(TRANSACTION_ID, transaction.id)
            .putInt(ORIGINAL_SIM, transaction.originalSubId)
            .putInt(CANDIDATE_SIM, transaction.candidateSubId)
            .commit()
    }

    @Synchronized
    internal fun completeTransaction(transaction: SwitchTransaction, keptAt: Long?): Boolean {
        if (pendingTransaction() != transaction) return false
        val previous = lastSwitchAt
        val editor = prefs.edit().remove(TRANSACTION_ID).remove(ORIGINAL_SIM).remove(CANDIDATE_SIM)
        if (keptAt != null) editor.putLong("last_switch_at", keptAt)
        if (editor.commit()) return true
        // 書き込み失敗時もメモリ上では変更されるため、復帰に必要な情報を戻す。
        lastSwitchAt = previous
        beginTransaction(transaction)
        return false
    }

    fun observedDefault(role: SimRole): Int? {
        val key = "audit_observed_${role.name.lowercase()}"
        return if (prefs.contains(key)) prefs.getInt(key, -1) else null
    }

    fun setObservedDefault(role: SimRole, subId: Int) {
        prefs.edit().putInt("audit_observed_${role.name.lowercase()}", subId).apply()
    }

    fun pendingSwitch(role: SimRole): PendingSwitch? {
        val prefix = "audit_pending_${role.name.lowercase()}"
        if (!prefs.contains("${prefix}_target")) return null
        return PendingSwitch(
            targetSubId = prefs.getInt("${prefix}_target", -1),
            origin = prefs.getString("${prefix}_origin", "unknown") ?: "unknown",
            requestedAt = prefs.getLong("${prefix}_at", 0L),
        )
    }

    fun setPendingSwitch(role: SimRole, pending: PendingSwitch) {
        val prefix = "audit_pending_${role.name.lowercase()}"
        prefs
            .edit()
            .putInt("${prefix}_target", pending.targetSubId)
            .putString("${prefix}_origin", pending.origin)
            .putLong("${prefix}_at", pending.requestedAt)
            .commit()
    }

    fun clearPendingSwitch(role: SimRole) {
        val prefix = "audit_pending_${role.name.lowercase()}"
        prefs
            .edit()
            .remove("${prefix}_target")
            .remove("${prefix}_origin")
            .remove("${prefix}_at")
            .apply()
    }

    fun claimUnlockCheck(now: Long = System.currentTimeMillis()): Boolean =
        synchronized(unlockCheckLock) {
            val last = prefs.getLong("last_unlock_check", 0L)
            if (now - last in 0 until UNLOCK_DEDUP_MS) return false
            prefs.edit().putLong("last_unlock_check", now).commit()
        }

    companion object {
        private const val POWER_SAVING_MASKS = "power_saving_saved_masks"
        private const val TRANSACTION_ID = "temporary_switch_id"
        private const val ORIGINAL_SIM = "temporary_original"
        private const val CANDIDATE_SIM = "temporary_candidate"
        private const val MIGRATION_DONE = "device_storage_migrated"
        private val CONFIG_KEYS =
            setOf(
                "enabled",
                "follow_voice",
                "follow_sms",
                "wifi_restore_enabled",
                "wifi_data_enabled",
                "wifi_data_sub_id",
                "wifi_voice_enabled",
                "wifi_voice_sub_id",
                "wifi_sms_enabled",
                "wifi_sms_sub_id",
                "interval",
                "latency",
                "speed",
                "weak_signal_dbm",
                "quality_v2",
                "failures",
                "power_saving_enabled",
                "power_saving_on_wifi",
                "power_saving_on_screen_off",
                "power_saving_on_high_mobility",
                "power_saving_on_low_battery",
                "power_saving_reduce_probes",
                "power_saving_mobility_threshold",
                "power_saving_target",
                "cooldown",
            )
        private var instance: AppPreferences? = null

        @Synchronized
        operator fun invoke(context: Context): AppPreferences {
            val shared =
                instance
                    ?: AppPreferences(
                            context.applicationContext,
                        )
                        .also { instance = it }
            shared.migrateIfUnlocked()
            return shared
        }

        private const val PREFS_NAME = "sim_pilot"
        private const val UNLOCK_DEDUP_MS = 5_000L
        private val unlockCheckLock = Any()
    }
}
