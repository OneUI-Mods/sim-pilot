package dev.simpilot

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.ServiceState
import android.telephony.SignalStrength
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

class SimRepository(
    private val context: Context,
    private val executor: Executor,
    private val onRadioChanged: ((event: String, subId: Int) -> Unit)? = null,
) {
    private val subscriptionManager = context.getSystemService(SubscriptionManager::class.java)
    private val telephonyManager = context.getSystemService(TelephonyManager::class.java)
    private val radioSource = NetMonsterRadioSource(context)
    private val callbacks = ConcurrentHashMap<Int, LineCallback>()
    private val observations = ConcurrentHashMap<Int, Observation>()
    private val paused = AtomicBoolean(false)

    private data class Observation(
        val level: Int = -1,
        val dbm: Int? = null,
        val inService: Boolean = false,
        val serviceStateKnown: Boolean = false,
        val networkType: String = "—",
        val dataConnectionState: Int = -1,
        val callState: Int = -1,
        val signalSnapshot: SignalStrengthSnapshot? = null,
    )

    private inner class LineCallback(private val subId: Int) :
        TelephonyCallback(),
        TelephonyCallback.SignalStrengthsListener,
        TelephonyCallback.ServiceStateListener,
        TelephonyCallback.DisplayInfoListener,
        TelephonyCallback.DataConnectionStateListener,
        TelephonyCallback.CallStateListener {

        override fun onSignalStrengthsChanged(signalStrength: SignalStrength) {
            var levelChanged = false
            observations.compute(subId) { _, old ->
                val previous = old ?: Observation()
                val snapshot = signalStrength.toSnapshot(previous.networkType)
                val next =
                    previous.copy(
                        level = signalStrength.level,
                        dbm = snapshot.referenceDbm,
                        signalSnapshot = snapshot,
                    )
                levelChanged = old == null || old.level != next.level
                next
            }
            publish()
            if (levelChanged) onRadioChanged?.invoke("signal_level", subId)
        }

        override fun onServiceStateChanged(serviceState: ServiceState) {
            var stateChanged = false
            observations.compute(subId) { _, old ->
                val next =
                    (old ?: Observation()).copy(
                        inService = serviceState.state == ServiceState.STATE_IN_SERVICE,
                        serviceStateKnown = true,
                    )
                stateChanged =
                    old == null || old.inService != next.inService || !old.serviceStateKnown
                next
            }
            publish()
            if (stateChanged) onRadioChanged?.invoke("service_state", subId)
        }

        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
            var typeChanged = false
            observations.compute(subId) { _, old ->
                val next = (old ?: Observation()).copy(networkType = networkLabel(info))
                typeChanged = old == null || old.networkType != next.networkType
                next
            }
            publish()
            if (typeChanged) onRadioChanged?.invoke("network_type", subId)
        }

        override fun onDataConnectionStateChanged(state: Int, networkType: Int) {
            var stateChanged = false
            observations.compute(subId) { _, old ->
                val next = (old ?: Observation()).copy(dataConnectionState = state)
                stateChanged = old == null || old.dataConnectionState != next.dataConnectionState
                next
            }
            if (stateChanged) onRadioChanged?.invoke("data_connection", subId)
        }

        override fun onCallStateChanged(state: Int) {
            var stateChanged = false
            observations.compute(subId) { _, old ->
                val next = (old ?: Observation()).copy(callState = state)
                stateChanged = old == null || old.callState != next.callState
                next
            }
            if (stateChanged) onRadioChanged?.invoke("call_state", subId)
        }
    }

    private fun SignalStrength.toSnapshot(networkType: String): SignalStrengthSnapshot =
        with(SignalStrengthRadioFallback) {
            val strengths = cellSignalStrengths
            val nr = strengths.filterIsInstance<CellSignalStrengthNr>().firstOrNull()
            val lte = strengths.filterIsInstance<CellSignalStrengthLte>().firstOrNull()
            val firstValidDbm = strengths.firstNotNullOfOrNull { sanitizeDbm(it.dbm) }
            // 5G NSAではNRの参照信号を優先し、項目ごとにCSI、LTEの順で欠損を補う。
            val rsrp =
                nr?.ssRsrp?.let(::sanitizeRsrp)
                    ?: nr?.csiRsrp?.let(::sanitizeRsrp)
                    ?: lte?.rsrp?.let(::sanitizeRsrp)
            SignalStrengthSnapshot(
                technologyHint =
                    when {
                        networkType == "5G+" -> networkType
                        nr != null && lte != null -> "5G NSA"
                        nr != null -> "5G"
                        lte != null && networkType == "4G+" -> networkType
                        lte != null -> "4G"
                        else -> null
                    },
                referenceDbm = rsrp?.toInt() ?: firstValidDbm,
                rssiDbm = lte?.rssi?.let(::sanitizeRssi),
                rsrpDbm = rsrp,
                rsrqDb =
                    nr?.ssRsrq?.let(::sanitizeRsrq)
                        ?: nr?.csiRsrq?.let(::sanitizeRsrq)
                        ?: lte?.rsrq?.let(::sanitizeRsrq),
                sinrDb =
                    nr?.ssSinr?.let(::sanitizeSinr)
                        ?: nr?.csiSinr?.let(::sanitizeSinr)
                        ?: lte?.rssnr?.let(::sanitizeSinr),
                cqi = lte?.cqi?.let(::sanitizeCqi),
                timingAdvance = lte?.timingAdvance?.let(::sanitizeTimingAdvance),
                observedAtElapsed = SystemClock.elapsedRealtime(),
            )
        }

    fun hasPhonePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    @Synchronized
    fun refresh(): List<SimLine> {
        if (paused.get()) return emptyList()
        if (!hasPhonePermission()) {
            AppState.update { it.copy(lines = emptyList(), status = "電話の権限が必要です") }
            return emptyList()
        }
        val infos = runCatching {
            subscriptionManager.activeSubscriptionInfoList
        }
            .getOrNull()
            .orEmpty()
            .sortedBy { it.simSlotIndex }
        val activeIds = infos.map { it.subscriptionId }.toSet()
        callbacks.keys.filterNot(activeIds::contains).forEach { subId ->
            callbacks.remove(subId)?.let {
                telephonyManager.createForSubscriptionId(subId).unregisterTelephonyCallback(it)
            }
            observations.remove(subId)
        }
        infos.forEach { info ->
            callbacks.computeIfAbsent(info.subscriptionId) { subId ->
                LineCallback(subId).also {
                    runCatching {
                        telephonyManager
                            .createForSubscriptionId(subId)
                            .registerTelephonyCallback(executor, it)
                    }
                }
            }
        }
        val lines = infos.map { info ->
            val o = observations[info.subscriptionId] ?: Observation()
            val netMonsterRadio =
                radioObservations[info.subscriptionId]?.takeIf {
                    SystemClock.elapsedRealtime() - it.observedAtElapsed <= RADIO_OBSERVATION_TTL_MS
                }
            val mergedRadio =
                SignalStrengthRadioFallback.merge(
                    netMonsterRadio,
                    o.signalSnapshot,
                    o.networkType,
                    o.inService,
                )
            SimLine(
                subId = info.subscriptionId,
                slotIndex = info.simSlotIndex,
                displayName = info.displayName?.toString().orEmpty(),
                carrierName = info.carrierName?.toString().orEmpty(),
                signalLevel = o.level,
                dbm = mergedRadio?.referenceDbm ?: o.dbm,
                inService = o.inService,
                serviceStateKnown = o.serviceStateKnown,
                // LTEのアンカーしか見えない場合も、端末が示す詳細な通信方式を表示する。
                networkType =
                    netMonsterRadio?.technology?.takeUnless {
                        it == "4G" && (o.networkType == "5G+" || o.networkType == "4G+")
                    } ?: o.networkType.takeIf { it != "—" } ?: mergedRadio?.technology ?: "—",
                radio = mergedRadio,
            )
        }
        AppState.update {
            it.copy(
                lines = lines,
                dataSubId = SubscriptionManager.getDefaultDataSubscriptionId(),
                voiceSubId = SubscriptionManager.getDefaultVoiceSubscriptionId(),
                smsSubId = SubscriptionManager.getDefaultSmsSubscriptionId(),
                shizukuReady = ShizukuBridge.isReady(),
                shizukuGranted = ShizukuBridge.isGranted(),
            )
        }
        return lines
    }

    /** NetMonsterは電話情報を同期的に読み取るため、メインスレッド以外から呼び出す。 */
    fun refreshRadioDetails(activeSubIds: Set<Int>): Result<RadioRefreshResult> =
        radioSource.read(activeSubIds).map { metrics ->
            val before = activeSubIds.associateWith { radioObservations[it]?.withoutTimestamp() }
            activeSubIds.forEach(radioObservations::remove)
            radioObservations.putAll(metrics)
            val after = activeSubIds.associateWith { radioObservations[it]?.withoutTimestamp() }
            RadioRefreshResult(metrics, before != after)
        }

    fun clearRadioDetails() {
        radioObservations.clear()
    }

    @Synchronized
    fun pause() {
        paused.set(true)
        unregister()
        observations.clear()
        radioObservations.clear()
    }

    fun resume() {
        paused.set(false)
    }

    @Synchronized
    fun unregister() {
        callbacks.forEach { (subId, callback) ->
            runCatching {
                telephonyManager
                    .createForSubscriptionId(subId)
                    .unregisterTelephonyCallback(callback)
            }
        }
        callbacks.clear()
    }

    private fun publish() {
        if (!paused.get()) refresh()
    }

    private fun networkLabel(info: TelephonyDisplayInfo): String =
        when (info.overrideNetworkType) {
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> "5G+"
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA,
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE -> "5G"
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA -> "4G+"
            else ->
                when (info.networkType) {
                    TelephonyManager.NETWORK_TYPE_NR -> "5G"
                    TelephonyManager.NETWORK_TYPE_LTE -> "4G"
                    TelephonyManager.NETWORK_TYPE_HSPAP,
                    TelephonyManager.NETWORK_TYPE_HSPA,
                    TelephonyManager.NETWORK_TYPE_UMTS -> "3G"
                    else -> "—"
                }
        }

    private fun RadioMetrics.withoutTimestamp(): RadioMetrics =
        copy(
            observedAtElapsed = 0L,
            cells = cells.map { it.copy(sourceTimestamp = null) },
        )

    companion object {
        private const val RADIO_OBSERVATION_TTL_MS = 45_000L
        private val radioObservations = ConcurrentHashMap<Int, RadioMetrics>()
    }
}

data class RadioRefreshResult(
    val metrics: Map<Int, RadioMetrics>,
    val materiallyChanged: Boolean,
)
