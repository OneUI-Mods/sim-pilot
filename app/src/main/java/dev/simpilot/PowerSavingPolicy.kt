package dev.simpilot

internal enum class PowerSavingReason {
    WIFI,
    SCREEN_OFF,
    HIGH_MOBILITY,
    LOW_BATTERY,
}

internal data class CellChanges(val count: Int, val lastChangeAt: Long)

internal fun MonitorConfig.shouldWatchMobility(): Boolean =
    powerSavingEnabled && (powerSavingOnHighMobility || (enabled && powerSavingReduceProbes))

internal data class PowerSavingInput(
    val config: MonitorConfig,
    val now: Long,
    val wifi: Boolean = false,
    val screenOffAfterGrace: Boolean = false,
    val cellChanges: Collection<CellChanges> = emptyList(),
    val batteryPercent: Int? = null,
    val charging: Boolean = false,
)

internal data class PowerSavingDecision(
    val restrict5g: Boolean,
    val activeReasons: Set<PowerSavingReason>,
    val primaryReason: PowerSavingReason?,
    val highMobilityActive: Boolean,
    val lowBatteryActive: Boolean,
)

/** 時刻はすべて起動後の経過ミリ秒。判定は監視周期や端末の時計変更に依存しない。 */
internal class PowerSavingPolicy {
    var mobilityUntil: Long = 0L
        private set

    private var lowBattery = false

    fun evaluate(input: PowerSavingInput): PowerSavingDecision {
        val config = input.config
        val enabled = config.powerSavingEnabled
        if (enabled && (config.powerSavingOnHighMobility || config.powerSavingReduceProbes)) {
            // 同じ履歴を再評価しても保持時間を延長しない。回線間で回数を合算しない。
            val lastDetection =
                input.cellChanges
                    .filter {
                        it.count >= config.powerSavingMobilityThreshold.coerceIn(2..6) &&
                            input.now - it.lastChangeAt in 0..CELL_HISTORY_MS
                    }
                    .maxOfOrNull { it.lastChangeAt }
            if (lastDetection != null)
                mobilityUntil = maxOf(mobilityUntil, lastDetection + MOBILITY_HOLD_MS)
        } else mobilityUntil = 0
        val moving = input.now < mobilityUntil
        lowBattery =
            enabled &&
                config.powerSavingOnLowBattery &&
                !input.charging &&
                when (input.batteryPercent) {
                    in 0..20 -> true
                    in 25..100 -> false
                    else -> lowBattery
                }
        // 表示の優先順。複数条件が重なった場合は最後の条件が解除されるまで維持する。
        val reasons = buildSet {
            if (enabled && config.powerSavingOnWifi && input.wifi) add(PowerSavingReason.WIFI)
            if (enabled && config.powerSavingOnScreenOff && input.screenOffAfterGrace)
                add(PowerSavingReason.SCREEN_OFF)
            if (config.powerSavingOnHighMobility && moving) add(PowerSavingReason.HIGH_MOBILITY)
            if (lowBattery) add(PowerSavingReason.LOW_BATTERY)
        }
        return PowerSavingDecision(
            reasons.isNotEmpty(),
            reasons,
            reasons.firstOrNull(),
            moving,
            lowBattery,
        )
    }

    companion object {
        const val ALLOWED_NETWORK_TYPES_REASON_POWER = 1
        const val CELL_HISTORY_MS = 120_000L
        const val SCREEN_OFF_GRACE_MS = 15_000L
        const val MOBILITY_HOLD_MS = 180_000L
        private const val MIN_RESTRICTION_MS = 20_000L
        private const val NETWORK_TYPE_BITMASK_NR = 524288L

        fun maskWithoutNr(mask: Long): Long = mask and NETWORK_TYPE_BITMASK_NR.inv()

        fun isNrAllowed(mask: Long): Boolean = mask and NETWORK_TYPE_BITMASK_NR != 0L

        // モデムが未対応のビットを落とすため、全禁止を除外し、書き込み時は NR の許可状態を照合する。
        fun matchesReadback(requested: Long?, actual: Long): Boolean =
            requested != 0L &&
                actual != 0L &&
                (requested == null || isNrAllowed(requested) == isNrAllowed(actual))

        fun targetSubIds(active: Set<Int>, dataSubId: Int, target: PowerSavingTarget): Set<Int> =
            active.filterTo(linkedSetOf()) { id ->
                id >= 0 &&
                    when (target) {
                        PowerSavingTarget.ALL_ACTIVE -> true
                        PowerSavingTarget.DATA_ONLY -> id == dataSubId
                        PowerSavingTarget.NON_DATA_ONLY -> dataSubId in active && id != dataSubId
                    }
            }

        fun restoreDelayMs(now: Long, appliedAt: Long?, bypass: Boolean): Long =
            if (bypass || appliedAt == null) 0L
            else (MIN_RESTRICTION_MS - (now - appliedAt)).coerceIn(0L, MIN_RESTRICTION_MS)

        fun probes(config: MonitorConfig, moving: Boolean): ProbeMode =
            when {
                !config.powerSavingEnabled || !config.powerSavingReduceProbes -> ProbeMode.NORMAL
                moving -> ProbeMode.HIGH_MOBILITY
                else -> ProbeMode.POWER_SAVING
            }
    }
}

/** 観測元ごとに履歴を分け、同じセルへの切替を通知と定期取得で二重計上しない。 */
internal class ServingCellChangeHistory {
    private val last = mutableMapOf<Int, String>()
    private val times = mutableMapOf<Int, ArrayDeque<Long>>()

    fun record(subId: Int, radio: RadioMetrics, now: Long): Int {
        // 背面移行で識別子が隠れても、直前の有効なセルを比較対象に残す。
        if (radio.cellId == null && radio.pci == null && radio.areaCode == null) return 0
        return record(subId, radio.servingTopologyKey(), now)
    }

    private fun RadioMetrics.servingTopologyKey(): String {
        val primaryCells = cells.filter { it.connection == "Primary" }
        if (primaryCells.isEmpty()) return "$technology;$bandLabel;$cellId;$areaCode;$pci"
        return primaryCells.joinToString("|") { cell ->
            listOf(
                    cell.technology,
                    cell.band.joinToString(",") { "${it.key}=${it.value}" },
                    cell.identity.joinToString(",") { "${it.key}=${it.value}" },
                )
                .joinToString(";")
        }
    }

    @Synchronized
    fun record(subId: Int, key: String, now: Long): Int {
        val previous = last.put(subId, key)
        if (previous == null || previous == key) return 0
        val history = times.getOrPut(subId) { ArrayDeque() }
        history.addLast(now)
        trim(history, now)
        return history.size
    }

    @Synchronized
    fun recent(subId: Int, now: Long): CellChanges? {
        val history = times[subId] ?: return null
        trim(history, now)
        return history.lastOrNull()?.let { CellChanges(history.size, it) }
    }

    @Synchronized
    fun retain(ids: Set<Int>) {
        last.keys.retainAll(ids)
        times.keys.retainAll(ids)
    }

    private fun trim(history: ArrayDeque<Long>, now: Long) {
        while (
            history.isNotEmpty() && now - history.first() > PowerSavingPolicy.CELL_HISTORY_MS
        ) history.removeFirst()
    }
}
