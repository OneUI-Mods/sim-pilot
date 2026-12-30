package dev.simpilot

import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.telecom.TelecomManager
import android.telephony.AccessNetworkConstants
import android.telephony.CellIdentity
import android.telephony.CellIdentityGsm
import android.telephony.CellIdentityLte
import android.telephony.CellIdentityNr
import android.telephony.CellIdentityWcdma
import android.telephony.CellInfo
import android.telephony.NetworkRegistrationInfo
import android.telephony.ServiceState
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.annotation.Keep
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import org.json.JSONObject
import rikka.shizuku.SystemServiceHelper

internal const val USAGE_SUMMARY_MISSING = "usage_summary_missing"

private class MissingUsageSummary : IllegalStateException("Mobile usage summary not found")

class ShellUserService : IShellService.Stub {
    private var serviceContext: Context? = null

    constructor()

    @Keep
    constructor(context: Context) {
        serviceContext = context
    }

    override fun describeBackend(): String = resolution().toJson().toString()

    override fun setDefault(role: String, subId: Int): String {
        require(subId >= -1) { "Invalid subscription" }
        val normalizedRole = role.lowercase()
        val backend = resolution()
        val transactionCode =
            backend.transactions[normalizedRole]
                ?: return "ERROR:unsupported_role:$normalizedRole:${backend.id}"
        val switchResult =
            runCommand(
                "/system/bin/service",
                "call",
                "isub",
                transactionCode.toString(),
                "i32",
                subId.toString(),
            )
        return if (switchResult.startsWith("OK:") && switchResult.contains("Parcel")) {
            "OK:${backend.id}:transaction=$transactionCode"
        } else {
            "ERROR:${backend.id}:transaction=$transactionCode:$switchResult"
        }
    }

    @Suppress("DEPRECATION", "MissingPermission")
    override fun mobileUsage(subId: Int, startTime: Long, endTime: Long): String = runCatching {
        require(subId >= 0 && startTime >= 0 && endTime >= startTime)
        val shellContext = shellContext()
        val apiBytes = runCatching {
            val telephony =
                shellContext
                    .getSystemService(TelephonyManager::class.java)
                    .createForSubscriptionId(subId)
            val subscriberId = checkNotNull(telephony.subscriberId)
            val stats =
                shellContext
                    .getSystemService(NetworkStatsManager::class.java)
                    .querySummaryForDevice(
                        ConnectivityManager.TYPE_MOBILE,
                        subscriberId,
                        startTime,
                        endTime,
                    )
            stats.rxBytes + stats.txBytes
        }
            .getOrNull()
        val totalBytes = apiBytes ?: usageFromNetstatsDump(subId, startTime, endTime)
        JSONObject()
            .apply {
                put("subId", subId)
                put("totalBytes", totalBytes)
                put("startTime", startTime)
                put("endTime", endTime)
                put("source", if (apiBytes != null) "network_stats_api" else "netstats_shell")
            }
            .toString()
    }
        .getOrElse { error ->
            JSONObject()
                .apply {
                    put("subId", subId)
                    if (error is MissingUsageSummary) put("errorCode", USAGE_SUMMARY_MISSING)
                    put("error", error.javaClass.simpleName + ": " + error.message.orEmpty())
                }
                .toString()
        }

    private fun shellContext(): Context {
        val context = checkNotNull(serviceContext) { "UserService context unavailable" }
        return runCatching {
                context.createPackageContext("com.android.shell", Context.CONTEXT_IGNORE_SECURITY)
            }
            .getOrDefault(context)
    }

    // app_process では電話サービスの初期化が済んでいないため、Binder を直接使う。
    private fun phoneBinder(): PowerSavingBinder =
        powerSavingBinder(
            SystemServiceHelper.getSystemService("phone"),
            "com.android.internal.telephony.ITelephony\$Stub",
        )

    override fun servingCells(subIds: IntArray): String = runCatching {
        require(subIds.all { it >= 0 })
        val phone = phoneBinder()
        val subscriptions by lazy {
            runCatching {
                powerSavingBinder(SystemServiceHelper.getSystemService("isub"), ISUB_STUB)
            }
                .getOrNull()
        }
        val cells = JSONObject()
        // モデムに更新を要求せず、電話サービスが保持している最新の登録状態だけを読む。
        for (id in subIds) {
            val key =
                phone
                    .serviceStateForSubscriber(id) { subId ->
                        subscriptions?.slotIndex(subId) ?: SubscriptionManager.getSlotIndex(subId)
                    }
                    ?.servingCellKey() ?: continue
            cells.put(id.toString(), key)
        }
        JSONObject().put("ok", true).put("cells", cells).toString()
    }
        .getOrElse { error ->
            JSONObject()
                .put("ok", false)
                .put("error", error.javaClass.simpleName + ": " + error.message.orEmpty())
                .toString()
        }

