package dev.simpilot

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.TelephonyNetworkSpecifier
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.telecom.TelecomManager
import android.telephony.AccessNetworkConstants
import android.telephony.CellIdentityLte
import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.NetworkRegistrationInfo
import android.telephony.ServiceState
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.floor
import kotlin.math.roundToLong
import rikka.shizuku.Shizuku

class MonitorService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val usageWorker = BackgroundExecutors.serial("SimPilotUsage")
    private val radioWorker = Executors.newSingleThreadScheduledExecutor()
    private val probeRunner = BoundedProbeRunner()
    private val disconnectWorker = BackgroundExecutors.serial("SimPilotDisconnect", daemon = true)
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var prefs: AppPreferences
    private lateinit var powerSaving: PowerSavingController
    @Volatile private var stopAfterRestore = false
    private var lastNotificationMessage: String? = null
    private val powerSavingScreenOffRunnable = Runnable {
        if (!powerManager.isInteractive && !stopped.get()) {
            powerSaving.screenOffAfterGrace = true
            requestPowerSaving()
        }
    }
    private val batteryReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent?) {
                if (prefs.load().powerSavingOnLowBattery) requestPowerSaving()
            }
        }

    private fun requestPowerSaving() {
        if (prefs.load().powerSavingEnabled || prefs.hasPowerSavingSavedMasks())
            powerSaving.request()
    }

    private fun onPowerSavingSynced(status: String) {
        if (stopped.get()) return
        val config = prefs.load()
        if (stopAfterRestore && !config.powerSavingEnabled && !prefs.hasPowerSavingSavedMasks()) {
            stopSelf()
            return
        }
        val message =
            when {
                stopAfterRestore -> status
                config.powerSavingEnabled && !config.enabled && !config.wifiRestoreEnabled ->
                    getString(R.string.power_running, status)
                else -> null
            }
        if (message != null) AppState.update { it.copy(status = message) }
        val notificationText =
            message
                ?: if (config.powerSavingEnabled) status else getString(R.string.monitor_background)
        if (notificationText != lastNotificationMessage) {
            startAsForeground(notificationText)
            lastNotificationMessage = notificationText
        }
    }

    private fun probeMode(config: MonitorConfig = prefs.load()) =
        PowerSavingPolicy.probes(config, AppState.current().powerSavingHighMobility)

    private lateinit var switchAudit: SwitchAudit
    private lateinit var sims: SimRepository
    private lateinit var connectivity: ConnectivityManager
    private lateinit var powerManager: PowerManager
    private lateinit var subscriptionManager: SubscriptionManager
    @Volatile private var badSamples = 0
    @Volatile private var lastHealthyProbeAtElapsed = 0L
    @Volatile private var configuredIntervalMs = 30_000L
    private var lastAcceptedBadSampleAtElapsed = 0L
    private var latencyEndpointIndex = 0
    private val speedCache = SpeedProbeCache()
    private val temporarySwitch by lazy {
        TemporaryDataSwitch(
            pending = prefs::pendingTransaction,
            begin = prefs::beginTransaction,
            complete = prefs::completeTransaction,
            currentDefault = SubscriptionManager::getDefaultDataSubscriptionId,
            restore = { transaction ->
                setDefaultWithAudit(
                    SimRole.DATA,
                    transaction.originalSubId,
                    "comparison_revert",
                    AppState.current().lines,
                    transaction = transaction,
                )
            },
            reportFailure = { error ->
                DiagnosticLog.error(
                    this,
                    "comparison_error",
                    getString(R.string.log_comparison_error),
                    error = error,
                )
            },
        )
    }
    private var comparisonRevertGraceUntilElapsed = 0L
    private var lastPeriodicAlternateProbeAtElapsed = 0L
    private var lastRadioRefreshAtElapsed = 0L
    private var lastRadioTopology: Map<Int, String> = emptyMap()
    private val servingCellChangeHistory = ServingCellChangeHistory()
    private val registrationHistory = ServingCellChangeHistory()
    private val shellCellHistory = ServingCellChangeHistory()
    private var shellCellRefreshScheduled = false
    private val alternateProbeCache = mutableMapOf<Int, TimedQualitySample>()
    private val usageCache = ConcurrentHashMap<Int, TimedUsage>()
    private val controlState = SwitchControlState()
    @Volatile private var autoSwitchEnabled = false
    @Volatile private var onWifi = false
    @Volatile private var directAlternateRetryAfterElapsed = 0L
    private var consecutiveDirectAlternateFailures = 0
    @Volatile private var lastActiveSubIds = emptySet<Int>()
    private var networkCallbackRegistered = false
    private var cellularNetworkCallbackRegistered = false
    private val cellularNetworks = ConcurrentHashMap.newKeySet<Network>()
    private var subscriptionListenerRegistered = false
    private var settingsObserverRegistered = false
    private var unlockReceiverRegistered = false
    private var screenReceiverRegistered = false
    private var shizukuListenersRegistered = false
    private var scheduledAtElapsed = Long.MAX_VALUE
    @Volatile private var backendInfo: SwitchBackendInfo? = null
    private val stopped = AtomicBoolean(false)
    @Volatile private var interruptedByCall = false
    private val cycleInFlight = AtomicBoolean(false)
    private val rerunRequested = AtomicBoolean(false)
    private val forceDeepProbeRequested = AtomicBoolean(false)
    private val usageRefreshInFlight = AtomicBoolean(false)
    private val radioRefreshInFlight = AtomicBoolean(false)
    private val activeProbeConnection = AtomicReference<ProbeConnection?>(null)
    private val lastWakeAtElapsed = AtomicReference<Long?>(null)
    private val realtimeTriggerLogGate = PerKeyLogGate(REALTIME_TRIGGER_LOG_INTERVAL_MS)
    private val stableCycleLogGate = RepeatedStateLogGate(STEADY_GOOD_LOG_INTERVAL_MS)
    private val steadyQualityLogGate = RepeatedStateLogGate(STEADY_GOOD_LOG_INTERVAL_MS)
    private val radioSnapshotLogGates = mutableMapOf<Int, RepeatedStateLogGate>()
    private val shellCellErrorLogGate = RepeatedStateLogGate(STABLE_LOG_INTERVAL_MS)
    private val decisionLogGate = RepeatedStateLogGate(STABLE_LOG_INTERVAL_MS)
    private val scheduledCycle = Runnable {
        scheduledAtElapsed = Long.MAX_VALUE
        if (!stopped.get()) enqueueCycle(forceDeepProbe = false)
    }
    private val defaultCapabilityEvents = NetworkCapabilityEvents()
    private val cellularCapabilityEvents = NetworkCapabilityEvents()
    private val networkCallback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // 前の回線の状態を引き継がず、直後の onCapabilitiesChanged で通信方式を確定する。
                onWifi = false
                requestPowerSaving()
                requestRealtimeCheck("network_available", 250)
            }

            override fun onLost(network: Network) {
                onWifi = false
                defaultCapabilityEvents.lost(network)
                requestPowerSaving()
                requestRealtimeCheck("network_lost", 250)
            }

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities,
            ) {
                val wifiActive =
                    networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                // 同じ既定回線のまま通信方式が変わった場合も、直近の測定による再確認の延期を避ける。
                if (wifiActive != onWifi) {
                    lastHealthyProbeAtElapsed = 0L
                    requestPowerSaving()
                }
                onWifi = wifiActive
                if (defaultCapabilityEvents.changed(network, networkCapabilities))
                    requestRealtimeCheck("network_capabilities", 250)
            }
        }
    private val cellularNetworkCallback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                cellularNetworks += network
                requestRealtimeCheck("cellular_network_available", 250)
            }

            override fun onLost(network: Network) {
                cellularNetworks -= network
                cellularCapabilityEvents.lost(network)
                requestRealtimeCheck("cellular_network_lost", 250)
            }

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities,
            ) {
                cellularNetworks += network
                if (cellularCapabilityEvents.changed(network, networkCapabilities))
                    requestRealtimeCheck("cellular_network_capabilities", 250)
            }
        }
    private val subscriptionsChangedListener =
        object : SubscriptionManager.OnSubscriptionsChangedListener() {
            override fun onSubscriptionsChanged() {
                lastHealthyProbeAtElapsed = 0L
                resetDirectAlternateFailures()
                requestPowerSaving()
                requestRealtimeCheck("active_subscriptions", 200)
            }
        }
    private val defaultSubscriptionReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent?) {
                if (intent?.action == TelephonyManager.ACTION_PHONE_STATE_CHANGED) {
                    // 消灯中や復元専用の起動時は通常の通話コールバックが停止している。
                    if (!powerManager.isInteractive || stopAfterRestore) requestPowerSaving()
                    return
                }
                lastHealthyProbeAtElapsed = 0L
                DiagnosticLog.info(
                    this@MonitorService,
                    "subscription_event",
                    getString(R.string.log_subscription_event),
                    mapOf("action" to intent?.action),
                )
                requestPowerSaving()
                requestRealtimeCheck("default_subscription", 150)
            }
        }
    private val unlockReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent?) {
                val action = intent?.action ?: return
                val unlocked = getSystemService(UserManager::class.java).isUserUnlocked
                if (unlocked) prefs.migrateIfUnlocked()
                // 起動後の初回解除だけ強制測定し、通常のロック解除は画面復帰時の判定に任せる。
                val forceCheck =
                    action == Intent.ACTION_USER_UNLOCKED && unlocked && prefs.claimUnlockCheck()
                DiagnosticLog.info(
                    this@MonitorService,
                    "unlock_event",
                    getString(R.string.log_unlock),
                    mapOf(
                        "action" to action,
                        "userUnlocked" to unlocked,
                        "forceCheck" to forceCheck,
                    ),
                )
                requestPowerSaving()
                if (forceCheck) scheduleNext(0, forceDeepProbe = true)
            }
        }
    private val screenReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        if (powerManager.isInteractive) return
                        mainHandler.removeCallbacks(powerSavingScreenOffRunnable)
                        powerSaving.screenOffAfterGrace = false
                        if (prefs.load().powerSavingEnabled && prefs.load().powerSavingOnScreenOff)
                            mainHandler.postDelayed(
                                powerSavingScreenOffRunnable,
                                PowerSavingPolicy.SCREEN_OFF_GRACE_MS,
                            )
                        cancelScheduledCycle()
                        cancelActiveProbe()
                        forceDeepProbeRequested.set(false)
                        rerunRequested.set(false)
                        badSamples = 0
                        sims.pause()
                        AppState.update {
                            it.copy(status = getString(R.string.monitor_sleeping), badSamples = 0)
                        }
                        DiagnosticLog.info(
                            this@MonitorService,
                            "sleep_paused",
                            getString(R.string.log_sleep_paused),
                        )
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        if (!powerManager.isInteractive) return
                        lastHealthyProbeAtElapsed = 0L
                        mainHandler.removeCallbacks(powerSavingScreenOffRunnable)
                        powerSaving.screenOffAfterGrace = false
                        if (prefs.load().powerSavingEnabled || prefs.hasPowerSavingSavedMasks())
                            powerSaving.request(immediateRestore = true)
                        lastWakeAtElapsed.set(SystemClock.elapsedRealtime())
                        sims.resume()
                        DiagnosticLog.info(
                            this@MonitorService,
                            "sleep_resumed",
                            getString(R.string.log_sleep_resumed),
                        )
                        scheduleNext(0)
                    }
                }
            }
        }
    private val shizukuReceivedListener = Shizuku.OnBinderReceivedListener {
        backendInfo = null
        requestPowerSaving()
        DiagnosticLog.info(this, "shizuku_available", getString(R.string.log_shizuku_available))
        scheduleNext(0, forceDeepProbe = true)
    }
    private val shizukuDeadListener = Shizuku.OnBinderDeadListener {
        ShellUserServiceManager.reset()
        backendInfo = null
        AppState.update {
            it.copy(
                switchBackend = getString(R.string.shizuku_waiting),
                backendChecked = false,
                supportedRoles = emptySet(),
            )
        }
        requestPowerSaving()
        DiagnosticLog.warn(this, "shizuku_unavailable", getString(R.string.log_shizuku_lost))
        scheduleNext(0)
    }
    private val defaultSettingsObserver =
        object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                lastHealthyProbeAtElapsed = 0L
                DiagnosticLog.info(
                    this@MonitorService,
                    "subscription_event",
                    getString(R.string.log_one_ui_change),
                    mapOf("source" to "settings_observer", "key" to uri?.lastPathSegment),
                )
                requestRealtimeCheck("default_setting", 150)
            }
        }

    private fun loadConfig(): MonitorConfig =
        prefs.load().also { configuredIntervalMs = it.intervalSeconds * 1_000L }

    override fun onCreate() {
        super.onCreate()
        prefs = AppPreferences(this)
        autoSwitchEnabled = loadConfig().enabled
        switchAudit = SwitchAudit(this)
        connectivity = getSystemService(ConnectivityManager::class.java)
        powerManager = getSystemService(PowerManager::class.java)
        subscriptionManager = getSystemService(SubscriptionManager::class.java)
        powerSaving =
            PowerSavingController(
                this,
                prefs,
                ::isWifiActive,
                ::callState,
                ::cellChanges,
                ::onPowerSavingSynced,
            )
        sims =
            SimRepository(this, mainExecutor, ::recordRegistrationChange) { event, subId ->
                if (event == "call_state") requestPowerSaving()
                if (event == "call_state" && !callState().allowsSwitch) {
                    interruptedByCall = true
                    cancelActiveProbe()
                }
                requestRealtimeCheck(event, 300, mapOf("subId" to subId))
            }
        if (!powerManager.isInteractive) {
            sims.pause()
            if (prefs.load().powerSavingEnabled)
                mainHandler.postDelayed(
                    powerSavingScreenOffRunnable,
                    PowerSavingPolicy.SCREEN_OFF_GRACE_MS,
                )
        }
        runCatching { connectivity.registerDefaultNetworkCallback(networkCallback) }
            .onSuccess { networkCallbackRegistered = true }
            .onFailure {
                DiagnosticLog.warn(
                    this,
                    "network_callback_failed",
                    getString(R.string.log_network_callback_failed),
                    error = it,
                )
            }
        runCatching {
            val request =
                NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
            connectivity.registerNetworkCallback(request, cellularNetworkCallback)
            cellularNetworkCallbackRegistered = true
        }
            .onFailure {
                DiagnosticLog.warn(
                    this,
                    "cellular_network_callback_failed",
                    getString(R.string.log_mobile_callback_failed),
                    error = it,
                )
            }
        runCatching {
            subscriptionManager.addOnSubscriptionsChangedListener(
                mainExecutor,
                subscriptionsChangedListener,
            )
            subscriptionListenerRegistered = true
        }
            .onFailure {
                DiagnosticLog.warn(
                    this,
                    "subscription_listener_failed",
                    getString(R.string.log_sim_listener_failed),
                    error = it,
                )
            }
        createNotificationChannel()
        startAsForeground(getString(R.string.monitor_preparing))
        // 消灯中でも、前回の終了時に完了できなかった復帰を最初に照合する。
        if (prefs.pendingTransaction() != null) worker.execute { recoverPendingSwitch() }
        ContextCompat.registerReceiver(
            this,
            defaultSubscriptionReceiver,
            IntentFilter().apply {
                addAction(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
                addAction(SubscriptionManager.ACTION_DEFAULT_SUBSCRIPTION_CHANGED)
                addAction(SubscriptionManager.ACTION_DEFAULT_SMS_SUBSCRIPTION_CHANGED)
                addAction(ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED)
                addAction(ACTION_DEFAULT_VOICE_SUBSCRIPTION_CHANGED)
            },
            ContextCompat.RECEIVER_EXPORTED,
        )
        ContextCompat.registerReceiver(
            this,
            unlockReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_USER_UNLOCKED)
                addAction(Intent.ACTION_USER_PRESENT)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        unlockReceiverRegistered = true
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        screenReceiverRegistered = true
        ContextCompat.registerReceiver(
            this,
            batteryReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_LOW)
                addAction(Intent.ACTION_BATTERY_OKAY)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        if (!prefs.load().powerSavingEnabled && prefs.hasPowerSavingSavedMasks())
            powerSaving.request(immediateRestore = true)
        runCatching {
            DEFAULT_SETTING_KEYS.forEach { key ->
                contentResolver.registerContentObserver(
                    Settings.Global.getUriFor(key),
                    false,
                    defaultSettingsObserver,
                )
            }
            settingsObserverRegistered = true
        }
            .onFailure {
                DiagnosticLog.warn(
                    this,
                    "settings_observer_failed",
                    getString(R.string.log_settings_observer_failed),
                    error = it,
                )
            }
        ensureShizukuListeners()
        DiagnosticLog.info(
            this,
            "service_created",
            getString(R.string.log_service_created),
            mapOf(
                "userUnlocked" to getSystemService(UserManager::class.java).isUserUnlocked,
                "interactive" to powerManager.isInteractive,
                "shizukuReady" to ShizukuBridge.isReady(),
                "shizukuGranted" to ShizukuBridge.isGranted(),
            ),
        )
        AppState.update {
            it.copy(
                monitorRunning = true,
                status =
                    if (powerManager.isInteractive) getString(R.string.monitor_starting)
                    else getString(R.string.monitor_sleeping),
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureShizukuListeners()
        DiagnosticLog.info(
            this,
            "service_started",
            getString(R.string.log_service_started),
            mapOf(
                "reason" to intent?.getStringExtra(EXTRA_START_REASON),
                "action" to intent?.action,
                "startId" to startId,
            ),
        )
        if (intent?.action == ACTION_STOP) {
            prefs.updateConfig {
                it.copy(enabled = false, wifiRestoreEnabled = false, powerSavingEnabled = false)
            }
        }
        val config = loadConfig()
        stopAfterRestore =
            !config.powerSavingEnabled &&
                (intent?.getBooleanExtra(EXTRA_STOP_AFTER_RESTORE, false) == true ||
                    (!config.needsService() && intent?.action != ACTION_TEST_NOW))
        if (stopAfterRestore) {
            cancelScheduledCycle()
            cancelActiveProbe()
            forceDeepProbeRequested.set(false)
            mainHandler.removeCallbacks(powerSavingScreenOffRunnable)
            powerSaving.request(immediateRestore = true)
            return START_STICKY
        }
        if (
            config.powerSavingEnabled &&
                config.powerSavingOnScreenOff &&
                !powerManager.isInteractive &&
                !powerSaving.screenOffAfterGrace &&
                !mainHandler.hasCallbacks(powerSavingScreenOffRunnable)
        )
            mainHandler.postDelayed(
                powerSavingScreenOffRunnable,
                PowerSavingPolicy.SCREEN_OFF_GRACE_MS,
            )
        when (intent?.action) {
            ACTION_SYNC_POWER_SAVING,
            ACTION_RESTORE_POWER_SAVING ->
                powerSaving.request(immediateRestore = !config.powerSavingEnabled)
            else -> requestPowerSaving()
        }
        scheduleNext(
            0,
            forceDeepProbe =
                intent?.action == ACTION_TEST_NOW ||
                    intent?.getBooleanExtra(EXTRA_FORCE_CHECK, false) == true,
        )
        return START_STICKY
    }

    override fun onDestroy() {
        stopped.set(true)
        powerSaving.close()
        cancelActiveProbe()
        probeRunner.shutdown()
        disconnectWorker.shutdown()
        mainHandler.removeCallbacksAndMessages(null)
        if (networkCallbackRegistered)
            runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
        if (cellularNetworkCallbackRegistered) {
            runCatching { connectivity.unregisterNetworkCallback(cellularNetworkCallback) }
        }
        cellularNetworks.clear()
        if (subscriptionListenerRegistered) {
            runCatching {
                subscriptionManager.removeOnSubscriptionsChangedListener(
                    subscriptionsChangedListener,
                )
            }
        }
        if (settingsObserverRegistered)
            runCatching { contentResolver.unregisterContentObserver(defaultSettingsObserver) }
        if (unlockReceiverRegistered) runCatching { unregisterReceiver(unlockReceiver) }
        unregisterReceiver(batteryReceiver)
        if (screenReceiverRegistered) runCatching { unregisterReceiver(screenReceiver) }
        runCatching { unregisterReceiver(defaultSubscriptionReceiver) }
        if (shizukuListenersRegistered) {
            runCatching { Shizuku.removeBinderReceivedListener(shizukuReceivedListener) }
            runCatching { Shizuku.removeBinderDeadListener(shizukuDeadListener) }
        }
        sims.close()
        // 中断は停止フラグで伝え、復帰中の Binder 呼び出しや反映待ちを割り込まない。
        worker.shutdown()
        if (prefs.pendingTransaction() != null) {
            try {
                if (!worker.awaitTermination(DESTROY_WAIT_MS, TimeUnit.MILLISECONDS)) {
                    DiagnosticLog.warn(
                        this,
                        "recovery_pending",
                        getString(R.string.log_recovery_pending),
                    )
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        usageWorker.shutdownNow()
        radioWorker.shutdownNow()
        DiagnosticLog.info(this, "service_destroyed", getString(R.string.log_service_destroyed))
        AppState.update {
            it.copy(monitorRunning = false, status = getString(R.string.monitor_stopped))
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun requestRealtimeCheck(
        trigger: String,
        delayMs: Long,
        fields: Map<String, Any?> = emptyMap(),
    ) {
        if (MonitorTiming.shouldIgnoreRealtimeTrigger(trigger, autoSwitchEnabled, onWifi)) return
        if (!powerManager.isInteractive) return
        val nowElapsed = SystemClock.elapsedRealtime()
        val effectiveDelay =
            MonitorTiming.realtimeTriggerDelayMs(
                isNoisyTrigger = trigger in NOISY_HEALTHY_TRIGGERS,
                baseDelayMs = delayMs,
                configuredIntervalMs = configuredIntervalMs,
                lastHealthyProbeAtElapsed = lastHealthyProbeAtElapsed,
                mode = probeMode(),
                nowElapsed = nowElapsed,
                badSamples = badSamples,
            )
        val logDecision = realtimeTriggerLogGate.evaluate(trigger, nowElapsed)
        if (logDecision.shouldLog) {
            DiagnosticLog.info(
                this,
                "realtime_trigger",
                getString(R.string.log_realtime_trigger),
                mapOf(
                    "trigger" to trigger,
                    "delayMs" to effectiveDelay,
                    "suppressedSinceLastEntry" to logDecision.suppressedSinceLastEntry,
                ) + fields,
            )
        }
        scheduleNext(effectiveDelay)
    }

    private fun scheduleNext(delayMs: Long, forceDeepProbe: Boolean = false) {
        val safeDelay = delayMs.coerceAtLeast(0L)
        mainHandler.post {
            if (stopped.get() || stopAfterRestore) return@post
            if (!powerManager.isInteractive) {
                cancelScheduledCycle()
                return@post
            }
            if (forceDeepProbe) forceDeepProbeRequested.set(true)
            val candidate = SystemClock.elapsedRealtime() + safeDelay
            if (!MonitorTiming.shouldReplace(scheduledAtElapsed, candidate)) return@post
            mainHandler.removeCallbacks(scheduledCycle)
            scheduledAtElapsed = candidate
            mainHandler.postDelayed(scheduledCycle, safeDelay)
        }
    }

    private fun cancelScheduledCycle() {
        mainHandler.removeCallbacks(scheduledCycle)
        scheduledAtElapsed = Long.MAX_VALUE
    }

    private fun enqueueCycle(forceDeepProbe: Boolean) {
        if (stopped.get() || worker.isShutdown) return
        if (forceDeepProbe) forceDeepProbeRequested.set(true)
        if (!cycleInFlight.compareAndSet(false, true)) {
            rerunRequested.set(true)
            return
        }
        worker.execute {
            try {
                val force = forceDeepProbeRequested.getAndSet(false)
                runCatching { runCycle(force) }
                    .onFailure {
                        DiagnosticLog.error(
                            this,
                            "cycle_failed",
                            getString(R.string.log_cycle_failed),
                            error = it,
                        )
                        val config = loadConfig()
                        finishCycle(getString(R.string.monitor_retry), config)
                    }
            } finally {
                cycleInFlight.set(false)
                if (
                    (rerunRequested.getAndSet(false) || forceDeepProbeRequested.get()) &&
                        !stopped.get()
                ) {
                    scheduleNext(0)
                }
            }
        }
    }

    private fun ensureShizukuListeners() {
        if (shizukuListenersRegistered) return
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(shizukuReceivedListener)
            Shizuku.addBinderDeadListener(shizukuDeadListener)
            shizukuListenersRegistered = true
        }
            .onFailure {
                DiagnosticLog.warn(
                    this,
                    "shizuku_listener_failed",
                    getString(R.string.log_shizuku_listener_failed),
                    error = it,
                )
            }
    }

    // 消灯後すぐに画面が復帰した場合も、進行中だった測定は次の監視周期に持ち越さない。
    private fun cycleInterrupted(): Boolean =
        stopped.get() ||
            stopAfterRestore ||
            !powerManager.isInteractive ||
            lastWakeAtElapsed.get() != null

    private fun recoverPendingSwitch(): Boolean {
        if (prefs.pendingTransaction() == null) return true
        val result = temporarySwitch.recover() ?: return true
        if (result == ComparisonResult.REVERT_FAILED) {
            DiagnosticLog.error(this, "recovery_failed", getString(R.string.log_recovery_failed))
            return false
        }
        if (result == ComparisonResult.REVERTED) markReverted()
        DiagnosticLog.info(
            this,
            "recovery_checked",
            getString(R.string.log_recovery_checked),
            mapOf("result" to result.name),
        )
        return true
    }

    private fun markReverted() {
        comparisonRevertGraceUntilElapsed = SystemClock.elapsedRealtime() + NETWORK_SETTLE_GRACE_MS
    }

    private fun runCycle(forceDeepProbe: Boolean) {
        if (stopped.get() || stopAfterRestore) return
        requestPowerSaving()
        interruptedByCall = false
        if (!recoverPendingSwitch()) {
            finishCycle(getString(R.string.monitor_restore_failed), loadConfig())
            return
        }
        val cycleStartedAtElapsed = SystemClock.elapsedRealtime()
        val wakeStartedAtElapsed =
            MonitorTiming.freshWakeStartedAt(
                lastWakeAtElapsed.getAndSet(null),
                cycleStartedAtElapsed,
            )
        val wakeToCycleStartMs = wakeStartedAtElapsed?.let {
            (cycleStartedAtElapsed - it).coerceAtLeast(0L)
        }
        val config = loadConfig()
        autoSwitchEnabled = config.enabled
        if (!config.needsService() && !forceDeepProbe) {
            mainHandler.post {
                if (!prefs.load().needsService() && !stopped.get()) {
                    stopAfterRestore = true
                    powerSaving.request(immediateRestore = true)
                }
            }
            return
        }
        if (!powerManager.isInteractive) return
        val lines = sims.refresh()
        // 既定SIM変更の通知だけで比較中の履歴を消さず、実際にSIM構成が変わった場合に初期化する。
        val activeSubIds = lines.mapTo(mutableSetOf()) { it.subId }
        if (activeSubIds != lastActiveSubIds) {
            lastHealthyProbeAtElapsed = 0L
            synchronized(shellCellHistory) {
                lastActiveSubIds = activeSubIds
                shellCellHistory.retain(activeSubIds)
            }
            speedCache.retain(activeSubIds)
            registrationHistory.retain(activeSubIds)
            controlState.clearCandidateBackoffs()
            alternateProbeCache.clear()
        }
        val userUnlocked = getSystemService(UserManager::class.java).isUserUnlocked
        val observedChanges =
            if (userUnlocked) {
                switchAudit.observe("monitor_cycle", lines)
            } else {
                DiagnosticLog.info(
                    this,
                    "default_audit_deferred",
                    getString(R.string.log_audit_deferred),
                )
                emptyList()
            }
        val manualDataSwitch = observedChanges.firstOrNull {
            it.role == SimRole.DATA && it.isManualSwitch
        }
        if (manualDataSwitch != null) {
            // ユーザー手動切替直後の未検証状態で即座に元のSIMへ引き戻さないよう、反映猶予と優先保持を適用する
            lastHealthyProbeAtElapsed = 0L
            badSamples = 0
            alternateProbeCache.clear()
            val lastSwitchAt = prefs.lastSwitchAt
            AppState.update { it.copy(lastSwitchAt = lastSwitchAt) }
            DiagnosticLog.info(
                this,
                "manual_switch_grace_applied",
                getString(R.string.log_manual_grace),
                mapOf(
                    "fromSubId" to manualDataSwitch.fromSubId,
                    "toSubId" to manualDataSwitch.toSubId,
                    "actor" to manualDataSwitch.actor,
                ),
            )
        }
        val active = connectivity.activeNetwork
        val activeCaps = active?.let(connectivity::getNetworkCapabilities)
        val wifiActive = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        onWifi = wifiActive
        val transport =
            when {
                wifiActive -> "wifi"
                activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true ->
                    "cellular"
                active == null -> "none"
                else -> "other"
            }
        val cycleFields =
            mapOf(
                "forced" to forceDeepProbe,
                "userUnlocked" to userUnlocked,
                "transport" to transport,
                "lines" to
                    lines.joinToString(",") { "${it.subId}:${it.title}:slot${it.slotIndex + 1}" },
                "dataSubId" to SubscriptionManager.getDefaultDataSubscriptionId(),
                "voiceSubId" to SubscriptionManager.getDefaultVoiceSubscriptionId(),
                "smsSubId" to SubscriptionManager.getDefaultSmsSubscriptionId(),
                "shizukuReady" to ShizukuBridge.isReady(),
                "shizukuGranted" to ShizukuBridge.isGranted(),
            )
        val cycleKey =
            listOf(
                    transport,
                    badSamples > 0,
                    cycleFields["lines"],
                    cycleFields["dataSubId"],
                    cycleFields["voiceSubId"],
                    cycleFields["smsSubId"],
                    cycleFields["shizukuReady"],
                    cycleFields["shizukuGranted"],
                )
                .joinToString("|")
        val cycleLogDecision =
            if (forceDeepProbe || wakeStartedAtElapsed != null || badSamples > 0) {
                LogGateDecision(shouldLog = true)
            } else {
                stableCycleLogGate.evaluate(cycleKey, cycleStartedAtElapsed)
            }
        if (cycleLogDecision.shouldLog) {
            DiagnosticLog.info(
                this,
                "cycle_started",
                getString(R.string.log_cycle_started),
                cycleFields +
                    ("suppressedSinceLastEntry" to cycleLogDecision.suppressedSinceLastEntry),
            )
        }
        if (!sims.hasPhonePermission()) {
            finishCycle(getString(R.string.monitor_grant_phone), config)
            return
        }
        Log.i(
            TAG,
            "cycle force=$forceDeepProbe active=$active wifi=$wifiActive " +
                "cellular=${activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)} lines=${lines.map { it.subId }}",
        )
        val watchMobility = config.shouldWatchMobility()
        val mode = probeMode(config)
        if (watchMobility && !wifiActive && lines.isNotEmpty()) {
            radioWorker.execute { refreshShellServingCells(lastActiveSubIds) }
            requestRadioRefresh(
                lines,
                force =
                    config.enabled &&
                        mode == ProbeMode.NORMAL &&
                        (forceDeepProbe || wakeStartedAtElapsed != null),
                intervalMs =
                    if (config.enabled) mode.radioIntervalMs
                    else ProbeMode.POWER_SAVING.radioIntervalMs,
            )
        }
        if (
            !config.enabled &&
                config.powerSavingEnabled &&
                !(wifiActive && config.wifiRestoreEnabled)
        ) {
            badSamples = 0
            finishCycle(
                getString(
                    R.string.power_running,
                    AppState.current().powerSavingStatus.ifBlank {
                        getString(R.string.monitor_preparing)
                    },
                ),
                config,
                wifiStable = wifiActive,
            )
            return
        }
        if (wifiActive) {
            badSamples = 0
            if (!config.wifiRestoreEnabled) {
                finishCycle(getString(R.string.monitor_wifi_paused), config, wifiStable = true)
                return
            }
            if (!ShizukuBridge.isReady()) {
                finishCycle(getString(R.string.monitor_wifi_waiting), config)
                return
            }
            if (!ShizukuBridge.isGranted()) {
                finishCycle(getString(R.string.monitor_wifi_permission), config)
                return
            }
            val backend =
                resolveBackendInfo()
                    ?: run {
                        finishCycle(getString(R.string.monitor_wifi_backend), config)
                        return
                    }
            val call = callState()
            if (!call.allowsSwitch) {
                finishCycle(
                    if (call == CallState.UNKNOWN) getString(R.string.monitor_wifi_call_unknown)
                    else getString(R.string.monitor_wifi_in_call),
                    config,
                )
                return
            }
            if (!powerManager.isInteractive) return
            val result = applyWifiPolicy(config, lines, backend)
            finishCycle(result.message, config, wifiStable = result.stable)
            return
        }

        if (!config.enabled) {
            finishCycle(getString(R.string.monitor_auto_off), config)
            return
        }

        if (!ShizukuBridge.isReady()) {
            finishCycle(getString(R.string.monitor_auto_waiting), config)
            return
        }
        if (!ShizukuBridge.isGranted()) {
            finishCycle(getString(R.string.monitor_auto_permission), config)
            return
        }
        val backend =
            resolveBackendInfo()
                ?: run {
                    finishCycle(getString(R.string.monitor_auto_backend), config)
                    return
                }
        if (!backend.supports(SimRole.DATA)) {
            finishCycle(getString(R.string.monitor_auto_unsupported), config)
            return
        }
        if (lines.size < 2) {
            finishCycle(getString(R.string.monitor_auto_standby, lines.size), config)
            return
        }
        if (!watchMobility)
            requestRadioRefresh(
                lines,
                force = forceDeepProbe || wakeStartedAtElapsed != null,
                intervalMs = mode.radioIntervalMs,
            )

        val dataSubId = SubscriptionManager.getDefaultDataSubscriptionId()
        val current = lines.firstOrNull { it.subId == dataSubId }
        val alternate = lines.firstOrNull {
            it.subId != dataSubId && AutoSwitchDecider.canUseAlternate(it)
        }
        if (current == null) {
            finishCycle(getString(R.string.monitor_no_data_sim), config)
            return
        }

        val cellularNetwork = findCellularNetwork(dataSubId)
        val caps = cellularNetwork?.let(connectivity::getNetworkCapabilities)
        val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val switchIsSettling =
            SystemClock.elapsedRealtime() < comparisonRevertGraceUntilElapsed ||
                System.currentTimeMillis() - prefs.lastSwitchAt in 0 until NETWORK_SETTLE_GRACE_MS
        if (switchIsSettling && (cellularNetwork == null || !validated)) {
            lastHealthyProbeAtElapsed = 0L
            badSamples = 0
            scheduleNext(1_000)
            finishCycle(getString(R.string.monitor_settling, current.title), config)
            return
        }
        if (wakeStartedAtElapsed != null) {
            val radio =
                current.dbm?.let { getString(R.string.unit_dbm, it) }
                    ?: if (current.signalLevel >= 0)
                        getString(R.string.signal_level, current.signalLevel)
                    else getString(R.string.monitor_signal_pending)
            AppState.update {
                it.copy(
                    status = getString(R.string.monitor_wake_check, current.title, radio),
                    lastLatencyMs = null,
                    lastSpeedKbps = null,
                )
            }
            DiagnosticLog.info(
                this,
                "wake_precheck",
                getString(R.string.log_wake_check),
                mapOf(
                    "subId" to current.subId,
                    "name" to current.title,
                    "dbm" to current.dbm,
                    "signalLevel" to current.signalLevel,
                    "validated" to validated,
                    "wakeToPrecheckMs" to (SystemClock.elapsedRealtime() - wakeStartedAtElapsed),
                ),
            )
        }
        val latencyProbeStarted = SystemClock.elapsedRealtime()
        val latencyProbeAttempted = cellularNetwork != null
        val latencyOutcome =
            cellularNetwork?.let {
                latencyProbe(it, allowDefaultFallback = true, verifySecondEndpointOnFailure = true)
            } ?: LatencyProbeOutcome(null, allEndpointsFailed = false)
        val latency = latencyOutcome.latencyMs
        val latencyProbeFailed = latencyProbeAttempted && latency == null
        val latencyProbeElapsedMs = SystemClock.elapsedRealtime() - latencyProbeStarted
        if (cycleInterrupted()) {
            badSamples = 0
            return
        }
        val weakSignal =
            current.dbm?.let { it <= config.weakSignalDbm } ?: (current.signalLevel in 0..1)
        val nowElapsed = SystemClock.elapsedRealtime()
        val currentIntelligence =
            RadioIntelligence.assess(
                current.radio,
                recentServingCellChanges(current.subId, nowElapsed),
            )
        val radioQualityPoor =
            current.radio?.let {
                AutoSwitchDecider.radioQualityPenalty(it.rsrqDb, it.sinrDb) >= 12
            } == true || currentIntelligence.poor
        val speedMode = if (forceDeepProbe) ProbeMode.NORMAL else probeMode(config)
        val speedDue =
            speedCache.due(
                dataSubId,
                nowElapsed,
                mode = speedMode,
                speedThresholdKbps = config.speedThresholdKbps,
            )
        val periodicSpeedDue =
            speedCache.due(
                dataSubId,
                nowElapsed,
                MonitorTiming.periodicSpeedIntervalMs(config.intervalSeconds, speedMode),
            )
        val speedProbeAttempted =
            MonitorTiming.shouldMeasureSpeed(
                wakeCycle = wakeStartedAtElapsed != null,
                hasCellularNetwork = cellularNetwork != null,
                latencyMs = latency,
                latencyProbeFailed = latencyProbeFailed,
                speedDue = speedDue,
                periodicSpeedDue = periodicSpeedDue,
                mode = speedMode,
                forceDeepProbe = forceDeepProbe,
                weakSignal = weakSignal,
                radioQualityPoor = radioQualityPoor,
                latencyThresholdMs = config.latencyThresholdMs,
                recentHealthySpeed =
                    speedCache.isRecentHealthySpeed(
                        dataSubId,
                        nowElapsed,
                        config.speedThresholdKbps,
                    ),
            )
        val speedProbeStarted = SystemClock.elapsedRealtime()
        val speed =
            if (speedProbeAttempted && cellularNetwork != null) {
                speedProbe(dataSubId, cellularNetwork, allowDefaultFallback = true)
            } else if (latency != null) speedCache.recent(dataSubId, nowElapsed) else null
        val speedProbeFailed = speedProbeAttempted && speed == null
        val speedProbeElapsedMs =
            if (speedProbeAttempted) SystemClock.elapsedRealtime() - speedProbeStarted else 0L
        if (cycleInterrupted()) {
            badSamples = 0
            return
        }
        Log.i(
            TAG,
            "probe subId=$dataSubId network=$cellularNetwork validated=$validated latencyMs=$latency speedKbps=$speed",
        )
        var sample =
            QualitySample(
                inService = current.inService,
                serviceStateKnown = current.serviceStateKnown,
                signalLevel = current.signalLevel,
                dbm = current.dbm,
                validated = validated,
                latencyMs = latency,
                speedKbps = speed,
                rsrqDb = current.radio?.rsrqDb,
                sinrDb = current.radio?.sinrDb,
                radioPenalty = currentIntelligence.penalty,
                radioCapacityScore =
                    currentIntelligence.capacityScore.takeIf { currentIntelligence.confidence > 0 },
                radioConfidence = currentIntelligence.confidence,
                radioReasons = currentIntelligence.reasons,
                latencyProbeFailed = latencyProbeFailed,
                speedProbeFailed = speedProbeFailed,
                connectivityProbeFailed = latencyOutcome.allEndpointsFailed,
            )
        var assessment = AutoSwitchDecider.assess(sample, config)
        val verdict = assessment.verdict
        val bad = verdict == QualityVerdict.BAD
        val historyNow = SystemClock.elapsedRealtime()
        val acceptBadSample =
            MonitorTiming.shouldAcceptBadSample(
                currentCount = badSamples,
                lastAcceptedAt = lastAcceptedBadSampleAtElapsed,
                now = historyNow,
            )
        // 電波表示だけの低下で実測品質が健全な場合は連続失敗に加算せず、GOOD復帰時は即座にリセットする
        val countsAsDegradedSample = assessment.measuredDegradation
        badSamples =
            when {
                countsAsDegradedSample ->
                    if (acceptBadSample) {
                        lastAcceptedBadSampleAtElapsed = historyNow
                        badSamples + 1
                    } else {
                        badSamples
                    }
                else -> 0
            }

        fun qualitySummary(latencyText: String): String =
            listOfNotNull(
                    current.title,
                    latencyText,
                    speed?.let { getString(R.string.unit_kbps, it) },
                    getString(R.string.monitor_score, assessment.score),
                )
                .joinToString(" · ")

        val primaryStatus = buildList {
            add(
                qualitySummary(
                    latency?.let { getString(R.string.unit_ms, it) }
                        ?: if (latencyProbeFailed) getString(R.string.monitor_unreachable)
                        else getString(R.string.monitor_unverified),
                ),
            )
            if (assessment.needsRapidRecheck) add(getString(R.string.monitor_checking_candidate))
        }
            .joinToString(" · ")
        AppState.update {
            it.copy(
                status = primaryStatus,
                lastLatencyMs = latency,
                lastSpeedKbps = speed,
                badSamples = badSamples,
            )
        }
        val primaryResultAt = SystemClock.elapsedRealtime()
        val primaryBadSamples = badSamples
        if (primaryBadSamples > 0 || latencyProbeFailed || weakSignal || !validated) {
            lastHealthyProbeAtElapsed = 0L
        } else if (verdict == QualityVerdict.GOOD && primaryBadSamples == 0) {
            lastHealthyProbeAtElapsed = primaryResultAt
        }
        val steadyPrimary =
            verdict == QualityVerdict.GOOD &&
                primaryBadSamples == 0 &&
                !forceDeepProbe &&
                wakeStartedAtElapsed == null &&
                !latencyProbeFailed &&
                !speedProbeFailed &&
                speed == null

        fun primaryFields(suppressed: Int): Map<String, Any?> =
            mapOf(
                "subId" to dataSubId,
                "name" to current.title,
                "dbm" to current.dbm,
                "validated" to validated,
                "latencyMs" to latency,
                "speedKbps" to speed,
                "qualityScore" to assessment.score,
                "verdict" to verdict.name.lowercase(),
                "badSamples" to primaryBadSamples,
                "badSampleAccepted" to (assessment.needsRapidRecheck && acceptBadSample),
                "wakeToCycleStartMs" to wakeToCycleStartMs,
                "latencyProbeElapsedMs" to latencyProbeElapsedMs,
                "speedProbeElapsedMs" to speedProbeElapsedMs,
                "latencyProbeFailed" to latencyProbeFailed,
                "speedProbeFailed" to speedProbeFailed,
                "connectivityProbeFailed" to latencyOutcome.allEndpointsFailed,
                "radioIntelligencePenalty" to sample.radioPenalty,
                "radioCapacityScore" to sample.radioCapacityScore,
                "radioConfidence" to sample.radioConfidence,
                "servingCellChanges2m" to
                    maxServingCellChanges(dataSubId, SystemClock.elapsedRealtime()),
                "suppressedSinceLastEntry" to suppressed,
            ) + radioLogFields("radio", current.radio)

        fun logPrimaryResult(suppressed: Int) {
            DiagnosticLog.info(
                this,
                "primary_quality_result",
                getString(R.string.log_primary_quality),
                primaryFields(suppressed) +
                    mapOf(
                        "cycleElapsedMs" to (primaryResultAt - cycleStartedAtElapsed),
                        "wakeToPrimaryResultMs" to
                            wakeStartedAtElapsed?.let { (primaryResultAt - it).coerceAtLeast(0L) },
                    ),
            )
        }
        // 異常時や起床直後は候補の測定を待たず、現在SIMの結果を先に残す。
        if (!steadyPrimary) logPrimaryResult(0)
        if (
            wakeStartedAtElapsed != null &&
                MonitorTiming.shouldScheduleWakeFollowUp(
                    measuredDegradation = countsAsDegradedSample,
                    weakSignal = weakSignal,
                    latencyProbeFailed = latencyProbeFailed,
                    validated = validated,
                )
        ) {
            scheduleNext(WAKE_FOLLOW_UP_DELAY_MS, forceDeepProbe = true)
        }

        val plans = prefs.loadPlans().associateBy { it.subId }
        val usageStates = usageStatesSnapshot(lines, plans)
        requestDataUsageRefresh(lines, plans, usageStates)
        val quotaAdvantage =
            alternate != null &&
                DataPlanPolicy.candidateHasClearAdvantage(
                    usageStates[current.subId],
                    usageStates[alternate.subId],
                )
        val millisSinceSwitch = (System.currentTimeMillis() - prefs.lastSwitchAt).coerceAtLeast(0L)
        val quotaProbeDue =
            alternate != null &&
                AutoSwitchDecider.shouldTryQuotaBalance(
                    assessment,
                    alternate,
                    config,
                    quotaAdvantage,
                    millisSinceSwitch,
                )
        val alternateProbeStarted = SystemClock.elapsedRealtime()
        val candidateProbe = alternate?.let { candidate ->
            val periodicAlternateDue =
                MonitorTiming.periodicAlternateDue(
                    config.intervalSeconds,
                    nowElapsed - lastPeriodicAlternateProbeAtElapsed,
                    probeMode(config),
                )
            val shouldProbe =
                countsAsDegradedSample || forceDeepProbe || periodicAlternateDue || quotaProbeDue
            if (periodicAlternateDue) lastPeriodicAlternateProbeAtElapsed = nowElapsed
            if (shouldProbe) probeAlternate(candidate, config)
            else
                alternateProbeCache[candidate.subId]
                    ?.takeIf {
                        SystemClock.elapsedRealtime() - it.measuredAt in 0 until ALTERNATE_CACHE_MS
                    }
                    ?.sample
        }
        val alternateProbeElapsedMs = SystemClock.elapsedRealtime() - alternateProbeStarted
        val candidateAssessment = candidateProbe?.let { AutoSwitchDecider.assess(it, config) }
        val directCandidateUnavailable = candidateProbe?.latencyStatus == LatencyStatus.UNMEASURED
        val candidateMeasured = candidateProbe?.latencyStatus == LatencyStatus.SUCCESS
        val quotaTrialEligible =
            alternate != null &&
                AutoSwitchDecider.shouldTryQuotaBalance(
                    current = assessment,
                    candidate = alternate,
                    config = config,
                    quotaAdvantage = quotaAdvantage,
                    millisSinceSwitch = millisSinceSwitch,
                    disruptiveSwitchRequired = directCandidateUnavailable,
                )
        val candidatePreferred =
            candidateProbe != null &&
                candidateAssessment != null &&
                AutoSwitchDecider.shouldSwitchDirectly(
                    assessment,
                    candidateAssessment,
                    sample,
                    candidateProbe,
                    consecutiveThresholdReached = badSamples >= config.consecutiveFailures,
                    quotaEligible = quotaTrialEligible,
                )
        val isSteadyGood = steadyPrimary && !candidatePreferred && !quotaTrialEligible
        val qualityLogDecision =
            if (isSteadyGood) {
                val steadyKey =
                    listOf(
                            dataSubId,
                            validated,
                            current.dbm?.div(5),
                            current.networkType,
                            alternate?.subId,
                            alternate?.dbm?.div(5),
                        )
                        .joinToString("|")
                steadyQualityLogGate.evaluate(steadyKey, nowElapsed)
            } else LogGateDecision(true)
        if (qualityLogDecision.shouldLog) {
            val suppressed = qualityLogDecision.suppressedSinceLastEntry
            if (steadyPrimary) logPrimaryResult(suppressed)
            DiagnosticLog.info(
                this,
                "quality_result",
                getString(R.string.log_quality),
                primaryFields(suppressed) +
                    mapOf(
                        "serviceStateKnown" to current.serviceStateKnown,
                        "inService" to current.inService,
                        "signalLevel" to current.signalLevel,
                        "latencyThresholdMs" to config.latencyThresholdMs,
                        "speedThresholdKbps" to config.speedThresholdKbps,
                        "weakSignalDbm" to config.weakSignalDbm,
                        "qualityReasons" to
                            assessment.reasons.joinToString(", ") { it.format(this) },
                        "requiredBadSamples" to config.consecutiveFailures,
                        "alternateSubId" to alternate?.subId,
                        "alternateName" to alternate?.title,
                        "alternateDbm" to alternate?.dbm,
                        "alternateSignalLevel" to alternate?.signalLevel,
                        "alternateValidated" to candidateProbe?.validated,
                        "alternateLatencyMs" to candidateProbe?.latencyMs,
                        "alternateSpeedKbps" to candidateProbe?.speedKbps,
                        "alternateMeasured" to candidateMeasured,
                        "alternateLatencyStatus" to candidateProbe?.latencyStatus?.name,
                        "alternateScore" to
                            if (candidateMeasured) candidateAssessment?.score else null,
                        "alternateRadioIntelligencePenalty" to candidateProbe?.radioPenalty,
                        "alternateRadioCapacityScore" to candidateProbe?.radioCapacityScore,
                        "alternateRadioConfidence" to candidateProbe?.radioConfidence,
                        "candidatePreferred" to candidatePreferred,
                        "quotaAdvantage" to quotaAdvantage,
                        "quotaTrialEligible" to quotaTrialEligible,
                        "currentRemainingBytes" to usageStates[current.subId]?.remainingBytes,
                        "alternateRemainingBytes" to
                            alternate?.let { usageStates[it.subId]?.remainingBytes },
                        "alternateProbeElapsedMs" to alternateProbeElapsedMs,
                        "cycleElapsedMs" to (SystemClock.elapsedRealtime() - cycleStartedAtElapsed),
                    ) +
                    radioLogFields("alternateRadio", alternate?.radio),
            )
        }
        if (cycleInterrupted()) return

        val nowMs = System.currentTimeMillis()
        val configuredCooldownMs = config.cooldownMinutes * 60_000L
        val hardOutOfService = current.serviceStateKnown && !current.inService
        val effectiveCooldownMs =
            controlState.effectiveCooldownMs(configuredCooldownMs, nowMs, hardOutOfService)
        val inCooldown = nowMs - prefs.lastSwitchAt < effectiveCooldownMs
        val inManualHold = manualHoldActive(config, hardOutOfService)
        val call = callState()
        val connectivityTrialNeeded =
            alternate != null &&
                AutoSwitchDecider.shouldTryQualityRecovery(
                    current = assessment,
                    currentLine = current,
                    candidate = alternate,
                    config = config,
                    consecutiveThresholdReached = badSamples >= config.consecutiveFailures,
                )
        val isQuotaTrial = !connectivityTrialNeeded && quotaTrialEligible
        val trialDue =
            alternate != null &&
                controlState.canRunComparisonTrial(
                    candidateSubId = alternate.subId,
                    nowMs = nowMs,
                    candidateDbm = alternate.dbm,
                    isQuotaTrial = isQuotaTrial,
                    connectivityFailure = assessment.connectivityFailure,
                )
        val shouldTrialCompare =
            alternate != null &&
                trialDue &&
                directCandidateUnavailable &&
                !inCooldown &&
                !inManualHold &&
                call.allowsSwitch &&
                powerManager.isInteractive &&
                (connectivityTrialNeeded || quotaTrialEligible)
        val shouldSwitchDirectly =
            alternate != null &&
                candidatePreferred &&
                !inCooldown &&
                !inManualHold &&
                call.allowsSwitch &&
                powerManager.isInteractive
        if (shouldTrialCompare || shouldSwitchDirectly) {
            val unsupported = (config.followers() + SimRole.DATA) - backend.supportedRoles
            if (unsupported.isNotEmpty()) {
                finishCycle(
                    getString(
                        R.string.monitor_unsupported_roles,
                        unsupported.joinToString { getString(it.labelRes) },
                    ),
                    config,
                )
                return
            }
        }
        fun decisionKey() =
            DecisionKey(
                dataSubId,
                alternate?.subId,
                assessment.verdict,
                candidateProbe?.latencyStatus,
                call,
                inManualHold,
                inCooldown,
                badSamples.coerceAtMost(config.consecutiveFailures),
                quotaTrialEligible,
            )
        if (shouldTrialCompare) {
            // 通信を伴う一時切替の前に現在SIMの速度が未測定なら実測し、健全なら切替自体を中止する
            if (
                connectivityTrialNeeded &&
                    !assessment.connectivityFailure &&
                    !sample.latencyProbeFailed &&
                    sample.speedKbps == null &&
                    cellularNetwork != null &&
                    speedCache.due(dataSubId, SystemClock.elapsedRealtime())
            ) {
                val preTrialSpeed =
                    speedProbe(dataSubId, cellularNetwork, allowDefaultFallback = true)
                if (cycleInterrupted()) return
                sample =
                    sample.copy(
                        speedKbps = preTrialSpeed,
                        speedProbeFailed = preTrialSpeed == null,
                    )
                assessment = AutoSwitchDecider.assess(sample, config)
                if (
                    !AutoSwitchDecider.shouldTryQualityRecovery(
                        current = assessment,
                        currentLine = current,
                        candidate = alternate,
                        config = config,
                        consecutiveThresholdReached = true,
                    )
                ) {
                    badSamples = 0
                    DiagnosticLog.info(
                        this,
                        "comparison_trial_skipped_healthy",
                        getString(R.string.log_comparison_skipped),
                        mapOf(
                            "subId" to current.subId,
                            "name" to current.title,
                            "speedKbps" to preTrialSpeed,
                            "latencyMs" to sample.latencyMs,
                            "score" to assessment.score,
                        ),
                    )
                    finishCycle(
                        getString(R.string.monitor_healthy, current.title, preTrialSpeed ?: 0L),
                        config,
                        decisionKey(),
                    )
                    return
                }
            }
            controlState.recordTrialStarted(
                candidateSubId = alternate.subId,
                nowMs = System.currentTimeMillis(),
                candidateDbm = alternate.dbm,
                isQuotaTrial = isQuotaTrial,
            )
            val result =
                compareByTemporaryDataSwitch(
                    current,
                    alternate,
                    sample,
                    assessment,
                    config,
                    lines,
                    quotaAdvantage = quotaTrialEligible,
                    reason =
                        if (connectivityTrialNeeded) {
                            COMPARISON_REASON_QUALITY_RECOVERY
                        } else {
                            COMPARISON_REASON_QUOTA_BALANCE
                        },
                )
            badSamples = 0
            when (result) {
                ComparisonResult.KEPT -> {
                    val followers =
                        recordAndFollow(alternate.subId, config, lines, "comparison_keep_follower")
                    finishCycle(
                        getString(R.string.monitor_compare_better, current.title, alternate.title) +
                            followers.formatStatus(this),
                        config,
                    )
                }
                ComparisonResult.REVERT_FAILED -> {
                    controlState.cancelTrialWithoutPenalty(alternate.subId)
                    finishCycle(getString(R.string.monitor_restore_failed), config)
                }
                ComparisonResult.REVERTED,
                ComparisonResult.ABORTED_SETTLE_TIMEOUT -> {
                    val timedOut = result == ComparisonResult.ABORTED_SETTLE_TIMEOUT
                    controlState.recordTrialFailure(
                        candidateSubId = alternate.subId,
                        nowMs = System.currentTimeMillis(),
                        candidateDbm = alternate.dbm,
                        isQuotaTrial = isQuotaTrial,
                        settleTimeout = timedOut,
                    )
                    finishCycle(
                        if (timedOut) getString(R.string.monitor_compare_timeout, alternate.title)
                        else
                            getString(
                                R.string.monitor_keep_current,
                                current.title,
                                alternate.title,
                            ),
                        config,
                    )
                }
                ComparisonResult.ABORTED_ENVIRONMENTAL -> {
                    controlState.cancelTrialWithoutPenalty(alternate.subId)
                    finishCycle(
                        if (powerManager.isInteractive)
                            getString(R.string.monitor_compare_interrupted)
                        else getString(R.string.monitor_compare_sleep),
                        config,
                    )
                }
            }
            return
        }
        if (shouldSwitchDirectly) {
            val switched =
                setDefaultWithAudit(
                    SimRole.DATA,
                    alternate.subId,
                    "auto_failover",
                    lines,
                    expectedDataSubId = current.subId,
                )
            if (switched.isFailure) {
                finishCycle(
                    getString(
                        R.string.monitor_switch_aborted,
                        switched.exceptionOrNull()?.formatMessage(this)
                            ?: getString(R.string.error_switch),
                    ),
                    config,
                )
                return
            }
            prefs.lastSwitchAt = System.currentTimeMillis()
            val followers =
                recordAndFollow(alternate.subId, config, lines, "auto_failover_follower")
            badSamples = 0
            finishCycle(
                getString(R.string.monitor_switched, current.title, alternate.title) +
                    followers.formatStatus(this),
                config,
            )
            return
        }

        val detail = buildList {
            add(
                qualitySummary(
                    when {
                        latency != null -> getString(R.string.unit_ms, latency)
                        latencyProbeFailed -> getString(R.string.monitor_unreachable)
                        speed != null -> getString(R.string.monitor_latency_pending)
                        validated -> getString(R.string.monitor_verified)
                        else -> getString(R.string.monitor_unverified)
                    },
                ),
            )
            if (badSamples > 0)
                add(
                    getString(
                        if (verdict == QualityVerdict.DEGRADED) R.string.monitor_degraded
                        else R.string.monitor_bad,
                        badSamples,
                        config.consecutiveFailures,
                    ),
                )
            if (candidateMeasured && candidateAssessment != null) {
                add(
                    getString(
                        R.string.monitor_candidate_score,
                        alternate.title,
                        candidateAssessment.score,
                    ),
                )
            } else if (alternate?.dbm != null) {
                add(getString(R.string.monitor_candidate_signal, alternate.title, alternate.dbm))
            }
            if (verdict == QualityVerdict.INCONCLUSIVE) add(getString(R.string.monitor_retest))
            if (bad && alternate == null) add(getString(R.string.monitor_no_candidate))
            if (
                badSamples >= config.consecutiveFailures && alternate != null && !candidatePreferred
            ) {
                add(getString(R.string.monitor_no_gain))
            }
            if (call == CallState.IN_CALL) add(getString(R.string.monitor_in_call))
            else if (call == CallState.UNKNOWN) add(getString(R.string.monitor_call_unknown))
            else if (inManualHold && bad) add(getString(R.string.monitor_manual_hold))
            else if (inCooldown && bad) add(getString(R.string.monitor_cooldown))
        }
            .joinToString(" · ")
        finishCycle(detail, config, decisionKey())
    }

    private fun recordAndFollow(
        subId: Int,
        config: MonitorConfig,
        lines: List<SimLine>,
        origin: String,
    ): FollowerResult {
        val switchedAt = prefs.lastSwitchAt
        controlState.recordAutoSwitch(switchedAt, subId)
        alternateProbeCache.clear()
        AppState.update { it.copy(dataSubId = subId, lastSwitchAt = switchedAt) }
        switchAudit.observe("data_switch_confirmed", lines)
        val followers = config.switchFollowers { role ->
            setDefaultWithAudit(role, subId, origin, lines, expectedDataSubId = subId)
        }
        switchAudit.observe("auto_failover_result", lines)
        return followers
    }

    private fun manualHoldActive(config: MonitorConfig, hardOutOfService: Boolean): Boolean {
        controlState.recordManualSwitch(prefs.lastManualSwitchAt)
        return controlState.isManualSwitchHoldActive(
            config.cooldownMinutes * 60_000L,
            System.currentTimeMillis(),
            hardOutOfService,
        )
    }

    private data class WifiPolicyResult(val message: String, val stable: Boolean)

    private fun applyWifiPolicy(
        config: MonitorConfig,
        lines: List<SimLine>,
        backend: SwitchBackendInfo,
    ): WifiPolicyResult {
        val requested = buildList {
            if (config.wifiDataEnabled) add(SimRole.DATA to config.wifiDataSubId)
            if (config.wifiVoiceEnabled) add(SimRole.VOICE to config.wifiVoiceSubId)
            if (config.wifiSmsEnabled) add(SimRole.SMS to config.wifiSmsSubId)
        }
        if (requested.isEmpty())
            return WifiPolicyResult(getString(R.string.wifi_no_target), stable = true)

        val changed = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        requested.forEach { (role, subId) ->
            if (!powerManager.isInteractive)
                return WifiPolicyResult(getString(R.string.wifi_sleep), stable = false)
            if (!backend.supports(role)) {
                skipped += getString(R.string.wifi_role_unsupported, getString(role.labelRes))
                return@forEach
            }
            val line = lines.firstOrNull { it.subId == subId }
            if (line == null) {
                skipped +=
                    getString(
                        if (subId < 0) R.string.wifi_role_unset else R.string.wifi_role_missing,
                        getString(role.labelRes),
                    )
                return@forEach
            }
            val current =
                when (role) {
                    SimRole.DATA -> SubscriptionManager.getDefaultDataSubscriptionId()
                    SimRole.VOICE -> SubscriptionManager.getDefaultVoiceSubscriptionId()
                    SimRole.SMS -> SubscriptionManager.getDefaultSmsSubscriptionId()
                }
            if (current == subId) return@forEach
            if (role == SimRole.DATA && manualHoldActive(config, hardOutOfService = false)) {
                skipped += getString(R.string.wifi_manual_hold)
                return@forEach
            }
            setDefaultWithAudit(role, subId, "wifi_restore", lines)
                .onSuccess {
                    changed +=
                        getString(R.string.wifi_role_changed, getString(role.labelRes), line.title)
                }
                .onFailure {
                    skipped += getString(R.string.wifi_role_failed, getString(role.labelRes))
                }
        }
        switchAudit.observe("wifi_restore_result", lines)
        sims.refresh()
        val message =
            when {
                changed.isNotEmpty() && skipped.isNotEmpty() ->
                    getString(R.string.wifi_partial, changed.joinToString(), skipped.joinToString())
                changed.isNotEmpty() -> getString(R.string.wifi_restored, changed.joinToString())
                skipped.isNotEmpty() ->
                    getString(R.string.wifi_restore_pending, skipped.joinToString())
                else -> getString(R.string.wifi_defaults_restored)
            }
        // 一部だけ復帰できた場合も、残りの対象は従来の間隔で再確認する。
        return WifiPolicyResult(message, stable = skipped.isEmpty())
    }

    private fun finishCycle(
        message: String,
        config: MonitorConfig,
        key: DecisionKey? = null,
        wifiStable: Boolean = false,
    ) {
        if (stopped.get() || stopAfterRestore) return
        val nextCheckMs =
            MonitorTiming.nextDelayMs(
                configuredIntervalMs = config.intervalSeconds * 1_000L,
                enabled = config.enabled,
                badSamples = badSamples,
                requiredBadSamples = config.consecutiveFailures,
                wifiRestoreOnly = !config.enabled && config.wifiRestoreEnabled,
                wifiStable = wifiStable,
                watchMobility =
                    config.shouldWatchMobility() && !onWifi && powerManager.isInteractive,
            )
        val ready = ShizukuBridge.isReady()
        val granted = ready && ShizukuBridge.isGranted()
        val logDecision = decisionLogGate.evaluate(key ?: message, SystemClock.elapsedRealtime())
        if (logDecision.shouldLog) {
            DiagnosticLog.info(
                this,
                "decision",
                message,
                mapOf(
                    "monitorEnabled" to config.enabled,
                    "wifiRestoreEnabled" to config.wifiRestoreEnabled,
                    "wifiDataEnabled" to config.wifiDataEnabled,
                    "wifiDataSubId" to config.wifiDataSubId,
                    "wifiVoiceEnabled" to config.wifiVoiceEnabled,
                    "wifiVoiceSubId" to config.wifiVoiceSubId,
                    "wifiSmsEnabled" to config.wifiSmsEnabled,
                    "wifiSmsSubId" to config.wifiSmsSubId,
                    "followVoice" to config.followVoice,
                    "followSms" to config.followSms,
                    "intervalSeconds" to config.intervalSeconds,
                    "latencyThresholdMs" to config.latencyThresholdMs,
                    "speedThresholdKbps" to config.speedThresholdKbps,
                    "requiredBadSamples" to config.consecutiveFailures,
                    "cooldownMinutes" to config.cooldownMinutes,
                    "badSamples" to badSamples,
                    "nextCheckMs" to nextCheckMs,
                    "dataSubId" to SubscriptionManager.getDefaultDataSubscriptionId(),
                    "voiceSubId" to SubscriptionManager.getDefaultVoiceSubscriptionId(),
                    "smsSubId" to SubscriptionManager.getDefaultSmsSubscriptionId(),
                    "shizukuReady" to ready,
                    "shizukuGranted" to granted,
                    "suppressedSinceLastEntry" to logDecision.suppressedSinceLastEntry,
                ),
            )
        }
        AppState.update {
            it.copy(
                monitorRunning = config.needsService(),
                status = message,
                shizukuReady = ready,
                shizukuGranted = granted,
                badSamples = badSamples,
            )
        }
        if (config.needsService() && !stopped.get() && powerManager.isInteractive)
            scheduleNext(nextCheckMs)
    }

    private fun setDefaultWithAudit(
        role: SimRole,
        subId: Int,
        origin: String,
        lines: List<SimLine>,
        expectedDataSubId: Int? = null,
        transaction: SwitchTransaction? = null,
    ): Result<Unit> =
        synchronized(SwitchAudit.commandLock) {
            val reverting = origin == "comparison_revert"
            fun checkEnvironment() {
                if (transaction != null) {
                    if (prefs.pendingTransaction() != transaction)
                        throw LocalizedAppException(R.string.error_transaction_ended)
                }
                val expected = if (reverting) transaction?.candidateSubId else expectedDataSubId
                if (expected != null) {
                    if (SubscriptionManager.getDefaultDataSubscriptionId() != expected)
                        throw LocalizedAppException(R.string.error_default_changed)
                }
                // 復帰だけは、通話開始・消灯・監視停止で中断した際にも実行する。
                if (reverting) return
                if (cycleInterrupted() || Thread.currentThread().isInterrupted)
                    throw LocalizedAppException(R.string.error_monitor_interrupted)
                val config = loadConfig()
                if (origin == "wifi_restore") {
                    if (!config.wifiRestoreEnabled || !isWifiActive())
                        throw LocalizedAppException(R.string.error_wifi_deferred)
                } else {
                    if (!config.enabled || isWifiActive())
                        throw LocalizedAppException(R.string.error_auto_deferred)
                    if (role != SimRole.DATA && role !in config.followers())
                        throw LocalizedAppException(R.string.error_follower_changed)
                }
                if (role == SimRole.DATA) {
                    val original = lines.firstOrNull { it.subId == expectedDataSubId }
                    val outOfService = original?.serviceStateKnown == true && !original.inService
                    if (manualHoldActive(config, outOfService))
                        throw LocalizedAppException(R.string.error_manual_hold)
                }
                if (interruptedByCall || !callState().allowsSwitch)
                    throw LocalizedAppException(R.string.error_call_state)
            }
            runCatching { checkEnvironment() }
                .onFailure {
                    return Result.failure(it)
                }
            switchAudit.begin(role, subId, origin, lines)
            ShizukuBridge.setDefault(role, subId, ::checkEnvironment).also {
                if (it.isSuccess && role == SimRole.DATA) lastHealthyProbeAtElapsed = 0L
                switchAudit.result(role, subId, origin, it)
            }
        }

    private fun resolveBackendInfo(): SwitchBackendInfo? {
        backendInfo?.let {
            return it
        }
        val result = ShizukuBridge.backendInfo()
        result
            .onSuccess { info ->
                backendInfo = info
                AppState.update {
                    it.copy(
                        switchBackend = info.formatLabel(this),
                        backendChecked = true,
                        supportedRoles = info.supportedRoles,
                    )
                }
                DiagnosticLog.info(
                    this,
                    "switch_backend_detected",
                    getString(R.string.log_backend),
                    mapOf(
                        "backend" to info.id,
                        "roles" to info.supportedRoles.joinToString(",") { it.name.lowercase() },
                        "descriptor" to info.raw,
                    ),
                )
            }
            .onFailure {
                AppState.update {
                    it.copy(
                        switchBackend = getString(R.string.backend_unknown),
                        backendChecked = true,
                        supportedRoles = emptySet(),
                    )
                }
                DiagnosticLog.warn(
                    this,
                    "switch_backend_failed",
                    getString(R.string.log_backend_failed),
                    error = it,
                )
            }
        return result.getOrNull()
    }

    @SuppressLint("MissingPermission")
    private fun callState(): CallState = CallState.read {
        check(sims.hasPhonePermission())
        sims.hasActiveCall() || getSystemService(TelecomManager::class.java).isInCall
    }

    private fun findCellularNetwork(subId: Int): Network? {
        return cellularNetworks
            .mapNotNull { network ->
                val caps = connectivity.getNetworkCapabilities(network) ?: return@mapNotNull null
                if (
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED) ||
                        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                )
                    return@mapNotNull null

                if (!caps.belongsTo(subId)) return@mapNotNull null
                network to caps
            }
            .maxByOrNull { (_, caps) ->
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) 1 else 0
            }
            ?.first
    }

    private data class LatencyProbeOutcome(val latencyMs: Long?, val allEndpointsFailed: Boolean)

    private fun isVpnActive(): Boolean =
        connectivity.activeNetwork
            ?.let(connectivity::getNetworkCapabilities)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true

    private fun cancelActiveProbe() {
        activeProbeConnection.getAndSet(null)?.cancel()
        probeRunner.cancelActive()
    }

    /** タイムアウトした処理が遅れて戻っても、次の測定の接続には触れない。 */
    private inner class ProbeConnection {
        private val current = AtomicReference<HttpURLConnection?>(null)
        @Volatile private var cancelled = false

        @Synchronized
        fun cancel() {
            cancelled = true
            val connection = current.getAndSet(null) ?: return
            // 名前解決中の切断処理が待たされても、監視スレッドと画面消灯処理を止めない。
            disconnectWorker.execute { runCatching { connection.disconnect() } }
        }

        fun checkActive() {
            if (cancelled || cycleInterrupted() || Thread.currentThread().isInterrupted)
                throw CancellationException(getString(R.string.error_probe_cancelled))
        }

        fun attempt(
            url: URL,
            network: Network?,
            timeoutMs: Int,
            measure: (HttpURLConnection) -> Long,
        ): Long {
            checkActive()
            val connection =
                (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
            current.set(connection)
            try {
                checkActive()
                connection.instanceFollowRedirects = false
                connection.connectTimeout = timeoutMs
                connection.readTimeout = timeoutMs
                connection.useCaches = false
                return measure(connection)
            } finally {
                if (current.compareAndSet(connection, null)) connection.disconnect()
            }
        }
    }

    /** SIM固定と既定経路の両方を同じ期限内で試し、名前解決も待ち時間に含める。 */
    private fun runHttpProbe(
        network: Network,
        url: URL,
        allowDefaultFallback: Boolean,
        wallTimeoutMs: Long,
        socketTimeoutMs: Int,
        measure: (HttpURLConnection) -> Long,
    ): Result<Long> {
        val deadline = SystemClock.elapsedRealtime() + wallTimeoutMs
        val probe = ProbeConnection()
        activeProbeConnection.set(probe)
        return try {
            probeRunner.run(wallTimeoutMs, onTimeout = probe::cancel) {
                if (!allowDefaultFallback || !isVpnActive()) {
                    try {
                        return@run probe.attempt(url, network, socketTimeoutMs, measure)
                    } catch (error: Exception) {
                        probe.checkActive()
                        if (
                            !allowDefaultFallback ||
                                (error !is IOException && error !is SecurityException) ||
                                generateSequence<Throwable>(error) { it.cause }
                                    .any { it is UnknownHostException } ||
                                deadline - SystemClock.elapsedRealtime() < MIN_DEFAULT_FALLBACK_MS
                        )
                            throw error
                        DiagnosticLog.warn(
                            this,
                            "probe_fallback",
                            getString(R.string.log_probe_fallback),
                            mapOf("host" to url.host),
                            error,
                        )
                    }
                }
                probe.attempt(url, null, socketTimeoutMs, measure)
            }
        } finally {
            activeProbeConnection.compareAndSet(probe, null)
        }
    }

    private fun latencyProbe(
        network: Network,
        allowDefaultFallback: Boolean,
        maxWallTimeoutMs: Long = PROBE_TIMEOUT_MS.toLong(),
        verifySecondEndpointOnFailure: Boolean = false,
    ): LatencyProbeOutcome {
        fun measureNext(timeoutMs: Long): Result<Long> {
            val index = latencyEndpointIndex
            latencyEndpointIndex = (index + 1) % LATENCY_URLS.size
            return runHttpProbe(
                    network,
                    URL(LATENCY_URLS[index]),
                    allowDefaultFallback,
                    timeoutMs,
                    PROBE_TIMEOUT_MS,
                ) { connection ->
                    val started = System.nanoTime()
                    connection.connect()
                    connection.responseCode
                    ((System.nanoTime() - started) / 1_000_000.0).roundToLong()
                }
                .onFailure { error ->
                    if (error !is CancellationException) {
                        DiagnosticLog.warn(
                            this,
                            "latency_unavailable",
                            getString(R.string.log_latency_unavailable),
                            mapOf("endpointIndex" to index, "timeoutMs" to timeoutMs),
                            error,
                        )
                    }
                }
        }

        val first = measureNext(maxWallTimeoutMs)
        if (
            first.isSuccess ||
                !verifySecondEndpointOnFailure ||
                cycleInterrupted() ||
                first.exceptionOrNull() is CancellationException
        )
            return LatencyProbeOutcome(first.getOrNull(), allEndpointsFailed = false)

        val second = measureNext(SECOND_ENDPOINT_PROBE_TIMEOUT_MS)
        // 実行枠の不足や画面消灯は、測定先の障害として数えない。
        val bothFailed =
            listOf(first, second).all {
                val error = it.exceptionOrNull()
                error != null &&
                    error !is RejectedExecutionException &&
                    error !is CancellationException &&
                    error !is InterruptedException
            }
        return LatencyProbeOutcome(second.getOrNull(), allEndpointsFailed = bothFailed)
    }

    private fun speedProbe(subId: Int, network: Network, allowDefaultFallback: Boolean): Long? {
        val now = SystemClock.elapsedRealtime()
        if (!speedCache.due(subId, now)) return speedCache.recent(subId, now)
        val speed =
            runHttpProbe(
                    network,
                    URL(SPEED_URL),
                    allowDefaultFallback,
                    SPEED_WALL_TIMEOUT_MS,
                    SPEED_TIMEOUT_MS,
                    ::speedAttempt,
                )
                .onFailure { Log.w(TAG, "速度測定に失敗しました", it) }
                .getOrNull()
        speedCache.record(subId, SystemClock.elapsedRealtime(), speed)
        return speed
    }

    private fun probeAlternate(line: SimLine, config: MonitorConfig): QualitySample {
        alternateProbeCache[line.subId]
            ?.takeIf {
                SystemClock.elapsedRealtime() - it.measuredAt in 0 until ALTERNATE_CACHE_MS
            }
            ?.let {
                return it.sample
            }

        val requested =
            if (SystemClock.elapsedRealtime() < directAlternateRetryAfterElapsed) null
            else requestCellularNetwork(line.subId)
        val network = requested?.network
        val validated: Boolean
        val latency: Long?
        val speed: Long?
        try {
            val caps = network?.let(connectivity::getNetworkCapabilities)
            validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            latency = network?.let { latencyProbe(it, allowDefaultFallback = false).latencyMs }
            speed =
                if (network != null && latency != null && powerManager.isInteractive)
                    speedProbe(line.subId, network, allowDefaultFallback = false)
                else null
        } finally {
            requested?.release()
        }
        val intelligence =
            RadioIntelligence.assess(
                line.radio,
                recentServingCellChanges(line.subId, SystemClock.elapsedRealtime()),
            )
        val sample =
            QualitySample(
                inService = line.inService,
                serviceStateKnown = line.serviceStateKnown,
                signalLevel = line.signalLevel,
                dbm = line.dbm,
                validated = validated,
                latencyMs = latency,
                speedKbps = speed,
                rsrqDb = line.radio?.rsrqDb,
                sinrDb = line.radio?.sinrDb,
                radioPenalty = intelligence.penalty,
                radioCapacityScore =
                    intelligence.capacityScore.takeIf { intelligence.confidence > 0 },
                radioConfidence = intelligence.confidence,
                radioReasons = intelligence.reasons,
                latencyProbeFailed = network != null && latency == null,
                speedProbeFailed = latency != null && speed == null,
            )
        alternateProbeCache[line.subId] = TimedQualitySample(sample, SystemClock.elapsedRealtime())
        DiagnosticLog.info(
            this,
            "alternate_quality_result",
            getString(R.string.log_candidate_quality),
            mapOf(
                "subId" to line.subId,
                "name" to line.title,
                "dbm" to line.dbm,
                "signalLevel" to line.signalLevel,
                "networkAcquired" to (network != null),
                "validated" to validated,
                "latencyMs" to latency,
                "speedKbps" to speed,
                "score" to
                    if (network != null) AutoSwitchDecider.assess(sample, config).score else null,
                "radioIntelligencePenalty" to intelligence.penalty,
                "radioCapacityScore" to intelligence.capacityScore,
                "radioConfidence" to intelligence.confidence,
                "servingCellChanges2m" to
                    maxServingCellChanges(line.subId, SystemClock.elapsedRealtime()),
            ) + radioLogFields("radio", line.radio),
        )
        return sample
    }

    @Synchronized
    private fun resetDirectAlternateFailures() {
        consecutiveDirectAlternateFailures = 0
        directAlternateRetryAfterElapsed = 0L
    }

    @Synchronized
    private fun recordDirectAlternateFailure() {
        consecutiveDirectAlternateFailures =
            (consecutiveDirectAlternateFailures + 1).coerceAtMost(3)
        val delayMs =
            when (consecutiveDirectAlternateFailures) {
                1 -> 30L * 60_000L
                2 -> 2L * 60L * 60_000L
                else -> 6L * 60L * 60_000L
            }
        directAlternateRetryAfterElapsed = SystemClock.elapsedRealtime() + delayMs
    }

    private fun requestCellularNetwork(subId: Int): RequestedNetwork? {
        val request =
            NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(
                    TelephonyNetworkSpecifier.Builder().setSubscriptionId(subId).build(),
                )
                .build()
        val latch = CountDownLatch(1)
        var network: Network? = null
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(available: Network) {
                    network = available
                    latch.countDown()
                }

                override fun onUnavailable() = latch.countDown()
            }
        return runCatching {
            connectivity.requestNetwork(request, callback, ALTERNATE_REQUEST_TIMEOUT_MS.toInt())
            latch.await(ALTERNATE_REQUEST_TIMEOUT_MS + 1_000, TimeUnit.MILLISECONDS)
            network
                ?.takeIf { connectivity.getNetworkCapabilities(it)?.belongsTo(subId) == true }
                ?.let {
                    resetDirectAlternateFailures()
                    RequestedNetwork(it) {
                        runCatching { connectivity.unregisterNetworkCallback(callback) }
                    }
                }
                ?: run {
                    recordDirectAlternateFailure()
                    runCatching { connectivity.unregisterNetworkCallback(callback) }
                    null
                }
        }
            .onFailure {
                runCatching { connectivity.unregisterNetworkCallback(callback) }
                if (it is InterruptedException) Thread.currentThread().interrupt()
                else recordDirectAlternateFailure()
                DiagnosticLog.warn(
                    this,
                    "alternate_probe_unavailable",
                    getString(R.string.log_candidate_unavailable),
                    mapOf("subId" to subId),
                    it,
                )
            }
            .getOrNull()
    }

    private fun compareByTemporaryDataSwitch(
        current: SimLine,
        candidate: SimLine,
        currentSample: QualitySample,
        currentAssessment: QualityAssessment,
        config: MonitorConfig,
        lines: List<SimLine>,
        quotaAdvantage: Boolean,
        reason: String,
    ): ComparisonResult {
        val transaction = SwitchTransaction(current.subId, candidate.subId)
        val result =
            temporarySwitch.run(
                transaction,
                canKeep = {
                    !cycleInterrupted() &&
                        !interruptedByCall &&
                        loadConfig() == config &&
                        !isWifiActive() &&
                        callState().allowsSwitch
                },
            ) {
                measureTemporarySwitch(
                    transaction,
                    current,
                    candidate,
                    currentSample,
                    currentAssessment,
                    config,
                    lines,
                    quotaAdvantage,
                    reason,
                )
            }
        if (
            result != ComparisonResult.KEPT &&
                result != ComparisonResult.REVERT_FAILED &&
                SubscriptionManager.getDefaultDataSubscriptionId() == current.subId
        )
            markReverted()
        DiagnosticLog.info(
            this,
            "comparison_completed",
            getString(R.string.log_comparison_completed),
            mapOf("transactionId" to transaction.id, "result" to result.name),
        )
        return result
    }

    private fun measureTemporarySwitch(
        transaction: SwitchTransaction,
        current: SimLine,
        candidate: SimLine,
        currentSample: QualitySample,
        currentAssessment: QualityAssessment,
        config: MonitorConfig,
        lines: List<SimLine>,
        quotaAdvantage: Boolean,
        reason: String,
    ): ComparisonResult {
        val comparisonStartedAt = SystemClock.elapsedRealtime()
        AppState.update {
            it.copy(
                status = getString(R.string.monitor_comparing, candidate.title),
                lastLatencyMs = null,
                lastSpeedKbps = null,
            )
        }
        DiagnosticLog.info(
            this,
            "comparison_trial_started",
            getString(R.string.log_comparison_started),
            mapOf(
                "fromSubId" to current.subId,
                "toSubId" to candidate.subId,
                "fromScore" to currentAssessment.score,
                "transactionId" to transaction.id,
                "reason" to reason,
            ),
        )
        val settleTimeoutMs =
            MonitorTiming.comparisonSettleTimeoutMs(
                qualityRecovery = reason == COMPARISON_REASON_QUALITY_RECOVERY,
                currentConnectivityFailure = currentAssessment.connectivityFailure,
            )
        var candidateObservedAsDefault = false

        fun environmentalReason(
            defaultDataSubId: Int = SubscriptionManager.getDefaultDataSubscriptionId(),
        ): String? =
            when {
                stopped.get() || Thread.currentThread().isInterrupted || loadConfig() != config ->
                    "cancelled"
                interruptedByCall || !callState().allowsSwitch -> "call_or_unknown"
                prefs.pendingTransaction() != transaction -> "external_revert"
                !powerManager.isInteractive ||
                    (lastWakeAtElapsed.get() ?: 0L) >= comparisonStartedAt -> "screen_off"
                isWifiActive() -> "wifi_active"
                defaultDataSubId != candidate.subId &&
                    (candidateObservedAsDefault ||
                        (defaultDataSubId != current.subId &&
                            SubscriptionManager.isValidSubscriptionId(defaultDataSubId))) ->
                    "external_revert"
                else -> null
            }

        fun abort(stage: String, abortReason: String): ComparisonResult {
            // 復帰コマンドで上書きされる前の既定SIMと回線状態を残す。
            val durationMs = SystemClock.elapsedRealtime() - comparisonStartedAt
            val defaultDataSubId = SubscriptionManager.getDefaultDataSubscriptionId()
            val activeDataSubId = SubscriptionManager.getActiveDataSubscriptionId()
            val cellular = findCellularNetwork(candidate.subId)
            val caps = cellular?.let(connectivity::getNetworkCapabilities)
            val timedOut = abortReason == "network_settle_timeout"
            val vpnActive = isVpnActive()
            DiagnosticLog.warn(
                this,
                "comparison_trial_aborted",
                if (timedOut) getString(R.string.log_comparison_timeout)
                else getString(R.string.log_comparison_aborted),
                mapOf(
                    "fromSubId" to current.subId,
                    "toSubId" to candidate.subId,
                    "stage" to stage,
                    "reason" to reason,
                    "abortReason" to abortReason,
                    "candidateObservedAsDefault" to
                        (candidateObservedAsDefault || defaultDataSubId == candidate.subId),
                    "defaultDataSubId" to defaultDataSubId,
                    "activeDataSubId" to activeDataSubId,
                    "cellularFound" to (cellular != null),
                    "validated" to
                        (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true),
                    "vpnActive" to vpnActive,
                    "settleTimeoutMs" to settleTimeoutMs,
                    "durationMs" to durationMs,
                ),
            )
            return if (timedOut) ComparisonResult.ABORTED_SETTLE_TIMEOUT
            else ComparisonResult.ABORTED_ENVIRONMENTAL
        }

        environmentalReason()?.let {
            return abort("switch_command", it)
        }
        val switched =
            setDefaultWithAudit(
                SimRole.DATA,
                candidate.subId,
                "comparison_probe",
                lines,
                expectedDataSubId = current.subId,
                transaction = transaction,
            )
        if (switched.isFailure) return abort("switch_command", "switch_command_failed")

        val deadline = SystemClock.elapsedRealtime() + settleTimeoutMs
        var network: Network? = null
        var settleLatencyMs: Long? = null
        var lastUnvalidatedProbeAt = comparisonStartedAt
        while (SystemClock.elapsedRealtime() < deadline) {
            val defaultDataSubId = SubscriptionManager.getDefaultDataSubscriptionId()
            environmentalReason(defaultDataSubId)?.let {
                return abort("network_settle", it)
            }
            if (defaultDataSubId == candidate.subId) {
                candidateObservedAsDefault = true
                val found = findCellularNetwork(candidate.subId)
                val caps = found?.let(connectivity::getNetworkCapabilities)
                if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) {
                    network = found
                    break
                }
                // OSの検証が遅いときは、残り時間内に収まる単一の測定先で疎通を確認する。
                val nowElapsed = SystemClock.elapsedRealtime()
                val remainingMs = deadline - nowElapsed
                if (
                    found != null &&
                        remainingMs >= MIN_SETTLE_PROBE_REMAINING_MS &&
                        nowElapsed - lastUnvalidatedProbeAt >= SETTLE_ACTIVE_PROBE_DELAY_MS
                ) {
                    lastUnvalidatedProbeAt = nowElapsed
                    val probeLatency =
                        latencyProbe(
                                found,
                                allowDefaultFallback = true,
                                maxWallTimeoutMs = minOf(SETTLE_PROBE_TIMEOUT_MS, remainingMs),
                                verifySecondEndpointOnFailure = false,
                            )
                            .latencyMs
                    if (probeLatency != null) {
                        network = found
                        settleLatencyMs = probeLatency
                        break
                    }
                    continue
                }
            }
            val sleepMs = minOf(300L, deadline - SystemClock.elapsedRealtime())
            if (sleepMs > 0L) Thread.sleep(sleepMs)
        }

        environmentalReason()?.let {
            return abort("network_settle", it)
        }
        if (network == null) return abort("network_settle", "network_settle_timeout")
        val refreshedCandidate =
            sims.refresh().firstOrNull { it.subId == candidate.subId } ?: candidate
        val latency =
            settleLatencyMs ?: latencyProbe(network, allowDefaultFallback = true).latencyMs
        environmentalReason()?.let {
            return abort("latency_probe", it)
        }
        val speed =
            if (latency != null) speedProbe(candidate.subId, network, allowDefaultFallback = true)
            else null
        environmentalReason()?.let {
            return abort("speed_probe", it)
        }
        val candidateIntelligence =
            RadioIntelligence.assess(
                refreshedCandidate.radio,
                recentServingCellChanges(refreshedCandidate.subId, SystemClock.elapsedRealtime()),
            )
        val candidateSample =
            QualitySample(
                inService = refreshedCandidate.inService,
                serviceStateKnown = refreshedCandidate.serviceStateKnown,
                signalLevel = refreshedCandidate.signalLevel,
                dbm = refreshedCandidate.dbm,
                validated = true,
                latencyMs = latency,
                speedKbps = speed,
                rsrqDb = refreshedCandidate.radio?.rsrqDb,
                sinrDb = refreshedCandidate.radio?.sinrDb,
                radioPenalty = candidateIntelligence.penalty,
                radioCapacityScore =
                    candidateIntelligence.capacityScore.takeIf {
                        candidateIntelligence.confidence > 0
                    },
                radioConfidence = candidateIntelligence.confidence,
                radioReasons = candidateIntelligence.reasons,
                latencyProbeFailed = latency == null,
                speedProbeFailed = latency != null && speed == null,
            )
        val candidateAssessment = AutoSwitchDecider.assess(candidateSample, config)
        // 一時切替の測定結果を直接測定用のキャッシュには入れない。
        val keep =
            latency != null &&
                (!quotaAdvantage || candidateAssessment.verdict == QualityVerdict.GOOD) &&
                AutoSwitchDecider.shouldPreferCandidate(
                    currentAssessment,
                    candidateAssessment,
                    currentSample,
                    candidateSample,
                    quotaAdvantage,
                )
        DiagnosticLog.info(
            this,
            "comparison_trial_result",
            if (keep) getString(R.string.log_candidate_better)
            else getString(R.string.log_restore_required),
            mapOf(
                "fromSubId" to current.subId,
                "toSubId" to candidate.subId,
                "currentDbm" to currentSample.dbm,
                "candidateDbm" to candidateSample.dbm,
                "currentLatencyMs" to currentSample.latencyMs,
                "candidateLatencyMs" to candidateSample.latencyMs,
                "currentSpeedKbps" to currentSample.speedKbps,
                "candidateSpeedKbps" to candidateSample.speedKbps,
                "currentScore" to currentAssessment.score,
                "candidateScore" to candidateAssessment.score,
                "currentRadioCapacityScore" to currentSample.radioCapacityScore,
                "candidateRadioCapacityScore" to candidateSample.radioCapacityScore,
                "currentRadioIntelligencePenalty" to currentSample.radioPenalty,
                "candidateRadioIntelligencePenalty" to candidateSample.radioPenalty,
                "quotaAdvantage" to quotaAdvantage,
                "keepCandidate" to keep,
                "reason" to reason,
                "durationMs" to (SystemClock.elapsedRealtime() - comparisonStartedAt),
            ) +
                radioLogFields("currentRadio", current.radio) +
                radioLogFields("candidateRadio", refreshedCandidate.radio),
        )
        return if (keep) ComparisonResult.KEPT else ComparisonResult.REVERTED
    }

    private fun isWifiActive(): Boolean {
        val active = connectivity.activeNetwork ?: return false
        return connectivity
            .getNetworkCapabilities(active)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    private fun usageStatesSnapshot(
        lines: List<SimLine>,
        plans: Map<Int, SimPlanConfig>,
    ): Map<Int, DataUsageState> {
        val now = System.currentTimeMillis()
        return buildMap {
            lines.forEach { line ->
                val plan = plans[line.subId] ?: return@forEach
                val window = DataPlanPolicy.window(plan) ?: return@forEach
                val measured =
                    if (plan.manualRemainingBytes != null) null
                    else {
                        usageCache[line.subId]
                            ?.takeIf {
                                it.startMillis == window.startMillis &&
                                    now - it.measuredAt < USAGE_CACHE_MS
                            }
                            ?.bytes
                    }
                DataPlanPolicy.state(plan, measured)?.let { put(line.subId, it) }
            }
        }
    }

    // radioWorker 上でのみ予約する。監視周期が長くても、通信測定を増やさずに登録状態を確認する。
    private fun refreshShellServingCells(activeSubIds: Set<Int>) {
        if (
            shellCellRefreshScheduled ||
                activeSubIds.isEmpty() ||
                stopped.get() ||
                stopAfterRestore ||
                onWifi ||
                !powerManager.isInteractive
        )
            return
        if (
            !prefs.load().shouldWatchMobility() ||
                !ShizukuBridge.isReady() ||
                !ShizukuBridge.isGranted()
        )
            return

        shellCellRefreshScheduled = true
        radioWorker.schedule(
            {
                shellCellRefreshScheduled = false
                refreshShellServingCells(lastActiveSubIds)
            },
            SHELL_CELL_REFRESH_INTERVAL_MS,
            TimeUnit.MILLISECONDS,
        )

        val cells =
            ShizukuBridge.servingCells(activeSubIds).getOrElse { error ->
                val gate =
                    shellCellErrorLogGate.evaluate(error.javaClass, SystemClock.elapsedRealtime())
                if (!stopped.get() && gate.shouldLog)
                    DiagnosticLog.warn(
                        this,
                        "shell_serving_cells_unavailable",
                        getString(R.string.power_saving),
                        mapOf("suppressedSinceLastEntry" to gate.suppressedSinceLastEntry),
                        error,
                    )
                return
            }
        if (stopped.get() || stopAfterRestore || onWifi || !powerManager.isInteractive) return
        val config = prefs.load()
        if (!config.shouldWatchMobility()) return
        val now = SystemClock.elapsedRealtime()
        var detected = false
        synchronized(shellCellHistory) {
            // 問い合わせ中に SIM 構成が変わった場合、削除した履歴を古い応答で復活させない。
            if (activeSubIds !== lastActiveSubIds) return
            for ((subId, key) in cells) {
                val count = shellCellHistory.record(subId, key, now)
                if (count >= config.powerSavingMobilityThreshold) detected = true
            }
        }
        if (detected) requestPowerSaving()
    }

    private fun requestRadioRefresh(lines: List<SimLine>, force: Boolean, intervalMs: Long) {
        if (!sims.canReadRadioDetails()) return
        val now = SystemClock.elapsedRealtime()
        if (!force && lastRadioRefreshAtElapsed > 0 && now - lastRadioRefreshAtElapsed < intervalMs)
            return
        if (!radioRefreshInFlight.compareAndSet(false, true)) return
        lastRadioRefreshAtElapsed = now
        val activeSubIds = lines.mapTo(linkedSetOf()) { it.subId }
        radioWorker.execute {
            val started = SystemClock.elapsedRealtime()
            try {
                if (stopped.get() || !powerManager.isInteractive) return@execute
                val result =
                    sims
                        .refreshRadioDetails(activeSubIds)
                        .onFailure { error ->
                            DiagnosticLog.warn(
                                this@MonitorService,
                                "radio_snapshot_unavailable",
                                getString(R.string.log_radio_unavailable),
                                mapOf("subIds" to activeSubIds.joinToString(",")),
                                error,
                            )
                        }
                        .getOrNull()
                if (!powerManager.isInteractive || stopped.get()) {
                    sims.clearRadioDetails()
                    return@execute
                }
                val refreshedLines = sims.refresh().associateBy { it.subId }
                // NetMonsterにセルがない回線でも、電話サービスの最新の通知を記録する。
                val radios =
                    activeSubIds
                        .mapNotNull { subId ->
                            val radio = refreshedLines[subId]?.radio ?: result?.metrics?.get(subId)
                            radio?.let { subId to it }
                        }
                        .toMap()
                val logNow = SystemClock.elapsedRealtime()
                val topology = radios.mapValues { (_, radio) -> radio.topologyKey() }
                servingCellChangeHistory.retain(radios.keys)
                val config = prefs.load()
                var detected = false
                radios.forEach { (id, radio) ->
                    val count = servingCellChangeHistory.record(id, radio, logNow)
                    if (count >= config.powerSavingMobilityThreshold) detected = true
                }
                if (config.powerSavingEnabled && detected) requestPowerSaving()
                radioSnapshotLogGates.keys.retainAll(radios.keys)
                radios.forEach { (subId, radio) ->
                    val topologyChanged = topology[subId] != lastRadioTopology[subId]
                    val key =
                        listOf(
                                topology[subId],
                                radio.technology,
                                radio.bandLabel,
                                radio.rsrpDbm?.let { floor(it / 5).toInt() },
                                radio.rsrqDb?.let { floor(it / 3).toInt() },
                                radio.sinrDb?.let { floor(it / 3).toInt() },
                                radio.cqi,
                            )
                            .joinToString("|")
                    val gate =
                        radioSnapshotLogGates.getOrPut(subId) {
                            RepeatedStateLogGate(RADIO_SNAPSHOT_STEADY_LOG_INTERVAL_MS)
                        }
                    val decision = gate.evaluate(key, logNow)
                    if (!decision.shouldLog) return@forEach
                    DiagnosticLog.info(
                        this@MonitorService,
                        "radio_snapshot",
                        getString(R.string.log_radio_snapshot),
                        mapOf(
                            "source" to "monitor_${intervalMs / 1_000}s",
                            "subId" to subId,
                            "name" to refreshedLines[subId]?.title,
                            "durationMs" to (logNow - started),
                            "topologyChanged" to topologyChanged,
                            "servingCellChanges2m" to maxServingCellChanges(subId, logNow),
                            "radioDetails" to radio.logValue(),
                            "suppressedSinceLastEntry" to decision.suppressedSinceLastEntry,
                        ) + radioLogFields("radio", radio),
                    )
                }
                lastRadioTopology = topology
                if (result?.materiallyChanged == true) requestRealtimeCheck("radio_topology", 250)
            } finally {
                radioRefreshInFlight.set(false)
            }
        }
    }

    private fun radioLogFields(prefix: String, radio: RadioMetrics?): Map<String, Any?> {
        if (radio == null) return mapOf("${prefix}Available" to false)
        val intelligence = RadioIntelligence.assess(radio)
        return mapOf(
            "${prefix}Available" to true,
            "${prefix}Technology" to radio.technology,
            "${prefix}PrimaryConnected" to radio.primaryConnected,
            "${prefix}ServingCells" to radio.servingCellCount,
            "${prefix}NeighboringCells" to radio.neighboringCellCount,
            "${prefix}SecondaryCells" to radio.secondaryCellCount,
            "${prefix}Band" to radio.bandLabel,
            "${prefix}BandName" to radio.bandName,
            "${prefix}Channel" to radio.channelNumber,
            "${prefix}AggregatedBands" to radio.aggregatedBands.joinToString(","),
            "${prefix}BandwidthKhz" to radio.bandwidthKhz,
            "${prefix}ReferenceDbm" to radio.referenceDbm,
            "${prefix}RssiDbm" to radio.rssiDbm,
            "${prefix}RsrpDbm" to radio.rsrpDbm,
            "${prefix}RsrqDb" to radio.rsrqDb,
            "${prefix}SinrDb" to radio.sinrDb,
            "${prefix}Cqi" to radio.cqi,
            "${prefix}TimingAdvance" to radio.timingAdvance,
            "${prefix}Pci" to radio.pci,
            "${prefix}AreaCode" to radio.areaCode,
            "${prefix}CellId" to radio.cellId,
            "${prefix}IntelligencePenalty" to intelligence.penalty,
            "${prefix}CapacityScore" to intelligence.capacityScore,
            "${prefix}Confidence" to intelligence.confidence,
            "${prefix}IntelligenceReasons" to
                intelligence.reasons.joinToString(", ") { it.format(this) },
            "${prefix}ObservedAtElapsed" to radio.observedAtElapsed,
        )
    }

    private fun RadioMetrics.topologyKey(): String =
        cells.joinToString("|") { cell ->
            listOf(
                    cell.technology,
                    cell.connection,
                    cell.connectionInferred,
                    cell.band.joinToString(",") { "${it.key}=${it.value}" },
                    cell.identity.joinToString(",") { "${it.key}=${it.value}" },
                )
                .joinToString(";")
        }

    // 定期取得の合間も、既存の電話サービス通知で取得できた接続セルを数える。
    @Suppress("DEPRECATION")
    private fun recordRegistrationChange(subId: Int, state: ServiceState) {
        val config = prefs.load()
        if (!config.shouldWatchMobility() || onWifi || !powerManager.isInteractive) return
        val cell =
            state.networkRegistrationInfoList
                .firstOrNull {
                    it.transportType == AccessNetworkConstants.TRANSPORT_TYPE_WWAN &&
                        it.domain and NetworkRegistrationInfo.DOMAIN_PS != 0 &&
                        it.isRegistered
                }
                ?.cellIdentity
        val key =
            when (cell) {
                is CellIdentityLte ->
                    if (cell.ci != CellInfo.UNAVAILABLE) "LTE:${cell.ci}" else return
                is CellIdentityNr ->
                    if (cell.nci != CellInfo.UNAVAILABLE_LONG) "NR:${cell.nci}" else return
                else -> return
            }
        val count = registrationHistory.record(subId, key, SystemClock.elapsedRealtime())
        if (count >= config.powerSavingMobilityThreshold) requestPowerSaving()
    }

    private fun recentServingCellChanges(subId: Int, now: Long): Int =
        servingCellChangeHistory.recent(subId, now)?.count ?: 0

    private fun cellChanges(subId: Int, now: Long): List<CellChanges> =
        listOfNotNull(
            servingCellChangeHistory.recent(subId, now),
            registrationHistory.recent(subId, now),
            shellCellHistory.recent(subId, now),
        )

    // 品質スコアは従来どおり無線測定の履歴で算出し、診断には省電力判定で使う全観測元を反映する。
    private fun maxServingCellChanges(subId: Int, now: Long): Int =
        cellChanges(subId, now).maxOfOrNull { it.count } ?: 0

    private fun requestDataUsageRefresh(
        lines: List<SimLine>,
        plans: Map<Int, SimPlanConfig>,
        snapshot: Map<Int, DataUsageState>,
    ) {
        val now = System.currentTimeMillis()
        val needsRefresh = lines.any { line ->
            val plan = plans[line.subId] ?: return@any false
            if (plan.manualRemainingBytes != null) return@any false
            val window = DataPlanPolicy.window(plan) ?: return@any false
            usageCache[line.subId]?.let {
                it.startMillis == window.startMillis && now - it.measuredAt < USAGE_CACHE_MS
            } != true
        }
        AppState.update { it.copy(dataUsage = snapshot) }
        if (!needsRefresh || !ShizukuBridge.isReady() || !ShizukuBridge.isGranted()) return
        if (!usageRefreshInFlight.compareAndSet(false, true)) return

        usageWorker.execute {
            val started = SystemClock.elapsedRealtime()
            try {
                plans.forEach { (subId, plan) ->
                    if (stopped.get() || plan.manualRemainingBytes != null) return@forEach
                    val line = lines.firstOrNull { it.subId == subId } ?: return@forEach
                    val window = DataPlanPolicy.window(plan) ?: return@forEach
                    val cached = usageCache[subId]
                    if (
                        cached != null &&
                            cached.startMillis == window.startMillis &&
                            now - cached.measuredAt < USAGE_CACHE_MS
                    )
                        return@forEach
                    ShizukuBridge.mobileUsageBytes(
                            subId,
                            window.startMillis,
                            minOf(now, window.endMillis),
                        )
                        .onSuccess { bytes ->
                            usageCache[subId] =
                                TimedUsage(bytes, window.startMillis, System.currentTimeMillis())
                        }
                        .onFailure { error ->
                            usageCache[subId] =
                                TimedUsage(null, window.startMillis, System.currentTimeMillis())
                            DiagnosticLog.warn(
                                this@MonitorService,
                                "usage_unavailable",
                                getString(R.string.log_usage_unavailable),
                                mapOf("subId" to subId, "name" to line.title),
                                error,
                            )
                        }
                }
                val refreshed = usageStatesSnapshot(lines, plans)
                AppState.update { it.copy(dataUsage = refreshed) }
                DiagnosticLog.info(
                    this@MonitorService,
                    "usage_refresh_completed",
                    getString(R.string.log_usage_updated),
                    mapOf(
                        "durationMs" to (SystemClock.elapsedRealtime() - started),
                        "subIds" to refreshed.keys.joinToString(","),
                    ),
                )
                if (powerManager.isInteractive && !stopped.get()) scheduleNext(0)
            } finally {
                usageRefreshInFlight.set(false)
            }
        }
    }

    private fun speedAttempt(connection: HttpURLConnection): Long {
        connection.connect()
        val statusCode = connection.responseCode
        check(statusCode in 200..299) { "Unexpected HTTP status $statusCode" }
        // DNS/TCP/TLSおよびHTTPヘッダ往復を除いた本文転送開始時点から計測する
        val bodyStartNs = System.nanoTime()
        var totalBytes = 0L
        var steadyStartNs: Long? = null
        var bytesAtSteadyStart = 0L
        connection.inputStream.use { input ->
            val buffer = ByteArray(16_384)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                totalBytes += read
                val nowNs = System.nanoTime()
                if (steadyStartNs == null && totalBytes >= SpeedMeasurement.WARMUP_BYTES) {
                    steadyStartNs = nowNs
                    bytesAtSteadyStart = totalBytes
                }
                if (nowNs - bodyStartNs >= SpeedMeasurement.MEASURE_BUDGET_NS) break
            }
        }
        val bodyEndNs = System.nanoTime()
        return SpeedMeasurement.calculateKbps(
            bodyStartNs = bodyStartNs,
            bodyEndNs = bodyEndNs,
            totalBytes = totalBytes,
            steadyStartNs = steadyStartNs,
            bytesAtSteadyStart = bytesAtSteadyStart,
        ) ?: error("Empty speed probe body")
    }

    private fun createNotificationChannel() {
        val channel =
            NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.monitor_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                )
                .apply { description = getString(R.string.monitor_channel_description) }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notification(message: String): Notification {
        val openIntent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val stopIntent =
            PendingIntent.getService(
                this,
                1,
                Intent(this, MonitorService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(message)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, getString(R.string.action_stop), stopIntent)
            .build()
    }

    private fun startAsForeground(message: String) {
        val n = notification(message)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    companion object {
        private const val CHANNEL_ID = "sim_pilot_monitor"
        private const val TAG = "SimPilotMonitor"
        private const val NOTIFICATION_ID = 6201
        private val LATENCY_URLS =
            listOf(
                "https://connectivitycheck.gstatic.com/generate_204",
                "https://www.google.com/generate_204",
                "https://speed.cloudflare.com/__down?bytes=1",
            )
        private const val SPEED_URL =
            "https://speed.cloudflare.com/__down?bytes=${SpeedMeasurement.PAYLOAD_BYTES}"
        private const val NETWORK_SETTLE_GRACE_MS = 15_000L
        private const val SETTLE_ACTIVE_PROBE_DELAY_MS = 3_000L
        private const val MIN_SETTLE_PROBE_REMAINING_MS = 700L
        private const val SETTLE_PROBE_TIMEOUT_MS = 2_000L
        private const val MIN_DEFAULT_FALLBACK_MS = 500L
        private const val SECOND_ENDPOINT_PROBE_TIMEOUT_MS = 1_500L
        private const val PROBE_TIMEOUT_MS = 2_500
        private const val SPEED_TIMEOUT_MS = 3_000
        private const val SPEED_WALL_TIMEOUT_MS = 6_500L
        private const val ALTERNATE_REQUEST_TIMEOUT_MS = 2_500L
        private const val ALTERNATE_CACHE_MS = 30_000L
        private const val USAGE_CACHE_MS = 15L * 60_000L
        private const val SHELL_CELL_REFRESH_INTERVAL_MS = 15_000L
        private const val COMPARISON_REASON_QUALITY_RECOVERY = "quality_recovery"
        private const val COMPARISON_REASON_QUOTA_BALANCE = "quota_balance"
        private const val DESTROY_WAIT_MS = 1_500L
        private const val WAKE_FOLLOW_UP_DELAY_MS = 1_000L
        private const val REALTIME_TRIGGER_LOG_INTERVAL_MS = 30_000L
        private const val STABLE_LOG_INTERVAL_MS = 10L * 60_000L
        private const val STEADY_GOOD_LOG_INTERVAL_MS = 3L * 60_000L
        private const val RADIO_SNAPSHOT_STEADY_LOG_INTERVAL_MS = 5L * 60_000L
        private val NOISY_HEALTHY_TRIGGERS =
            setOf(
                "signal_level",
                "network_type",
                "cellular_network_capabilities",
                "network_capabilities",
                "radio_topology",
            )
        private const val ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED =
            "android.intent.action.ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED"
        private const val ACTION_DEFAULT_VOICE_SUBSCRIPTION_CHANGED =
            "android.intent.action.ACTION_DEFAULT_VOICE_SUBSCRIPTION_CHANGED"
        private const val EXTRA_START_REASON = "dev.simpilot.extra.START_REASON"
        private val DEFAULT_SETTING_KEYS =
            listOf(
                "multi_sim_data_call",
                "multi_sim_voice_call",
                "multi_sim_sms",
            )
        const val ACTION_STOP = "dev.simpilot.STOP"
        const val ACTION_TEST_NOW = "dev.simpilot.TEST_NOW"

        const val ACTION_SYNC_POWER_SAVING = "dev.simpilot.SYNC_POWER_SAVING"
        const val ACTION_RESTORE_POWER_SAVING = "dev.simpilot.RESTORE_POWER_SAVING"
        private const val EXTRA_STOP_AFTER_RESTORE = "dev.simpilot.extra.STOP_AFTER_RESTORE"
        private const val EXTRA_FORCE_CHECK = "dev.simpilot.extra.FORCE_CHECK"

        fun restorePowerSavingAndStop(context: Context) {
            val intent =
                Intent(context, MonitorService::class.java)
                    .setAction(ACTION_RESTORE_POWER_SAVING)
                    .putExtra(EXTRA_STOP_AFTER_RESTORE, true)
            ContextCompat.startForegroundService(context, intent)
        }

        fun start(
            context: Context,
            testNow: Boolean = false,
            reason: String = "unspecified",
            restorePowerSaving: Boolean = false,
        ) {
            val intent = Intent(context, MonitorService::class.java)
            intent.action =
                when {
                    restorePowerSaving -> ACTION_RESTORE_POWER_SAVING
                    testNow -> ACTION_TEST_NOW
                    else -> ACTION_SYNC_POWER_SAVING
                }
            if (testNow) intent.putExtra(EXTRA_FORCE_CHECK, true)
            intent.putExtra(EXTRA_START_REASON, reason)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MonitorService::class.java))
        }
    }
}

private data class TimedQualitySample(val sample: QualitySample, val measuredAt: Long)

private data class TimedUsage(val bytes: Long?, val startMillis: Long, val measuredAt: Long)

private data class RequestedNetwork(val network: Network, val release: () -> Unit)
