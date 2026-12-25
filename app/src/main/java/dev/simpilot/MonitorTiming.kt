package dev.simpilot

internal object MonitorTiming {
    const val SPEED_MIN_INTERVAL_MS = 30_000L
    const val SPEED_CACHE_MS = 15_000L
    private const val DEGRADED_RECHECK_MS = 3_000L
    private const val MIN_BAD_SAMPLE_GAP_MS = 2_500L
    private const val QUOTA_COMPARISON_SETTLE_MS = 7_000L
    private const val QUALITY_RECOVERY_SETTLE_MS = 12_000L
    // 疎通不能時だけ、データSIMの切替後にVPNが再接続する猶予を延ばす。
    private const val OUTAGE_RECOVERY_SETTLE_MS = 15_000L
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

    fun comparisonSettleTimeoutMs(
        qualityRecovery: Boolean,
        currentConnectivityFailure: Boolean = false,
    ): Long =
        when {
            !qualityRecovery -> QUOTA_COMPARISON_SETTLE_MS
            currentConnectivityFailure -> OUTAGE_RECOVERY_SETTLE_MS
            else -> QUALITY_RECOVERY_SETTLE_MS
        }

    fun shouldAcceptBadSample(currentCount: Int, lastAcceptedAt: Long, now: Long): Boolean =
        currentCount == 0 || now - lastAcceptedAt >= MIN_BAD_SAMPLE_GAP_MS

    fun freshWakeStartedAt(wakeStartedAt: Long?, cycleStartedAt: Long): Long? {
        val startedAt = wakeStartedAt ?: return null
        val age = cycleStartedAt - startedAt
        return startedAt.takeIf { age in 0..WAKE_CONTEXT_MAX_AGE_MS }
    }
}

/** 大容量の測定は失敗時も間隔を空け、短い再確認では同じ回線の直近値だけを使う。 */
internal class SpeedProbeCache {
    private data class Measurement(val at: Long, val speed: Long?)

    private val measurements = mutableMapOf<Int, Measurement>()

    fun due(
        subId: Int,
        now: Long,
        intervalMs: Long = MonitorTiming.SPEED_MIN_INTERVAL_MS,
    ): Boolean {
        val previous = measurements[subId] ?: return true
        return now - previous.at >= maxOf(intervalMs, MonitorTiming.SPEED_MIN_INTERVAL_MS)
    }

    fun recent(subId: Int, now: Long): Long? =
        measurements[subId]?.takeIf { now - it.at in 0 until MonitorTiming.SPEED_CACHE_MS }?.speed

    fun record(subId: Int, at: Long, speed: Long?) {
        measurements[subId] = Measurement(at, speed)
    }

    fun retain(activeIds: Set<Int>) {
        measurements.keys.retainAll(activeIds)
    }
}
