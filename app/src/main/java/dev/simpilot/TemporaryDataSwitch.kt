package dev.simpilot

import java.util.UUID
import java.util.concurrent.CancellationException

internal enum class CallState {
    IN_CALL,
    IDLE,
    UNKNOWN;

    val allowsSwitch: Boolean
        get() = this == IDLE

    companion object {
        fun read(inCall: () -> Boolean): CallState =
            try {
                if (inCall()) IN_CALL else IDLE
            } catch (_: Exception) {
                UNKNOWN
            }
    }
}

internal data class SwitchTransaction(
    val originalSubId: Int,
    val candidateSubId: Int,
    val id: String = UUID.randomUUID().toString(),
)

internal enum class ComparisonResult {
    KEPT,
    REVERTED,
    REVERT_FAILED,
    ABORTED_SETTLE_TIMEOUT,
    ABORTED_ENVIRONMENTAL,
}

/** 一時切替の記録は、採用確定・復帰確認・外部変更のいずれかが判明するまで残す。 */
internal class TemporaryDataSwitch(
    private val pending: () -> SwitchTransaction?,
    private val begin: (SwitchTransaction) -> Boolean,
    private val complete: (SwitchTransaction, Long?) -> Boolean,
    private val currentDefault: () -> Int,
    private val restore: (SwitchTransaction) -> Result<Unit>,
    private val reportFailure: (Throwable) -> Unit,
) {
    // サービスが再作成されても、終了中の比較と起動時の復帰が競合しないようにする。
    private companion object {
        val comparisonLock = Any()
    }

    fun recover(): ComparisonResult? =
        synchronized(comparisonLock) {
            pending()?.let { revertIfStillOnCandidate(it) }
        }

    fun run(
        transaction: SwitchTransaction,
        canKeep: () -> Boolean,
        compare: () -> ComparisonResult,
    ): ComparisonResult =
        synchronized(comparisonLock) {
            if (currentDefault() != transaction.originalSubId || !begin(transaction)) {
                return ComparisonResult.ABORTED_ENVIRONMENTAL
            }
            var result = ComparisonResult.ABORTED_ENVIRONMENTAL
            var committed = false
            var interrupted = false
            try {
                result = compare()
                if (result == ComparisonResult.KEPT) {
                    committed =
                        !Thread.currentThread().isInterrupted &&
                            currentDefault() == transaction.candidateSubId &&
                            canKeep() &&
                            complete(transaction, System.currentTimeMillis())
                    if (!committed) result = ComparisonResult.ABORTED_ENVIRONMENTAL
                }
            } catch (_: InterruptedException) {
                result = ComparisonResult.ABORTED_ENVIRONMENTAL
                interrupted = true
            } catch (_: CancellationException) {
                result = ComparisonResult.ABORTED_ENVIRONMENTAL
            } catch (error: Exception) {
                reportFailure(error)
                result = ComparisonResult.ABORTED_ENVIRONMENTAL
            } finally {
                // 復帰コマンドの反映待ちまで割り込まれないよう、割り込み状態は処理後に戻す。
                interrupted = Thread.interrupted() || interrupted
                try {
                    if (!committed) {
                        val recovery = revertIfStillOnCandidate(transaction)
                        if (recovery != ComparisonResult.REVERTED) result = recovery
                    }
                } finally {
                    if (interrupted) Thread.currentThread().interrupt()
                }
            }
            result
        }

    private fun revertIfStillOnCandidate(transaction: SwitchTransaction): ComparisonResult {
        return try {
            if (pending() != transaction) return ComparisonResult.ABORTED_ENVIRONMENTAL
            val before = currentDefault()
            if (before == transaction.candidateSubId) {
                restore(transaction).getOrThrow()
            }
            val after = currentDefault()
            check(after in 0 until Int.MAX_VALUE && after != transaction.candidateSubId) {
                "元のデータSIMへの復帰を確認できません"
            }
            check(complete(transaction, null)) { "一時切替の終了を記録できません" }
            if (after == transaction.originalSubId) ComparisonResult.REVERTED
            else ComparisonResult.ABORTED_ENVIRONMENTAL
        } catch (error: Exception) {
            reportFailure(error)
            ComparisonResult.REVERT_FAILED
        }
    }
}

internal data class FollowerResult(val failedRoles: Set<SimRole>) {
    val status: String
        get() =
            if (failedRoles.isEmpty()) "" else " · ${failedRoles.joinToString { it.label }}の追従に失敗"
}

internal fun MonitorConfig.followers(): List<SimRole> = buildList {
    if (followVoice) add(SimRole.VOICE)
    if (followSms) add(SimRole.SMS)
}

internal fun MonitorConfig.switchFollowers(switch: (SimRole) -> Result<Unit>): FollowerResult =
    FollowerResult(
        followers().filterTo(linkedSetOf()) { role ->
            runCatching { switch(role).isFailure }.getOrDefault(true)
        },
    )
