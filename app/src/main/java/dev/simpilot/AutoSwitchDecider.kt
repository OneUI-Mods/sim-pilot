package dev.simpilot

data class QualitySample(
    val inService: Boolean,
    val serviceStateKnown: Boolean,
    val signalLevel: Int,
    val dbm: Int?,
    val validated: Boolean,
    val latencyMs: Long?,
    val speedKbps: Long?,
    val rsrqDb: Double? = null,
    val sinrDb: Double? = null,
    val radioPenalty: Int = 0,
    val radioCapacityScore: Int? = null,
    val radioConfidence: Int = 0,
    val radioReasons: List<String> = emptyList(),
    val latencyProbeFailed: Boolean = false,
    val speedProbeFailed: Boolean = false,
    val connectivityProbeFailed: Boolean = false,
) {
    val latencyStatus: LatencyStatus
        get() =
            when {
                latencyProbeFailed || connectivityProbeFailed -> LatencyStatus.FAILED
                latencyMs != null -> LatencyStatus.SUCCESS
                else -> LatencyStatus.UNMEASURED
            }
}

enum class LatencyStatus {
    SUCCESS,
    UNMEASURED,
    FAILED,
}

enum class QualityVerdict {
    GOOD,
    DEGRADED,
    BAD,
    INCONCLUSIVE,
}

data class QualityAssessment(
    val verdict: QualityVerdict,
    val score: Int,
    val reasons: List<String>,
    val connectivityFailure: Boolean = false,
    val activeDegradation: Boolean = false,
) {
    val measuredDegradation: Boolean
        get() = needsRapidRecheck && (activeDegradation || connectivityFailure)

    val needsRapidRecheck: Boolean
        get() = verdict == QualityVerdict.BAD || verdict == QualityVerdict.DEGRADED
}

object AutoSwitchDecider {
    private const val QUOTA_BALANCE_STABILITY_MS = 15L * 60_000L
    private const val DISRUPTIVE_QUOTA_STABILITY_MS = 30L * 60_000L

