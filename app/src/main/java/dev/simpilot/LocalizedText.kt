package dev.simpilot

import android.content.Context
import androidx.annotation.StringRes

internal fun SwitchBackendInfo.formatLabel(context: Context): String =
    context.getString(
        if (id == "unsupported") R.string.backend_unsupported else R.string.backend_isub,
        manufacturer,
    )

internal fun FollowerResult.formatStatus(context: Context): String =
    if (failedRoles.isEmpty()) ""
    else
        " · " +
            context.getString(
                R.string.follower_failure,
                failedRoles.joinToString { context.getString(it.labelRes) },
            )

internal class LocalizedAppException(@StringRes val messageRes: Int, vararg val args: Any) :
    IllegalStateException("SIM Pilot error $messageRes")

/** 失敗時の値はそのまま保持し、画面や診断ログに出すときに表示言語を適用する。 */
internal fun Throwable.formatMessage(context: Context): String? =
    when (this) {
        is UserServiceConnectionException ->
            context.getString(
                when (reason) {
                    UserServiceConnectionException.Reason.CONNECTION_FAILED ->
                        R.string.error_user_service
                    UserServiceConnectionException.Reason.TIMEOUT ->
                        R.string.error_user_service_timeout
                },
            )
        is ProbeTimeoutException -> context.getString(R.string.error_probe_timeout, timeoutMs)
        is LocalizedAppException ->
            context.getString(
                messageRes,
                *args
                    .map { if (it is SimRole) context.getString(it.labelRes) else it }
                    .toTypedArray(),
            )
        else -> null
    }

internal fun QualityReason.format(context: Context): String =
    when (this) {
        is RadioReason -> format(context)
        QualityReason.OutOfService -> context.getString(R.string.reason_out_of_service)
        QualityReason.Unvalidated -> context.getString(R.string.reason_unvalidated)
        is QualityReason.SignalDbm -> context.getString(R.string.reason_signal_dbm, dbm)
        is QualityReason.SignalLevel -> context.getString(R.string.signal_level, level)
        is QualityReason.Rsrq -> context.getString(R.string.reason_rsrq, db)
        is QualityReason.Sinr -> context.getString(R.string.reason_sinr, db)
        QualityReason.RadioConfiguration -> context.getString(R.string.reason_radio_configuration)
        is QualityReason.Latency -> context.getString(R.string.reason_latency, ms)
        is QualityReason.Speed -> context.getString(R.string.reason_speed, kbps)
        QualityReason.ConnectivityProbeFailed ->
            context.getString(R.string.reason_connectivity_failed)
        QualityReason.LatencyProbeFailed -> context.getString(R.string.reason_latency_failed)
        QualityReason.SpeedProbeFailed -> context.getString(R.string.reason_speed_failed)
    }

internal fun RadioReason.format(context: Context): String =
    when (this) {
        RadioReason.NoPrimaryCell -> context.getString(R.string.reason_no_primary)
        is RadioReason.Technology -> context.getString(R.string.reason_technology, name)
        is RadioReason.Bandwidth -> context.getString(R.string.reason_bandwidth, khz / 1000.0)
        is RadioReason.Cqi -> context.getString(R.string.reason_cqi, value)
        is RadioReason.ServingCellChanges -> context.getString(R.string.reason_cell_changes, count)
    }
