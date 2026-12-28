package dev.simpilot

import android.content.Context
import android.telephony.SubscriptionManager

data class PendingSwitch(
    val targetSubId: Int,
    val origin: String,
    val requestedAt: Long,
)

/** 既定SIM変更の検出結果を表すイベント。 */
data class DefaultSimChange(
    val role: SimRole,
    val fromSubId: Int?,
    val toSubId: Int,
    val actor: String,
) {
    val isManualSwitch: Boolean
        get() =
            isExternalValidSwitch ||
                (actor == "app/ui_manual" && toSubId > 0 && fromSubId != toSubId)

    /** SIM Pilot以外（ユーザー手動操作やOS側切替）による有効な変更かどうか。 */
    val isExternalValidSwitch: Boolean
        get() =
            !actor.startsWith("app/") &&
                actor != "baseline" &&
                fromSubId != null &&
                fromSubId > 0 &&
                toSubId > 0 &&
                fromSubId != toSubId
}

class SwitchAudit(private val context: Context) {
    private val prefs = AppPreferences(context)

    fun observe(trigger: String, lines: List<SimLine> = emptyList()): List<DefaultSimChange> =
        synchronized(lock) {
            val detected = mutableListOf<DefaultSimChange>()
            SimRole.entries.forEach { role ->
                val current = currentDefault(role)
                val previous = prefs.observedDefault(role)
                val pending = prefs.pendingSwitch(role)
                when {
                    previous == null -> {
                        DiagnosticLog.info(
                            context,
                            "default_baseline",
                            context.getString(R.string.log_baseline),
                            changeFields(role, null, current, "baseline", trigger, lines),
                        )
                    }
                    previous != current -> {
                        val actor = classifyActor(current, pending, System.currentTimeMillis())
                        val change = DefaultSimChange(role, previous, current, actor)
                        detected += change
                        if (
                            role == SimRole.DATA &&
                                change.isManualSwitch &&
                                (actor == "app/ui_manual" ||
                                    prefs.pendingTransaction()?.candidateSubId != current)
                        ) {
                            prefs.recordManualSwitch(System.currentTimeMillis())
                        }
                        DiagnosticLog.info(
                            context,
                            "default_changed",
                            if (actor.startsWith("app/")) context.getString(R.string.log_app_switch)
                            else context.getString(R.string.log_external_switch),
                            changeFields(role, previous, current, actor, trigger, lines),
                        )
                    }
                }
                prefs.setObservedDefault(role, current)
                if (
                    pending != null &&
                        (current == pending.targetSubId ||
                            isExpired(pending, System.currentTimeMillis()))
                ) {
                    prefs.clearPendingSwitch(role)
                }
            }
            detected
        }

    fun begin(role: SimRole, targetSubId: Int, origin: String, lines: List<SimLine> = emptyList()) {
        val from = currentDefault(role)
        prefs.setPendingSwitch(role, PendingSwitch(targetSubId, origin, System.currentTimeMillis()))
        DiagnosticLog.info(
            context,
            "switch_requested",
            context.getString(R.string.log_switch_requested),
            changeFields(role, from, targetSubId, "app/$origin", "request", lines),
        )
    }

    fun result(role: SimRole, targetSubId: Int, origin: String, result: Result<Unit>) {
        if (result.isFailure) prefs.clearPendingSwitch(role)
        if (result.isSuccess && role == SimRole.DATA && origin == "ui_manual") {
            prefs.recordManualSwitch(System.currentTimeMillis())
        }
        val fields =
            mutableMapOf<String, Any?>(
                "role" to role.name.lowercase(),
                "targetSubId" to targetSubId,
                "origin" to "app/$origin",
                "success" to result.isSuccess,
            )
        result.exceptionOrNull()?.message?.let { fields["errorMessage"] = it }
        if (result.isSuccess) {
            DiagnosticLog.info(
                context,
                "switch_result",
                context.getString(R.string.log_switch_success),
                fields,
            )
        } else {
            DiagnosticLog.error(
                context,
                "switch_result",
                context.getString(R.string.log_switch_failed),
                fields,
                result.exceptionOrNull(),
            )
        }
    }

    private fun changeFields(
        role: SimRole,
        from: Int?,
        to: Int,
        actor: String,
        trigger: String,
        lines: List<SimLine>,
    ): Map<String, Any?> =
        mapOf(
            "role" to role.name.lowercase(),
            "fromSubId" to from,
            "fromName" to from?.let { lineName(it, lines) },
            "toSubId" to to,
            "toName" to lineName(to, lines),
            "actor" to actor,
            "trigger" to trigger,
        )

    private fun lineName(subId: Int, lines: List<SimLine>): String =
        lines.firstOrNull { it.subId == subId }?.title ?: "unknown"

    companion object {
        private const val PENDING_WINDOW_MS = 60_000L
        private val lock = Any()
        internal val commandLock = Any()

        internal fun classifyActor(currentSubId: Int, pending: PendingSwitch?, now: Long): String =
            if (
                pending != null && pending.targetSubId == currentSubId && !isExpired(pending, now)
            ) {
                "app/${pending.origin}"
            } else {
                "external_user_or_system"
            }

        private fun isExpired(pending: PendingSwitch, now: Long): Boolean =
            now - pending.requestedAt !in 0..PENDING_WINDOW_MS

        fun currentDefault(role: SimRole): Int =
            when (role) {
                SimRole.DATA -> SubscriptionManager.getDefaultDataSubscriptionId()
                SimRole.VOICE -> SubscriptionManager.getDefaultVoiceSubscriptionId()
                SimRole.SMS -> SubscriptionManager.getDefaultSmsSubscriptionId()
            }
    }
}