    fun assess(sample: QualitySample, config: MonitorConfig): QualityAssessment {
        if (sample.serviceStateKnown && !sample.inService) {
            return QualityAssessment(
                QualityVerdict.BAD,
                100,
                listOf("圏外"),
                connectivityFailure = true,
                activeDegradation = true,
            )
        }
        val activeProbeSucceeded = sample.latencyMs != null || sample.speedKbps != null
        // OSのVALIDATED反映が遅れていても、実測プローブが成功していれば通信可能とみなす
        if (!sample.validated && !activeProbeSucceeded) {
            return QualityAssessment(
                QualityVerdict.BAD,
                90,
                listOf("インターネット未検証"),
                connectivityFailure = true,
                activeDegradation = true,
            )
        }

        val reasons = mutableListOf<String>()
        var score =
            signalPenalty(sample, config).also { penalty ->
                if (penalty > 0)
                    reasons += "電波 ${sample.dbm?.let { "$it dBm" } ?: "${sample.signalLevel}/4"}"
            }

        val radioQualityPenalty = radioQualityPenalty(sample.rsrqDb, sample.sinrDb)
        score += radioQualityPenalty
        if (sample.rsrqDb != null && rsrqPenalty(sample.rsrqDb) > 0) {
            reasons += "電波品質 RSRQ ${"%.1f".format(sample.rsrqDb)}dB"
        }
        if (sample.sinrDb != null && sinrPenalty(sample.sinrDb) > 0) {
            reasons += "雑音比 SINR ${"%.1f".format(sample.sinrDb)}dB"
        }

        val radioStructurePenalty = sample.radioPenalty.coerceIn(0, 28)
        score += radioStructurePenalty
        if (radioStructurePenalty > 0) reasons += sample.radioReasons.ifEmpty { listOf("無線構成") }

        var activeDegradation = false
        var connectivityFailure = false

        sample.latencyMs?.let { latency ->
            val threshold = config.latencyThresholdMs.coerceAtLeast(100)
            val penalty =
                when {
                    latency > threshold * 2L -> 38
                    latency > threshold -> 25
                    latency > threshold * 2L / 3L -> 12
                    latency > threshold / 2L -> 6
                    else -> 0
                }
            score += penalty
            if (penalty > 0) {
                reasons += "遅延 ${latency}ms"
                if (penalty >= 12) activeDegradation = true
            }
        }

        sample.speedKbps?.let { speed ->
            val target = config.speedThresholdKbps.coerceAtLeast(500)
            val penalty =
                when {
                    speed < 128 -> 55
                    speed < target / 10L -> 48
                    speed < target / 5L -> 38
                    speed < target / 2L -> 26
                    speed < target -> 14
                    else -> 0
                }
            score += penalty
            if (penalty > 0) {
                reasons += "速度 ${speed}kbps"
                activeDegradation = true
            }
        }

        // 実測プローブ自体が失敗した場合、無ペナルティで高評価扱いになる誤判定を防ぐ
        if (
            (sample.latencyProbeFailed && sample.speedProbeFailed) || sample.connectivityProbeFailed
        ) {
            score = maxOf(score + 45, 85)
            connectivityFailure = true
            activeDegradation = true
            reasons += "疎通プローブ失敗"
        } else if (sample.latencyProbeFailed && sample.speedKbps == null) {
            score += 32
            activeDegradation = true
            reasons += "遅延プローブ失敗"
        } else if (
            sample.speedProbeFailed &&
                (sample.latencyMs == null || sample.latencyMs > config.latencyThresholdMs)
        ) {
            score += 30
            activeDegradation = true
            reasons += "速度プローブ失敗"
        }

        val verdict =
            when {
                connectivityFailure || score >= 45 -> QualityVerdict.BAD
                score >= 20 -> QualityVerdict.DEGRADED
                sample.latencyMs == null && sample.speedKbps == null && score == 0 ->
                    QualityVerdict.INCONCLUSIVE
                else -> QualityVerdict.GOOD
            }
        return QualityAssessment(
            verdict = verdict,
            score = score.coerceAtMost(100),
            reasons = reasons,
            connectivityFailure = connectivityFailure,
            activeDegradation = activeDegradation,
        )
    }

    fun evaluate(sample: QualitySample, config: MonitorConfig): QualityVerdict =
        assess(sample, config).verdict

    fun isBad(sample: QualitySample, config: MonitorConfig): Boolean =
        evaluate(sample, config) == QualityVerdict.BAD

    fun canUseAlternate(line: SimLine): Boolean =
        (!line.serviceStateKnown || line.inService) &&
            (line.signalLevel < 0 || line.signalLevel >= 1)

    fun shouldSwitchDirectly(
        current: QualityAssessment,
        candidate: QualityAssessment,
        currentSample: QualitySample,
        candidateSample: QualitySample,
        consecutiveThresholdReached: Boolean,
        quotaEligible: Boolean,
    ): Boolean {
        if (candidateSample.latencyStatus != LatencyStatus.SUCCESS) return false
        val recovery = consecutiveThresholdReached && current.measuredDegradation
        val balance =
            quotaEligible &&
                current.verdict == QualityVerdict.GOOD &&
                candidate.verdict == QualityVerdict.GOOD
        if (!recovery && !balance) return false
        return shouldPreferCandidate(current, candidate, currentSample, candidateSample, balance)
    }

