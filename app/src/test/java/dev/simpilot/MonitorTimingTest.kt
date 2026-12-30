package dev.simpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitorTimingTest {
    @Test
    fun earlierRealtimeEventReplacesPeriodicDeadline() {
        assertTrue(MonitorTiming.shouldReplace(existingDeadline = 30_000, candidateDeadline = 250))
    }

    @Test
    fun laterEventDoesNotPostponeExistingCheck() {
        assertFalse(MonitorTiming.shouldReplace(existingDeadline = 250, candidateDeadline = 500))
    }

    @Test
    fun degradedConnectionUsesRapidConfirmation() {
        assertEquals(
            3_000,
            MonitorTiming.nextDelayMs(
                configuredIntervalMs = 30_000,
                enabled = true,
                badSamples = 1,
                requiredBadSamples = 3,
            ),
        )
    }

    @Test
    fun normalSamplesUseConfiguredIntervalAndPersistentDegradationStaysRapid() {
        assertEquals(30_000, MonitorTiming.nextDelayMs(30_000, true, 0, 3))
        assertEquals(3_000, MonitorTiming.nextDelayMs(30_000, true, 3, 3))
        assertEquals(30_000, MonitorTiming.nextDelayMs(30_000, false, 1, 3))
    }

    @Test
    fun qualityRecoveryUsesBoundedSettleTimeoutAndQuotaTrialStaysShort() {
        assertEquals(12_000, MonitorTiming.comparisonSettleTimeoutMs(qualityRecovery = true))
        assertEquals(7_000, MonitorTiming.comparisonSettleTimeoutMs(qualityRecovery = false))
    }

    @Test
    fun onlyOutageRecoveryExtendsTheSettleWindow() {
        assertEquals(
            15_000L,
            MonitorTiming.comparisonSettleTimeoutMs(
                qualityRecovery = true,
                currentConnectivityFailure = true,
            ),
        )
        assertEquals(12_000L, MonitorTiming.comparisonSettleTimeoutMs(true, false))
        assertEquals(7_000L, MonitorTiming.comparisonSettleTimeoutMs(false, true))
    }

    @Test
    fun mobilityMonitoringBoundsOnlyPowerSavingChecksAwayFromWifi() {
        fun delay(interval: Long, enabled: Boolean = false, wifiStable: Boolean = false) =
            MonitorTiming.nextDelayMs(
                configuredIntervalMs = interval,
                enabled = enabled,
                badSamples = 0,
                requiredBadSamples = 3,
                wifiRestoreOnly = !enabled,
                wifiStable = wifiStable,
                watchMobility = true,
            )

        assertEquals(15_000L, delay(15_000L))
        assertEquals(20_000L, delay(30_000L))
        assertEquals(20_000L, delay(120_000L))
        assertEquals(300_000L, delay(120_000L, wifiStable = true))
        assertEquals(120_000L, delay(120_000L, enabled = true))
    }

    @Test
    fun wifiRestoreOnlyModeUsesCalmPollingInterval() {
        assertEquals(
            120_000,
            MonitorTiming.nextDelayMs(
                configuredIntervalMs = 15_000,
                enabled = false,
                badSamples = 0,
                requiredBadSamples = 2,
                wifiRestoreOnly = true,
            ),
        )
    }

    @Test
    fun stableWifiUsesAtLeastFiveMinutesEvenWithPreviousBadSamples() {
        assertEquals(300_000L, MonitorTiming.nextDelayMs(30_000, true, 0, 3, wifiStable = true))
        assertEquals(300_000L, MonitorTiming.nextDelayMs(30_000, true, 1, 3, wifiStable = true))
        assertEquals(600_000L, MonitorTiming.nextDelayMs(600_000, true, 0, 3, wifiStable = true))
    }

    @Test
    fun restoreOnlyModeExtendsPollingOnlyAfterWifiRestorationSettles() {
        fun delay(stable: Boolean) =
            MonitorTiming.nextDelayMs(
                configuredIntervalMs = 30_000,
                enabled = false,
                badSamples = 0,
                requiredBadSamples = 3,
                wifiRestoreOnly = true,
                wifiStable = stable,
            )

        assertEquals(120_000L, delay(stable = false))
        assertEquals(300_000L, delay(stable = true))
    }

    @Test
    fun withoutStableWifiNormalAndDegradedIntervalsArePreserved() {
        assertEquals(30_000L, MonitorTiming.nextDelayMs(30_000, true, 0, 3, wifiStable = false))
        assertEquals(3_000L, MonitorTiming.nextDelayMs(30_000, true, 1, 3, wifiStable = false))
    }

    @Test
    fun cellularEventsRequireAutoSwitchAndANonWifiDefaultNetwork() {
        val triggers =
            listOf(
                "signal_level",
                "network_type",
                "radio_topology",
                "data_connection",
                "cellular_network_available",
                "cellular_network_lost",
                "cellular_network_capabilities",
            )
        for (trigger in triggers) {
            fun ignored(enabled: Boolean, onWifi: Boolean) =
                MonitorTiming.shouldIgnoreRealtimeTrigger(trigger, enabled, onWifi)

            assertTrue(trigger, ignored(enabled = true, onWifi = true))
            assertTrue(trigger, ignored(enabled = false, onWifi = true))
            assertTrue(trigger, ignored(enabled = false, onWifi = false))
            assertFalse(trigger, ignored(enabled = true, onWifi = false))
        }
    }

    @Test
    fun wifiStillAcceptsDefaultNetworkSimAndCallChanges() {
        val triggers =
            listOf(
                "network_available",
                "network_lost",
                "network_capabilities",
                "active_subscriptions",
                "default_subscription",
                "default_setting",
                "call_state",
                "service_state",
            )
        for (trigger in triggers) {
            assertFalse(
                trigger,
                MonitorTiming.shouldIgnoreRealtimeTrigger(
                    trigger,
                    autoSwitchEnabled = true,
                    onWifi = true,
                ),
            )
            assertFalse(
                trigger,
                MonitorTiming.shouldIgnoreRealtimeTrigger(
                    trigger,
                    autoSwitchEnabled = false,
                    onWifi = true,
                ),
            )
        }
    }

    @Test
    fun burstCallbacksDoNotCountAsMultipleBadSamples() {
        assertTrue(
            MonitorTiming.shouldAcceptBadSample(currentCount = 0, lastAcceptedAt = 0, now = 10_000),
        )
        assertFalse(
            MonitorTiming.shouldAcceptBadSample(
                currentCount = 1,
                lastAcceptedAt = 10_000,
                now = 10_250,
            ),
        )
        assertTrue(
            MonitorTiming.shouldAcceptBadSample(
                currentCount = 1,
                lastAcceptedAt = 10_000,
                now = 12_500,
            ),
        )
    }

    @Test
    fun freshWakeContextIsUsedOnceButStaleWakeContextIsIgnored() {
        assertEquals(
            10_000L,
            MonitorTiming.freshWakeStartedAt(wakeStartedAt = 10_000, cycleStartedAt = 10_025),
        )
        assertEquals(
            null,
            MonitorTiming.freshWakeStartedAt(wakeStartedAt = 10_000, cycleStartedAt = 40_001),
        )
        assertEquals(
            null,
            MonitorTiming.freshWakeStartedAt(wakeStartedAt = 10_001, cycleStartedAt = 10_000),
        )
    }

    @Test
    fun rapidRechecksReuseOnlyRecentSpeedForTheSameSubscription() {
        val cache = SpeedProbeCache()
        cache.record(1, 1_000, 8_000)
        assertEquals(false, cache.due(1, 4_000))
        assertEquals(8_000L, cache.recent(1, 4_000))
        assertEquals(null, cache.recent(2, 4_000))
        assertEquals(null, cache.recent(1, 16_000))
        assertEquals(false, cache.due(1, 16_000))
        assertEquals(true, cache.due(1, 31_000))
        cache.record(1, 31_000, null)
        assertEquals(false, cache.due(1, 34_000))
    }

    @Test
    fun periodicSpeedChecksWaitAtLeastFifteenMinutesAndScaleWithPolling() {
        assertEquals(900_000L, MonitorTiming.periodicSpeedIntervalMs(5))
        assertEquals(900_000L, MonitorTiming.periodicSpeedIntervalMs(15))
        assertEquals(960_000L, MonitorTiming.periodicSpeedIntervalMs(16))
        assertEquals(1_800_000L, MonitorTiming.periodicSpeedIntervalMs(30))
    }

    private fun shouldMeasureSpeed(
        wakeCycle: Boolean = false,
        hasCellularNetwork: Boolean = true,
        latencyMs: Long? = 35L,
        latencyThresholdMs: Int = 1_200,
        latencyProbeFailed: Boolean = false,
        speedDue: Boolean = true,
        periodicSpeedDue: Boolean = false,
        forceDeepProbe: Boolean = false,
        weakSignal: Boolean = false,
        radioQualityPoor: Boolean = true,
        recentHealthySpeed: Boolean = true,
        mode: ProbeMode = ProbeMode.NORMAL,
    ): Boolean =
        MonitorTiming.shouldMeasureSpeed(
            wakeCycle = wakeCycle,
            hasCellularNetwork = hasCellularNetwork,
            latencyMs = latencyMs,
            latencyProbeFailed = latencyProbeFailed,
            speedDue = speedDue,
            periodicSpeedDue = periodicSpeedDue,
            forceDeepProbe = forceDeepProbe,
            weakSignal = weakSignal,
            radioQualityPoor = radioQualityPoor,
            latencyThresholdMs = latencyThresholdMs,
            recentHealthySpeed = recentHealthySpeed,
            mode = mode,
        )

    @Test
    fun poorRadioAloneOnlyTriggersSpeedWithoutARecentHealthyMeasurement() {
        assertFalse(shouldMeasureSpeed(radioQualityPoor = true, recentHealthySpeed = true))
        assertTrue(shouldMeasureSpeed(radioQualityPoor = true, recentHealthySpeed = false))
        assertFalse(shouldMeasureSpeed(radioQualityPoor = false, recentHealthySpeed = false))
        assertFalse(shouldMeasureSpeed(radioQualityPoor = false, recentHealthySpeed = true))
    }

    @Test
    fun recentHealthySpeedDoesNotBlockOtherReasonsToMeasure() {
        assertTrue(shouldMeasureSpeed(forceDeepProbe = true))
        assertTrue(shouldMeasureSpeed(weakSignal = true))
        assertFalse(shouldMeasureSpeed(latencyMs = 800))
        assertTrue(shouldMeasureSpeed(latencyMs = 801))
        assertTrue(shouldMeasureSpeed(periodicSpeedDue = true))
    }

    @Test
    fun evenForcedSpeedChecksRequireAnEligibleCycleAndSuccessfulLatencyProbe() {
        assertFalse(shouldMeasureSpeed(forceDeepProbe = true, wakeCycle = true))
        assertFalse(shouldMeasureSpeed(forceDeepProbe = true, hasCellularNetwork = false))
        assertFalse(shouldMeasureSpeed(forceDeepProbe = true, latencyMs = null))
        assertFalse(shouldMeasureSpeed(forceDeepProbe = true, latencyProbeFailed = true))
        assertFalse(shouldMeasureSpeed(forceDeepProbe = true, speedDue = false))
    }

    @Test
    fun wakeFollowUpRequiresAWarningFromThePrecheck() {
        fun followUp(
            measuredDegradation: Boolean = false,
            weakSignal: Boolean = false,
            latencyProbeFailed: Boolean = false,
            validated: Boolean = true,
        ) =
            MonitorTiming.shouldScheduleWakeFollowUp(
                measuredDegradation,
                weakSignal,
                latencyProbeFailed,
                validated,
            )

        assertFalse(followUp())
        assertTrue(followUp(measuredDegradation = true))
        assertTrue(followUp(weakSignal = true))
        assertTrue(followUp(latencyProbeFailed = true))
        assertTrue(followUp(validated = false))
    }

    @Test
    fun noisyCallbacksShareOneDeadlineAfterAHealthyProbe() {
        fun delay(now: Long, interval: Long = 30_000L) =
            MonitorTiming.realtimeTriggerDelayMs(
                isNoisyTrigger = true,
                baseDelayMs = 250,
                configuredIntervalMs = interval,
                lastHealthyProbeAtElapsed = 1_000,
                nowElapsed = now,
                badSamples = 0,
            )

        assertEquals(10_000L, delay(now = 900))
        assertEquals(10_000L, delay(now = 1_000))
        assertEquals(8_000L, delay(now = 3_000))
        assertEquals(250L, delay(now = 10_900))
        assertEquals(250L, delay(now = 11_000))
        assertEquals(250L, delay(now = 15_000))
        assertEquals(3_000L, delay(now = 3_000, interval = 5_000))
        assertEquals(250L, delay(now = 1_000, interval = 100))
    }

    @Test
    fun criticalEventsDegradationAndMissingHealthyHistoryKeepTheirBaseDelay() {
        fun delay(noisy: Boolean = true, lastHealthy: Long = 1_000L, badSamples: Int = 0) =
            MonitorTiming.realtimeTriggerDelayMs(
                isNoisyTrigger = noisy,
                baseDelayMs = 300,
                configuredIntervalMs = 15_000,
                lastHealthyProbeAtElapsed = lastHealthy,
                nowElapsed = 1_100,
                badSamples = badSamples,
            )

        assertEquals(300L, delay(noisy = false))
        assertEquals(300L, delay(badSamples = 1))
        assertEquals(300L, delay(lastHealthy = 0))
        assertEquals(300L, delay(lastHealthy = -1))
    }

    @Test
    fun healthySpeedSuppressesRadioRetestsForFiveMinutesWithoutExtendingSampleReuse() {
        val cache = SpeedProbeCache()
        cache.record(1, 1_000, 5_000)
        assertFalse(cache.isRecentHealthySpeed(1, 999, 5_000))
        assertTrue(cache.isRecentHealthySpeed(1, 1_000, 5_000))
        assertFalse(cache.isRecentHealthySpeed(1, 1_000, 5_001))
        assertTrue(cache.due(1, 31_000))
        assertEquals(null, cache.recent(1, 31_000))
        assertTrue(cache.isRecentHealthySpeed(1, 300_999, 5_000))
        assertFalse(cache.isRecentHealthySpeed(1, 301_000, 5_000))
        assertTrue(cache.isRecentHealthySpeed(1, 1_499, 5_000, cooldownMs = 500))
        assertFalse(cache.isRecentHealthySpeed(1, 1_500, 5_000, cooldownMs = 500))
    }

    @Test
    fun onlyTheLatestMeasurementOfAnActiveSubscriptionCanSuppressRetests() {
        val cache = SpeedProbeCache()
        assertFalse(cache.isRecentHealthySpeed(1, 1_000, 5_000))
        cache.record(1, 1_000, 20_000)
        assertFalse(cache.isRecentHealthySpeed(2, 1_000, 5_000))
        cache.record(2, 1_000, 43_000)
        cache.record(1, 31_000, 4_999)
        assertFalse(cache.isRecentHealthySpeed(1, 31_000, 5_000))
        cache.record(1, 61_000, 20_000)
        cache.record(1, 91_000, null)
        assertFalse(cache.isRecentHealthySpeed(1, 91_000, 5_000))
        assertTrue(cache.isRecentHealthySpeed(2, 91_000, 5_000))
        cache.retain(setOf(1))
        assertFalse(cache.isRecentHealthySpeed(2, 91_000, 5_000))
    }

    @Test
    fun savingRequiresBothSwitchesAndKeepsCustomLongIntervals() {
        val config = MonitorConfig(powerSavingEnabled = true)
        assertEquals(ProbeMode.NORMAL, PowerSavingPolicy.probes(MonitorConfig(), true))
        assertEquals(
            ProbeMode.NORMAL,
            PowerSavingPolicy.probes(config.copy(powerSavingReduceProbes = false), true),
        )
        val saving = PowerSavingPolicy.probes(config, false)
        val moving = PowerSavingPolicy.probes(config, true)
        assertEquals(ProbeMode.POWER_SAVING, saving)
        assertEquals(ProbeMode.HIGH_MOBILITY, moving)
        assertEquals(10_000L, ProbeMode.NORMAL.radioIntervalMs)
        assertEquals(30_000L, saving.radioIntervalMs)
        assertEquals(30_000L, moving.radioIntervalMs)
        assertEquals(3_600_000L, MonitorTiming.periodicSpeedIntervalMs(15, saving))
        assertEquals(7_200_000L, MonitorTiming.periodicSpeedIntervalMs(120, saving))
        assertTrue(MonitorTiming.periodicAlternateDue(15, 300_000L, ProbeMode.NORMAL))
        assertFalse(MonitorTiming.periodicAlternateDue(15, 899_999L, saving))
        assertTrue(MonitorTiming.periodicAlternateDue(15, 900_000L, saving))
        assertFalse(MonitorTiming.periodicAlternateDue(15, Long.MAX_VALUE, moving))
    }

    @Test
    fun latencyTriggerDependsOnProbeMode() {
        fun triggers(mode: ProbeMode, latency: Long) =
            shouldMeasureSpeed(mode = mode, latencyMs = latency, latencyThresholdMs = 600)

        assertFalse(triggers(ProbeMode.HIGH_MOBILITY, 450))
        assertTrue(triggers(ProbeMode.HIGH_MOBILITY, 600))
        assertFalse(triggers(ProbeMode.POWER_SAVING, 480))
        assertFalse(triggers(ProbeMode.POWER_SAVING, 500))
        assertTrue(triggers(ProbeMode.POWER_SAVING, 501))
        assertTrue(triggers(ProbeMode.POWER_SAVING, 510))
    }

    @Test
    fun onlyHealthySpeedExtendsCooldown() {
        val cache = SpeedProbeCache()
        for ((mode, interval) in
            listOf(ProbeMode.POWER_SAVING to 90_000L, ProbeMode.HIGH_MOBILITY to 120_000L)) {
            fun due(elapsed: Long) =
                cache.due(1, 1000L + elapsed, mode = mode, speedThresholdKbps = 500)

            cache.record(1, 1000L, 500L)
            assertFalse(due(interval - 1))
            assertTrue(due(interval))
            assertTrue(cache.due(1, 31_000L))
            for (speed in listOf(499L, null)) {
                cache.record(1, 1000L, speed)
                assertFalse(due(29_999L))
                assertTrue(due(30_000L))
            }
        }
    }

    @Test
    fun mobilityAllowsSpeedOnlyForLatencyOrForcedTests() {
        val moving = ProbeMode.HIGH_MOBILITY
        assertFalse(
            shouldMeasureSpeed(
                mode = moving,
                periodicSpeedDue = true,
                weakSignal = true,
                recentHealthySpeed = false,
            ),
        )
        assertTrue(shouldMeasureSpeed(mode = moving, forceDeepProbe = true))
        assertTrue(shouldMeasureSpeed(mode = moving, latencyMs = 1_200))
        assertFalse(shouldMeasureSpeed(mode = moving, latencyMs = 1_199))
        assertFalse(shouldMeasureSpeed(mode = moving, forceDeepProbe = true, speedDue = false))
        assertTrue(shouldMeasureSpeed(mode = ProbeMode.POWER_SAVING, periodicSpeedDue = true))
    }

    @Test
    fun savingExtendsOnlyNoisyHealthyCallbackDelays() {
        fun gap(mode: ProbeMode, bad: Int = 0, noisy: Boolean = true) =
            MonitorTiming.realtimeTriggerDelayMs(noisy, 250, 15_000, 1_000, 2_000, bad, mode)
        assertEquals(9_000L, gap(ProbeMode.NORMAL))
        assertEquals(29_000L, gap(ProbeMode.POWER_SAVING))
        assertEquals(44_000L, gap(ProbeMode.HIGH_MOBILITY))
        assertEquals(250L, gap(ProbeMode.HIGH_MOBILITY, bad = 1))
        assertEquals(250L, gap(ProbeMode.HIGH_MOBILITY, noisy = false))
    }
}
