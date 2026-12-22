/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.call.impl.utils

import android.annotation.SuppressLint
import android.content.Context
import android.os.PowerManager
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.getSystemService
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.appconfig.ElementCallConfig
import io.element.android.features.call.api.CallData
import io.element.android.features.call.api.CurrentCall
import io.element.android.features.call.api.RingingCallTracker
import io.element.android.features.call.impl.notifications.CallNotificationData
import io.element.android.features.call.impl.notifications.RingingCallNotificationCreator
import io.element.android.features.transcribetranslate.api.calllink.LinkCall
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrixmedia.api.ImageLoaderHolder
import io.element.android.libraries.push.api.notifications.ForegroundServiceType
import io.element.android.libraries.push.api.notifications.NotificationIdProvider
import io.element.android.libraries.push.api.notifications.OnMissedCallNotificationHandler
import io.element.android.services.appnavstate.api.AppForegroundStateService
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import kotlin.math.min

/**
 * Manages the active call state.
 */
interface ActiveCallManager {
    /**
     * The active call state flow, which will be updated when the active call changes.
     */
    val activeCall: StateFlow<ActiveCall?>

    /**
     * Registers an incoming call if there isn't an existing active call and posts a [CallState.Ringing] notification.
     * @param notificationData The data for the incoming call notification.
     */
    suspend fun registerIncomingCall(notificationData: CallNotificationData)

    /**
     * Called to hang up the active call. It will hang up the call and remove any existing UI and the active call.
     * @param callData The data about the call.
     * @param notificationData The data for the incoming call notification.
     */
    suspend fun hangUpCall(
        callData: CallData,
        notificationData: CallNotificationData? = null,
    )

    /**
     * Called after the user joined a call. It will remove any existing UI and set the call state as [CallState.InCall].
     *
     * @param callData The data about the call.
     */
    suspend fun joinedCall(callData: CallData)