    fun shouldPreferCandidate(
        current: QualityAssessment,
        candidate: QualityAssessment,
        currentSample: QualitySample,
        candidateSample: QualitySample,
        quotaAdvantage: Boolean = false,
    ): Boolean {
        if (candidate.connectivityFailure || candidateSample.latencyStatus == LatencyStatus.FAILED)
            return false
        if (current.connectivityFailure) return true

        // 現在SIMの遅延・速度プローブがいずれも未取得/失敗で、候補SIMは実測疎通できた場合は候補を優先する
        val currentUnreachable = currentSample.latencyMs == null && currentSample.speedKbps == null
        val candidateReachable =
            candidateSample.latencyMs != null || candidateSample.speedKbps != null
        if (currentUnreachable && candidateReachable && current.verdict != QualityVerdict.GOOD) {
            return true
        }

        if (candidate.score + 12 <= current.score) return true
        if (candidate.verdict == QualityVerdict.BAD) return false

        val signalGain =
            when {
                currentSample.dbm != null && candidateSample.dbm != null ->
                    candidateSample.dbm - currentSample.dbm
                else -> (candidateSample.signalLevel - currentSample.signalLevel) * 6
            }
        val latencyClearlyBetter =
            currentSample.latencyMs != null &&
                candidateSample.latencyMs != null &&
                candidateSample.latencyMs + 100L <= currentSample.latencyMs &&
                candidateSample.latencyMs * 3L <= currentSample.latencyMs * 2L
        // 現在SIMの速度が未測定の片側比較では、電波と遅延が明確に優位な候補を速度ペナルティだけで落とさない
        if (
            current.verdict != QualityVerdict.GOOD &&
                currentSample.speedKbps == null &&
                candidateSample.speedKbps != null &&
                candidateSample.speedKbps >= 1_000L &&
                signalGain >= 6 &&
                latencyClearlyBetter
        ) {
            return true
        }
        val speedGain =
            currentSample.speedKbps?.let { currentSpeed ->
                candidateSample.speedKbps?.let { candidateSpeed ->
                    candidateSpeed >= currentSpeed * 3 / 2
                }
            } == true
        if (current.verdict != QualityVerdict.GOOD && signalGain >= 6 && speedGain) return true
        val capacityGain =
            currentSample.radioCapacityScore?.let { currentCapacity ->
                candidateSample.radioCapacityScore?.let { candidateCapacity ->
                    candidateCapacity - currentCapacity
                }
            }
        val radioEvidenceStrong =
            currentSample.radioConfidence >= 50 && candidateSample.radioConfidence >= 50
        if (
            current.verdict != QualityVerdict.GOOD &&
                radioEvidenceStrong &&
                capacityGain != null &&
                capacityGain >= 18 &&
                candidate.score <= current.score + 3 &&
                signalGain >= -3
        )
            return true
        return quotaAdvantage &&
            current.verdict == QualityVerdict.GOOD &&
            candidate.verdict == QualityVerdict.GOOD &&
            candidate.score <= current.score + 3 &&
            (capacityGain == null || capacityGain >= -12)
    }

    fun shouldTryQuotaBalance(
        current: QualityAssessment,
        candidate: SimLine,
        config: MonitorConfig,
        quotaAdvantage: Boolean,
        millisSinceSwitch: Long,
        disruptiveSwitchRequired: Boolean = false,
    ): Boolean {
        if (!quotaAdvantage || current.verdict != QualityVerdict.GOOD) return false
        val requiredStabilityMs =
            if (disruptiveSwitchRequired) DISRUPTIVE_QUOTA_STABILITY_MS
            else QUOTA_BALANCE_STABILITY_MS
        if (millisSinceSwitch < requiredStabilityMs) return false
        candidate.radio?.let {
            if (
                radioQualityPenalty(it.rsrqDb, it.sinrDb) >= 20 ||
                    RadioIntelligence.assess(it).penalty >= 12
            )
                return false
        }
        val signalMargin = if (disruptiveSwitchRequired) 10 else 6
        return candidate.dbm?.let { it > config.weakSignalDbm + signalMargin }
            ?: (candidate.signalLevel >= 3)
    }

