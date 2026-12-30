package dev.simpilot

/** 端末に書き込む前に元の値を確定し、復元を確認するまで記録を残す。呼び出し元で直列化する。 */
internal class PowerSavingMasks(
    private val load: () -> Map<Int, Long>,
    private val save: (Map<Int, Long>) -> Boolean,
    private val read: (Int) -> Long,
    private val write: (Int, Long) -> Long,
    private val allowsSwitch: (restrict: Boolean) -> Boolean,
    private val elapsed: () -> Long,
) {
    enum class Change {
        APPLIED,
        UNCHANGED,
        EXTERNAL,
        RESTORED,
        DEFERRED,
        COOLDOWN,
    }

    private val appliedAt = mutableMapOf<Int, Long>()
    private val confirmed = mutableSetOf<Int>()
    val restrictedSubIds: Set<Int>
        get() = confirmed.toSet()

    fun bypassCooldown() = appliedAt.clear()

    fun remainingMs(subId: Int): Long =
        PowerSavingPolicy.restoreDelayMs(elapsed(), appliedAt[subId], false)

    fun sync(subId: Int, restrict: Boolean, bypass: Boolean = false): Change {
        val saved = load()
        val original = saved[subId]
        if (!restrict && original == null) return Change.UNCHANGED
        if (!allowsSwitch(restrict)) return Change.DEFERRED
        if (!restrict) {
            if (PowerSavingPolicy.restoreDelayMs(elapsed(), appliedAt[subId], bypass) > 0)
                return Change.COOLDOWN
            val restoreMask = checkNotNull(original)
            val current = read(subId)
            check(restoreMask != 0L && current != 0L) { "invalid_mask" }
            // 完全一致なら中断後の再書き込みは不要。NR が許可済みでも他のビットが違えば保存値を渡す。
            if (current != restoreMask) {
                if (!allowsSwitch(false)) return Change.DEFERRED
                val actual = write(subId, restoreMask)
                check(PowerSavingPolicy.matchesReadback(restoreMask, actual)) { "restore_mismatch" }
            }
            confirmed.remove(subId)
            appliedAt.remove(subId)
            check(save(saved - subId)) { "restore_commit_failed" }
            return Change.RESTORED
        }

        val current = read(subId)
        check(current != 0L) { "invalid_mask" }
        if (!PowerSavingPolicy.isNrAllowed(current)) {
            if (original == null) return Change.EXTERNAL
            confirmed.add(subId)
            return Change.UNCHANGED
        }
        confirmed.remove(subId)
        val restricted = PowerSavingPolicy.maskWithoutNr(original ?: current)
        check(restricted != 0L) { "invalid_mask" }
        if (!allowsSwitch(restrict)) return Change.DEFERRED
        if (original == null) {
            check(save(saved + (subId to current))) { "backup_commit_failed" }
        }
        // 保存中の着信や設定変更も見逃さない。保留分は次回、元の記録から再開する。
        if (!allowsSwitch(restrict)) return Change.DEFERRED
        val actual = write(subId, restricted)
        check(PowerSavingPolicy.matchesReadback(restricted, actual)) { "apply_mismatch" }
        confirmed.add(subId)
        appliedAt[subId] = elapsed()
        return Change.APPLIED
    }
}
