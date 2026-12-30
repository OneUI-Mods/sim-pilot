package dev.simpilot

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.telephony.SubscriptionManager
import java.util.concurrent.atomic.AtomicBoolean

/** 通信測定や消灯中の監視停止とは独立して、すべての回線の省電力設定を直列に照合する。 */
internal class PowerSavingController(
    private val context: Context,
    private val prefs: AppPreferences,
    private val isWifiActive: () -> Boolean,
    private val callState: () -> CallState,
    private val changes: (Int, Long) -> List<CellChanges>,
    private val onSynced: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val power = context.getSystemService(PowerManager::class.java)
    private val subscriptions = context.getSystemService(SubscriptionManager::class.java)
    private val policy = PowerSavingPolicy()
    private val logGate = PerKeyLogGate(10 * 60_000L)
    private val pending = AtomicBoolean()
    private val bypassCooldown = AtomicBoolean()
    private val retry = Runnable { request() }
    @Volatile private var closed = false
    @Volatile var screenOffAfterGrace = false
    private val masks =
        PowerSavingMasks(
            load = prefs::loadPowerSavingSavedMasks,
            save = prefs::savePowerSavingSavedMasks,
            read = { ShizukuBridge.getAllowedNetworkTypes(it).getOrThrow() },
            write = { id, mask -> ShizukuBridge.setAllowedNetworkTypes(id, mask).getOrThrow() },
            allowsSwitch = { restrict ->
                // 読み取り中に画面や設定が変わったら、次の判定で最新の状態を使う。
                (!restrict || (!closed && !pending.get() && prefs.load().powerSavingEnabled)) &&
                    callState().allowsSwitch
            },
            elapsed = SystemClock::elapsedRealtime,
        )

    fun request(immediateRestore: Boolean = false) {
        if (closed) return
        if (immediateRestore) bypassCooldown.set(true)
        if (!pending.compareAndSet(false, true)) return
        worker.execute {
            pending.set(false)
            if (!closed) sync(destroying = false)
        }
    }

    fun close() {
        closed = true
        main.removeCallbacksAndMessages(null)
        // 既に始まった書き込みの後に復元する。新サービスの処理も同じ列に入る。
        worker.execute {
            if (prefs.hasPowerSavingSavedMasks()) sync(destroying = true)
        }
    }

    private fun sync(destroying: Boolean) {
        val config = if (destroying) MonitorConfig() else prefs.load()
        val immediate = bypassCooldown.getAndSet(false)
        if (!config.powerSavingEnabled) masks.bypassCooldown()
        var nextAt = Long.MAX_VALUE
        val status = runCatching {
            val now = SystemClock.elapsedRealtime()
            val enabled = config.powerSavingEnabled
            val active =
                if (enabled || prefs.hasPowerSavingSavedMasks()) activeSubIds() else emptySet()
            val battery = if (enabled && config.powerSavingOnLowBattery) batteryState() else null
            val decision =
                policy.evaluate(
                    PowerSavingInput(
                        config,
                        now,
                        wifi = enabled && config.powerSavingOnWifi && isWifiActive(),
                        screenOffAfterGrace = screenOffAfterGrace && !power.isInteractive,
                        cellChanges = active.flatMap { changes(it, now) },
                        batteryPercent = battery?.first,
                        charging = battery?.second == true,
                    ),
                )
            if (immediate && !decision.restrict5g) masks.bypassCooldown()
            if (decision.highMobilityActive) nextAt = policy.mobilityUntil
            reconcile(config, decision, active) { delay ->
                nextAt = minOf(nextAt, SystemClock.elapsedRealtime() + delay)
            }
        }
            .getOrElse { error ->
                log("error", null, error = error)
                nextAt = SystemClock.elapsedRealtime() + ERROR_RETRY_MS
                context.getString(
                    if (error is SecurityException) R.string.monitor_grant_phone
                    else R.string.power_error,
                )
            }
        val restricted = masks.restrictedSubIds
        val restoring = !config.powerSavingEnabled && prefs.hasPowerSavingSavedMasks()
        val message =
            if (restoring) context.getString(R.string.power_restore_pending, status) else status
        val moving =
            config.powerSavingEnabled && SystemClock.elapsedRealtime() < policy.mobilityUntil
        AppState.update {
            it.copy(
                powerSavingActive = restricted.isNotEmpty(),
                powerSavingRestrictedSubIds = restricted,
                powerSavingHighMobility = moving,
                powerSavingStatus = message,
            )
        }
        if (!destroying && !closed)
            main.post {
                if (closed) return@post
                main.removeCallbacks(retry)
                if (nextAt != Long.MAX_VALUE)
                    main.postDelayed(
                        retry,
                        (nextAt - SystemClock.elapsedRealtime()).coerceAtLeast(1L),
                    )
                onSynced(message)
            }
    }

    private fun activeSubIds(): Set<Int> {
        if (
            context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) !=
                PackageManager.PERMISSION_GRANTED
        )
            throw SecurityException("READ_PHONE_STATE")
        return subscriptions.activeSubscriptionInfoList.orEmpty().mapTo(linkedSetOf()) {
            it.subscriptionId
        }
    }

    private fun batteryState(): Pair<Int?, Boolean> {
        // 電池残量の変化を常時購読せず、直近の状態だけを取得する。
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val manager = context.getSystemService(BatteryManager::class.java)
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent =
            if (scale > 0 && level in 0..scale) level * 100 / scale
            else
                manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf {
                    it in 0..100
                }
        val charging =
            when (sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
                BatteryManager.BATTERY_STATUS_CHARGING,
                BatteryManager.BATTERY_STATUS_FULL -> true
                else -> manager.isCharging
            }
        return percent to charging
    }

    private fun reconcile(
        config: MonitorConfig,
        decision: PowerSavingDecision,
        active: Set<Int>,
        schedule: (Long) -> Unit,
    ): String {
        val saved = prefs.loadPowerSavingSavedMasks().keys
        if (!config.powerSavingEnabled && saved.isEmpty())
            return context.getString(R.string.power_off)
        val targets =
            if (decision.restrict5g)
                PowerSavingPolicy.targetSubIds(
                    active,
                    SubscriptionManager.getDefaultDataSubscriptionId(),
                    config.powerSavingTarget,
                )
            else emptySet()
        val ids = (saved - targets) + targets
        val blocked =
            when {
                !ShizukuBridge.isReady() -> R.string.shizuku_waiting
                !ShizukuBridge.isGranted() -> R.string.shizuku_permission_required
                ids.isEmpty() -> null
                else ->
                    when (callState()) {
                        CallState.IN_CALL -> R.string.monitor_in_call
                        CallState.UNKNOWN -> R.string.monitor_call_unknown
                        CallState.IDLE -> null
                    }
            }
        if (blocked != null) {
            log("skipped", null, detail = context.getString(blocked))
            if (blocked == R.string.monitor_in_call || blocked == R.string.monitor_call_unknown)
                schedule(CALL_RETRY_MS)
            return context.getString(blocked)
        }

        var failure = false
        var deferred = false
        var cooling = false
        var inactive = false
        var external = false
        for (id in ids) {
            if (id !in active) {
                inactive = true
                log("skipped", id, detail = "inactive")
                continue
            }
            val applying = id in targets
            val change = runCatching {
                synchronized(SwitchAudit.commandLock) {
                    masks.sync(
                        id,
                        applying,
                        bypass = !config.powerSavingEnabled || decision.restrict5g && !applying,
                    )
                }
            }
                .getOrElse { error ->
                    failure = true
                    log("error", id, decision, error = error)
                    schedule(ERROR_RETRY_MS)
                    null
                }
            when (change) {
                PowerSavingMasks.Change.APPLIED -> log("applied", id, decision)
                PowerSavingMasks.Change.RESTORED -> log("restored", id, decision)
                PowerSavingMasks.Change.COOLDOWN -> {
                    cooling = true
                    schedule(masks.remainingMs(id))
                }
                PowerSavingMasks.Change.EXTERNAL -> {
                    external = true
                    log("skipped", id, decision, "external")
                }
                PowerSavingMasks.Change.DEFERRED -> {
                    if (pending.get() || closed) continue
                    deferred = true
                    log("skipped", id, decision, "deferred")
                    schedule(CALL_RETRY_MS)
                }
                else -> Unit
            }
        }
        val reason = decision.primaryReason
        return when {
            failure -> context.getString(R.string.power_error)
            deferred -> context.getString(R.string.monitor_call_unknown)
            inactive -> context.getString(R.string.power_wait_sim)
            cooling ->
                context.getString(
                    R.string.power_restricted,
                    context.getString(R.string.monitor_cooldown),
                )
            !config.powerSavingEnabled -> context.getString(R.string.power_off)
            reason != null && masks.restrictedSubIds.isNotEmpty() ->
                context.getString(R.string.power_restricted, reasonLabel(reason))
            external -> context.getString(R.string.power_external)
            reason != null -> context.getString(R.string.power_wait_sim)
            else -> context.getString(R.string.power_allowed)
        }
    }

    private fun reasonLabel(reason: PowerSavingReason) =
        context.getString(
            when (reason) {
                PowerSavingReason.WIFI -> R.string.power_reason_wifi
                PowerSavingReason.SCREEN_OFF -> R.string.power_reason_screen
                PowerSavingReason.HIGH_MOBILITY -> R.string.power_reason_mobility
                PowerSavingReason.LOW_BATTERY -> R.string.power_reason_battery
            },
        )

    private fun log(
        event: String,
        id: Int?,
        decision: PowerSavingDecision? = null,
        detail: String? = null,
        error: Throwable? = null,
    ) {
        val gate =
            if (event == "skipped" || event == "error")
                logGate.evaluate("$event:$id:$detail", SystemClock.elapsedRealtime())
            else LogGateDecision(shouldLog = true)
        if (!gate.shouldLog) return
        val fields =
            mapOf(
                "subId" to id,
                "detail" to detail,
                "reasons" to decision?.activeReasons?.joinToString(","),
                "reason" to PowerSavingPolicy.ALLOWED_NETWORK_TYPES_REASON_POWER,
                "suppressedSinceLastEntry" to gate.suppressedSinceLastEntry,
            )
        val message = context.getString(R.string.power_saving)
        if (error == null) DiagnosticLog.info(context, "power_saving_$event", message, fields)
        else DiagnosticLog.error(context, "power_saving_$event", message, fields, error)
    }

    private companion object {
        val worker = BackgroundExecutors.serial("SimPilotPowerSaving")
        const val CALL_RETRY_MS = 30_000L
        const val ERROR_RETRY_MS = 120_000L
    }
}