    @Suppress("DEPRECATION")
    private fun ServiceState.servingCellKey(): String? {
        val registrations = networkRegistrationInfoList
        fun keyFor(domain: Int): String? = registrations.firstNotNullOfOrNull { info ->
            if (
                info.transportType == AccessNetworkConstants.TRANSPORT_TYPE_WWAN &&
                    info.domain and domain != 0 &&
                    info.isRegistered
            )
                info.cellIdentity?.servingCellKey()
            else null
        }
        return keyFor(NetworkRegistrationInfo.DOMAIN_PS)
            ?: keyFor(NetworkRegistrationInfo.DOMAIN_CS)
    }

    private fun CellIdentity.servingCellKey(): String? =
        when (this) {
            is CellIdentityLte ->
                if (
                    ci != CellInfo.UNAVAILABLE &&
                        pci != CellInfo.UNAVAILABLE &&
                        tac != CellInfo.UNAVAILABLE
                )
                    "LTE:$ci:$pci:$tac"
                else null
            is CellIdentityNr ->
                if (
                    nci != CellInfo.UNAVAILABLE_LONG &&
                        pci != CellInfo.UNAVAILABLE &&
                        tac != CellInfo.UNAVAILABLE
                )
                    "NR:$nci:$pci:$tac"
                else null
            is CellIdentityWcdma ->
                if (
                    cid != CellInfo.UNAVAILABLE &&
                        psc != CellInfo.UNAVAILABLE &&
                        lac != CellInfo.UNAVAILABLE
                )
                    "WCDMA:$cid:$psc:$lac"
                else null
            is CellIdentityGsm ->
                if (cid != CellInfo.UNAVAILABLE && lac != CellInfo.UNAVAILABLE) "GSM:$cid:$lac"
                else null
            else -> null
        }

    override fun getAllowedNetworkTypes(subId: Int, reason: Int): String =
        networkTypes(subId, reason, null)

    override fun setAllowedNetworkTypes(
        subId: Int,
        reason: Int,
        allowedNetworkTypes: Long,
    ): String = networkTypes(subId, reason, allowedNetworkTypes)

    private fun networkTypes(subId: Int, reason: Int, requested: Long?): String {
        val response = JSONObject().put("subId", subId).put("reason", reason)
        runCatching {
            require(subId >= 0 && reason == PowerSavingPolicy.ALLOWED_NETWORK_TYPES_REASON_POWER)
            require(requested != 0L)
            val actual = phoneBinder().networkTypes(subId, requested, ::isInCall)
            response.put("bitmask", actual)
            check(PowerSavingPolicy.matchesReadback(requested, actual)) { "mask_mismatch" }
            response.put("ok", true)
        }
            .onFailure { error ->
                response
                    .put("ok", false)
                    .put("error", error.javaClass.simpleName + ": " + error.message.orEmpty())
            }
        return response.toString()
    }

    @Suppress("MissingPermission")
    private fun isInCall(): Boolean =
        runCatching {
            powerSavingBinder(
                    SystemServiceHelper.getSystemService("telecom"),
                    "com.android.internal.telecom.ITelecomService\$Stub",
                )
                .isInCall()
        }
            .getOrNull()
            ?: runCatching { shellContext().getSystemService(TelecomManager::class.java)?.isInCall }
                .getOrNull()
            ?: error("call_state_unavailable")

    private fun powerSavingBinder(binder: IBinder?, stub: String): PowerSavingBinder {
        val factory = Class.forName(stub).getMethod("asInterface", IBinder::class.java)
        val proxy = checkNotNull(factory.invoke(null, checkNotNull(binder) { stub }))
        // 非公開のプロキシ実装ではなく、戻り値の AIDL インターフェースからメソッドを取得する。
        return PowerSavingBinder(factory.returnType, proxy, Process.myUid())
    }

    private fun usageFromNetstatsDump(subId: Int, startTime: Long, endTime: Long): Long {
        val output = runRawCommand("/system/bin/dumpsys", "netstats", "--full")
        return NetstatsDumpParser.parseMobileUsageBytes(output, subId, startTime, endTime)
            ?: throw MissingUsageSummary()
    }

    private fun resolution(): BackendResolution {
        val runtime =
            SwitchBackendResolver.roles
                .mapNotNull { (role, method) ->
                    dynamicTransaction(method)?.let { role to it }
                }
                .toMap()
        return SwitchBackendResolver.resolve(isPrimarySamsung(), runtime)
    }

    @Suppress("DEPRECATION")
    private fun dynamicTransaction(methodName: String): Int? {
        val code = runCatching {
            SystemServiceHelper.getTransactionCode(ISUB_STUB, methodName)
        }
            .getOrNull()
        if (code != null && code > 0) return code

        // TRANSACTION_* フィールドを読めない場合は、AIDLが生成したメソッド名から逆引きする。
        return runCatching {
            val transactionName =
                Class.forName(ISUB_STUB)
                    .getMethod("getDefaultTransactionName", Int::class.javaPrimitiveType)
            (IBinder.FIRST_CALL_TRANSACTION..MAX_TRANSACTION_SCAN).firstOrNull { candidate ->
                transactionName.invoke(null, candidate) == methodName
            }
        }
            .getOrNull()
    }

