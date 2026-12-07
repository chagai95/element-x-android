/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.callreminders.impl.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.callreminders.api.ringmode.RoomRingModes
import io.element.android.features.callreminders.impl.R
import io.element.android.features.callreminders.impl.incoming.IncomingRing
import io.element.android.libraries.designsystem.preview.ElementPreviewDark
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val CallGreen = Color(0xFF0DBD8B)
private val CallRed = Color(0xFFE5484D)
private val GlowTop = Color(0xFF0E2A22)
private val GlowBottom = Color(0xFF0B0F13)

/**
 * The incoming-call screen. Shaped like the phone's own: who/what at the top, a big pulsing
 * avatar in the middle, and at the bottom a **swipe to open** track with **Dismiss** and the
 * primary action as round buttons underneath — the buttons are the accessible alternative to the
 * swipe, not a second, different choice.
 */
@Composable
fun IncomingRingScreen(
    title: String,
    subtitle: String,
    ring: IncomingRing,
    primaryLabel: String?,
    onPrimary: () -> Unit,
    onDismiss: () -> Unit,
    onOpenChat: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Non-null while "Open …" was tapped on a locked phone and the unlock is awaited ("Unlock to
     * open WhatsApp"): shown in place of the swipe track. The buttons stay — the green one asks for
     * the unlock again, Dismiss still dismisses.
     */
    unlockLabel: String? = null,
) {
    var secondsLeft by remember { mutableIntStateOf(RoomRingModes.RING_SECONDS) }
    LaunchedEffect(Unit) {
        while (secondsLeft > 0) {
            delay(1_000)
            secondsLeft--
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(GlowTop, GlowBottom))),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            KindChip(ring)
            Spacer(Modifier.weight(0.6f))
            PulsingAvatar(ring)
            Spacer(Modifier.height(32.dp))
            Text(
                text = title,
                style = ElementTheme.typography.fontHeadingLgBold,
                color = Color.White,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 440.dp),
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = subtitle,
                    style = ElementTheme.typography.fontBodyLgRegular,
                    color = Color.White.copy(alpha = 0.78f),
                    textAlign = TextAlign.Center,
                    // A website ring adds who is ringing under "and wants to talk" (up to 6 lines).
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 440.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.incoming_ring_stops_in, secondsLeft),
                style = ElementTheme.typography.fontBodySmRegular,
                color = Color.White.copy(alpha = 0.5f),
            )
            Spacer(Modifier.weight(1f))

            if (unlockLabel != null) {
                WaitingForUnlock(unlockLabel)
                Spacer(Modifier.height(28.dp))
            } else if (primaryLabel != null) {
                SwipeToAnswer(
                    label = stringResource(R.string.incoming_ring_swipe_hint, primaryLabel),
                    icon = primaryIcon(ring),
                    onComplete = onPrimary,
                )
                Spacer(Modifier.height(28.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.Top,
            ) {
                RoundAction(
                    icon = CompoundIcons.EndCall(),
                    label = stringResource(R.string.incoming_ring_action_dismiss),
                    background = CallRed,
                    onClick = onDismiss,
                )
                if (primaryLabel != null) {
                    RoundAction(
                        icon = primaryIcon(ring),
                        label = primaryLabel,
                        background = CallGreen,
                        onClick = onPrimary,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            TextButton(
                text = stringResource(R.string.incoming_ring_action_open_chat),
                onClick = onOpenChat,
            )
        }
    }
}

@Composable
private fun KindChip(ring: IncomingRing) {
    val text = when (ring.kind) {
        IncomingRing.Kind.WebsiteVisitor -> stringResource(R.string.incoming_ring_kind_website)
        IncomingRing.Kind.BridgedCall -> stringResource(
            R.string.incoming_ring_kind_bridged,
            ring.bridge?.displayName ?: stringResource(R.string.incoming_ring_other_app),
        )
        IncomingRing.Kind.ChatMessage -> ring.roomName ?: stringResource(R.string.incoming_ring_kind_chat)
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.10f))
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .background(CallGreen, CircleShape)
        )
        Spacer(Modifier.size(8.dp))
        Text(
            text = text,
            style = ElementTheme.typography.fontBodyMdMedium,
            color = Color.White.copy(alpha = 0.9f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PulsingAvatar(ring: IncomingRing) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val wave by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_800, easing = LinearEasing), RepeatMode.Restart),
        label = "wave",
    )
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(220.dp)) {
        // Two expanding rings, half a cycle apart, fading as they grow: "this is ringing".
        listOf(wave, (wave + 0.5f) % 1f).forEach { phase ->
            Box(
                Modifier
                    .size(132.dp)
                    .scale(1f + phase * 0.65f)
                    .alpha((1f - phase) * 0.45f)
                    .border(2.dp, CallGreen, CircleShape)
            )
        }
        Box(
            modifier = Modifier
                .size(132.dp)
                .background(Brush.linearGradient(listOf(CallGreen, Color(0xFF0A8F69))), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            val initials = initialsOf(ring.senderName ?: ring.roomName).takeIf { ring.kind != IncomingRing.Kind.WebsiteVisitor }
            if (initials != null) {
                Text(
                    text = initials,
                    style = ElementTheme.typography.fontHeadingXlBold,
                    color = Color.White,
                )
            } else {
                Icon(
                    imageVector = if (ring.kind == IncomingRing.Kind.WebsiteVisitor) CompoundIcons.Public() else CompoundIcons.VoiceCallSolid(),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(64.dp),
                )
            }
        }
    }
}

