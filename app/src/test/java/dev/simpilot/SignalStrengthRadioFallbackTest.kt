package dev.simpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalStrengthRadioFallbackTest {
    private val snapshot =
        SignalStrengthSnapshot(
            technologyHint = "5G NSA",
            referenceDbm = -95,
            rssiDbm = -74,
            rsrpDbm = -95.0,
            rsrqDb = -19.0,
            sinrDb = 0.0,
            cqi = 3,
            timingAdvance = 35,
            observedAtElapsed = 123L,
        )

    private val netMonster =
        RadioMetrics(
            technology = "4G+",
            primaryConnected = true,
            servingCellCount = 2,
            neighboringCellCount = 4,
            secondaryCellCount = 1,
            bandNumber = 3,
            observedAtElapsed = 100L,
        )

    @Test
    fun missingRadioValuesReachBothQualityAssessments() {
        val merged =
            checkNotNull(SignalStrengthRadioFallback.merge(netMonster, snapshot, "5G", true))
        assertEquals("4G+", merged.technology)
        assertEquals("B3", merged.bandLabel)
        assertEquals(2, merged.servingCellCount)
        assertEquals(100L, merged.observedAtElapsed)
        assertEquals(snapshot.referenceDbm, merged.referenceDbm)
        assertEquals(snapshot.rssiDbm, merged.rssiDbm)
        assertEquals(snapshot.rsrpDbm, merged.rsrpDbm)
        assertEquals(snapshot.rsrqDb, merged.rsrqDb)
        assertEquals(snapshot.sinrDb, merged.sinrDb)
        assertEquals(snapshot.cqi, merged.cqi)
        assertEquals(snapshot.timingAdvance, merged.timingAdvance)

        val intelligence = RadioIntelligence.assess(merged)
        assertEquals(12, intelligence.penalty)
        assertTrue(intelligence.poor)
        assertTrue(intelligence.confidence > RadioIntelligence.assess(netMonster).confidence)
        val sample =
            QualitySample(
                inService = true,
                serviceStateKnown = true,
                signalLevel = 4,
                dbm = merged.referenceDbm,
                validated = true,
                latencyMs = 40L,
                speedKbps = null,
                rsrqDb = merged.rsrqDb,
                sinrDb = merged.sinrDb,
                radioPenalty = intelligence.penalty,
                radioReasons = intelligence.reasons,
            )
        val assessment = AutoSwitchDecider.assess(sample, MonitorConfig())
        assertEquals(36, assessment.score)
        assertEquals(QualityVerdict.DEGRADED, assessment.verdict)
        listOf("RSRQ", "SINR", "CQI").forEach { metric ->
            assertTrue(assessment.reasons.any { metric in it })
        }
    }

    @Test
    fun standaloneSnapshotUsesServiceStateAndTechnologyHint() {
        val radio = checkNotNull(SignalStrengthRadioFallback.merge(null, snapshot, "4G", true))
        assertEquals("5G NSA", radio.technology)
        assertTrue(radio.primaryConnected)
        assertEquals(1, radio.servingCellCount)
        assertEquals(0, radio.neighboringCellCount)
        assertEquals(0, radio.secondaryCellCount)
        assertEquals(snapshot.observedAtElapsed, radio.observedAtElapsed)
        assertEquals(snapshot.rsrpDbm, radio.rsrpDbm)
        val offline =
            checkNotNull(
                SignalStrengthRadioFallback.merge(
                    null,
                    snapshot.copy(technologyHint = null),
                    "4G+",
                    false,
                ),
            )
        assertEquals("4G+", offline.technology)
        assertFalse(offline.primaryConnected)
        assertEquals(0, offline.servingCellCount)
    }

    @Test
    fun noRadioIsInferredFromRssiAndTimingAdvanceAlone() {
        val incomplete =
            snapshot.copy(
                referenceDbm = null,
                rsrpDbm = null,
                rsrqDb = null,
                sinrDb = null,
                cqi = null,
            )
        assertNull(SignalStrengthRadioFallback.merge(null, incomplete, "4G", true))
        assertNull(SignalStrengthRadioFallback.merge(null, null, "4G", true))
        assertEquals(netMonster, SignalStrengthRadioFallback.merge(netMonster, null, "4G", true))
    }

    @Test
    fun validNetMonsterValuesTakePrecedenceEvenWhenZero() {
        val complete =
            netMonster.copy(
                referenceDbm = -101,
                rssiDbm = -62,
                rsrpDbm = -101.0,
                rsrqDb = -10.0,
                sinrDb = 18.0,
                cqi = 0,
                timingAdvance = 0,
            )
        assertEquals(complete, SignalStrengthRadioFallback.merge(complete, snapshot, "5G+", false))
    }

    @Test
    fun sanitizersKeepInclusiveBoundsAndRejectUnavailableAndOutOfRangeValues() {
        fun checkRange(range: IntRange, sanitize: (Int) -> Number?) {
            assertNull(sanitize(Int.MAX_VALUE))
            assertNull(sanitize(Int.MIN_VALUE))
            assertNull(sanitize(range.first - 1))
            assertNull(sanitize(range.last + 1))
            assertEquals(range.first, sanitize(range.first)?.toInt())
            assertEquals(range.last, sanitize(range.last)?.toInt())
        }
        with(SignalStrengthRadioFallback) {
            checkRange(-140..-43, ::sanitizeRsrp)
            checkRange(-43..20, ::sanitizeRsrq)
            checkRange(-23..40, ::sanitizeSinr)
            checkRange(-113..-51, ::sanitizeRssi)
            checkRange(0..15, ::sanitizeCqi)
            checkRange(0..1282, ::sanitizeTimingAdvance)
            checkRange(-150..-30, ::sanitizeDbm)
        }
    }
}
