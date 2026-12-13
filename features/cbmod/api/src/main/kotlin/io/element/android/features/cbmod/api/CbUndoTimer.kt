/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Fork (Matrix Chat): the optional "Undo" window in front of every destructive Connect Bern action.
 * Since 2026-12-13 (his request: "remove the wait 5 seconds") the app uses NO window
 * ([DEFAULT_DELAY_MS] = 0): the action runs at once. The double-tap guard below still applies.
 *
 * - [start] begins a countdown for a key (the person); a second [start] for the same key while it
 *   counts down or runs is ignored (double tap = one call).
 * - [undo] during the countdown cancels it; the action is never called. After the countdown it is
 *   too late ([undo] returns false).
 * - When the countdown ends the action runs exactly once.
 *
 * [onTick] gets the whole seconds left (5, 4, … 1) for the "Removing X in N s" text.
 */
class CbUndoTimer<K : Any>(
    private val scope: CoroutineScope,
    private val delayMs: Long = DEFAULT_DELAY_MS,
    private val onTick: (K, Int) -> Unit = { _, _ -> },
) {
    private val lock = Any()
    private val pending = HashMap<K, Job>()
    private val running = HashSet<K>()

    /** False = already counting down or running for this key; nothing new started. */
    fun start(key: K, action: suspend (K) -> Unit): Boolean {
        val job: Job
        synchronized(lock) {
            if (key in pending || key in running) return false
            job = scope.launch(start = CoroutineStart.LAZY) {
                var left = delayMs
                while (left > 0) {
                    onTick(key, ((left + 999) / 1000).toInt())
                    val step = minOf(left, 1000L)
                    delay(step)
                    left -= step
                }
                synchronized(lock) {
                    if (pending[key] !== coroutineContext[Job]) return@launch
                    pending.remove(key)
                    running += key
                }
                try {
                    action(key)
                } finally {
                    synchronized(lock) { running -= key }
                }
            }
            pending[key] = job
        }
        job.start()
        return true
    }

    /** True = cancelled in time, the action will not run. */
    fun undo(key: K): Boolean {
        val job = synchronized(lock) { pending.remove(key) } ?: return false
        job.cancel()
        return true
    }

    fun isCounting(key: K): Boolean = synchronized(lock) { key in pending }

    fun isRunning(key: K): Boolean = synchronized(lock) { key in running }

    companion object {
        const val DEFAULT_DELAY_MS = 0L
    }
}
