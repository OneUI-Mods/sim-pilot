package dev.simpilot

import dev.simpilot.PowerSavingMasks.Change
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerSavingPolicyTest {
    private val config = MonitorConfig(powerSavingEnabled = true)
    private val policy = PowerSavingPolicy()
    private val idle = PowerSavingInput(config, now = 120_000)

    private fun radio(cellId: Long?) =
        RadioMetrics(
            technology = "4G",
            primaryConnected = true,
            servingCellCount = 1,
            neighboringCellCount = 0,
            secondaryCellCount = 0,
            cellId = cellId,
            observedAtElapsed = 0L,
        )

    @Test
    fun maskedRadioDoesNotReplaceLastVisibleCellOrCreateChanges() {
        val history = ServingCellChangeHistory()
        val masked = radio(null)
        val maskedPrimary =
            masked.copy(
                technology = "5G NSA",
                bandNumber = 3,
                cells = listOf(RadioCellObservation("LTE", "Primary")),
            )
        assertEquals(0, history.record(4, masked, 0L))
        assertEquals(0, history.record(4, radio(15), 10_000L))
        assertEquals(0, history.record(4, maskedPrimary, 20_000L))
        assertEquals(0, history.record(4, masked, 30_000L))
        assertEquals(0, history.record(4, radio(15), 40_000L))
        assertEquals(null, history.recent(4, 40_000L))
        assertEquals(0, history.record(4, maskedPrimary, 50_000L))
        assertEquals(1, history.record(4, radio(16), 60_000L))
        assertEquals(0, history.record(4, masked, 70_000L))
        assertEquals(CellChanges(1, 60_000L), history.recent(4, 70_000L))
    }

    @Test
    fun shellContinuesThroughMaskedRadioWithoutAddingOverlappingChanges() {
        val servingCellChangeHistory = ServingCellChangeHistory()
        val shellCellHistory = ServingCellChangeHistory()
        fun decision(now: Long) =
            policy.evaluate(
                idle.copy(
                    now = now,
                    cellChanges =
                        listOfNotNull(
                            servingCellChangeHistory.recent(4, now),
                            shellCellHistory.recent(4, now),
                        ),
                ),
            )
        for (i in 0..2) {
            val now = i * 15_000L
            servingCellChangeHistory.record(4, radio(i.toLong()), now)
            shellCellHistory.record(4, "LTE:$i:11:22", now)
            assertFalse(decision(now).highMobilityActive)
        }
        servingCellChangeHistory.record(4, radio(null), 45_000L)
        assertEquals(2, servingCellChangeHistory.recent(4, 45_000L)?.count)
        assertEquals(3, shellCellHistory.record(4, "NR:4294967296:15:33", 45_000L))
        assertEquals(PowerSavingReason.HIGH_MOBILITY, decision(45_000L).primaryReason)
        assertEquals(0, shellCellHistory.record(4, "NR:4294967296:15:33", 60_000L))
        assertTrue(decision(60_000L).restrict5g)
        assertFalse(decision(225_000L).restrict5g)
        shellCellHistory.retain(setOf(5))
        assertEquals(0, shellCellHistory.record(4, "GSM:1:2", 230_000L))
    }

    @Test
    fun mobilityObservationRequiresPowerSavingAndAnEnabledConsumer() {
        assertTrue(config.shouldWatchMobility())
        assertFalse(config.copy(powerSavingEnabled = false, enabled = true).shouldWatchMobility())
        val probesOnly = config.copy(powerSavingOnHighMobility = false)
        assertFalse(probesOnly.shouldWatchMobility())
        assertTrue(probesOnly.copy(enabled = true).shouldWatchMobility())
        assertFalse(
            probesOnly.copy(enabled = true, powerSavingReduceProbes = false).shouldWatchMobility(),
        )
    }

    @Test
    fun disabledByDefaultAndWorksWithoutAutomaticSimSwitching() {
        val defaults = MonitorConfig()
        assertFalse(defaults.needsService())
        assertTrue(config.needsService())
        assertTrue(defaults.copy(enabled = true).needsService())
        assertTrue(defaults.copy(wifiRestoreEnabled = true).needsService())
        assertEquals(PowerSavingTarget.ALL_ACTIVE, config.powerSavingTarget)
        assertEquals(3, config.powerSavingMobilityThreshold)
        val all =
            idle.copy(
                wifi = true,
                screenOffAfterGrace = true,
                batteryPercent = 20,
                cellChanges = listOf(CellChanges(3, idle.now)),
            )
        assertEquals(PowerSavingReason.entries.toSet(), policy.evaluate(all).activeReasons)
        val off = policy.evaluate(all.copy(config = defaults))
        assertFalse(off.restrict5g)
        assertFalse(off.highMobilityActive)
        assertFalse(off.lowBatteryActive)
        assertEquals(null, off.primaryReason)
        assertFalse(policy.evaluate(idle).restrict5g)
    }

    @Test
    fun wifiAndScreenReleaseIndependentlyWithDefinedDisplayPriority() {
        assertFalse(policy.evaluate(idle).restrict5g)
        assertEquals(PowerSavingReason.WIFI, policy.evaluate(idle.copy(wifi = true)).primaryReason)
        assertFalse(policy.evaluate(idle).restrict5g)
        assertEquals(15_000L, PowerSavingPolicy.SCREEN_OFF_GRACE_MS)
        val asleep = idle.copy(screenOffAfterGrace = true)
        assertEquals(PowerSavingReason.SCREEN_OFF, policy.evaluate(asleep).primaryReason)
        assertFalse(policy.evaluate(idle).restrict5g)
        val moving =
            asleep.copy(
                wifi = true,
                batteryPercent = 10,
                cellChanges = listOf(CellChanges(4, idle.now)),
            )
        assertEquals(PowerSavingReason.WIFI, policy.evaluate(moving).primaryReason)
        assertEquals(
            PowerSavingReason.SCREEN_OFF,
            policy.evaluate(moving.copy(wifi = false)).primaryReason,
        )
        assertEquals(
            PowerSavingReason.HIGH_MOBILITY,
            policy.evaluate(idle.copy(batteryPercent = 22)).primaryReason,
        )
        val later = idle.copy(now = idle.now + 180_000)
        assertEquals(
            PowerSavingReason.LOW_BATTERY,
            policy.evaluate(later.copy(batteryPercent = 24)).primaryReason,
        )
        assertFalse(policy.evaluate(later.copy(batteryPercent = 25)).restrict5g)
    }

    @Test
    fun individualTogglesDoNotDisableProbeSavings() {
        val probesOnly =
            config.copy(
                powerSavingOnWifi = false,
                powerSavingOnScreenOff = false,
                powerSavingOnHighMobility = false,
                powerSavingOnLowBattery = false,
            )
        val decision =
            policy.evaluate(
                idle.copy(
                    config = probesOnly,
                    wifi = true,
                    screenOffAfterGrace = true,
                    batteryPercent = 10,
                    cellChanges = listOf(CellChanges(3, idle.now)),
                ),
            )
        assertTrue(decision.highMobilityActive)
        assertFalse(decision.restrict5g)
        assertTrue(decision.activeReasons.isEmpty())
        assertFalse(decision.lowBatteryActive)
    }

    @Test
    fun cellChangesAreCountedPerSimAndExpireFromTheLastActualChange() {
        val below =
            idle.copy(cellChanges = listOf(CellChanges(2, 100_000), CellChanges(2, 120_000)))
        assertFalse(policy.evaluate(below).highMobilityActive)
        val moving = below.copy(cellChanges = below.cellChanges + CellChanges(3, 119_000))
        assertTrue(policy.evaluate(moving).restrict5g)
        assertTrue(policy.evaluate(moving.copy(now = 210_000)).highMobilityActive)
        assertTrue(policy.evaluate(idle.copy(now = 298_999)).restrict5g)
        assertFalse(policy.evaluate(idle.copy(now = 299_000)).restrict5g)
        assertFalse(policy.evaluate(moving.copy(now = 299_000)).restrict5g)
    }

    @Test
    fun passiveChangesCanReachSixWithoutDoubleCountingScansOrRepeatedNotifications() {
        val scans = ServingCellChangeHistory()
        val events = ServingCellChangeHistory()
        val input = idle.copy(config = config.copy(powerSavingMobilityThreshold = 6))
        fun decision(now: Long) =
            policy.evaluate(
                input.copy(
                    now = now,
                    cellChanges = listOfNotNull(scans.recent(1, now), events.recent(1, now)),
                ),
            )
        for (i in 0..5) {
            val now = i * 20_000L
            events.record(1, "LTE:$i", now)
            events.record(1, "LTE:$i", now)
            if (i % 2 == 0) scans.record(1, "LTE:$i", now)
            assertFalse(decision(now).highMobilityActive)
        }
        assertEquals(6, events.record(1, "NR:1", 120_000L))
        assertTrue(decision(120_000).highMobilityActive)
        assertEquals(5, events.recent(1, 140_001)?.count)
        events.retain(setOf(2))
        assertEquals(null, events.recent(1, 140_001))
        assertEquals(0, events.record(1, "NR:2", 145_000))
    }

    @Test
    fun thresholdIsClampedAndNewDetectionExtendsTheHold() {
        for (threshold in 1..7) {
            val expected = threshold.coerceIn(2..6)
            val input = idle.copy(config = config.copy(powerSavingMobilityThreshold = threshold))
            val state = PowerSavingPolicy()
            assertFalse(
                state
                    .evaluate(input.copy(cellChanges = listOf(CellChanges(expected - 1, 120_000))))
                    .highMobilityActive,
            )
            assertTrue(
                state
                    .evaluate(input.copy(cellChanges = listOf(CellChanges(expected, 120_000))))
                    .highMobilityActive,
            )
            state.evaluate(
                input.copy(now = 240_000, cellChanges = listOf(CellChanges(expected, 240_000))),
            )
            assertTrue(state.evaluate(input.copy(now = 419_999)).highMobilityActive)
            assertFalse(state.evaluate(input.copy(now = 420_000)).highMobilityActive)
        }
    }

    @Test
    fun lowBatteryUsesSeparateEntryAndExitThresholdsAndChargingResetsIt() {
        fun low(percent: Int?, charging: Boolean = false) =
            policy
                .evaluate(idle.copy(batteryPercent = percent, charging = charging))
                .lowBatteryActive
        assertFalse(low(21))
        assertTrue(low(20))
        assertTrue(low(24))
        assertTrue(low(null))
        assertFalse(low(25))
        assertFalse(low(24))
        assertTrue(low(0))
        assertFalse(low(10, charging = true))
        assertFalse(low(21))
        assertTrue(low(19))
        assertFalse(low(null, charging = true))
    }

    @Test
    fun targetSelectionFollowsTheDataSimAndAvoidsGuessingWhenItIsUnknown() {
        val active = setOf(4, 7, 8)
        fun ids(target: PowerSavingTarget, data: Int = 7) =
            PowerSavingPolicy.targetSubIds(active, data, target)
        assertEquals(active, ids(PowerSavingTarget.ALL_ACTIVE))
        assertEquals(setOf(7), ids(PowerSavingTarget.DATA_ONLY))
        assertEquals(setOf(4, 8), ids(PowerSavingTarget.NON_DATA_ONLY))
        assertEquals(setOf(4, 7), ids(PowerSavingTarget.NON_DATA_ONLY, 8))
        assertTrue(ids(PowerSavingTarget.DATA_ONLY, -1).isEmpty())
        assertTrue(ids(PowerSavingTarget.NON_DATA_ONLY, -1).isEmpty())
    }

    private val nr = 524288L
    private val other = (1L shl 45) or 12345L
    private val original = other or nr
    private val network = mutableMapOf(1 to original, 2 to other, 3 to (nr or 2))
    private var saved = emptyMap<Int, Long>()
    private var now = 1000L
    private var allowed = true
    private var saveOk = true
    private var denyAfterSave = false
    private var mismatch: Int? = null
    private val requests = mutableListOf<Long>()
    private val writes
        get() = requests.size

    private fun masks(normalize: (Long) -> Long = { it }) =
        PowerSavingMasks(
            load = { saved },
            save = {
                if (saveOk) saved = it
                if (denyAfterSave) allowed = false
                saveOk
            },
            read = { network.getValue(it) },
            write = { id, mask ->
                assertTrue(allowed)
                assertTrue(id in saved)
                requests += mask
                if (id != mismatch) network[id] = normalize(mask)
                network.getValue(id)
            },
            allowsSwitch = { allowed },
            elapsed = { now },
        )

    @Test
    fun onlyNrIsRemovedAndExistingExternalRestrictionsAreNeverOwned() {
        assertEquals(1, PowerSavingPolicy.ALLOWED_NETWORK_TYPES_REASON_POWER)
        assertTrue(PowerSavingPolicy.isNrAllowed(original))
        assertEquals(other, PowerSavingPolicy.maskWithoutNr(original))
        assertFalse(PowerSavingPolicy.isNrAllowed(other))
        val masks = masks()
        assertEquals(Change.EXTERNAL, masks.sync(2, true))
        assertEquals(Change.UNCHANGED, masks.sync(2, false))
        assertTrue(saved.isEmpty())
        assertEquals(0, writes)
        assertEquals(Change.APPLIED, masks.sync(1, true))
        assertEquals(Change.UNCHANGED, masks.sync(1, true))
        assertEquals(mapOf(1 to original), saved)
        assertEquals(setOf(1), masks.restrictedSubIds)
        assertEquals(1, writes)
    }

    @Test
    fun normalizedReadbackKeepsTheOriginalForRestoreAfterRestart() {
        network[1] = Long.MAX_VALUE
        val supported = 840583L
        val session = masks { it and supported }
        assertEquals(Change.APPLIED, session.sync(1, true))
        assertEquals(316295L, network[1])
        assertEquals(mapOf(1 to Long.MAX_VALUE), saved)
        assertEquals(Change.UNCHANGED, session.sync(1, true))

        val restarted = masks { it and supported }
        assertEquals(Change.RESTORED, restarted.sync(1, false))
        assertEquals(supported, network[1])
        assertEquals(listOf(Long.MAX_VALUE xor nr, Long.MAX_VALUE), requests)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun negativeAllBitsMaskSurvivesRestrictionAndRestore() {
        network[1] = -1L
        val session = masks()
        assertEquals(Change.APPLIED, session.sync(1, true))
        assertEquals(-524289L, network[1])
        assertEquals(mapOf(1 to -1L), saved)
        assertEquals(Change.UNCHANGED, session.sync(1, true))
        assertEquals(Change.RESTORED, masks().sync(1, false))
        assertEquals(-1L, network[1])
        assertEquals(listOf(-524289L, -1L), requests)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun restoreWritesTheSavedMaskEvenWhenNrIsAlreadyAllowedOnADifferentMask() {
        saved = mapOf(1 to -1L)
        network[1] = 840583L
        assertEquals(Change.RESTORED, masks { it and 840583L }.sync(1, false))
        assertEquals(listOf(-1L), requests)
        assertEquals(840583L, network[1])
        assertTrue(saved.isEmpty())
    }

    @Test
    fun zeroAndNrOnlyMasksNeverStartARestriction() {
        for (mask in listOf(0L, nr)) {
            network[1] = mask
            assertThrows(IllegalStateException::class.java) { masks().sync(1, true) }
        }
        assertTrue(saved.isEmpty())
        assertEquals(0, writes)
        assertTrue(
            ShizukuBridge.setAllowedNetworkTypes(1, 0L).exceptionOrNull()
                is IllegalArgumentException,
        )
    }

    @Test
    fun zeroReadbackCannotConfirmRestrictionOrClearTheBackup() {
        val session = masks { 0L }
        assertThrows(IllegalStateException::class.java) { session.sync(1, true) }
        assertTrue(session.restrictedSubIds.isEmpty())
        assertEquals(mapOf(1 to original), saved)
        network[1] = other
        assertThrows(IllegalStateException::class.java) { session.sync(1, false) }
        assertEquals(mapOf(1 to original), saved)
        assertEquals(listOf(other, original), requests)
    }

    @Test
    fun cooldownIsPerSimAndExplicitReleaseBypassesIt() {
        val masks = masks()
        masks.sync(1, true)
        now += 19_999
        masks.sync(3, true)
        assertEquals(Change.COOLDOWN, masks.sync(1, false))
        assertEquals(1L, masks.remainingMs(1))
        now++
        assertEquals(Change.RESTORED, masks.sync(1, false))
        assertEquals(Change.COOLDOWN, masks.sync(3, false))
        assertEquals(Change.RESTORED, masks.sync(3, false, bypass = true))
        assertTrue(saved.isEmpty())
        assertEquals(original, network[1])
    }

    @Test
    fun callPreventsBothDirectionsEvenOnStopAndDuringCommit() {
        val masks = masks()
        allowed = false
        assertEquals(Change.DEFERRED, masks.sync(1, true))
        assertTrue(saved.isEmpty())
        allowed = true
        denyAfterSave = true
        assertEquals(Change.DEFERRED, masks.sync(1, true))
        assertEquals(0, writes)
        denyAfterSave = false
        allowed = true
        assertEquals(Change.APPLIED, masks.sync(1, true))
        allowed = false
        assertEquals(Change.DEFERRED, masks.sync(1, false, bypass = true))
        assertEquals(mapOf(1 to original), saved)
        allowed = true
        masks.bypassCooldown()
        assertEquals(Change.RESTORED, masks.sync(1, false))
    }

    @Test
    fun failedCommitBlocksApplicationAndFailedReadbackRetainsOnlyPendingBackups() {
        val first = masks()
        saveOk = false
        assertThrows(IllegalStateException::class.java) { first.sync(1, true) }
        assertEquals(0, writes)
        saveOk = true
        first.sync(1, true)
        first.sync(3, true)
        val restarted = masks()
        mismatch = 1
        assertThrows(IllegalStateException::class.java) { restarted.sync(1, false) }
        assertEquals(Change.RESTORED, restarted.sync(3, false))
        assertEquals(mapOf(1 to original), saved)
        mismatch = null
        assertEquals(Change.RESTORED, restarted.sync(1, false))
        assertTrue(saved.isEmpty())
    }

    @Test
    fun failedApplyIsNotReportedAsActiveAndCanBeRetriedAfterRestart() {
        val first = masks()
        mismatch = 1
        assertThrows(IllegalStateException::class.java) { first.sync(1, true) }
        assertTrue(first.restrictedSubIds.isEmpty())
        assertEquals(mapOf(1 to original), saved)
        mismatch = null
        assertEquals(Change.APPLIED, masks().sync(1, true))
        assertEquals(other, network[1])
    }

    @Test
    fun interruptedBeforeWriteOrAfterVerifiedRestoreDoesNotCauseAnExtraWrite() {
        saved = mapOf(1 to original)
        assertEquals(Change.RESTORED, masks().sync(1, false))
        assertEquals(0, writes)
        val session = masks()
        session.sync(1, true)
        saveOk = false
        assertThrows(IllegalStateException::class.java) { session.sync(1, false, bypass = true) }
        assertEquals(original, network[1])
        assertEquals(mapOf(1 to original), saved)
        assertTrue(session.restrictedSubIds.isEmpty())
        saveOk = true
        assertEquals(Change.RESTORED, masks().sync(1, false))
        assertTrue(saved.isEmpty())
        assertEquals(2, writes)
    }

    @Test
    fun bridgeRejectsNonPowerReasonsBeforeRequestingAccess() {
        for (reason in listOf(0, 2, -1)) {
            assertTrue(
                ShizukuBridge.getAllowedNetworkTypes(1, reason).exceptionOrNull()
                    is IllegalArgumentException,
            )
            assertTrue(
                ShizukuBridge.setAllowedNetworkTypes(1, original, reason).exceptionOrNull()
                    is IllegalArgumentException,
            )
        }
    }
}
