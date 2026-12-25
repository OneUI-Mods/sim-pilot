package dev.simpilot

internal data class LogGateDecision(
    val shouldLog: Boolean,
    val suppressedSinceLastEntry: Int = 0,
)

internal data class DecisionKey(
    val dataSubId: Int,
    val candidateSubId: Int?,
    val verdict: QualityVerdict,
    val candidateStatus: LatencyStatus?,
    val callState: CallState,
    val manualHold: Boolean,
    val cooldown: Boolean,
    val failures: Int,
    val quotaEligible: Boolean,
)

/** 状態が変わらない間は、同じ判定の記録を一定間隔にまとめる。 */
internal class RepeatedStateLogGate(private val repeatIntervalMs: Long) {
    private var lastObservedKey: Any? = null
    private var lastLoggedAt = Long.MIN_VALUE
    private var suppressed = 0

    @Synchronized
    fun evaluate(key: Any, now: Long): LogGateDecision {
        val stateChanged = key != lastObservedKey
        val intervalElapsed = elapsedSince(lastLoggedAt, now) >= repeatIntervalMs
        if (stateChanged || intervalElapsed) {
            val decision = LogGateDecision(true, suppressed)
            lastObservedKey = key
            lastLoggedAt = now
            suppressed = 0
            return decision
        }

        suppressed++
        return LogGateDecision(false)
    }
}

/** 通知元ごとに記録間隔を制限し、省略した回数を保持する。 */
internal class PerKeyLogGate(private val repeatIntervalMs: Long) {
    private data class State(var lastLoggedAt: Long, var suppressed: Int)

    private val states = mutableMapOf<String, State>()

    @Synchronized
    fun evaluate(key: String, now: Long): LogGateDecision {
        val state = states[key]
        if (state == null) {
            states[key] = State(now, 0)
            return LogGateDecision(true)
        }
        if (elapsedSince(state.lastLoggedAt, now) >= repeatIntervalMs) {
            val decision = LogGateDecision(true, state.suppressed)
            state.lastLoggedAt = now
            state.suppressed = 0
            return decision
        }

        state.suppressed++
        return LogGateDecision(false)
    }
}

private fun elapsedSince(previous: Long, now: Long): Long =
    if (previous == Long.MIN_VALUE || now < previous) Long.MAX_VALUE else now - previous
