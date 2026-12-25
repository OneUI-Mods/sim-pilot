package dev.simpilot

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppStateTest {
    @Test
    fun concurrentUpdatesNeverPublishAnOlderStateAfterANewerState() = runBlocking {
        val initial = AppState.current()
        try {
            AppState.update { it.copy(badSamples = 0) }
            withTimeout(5_000) {
                val midpoint = CompletableDeferred<Unit>()
                val observations =
                    async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                        AppState.snapshot
                            .map { it.badSamples }
                            .takeWhile {
                                if (it >= 2_000) midpoint.complete(Unit)
                                it < 4_000
                            }
                            .toList()
                    }
                repeat(2) { batch ->
                    coroutineScope {
                        repeat(4) {
                            launch(Dispatchers.Default) {
                                repeat(500) {
                                    AppState.update { it.copy(badSamples = it.badSamples + 1) }
                                }
                            }
                        }
                    }
                    if (batch == 0) midpoint.await()
                }
                assertEquals(4_000, AppState.current().badSamples)
                val values = observations.await()
                assertEquals(0, values.first())
                assertTrue(2_000 in values)
                assertTrue(values.zipWithNext().all { (before, after) -> before < after })
            }
        } finally {
            AppState.update { initial }
        }
    }
}
