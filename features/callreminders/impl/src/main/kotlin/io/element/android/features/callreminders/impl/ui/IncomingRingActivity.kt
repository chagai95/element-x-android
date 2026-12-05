/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.Theme
import io.element.android.features.callreminders.impl.incoming.IncomingRing
import io.element.android.features.callreminders.impl.incoming.IncomingRinger
import io.element.android.features.callreminders.impl.ring.AlarmRingService
import timber.log.Timber

/**
 * The incoming-call screen for a "ring like a call": over the lock screen, screen on, one swipe
 * (or one button) to open the link or the bridged app, one button to dismiss. It closes itself
 * when the ring ends for any other reason — the 40-second timeout, the notification's Dismiss.
 *
 * On a locked phone "Open …" does not end the ring: this screen stays up, silent, showing "Unlock
 * to open …", until the phone is unlocked (then it opens and closes) or the unlock is cancelled
 * (then it rings on). See [io.element.android.features.callreminders.impl.incoming.IncomingRingUnlock].
 */
class IncomingRingActivity : AppCompatActivity() {
    private var ring: IncomingRing? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()

        val opened = IncomingRing.readFrom(intent) ?: run {
            Timber.w("Call screen opened without a ring; closing")
            finish()
            return
        }
        ring = opened
        // From the notification's "Open call" / "Open <App>" button: do it straight away.
        if (intent?.getBooleanExtra(EXTRA_PERFORM_PRIMARY, false) == true) {
            IncomingRinger.performPrimary(this, opened) { finish() }
            // From the "Missed" notification: the ring is over, there is no call screen to show.
            if (intent?.getBooleanExtra(EXTRA_WITHOUT_SCREEN, false) == true) return
        }

        setContent {
            // Always the dark palette, like the system's own incoming-call screen: it is read
            // half-awake, often in the dark, and the green/red buttons carry on dark best.
            ElementTheme(theme = Theme.Dark, lightStatusBar = false) {
                val state by IncomingRinger.state.collectAsState()
                LaunchedEffect(state) {
                    if (state is IncomingRinger.State.Ended && (state as IncomingRinger.State.Ended).ringId == opened.id) finish()
                }
                // An early ring (started from the push alone) is filled in when its message is
                // fetched: always show the latest version of this ring.
                val shown = (state as? IncomingRinger.State.Ringing)?.ring?.takeIf { it.id == opened.id } ?: opened
                LaunchedEffect(shown) { ring = shown }
                val unlockWait by IncomingRinger.unlockWait.collectAsState()
                val waiting = unlockWait?.takeIf { it.ringId == opened.id }
                IncomingRingScreen(
                    title = IncomingRinger.title(this, shown),
                    subtitle = IncomingRinger.subtitle(this, shown),
                    ring = shown,
                    primaryLabel = IncomingRinger.primaryLabel(this, shown),
                    unlockLabel = waiting?.let { IncomingRinger.unlockLabel(this, shown, it) },
                    onPrimary = { IncomingRinger.performPrimary(this, shown) { finish() } },
                    onDismiss = {
                        IncomingRinger.dismiss(this, shown)
                        finish()
                    },
                    onOpenChat = { IncomingRinger.openChat(this, shown) { finish() } },
                )
            }
        }
    }

    /** A volume key silences the ring and keeps the screen, as on any incoming call. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            AlarmRingService.stopIncoming(this)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_ALLOW_LOCK_WHILE_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )
    }

    companion object {
        private const val EXTRA_PERFORM_PRIMARY = "perform_primary"
        private const val EXTRA_WITHOUT_SCREEN = "without_screen"

        fun intent(context: Context, ring: IncomingRing, performPrimary: Boolean = false, withoutScreen: Boolean = false): Intent =
            ring.writeTo(Intent(context, IncomingRingActivity::class.java)).apply {
                if (performPrimary) putExtra(EXTRA_PERFORM_PRIMARY, true)
                if (withoutScreen) putExtra(EXTRA_WITHOUT_SCREEN, true)
                // Distinct per ring and per action, so the PendingIntents never overwrite each other.
                val what = when {
                    withoutScreen -> "open-missed"
                    performPrimary -> "open"
                    else -> "show"
                }
                data = Uri.parse("matrixchat://incoming-ring/${Uri.encode(ring.id)}/$what")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
            }
    }
}
