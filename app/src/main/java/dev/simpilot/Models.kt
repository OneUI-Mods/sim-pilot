package dev.simpilot

import androidx.annotation.StringRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class SimRole(@StringRes val labelRes: Int) {
    DATA(R.string.role_data),
    VOICE(R.string.role_voice),
    SMS(R.string.role_sms),
}

data class SwitchBackendInfo(
    val id: String,
    val manufacturer: String,
    val supportedRoles: Set<SimRole>,
    val raw: String,
) {
    fun supports(role: SimRole): Boolean = role in supportedRoles
}

data class SimLine(
    val subId: Int,
    val slotIndex: Int,
    val displayName: String,
    val carrierName: String,
    val signalLevel: Int = -1,
    val dbm: Int? = null,
    val inService: Boolean = false,
    val serviceStateKnown: Boolean = false,
    val networkType: String = "—",
    val radio: RadioMetrics? = null,
) {
    val title: String
        get() = displayName.ifBlank { carrierName.ifBlank { "SIM ${slotIndex + 1}" } }
}

data class RadioMetrics(
    val technology: String,
    val primaryConnected: Boolean,
    val servingCellCount: Int,
    val neighboringCellCount: Int,
    val secondaryCellCount: Int,
    val bandNumber: Int? = null,
    val bandName: String? = null,
    val channelNumber: Int? = null,
    val aggregatedBands: List<String> = emptyList(),
    val bandwidthKhz: Int? = null,
    val referenceDbm: Int? = null,
    val rssiDbm: Int? = null,
    val rsrpDbm: Double? = null,
    val rsrqDb: Double? = null,
    val sinrDb: Double? = null,
    val cqi: Int? = null,
    val timingAdvance: Int? = null,
    val pci: Int? = null,
    val areaCode: Long? = null,
    val cellId: Long? = null,
    val cells: List<RadioCellObservation> = emptyList(),
    val observedAtElapsed: Long,
    val primaryTechnology: String =
        when {
            technology == "5G NSA" -> "LTE"
            technology.startsWith("5G") -> "NR"
            else -> technology
        },
) {
    val carrierAggregation: Boolean
        get() = secondaryCellCount > 0 || aggregatedBands.isNotEmpty()

    val bandLabel: String?
        get() =
            bandNumber?.let { number ->
                val prefix = if (primaryTechnology == "NR") "n" else "B"
                "$prefix$number"
            } ?: bandName

    fun logValue(): Map<String, Any?> =
        mapOf(
            "technology" to technology,
            "primaryTechnology" to primaryTechnology,
            "primaryConnected" to primaryConnected,
            "servingCellCount" to servingCellCount,
            "neighboringCellCount" to neighboringCellCount,
            "secondaryCellCount" to secondaryCellCount,
            "bandNumber" to bandNumber,
            "bandName" to bandName,
            "channelNumber" to channelNumber,
            "aggregatedBands" to aggregatedBands,
            "bandwidthKhz" to bandwidthKhz,
            "referenceDbm" to referenceDbm,
            "rssiDbm" to rssiDbm,
            "rsrpDbm" to rsrpDbm,
            "rsrqDb" to rsrqDb,
            "sinrDb" to sinrDb,
            "cqi" to cqi,
            "timingAdvance" to timingAdvance,
            "pci" to pci,
            "areaCode" to areaCode,
            "cellId" to cellId,
            "observedAtElapsed" to observedAtElapsed,
            "cells" to cells.map(RadioCellObservation::logValue),
        )
}

data class RadioCellObservation(
    val technology: String,
    val connection: String,
    val connectionInferred: Boolean = false,
    val network: List<RadioField> = emptyList(),
    val band: List<RadioField> = emptyList(),
    val identity: List<RadioField> = emptyList(),
    val signal: List<RadioField> = emptyList(),
    val sourceTimestamp: Long? = null,
) {
    val title: String
        get() = buildString {
            append(technology)
            band.firstOrNull { it.key == "band" }?.value?.let { append(" · ").append(it) }
        }

    fun logValue(): Map<String, Any?> =
        mapOf(
            "technology" to technology,
            "connection" to connection,
            "connectionInferred" to connectionInferred,
            "network" to network.associate { it.key to it.value },
            "band" to band.associate { it.key to it.value },
            "identity" to identity.associate { it.key to it.value },
            "signal" to signal.associate { it.key to it.value },
            "sourceTimestamp" to sourceTimestamp,
        )
}

data class RadioField(
    val key: String,
    val label: String,
    val value: String,
    @StringRes val labelRes: Int? = null,
)

enum class PowerSavingTarget(@StringRes val labelRes: Int) {
    ALL_ACTIVE(R.string.power_target_all),
    DATA_ONLY(R.string.power_target_data),
    NON_DATA_ONLY(R.string.power_target_other),
}

data class MonitorConfig(
    val enabled: Boolean = false,
    val followVoice: Boolean = false,
    val followSms: Boolean = false,
    val wifiRestoreEnabled: Boolean = false,
    val wifiDataEnabled: Boolean = true,
    val wifiDataSubId: Int = -1,
    val wifiVoiceEnabled: Boolean = false,
    val wifiVoiceSubId: Int = -1,
    val wifiSmsEnabled: Boolean = false,
    val wifiSmsSubId: Int = -1,
    val intervalSeconds: Int = 30,
    val latencyThresholdMs: Int = 1200,
    val speedThresholdKbps: Int = 5_000,
    val weakSignalDbm: Int = -114,
    val consecutiveFailures: Int = 3,
    val cooldownMinutes: Int = 5,
    val powerSavingEnabled: Boolean = false,
    val powerSavingOnWifi: Boolean = true,
    val powerSavingOnScreenOff: Boolean = true,
    val powerSavingOnHighMobility: Boolean = true,
    val powerSavingOnLowBattery: Boolean = true,
    val powerSavingReduceProbes: Boolean = true,
    val powerSavingMobilityThreshold: Int = 3,
    val powerSavingTarget: PowerSavingTarget = PowerSavingTarget.ALL_ACTIVE,
) {
    fun needsService(): Boolean = enabled || wifiRestoreEnabled || powerSavingEnabled
}

data class AppSnapshot(
    val lines: List<SimLine> = emptyList(),
    val dataSubId: Int = -1,
    val voiceSubId: Int = -1,
    val smsSubId: Int = -1,
    val shizukuReady: Boolean = false,
    val shizukuGranted: Boolean = false,
    val switchBackend: String = "",
    val backendChecked: Boolean = false,
    val supportedRoles: Set<SimRole> = emptySet(),
    val monitorRunning: Boolean = false,
    val powerSavingActive: Boolean = false,
    val powerSavingStatus: String = "",
    val powerSavingRestrictedSubIds: Set<Int> = emptySet(),
    val powerSavingHighMobility: Boolean = false,
    val status: String = "",
    val lastLatencyMs: Long? = null,
    val lastSpeedKbps: Long? = null,
    val badSamples: Int = 0,
    val lastSwitchAt: Long? = null,
    val dataUsage: Map<Int, DataUsageState> = emptyMap(),
)

object AppState {
    private val mutableSnapshot = MutableStateFlow(AppSnapshot())
    val snapshot = mutableSnapshot.asStateFlow()

    fun current(): AppSnapshot = snapshot.value

    fun update(block: (AppSnapshot) -> AppSnapshot) {
        mutableSnapshot.update(block)
    }
}
