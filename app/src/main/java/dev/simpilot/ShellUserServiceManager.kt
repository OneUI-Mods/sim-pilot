package dev.simpilot

import android.content.ComponentName
import android.content.ServiceConnection
import android.os.IBinder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import rikka.shizuku.Shizuku

object ShellUserServiceManager {
    private const val BIND_TIMEOUT_MS = 12_000L
    private val deadListenerRegistered = AtomicBoolean(false)
    private val deadListener = Shizuku.OnBinderDeadListener { reset(unbind = false) }

    private val args by lazy {
        Shizuku.UserServiceArgs(
                ComponentName(BuildConfig.APPLICATION_ID, ShellUserService::class.java.name),
            )
            .processNameSuffix("sim_shell")
            .tag("sim-pilot-shell-v10")
            .version(10)
            .daemon(false)
            .debuggable(BuildConfig.DEBUG)
    }

    private val connector =
        UserServiceConnector<IShellService, ServiceConnection>(
            timeoutMs = BIND_TIMEOUT_MS,
            isAlive = { service ->
                runCatching { service.asBinder().isBinderAlive }.getOrDefault(false)
            },
            createConnection = { onConnected, onDisconnected ->
                object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        onConnected(binder?.let { IShellService.Stub.asInterface(it) })
                    }

                    override fun onNullBinding(name: ComponentName?) = onConnected(null)

                    override fun onServiceDisconnected(name: ComponentName?) = onDisconnected()

                    override fun onBindingDied(name: ComponentName?) = onDisconnected()
                }
            },
            bind = { connection ->
                if (deadListenerRegistered.compareAndSet(false, true)) {
                    runCatching { Shizuku.addBinderDeadListener(deadListener) }
                        .onFailure { deadListenerRegistered.set(false) }
                }
                Shizuku.bindUserService(args, connection)
            },
            unbind = { connection, removeService ->
                if (runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
                    Shizuku.unbindUserService(args, connection, removeService)
                }
            },
        )

    fun requireService(): IShellService = connector.requireService()

    fun reset(unbind: Boolean = false) {
        connector.reset(unbindExisting = unbind, removeService = unbind)
    }
}

internal class UserServiceConnectionException(val reason: Reason) :
    IllegalStateException(reason.description) {
    enum class Reason(val description: String) {
        CONNECTION_FAILED("Could not connect to Shizuku UserService"),
        TIMEOUT("Timed out starting Shizuku UserService"),
    }
}

