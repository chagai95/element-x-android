/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api

import io.element.android.features.cbmod.api.model.CbRemoveResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.IOException

/** Where one "remove from all Connect Bern groups" stands. Keyed by the person's user id. */
sealed interface CbRemovalState {
    val target: CbRemoveTarget
    val text: String

    data class Counting(override val target: CbRemoveTarget, val secondsLeft: Int) : CbRemovalState {
        override val text: String get() = CbTexts.countdown(target.name, secondsLeft)
    }

    data class Working(override val target: CbRemoveTarget) : CbRemovalState {
        override val text: String get() = CbTexts.working(target.name)
    }

    data class Done(override val target: CbRemoveTarget, override val text: String, val success: Boolean) : CbRemovalState

    data class Undone(override val target: CbRemoveTarget) : CbRemovalState {
        override val text: String get() = CbTexts.undone(target.name)
    }
}

/**
 * Fork (Matrix Chat): one removal at a time per person (no wait since 2026-12-13, see [CbUndoTimer]),
 * shared by every place that offers it (notification, alert card, long-press, member sheet) — so a
 * tap in two places, or two taps, still calls the server once.
 *
 * [start] with a `runner` hands the actual call to someone else when the countdown ends (the
 * notification path gives it to WorkManager, which survives the app being closed); without one the
 * call is made here.
 */
class CbRemovalEngine(
    private val scope: CoroutineScope,
    delayMs: Long = CbUndoTimer.DEFAULT_DELAY_MS,
    private val remover: suspend (CbRemoveTarget) -> CbRemoveResult,
    private val onForbidden: (Int) -> Unit = {},
    private val keepDoneMs: Long = 60_000L,
) {
    private val _states = MutableStateFlow<Map<String, CbRemovalState>>(emptyMap())
    val states: StateFlow<Map<String, CbRemovalState>> = _states.asStateFlow()

    /** Called on every change (the notification path shows it). */
    @Volatile
    var listener: ((CbRemovalState) -> Unit)? = null

    private val targets = HashMap<String, CbRemoveTarget>()

    private val timer = CbUndoTimer<String>(scope, delayMs) { key, left ->
        synchronized(targets) { targets[key] }?.let { set(CbRemovalState.Counting(it, left)) }
    }

    fun state(userId: String): CbRemovalState? = _states.value[userId]

    /** False = this person is already being removed (counting down or running): nothing new happens. */
    fun start(target: CbRemoveTarget, runner: (suspend (CbRemoveTarget) -> Unit)? = null): Boolean {
        val key = target.userId
        if (timer.isCounting(key) || timer.isRunning(key)) return false
        synchronized(targets) { targets[key] = target }
        return timer.start(key) {
            if (runner != null) {
                set(CbRemovalState.Working(target))
                runner(target)
            } else {
                perform(target)
            }
        }
    }

    /** True = stopped in time, nothing was sent. */
    fun undo(userId: String): Boolean {
        if (!timer.undo(userId)) return false
        val target = synchronized(targets) { targets[userId] } ?: return true
        set(CbRemovalState.Undone(target))
        Timber.tag("CbMod").i("CBMOD step=undo")
        return true
    }

    /** The server call itself (also run by the notification's worker). */
    suspend fun perform(target: CbRemoveTarget): CbRemovalState.Done {
        set(CbRemovalState.Working(target))
        val done = try {
            val r = remover(target)
            CbRemovalState.Done(target, CbTexts.result(r, target.name), CbTexts.isFullSuccess(r))
        } catch (e: CancellationException) {
            throw e
        } catch (e: CbModApi.HttpError) {
            if (e.isForbidden) onForbidden(e.code)
            CbRemovalState.Done(target, CbTexts.failed(target.name, if (e.isForbidden) "this account may not do that" else e.message), false)
        } catch (e: IOException) {
            CbRemovalState.Done(target, CbTexts.failed(target.name, e.message ?: "no connection"), false)
        }
        Timber.tag("CbMod").i("CBMOD step=removed success=%s", done.success)
        set(done)
        return done
    }

    fun dismiss(userId: String) {
        val s = _states.value[userId]
        if (s is CbRemovalState.Done || s is CbRemovalState.Undone) _states.update { it - userId }
    }

    private fun set(state: CbRemovalState) {
        _states.update { it + (state.target.userId to state) }
        runCatching { listener?.invoke(state) }
        if (state is CbRemovalState.Done || state is CbRemovalState.Undone) {
            scope.launch {
                delay(keepDoneMs)
                _states.update { if (it[state.target.userId] === state) it - state.target.userId else it }
            }
        }
    }
}

/** The app's one engine. */
object CbRemoval {
    val engine: CbRemovalEngine by lazy {
        CbRemovalEngine(
            scope = CbMod.scope,
            remover = { CbMod.api().remove(it) },
            onForbidden = { CbMod.onHttpCode(it) },
        )
    }
}
