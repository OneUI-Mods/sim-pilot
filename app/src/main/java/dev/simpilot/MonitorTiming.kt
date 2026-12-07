package dev.simpilot

internal object MonitorTiming {
    private const val DEGRADED_RECHECK_MS = 3_000L
    private const val MIN_BAD_SAMPLE_GAP_MS = 2_500L
    private const val QUOTA_COMPARISON_SETTLE_MS = 7_000L
    // 30秒の長時間遮断を避けるため、品質回復比較の反映待ちは最大12秒に短縮する
    private const val QUALITY_RECOVERY_SETTLE_MS = 12_000L
    private const val WAKE_CONTEXT_MAX_AGE_MS = 30_000L
    // Wi-Fi復帰専用モードではNetworkCallbackが即時反応するため、定期ポーリング間隔を広げて負荷を抑える
    private const val WIFI_RESTORE_IDLE_INTERVAL_MS = 120_000L

    fun shouldReplace(existingDeadline: Long, candidateDeadline: Long): Boolean =
        candidateDeadline < existingDeadline

    fun nextDelayMs(
        configuredIntervalMs: Long,
        enabled: Boolean,
        badSamples: Int,
        requiredBadSamples: Int,
        wifiRestoreOnly: Boolean = false,
    ): Long {
        if (!enabled && wifiRestoreOnly) {
            return maxOf(configuredIntervalMs, WIFI_RESTORE_IDLE_INTERVAL_MS)
        }
        val degraded = enabled && badSamples > 0
        return if (degraded) minOf(configuredIntervalMs, DEGRADED_RECHECK_MS)
        else configuredIntervalMs
    }

    fun comparisonSettleTimeoutMs(qualityRecovery: Boolean): Long =
        if (qualityRecovery) QUALITY_RECOVERY_SETTLE_MS else QUOTA_COMPARISON_SETTLE_MS

    fun shouldAcceptBadSample(currentCount: Int, lastAcceptedAt: Long, now: Long): Boolean =
        currentCount == 0 || now - lastAcceptedAt >= MIN_BAD_SAMPLE_GAP_MS

    fun freshWakeStartedAt(wakeStartedAt: Long?, cycleStartedAt: Long): Long? {
        val startedAt = wakeStartedAt ?: return null
        val age = cycleStartedAt - startedAt
        return startedAt.takeIf { age in 0..WAKE_CONTEXT_MAX_AGE_MS }
    }
}