/** 同じ接続試行の待機者だけで結果を共有し、過去の世代から届いた通知を無視する。 */
internal class UserServiceConnector<T : Any, C : Any>(
    private val timeoutMs: Long,
    private val isAlive: (T) -> Boolean,
    private val createConnection: (onConnected: (T?) -> Unit, onDisconnected: () -> Unit) -> C,
    private val bind: (C) -> Unit,
    private val unbind: (connection: C, removeService: Boolean) -> Unit,
) {
    private class PendingBind<C : Any>(val generation: Long, val connection: C) {
        val latch = CountDownLatch(1)
        var waiters = 0
        var cleaningUp = false
    }

    private val lock = Any()
    private var generation = 0L
    private var service: T? = null
    private var connectedGeneration = 0L
    private var connectedConnection: C? = null
    private var pendingBind: PendingBind<C>? = null

    fun requireService(): T {
        val shouldBind: Boolean
        val pending =
            synchronized(lock) {
                val cached = liveServiceLocked()
                if (cached != null) return cached
                shouldBind = pendingBind == null
                val current = pendingBind ?: createPendingBindLocked()
                current.waiters++
                current
            }

        var interrupted = false
        val completed =
            try {
                if (shouldBind) bindPending(pending)
                pending.latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                interrupted = true
                throw error
            } finally {
                synchronized(lock) { pending.waiters-- }
                if (interrupted) {
                    abortPending(
                        pending,
                        unbindOnAbort = true,
                        removeService = true,
                        onlyIfNoWaiters = true,
                    )
                }
            }

        if (!completed) {
            val cached = synchronized(lock) { liveServiceLocked() }
            if (cached != null) return cached
            abortPending(pending, unbindOnAbort = true, removeService = true)
        }
        // タイムアウトの再確認から中止までの間に接続が完了した場合も結果を受け取る。
        return synchronized(lock) {
            val resolved =
                if (connectedGeneration == pending.generation) liveServiceLocked() else null
            resolved
                ?: throw UserServiceConnectionException(
                    if (completed) UserServiceConnectionException.Reason.CONNECTION_FAILED
                    else UserServiceConnectionException.Reason.TIMEOUT,
                )
        }
    }

    fun reset(unbindExisting: Boolean = false, removeService: Boolean = false) {
        val oldPending: PendingBind<C>?
        val oldConnection: C?
        synchronized(lock) {
            oldPending = pendingBind
            oldConnection = connectedConnection ?: oldPending?.connection
            clearServiceLocked()
            pendingBind = null
            generation++
        }
        oldPending?.latch?.countDown()
        if (unbindExisting && oldConnection != null) {
            unbindConnection(oldConnection, removeService)
        }
    }

    private fun liveServiceLocked(): T? {
        val cached = service ?: return null
        if (runCatching { isAlive(cached) }.getOrDefault(false)) return cached
        clearServiceLocked()
        return null
    }

    private fun clearServiceLocked() {
        service = null
        connectedGeneration = 0L
        connectedConnection = null
    }

    private fun createPendingBindLocked(): PendingBind<C> {
        val attemptGeneration = ++generation
        val connection =
            createConnection(
                { resolved -> onConnected(attemptGeneration, resolved) },
                { onDisconnected(attemptGeneration) },
            )
        return PendingBind(attemptGeneration, connection).also { pendingBind = it }
    }

    private fun bindPending(pending: PendingBind<C>) {
        // 同期コールバックやメインスレッドの通知を妨げないよう、接続と解除の通信はロック外で行う。
        try {
            bind(pending.connection)
        } catch (error: Throwable) {
            abortPending(pending, unbindOnAbort = true, removeService = false)
            throw error
        }
    }

    private fun abortPending(
        target: PendingBind<C>,
        unbindOnAbort: Boolean,
        removeService: Boolean,
        onlyIfNoWaiters: Boolean = false,
    ) {
        synchronized(lock) {
            if (pendingBind !== target || target.cleaningUp) return
            if (onlyIfNoWaiters && target.waiters != 0) return
            // 解除が終わるまで次の接続試行を開始させない。
            target.cleaningUp = true
        }
        if (unbindOnAbort) unbindConnection(target.connection, removeService)
        synchronized(lock) {
            if (pendingBind === target) {
                pendingBind = null
                generation++
            }
        }
        target.latch.countDown()
    }

    private fun unbindConnection(connection: C, removeService: Boolean) {
        // クライアント側の接続キャッシュを解放してから、必要に応じてサーバー側のプロセスを破棄する。
        runCatching { unbind(connection, false) }
        if (removeService) runCatching { unbind(connection, true) }
    }

    private fun onConnected(attemptGeneration: Long, resolved: T?) {
        val current =
            synchronized(lock) {
                val pending = pendingBind ?: return
                if (pending.generation != attemptGeneration || pending.cleaningUp) return
                if (resolved != null && runCatching { isAlive(resolved) }.getOrDefault(false)) {
                    service = resolved
                    connectedGeneration = attemptGeneration
                    connectedConnection = pending.connection
                } else {
                    clearServiceLocked()
                    generation++
                }
                pendingBind = null
                pending
            }
        current.latch.countDown()
    }

    private fun onDisconnected(attemptGeneration: Long) {
        val pending =
            synchronized(lock) {
                val current = pendingBind
                if (
                    attemptGeneration != connectedGeneration &&
                        attemptGeneration != current?.generation
                ) {
                    return
                }
                if (current?.cleaningUp == true) return
                clearServiceLocked()
                pendingBind = null
                generation++
                current
            }
        pending?.latch?.countDown()
    }
}
