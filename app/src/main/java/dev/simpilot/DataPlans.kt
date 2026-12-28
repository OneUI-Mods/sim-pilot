package dev.simpilot

import androidx.annotation.StringRes
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

enum class DataPlanType(@StringRes val labelRes: Int) {
    MONTHLY(R.string.plan_monthly),
    FIXED(R.string.plan_fixed),
    FLEXIBLE(R.string.plan_flexible),
}

data class DataAllowance(
    val id: Long,
    val name: String,
    val capacityBytes: Long,
    val startEpochDay: Long,
    val endEpochDay: Long,
)

data class SimPlanConfig(
    val subId: Int,
    val enabled: Boolean = false,
    val type: DataPlanType = DataPlanType.MONTHLY,
    val capacityBytes: Long = 20L * GB,
    val billingDay: Int = 1,
    val startEpochDay: Long = LocalDate.now().toEpochDay(),
    val endEpochDay: Long = LocalDate.now().plusMonths(1).minusDays(1).toEpochDay(),
    val allowances: List<DataAllowance> = emptyList(),
    val manualRemainingBytes: Long? = null,
)

data class DataPlanWindow(
    val startMillis: Long,
    val endMillis: Long,
    val capacityBytes: Long,
)

data class DataUsageState(
    val usedBytes: Long,
    val capacityBytes: Long,
    val remainingBytes: Long,
    val remainingRatio: Double,
    val manual: Boolean,
    val available: Boolean = true,
)

object DataPlanPolicy {
    fun window(plan: SimPlanConfig, today: LocalDate = LocalDate.now()): DataPlanWindow? {
        if (!plan.enabled) return null
        val zone = ZoneId.systemDefault()
        val (start, endExclusive, capacity) =
            when (plan.type) {
                DataPlanType.MONTHLY -> {
                    val currentMonth = YearMonth.from(today)
                    val thisStart =
                        currentMonth.atDay(
                            plan.billingDay.coerceIn(1, currentMonth.lengthOfMonth()),
                        )
                    val startDate =
                        if (today < thisStart) {
                            val previous = currentMonth.minusMonths(1)
                            previous.atDay(plan.billingDay.coerceIn(1, previous.lengthOfMonth()))
                        } else thisStart
                    val next =
                        YearMonth.from(startDate)
                            .plusMonths(1)
                            .atDay(
                                plan.billingDay.coerceIn(
                                    1,
                                    YearMonth.from(startDate).plusMonths(1).lengthOfMonth(),
                                ),
                            )
                    Triple(startDate, next, plan.capacityBytes)
                }
                DataPlanType.FIXED -> {
                    if (today.toEpochDay() !in plan.startEpochDay..plan.endEpochDay) return null
                    Triple(
                        LocalDate.ofEpochDay(plan.startEpochDay),
                        LocalDate.ofEpochDay(plan.endEpochDay).plusDays(1),
                        plan.capacityBytes,
                    )
                }
                DataPlanType.FLEXIBLE -> {
                    val active =
                        plan.allowances.filter {
                            today.toEpochDay() in it.startEpochDay..it.endEpochDay
                        }
                    if (active.isEmpty()) return null
                    Triple(
                        LocalDate.ofEpochDay(active.minOf { it.startEpochDay }),
                        LocalDate.ofEpochDay(active.maxOf { it.endEpochDay }).plusDays(1),
                        active.sumOf { it.capacityBytes },
                    )
                }
            }
        if (capacity <= 0 || !endExclusive.isAfter(start)) return null
        return DataPlanWindow(
            start.atStartOfDay(zone).toInstant().toEpochMilli(),
            endExclusive.atStartOfDay(zone).toInstant().toEpochMilli(),
            capacity,
        )
    }

    fun state(plan: SimPlanConfig, measuredBytes: Long?): DataUsageState? {
        val window = window(plan) ?: return null
        val manual = plan.manualRemainingBytes
        val used =
            when {
                manual != null -> (window.capacityBytes - manual).coerceIn(0, window.capacityBytes)
                measuredBytes != null -> measuredBytes.coerceAtLeast(0)
                else -> 0
            }
        val remaining =
            when {
                manual != null -> manual.coerceIn(0, window.capacityBytes)
                measuredBytes != null -> (window.capacityBytes - measuredBytes).coerceAtLeast(0)
                else -> window.capacityBytes
            }
        return DataUsageState(
            usedBytes = used,
            capacityBytes = window.capacityBytes,
            remainingBytes = remaining,
            remainingRatio = remaining.toDouble() / window.capacityBytes,
            manual = manual != null,
            available = manual != null || measuredBytes != null,
        )
    }

    fun candidateHasClearAdvantage(current: DataUsageState?, candidate: DataUsageState?): Boolean {
        if (current?.available != true || candidate?.available != true) return false
        if (candidate.remainingBytes - current.remainingBytes < CAPACITY_STEP_BYTES) return false
        if (candidate.capacityBytes <= 0 || current.capacityBytes <= 0) return false
        // バイト数の積は Long の上限を超えるため、多倍長整数で差を正確に比較する。
        val currentCapacity = current.capacityBytes.toBigInteger()
        val candidateCapacity = candidate.capacityBytes.toBigInteger()
        val difference =
            candidate.remainingBytes.toBigInteger() * currentCapacity -
                current.remainingBytes.toBigInteger() * candidateCapacity
        return difference * 100.toBigInteger() >=
            currentCapacity * candidateCapacity * 15.toBigInteger()
    }

    fun epochMillisToDay(epochMillis: Long): Long =
        Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
}

const val MB = 1_000_000L
const val GB = 1_000_000_000L
internal const val CAPACITY_STEP_BYTES = 500L * MB

internal fun capacitySteps(bytes: Long): Int =
    ((bytes + CAPACITY_STEP_BYTES / 2) / CAPACITY_STEP_BYTES).toInt()
