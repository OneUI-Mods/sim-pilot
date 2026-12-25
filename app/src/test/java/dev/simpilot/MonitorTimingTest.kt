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
}
