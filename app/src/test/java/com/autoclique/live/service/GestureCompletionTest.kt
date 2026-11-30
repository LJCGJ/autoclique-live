package com.autoclique.live.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureCompletionTest {
    @Test
    fun acceptanceWaitsForCompletion() = runBlocking {
        val callback = CompletableDeferred<(Boolean) -> Unit>()
        val result = async {
            awaitGestureCompletion(1000L) { complete ->
                callback.complete(complete)
                true
            }
        }
        val complete = callback.await()
        assertFalse(result.isCompleted)
        complete(true)
        assertTrue(result.await())
    }

    @Test
    fun rejectionCancellationAndMissingCallbackAreUnconfirmed() = runBlocking {
        assertFalse(awaitGestureCompletion(1000L) { false })
        assertFalse(awaitGestureCompletion(1000L) { complete ->
            complete(false)
            true
        })
        assertFalse(awaitGestureCompletion(20L) { true })
    }

    @Test
    fun stoppingDoesNotReleaseSessionUntilAcceptedGestureFinishes() = runBlocking {
        val lock = Mutex()
        val callback = CompletableDeferred<(Boolean) -> Unit>()
        val stopped = launch {
            lock.withLock {
                awaitGestureCompletion(1000L) { complete ->
                    callback.complete(complete)
                    true
                }
            }
        }
        val complete = callback.await()
        stopped.cancel()
        val restarted = async { lock.withLock { true } }
        yield()
        assertFalse(restarted.isCompleted)

        complete(true)
        assertTrue(restarted.await())
    }
}
