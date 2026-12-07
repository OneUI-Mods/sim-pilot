package dev.simpilot

import kotlin.math.roundToLong

/**
 * 自動切替のヒステリシス、ピンポン抑制、候補別バックオフ、手動切替の尊重を管理する純粋な制御状態。 Androidフレームワーク非依存のため、ユニットテストやログ再現テストでそのまま検証できる。
 */
internal class SwitchControlState {
    private data class CandidateBackoff(
        val consecutiveFailures: Int,
        val lastTrialAtMs: Long,
        val lastCandidateDbm: Int?,
        val lastWasQuota: Boolean,
    )

    private val candidateBackoffs = mutableMapOf<Int, CandidateBackoff>()
    private val recentAutoSwitchesMs = ArrayDeque<Long>()
    private var lastManualSwitchAtMs: Long = Long.MIN_VALUE

    /** ユーザーまたは外部要因によるデータSIM切替を記録し、一定時間の一時保持を開始する。 */
    @Synchronized
    fun recordManualSwitch(nowMs: Long) {
        lastManualSwitchAtMs = nowMs
    }

    /** 自動切替（auto_failover または比較測定での採用）を記録する。 */
    @Synchronized
    fun recordAutoSwitch(nowMs: Long, targetSubId: Int) {
        candidateBackoffs.remove(targetSubId)
        recentAutoSwitchesMs.addLast(nowMs)
        trimSwitchHistory(nowMs)
    }

    /** 比較測定の失敗（元のSIMへ復帰または中断）を記録し、候補別バックオフを進める。 */
    @Synchronized
    fun recordTrialFailure(
        candidateSubId: Int,
        nowMs: Long,
        candidateDbm: Int?,
        isQuotaTrial: Boolean,
    ) {
        val previous = candidateBackoffs[candidateSubId]
        val nextFailures = ((previous?.consecutiveFailures ?: 0) + 1).coerceAtMost(4)
        candidateBackoffs[candidateSubId] =
            CandidateBackoff(
                consecutiveFailures = nextFailures,
                lastTrialAtMs = nowMs,
                lastCandidateDbm = candidateDbm,
                lastWasQuota = isQuotaTrial,
            )
    }

    /** 比較測定の開始を記録する（開始時刻の基準を更新する）。 */
    @Synchronized
    fun recordTrialStarted(
        candidateSubId: Int,
        nowMs: Long,
        candidateDbm: Int?,
        isQuotaTrial: Boolean,
    ) {
        val previous = candidateBackoffs[candidateSubId]
        candidateBackoffs[candidateSubId] =
            CandidateBackoff(
                consecutiveFailures = previous?.consecutiveFailures ?: 0,
                lastTrialAtMs = nowMs,
                lastCandidateDbm = candidateDbm,
                lastWasQuota = isQuotaTrial,
            )
    }

    /** 候補SIMに対して比較測定を再実行してよいかをバックオフ付きで判定する。 */
    @Synchronized
    fun canRunComparisonTrial(
        candidateSubId: Int,
        nowMs: Long,
        candidateDbm: Int?,
        isQuotaTrial: Boolean,
        connectivityFailure: Boolean,
    ): Boolean {
        val state = candidateBackoffs[candidateSubId] ?: return true
        val elapsed = nowMs - state.lastTrialAtMs
        if (elapsed < 0L) return true

        val radioImprovedClearly =
            candidateDbm != null &&
                state.lastCandidateDbm != null &&
                candidateDbm - state.lastCandidateDbm >= RADIO_RECOVERY_GAIN_DB
        val effectiveFailures =
            if (radioImprovedClearly) (state.consecutiveFailures - 1).coerceAtLeast(0)
            else state.consecutiveFailures

        val baseDelayMs =
            if (isQuotaTrial) QUOTA_TRIAL_BASE_COOLDOWN_MS else QUALITY_TRIAL_BASE_COOLDOWN_MS
        val maxDelayMs =
            if (isQuotaTrial) QUOTA_TRIAL_MAX_COOLDOWN_MS else QUALITY_TRIAL_MAX_COOLDOWN_MS
        var requiredDelayMs =
            (baseDelayMs shl effectiveFailures.coerceAtMost(3)).coerceAtMost(maxDelayMs)

        // 完全な疎通不能時は最大3分まで短縮するが、直前の失敗直後に連打はしない
        if (connectivityFailure && !isQuotaTrial) {
            requiredDelayMs = minOf(requiredDelayMs, OUTAGE_TRIAL_CAP_COOLDOWN_MS)
        }
        return elapsed >= requiredDelayMs
    }

