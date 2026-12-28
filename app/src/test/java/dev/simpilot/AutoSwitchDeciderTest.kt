package dev.simpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSwitchDeciderTest {
    private val config =
        MonitorConfig(latencyThresholdMs = 1200, speedThresholdKbps = 5_000, weakSignalDbm = -114)

    private fun sample(
        inService: Boolean = true,
        known: Boolean = true,
        level: Int = 4,
        dbm: Int? = -90,
        validated: Boolean = true,
        latency: Long? = 80,
        speed: Long? = 5_000,
    ) = QualitySample(inService, known, level, dbm, validated, latency, speed)

    private fun line(dbm: Int? = -100, level: Int = 3, radio: RadioMetrics? = null) =
        SimLine(
            subId = 5,
            slotIndex = 0,
            displayName = "candidate",
            carrierName = "candidate",
            signalLevel = level,
            dbm = dbm,
            inService = true,
            serviceStateKnown = true,
            radio = radio,
        )

    private fun radio(rsrq: Double, sinr: Double) =
        RadioMetrics(
            technology = "4G",
            primaryConnected = true,
            servingCellCount = 1,
            neighboringCellCount = 0,
            secondaryCellCount = 0,
            referenceDbm = -100,
            rsrpDbm = -100.0,
            rsrqDb = rsrq,
            sinrDb = sinr,
            observedAtElapsed = 1,
        )

    @Test
    fun healthySampleStays() {
        assertFalse(AutoSwitchDecider.isBad(sample(), config))
    }

    @Test
    fun slowSampleFails() {
        assertTrue(AutoSwitchDecider.isBad(sample(speed = 200), config))
    }

    @Test
    fun unvalidatedNetworkFails() {
        assertTrue(
            AutoSwitchDecider.isBad(
                sample(validated = false, latency = null, speed = null),
                config,
            ),
        )
    }

    @Test
    fun validatedNetworkWithTemporaryProbeFailureIsInconclusive() {
        assertEquals(
            QualityVerdict.INCONCLUSIVE,
            AutoSwitchDecider.evaluate(sample(latency = null, speed = null), config),
        )
    }

    @Test
    fun goodSpeedCompensatesForMissingLatencyProbe() {
        assertEquals(
            QualityVerdict.GOOD,
            AutoSwitchDecider.evaluate(sample(latency = null, speed = 5_000), config),
        )
    }

    @Test
    fun slowSpeedStillFailsWhenLatencyProbeIsMissing() {
        assertEquals(
            QualityVerdict.BAD,
            AutoSwitchDecider.evaluate(sample(latency = null, speed = 200), config),
        )
    }

    @Test
    fun unknownServiceStateDoesNotOverrideHealthyMeasurements() {
        assertEquals(
            QualityVerdict.GOOD,
            AutoSwitchDecider.evaluate(
                sample(
                    inService = false,
                    known = false,
                    level = -1,
                    dbm = null,
                    latency = 40,
                    speed = 5_000,
                ),
                config,
            ),
        )
    }

    @Test
    fun confirmedOutOfServiceStillFails() {
        assertEquals(
            QualityVerdict.BAD,
            AutoSwitchDecider.evaluate(
                sample(inService = false, known = true, latency = 40, speed = 5_000),
                config,
            ),
        )
    }

    @Test
    fun minus114DbmIsPenalized() {
        val result = AutoSwitchDecider.assess(sample(dbm = -114), config)
        assertEquals(QualityVerdict.DEGRADED, result.verdict)
        assertTrue(result.score >= 32)
    }

    @Test
    fun oneMbpsIsNotTreatedAsFullyHealthy() {
        assertEquals(
            QualityVerdict.DEGRADED,
            AutoSwitchDecider.evaluate(sample(speed = 1_000), config),
        )
    }

    @Test
    fun weakAndSlowBecomesBad() {
        assertEquals(
            QualityVerdict.BAD,
            AutoSwitchDecider.evaluate(sample(dbm = -116, speed = 1_000), config),
        )
    }

    @Test
    fun poorRsrqAndSinrDegradeAnOtherwiseFastConnection() {
        val result = AutoSwitchDecider.assess(sample().copy(rsrqDb = -19.0, sinrDb = 0.0), config)
        assertEquals(QualityVerdict.DEGRADED, result.verdict)
        assertEquals(24, result.score)
        assertEquals(listOf(QualityReason.Rsrq(-19.0), QualityReason.Sinr(0.0)), result.reasons)
    }

    @Test
    fun narrowBandwidthAndLowCqiAffectOverallVerdict() {
        val result =
            AutoSwitchDecider.assess(
                sample()
                    .copy(
                        radioPenalty = 22,
                        radioCapacityScore = 24,
                        radioConfidence = 90,
                        radioReasons = listOf(RadioReason.Bandwidth(5_000), RadioReason.Cqi(3)),
                    ),
                config,
            )
        assertEquals(QualityVerdict.DEGRADED, result.verdict)
        assertEquals(22, result.score)
        assertEquals(listOf(RadioReason.Bandwidth(5_000), RadioReason.Cqi(3)), result.reasons)
    }

    @Test
    fun theoreticalCapacityAloneDoesNotMoveHealthyConnection() {
        val current = sample().copy(radioCapacityScore = 30, radioConfidence = 90)
        val candidate = sample().copy(radioCapacityScore = 75, radioConfidence = 90)
        assertFalse(
            AutoSwitchDecider.shouldPreferCandidate(
                AutoSwitchDecider.assess(current, config),
                AutoSwitchDecider.assess(candidate, config),
                current,
                candidate,
            ),
        )
    }

    @Test
    fun strongRadioHeadroomCanBreakADegradedTie() {
        val current =
            sample()
                .copy(
                    radioPenalty = 20,
                    radioCapacityScore = 28,
                    radioConfidence = 90,
                )
        val candidate =
            sample()
                .copy(
                    radioPenalty = 10,
                    radioCapacityScore = 62,
                    radioConfidence = 90,
                )
        assertTrue(
            AutoSwitchDecider.shouldPreferCandidate(
                AutoSwitchDecider.assess(current, config),
                AutoSwitchDecider.assess(candidate, config),
                current,
                candidate,
            ),
        )
    }

    @Test
    fun quotaDoesNotProbeCandidateWithBadRadioQuality() {
        val current = AutoSwitchDecider.assess(sample(), config)
        assertFalse(
            AutoSwitchDecider.shouldTryQuotaBalance(
                current,
                line(dbm = -100, radio = radio(rsrq = -19.0, sinr = 0.0)),
                config,
                quotaAdvantage = true,
                millisSinceSwitch = 30L * 60_000L,
            ),
        )
    }

    @Test
    fun clearlyBetterRsrqAndSinrCanJustifyRecoveryProbe() {
        val currentSample = sample(dbm = -100, speed = 2_000).copy(rsrqDb = -19.0, sinrDb = 0.0)
        assertTrue(
            AutoSwitchDecider.shouldTryQualityRecovery(
                current = AutoSwitchDecider.assess(currentSample, config),
                currentLine = line(dbm = -100, radio = radio(rsrq = -19.0, sinr = 0.0)),
                candidate = line(dbm = -107, radio = radio(rsrq = -10.0, sinr = 18.0)),
                config = config,
                consecutiveThresholdReached = true,
            ),
        )
    }

    @Test
    fun badCandidateDoesNotWinOnSignalAndSpeedWhileOverallScoreIsWorse() {
        val currentSample = sample(dbm = -114, latency = 64, speed = 1_132)
        val candidateSample = sample(dbm = -97, latency = 3_226, speed = 2_334)
        val current = AutoSwitchDecider.assess(currentSample, config)
        val candidate = AutoSwitchDecider.assess(candidateSample, config)

        assertEquals(QualityVerdict.BAD, current.verdict)
        assertEquals(QualityVerdict.BAD, candidate.verdict)
        assertTrue(candidate.score > current.score)
        assertFalse(
            AutoSwitchDecider.shouldPreferCandidate(
                current,
                candidate,
                currentSample,
                candidateSample,
            ),
        )
    }

    @Test
    fun clearlyLowerScoreCanStillRecoverFromOneBadConnectionToAnother() {
        val currentSample = sample(dbm = -101, latency = 2_971, speed = 188)
        val candidateSample = sample(dbm = -115, latency = 349, speed = 1_649)

        assertTrue(
            AutoSwitchDecider.shouldPreferCandidate(
                AutoSwitchDecider.assess(currentSample, config),
                AutoSwitchDecider.assess(candidateSample, config),
                currentSample,
                candidateSample,
            ),
        )
    }

    @Test
    fun clearlyFasterAndStrongerCandidateWins() {
        val currentSample = sample(dbm = -118, speed = 500, latency = 700)
        val candidateSample = sample(dbm = -100, speed = 5_000, latency = 100)
        assertTrue(
            AutoSwitchDecider.shouldPreferCandidate(
                AutoSwitchDecider.assess(currentSample, config),
                AutoSwitchDecider.assess(candidateSample, config),
                currentSample,
                candidateSample,
            ),
        )
    }

    @Test
    fun quotaOnlyBreaksTieBetweenHealthyConnections() {
        val currentSample = sample(speed = 7_000)
        val candidateSample = sample(dbm = -92, speed = 6_000)
        assertTrue(
            AutoSwitchDecider.shouldPreferCandidate(
                AutoSwitchDecider.assess(currentSample, config),
                AutoSwitchDecider.assess(candidateSample, config),
                currentSample,
                candidateSample,
                quotaAdvantage = true,
            ),
        )
    }

    @Test
    fun unavailableCandidateNeverWinsForQuota() {
        val currentSample = sample()
        val candidateSample = sample(validated = false, latency = null, speed = null)
        assertFalse(
            AutoSwitchDecider.shouldPreferCandidate(
                AutoSwitchDecider.assess(currentSample, config),
                AutoSwitchDecider.assess(candidateSample, config),
                currentSample,
                candidateSample,
                quotaAdvantage = true,
            ),
        )
    }

    @Test
    fun quotaDoesNotTriggerWhileCurrentConnectionIsDegraded() {
        val current = AutoSwitchDecider.assess(sample(speed = 2_483), config)
        assertFalse(
            AutoSwitchDecider.shouldTryQuotaBalance(current, line(), config, true, 30L * 60_000L),
        )
    }

    @Test
    fun quotaDoesNotProbeWeakCandidate() {
        val current = AutoSwitchDecider.assess(sample(), config)
        assertFalse(
            AutoSwitchDecider.shouldTryQuotaBalance(
                current,
                line(dbm = -119),
                config,
                true,
                30L * 60_000L,
            ),
        )
    }

    @Test
    fun quotaWaitsForConnectionStability() {
        val current = AutoSwitchDecider.assess(sample(), config)
        assertFalse(
            AutoSwitchDecider.shouldTryQuotaBalance(current, line(), config, true, 5L * 60_000L),
        )
        assertTrue(
            AutoSwitchDecider.shouldTryQuotaBalance(current, line(), config, true, 15L * 60_000L),
        )
    }

    @Test
    fun degradedConnectionDoesNotProbeClearlyWeakerRadio() {
        val currentSample = sample(dbm = -105, speed = 2_483)
        assertFalse(
            AutoSwitchDecider.shouldTryQualityRecovery(
                current = AutoSwitchDecider.assess(currentSample, config),
                currentLine = line(dbm = -105),
                candidate = line(dbm = -119),
                config = config,
                consecutiveThresholdReached = true,
            ),
        )
    }

    @Test
    fun degradedConnectionCanProbeClearlyStrongerRadio() {
        val currentSample = sample(dbm = -121, speed = 1_000)
        assertTrue(
            AutoSwitchDecider.shouldTryQualityRecovery(
                current = AutoSwitchDecider.assess(currentSample, config),
                currentLine = line(dbm = -121),
                candidate = line(dbm = -100),
                config = config,
                consecutiveThresholdReached = true,
            ),
        )
    }

    @Test
    fun connectivityFailureStillAllowsWeakButAvailableCandidateProbe() {
        val currentSample = sample(dbm = -100, validated = false, latency = null, speed = null)
        assertTrue(
            AutoSwitchDecider.shouldTryQualityRecovery(
                current = AutoSwitchDecider.assess(currentSample, config),
                currentLine = line(dbm = -100),
                candidate = line(dbm = -119, level = 1),
                config = config,
                consecutiveThresholdReached = true,
            ),
        )
    }

    @Test
    fun yesterdayRecoveryAndTodayWeakQuotaReturnDoNotConflict() {
        val incidentConfig = config.copy(latencyThresholdMs = 600, consecutiveFailures = 2)
        val yesterdayLinemo = sample(level = 1, dbm = -121, latency = 1_467, speed = 952)
        assertTrue(
            AutoSwitchDecider.shouldTryQualityRecovery(
                current = AutoSwitchDecider.assess(yesterdayLinemo, incidentConfig),
                currentLine = line(dbm = -121, level = 1),
                candidate = line(dbm = -107, level = 3),
                config = incidentConfig,
                consecutiveThresholdReached = true,
            ),
        )

        val todayPovo = sample(level = 3, dbm = -105, latency = 108, speed = 2_483)
        val todayLinemo = line(dbm = -119, level = 1)
        val todayAssessment = AutoSwitchDecider.assess(todayPovo, incidentConfig)
        assertFalse(
            AutoSwitchDecider.shouldTryQualityRecovery(
                current = todayAssessment,
                currentLine = line(dbm = -105, level = 3),
                candidate = todayLinemo,
                config = incidentConfig,
                consecutiveThresholdReached = true,
            ),
        )
        assertFalse(
            AutoSwitchDecider.shouldTryQuotaBalance(
                current = todayAssessment,
                candidate = todayLinemo,
                config = incidentConfig,
                quotaAdvantage = true,
                millisSinceSwitch = 30L * 60_000L,
            ),
        )
    }

    @Test
    fun wifiRestoreKeepsBackgroundServiceAliveIndependently() {
        assertFalse(MonitorConfig().needsService())
        assertTrue(MonitorConfig(wifiRestoreEnabled = true).needsService())
        assertTrue(MonitorConfig(enabled = true).needsService())
    }

    @Test
    fun moderateIndoorSignalWithFastLatencyDoesNotTriggerDegradedOrSwitch() {
        // 実機ログ再現: -108〜-113 dBm かつ低遅延(33〜178ms)で不要な一時切替が連発していた事象を防ぐ
        val incidentConfig = config.copy(latencyThresholdMs = 600, consecutiveFailures = 2)
        val indoorSample = sample(dbm = -110, level = 2, latency = 42, speed = null)
        val assessment = AutoSwitchDecider.assess(indoorSample, incidentConfig)
        assertEquals(QualityVerdict.GOOD, assessment.verdict)
        assertFalse(assessment.activeDegradation)
        assertFalse(
            AutoSwitchDecider.shouldTryQualityRecovery(
                current = assessment,
                currentLine = line(dbm = -110, level = 2),
                candidate = line(dbm = -98, level = 3),
                config = incidentConfig,
                consecutiveThresholdReached = true,
            ),
        )
    }

    @Test
    fun radioOnlyDegradedWithHealthyThroughputDoesNotDisruptConnection() {
        // 電波表示が -114 dBm でも遅延・速度が健全なら通信遮断を伴う一時切替を行わない
        val sampleWithHealthySpeed = sample(dbm = -114, level = 1, latency = 50, speed = 8_000)
        val assessment = AutoSwitchDecider.assess(sampleWithHealthySpeed, config)
        assertEquals(QualityVerdict.DEGRADED, assessment.verdict)
        assertFalse(assessment.activeDegradation)
        assertFalse(
            AutoSwitchDecider.shouldTryQualityRecovery(
                current = assessment,
                currentLine = line(dbm = -114, level = 1),
                candidate = line(dbm = -95, level = 4),
                config = config,
                consecutiveThresholdReached = true,
            ),
        )
    }

    @Test
    fun activeProbeSuccessOverridesStaleUnvalidatedFlag() {
        // OSのNET_CAPABILITY_VALIDATED反映が遅れていても実測プローブが成功すれば通信不能扱いしない
        val sample = sample(dbm = -97, level = 4, validated = false, latency = 65, speed = null)
        val assessment = AutoSwitchDecider.assess(sample, config)
        assertEquals(QualityVerdict.GOOD, assessment.verdict)
        assertFalse(assessment.connectivityFailure)
    }

    @Test
    fun twoFailedDomainsTriggerLinemoRecoveryWithSpeedSkipped() {
        // 11:43〜11:45の事象を再現する。OSはLINEMOを検証済みと報告し続けていた。
        val linemo =
            sample(dbm = -116, validated = true, latency = null, speed = null)
                .copy(
                    latencyProbeFailed = true,
                    speedProbeFailed = false,
                    connectivityProbeFailed = true,
                )
        val result = AutoSwitchDecider.assess(linemo, config)
        assertTrue(result.score >= 85)
        assertEquals(QualityVerdict.BAD, result.verdict)
        assertTrue(result.connectivityFailure)
        assertTrue(result.activeDegradation)
        assertTrue(QualityReason.ConnectivityProbeFailed in result.reasons)
        assertTrue(
            AutoSwitchDecider.shouldTryQualityRecovery(
                current = result,
                currentLine = line(dbm = -116, level = 1).copy(subId = 4, displayName = "LINEMO"),
                candidate = line(dbm = -98).copy(displayName = "Povo"),
                config = config,
                consecutiveThresholdReached = true,
            ),
        )
    }

    @Test
    fun singleFailedLatencyProbeStillOnlyAddsThirtyTwoPoints() {
        val sample =
            sample(latency = null, speed = null)
                .copy(
                    latencyProbeFailed = true,
                    speedProbeFailed = false,
                    connectivityProbeFailed = false,
                )
        val result = AutoSwitchDecider.assess(sample, config)
        assertEquals(32, result.score)
        assertEquals(QualityVerdict.DEGRADED, result.verdict)
        assertEquals(listOf(QualityReason.LatencyProbeFailed), result.reasons)
        assertTrue(result.activeDegradation)
        assertFalse(result.connectivityFailure)
    }

    @Test
    fun unreachableCurrentSimLosesToWorkingCandidate() {
        // 実機ログ再現(2026-11-12 12:45): -121 dBm で遅延・速度ともに失敗した現在SIMが
        // 実測できた候補SIM(891ms, 865kbps)にスコアで勝って復帰してしまう不具合を防ぐ
        val incidentConfig = config.copy(latencyThresholdMs = 600, consecutiveFailures = 2)
        val deadCurrent =
            sample(dbm = -121, level = 1, latency = null, speed = null)
                .copy(latencyProbeFailed = true, speedProbeFailed = true)
        val workingCandidate = sample(dbm = -108, level = 2, latency = 891, speed = 865)
        val currentAssessment = AutoSwitchDecider.assess(deadCurrent, incidentConfig)
        val candidateAssessment = AutoSwitchDecider.assess(workingCandidate, incidentConfig)

        assertTrue(currentAssessment.connectivityFailure)
        assertTrue(currentAssessment.score >= 85)
        assertTrue(
            AutoSwitchDecider.shouldPreferCandidate(
                currentAssessment,
                candidateAssessment,
                deadCurrent,
                workingCandidate,
            ),
        )
    }

    @Test
    fun strongerAndFasterLatencyCandidateBeatsUnmeasuredSpeedCurrent() {
        // 実機ログ再現(2026-10-16 08:30): 現在SIMの速度未測定で片側比較になった場合でも、
        // 電波と遅延が明確に優位な候補を不当に落とさない
        val incidentConfig = config.copy(latencyThresholdMs = 600)
        val currentSample = sample(dbm = -109, level = 2, latency = 362, speed = null)
        val candidateSample = sample(dbm = -97, level = 4, latency = 194, speed = 1_821)
        val currentAssessment = AutoSwitchDecider.assess(currentSample, incidentConfig)
        val candidateAssessment = AutoSwitchDecider.assess(candidateSample, incidentConfig)

        assertTrue(
            AutoSwitchDecider.shouldPreferCandidate(
                currentAssessment,
                candidateAssessment,
                currentSample,
                candidateSample,
            ),
        )
    }

    @Test
    fun disruptiveQuotaTrialRequiresLongerStabilityAndStrongerCandidate() {
        val current = AutoSwitchDecider.assess(sample(), config)
        // 非破壊プローブなら15分・-107 dBmで可
        assertTrue(
            AutoSwitchDecider.shouldTryQuotaBalance(
                current = current,
                candidate = line(dbm = -106),
                config = config,
                quotaAdvantage = true,
                millisSinceSwitch = 15L * 60_000L,
                disruptiveSwitchRequired = false,
            ),
        )
        // 一時切替が必要なDSDS環境では30分安定＋より強い電波（>-104 dBm）を要求する
        assertFalse(
            AutoSwitchDecider.shouldTryQuotaBalance(
                current = current,
                candidate = line(dbm = -106),
                config = config,
                quotaAdvantage = true,
                millisSinceSwitch = 20L * 60_000L,
                disruptiveSwitchRequired = true,
            ),
        )
        assertTrue(
            AutoSwitchDecider.shouldTryQuotaBalance(
                current = current,
                candidate = line(dbm = -98),
                config = config,
                quotaAdvantage = true,
                millisSinceSwitch = 30L * 60_000L,
                disruptiveSwitchRequired = true,
            ),
        )
    }

    private fun direct(
        current: QualitySample,
        candidate: QualitySample,
        failures: Int,
        quota: Boolean,
    ): Boolean =
        AutoSwitchDecider.shouldSwitchDirectly(
            AutoSwitchDecider.assess(current, config),
            AutoSwitchDecider.assess(candidate, config),
            current,
            candidate,
            failures >= config.consecutiveFailures,
            quota,
        )

    @Test
    fun stableGoodPairWithQuotaAdvantageSwitchesWithoutFailures() {
        val current = sample()
        val candidate = sample(dbm = -92)
        val eligible =
            AutoSwitchDecider.shouldTryQuotaBalance(
                AutoSwitchDecider.assess(current, config),
                line(),
                config,
                true,
                15 * 60_000L,
            )
        assertTrue(eligible)
        assertTrue(direct(current, candidate, 0, eligible))
        assertFalse(direct(current, candidate, 0, false))
        assertFalse(direct(current, candidate.copy(dbm = -126), 0, eligible))
    }

    @Test
    fun severeSignalLossAloneCannotTriggerDirectFailover() {
        val weak = sample(dbm = -126, latency = 60, speed = 8_000)
        assertEquals(QualityVerdict.BAD, AutoSwitchDecider.evaluate(weak, config))
        assertFalse(direct(weak, sample(), 10, false))
        assertTrue(direct(weak.copy(speedKbps = 80), sample(), 3, false))
    }

    @Test
    fun failedOrUnmeasuredCandidateCannotWinEvenDuringOutage() {
        val current = sample(inService = false)
        val unmeasured = sample(validated = true, latency = null, speed = null)
        val failed = unmeasured.copy(latencyProbeFailed = true)
        assertEquals(LatencyStatus.UNMEASURED, unmeasured.latencyStatus)
        assertEquals(LatencyStatus.FAILED, failed.latencyStatus)
        assertEquals(LatencyStatus.SUCCESS, sample().latencyStatus)
        assertFalse(direct(current, failed, 3, false))
        assertFalse(direct(current, unmeasured, 3, false))
        assertTrue(direct(current, sample(), 3, false))
    }
}
