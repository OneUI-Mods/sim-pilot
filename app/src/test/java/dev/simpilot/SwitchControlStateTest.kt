package dev.simpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitchControlStateTest {
    @Test
    fun candidateTrialBackoffExpandsOnRepeatedFailuresAndResetsOnSuccess() {
        val state = SwitchControlState()
        val t0 = 1_000_000L

        assertTrue(
            state.canRunComparisonTrial(
                candidateSubId = 4,
                nowMs = t0,
                candidateDbm = -105,
                isQuotaTrial = false,
                connectivityFailure = false,
            ),
        )

        // 1回目の失敗後は 10分 バックオフ
        state.recordTrialFailure(
            candidateSubId = 4,
            nowMs = t0,
            candidateDbm = -105,
            isQuotaTrial = false,
        )
        assertFalse(
            state.canRunComparisonTrial(
                candidateSubId = 4,
                nowMs = t0 + 9L * 60_000L,
                candidateDbm = -105,
                isQuotaTrial = false,
                connectivityFailure = false,
            ),
        )
        assertTrue(
            state.canRunComparisonTrial(
                candidateSubId = 4,
                nowMs = t0 + 10L * 60_000L,
                candidateDbm = -105,
                isQuotaTrial = false,
                connectivityFailure = false,
            ),
        )

        // 2回目の失敗後は 20分 バックオフだが、電波が10dB以上改善すると段階が緩和される
        state.recordTrialFailure(
            candidateSubId = 4,
            nowMs = t0 + 10L * 60_000L,
            candidateDbm = -112,
            isQuotaTrial = false,
        )
        assertFalse(
            state.canRunComparisonTrial(
                candidateSubId = 4,
                nowMs = t0 + 25L * 60_000L,
                candidateDbm = -110,
                isQuotaTrial = false,
                connectivityFailure = false,
            ),
        )
        assertTrue(
            state.canRunComparisonTrial(
                candidateSubId = 4,
                nowMs = t0 + 25L * 60_000L,
                candidateDbm = -100,
                isQuotaTrial = false,
                connectivityFailure = false,
            ),
        )

        // 成功切替でバックオフ解除
        state.recordAutoSwitch(t0 + 26L * 60_000L, targetSubId = 4)
        assertTrue(
            state.canRunComparisonTrial(
                candidateSubId = 4,
                nowMs = t0 + 26L * 60_000L,
                candidateDbm = -100,
                isQuotaTrial = false,
                connectivityFailure = false,
            ),
        )
    }

    @Test
    fun cancelledFirstTrialLeavesNoBackoff() {
        val state = SwitchControlState()
        state.recordTrialStarted(4, 10_000L, -105, isQuotaTrial = false)
        assertFalse(state.canRunComparisonTrial(4, 11_000L, -105, false, false))
        state.cancelTrialWithoutPenalty(4)
        assertTrue(state.canRunComparisonTrial(4, 11_000L, -105, false, false))
    }

    @Test
    fun environmentalAbortRestoresPreviousFailureAndItsOriginalDeadline() {
        val state = SwitchControlState()
        val first = 1_000_000L
        state.recordTrialFailure(4, first, -105, isQuotaTrial = false, settleTimeout = true)
        state.recordTrialStarted(4, first + 10_000L, -92, isQuotaTrial = true)
        state.cancelTrialWithoutPenalty(4)
        state.cancelTrialWithoutPenalty(4)
        assertFalse(state.canRunComparisonTrial(4, first + 44_999L, -105, false, true))
        assertTrue(state.canRunComparisonTrial(4, first + 45_000L, -105, false, true))
        assertFalse(state.canRunComparisonTrial(4, first + 599_999L, -105, false, false))
        assertTrue(state.canRunComparisonTrial(4, first + 600_000L, -105, false, false))
    }

    @Test
    fun outageSettleTimeoutRetriesAfterFortyFiveThenNinetyThenOneHundredEightySeconds() {
        val state = SwitchControlState()
        var now = 1_000_000L
        for (delayMs in listOf(45_000L, 90_000L, 180_000L, 180_000L)) {
            state.recordTrialStarted(4, now, -98, isQuotaTrial = false)
            now += 15_000L
            state.recordTrialFailure(4, now, -98, isQuotaTrial = false, settleTimeout = true)
            state.cancelTrialWithoutPenalty(4)
            assertFalse(state.canRunComparisonTrial(4, now + delayMs - 1L, -98, false, true))
            assertTrue(state.canRunComparisonTrial(4, now + delayMs, -98, false, true))
            assertFalse(state.canRunComparisonTrial(4, now + delayMs, -98, true, true))
            assertFalse(state.canRunComparisonTrial(4, now + delayMs, -98, false, false))
            now += delayMs
        }
    }

    @Test
    fun measuredRevertKeepsThreeMinuteOutageCapAndSuccessDiscardsSnapshot() {
        val state = SwitchControlState()
        val now = 1_000_000L
        state.recordTrialStarted(4, now, -98, isQuotaTrial = false)
        state.recordTrialFailure(4, now, -98, isQuotaTrial = false, settleTimeout = false)
        assertFalse(state.canRunComparisonTrial(4, now + 179_999L, -98, false, true))
        assertTrue(state.canRunComparisonTrial(4, now + 180_000L, -98, false, true))
        state.recordTrialStarted(4, now + 180_000L, -98, isQuotaTrial = false)
        state.recordAutoSwitch(now + 181_000L, 4)
        state.cancelTrialWithoutPenalty(4)
        assertTrue(state.canRunComparisonTrial(4, now + 181_000L, -98, false, false))
    }

    @Test
    fun pingPongEscalatesCooldownUnlessHardOutOfService() {
        val state = SwitchControlState()
        val configured = 60_000L // 1分設定（実機設定と同じ）
        val t0 = 5_000_000L

        assertEquals(
            configured,
            state.effectiveCooldownMs(configured, t0, hardOutOfService = false),
        )

        // 1回目の自動切替直後は 3分 に延長してピンポンを防ぐ
        state.recordAutoSwitch(t0, targetSubId = 5)
        assertEquals(
            3L * 60_000L,
            state.effectiveCooldownMs(configured, t0 + 60_000L, hardOutOfService = false),
        )

        // 2回目の自動切替後は 5分 に延長
        state.recordAutoSwitch(t0 + 4L * 60_000L, targetSubId = 4)
        assertEquals(
            5L * 60_000L,
            state.effectiveCooldownMs(configured, t0 + 5L * 60_000L, hardOutOfService = false),
        )

        // 完全圏外のときは設定クールダウンのまま即時回復を許可
        assertEquals(
            configured,
            state.effectiveCooldownMs(configured, t0 + 5L * 60_000L, hardOutOfService = true),
        )
    }

    @Test
    fun manualSwitchHoldProtectsUserChoiceForFiveMinutes() {
        val state = SwitchControlState()
        val configured = 60_000L
        val t0 = 10_000_000L

        state.recordManualSwitch(t0)
        assertTrue(
            state.isManualSwitchHoldActive(configured, t0 + 13_000L, hardOutOfService = false),
        )
        assertTrue(
            state.isManualSwitchHoldActive(configured, t0 + 4L * 60_000L, hardOutOfService = false),
        )
        assertFalse(
            state.isManualSwitchHoldActive(configured, t0 + 5L * 60_000L, hardOutOfService = false),
        )
        // 完全圏外になった場合は手動保持を解除して回復できる
        assertFalse(
            state.isManualSwitchHoldActive(configured, t0 + 30_000L, hardOutOfService = true),
        )
    }

    @Test
    fun speedMeasurementExcludesWarmupAndMeasuresSteadyStateAccurately() {
        // 512KB転送: 最初の32KBウォームアップに40ms、残り480KBを100msで受信 -> 約39,322 kbps
        val bodyStart = 1_000_000_000L
        val steadyStart = bodyStart + 40_000_000L
        val bodyEnd = steadyStart + 100_000_000L
        val kbps =
            SpeedMeasurement.calculateKbps(
                bodyStartNs = bodyStart,
                bodyEndNs = bodyEnd,
                totalBytes = 524_288L,
                steadyStartNs = steadyStart,
                bytesAtSteadyStart = 32_768L,
            )
        assertEquals(39_322L, kbps)
    }

    @Test
    fun speedMeasurementFallsBackToWholeBodyOnVerySlowConnection() {
        // 極低速回線で2秒間に20KBだけ受信（ウォームアップ32KB未満） -> 約80 kbps
        val bodyStart = 1_000_000_000L
        val bodyEnd = bodyStart + 2_000_000_000L
        val kbps =
            SpeedMeasurement.calculateKbps(
                bodyStartNs = bodyStart,
                bodyEndNs = bodyEnd,
                totalBytes = 20_000L,
                steadyStartNs = null,
                bytesAtSteadyStart = 0L,
            )
        assertEquals(80L, kbps)
        assertNull(
            SpeedMeasurement.calculateKbps(
                bodyStartNs = bodyStart,
                bodyEndNs = bodyEnd,
                totalBytes = 0L,
                steadyStartNs = null,
                bytesAtSteadyStart = 0L,
            ),
        )
    }
}
