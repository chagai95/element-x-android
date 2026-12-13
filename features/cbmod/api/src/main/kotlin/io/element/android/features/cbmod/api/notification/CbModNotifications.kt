/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api.notification

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.element.android.features.cbmod.api.CbMod
import io.element.android.features.cbmod.api.CbRemoval
import io.element.android.features.cbmod.api.CbRemovalState
import io.element.android.features.cbmod.api.CbRemoveTarget
import io.element.android.features.cbmod.api.CbTexts
import io.element.android.features.cbmod.api.model.CbAlert
import io.element.android.libraries.designsystem.utils.CommonDrawables
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.Collections
import kotlin.math.absoluteValue

/**
 * Fork (Matrix Chat): the spam-alert notification's button and what follows it.
 *
 * 1. The alert message's notification gets **"Delete from all CB groups + remove user"** ([alertAction]).
 *    It is a destructive action, so Android must unlock the phone before the tap is delivered
 *    (`setAuthenticationRequired`, Android 12+): from the lock screen the PIN / fingerprint comes
 *    first, the countdown only after.
 * 2. Since 2026-12-13 there is no wait and no Undo: the tap goes straight on (a 5-second Undo
 *    existed before; [CbUndoTimer.DEFAULT_DELAY_MS] is 0 now).
 * 3. The call goes to WorkManager ([CbRemoveWorker], unique per person, so a second tap
 *    cannot send it twice), which survives the app being closed, and the same notification then
 *    shows the result ("Removed from 4 of 5 groups, message deleted, same message deleted in 2 other
 *    groups" or what failed). The server deletes those copies (same text, the person's last 2 messages
 *    per group) by itself.
 */
object CbModNotifications {
    const val ACTION_REMOVE = "website.chagai.matrixchat.CBMOD_REMOVE"
    const val ACTION_UNDO = "website.chagai.matrixchat.CBMOD_UNDO"
    private const val CHANNEL_ID = "chagai_cbmod_v1"
    private const val TAG = "chagai-cbmod"
    private const val EX_USER = "user_id"
    private const val EX_NAME = "name"
    private const val EX_EVENT = "event_id"
    private const val EX_ROOM = "room_id"

    /** People whose removal was started from a notification: only those get the status notification. */
    private val fromNotification: MutableSet<String> = Collections.synchronizedSet(HashSet())

    fun alertAction(context: Context, alert: CbAlert): NotificationCompat.Action {
        val intent = Intent(context, CbModActionReceiver::class.java)
            .setAction(ACTION_REMOVE)
            .putExtras(targetExtras(CbRemoveTarget(alert.sender, alert.senderName, alert.eventId, alert.roomId)))
        val pi = PendingIntent.getBroadcast(
            context,
            ("remove" + alert.sender + alert.eventId).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Action.Builder(0, CbTexts.REMOVE_LABEL, pi)
            .setAuthenticationRequired(true)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_DELETE)
            .setShowsUserInterface(false)
            .build()
    }

    /** Hooks the engine's changes to this notification (idempotent). */
    fun install(context: Context) {
        val app = context.applicationContext
        CbRemoval.engine.listener = { state -> if (state.target.userId in fromNotification) show(app, state) }
    }

    internal fun onRemoveTapped(context: Context, target: CbRemoveTarget) {
        CbMod.init(context)
        install(context)
        fromNotification += target.userId
        val started = CbRemoval.engine.start(target) { t -> enqueue(context, t) }
        Timber.tag("CbMod").i("CBMOD step=notification-tap started=%s", started)
        if (!started) CbRemoval.engine.state(target.userId)?.let { show(context, it) }
    }

    internal fun onUndoTapped(context: Context, userId: String) {
        install(context)
        if (!CbRemoval.engine.undo(userId)) {
            CbRemoval.engine.state(userId)?.let { show(context, it) }
        }
    }

    private fun enqueue(context: Context, t: CbRemoveTarget) {
        val data = Data.Builder()
            .putString(EX_USER, t.userId)
            .putString(EX_NAME, t.displayName)
            .putString(EX_EVENT, t.eventId)
            .putString(EX_ROOM, t.roomId)
            .build()
        val request = OneTimeWorkRequestBuilder<CbRemoveWorker>().setInputData(data).addTag(TAG).build()
        WorkManager.getInstance(context).enqueueUniqueWork("chagai-cbmod-remove-" + t.userId, ExistingWorkPolicy.KEEP, request)
    }