/**
 * A track with a round thumb: drag it to the right end to answer. Let go early and it springs
 * back. The hint text fades as the thumb travels, so it is obvious the gesture is working.
 */
@Composable
private fun SwipeToAnswer(
    label: String,
    icon: ImageVector,
    onComplete: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    val density = LocalDensity.current
    val shimmer by rememberInfiniteTransition(label = "hint").animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "hintAlpha",
    )
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 440.dp)
            .height(TRACK_HEIGHT)
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.12f))
            .semantics { contentDescription = label },
    ) {
        val thumbPx = with(density) { THUMB_SIZE.toPx() }
        val padPx = with(density) { THUMB_PADDING.toPx() }
        val maxPx = (constraints.maxWidth - thumbPx - 2 * padPx).coerceAtLeast(1f)
        val progress = (offset.value / maxPx).coerceIn(0f, 1f)

        // The track fills with green behind the thumb as it travels.
        Box(
            Modifier
                .fillMaxSize()
                .alpha(progress * 0.55f)
                .background(CallGreen)
        )
        Text(
            text = label,
            style = ElementTheme.typography.fontBodyLgMedium,
            color = Color.White,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(start = THUMB_SIZE)
                .alpha(shimmer * (1f - progress)),
        )
        Box(
            modifier = Modifier
                .padding(THUMB_PADDING)
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .size(THUMB_SIZE)
                .background(CallGreen, CircleShape)
                .pointerInputHorizontalDrag(
                    onDrag = { delta -> scope.launch { offset.snapTo((offset.value + delta).coerceIn(0f, maxPx)) } },
                    onEnd = {
                        scope.launch {
                            if (offset.value >= maxPx * COMPLETE_FRACTION) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                offset.animateTo(maxPx)
                                onComplete()
                            } else {
                                offset.animateTo(0f, spring())
                            }
                        }
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
        }
    }
}

/**
 * Takes the place of the swipe track while the phone is being unlocked: same size and place, so
 * nothing jumps, and no thumb, so it does not look like something still to be swiped. When the
 * unlock is cancelled the swipe track comes back, its thumb at the start again.
 */
@Composable
private fun WaitingForUnlock(label: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 440.dp)
            .height(TRACK_HEIGHT)
            .clip(RoundedCornerShape(50))
            .background(CallGreen.copy(alpha = 0.28f))
            .padding(horizontal = 20.dp)
            .semantics { contentDescription = label },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = CompoundIcons.LockSolid(), contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
        Spacer(Modifier.size(12.dp))
        Text(
            text = label,
            style = ElementTheme.typography.fontBodyLgMedium,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun Modifier.pointerInputHorizontalDrag(onDrag: (Float) -> Unit, onEnd: () -> Unit): Modifier =
    this.then(
        Modifier.pointerInput(Unit) {
            detectHorizontalDragGestures(
                onDragEnd = onEnd,
                onDragCancel = onEnd,
                onHorizontalDrag = { change, amount ->
                    change.consume()
                    onDrag(amount)
                },
            )
        }
    )

@Composable
private fun RoundAction(
    icon: ImageVector,
    label: String,
    background: Color,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.widthIn(max = 140.dp),
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(background)
                .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = label,
            style = ElementTheme.typography.fontBodyMdMedium,
            color = Color.White,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

@Composable
private fun primaryIcon(ring: IncomingRing): ImageVector =
    if (ring.linkUrl != null) CompoundIcons.Link() else CompoundIcons.VoiceCallSolid()

/** Up to two letters from a name, or null when there is nothing name-like to take them from. */
internal fun initialsOf(name: String?): String? {
    val words = name?.trim()?.split(' ', '\t')?.filter { it.isNotBlank() && it.first().isLetter() }.orEmpty()
    if (words.isEmpty()) return null
    return (if (words.size == 1) words[0].take(1) else words[0].take(1) + words[1].take(1)).uppercase()
}

private val TRACK_HEIGHT = 72.dp
private val THUMB_SIZE = 60.dp
private val THUMB_PADDING = 6.dp
private const val COMPLETE_FRACTION = 0.72f

internal fun aWebsiteRing() = IncomingRing(
    id = "\$preview",
    kind = IncomingRing.Kind.WebsiteVisitor,
    sessionId = "@me:chagai.website",
    roomId = "!room:chagai.website",
    roomName = "Chagai Website Ping",
    senderName = "callbot",
    body = null,
    linkUrl = "https://meet.chagai.website/talk",
    bridge = null,
    receivedAtMillis = 0L,
)

@PreviewsDayNight
@Composable
internal fun IncomingRingScreenPreview() = ElementPreviewDark {
    IncomingRingScreen(
        title = "Someone is on chagai.website",
        subtitle = "and wants to talk",
        ring = aWebsiteRing(),
        primaryLabel = "Open link",
        onPrimary = {},
        onDismiss = {},
        onOpenChat = {},
    )
}
