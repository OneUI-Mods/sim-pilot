package dev.simpilot

import java.net.UnknownHostException
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundedProbeRunnerTest {
    private val runner = BoundedProbeRunner()

    @After
    fun tearDown() {
        runner.shutdown()
    }

    @Test
    fun completedTaskReturnsValueOnDaemonThread() {
        val result =
            runner.run(2_000L, onTimeout = { error("予期しない時間切れ") }) {
                val thread = Thread.currentThread()
                assertTrue(thread.name.startsWith("SimPilotProbe-"))
                assertTrue(thread.isDaemon)
                42L
            }
        assertEquals(42L, result.getOrThrow())
    }

    @Test
    fun dnsFailurePreservesTheOriginalException() {
        val failure = UnknownHostException()
        val result = runner.run<Long>(2_000L, onTimeout = {}) { throw failure }
        assertSame(failure, result.exceptionOrNull())
    }

    @Test(timeout = 5_000L)
    fun timeoutReturnsEvenWhenDnsIgnoresInterruptionAndCleanupFails() {
        val release = CountDownLatch(1)
        val interrupted = CountDownLatch(1)
        val timeouts = AtomicInteger()
        try {
            val start = System.nanoTime()
            val result =
                runner.run(
                    200L,
                    onTimeout = {
                        timeouts.incrementAndGet()
                        error("切断にも失敗")
                    },
                ) {
                    // 割り込みだけでは終了しない名前解決を再現する。
                    while (release.count > 0) {
                        try {
                            release.await()
                        } catch (_: InterruptedException) {
                            interrupted.countDown()
                        }
                    }
                }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
            assertTrue(result.exceptionOrNull() is TimeoutException)
            assertEquals(200L, (result.exceptionOrNull() as ProbeTimeoutException).timeoutMs)
            assertTrue("経過時間 ${elapsedMs}ms", elapsedMs in 150L..1_500L)
            assertEquals(1, timeouts.get())
            assertTrue(interrupted.await(1, TimeUnit.SECONDS))
        } finally {
            release.countDown()
        }
    }

    @Test(timeout = 6_000L)
    fun saturatedPoolRejectsFifthTaskWithoutWaitingAndCanBeCancelled() {
        val callers = Executors.newFixedThreadPool(4)
        val started = CountDownLatch(4)
        val release = CountDownLatch(1)
        try {
            val running =
                List(4) {
                    callers.submit<Result<Unit>> {
                        runner.run(10_000L, onTimeout = {}) {
                            started.countDown()
                            release.await()
                        }
                    }
                }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            val start = System.nanoTime()
            val result = runner.run(10_000L, onTimeout = {}) { 1 }
            assertTrue(result.exceptionOrNull() is RejectedExecutionException)
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 1_000L)
            runner.cancelActive()
            running.forEach {
                assertTrue(it.get(1, TimeUnit.SECONDS).exceptionOrNull() is CancellationException)
            }
        } finally {
            release.countDown()
            callers.shutdownNow()
        }
    }

    @Test
    fun shutdownRejectsNewTasks() {
        runner.shutdown()
        val result = runner.run(1_000L, onTimeout = {}) { 1 }
        assertTrue(result.exceptionOrNull() is RejectedExecutionException)
    }
}