    @SuppressLint("MissingPermission")
    fun show(context: Context, state: CbRemovalState) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        ensureChannel(context)
        val id = state.target.userId.hashCode().absoluteValue
        val b = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(CommonDrawables.ic_notification)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentTitle(state.text)
        when (state) {
            is CbRemovalState.Counting -> {
                b.setContentText("From all Connect Bern groups, and the message is deleted.")
                    .setOngoing(true)
                    .setProgress(5, 5 - state.secondsLeft, false)
                    .addAction(0, CbTexts.UNDO, undoIntent(context, state.target.userId))
            }
            is CbRemovalState.Working -> b.setOngoing(true).setProgress(0, 0, true)
            is CbRemovalState.Done -> b.setContentTitle(if (state.success) "Connect Bern: done" else "Connect Bern: not everything worked")
                .setContentText(state.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(state.text))
                .setAutoCancel(true)
                .also { fromNotification -= state.target.userId }
            is CbRemovalState.Undone -> b.setAutoCancel(true).setTimeoutAfter(15_000L).also { fromNotification -= state.target.userId }
        }
        runCatching { nm.notify(TAG, id, b.build()) }
    }

    private fun undoIntent(context: Context, userId: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        ("undo$userId").hashCode(),
        Intent(context, CbModActionReceiver::class.java).setAction(ACTION_UNDO).putExtra(EX_USER, userId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val ch = NotificationChannel(CHANNEL_ID, "Connect Bern moderation", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Progress and result of “Delete from all CB groups + remove user”"
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(ch)
    }

    internal fun targetExtras(t: CbRemoveTarget) = android.os.Bundle().apply {
        putString(EX_USER, t.userId)
        putString(EX_NAME, t.displayName)
        putString(EX_EVENT, t.eventId)
        putString(EX_ROOM, t.roomId)
    }

    internal fun targetFrom(intent: Intent): CbRemoveTarget? {
        val user = intent.getStringExtra(EX_USER) ?: return null
        return CbRemoveTarget(user, intent.getStringExtra(EX_NAME), intent.getStringExtra(EX_EVENT), intent.getStringExtra(EX_ROOM))
    }

    internal fun targetFrom(data: Data): CbRemoveTarget? {
        val user = data.getString(EX_USER) ?: return null
        return CbRemoveTarget(user, data.getString(EX_NAME), data.getString(EX_EVENT), data.getString(EX_ROOM))
    }

    internal fun userIdFrom(intent: Intent): String? = intent.getStringExtra(EX_USER)
}

/** Receives the notification's two buttons. Not exported. */
class CbModActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            CbModNotifications.ACTION_REMOVE -> {
                val target = CbModNotifications.targetFrom(intent) ?: return
                CbModNotifications.onRemoveTapped(context, target)
                // Keep the app alive until the removal has been handed on (no countdown since 2026-12-13); the call itself is WorkManager's.
                val pending = goAsync()
                CbMod.scope.launch {
                    try {
                        withTimeoutOrNull(8_000L) {
                            CbRemoval.engine.states.first { it[target.userId] !is CbRemovalState.Counting }
                        }
                    } finally {
                        pending.finish()
                    }
                }
            }
            CbModNotifications.ACTION_UNDO -> {
                val user = CbModNotifications.userIdFrom(intent) ?: return
                CbModNotifications.onUndoTapped(context, user)
            }
        }
    }
}

/** Makes the server call after the countdown; started by [CbModNotifications], never directly. */
class CbRemoveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val target = CbModNotifications.targetFrom(inputData) ?: return Result.success()
        CbMod.init(applicationContext)
        CbModNotifications.install(applicationContext)
        val done = CbRemoval.engine.perform(target)
        // In a process WorkManager had to start, the listener may not know this person: show it anyway.
        CbModNotifications.show(applicationContext, done)
        return Result.success()
    }
}
