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
import androidx.compose.runtime.mutableStateOf
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.Theme
import io.element.android.features.callreminders.impl.incoming.IncomingRing
import io.element.android.features.callreminders.impl.incoming.IncomingRingScreenRules
import io.element.android.features.callreminders.impl.incoming.IncomingRinger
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

    /** The ring this screen was last opened for; replaced by [onNewIntent] (the activity is singleTask). */
    private val openedRing = mutableStateOf<IncomingRing?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()

        val opened = IncomingRing.readFrom(intent) ?: run {
            Timber.w("Call screen opened without a ring; closing")
            finish()
            return
        }
        ring = opened
        openedRing.value = opened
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
                // chagai.34: whatever ring ended, this screen closes. It used to close only for the
                // ring it was opened for — so when another ring had replaced that one, the screen
                // stayed up for good, and its Dismiss dismissed a ring that no longer existed.
                LaunchedEffect(state) {
                    if (state is IncomingRinger.State.Ended) finish()
                }
                // Always show, and act on, the ring that is going NOW: an early ring is filled in
                // when its message is fetched, a follow-up is folded in, a new ring replaces it.
                val shown = IncomingRingScreenRules.shown(
                    going = (state as? IncomingRinger.State.Ringing)?.ring,
                    opened = openedRing.value ?: opened,
                )
                LaunchedEffect(shown) { ring = shown }
                val unlockWait by IncomingRinger.unlockWait.collectAsState()
                val waiting = unlockWait?.takeIf { it.ringId == shown.id }
                IncomingRingScreen(
                    title = IncomingRinger.title(this, shown),
                    subtitle = IncomingRingScreenRules.subtitle(IncomingRinger.subtitle(this, shown), shown.detail),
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

    /**
     * The activity is `singleTask`: while the call screen is up, a tap on the ring notification
     * arrives *here*, not in [onCreate]. Without this the notification's "Open call" button did
     * nothing as long as the call screen was showing (chagai.33 and older).
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val asked = IncomingRing.readFrom(intent) ?: return
        // The ring may have been filled in or folded since that notification was built.
        val latest = (IncomingRinger.state.value as? IncomingRinger.State.Ringing)?.ring ?: asked
        openedRing.value = latest
        ring = latest
        if (intent.getBooleanExtra(EXTRA_PERFORM_PRIMARY, false)) {
            IncomingRinger.performPrimary(this, latest) { finish() }
        }
    }

    /**
     * A volume key silences the ring and keeps the screen, as on any incoming call. Only the noise
     * stops: the notification, the buttons and the 40-second limit stay (chagai.33 and older
     * stopped the whole service here, and the time limit with it — the screen then never closed).
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            IncomingRinger.silence(this)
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
