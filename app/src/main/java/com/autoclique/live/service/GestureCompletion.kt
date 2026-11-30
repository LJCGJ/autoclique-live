package com.autoclique.live.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun awaitGestureCompletion(
    timeoutMs: Long,
    dispatch: ((Boolean) -> Unit) -> Boolean
): Boolean {
    currentCoroutineContext().ensureActive()
    val result = CompletableDeferred<Boolean>()
    if (!dispatch { result.complete(it) }) return false

    // Parar o bot não cancela um gesto que o Android já aceitou. Mantenha a
    // sessão anterior ocupada até o resultado para um reinício não sobrepor o gesto.
    return withContext(NonCancellable) {
        withTimeoutOrNull(timeoutMs) { result.await() } ?: false
    }
}