    private fun isPrimarySamsung(): Boolean =
        Build.MANUFACTURER.equals("samsung", ignoreCase = true) &&
            Build.MODEL.equals("SM-S948Q", ignoreCase = true) &&
            Build.VERSION.SDK_INT == 36

    private fun runCommand(vararg command: String): String {
        return runCatching { "OK:${runRawCommand(*command)}" }
            .getOrElse { "ERROR:${it.message.orEmpty()}" }
    }

    private fun runRawCommand(vararg command: String): String {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val response = CommandOutput.collect(process, 20_000, 8_388_608)
        check(response.code == 0) { "Command failed: ${response.code}" }
        return response.text.trim()
    }

    override fun destroy() {
        System.exit(0)
    }

    companion object {
        private const val ISUB_STUB = "com.android.internal.telephony.ISub\$Stub"
        private const val MAX_TRANSACTION_SCAN = 256
    }
}

/** 端末によって異なる呼び出し元パッケージ名と機能 ID の有無を吸収する。 */
internal class PowerSavingBinder(
    private val contract: Class<*>,
    private val proxy: Any,
    private val uid: Int,
) {
    fun slotIndex(subId: Int): Int? {
        val getter =
            try {
                contract.getMethod("getSlotIndex", Int::class.java)
            } catch (_: NoSuchMethodException) {
                return null
            }
        return invoke(getter, subId) as Int
    }

    fun serviceStateForSubscriber(subId: Int, resolveSlot: (Int) -> Int): ServiceState? {
        val slotGetter =
            try {
                find(
                    "getServiceStateForSlot",
                    2 downTo 0,
                    Int::class.java,
                    Boolean::class.java,
                    Boolean::class.java,
                )
            } catch (_: NoSuchMethodException) {
                null
            }
        // スロット版がない端末のみ契約別の API を使う。
        if (slotGetter != null) {
            val slot = resolveSlot(subId)
            if (slot < 0) return null
            return invoke(slotGetter, slot, false, false) as ServiceState?
        }

        val name = "getServiceStateForSubscriber"
        val getter =
            try {
                find(name, 2 downTo 1, Int::class.java, Boolean::class.java, Boolean::class.java)
            } catch (_: NoSuchMethodException) {
                find(name, 2 downTo 0, Int::class.java)
            }
        // 位置情報の取得を辞退する引数がある場合、詳細・概略ともに辞退しない。
        val state =
            if (getter.parameterCount >= 4) invoke(getter, subId, false, false)
            else invoke(getter, subId)
        return state as ServiceState?
    }

    fun networkTypes(subId: Int, requested: Long?, isInCall: () -> Boolean): Long {
        val reason = PowerSavingPolicy.ALLOWED_NETWORK_TYPES_REASON_POWER
        // 読み戻し用のメソッドを解決できない端末では書き込みを始めない。
        val getter =
            find("getAllowedNetworkTypesForReason", 2 downTo 0, Int::class.java, Int::class.java)
        if (requested != null) {
            require(requested != 0L)
            val setter =
                find(
                    "setAllowedNetworkTypesForReason",
                    0..2,
                    Int::class.java,
                    Int::class.java,
                    Long::class.java,
                )
            val result =
                invoke(setter, subId, reason, requested) {
                    // 接続待ちやパッケージ名の再試行中に着信することがある。
                    check(!isInCall()) { "in_call" }
                }
            check(result != false) { "set_rejected" }
        }
        return invoke(getter, subId, reason) as Long
    }

    fun isInCall(): Boolean = invoke(find("isInCall", 2 downTo 0)) as Boolean

    private fun find(name: String, stringCounts: IntProgression, vararg prefix: Class<*>): Method {
        for (count in stringCounts) {
            try {
                return contract.getMethod(name, *prefix, *Array(count) { String::class.java })
            } catch (_: NoSuchMethodException) {
                // 末尾の文字列引数の数だけを変えて次の候補を探す。
            }
        }
        throw NoSuchMethodException("${contract.name}.$name")
    }

    private fun invoke(method: Method, vararg values: Any, beforeCall: () -> Unit = {}): Any? {
        val args = arrayOfNulls<Any>(method.parameterCount)
        values.copyInto(args)
        val hasPackage = args.size > values.size
        val packages =
            if (hasPackage && uid == 0) listOf("com.android.shell", "android", null)
            else listOf("com.android.shell")
        val candidates = packages.iterator()
        while (true) {
            val callingPackage = candidates.next()
            // 機能 ID がある場合は null のまま渡す。
            if (hasPackage) args[values.size] = callingPackage
            beforeCall()
            try {
                return method.invoke(proxy, *args)
            } catch (error: InvocationTargetException) {
                val cause = error.targetException
                if (cause !is SecurityException || !candidates.hasNext()) throw cause
            }
        }
    }
}

private fun BackendResolution.toJson(): JSONObject =
    JSONObject().apply {
        put("id", id)
        put("manufacturer", Build.MANUFACTURER)
        put("model", Build.MODEL)
        put("sdk", Build.VERSION.SDK_INT)
        put("primaryDevice", primaryDevice)
        put("transactions", JSONObject(transactions))
        put("runtimeTransactions", JSONObject(runtimeTransactions))
    }
