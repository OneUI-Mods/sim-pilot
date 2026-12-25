package dev.simpilot

import android.annotation.SuppressLint
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkSpecifier
import android.net.TelephonyNetworkSpecifier
import android.net.TransportInfo
import android.os.Build
import android.os.ext.SdkExtensions
import java.util.concurrent.ConcurrentHashMap

internal fun NetworkCapabilities.belongsTo(subId: Int): Boolean =
    hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
        (networkSpecifier as? TelephonyNetworkSpecifier)?.subscriptionId == subId

/** 推定帯域幅の変動を除外し、経路や電波強度、接続確認状態などの変化を検出する。 */
internal class NetworkCapabilityEvents {
    private data class State(
        val capabilities: Set<Int>,
        val transports: Long,
        val signal: Int,
        val specifier: NetworkSpecifier?,
        val owner: Int,
        val subscriptions: Set<Int>,
        val transportInfo: TransportInfo?,
        val enterprises: Set<Int>,
    )

    private val last = ConcurrentHashMap<Network, State>()

    // Lintが拡張機能の版番号にもSDKの定数を要求するため、拡張バージョン12との比較を許可する。
    @SuppressLint("WrongConstant")
    fun changed(network: Network, capabilities: NetworkCapabilities): Boolean {
        // 古い端末で未対応の通信方式を照会しないよう、OSごとに上限を決める。
        val lastTransport =
            when {
                Build.VERSION.SDK_INT >= 35 -> NetworkCapabilities.TRANSPORT_SATELLITE
                Build.VERSION.SDK_INT >= 34 -> NetworkCapabilities.TRANSPORT_THREAD
                else -> NetworkCapabilities.TRANSPORT_USB
            }
        var transports = 0L
        for (transport in 0..lastTransport) {
            if (capabilities.hasTransport(transport)) transports = transports or (1L shl transport)
        }
        val state =
            State(
                capabilities.capabilities.toSet(),
                transports,
                capabilities.signalStrength,
                capabilities.networkSpecifier,
                capabilities.ownerUid,
                // Android 15以降は標準APIを使い、Android 14でのみ拡張バージョンを確認する。
                if (
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                            SdkExtensions.getExtensionVersion(
                                Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                            ) >= 12)
                )
                    capabilities.subscriptionIds.toSet()
                else emptySet(),
                capabilities.transportInfo,
                if (Build.VERSION.SDK_INT >= 33) capabilities.enterpriseIds.toSet() else emptySet(),
            )
        return last.put(network, state) != state
    }

    fun lost(network: Network) {
        last.remove(network)
    }
}
