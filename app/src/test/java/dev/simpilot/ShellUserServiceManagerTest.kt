package dev.simpilot

import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class ShellUserServiceManagerTest {
    private class FakeService(var alive: Boolean = true)

    private class FakeConnection(
        val onConnected: (FakeService?) -> Unit,
        val onDisconnected: () -> Unit,
    )

    private val service = FakeService()
    private val bindings = CopyOnWriteArrayList<FakeConnection>()
    private val unbindings = CopyOnWriteArrayList<Pair<FakeConnection, Boolean>>()

    private fun createConnector(
        timeoutMs: Long = 30_000L,
        onUnbind: (FakeConnection, Boolean) -> Unit = { _, _ -> },
        onBind: (FakeConnection) -> Unit,
    ) =
        UserServiceConnector<FakeService, FakeConnection>(
            timeoutMs = timeoutMs,
            isAlive = { it.alive },
            createConnection = ::FakeConnection,
            bind = { connection ->
                bindings.add(connection)
                onBind(connection)
            },
            unbind = { connection, removeService ->
                unbindings.add(connection to removeService)
                onUnbind(connection, removeService)
            },
        )

    @Test
    fun bindFailureReleasesClientConnectionAndAllowsRetry() {
        val failure = IllegalArgumentException("バインド失敗")
        val connector = createConnector { connection ->
            if (bindings.size == 1) throw failure
            connection.onConnected(service)
        }

        val thrown =
            assertThrows(IllegalArgumentException::class.java) { connector.requireService() }
        assertSame(failure, thrown)
        assertEquals(listOf(bindings.single() to false), unbindings)
        assertSame(service, connector.requireService())
        assertEquals(2, bindings.size)
    }

    @Test
    fun bindFailureAlsoWakesTheCallerThatJoinedTheAttempt() {
        val releaseBind = CountDownLatch(1)
        val failure = IllegalArgumentException("バインド失敗")
        val connector = createConnector {
            check(releaseBind.await(15, TimeUnit.SECONDS))
            throw failure
        }

        withWaitingThread(connector::requireService) { _, first ->
            withWaitingThread(connector::requireService) { _, second ->
                releaseBind.countDown()
                assertSame(failure, first.awaitFailure())
                assertEquals(
                    UserServiceConnectionException.Reason.CONNECTION_FAILED,
                    (second.awaitFailure() as UserServiceConnectionException).reason,
                )
            }
        }
        assertEquals(listOf(bindings.single() to false), unbindings)
    }

    @Test
    fun timeoutReleasesClientThenRemovesServiceAndAllowsRetry() {
        val connector =
            createConnector(
                timeoutMs = 0,
                onUnbind = { connection, removeService ->
                    if (!removeService) {
                        connection.onConnected(FakeService())
                        connection.onDisconnected()
                        error("クライアント側の解除に失敗")
                    }
                },
            ) { connection ->
                if (bindings.size > 1) connection.onConnected(service)
            }

        val thrown =
            assertThrows(UserServiceConnectionException::class.java) { connector.requireService() }
        assertEquals(UserServiceConnectionException.Reason.TIMEOUT, thrown.reason)
        val first = bindings.single()
        assertEquals(listOf(first to false, first to true), unbindings)
        assertSame(service, connector.requireService())
        assertEquals(2, bindings.size)
    }

    @Test
    fun binderDeathWakesWaitingCallerWithoutUnbindingAndAllowsRetry() {
        val connector = createConnector { connection ->
            if (bindings.size > 1) connection.onConnected(service)
        }

        withWaitingThread(connector::requireService) { _, result ->
            connector.reset(unbindExisting = false)
            val failure = result.awaitFailure()
            assertEquals(
                UserServiceConnectionException.Reason.CONNECTION_FAILED,
                (failure as UserServiceConnectionException).reason,
            )
        }
        assertTrue(unbindings.isEmpty())
        assertSame(service, connector.requireService())
        assertEquals(2, bindings.size)
    }

    @Test
    fun lateCallbacksCannotReplaceOrDisconnectTheNewGeneration() {
        val connector =
            createConnector(timeoutMs = 0) { connection ->
                if (bindings.size == 2) {
                    bindings.first().onConnected(FakeService())
                    bindings.first().onDisconnected()
                    connection.onConnected(service)
                }
            }

        assertThrows(UserServiceConnectionException::class.java) { connector.requireService() }
        val expired = bindings.single()
        assertSame(service, connector.requireService())
        expired.onConnected(FakeService())
        assertSame(service, connector.requireService())
        expired.onDisconnected()
        assertSame(service, connector.requireService())
        assertEquals(2, bindings.size)
    }

    @Test
    fun disconnectClearsBothPendingAndEstablishedConnections() {
        val connector =
            createConnector(timeoutMs = 0) { connection ->
                if (bindings.size == 1) connection.onDisconnected()
                else connection.onConnected(service)
            }

        val thrown =
            assertThrows(UserServiceConnectionException::class.java) { connector.requireService() }
        assertEquals(UserServiceConnectionException.Reason.CONNECTION_FAILED, thrown.reason)
        assertSame(service, connector.requireService())
        bindings.last().onDisconnected()
        assertSame(service, connector.requireService())
        assertEquals(3, bindings.size)
    }

    @Test
    fun deadCachedServiceIsReplacedOnNextRequest() {
        val first = FakeService()
        val connector = createConnector { connection ->
            connection.onConnected(if (bindings.size == 1) first else service)
        }

        assertSame(first, connector.requireService())
        first.alive = false
        assertSame(service, connector.requireService())
        assertEquals(2, bindings.size)
    }

    @Test
    fun concurrentCallersShareOneBindAndReceiveTheSameService() {
        val connector = createConnector {}

        withWaitingThread(connector::requireService) { _, first ->
            withWaitingThread(connector::requireService) { _, second ->
                bindings.single().onConnected(service)
                assertSame(service, first.get(5, TimeUnit.SECONDS))
                assertSame(service, second.get(5, TimeUnit.SECONDS))
            }
        }
        assertEquals(1, bindings.size)
    }

    @Test
    fun nullBindingFailsImmediatelyAndAllowsRetry() {
        val connector =
            createConnector(timeoutMs = 0) { connection ->
                connection.onConnected(if (bindings.size == 1) null else service)
            }

        val thrown =
            assertThrows(UserServiceConnectionException::class.java) { connector.requireService() }
        assertEquals(UserServiceConnectionException.Reason.CONNECTION_FAILED, thrown.reason)
        assertSame(service, connector.requireService())
        assertEquals(2, bindings.size)
    }

    @Test
    fun interruptingLastWaiterRestoresInterruptFlagAndAllowsRetry() {
        val connector = createConnector { connection ->
            if (bindings.size > 1) connection.onConnected(service)
        }

        withWaitingThread(
            {
                assertThrows(InterruptedException::class.java) { connector.requireService() }
                Thread.currentThread().isInterrupted
            },
        ) { thread, interrupted ->
            thread.interrupt()
            assertTrue(interrupted.get(5, TimeUnit.SECONDS))
        }
        val first = bindings.single()
        assertEquals(listOf(first to false, first to true), unbindings)
        assertSame(service, connector.requireService())
        assertEquals(2, bindings.size)
    }

    @Test
    fun interruptingOneWaiterKeepsTheOtherWaiterConnected() {
        val connector = createConnector {}

        withWaitingThread(connector::requireService) { _, first ->
            withWaitingThread(connector::requireService) { thread, second ->
                thread.interrupt()
                assertTrue(second.awaitFailure() is InterruptedException)
                assertTrue(unbindings.isEmpty())
                bindings.single().onConnected(service)
                assertSame(service, first.get(5, TimeUnit.SECONDS))
            }
        }
    }

    @Test
    fun explicitResetUnbindsTheConnectedServiceAndAllowsRetry() {
        val connector = createConnector { it.onConnected(service) }
        assertSame(service, connector.requireService())
        val first = bindings.single()

        connector.reset(unbindExisting = true, removeService = true)
        assertEquals(listOf(first to false, first to true), unbindings)
        assertSame(service, connector.requireService())
        assertEquals(2, bindings.size)
    }

    @Test
    fun manifestQueriesBothShizukuPackages() {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val manifest = factory.newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val queries = manifest.getElementsByTagName("queries")
        assertEquals(1, queries.length)
        assertSame(manifest.documentElement, queries.item(0).parentNode)
        val packages = (queries.item(0) as Element).getElementsByTagName("package")
        val names =
            (0 until packages.length).map { index ->
                val entry = packages.item(index) as Element
                entry.getAttributeNS("http://schemas.android.com/apk/res/android", "name")
            }
        assertTrue("af.shizuku.plus.api" in names)
        assertTrue("moe.shizuku.privileged.api" in names)
    }

    private fun FutureTask<*>.awaitFailure(): Throwable {
        val thrown = assertThrows(ExecutionException::class.java) { get(5, TimeUnit.SECONDS) }
        return checkNotNull(thrown.cause)
    }

    private fun <T> withWaitingThread(action: () -> T, verify: (Thread, FutureTask<T>) -> Unit) {
        val result = FutureTask<T> { action() }
        val thread = Thread(result).apply { isDaemon = true }
        thread.start()
        try {
            // 呼び出し側が実際にラッチの待機に入ってから、接続や割り込みを発生させる。
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (
                thread.isAlive &&
                    thread.state != Thread.State.TIMED_WAITING &&
                    System.nanoTime() < deadline
            ) {
                Thread.sleep(1)
            }
            assertEquals(Thread.State.TIMED_WAITING, thread.state)
            verify(thread, result)
        } finally {
            result.cancel(true)
            thread.join(5_000)
        }
    }
}