    /** 直近の自動切替頻度に応じたピンポン防止クールダウン時間を返す。 */
    @Synchronized
    fun effectiveCooldownMs(
        configuredCooldownMs: Long,
        nowMs: Long,
        hardOutOfService: Boolean,
    ): Long {
        trimSwitchHistory(nowMs)
        val safeBase = configuredCooldownMs.coerceAtLeast(0L)
        if (hardOutOfService) return safeBase
        return when {
            recentAutoSwitchesMs.size >= 2 -> maxOf(safeBase, PING_PONG_LEVEL2_COOLDOWN_MS)
            recentAutoSwitchesMs.size == 1 -> maxOf(safeBase, PING_PONG_LEVEL1_COOLDOWN_MS)
            else -> safeBase
        }
    }

    /** ユーザーの手動切替を尊重して自動介入を控える期間中かどうかを返す。 */
    @Synchronized
    fun isManualSwitchHoldActive(
        configuredCooldownMs: Long,
        nowMs: Long,
        hardOutOfService: Boolean,
    ): Boolean {
        if (hardOutOfService || lastManualSwitchAtMs == Long.MIN_VALUE) return false
        val elapsed = nowMs - lastManualSwitchAtMs
        if (elapsed < 0L) return false
        val holdMs = maxOf(configuredCooldownMs, MANUAL_SWITCH_HOLD_MS)
        return elapsed < holdMs
    }

    /** SIM構成が変わった場合などに履歴をリセットする。 */
    @Synchronized
    fun clearCandidateBackoffs() {
        candidateBackoffs.clear()
    }

    private fun trimSwitchHistory(nowMs: Long) {
        while (recentAutoSwitchesMs.isNotEmpty()) {
            val age = nowMs - recentAutoSwitchesMs.first()
            if (age < 0L || age > PING_PONG_WINDOW_MS) {
                recentAutoSwitchesMs.removeFirst()
            } else {
                break
            }
        }
    }

    companion object {
        internal const val QUALITY_TRIAL_BASE_COOLDOWN_MS = 5L * 60_000L
        internal const val QUALITY_TRIAL_MAX_COOLDOWN_MS = 30L * 60_000L
        internal const val OUTAGE_TRIAL_CAP_COOLDOWN_MS = 3L * 60_000L
        internal const val QUOTA_TRIAL_BASE_COOLDOWN_MS = 30L * 60_000L
        internal const val QUOTA_TRIAL_MAX_COOLDOWN_MS = 60L * 60_000L
        internal const val PING_PONG_WINDOW_MS = 15L * 60_000L
        internal const val PING_PONG_LEVEL1_COOLDOWN_MS = 3L * 60_000L
        internal const val PING_PONG_LEVEL2_COOLDOWN_MS = 5L * 60_000L
        internal const val MANUAL_SWITCH_HOLD_MS = 5L * 60_000L
        internal const val RADIO_RECOVERY_GAIN_DB = 10
    }
}

/** TLSハンドシェイクやTCPスロースタート初動を除いた実効スループット（kbps）を算出するヘルパー。 大きなレスポンスを時間上限付きで読み取り、低速回線での長時間ブロッキングも防ぐ。 */
internal object SpeedMeasurement {
    const val PAYLOAD_BYTES = 524_288
    const val WARMUP_BYTES = 32_768L
    const val MIN_STEADY_BYTES = 32_768L
    const val MEASURE_BUDGET_NS = 2_000_000_000L
    private const val MIN_STEADY_DURATION_NS = 15_000_000L
    private const val MIN_TOTAL_DURATION_NS = 10_000_000L

    /**
     * チャンク受信の経過から実効速度（kbps）を算出する。 ウォームアップ後の定常転送区間が十分に取れた場合はその区間を優先し、
     * 極低速回線でウォームアップ未満のまま上限時間に達した場合は本文全体から算出する。
     */
    fun calculateKbps(
        bodyStartNs: Long,
        bodyEndNs: Long,
        totalBytes: Long,
        steadyStartNs: Long?,
        bytesAtSteadyStart: Long,
    ): Long? {
        if (totalBytes <= 0L) return null
        if (steadyStartNs != null) {
            val steadyBytes = totalBytes - bytesAtSteadyStart
            val steadyNs = bodyEndNs - steadyStartNs
            if (steadyBytes >= MIN_STEADY_BYTES && steadyNs >= MIN_STEADY_DURATION_NS) {
                val seconds = steadyNs / 1_000_000_000.0
                return ((steadyBytes * 8.0 / 1_000.0) / seconds).roundToLong().coerceAtLeast(1L)
            }
        }
        val totalNs = (bodyEndNs - bodyStartNs).coerceAtLeast(MIN_TOTAL_DURATION_NS)
        val seconds = totalNs / 1_000_000_000.0
        return ((totalBytes * 8.0 / 1_000.0) / seconds).roundToLong().coerceAtLeast(1L)
    }
}
