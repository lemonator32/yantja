package com.yantja.app.feature.entry

import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Debounced, serialised saving of the latest value (docs/ARCHITECTURE.md, "Saving entries").
 *
 * Runs on [scope], which must outlive the screen, so a pending save completes even after the user leaves.
 * Only the newest value is written, writes never overlap, and a write that has started is never cancelled.
 */
class Autosaver<T : Any>(
    private val scope: CoroutineScope,
    private val debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS,
    private val save: suspend (T) -> Unit,
) {
    private val pending = AtomicReference<T?>(null)
    private val mutex = Mutex()
    private var debounceJob: Job? = null

    /** Records [value] as the latest and writes it once edits pause for [debounceMillis]. */
    fun schedule(value: T) {
        pending.set(value)
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(debounceMillis)
            writePending()
        }
    }

    /** Writes any pending value now, then runs [then] in the same serialised order. */
    fun flush(then: (suspend () -> Unit)? = null): Job {
        debounceJob?.cancel()
        return scope.launch {
            writePending()
            if (then != null) mutex.withLock { withContext(NonCancellable) { then() } }
        }
    }

    private suspend fun writePending() = mutex.withLock {
        val value = pending.getAndSet(null) ?: return@withLock
        withContext(NonCancellable) { save(value) }
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MILLIS = 500L
    }
}
