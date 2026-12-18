/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.call.impl.ui

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import dev.zacsweers.metro.Inject
import io.element.android.compound.colors.SemanticColorsLightDark
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.call.api.CallData
import io.element.android.features.call.impl.OutgoingLinkCall
import io.element.android.features.call.impl.OutgoingLinkCall.State
import io.element.android.features.call.impl.di.CallBindings
import io.element.android.features.call.impl.utils.IntentProvider
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRules
import io.element.android.features.transcribetranslate.api.ui.openCallLink
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.designsystem.background.OnboardingBackground
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.theme.ElementThemeApp
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Fork (Matrix Chat, "call link", chagai.47): the **outgoing call screen** for a chat that has a call
 * link. The normal call button opens it. It rings the other side (classic call), shows "Calling…",
 * and when they answer it opens the chat's link; declined / no answer → it says so and closes,
 * without opening anything. The call itself: [OutgoingLinkCall].
 */
class LinkCallActivity : AppCompatActivity() {
    companion object {
        private const val EXTRA_CALL_DATA = "EXTRA_CALL_DATA"

        fun intent(context: Context, callData: CallData): Intent = Intent(context, LinkCallActivity::class.java)
            .putExtra(EXTRA_CALL_DATA, callData)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    @Inject lateinit var appPreferencesStore: AppPreferencesStore

    @Inject lateinit var featureFlagService: FeatureFlagService

    @Inject lateinit var buildMeta: BuildMeta

    @Inject lateinit var matrixClientProvider: MatrixClientProvider

    private val call get() = OutgoingLinkCall.instance
    private var tone: ToneGenerator? = null
    private var callData: CallData? = null
    private var title by mutableStateOf<String?>(null)
    private var avatarUrl by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        bindings<CallBindings>().inject(this)
        @Suppress("DEPRECATION")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val data = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_CALL_DATA, CallData::class.java) }
        if (data == null) {
            finish()
            return
        }
        callData = data
        // chagai.48: answered while this screen is not in front → "They answered — tap to join" (Android blocks
        // opening the link from the background). Application context only: outlives this screen.
        val appContext = applicationContext
        call.onAnsweredWithoutScreen = { roomId, link -> LinkCallAnsweredNotification.show(appContext, roomId, link) }
        if (savedInstanceState == null && !call.isRinging) call.start(data.roomId.value, video = !data.isAudioCall)
        lifecycleScope.launch {
            runCatching {
                val info = matrixClientProvider.getOrRestore(data.sessionId).getOrNull()?.getRoom(data.roomId)?.info()
                title = info?.name
                avatarUrl = info?.avatarUrl
            }
        }
        setContent {
            ElementThemeApp(
                appPreferencesStore = appPreferencesStore,
                featureFlagService = featureFlagService,
                compoundLight = SemanticColorsLightDark.default.light,
                compoundDark = SemanticColorsLightDark.default.dark,
                buildMeta = buildMeta,
            ) {
                val state by call.state.collectAsState()
                LinkCallScreen(
                    roomId = data.roomId.value,
                    title = title,
                    avatarUrl = avatarUrl,
                    state = state,
                    onHangUp = {
                        call.hangUp()
                        finish()
                    },
                )
            }
        }
        call.state.onEach { onState(it, data) }.launchIn(lifecycleScope)
    }

    private fun onState(state: State, data: CallData) {
        if (state is State.Ringing) startTone() else stopTone()
        when (state) {
            is State.Answered -> {
                call.reset()
                // In front: open it now (the notification is not needed). Not in front: the notification is
                // already up; try anyway — some phones allow it, and the link app just comes to the front.
                val inFront = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                if (!openCallLink(this, state.link)) Timber.tag("LinkCall").w("LINKCALL step=caller-open-failed")
                Timber.tag("LinkCall").i("LINKCALL step=caller-opened inFront=%s", inFront)
                finish()
            }
            is State.NoLink -> {
                // The link was removed meanwhile: the stock call.
                call.reset()
                startActivity(IntentProvider.createIntent(this, data))
                finish()
            }
            is State.Declined, is State.NoAnswer, is State.Failed -> lifecycleScope.launch {
                delay(2_500)
                call.reset()
                finish()
            }
            is State.Ended -> {
                call.reset()
                finish()
            }
            else -> Unit
        }
    }

    override fun onResume() {
        super.onResume()
        call.screenVisible = true
        // Back in front with the call still ringing / just answered: no need for the "tap to join" one.
        LinkCallAnsweredNotification.cancel(this)
    }

    override fun onPause() {
        call.screenVisible = false
        super.onPause()
    }

    private fun startTone() {
        if (tone != null) return
        tone = runCatching { ToneGenerator(AudioManager.STREAM_VOICE_CALL, 70).apply { startTone(ToneGenerator.TONE_SUP_RINGTONE) } }.getOrNull()
    }

    private fun stopTone() {
        tone?.let { runCatching { it.stopTone(); it.release() } }
        tone = null
    }

    override fun onDestroy() {
        stopTone()
        super.onDestroy()
    }
}

@Composable
private fun LinkCallScreen(
    roomId: String,
    title: String?,
    avatarUrl: String?,
    state: State,
    onHangUp: () -> Unit,
) {
    OnboardingBackground()
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 124.dp)
                .weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Avatar(
                avatarData = AvatarData(id = roomId, name = title, url = avatarUrl, size = AvatarSize.IncomingCall),
                avatarType = AvatarType.User,
            )
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = title ?: "",
                style = ElementTheme.typography.fontHeadingMdBold,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                modifier = Modifier.testTag("chagai.linkcall.status"),
                text = statusText(state),
                style = ElementTheme.typography.fontBodyLgRegular,
                color = ElementTheme.colors.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
        val ringing = state is State.Starting || state is State.Ringing
        Column(modifier = Modifier.padding(bottom = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            FilledIconButton(
                modifier = Modifier
                    .testTag("chagai.linkcall.hangup")
                    .size(65.dp)
                    .border(1.33.dp, ElementTheme.colors.borderCriticalSubtle, CircleShape),
                onClick = onHangUp,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = ElementTheme.colors.iconCriticalPrimary,
                    contentColor = ElementTheme.colors.iconOnSolidPrimary,
                ),
            ) {
                Icon(modifier = Modifier.size(32.dp), imageVector = CompoundIcons.EndCall(), contentDescription = if (ringing) "Hang up" else "Close")
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = if (ringing) "Hang up" else "Close",
                style = ElementTheme.typography.fontBodyLgMedium,
                color = ElementTheme.colors.textPrimary,
            )
        }
    }
}

private fun statusText(state: State): String = when (state) {
    is State.Starting, State.Idle -> "Calling…"
    is State.Ringing -> "Ringing…\nWhen they answer, you both go to ${CallLinkRules.display(state.link)}"
    is State.Answered -> "Answered — opening ${CallLinkRules.display(state.link)}"
    is State.Declined -> "Declined"
    is State.NoAnswer -> "No answer"
    is State.Ended -> "Call ended"
    is State.NoLink -> "Calling…"
    is State.Failed -> "Couldn't call: ${state.reason}"
}
