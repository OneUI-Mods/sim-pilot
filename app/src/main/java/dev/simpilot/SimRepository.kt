package dev.simpilot

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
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

class SimRepository(
    private val context: Context,
    private val executor: Executor,
    private val onRegistrationChanged: ((Int, ServiceState) -> Unit)? = null,
    private val onRadioChanged: ((event: String, subId: Int) -> Unit)? = null,
) {
    private val subscriptionManager = context.getSystemService(SubscriptionManager::class.java)
    private val telephonyManager = context.getSystemService(TelephonyManager::class.java)
    private val radioSource = NetMonsterRadioSource(context)
    private val callbacks = ConcurrentHashMap<Int, LineCallback>()
    private val observations = ConcurrentHashMap<Int, Observation>()
    private var paused = false
    private var closed = false
    private var generation = 0L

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

    private inner class LineCallback(
        private val subId: Int,
        private val registeredGeneration: Long,
    ) :
        TelephonyCallback(),
        TelephonyCallback.SignalStrengthsListener,
        TelephonyCallback.ServiceStateListener,
        TelephonyCallback.DisplayInfoListener,
        TelephonyCallback.DataConnectionStateListener,
        TelephonyCallback.CallStateListener {

        private inline fun ifCurrent(action: () -> Unit) =
            synchronized(this@SimRepository) {
                if (
                    !closed &&
                        !paused &&
                        registeredGeneration == generation &&
                        callbacks[subId] === this
                ) {
                    action()
                }
            }

        override fun onSignalStrengthsChanged(signalStrength: SignalStrength) = ifCurrent {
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
            publish(subId)
            if (levelChanged) onRadioChanged?.invoke("signal_level", subId)
        }

        override fun onServiceStateChanged(serviceState: ServiceState) = ifCurrent {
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
            publish(subId)
            onRegistrationChanged?.invoke(subId, serviceState)
            if (stateChanged) onRadioChanged?.invoke("service_state", subId)
        }

        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) = ifCurrent {
            var typeChanged = false
            observations.compute(subId) { _, old ->
                val next = (old ?: Observation()).copy(networkType = networkLabel(info))
                typeChanged = old == null || old.networkType != next.networkType
                next
            }
            publish(subId)
            if (typeChanged) onRadioChanged?.invoke("network_type", subId)
        }

        override fun onDataConnectionStateChanged(state: Int, networkType: Int) = ifCurrent {
            var stateChanged = false
            observations.compute(subId) { _, old ->
                val next = (old ?: Observation()).copy(dataConnectionState = state)
                stateChanged = old == null || old.dataConnectionState != next.dataConnectionState
                next
            }
            if (stateChanged) onRadioChanged?.invoke("data_connection", subId)
        }

        override fun onCallStateChanged(state: Int) = ifCurrent {
            var stateChanged = false
            observations.compute(subId) { _, old ->
                val next = (old ?: Observation()).copy(callState = state)
                stateChanged = old == null || old.callState != next.callState
                next
            }
            if (stateChanged) onRadioChanged?.invoke("call_state", subId)
        }
    }

    private fun SignalStrength.toSnapshot(networkType: String): SignalStrengthSnapshot {
        val nrCandidates = mutableListOf<NrSignalCandidate>()
        val lteCandidates = mutableListOf<LteSignalCandidate>()
        val otherDbms = mutableListOf<Int>()
        for (cell in cellSignalStrengths) {
            when (cell) {
                is CellSignalStrengthNr ->
                    nrCandidates +=
                        NrSignalCandidate(
                            ssRsrp = cell.ssRsrp,
                            csiRsrp = cell.csiRsrp,
                            ssRsrq = cell.ssRsrq,
                            csiRsrq = cell.csiRsrq,
                            ssSinr = cell.ssSinr,
                            csiSinr = cell.csiSinr,
                            dbm = cell.dbm,
                        )
                is CellSignalStrengthLte ->
                    lteCandidates +=
                        LteSignalCandidate(
                            rsrp = cell.rsrp,
                            rsrq = cell.rsrq,
                            rssnr = cell.rssnr,
                            rssi = cell.rssi,
                            cqi = cell.cqi,
                            timingAdvance = cell.timingAdvance,
                            dbm = cell.dbm,
                        )
                else -> otherDbms += cell.dbm
            }
        }
        return SignalStrengthRadioFallback.fromCandidates(
            nrCandidates = nrCandidates,
            lteCandidates = lteCandidates,
            otherDbms = otherDbms,
            networkType = networkType,
            observedAtElapsed = SystemClock.elapsedRealtime(),
        )
    }

    fun hasActiveCall(): Boolean =
        observations.values.any {
            it.callState == TelephonyManager.CALL_STATE_RINGING ||
                it.callState == TelephonyManager.CALL_STATE_OFFHOOK
        }

    fun hasPhonePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED

    fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun canReadRadioDetails(): Boolean =
        hasPhonePermission() &&
            hasLocationPermission() &&
            runCatching { context.getSystemService(LocationManager::class.java).isLocationEnabled }
                .getOrDefault(false)

    @SuppressLint("MissingPermission")
    @Synchronized
    fun refresh(): List<SimLine> {
        if (closed || paused) return emptyList()
        if (!hasPhonePermission()) {
            detachCallbacks()
            observations.clear()
            AppState.update {
                it.copy(
                    lines = emptyList(),
                    status = context.getString(R.string.error_phone_required),
                )
            }
            return emptyList()
        }
        if (!canReadRadioDetails()) clearRadioDetails()
        val infos = runCatching {
            subscriptionManager.activeSubscriptionInfoList
        }
            .getOrNull()
            .orEmpty()
            .sortedBy { it.simSlotIndex }
        val activeIds = infos.map { it.subscriptionId }.toSet()
        callbacks.keys.filterNot(activeIds::contains).forEach { subId ->
            callbacks.remove(subId)?.let { callback ->
                runCatching {
                    telephonyManager
                        .createForSubscriptionId(subId)
                        .unregisterTelephonyCallback(callback)
                }
            }
            observations.remove(subId)
        }
        infos.forEach { info ->
            val subId = info.subscriptionId
            if (subId in callbacks.keys) return@forEach
            val callback = LineCallback(subId, generation)
            runCatching {
                telephonyManager
                    .createForSubscriptionId(subId)
                    .registerTelephonyCallback(executor, callback)
            }
                .onSuccess { callbacks[subId] = callback }
                .onFailure {
                    DiagnosticLog.warn(
                        context,
                        "telephony_callback_failed",
                        context.getString(R.string.log_telephony_failed),
                        mapOf("subId" to subId),
                        it,
                    )
                }
        }
        val lines = infos.map { info ->
            withObservation(
                SimLine(
                    subId = info.subscriptionId,
                    slotIndex = info.simSlotIndex,
                    displayName = info.displayName?.toString().orEmpty(),
                    carrierName = info.carrierName?.toString().orEmpty(),
                ),
            )
        }
        val data = SubscriptionManager.getDefaultDataSubscriptionId()
        val voice = SubscriptionManager.getDefaultVoiceSubscriptionId()
        val sms = SubscriptionManager.getDefaultSmsSubscriptionId()
        val ready = ShizukuBridge.isReady()
        val granted = ready && ShizukuBridge.isGranted()
        AppState.update {
            it.copy(
                lines = lines,
                dataSubId = data,
                voiceSubId = voice,
                smsSubId = sms,
                shizukuReady = ready,
                shizukuGranted = granted,
            )
        }
        return lines
    }

    private fun withObservation(line: SimLine): SimLine {
        val observation = observations[line.subId] ?: Observation()
        val netMonsterRadio =
            radioObservations[line.subId]?.takeIf {
                SystemClock.elapsedRealtime() - it.observedAtElapsed <= RADIO_OBSERVATION_TTL_MS
            }
        val radio =
            SignalStrengthRadioFallback.merge(
                netMonsterRadio,
                observation.signalSnapshot,
                observation.networkType,
                observation.inService,
            )
        return line.copy(
            signalLevel = observation.level,
            dbm = radio?.referenceDbm ?: observation.dbm,
            inService = observation.inService,
            serviceStateKnown = observation.serviceStateKnown,
            // LTEのアンカーしか見えない場合も端末が示す詳細な方式を表示する。
            networkType =
                netMonsterRadio?.technology?.takeUnless {
                    it == "4G" &&
                        (observation.networkType == "5G+" || observation.networkType == "4G+")
                } ?: observation.networkType.takeIf { it != "—" } ?: radio?.technology ?: "—",
            radio = radio,
        )
    }

    /** 通知対象の回線だけを更新し、既定SIMや権限の再照会を避ける。 */
    private fun publish(subId: Int) {
        AppState.update { state ->
            state.copy(
                lines = state.lines.map { if (it.subId == subId) withObservation(it) else it },
            )
        }
    }

    /** 取得中に一時停止や終了があった場合は古い結果を破棄する。 */
    fun refreshRadioDetails(activeSubIds: Set<Int>): Result<RadioRefreshResult> {
        val started =
            synchronized(this) {
                if (closed || paused || !canReadRadioDetails()) {
                    return Result.failure(
                        IllegalStateException(context.getString(R.string.error_radio_deferred)),
                    )
                }
                generation
            }
        return radioSource.read(activeSubIds).mapCatching { metrics ->
            synchronized(this) {
                check(!closed && !paused && started == generation && canReadRadioDetails()) {
                    context.getString(R.string.error_radio_interrupted)
                }
                val before = activeSubIds.associateWith {
                    radioObservations[it]?.withoutTimestamp()
                }
                activeSubIds.forEach(radioObservations::remove)
                radioObservations.putAll(metrics)
                val after = activeSubIds.associateWith { radioObservations[it]?.withoutTimestamp() }
                RadioRefreshResult(metrics, before != after)
            }
        }
    }

    fun clearRadioDetails() {
        radioObservations.clear()
    }

    @Synchronized
    fun pause() {
        if (closed || paused) return
        paused = true
        detachCallbacks()
        observations.clear()
        radioObservations.clear()
    }

    @Synchronized
    fun resume() {
        if (!closed) paused = false
    }

    @Synchronized
    fun close() {
        closed = true
        detachCallbacks()
        observations.clear()
    }

    private fun detachCallbacks() {
        generation++
        callbacks.forEach { (subId, callback) ->
            runCatching {
                telephonyManager
                    .createForSubscriptionId(subId)
                    .unregisterTelephonyCallback(callback)
            }
        }
        callbacks.clear()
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