    fun shouldTryQualityRecovery(
        current: QualityAssessment,
        currentLine: SimLine,
        candidate: SimLine,
        config: MonitorConfig,
        consecutiveThresholdReached: Boolean,
    ): Boolean {
        if (!consecutiveThresholdReached || !current.measuredDegradation) return false
        if (current.connectivityFailure) return canUseAlternate(candidate)

        val candidateDbm = candidate.dbm
        val currentDbm = currentLine.dbm
        val currentRadioPenalty =
            currentLine.radio?.let { radioQualityPenalty(it.rsrqDb, it.sinrDb) }
        val candidateRadioPenalty =
            candidate.radio?.let { radioQualityPenalty(it.rsrqDb, it.sinrDb) }
        val qualityClearlyBetter =
            currentRadioPenalty != null &&
                candidateRadioPenalty != null &&
                candidateRadioPenalty + 10 <= currentRadioPenalty
        val currentIntelligence = RadioIntelligence.assess(currentLine.radio)
        val candidateIntelligence = RadioIntelligence.assess(candidate.radio)
        val structureClearlyBetter =
            currentIntelligence.confidence >= 50 &&
                candidateIntelligence.confidence >= 50 &&
                (candidateIntelligence.penalty + 8 <= currentIntelligence.penalty ||
                    candidateIntelligence.capacityScore >= currentIntelligence.capacityScore + 18)

        // DEGRADED（中程度の悪化）では、候補の電波が明確に優位な場合のみ一時切替を許可する
        val isSevere = current.verdict == QualityVerdict.BAD
        if (candidateDbm != null) {
            val minCandidateDbm = if (isSevere) config.weakSignalDbm else config.weakSignalDbm + 4
            if (candidateDbm <= minCandidateDbm) return false
            if (!isSevere) {
                val signalClearlyBetter = currentDbm != null && candidateDbm >= currentDbm + 6
                return signalClearlyBetter || qualityClearlyBetter || structureClearlyBetter
            }
            return currentDbm == null ||
                candidateDbm >= currentDbm - 6 ||
                qualityClearlyBetter ||
                structureClearlyBetter
        }
        if (!isSevere) {
            return candidate.signalLevel >= 3 &&
                (currentLine.signalLevel < 0 ||
                    candidate.signalLevel >= currentLine.signalLevel + 1 ||
                    qualityClearlyBetter ||
                    structureClearlyBetter)
        }
        return candidate.signalLevel >= 2 &&
            (currentLine.signalLevel < 0 ||
                candidate.signalLevel >= currentLine.signalLevel - 1 ||
                qualityClearlyBetter ||
                structureClearlyBetter)
    }

    fun radioQualityPenalty(rsrqDb: Double?, sinrDb: Double?): Int =
        (rsrqDb?.let(::rsrqPenalty).orZero() + sinrDb?.let(::sinrPenalty).orZero()).coerceAtMost(24)

    private fun rsrqPenalty(rsrqDb: Double): Int =
        when {
            rsrqDb <= -18.0 -> 16
            rsrqDb <= -15.0 -> 10
            rsrqDb <= -12.0 -> 5
            else -> 0
        }

    private fun sinrPenalty(sinrDb: Double): Int =
        when {
            sinrDb <= 0.0 -> 18
            sinrDb <= 5.0 -> 12
            sinrDb <= 10.0 -> 6
            else -> 0
        }

    private fun Int?.orZero(): Int = this ?: 0

    private fun signalPenalty(sample: QualitySample, config: MonitorConfig): Int {
        sample.dbm?.let { dbm ->
            return when {
                dbm <= -125 -> 60
                dbm <= -120 -> 45
                dbm <= config.weakSignalDbm -> 32
                // 屋内などで日常的に出る -109〜-113 dBm 単独で DEGRADED(20) を踏まないよう抑制する
                dbm <= config.weakSignalDbm + 5 -> 14
                dbm <= config.weakSignalDbm + 12 -> 6
                else -> 0
            }
        }
        return when (sample.signalLevel) {
            0 -> 55
            1 -> 32
            2 -> 14
            else -> 0
        }
    }
}
