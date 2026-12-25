package dev.simpilot

/** 回線ごとに直近の電波強度通知から取得した値。未取得の項目はすべて null とする。 */
internal data class SignalStrengthSnapshot(
    val technologyHint: String?,
    val referenceDbm: Int?,
    val rssiDbm: Int?,
    val rsrpDbm: Double?,
    val rsrqDb: Double?,
    val sinrDb: Double?,
    val cqi: Int?,
    val timingAdvance: Int?,
    val observedAtElapsed: Long,
)

internal object SignalStrengthRadioFallback {
    // 各指標の有効範囲だけを採用し、Androidの未取得値（Int.MAX_VALUE）も除外する。
    fun sanitizeRsrp(value: Int): Double? = value.takeIf { it in -140..-43 }?.toDouble()

    fun sanitizeRsrq(value: Int): Double? = value.takeIf { it in -43..20 }?.toDouble()

    fun sanitizeSinr(value: Int): Double? = value.takeIf { it in -23..40 }?.toDouble()

    fun sanitizeRssi(value: Int): Int? = value.takeIf { it in -113..-51 }

    fun sanitizeCqi(value: Int): Int? = value.takeIf { it in 0..15 }

    fun sanitizeTimingAdvance(value: Int): Int? = value.takeIf { it in 0..1282 }

    fun sanitizeDbm(value: Int): Int? = value.takeIf { it in -150..-30 }

    fun merge(
        netMonster: RadioMetrics?,
        fallback: SignalStrengthSnapshot?,
        networkType: String,
        inService: Boolean,
    ): RadioMetrics? {
        if (fallback == null) return netMonster
        if (
            netMonster == null &&
                fallback.rsrpDbm == null &&
                fallback.rsrqDb == null &&
                fallback.sinrDb == null &&
                fallback.cqi == null &&
                fallback.referenceDbm == null
        )
            return null

        val radio =
            netMonster
                ?: RadioMetrics(
                    technology = fallback.technologyHint ?: networkType,
                    primaryConnected = inService,
                    servingCellCount = if (inService) 1 else 0,
                    neighboringCellCount = 0,
                    secondaryCellCount = 0,
                    observedAtElapsed = fallback.observedAtElapsed,
                )
        return radio.copy(
            referenceDbm = radio.referenceDbm ?: fallback.referenceDbm,
            rssiDbm = radio.rssiDbm ?: fallback.rssiDbm,
            rsrpDbm = radio.rsrpDbm ?: fallback.rsrpDbm,
            rsrqDb = radio.rsrqDb ?: fallback.rsrqDb,
            sinrDb = radio.sinrDb ?: fallback.sinrDb,
            cqi = radio.cqi ?: fallback.cqi,
            timingAdvance = radio.timingAdvance ?: fallback.timingAdvance,
        )
    }
}
