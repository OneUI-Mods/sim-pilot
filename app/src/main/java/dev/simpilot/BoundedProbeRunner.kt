package dev.simpilot

import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

internal class ProbeTimeoutException(val timeoutMs: Long) :
    TimeoutException("Probe timed out after ${timeoutMs} ms")

/** 割り込みに応じない名前解決が残っても、監視側の待ち時間と同時実行数を制限する。 */
internal class BoundedProbeRunner {
    private val threadNumber = AtomicInteger()
    private val active = ConcurrentHashMap.newKeySet<FutureTask<*>>()
    private val executor =
        ThreadPoolExecutor(
            0,
            4,
            30L,
            TimeUnit.SECONDS,
            SynchronousQueue(),
            { task ->
                Thread(task, "SimPilotProbe-${threadNumber.incrementAndGet()}").apply {
                    isDaemon = true
                }
            },
        )

    fun <T> run(timeoutMs: Long, onTimeout: () -> Unit, block: () -> T): Result<T> {
        val future = FutureTask<T> { block() }
        active.add(future)
        return try {
            executor.execute(future)
            Result.success(future.get(timeoutMs, TimeUnit.MILLISECONDS))
        } catch (error: TimeoutException) {
            runCatching { onTimeout() }
            future.cancel(true)
            Result.failure(ProbeTimeoutException(timeoutMs))
        } catch (error: RejectedExecutionException) {
            Result.failure(error)
        } catch (error: ExecutionException) {
            Result.failure(error.cause ?: error)
        } catch (error: CancellationException) {
            Result.failure(error)
        } catch (error: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            Result.failure(error)
        } finally {
            active.remove(future)
        }
    }

    fun cancelActive() {
        active.forEach { it.cancel(true) }
    }

    fun shutdown() {
        executor.shutdownNow()
        cancelActive()
    }
}
