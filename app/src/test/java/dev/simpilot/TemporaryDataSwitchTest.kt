package dev.simpilot

import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TemporaryDataSwitchTest {
    private val transaction = SwitchTransaction(1, 2)
    private var pending: SwitchTransaction? = null
    private var current = 1
    private var keptAt: Long? = null
    private var commands = 0
    private var call = CallState.IDLE
    private var canPersist = true
    private var restore: () -> Result<Unit> = {
        current = 1
        Result.success(Unit)
    }

    private fun guard() =
        TemporaryDataSwitch(
            pending = { pending },
            begin = {
                if (canPersist) pending = it
                canPersist
            },
            complete = { saved, time ->
                check(saved == pending)
                pending = null
                keptAt = time
                true
            },
            currentDefault = { current },
            restore = {
                commands++
                restore()
            },
            reportFailure = {},
        )

    private fun compare(block: () -> ComparisonResult): ComparisonResult =
        guard().run(transaction, { call.allowsSwitch }) {
            check(pending == transaction)
            current = 2
            block()
        }

    @Test
    fun interruptDuringNetworkSettleRestoresOriginalAndPreservesInterrupt() {
        val waiting = CountDownLatch(1)
        var result: ComparisonResult? = null
        var interrupted = false
        val worker = thread {
            result = compare {
                waiting.countDown()
                Thread.sleep(10_000)
                ComparisonResult.KEPT
            }
            interrupted = Thread.currentThread().isInterrupted
        }
        try {
            assertTrue(waiting.await(2, TimeUnit.SECONDS))
        } finally {
            worker.interrupt()
            worker.join(2_000L)
        }
        assertFalse(worker.isAlive)
        assertTrue(interrupted)
        assertEquals(ComparisonResult.ABORTED_ENVIRONMENTAL, result)
        assertEquals(1, current)
        assertEquals(1, commands)
        assertNull(pending)
    }

    @Test
    fun cancellationAndUnexpectedFailureBothRestoreOriginal() {
        for (error in listOf(CancellationException(), IllegalStateException())) {
            assertEquals(ComparisonResult.ABORTED_ENVIRONMENTAL, compare { throw error })
            assertEquals(1, current)
            assertNull(pending)
        }
    }

    @Test
    fun failedRevertRetainsTransactionForNextServiceStart() {
        restore = { Result.failure(IllegalStateException("切断")) }
        assertEquals(ComparisonResult.REVERT_FAILED, compare { ComparisonResult.REVERTED })
        assertEquals(transaction, pending)
        restore = {
            current = 1
            Result.success(Unit)
        }
        assertEquals(ComparisonResult.REVERTED, guard().recover())
        assertNull(guard().recover())
        assertEquals(2, commands)
        assertNull(pending)
    }

    @Test
    fun successfulCommandWithUnchangedDefaultFailsVerification() {
        restore = { Result.success(Unit) }
        assertEquals(
            ComparisonResult.REVERT_FAILED,
            compare { ComparisonResult.ABORTED_SETTLE_TIMEOUT },
        )
        assertEquals(transaction, pending)
        assertEquals(2, current)
    }

    @Test
    fun externalChangeIsNeverOverwritten() {
        val result = compare {
            current = 3
            ComparisonResult.REVERTED
        }
        assertEquals(ComparisonResult.ABORTED_ENVIRONMENTAL, result)
        assertEquals(3, current)
        assertEquals(0, commands)
        assertNull(pending)
    }

    @Test
    fun staleTransactionCannotClearANewerOne() {
        val newer = SwitchTransaction(1, 2)
        assertEquals(
            ComparisonResult.ABORTED_ENVIRONMENTAL,
            compare {
                pending = newer
                ComparisonResult.REVERTED
            },
        )
        assertEquals(0, commands)
        assertEquals(newer, pending)
    }

    @Test
    fun failedPersistencePreventsCandidateCommand() {
        canPersist = false
        assertEquals(ComparisonResult.ABORTED_ENVIRONMENTAL, compare { ComparisonResult.KEPT })
        assertEquals(1, current)
        assertEquals(0, commands)
    }

    @Test
    fun acceptedCandidateIsRecordedAndNotRolledBackOnRestart() {
        assertEquals(ComparisonResult.KEPT, compare { ComparisonResult.KEPT })
        assertNotNull(keptAt)
        assertNull(guard().recover())
        assertEquals(2, current)
        assertEquals(0, commands)
    }

    @Test
    fun unknownDefaultOnRestartLeavesRecoveryPending() {
        current = -1
        pending = transaction
        assertEquals(ComparisonResult.REVERT_FAILED, guard().recover())
        assertEquals(transaction, pending)
        assertEquals(0, commands)
    }

    @Test
    fun permissionAndBinderFailuresDeferBothSwitchPolicies() {
        assertEquals(CallState.UNKNOWN, CallState.read { throw SecurityException() })
        assertEquals(CallState.UNKNOWN, CallState.read { throw IllegalStateException() })
        assertFalse(CallState.UNKNOWN.allowsSwitch)
        assertFalse(CallState.read { true }.allowsSwitch)
        assertTrue(CallState.read { false }.allowsSwitch)
    }

    @Test
    fun callOrUnknownStateBeforeAdoptionForcesRollback() {
        for (state in listOf(CallState.IN_CALL, CallState.UNKNOWN)) {
            assertEquals(
                ComparisonResult.ABORTED_ENVIRONMENTAL,
                compare {
                    call = state
                    ComparisonResult.KEPT
                },
            )
            assertEquals(1, current)
            assertNull(keptAt)
        }
    }

    @Test
    fun failedVoiceSwitchDoesNotSkipSmsOrUndoDataSwitch() {
        val requested = mutableListOf<SimRole>()
        assertEquals(ComparisonResult.KEPT, compare { ComparisonResult.KEPT })
        val result =
            MonitorConfig(followVoice = true, followSms = true).switchFollowers {
                requested += it
                if (it == SimRole.VOICE) Result.failure(IllegalStateException())
                else Result.success(Unit)
            }
        assertEquals(listOf(SimRole.VOICE, SimRole.SMS), requested)
        assertEquals(setOf(SimRole.VOICE), result.failedRoles)
        assertNotNull(keptAt)
        assertEquals(2, current)
    }

    @Test
    fun exceptionDuringCommitCheckCannotReportAdoption() {
        val result =
            try {
                guard().run(transaction, { throw InterruptedException() }) {
                    current = 2
                    ComparisonResult.KEPT
                }
            } finally {
                Thread.interrupted()
            }
        assertEquals(ComparisonResult.ABORTED_ENVIRONMENTAL, result)
        assertEquals(1, current)
        assertNull(keptAt)
    }

    @Test
    fun recoveryAfterRestartDoesNotOverrideANewDefault() {
        pending = transaction
        current = 3
        assertEquals(ComparisonResult.ABORTED_ENVIRONMENTAL, guard().recover())
        assertNull(pending)
        assertEquals(0, commands)
    }
}