    /**
     * Fork (room call link): Answer opened the chat's call link (or the chat, for a classic call) instead of
     * Element Call — stop ringing without declining and without a "missed call".
     */
    suspend fun stopRingingAnsweredOutside(callData: CallData) {}
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<ActiveCallManager>())
@ContributesBinding(AppScope::class, binding = binding<RingingCallTracker>())
class DefaultActiveCallManager(
    @ApplicationContext context: Context,
    @AppCoroutineScope
    private val coroutineScope: CoroutineScope,
    private val onMissedCallNotificationHandler: OnMissedCallNotificationHandler,
    private val ringingCallNotificationCreator: RingingCallNotificationCreator,
    private val notificationManagerCompat: NotificationManagerCompat,
    private val matrixClientProvider: MatrixClientProvider,
    private val defaultCurrentCallService: DefaultCurrentCallService,
    private val appForegroundStateService: AppForegroundStateService,
    private val imageLoaderHolder: ImageLoaderHolder,
    private val systemClock: SystemClock,
) : ActiveCallManager, RingingCallTracker {
    /**
     * The two [RingingCallTracker] entry points are the existing methods under the names a caller
     * outside this module can reach. Deliberately not new behaviour: answering has always had to do
     * exactly this, and the native path simply could not say so from another module.
     */
    override suspend fun onCallJoined(callData: CallData) = joinedCall(callData)

    override suspend fun onCallEnded(callData: CallData) = hangUpCall(callData)

    private val tag = "ActiveCallManager"
    private var timedOutCallJob: Job? = null

    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    internal val activeWakeLock: PowerManager.WakeLock? = context.getSystemService<PowerManager>()
        ?.takeIf { it.isWakeLockLevelSupported(PowerManager.PARTIAL_WAKE_LOCK) }
        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "${context.packageName}:IncomingCallWakeLock")

    override val activeCall = MutableStateFlow<ActiveCall?>(null)

    private val mutex = Mutex()

    init {
        observeRingingCall()
        observeCurrentCall()
    }

    override suspend fun registerIncomingCall(notificationData: CallNotificationData) {
        mutex.withLock {
            val ringDuration =
                min(
                    notificationData.expirationTimestamp - systemClock.epochMillis(),
                    ElementCallConfig.RINGING_CALL_DURATION_SECONDS * 1000L
                )

            if (ringDuration < 0) {
                // Should already have stopped ringing, ignore.
                Timber.tag(tag).d("Received timed-out incoming ringing call for room id: ${notificationData.roomId}, cancel ringing")
                return
            }

            appForegroundStateService.updateHasRingingCall(true)
            Timber.tag(tag).d("Received incoming call for room id: ${notificationData.roomId}, ringDuration(ms): $ringDuration")
            // Fork (room call link): the same call announced twice (a classic m.call.invite and an Element Call ring,
            // or a push repeated) must not ring twice nor leave a "missed call" behind.
            val ringing = (activeCall.value?.callState as? CallState.Ringing)?.notificationData
            if (ringing != null && ringing.sessionId == notificationData.sessionId && ringing.roomId == notificationData.roomId) {
                Timber.tag(tag).d("Already ringing for this room, ignoring the second announcement (legacy=${notificationData.isLegacy})")
                return
            }
            if (activeCall.value != null) {
                displayMissedCallNotification(notificationData)
                Timber.tag(tag).w("Already have an active call, ignoring incoming call: $notificationData")
                return
            }
            activeCall.value = ActiveCall(
                callData = CallData(
                    sessionId = notificationData.sessionId,
                    roomId = notificationData.roomId,
                    isAudioCall = notificationData.audioOnly,
                ),
                callState = CallState.Ringing(notificationData),
            )

            timedOutCallJob = coroutineScope.launch {
                setUpCoil(notificationData.sessionId)
                showIncomingCallNotification(notificationData)

                // Wait for the ringing call to time out
                delay(timeMillis = ringDuration)
                incomingCallTimedOut(displayMissedCallNotification = true)
            }

            // Acquire a wake lock to keep the device awake during the incoming call, so we can process the room info data
            if (activeWakeLock?.isHeld == false) {
                Timber.tag(tag).d("Acquiring partial wakelock")
                activeWakeLock.acquire(ringDuration)
            }
        }
    }

    @OptIn(DelicateCoilApi::class)
    private suspend fun setUpCoil(sessionId: SessionId) {
        val matrixClient = matrixClientProvider.getOrRestore(sessionId).getOrNull() ?: return
        // Ensure that the image loader is set, else the IncomingCallActivity will not be able to render the caller avatar
        SingletonImageLoader.setUnsafe(imageLoaderHolder.get(matrixClient))
    }

    /**
     * Called when the incoming call timed out. It will remove the active call and remove any associated UI, adding a 'missed call' notification.
     */
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    suspend fun incomingCallTimedOut(displayMissedCallNotification: Boolean) = mutex.withLock {
        Timber.tag(tag).d("Incoming call timed out")

        val previousActiveCall = activeCall.value ?: return@withLock
        val notificationData = (previousActiveCall.callState as? CallState.Ringing)?.notificationData ?: return@withLock
        activeCall.value = null
        if (activeWakeLock?.isHeld == true) {
            Timber.tag(tag).d("Releasing partial wakelock after timeout")
            activeWakeLock.release()
        }

        cancelIncomingCallNotification()

        if (displayMissedCallNotification) {
            displayMissedCallNotification(notificationData)
        }
    }

    override suspend fun hangUpCall(
        callData: CallData,
        notificationData: CallNotificationData?,
    ) = mutex.withLock {
        Timber.tag(tag).d("Hang up call: $callData")
        cancelIncomingCallNotification()
        val currentActiveCall = activeCall.value ?: run {
            // activeCall.value can be null if the application has been killed while the call was ringing
            // Build a currentActiveCall with the provided parameters.
            notificationData?.let {
                ActiveCall(
                    callData = callData,
                    callState = CallState.Ringing(
                        notificationData = notificationData,
                    )
                )
            }
        } ?: run {
            Timber.tag(tag).w("No active call, ignoring hang up")
            return@withLock
        }

        if (currentActiveCall.callData != callData) {
            Timber.tag(tag).w("Call type $callData does not match the active call type, ignoring")
            return@withLock
        }
        if (currentActiveCall.callState is CallState.Ringing && currentActiveCall.callState.notificationData.isLegacy) {
            // Fork (room call link): a classic m.call.invite has no Element Call to decline.
            // Fork (call link, chagai.47): when we know its call_id, tell the caller (m.call.reject) so their phone stops at once.
            val data = currentActiveCall.callState.notificationData
            val callId = data.legacyCallId
            if (callId != null) {
                coroutineScope.launch {
                    LinkCall.send(
                        data.roomId.value,
                        LinkCall.TYPE_REJECT,
                        LinkCall.rejectJson(callId, data.legacyPartyId ?: LinkCall.newPartyId()),
                        attempts = LinkCall.REPLY_ATTEMPTS,
                    )
                }
            }
            Timber.tag(tag).d("Declined a classic call (caller told: ${callId != null})")
        } else if (currentActiveCall.callState is CallState.Ringing) {
            // Decline the call
            val ringingNotificationData = currentActiveCall.callState.notificationData
            matrixClientProvider.getOrRestore(ringingNotificationData.sessionId).getOrNull()
                ?.getRoom(ringingNotificationData.roomId)
                ?.declineCall(ringingNotificationData.eventId)
                ?.onFailure {
                    Timber.e(it, "Failed to decline incoming call")
                }
                ?: run {
                    Timber.tag(tag).d("Couldn't find session or room to decline call for incoming call")
                }
        }
        if (activeWakeLock?.isHeld == true) {
            Timber.tag(tag).d("Releasing partial wakelock after hang up")
            activeWakeLock.release()
        }
        timedOutCallJob?.cancel()
        activeCall.value = null
    }

    override suspend fun stopRingingAnsweredOutside(callData: CallData) = mutex.withLock {
        val current = activeCall.value
        if (current?.callState !is CallState.Ringing || current.callData.roomId != callData.roomId) {
            // Already stopped (timed out, declined elsewhere): just make sure nothing is left on screen.
            cancelIncomingCallNotification()
            return@withLock
        }
        Timber.tag(tag).d("Answered outside Element Call: stop ringing")
        cancelIncomingCallNotification()
        if (activeWakeLock?.isHeld == true) activeWakeLock.release()
        timedOutCallJob?.cancel()
        activeCall.value = null
    }

    override suspend fun joinedCall(callData: CallData) = mutex.withLock {
        Timber.tag(tag).d("Joined call: $callData")
        cancelIncomingCallNotification()
        if (activeWakeLock?.isHeld == true) {
            Timber.tag(tag).d("Releasing partial wakelock after joining call")
            activeWakeLock.release()
        }
        timedOutCallJob?.cancel()

        activeCall.value = ActiveCall(
            callData = callData,
            callState = CallState.InCall,
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun showIncomingCallNotification(notificationData: CallNotificationData) {
        Timber.tag(tag).d("Displaying ringing call notification")
        val notification = ringingCallNotificationCreator.createNotification(
            sessionId = notificationData.sessionId,
            roomId = notificationData.roomId,
            eventId = notificationData.eventId,
            senderId = notificationData.senderId,
            roomName = notificationData.roomName,
            senderDisplayName = notificationData.senderName ?: notificationData.senderId.value,
            roomAvatarUrl = notificationData.avatarUrl,
            notificationChannelId = notificationData.notificationChannelId,
            timestamp = notificationData.timestamp,
            textContent = notificationData.textContent,
            expirationTimestamp = notificationData.expirationTimestamp,
            audioOnly = notificationData.audioOnly,
            callLink = notificationData.callLink,
            isLegacy = notificationData.isLegacy,
            legacyCallId = notificationData.legacyCallId,
            legacyPartyId = notificationData.legacyPartyId,
        ) ?: return
        runCatchingExceptions {
            notificationManagerCompat.notify(
                NotificationIdProvider.getForegroundServiceNotificationId(ForegroundServiceType.INCOMING_CALL),
                notification,
            )
        }.onFailure {
            Timber.e(it, "Failed to publish notification for incoming call")
        }
    }

    private fun cancelIncomingCallNotification() {
        appForegroundStateService.updateHasRingingCall(false)
        Timber.tag(tag).d("Ringing call notification cancelled")
        notificationManagerCompat.cancel(NotificationIdProvider.getForegroundServiceNotificationId(ForegroundServiceType.INCOMING_CALL))
    }

    private fun displayMissedCallNotification(notificationData: CallNotificationData) {
        Timber.tag(tag).d("Displaying missed call notification")
        coroutineScope.launch {
            onMissedCallNotificationHandler.addMissedCallNotification(
                sessionId = notificationData.sessionId,
                roomId = notificationData.roomId,
                eventId = notificationData.eventId,
            )
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeRingingCall() {
        activeCall
            .filterNotNull()
            .filter { it.callState is CallState.Ringing }
            .flatMapLatest { activeCall ->
                val callData = activeCall.callData
                val ringingInfo = activeCall.callState as CallState.Ringing
                val client = matrixClientProvider.getOrRestore(callData.sessionId).getOrNull() ?: run {
                    Timber.tag(tag).d("Couldn't find session for incoming call: $activeCall")
                    return@flatMapLatest flowOf()
                }
                val room = client.getRoom(callData.roomId) ?: run {
                    Timber.tag(tag).d("Couldn't find room for incoming call: $activeCall")
                    return@flatMapLatest flowOf()
                }

                Timber.tag(tag).d("Found room for ringing call: ${room.roomId}")

                // If we have declined from another phone we want to stop ringing.
                room.subscribeToCallDecline(ringingInfo.notificationData.eventId)
                    .filter { decliner ->
                        Timber.tag(tag).d("Call: $activeCall was declined by $decliner")
                        // only want to listen if the call was declined from another of my sessions,
                        // (we are ringing for an incoming call in a DM)
                        decliner == client.sessionId
                    }
            }
            .onEach { decliner ->
                Timber.tag(tag).d("Call: $activeCall was declined by user from another session")
                // Remove the active call and cancel the notification
                activeCall.value = null
                if (activeWakeLock?.isHeld == true) {
                    Timber.tag(tag).d("Releasing partial wakelock after call declined from another session")
                    activeWakeLock.release()
                }
                cancelIncomingCallNotification()
            }
            .launchIn(coroutineScope)
        // This will observe ringing calls and ensure they're terminated if the room call is cancelled or if the user
        // has joined the call from another session.
        activeCall
            // Fork (room call link): no filterNotNull/filter here — when the ringing call ends (answered with a link,
            // declined) or a classic m.call.invite rings, the previous room's watcher must be dropped, else that room's
            // Element Call ending later "cancels" whatever rings now as a missed call. A classic call is not a MatrixRTC
            // room call, so the room's call state never cancels it.
            .flatMapLatest { activeCall ->
                if (activeCall == null || activeCall.callState !is CallState.Ringing) {
                    return@flatMapLatest flowOf()
                }
                if (activeCall.callState.notificationData.isLegacy) {
                    // Fork (call link, chagai.47): a classic call stops when the caller hangs up (→ missed call) or another
                    // of his devices answered/declined it (→ no missed call). Hang-ups are not pushed, so ask the server.
                    return@flatMapLatest legacyCallEnded(activeCall.callState.notificationData)
                }
                val callData = activeCall.callData
                // Get a flow of updated `hasRoomCall` and `activeRoomCallParticipants` values for the room
                val room = matrixClientProvider.getOrRestore(callData.sessionId).getOrNull()?.getRoom(callData.roomId) ?: run {
                    Timber.tag(tag).d("Couldn't find room for incoming call: $activeCall")
                    return@flatMapLatest flowOf()
                }
                room.roomInfoFlow.map {
                    Timber.tag(tag).d("Has room call status changed for ringing call: ${it.hasRoomCall}")
                    it.hasRoomCall to (callData.sessionId in it.activeRoomCallParticipants)
                }
                    // Fork: per ringing call (inside flatMapLatest), so each new ring starts from its own first value.
                    // We only want to check if the room active call status changes
                    .distinctUntilChanged()
                    // Skip the first one, we're not interested in it (if the check below passes, it had to be active anyway)
                    .drop(1)
            }
            .onEach { (roomHasActiveCall, userIsInTheCall) ->
                if (!roomHasActiveCall) {
                    // The call was cancelled
                    timedOutCallJob?.cancel()
                    incomingCallTimedOut(displayMissedCallNotification = true)
                } else if (userIsInTheCall) {
                    // The user joined the call from another session
                    timedOutCallJob?.cancel()
                    incomingCallTimedOut(displayMissedCallNotification = false)
                }
            }
            .launchIn(coroutineScope)
    }

    /** Fork (call link, chagai.47): (roomHasActiveCall, userIsInTheCall) in the terms of the watcher below. */
    private fun legacyCallEnded(data: CallNotificationData) = flow {
        val callId = data.legacyCallId ?: return@flow
        val me = LinkCall.me() ?: return@flow
        while (true) {
            delay(LinkCall.POLL_MS * 2)
            when (LinkCall.outcomeForCallee(LinkCall.recentReplies(data.roomId.value), callId, me, data.legacyPartyId)) {
                null -> Unit
                is LinkCall.Outcome.HungUp -> {
                    Timber.tag(tag).d("Classic call: the caller hung up")
                    emit(false to false)
                    return@flow
                }
                else -> {
                    Timber.tag(tag).d("Classic call: answered/declined on another device")
                    emit(true to true)
                    return@flow
                }
            }
        }
    }

    private fun observeCurrentCall() {
        activeCall
            .onEach { value ->
                if (value == null) {
                    defaultCurrentCallService.onCallEnded()
                } else {
                    when (value.callState) {
                        is CallState.Ringing -> {
                            // Nothing to do
                        }
                        is CallState.InCall -> {
                            defaultCurrentCallService.onCallStarted(CurrentCall.RoomCall(value.callData.roomId))
                        }
                    }
                }
            }
            .launchIn(coroutineScope)
    }
}

/**
 * Represents an active call.
 */
data class ActiveCall(
    val callData: CallData,
    val callState: CallState,
)

/**
 * Represents the state of an active call.
 */
sealed interface CallState {
    /**
     * The call is in a ringing state.
     * @param notificationData The data for the incoming call notification.
     */
    data class Ringing(val notificationData: CallNotificationData) : CallState

    /**
     * The call is in an in-call state.
     */
    data object InCall : CallState
}
