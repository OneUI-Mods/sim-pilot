package dev.simpilot

internal enum class ProbeMode(
    val speedIntervalMs: Long,
    val speedMinIntervalMs: Long,
    val realtimeGapMs: Long,
    val radioIntervalMs: Long,
    val alternateIntervalMs: Long,
) {
    NORMAL(15 * 60_000L, MonitorTiming.SPEED_MIN_INTERVAL_MS, 10_000L, 10_000L, 5 * 60_000L),
    POWER_SAVING(60 * 60_000L, 90_000L, 30_000L, 30_000L, 15 * 60_000L),
    HIGH_MOBILITY(60 * 60_000L, 120_000L, 45_000L, 30_000L, 15 * 60_000L),
}

internal object MonitorTiming {
    const val SPEED_MIN_INTERVAL_MS = 30_000L
    const val SPEED_CACHE_MS = 15_000L
    const val HEALTHY_RADIO_SPEED_COOLDOWN_MS = 5L * 60_000L
    private const val DEGRADED_RECHECK_MS = 3_000L
    private const val MOBILITY_RECHECK_MS = 20_000L
    private const val MIN_BAD_SAMPLE_GAP_MS = 2_500L
    private const val QUOTA_COMPARISON_SETTLE_MS = 7_000L
    private const val QUALITY_RECOVERY_SETTLE_MS = 12_000L
    // 疎通不能時だけ、データSIMの切替後にVPNが再接続する猶予を延ばす。
    private const val OUTAGE_RECOVERY_SETTLE_MS = 15_000L
    private const val WAKE_CONTEXT_MAX_AGE_MS = 30_000L
    // Wi-Fi復帰専用モードではNetworkCallbackが即時反応するため、定期ポーリング間隔を広げて負荷を抑える
    private const val WIFI_RESTORE_IDLE_INTERVAL_MS = 120_000L
    // Wi-Fiの切断や既定回線の変更は通知で検出するため、復帰処理が不要な間は定期確認を減らす。
    private const val WIFI_STABLE_IDLE_INTERVAL_MS = 300_000L
    private val CELLULAR_ONLY_TRIGGERS =
        setOf(
            "signal_level",
            "network_type",
            "radio_topology",
            "data_connection",
            "cellular_network_available",
            "cellular_network_lost",
            "cellular_network_capabilities",
        )

    fun shouldReplace(existingDeadline: Long, candidateDeadline: Long): Boolean =
        candidateDeadline < existingDeadline

    fun periodicSpeedIntervalMs(
        configuredIntervalSeconds: Int,
        mode: ProbeMode = ProbeMode.NORMAL,
    ): Long = maxOf(configuredIntervalSeconds * 60_000L, mode.speedIntervalMs)

    fun periodicAlternateDue(
        configuredIntervalSeconds: Int,
        elapsed: Long,
        mode: ProbeMode,
    ): Boolean =
        mode != ProbeMode.HIGH_MOBILITY &&
            elapsed >= maxOf(configuredIntervalSeconds * 20_000L, mode.alternateIntervalMs)

    fun shouldMeasureSpeed(
        wakeCycle: Boolean,
        hasCellularNetwork: Boolean,
        latencyMs: Long?,
        latencyProbeFailed: Boolean,
        speedDue: Boolean,
        periodicSpeedDue: Boolean,
        forceDeepProbe: Boolean,
        weakSignal: Boolean,
        radioQualityPoor: Boolean,
        latencyThresholdMs: Int,
        recentHealthySpeed: Boolean,
        mode: ProbeMode = ProbeMode.NORMAL,
    ): Boolean {
        if (
            wakeCycle || !hasCellularNetwork || latencyProbeFailed || latencyMs == null || !speedDue
        )
            return false
        if (forceDeepProbe) return true
        val highLatency =
            when (mode) {
                ProbeMode.NORMAL -> latencyMs > latencyThresholdMs * 2L / 3L
                ProbeMode.POWER_SAVING -> latencyMs > latencyThresholdMs * 5L / 6L
                ProbeMode.HIGH_MOBILITY -> return latencyMs >= latencyThresholdMs
            }
        if (highLatency) return true
        // 無線品質だけが悪化した場合に限り、直近の良好な実測値をもとに再測定を控える。
        return weakSignal || periodicSpeedDue || (radioQualityPoor && !recentHealthySpeed)
    }

