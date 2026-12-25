package dev.simpilot

internal data class NrSignalCandidate(
    val ssRsrp: Int = Int.MAX_VALUE,
    val csiRsrp: Int = Int.MAX_VALUE,
    val ssRsrq: Int = Int.MAX_VALUE,
    val csiRsrq: Int = Int.MAX_VALUE,
    val ssSinr: Int = Int.MAX_VALUE,
    val csiSinr: Int = Int.MAX_VALUE,
    val dbm: Int = Int.MAX_VALUE,
)

internal data class LteSignalCandidate(
    val rsrp: Int = Int.MAX_VALUE,
    val rsrq: Int = Int.MAX_VALUE,
    val rssnr: Int = Int.MAX_VALUE,
    val rssi: Int = Int.MAX_VALUE,
    val cqi: Int = Int.MAX_VALUE,
    val timingAdvance: Int = Int.MAX_VALUE,
    val dbm: Int = Int.MAX_VALUE,
)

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

    private val NrSignalCandidate.rsrp: Double?
        get() = sanitizeRsrp(ssRsrp) ?: sanitizeRsrp(csiRsrp)

    private val NrSignalCandidate.rsrq: Double?
        get() = sanitizeRsrq(ssRsrq) ?: sanitizeRsrq(csiRsrq)

    private val NrSignalCandidate.sinr: Double?
        get() = sanitizeSinr(ssSinr) ?: sanitizeSinr(csiSinr)

    fun fromCandidates(
        nrCandidates: List<NrSignalCandidate>,
        lteCandidates: List<LteSignalCandidate>,
        otherDbms: List<Int>,
        networkType: String,
        observedAtElapsed: Long,
    ): SignalStrengthSnapshot {
        // 方式ごとにRSRPがある最初のセルを優先し、なければ他の電波指標で選ぶ。
        val validNr =
            nrCandidates.firstOrNull { it.rsrp != null }
                ?: nrCandidates.firstOrNull {
                    it.rsrq != null || it.sinr != null || sanitizeDbm(it.dbm) != null
                }
        // 全項目が未取得のダミーセルや、タイミングアドバンスしかないセルは除外する。
        val validLte =
            lteCandidates.firstOrNull { sanitizeRsrp(it.rsrp) != null }
                ?: lteCandidates.firstOrNull {
                    sanitizeRsrq(it.rsrq) != null ||
                        sanitizeSinr(it.rssnr) != null ||
                        sanitizeRssi(it.rssi) != null ||
                        sanitizeCqi(it.cqi) != null ||
                        sanitizeDbm(it.dbm) != null
                }
        val hasValidNr = validNr != null
        val hasValidLte = validLte != null
        val rsrp = validNr?.rsrp ?: validLte?.rsrp?.let(::sanitizeRsrp)
        return SignalStrengthSnapshot(
            technologyHint =
                when {
                    networkType == "5G+" -> "5G+"
                    hasValidNr && hasValidLte -> "5G NSA"
                    hasValidNr -> "5G"
                    hasValidLte && networkType == "4G+" -> "4G+"
                    hasValidLte -> "4G"
                    else -> null
                },
            referenceDbm =
                rsrp?.toInt()
                    ?: validNr?.dbm?.let(::sanitizeDbm)
                    ?: validLte?.dbm?.let(::sanitizeDbm)
                    ?: otherDbms.firstNotNullOfOrNull(::sanitizeDbm),
            rssiDbm = validLte?.rssi?.let(::sanitizeRssi),
            rsrpDbm = rsrp,
            rsrqDb = validNr?.rsrq ?: validLte?.rsrq?.let(::sanitizeRsrq),
            sinrDb = validNr?.sinr ?: validLte?.rssnr?.let(::sanitizeSinr),
            cqi = validLte?.cqi?.let(::sanitizeCqi),
            timingAdvance = validLte?.timingAdvance?.let(::sanitizeTimingAdvance),
            observedAtElapsed = observedAtElapsed,
        )
    }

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