    fun shouldScheduleWakeFollowUp(
        measuredDegradation: Boolean,
        weakSignal: Boolean,
        latencyProbeFailed: Boolean,
        validated: Boolean,
    ): Boolean = measuredDegradation || weakSignal || latencyProbeFailed || !validated

    fun shouldIgnoreRealtimeTrigger(
        trigger: String,
        autoSwitchEnabled: Boolean,
        onWifi: Boolean,
    ): Boolean = (!autoSwitchEnabled || onWifi) && trigger in CELLULAR_ONLY_TRIGGERS

    fun realtimeTriggerDelayMs(
        isNoisyTrigger: Boolean,
        baseDelayMs: Long,
        configuredIntervalMs: Long,
        lastHealthyProbeAtElapsed: Long,
        nowElapsed: Long,
        badSamples: Int,
        mode: ProbeMode = ProbeMode.NORMAL,
    ): Long {
        if (!isNoisyTrigger || badSamples > 0 || lastHealthyProbeAtElapsed <= 0L) return baseDelayMs
        val minGap =
            if (mode == ProbeMode.NORMAL)
                minOf(configuredIntervalMs.coerceAtLeast(baseDelayMs), mode.realtimeGapMs)
            else mode.realtimeGapMs
        val elapsed = (nowElapsed - lastHealthyProbeAtElapsed).coerceAtLeast(0L)
        return if (elapsed >= minGap) baseDelayMs else maxOf(baseDelayMs, minGap - elapsed)
    }

    fun nextDelayMs(
        configuredIntervalMs: Long,
        enabled: Boolean,
        badSamples: Int,
        requiredBadSamples: Int,
        wifiRestoreOnly: Boolean = false,
        wifiStable: Boolean = false,
        watchMobility: Boolean = false,
    ): Long {
        if (wifiStable) return maxOf(configuredIntervalMs, WIFI_STABLE_IDLE_INTERVAL_MS)
        if (!enabled && watchMobility) return minOf(configuredIntervalMs, MOBILITY_RECHECK_MS)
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
        mode: ProbeMode = ProbeMode.NORMAL,
        speedThresholdKbps: Int = 0,
    ): Boolean {
        val previous = measurements[subId] ?: return true
        // 前回が低速または失敗なら、回復確認や切替判断を遅らせない。
        val minimum =
            if (previous.speed != null && previous.speed >= speedThresholdKbps)
                mode.speedMinIntervalMs
            else MonitorTiming.SPEED_MIN_INTERVAL_MS
        return now - previous.at >= maxOf(intervalMs, minimum)
    }

    fun recent(subId: Int, now: Long): Long? =
        measurements[subId]?.takeIf { now - it.at in 0 until MonitorTiming.SPEED_CACHE_MS }?.speed

    /** 再測定を抑える判断にだけ使い、品質判定に使う速度の有効期間は延ばさない。 */
    fun isRecentHealthySpeed(
        subId: Int,
        now: Long,
        thresholdKbps: Int,
        cooldownMs: Long = MonitorTiming.HEALTHY_RADIO_SPEED_COOLDOWN_MS,
    ): Boolean {
        val measurement = measurements[subId] ?: return false
        val speed = measurement.speed ?: return false
        return speed >= thresholdKbps && now - measurement.at in 0 until cooldownMs
    }

    fun record(subId: Int, at: Long, speed: Long?) {
        measurements[subId] = Measurement(at, speed)
    }

    fun retain(activeIds: Set<Int>) {
        measurements.keys.retainAll(activeIds)
    }
}
