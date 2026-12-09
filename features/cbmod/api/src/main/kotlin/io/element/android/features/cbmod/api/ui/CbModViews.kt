/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.cbmod.api.CbMod
import io.element.android.features.cbmod.api.CbModApi
import io.element.android.features.cbmod.api.CbModRules
import io.element.android.features.cbmod.api.CbRemoval
import io.element.android.features.cbmod.api.CbRemovalState
import io.element.android.features.cbmod.api.CbRemoveTarget
import io.element.android.features.cbmod.api.CbSettings
import io.element.android.features.cbmod.api.CbTexts
import io.element.android.features.cbmod.api.model.CbAlert
import io.element.android.features.cbmod.api.model.CbMemberInfo
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListItemStyle
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Fork (Matrix Chat): the Connect Bern moderation UI pieces. Each one hides itself unless the
 * server has said this account may use it ([CbMod.isVisible]).
 */

/** True while visible; asks the server again when its last answer is old. */
@Composable
private fun rememberCbVisible(): Boolean {
    val context = LocalContext.current
    LaunchedEffect(Unit) { CbMod.ensureFresh(context) }
    val access by CbMod.access.collectAsState()
    return CbModRules.isVisible(CbMod.userId != null, access)
}

/** "Removing X in 5 s · Undo", then the result — wherever a removal was started. */
@Composable
fun CbRemovalStatus(userId: String, modifier: Modifier = Modifier) {
    val states by CbRemoval.engine.states.collectAsState()
    val state = states[userId] ?: return
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(ElementTheme.colors.bgSubtleSecondary)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state is CbRemovalState.Working) CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.5.dp)
        Text(
            text = state.text,
            modifier = Modifier.weight(1f, fill = false),
            style = ElementTheme.typography.fontBodyMdMedium,
            color = when {
                state is CbRemovalState.Done && !state.success -> ElementTheme.colors.textCriticalPrimary
                else -> ElementTheme.colors.textPrimary
            },
        )
        if (state is CbRemovalState.Counting) {
            TextButton(text = CbTexts.UNDO, onClick = { CbRemoval.engine.undo(userId) }, size = ButtonSize.Small)
        }
    }
}

/**
 * Under a message of the "🚨 Connect Bern spam alerts" room: who, where, why, and the same
 * "Remove from all groups + delete" as the notification (with the 5-second Undo).
 */
@Composable
fun CbAlertUnderBubble(originalJson: String?, modifier: Modifier = Modifier) {
    val alert = remember(originalJson) { CbAlert.fromEventJson(originalJson) } ?: return
    if (!rememberCbVisible()) return
    CbAlertCard(alert, modifier)
}

@Composable
private fun CbAlertCard(alert: CbAlert, modifier: Modifier) {
    val states by CbRemoval.engine.states.collectAsState()
    val busy = states[alert.sender].let { it is CbRemovalState.Counting || it is CbRemovalState.Working }
    Column(
        modifier = modifier
            .widthIn(max = 420.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, ElementTheme.colors.borderCriticalSubtle, RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = CbTexts.alertTitle(alert.displayName, alert.groupName ?: CbMod.groupName(alert.roomId)),
            style = ElementTheme.typography.fontBodyMdMedium,
            color = ElementTheme.colors.textPrimary,
        )
        CbTexts.alertDetail(alert.score, alert.reason)?.let {
            Text(text = it, style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary)
        }
        OutlinedButton(
            text = CbTexts.REMOVE_LABEL,
            onClick = { CbRemoval.engine.start(CbRemoveTarget(alert.sender, alert.senderName, alert.eventId, alert.roomId)) },
            enabled = !busy,
            destructive = true,
            size = ButtonSize.Small,
            leadingIcon = IconSource.Vector(CompoundIcons.Block()),
        )
        CbRemovalStatus(alert.sender)
    }
}

/**
 * In the member sheet of a Connect Bern group: "Added by … · date", "Made admin by … · date"
 * (from the server's history; "unknown" when it does not know) and "Remove from all CB groups".
 */
@Composable
fun CbMemberSection(roomId: String?, userId: String, displayName: String?) {
    val visible = rememberCbVisible()
    val groups by CbMod.groups.collectAsState()
    if (!CbModRules.offerMemberSection(visible, roomId, groups, userId, CbMod.userId)) return
    var info by remember(userId, roomId) { mutableStateOf<CbMemberInfo?>(null) }
    var error by remember(userId, roomId) { mutableStateOf<String?>(null) }
    LaunchedEffect(userId, roomId) {
        try {
            info = CbMod.api().member(userId, roomId)
        } catch (e: CbModApi.HttpError) {
            if (e.isForbidden) CbMod.onHttpCode(e.code)
            error = e.message
        } catch (e: IOException) {
            error = e.message ?: "no connection"
        }
    }
    val states by CbRemoval.engine.states.collectAsState()
    val busy = states[userId].let { it is CbRemovalState.Counting || it is CbRemovalState.Working }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val lines = when {
            info == null && error == null -> listOf("Connect Bern: looking up who added them…")
            info == null -> listOf("Connect Bern history: could not load ($error)")
            else -> CbTexts.memberSummary(info!!, roomId, groups.firstOrNull { it.roomId == roomId })
        }
        lines.forEach { Text(text = it, style = ElementTheme.typography.fontBodyMdRegular, color = ElementTheme.colors.textSecondary) }
        info?.takeIf { it.isProtected }?.let { i ->
            Text(
                text = "Protected" + (i.protectedReason?.let { ": $it" } ?: "") + " — removing will be refused",
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textCriticalPrimary,
            )
        }
        // Tap to open the full history, per group: date, what happened, who, how we know.
        info?.takeIf { it.history.isNotEmpty() }?.let { i ->
            var open by remember(userId, roomId) { mutableStateOf(false) }
            Text(
                text = if (open) "Hide history ▴" else "Show history in every group (${i.history.size}) ▾",
                style = ElementTheme.typography.fontBodyMdMedium,
                color = ElementTheme.colors.textActionAccent,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { open = !open }
                    .padding(vertical = 4.dp),
            )
            if (open) {
                CbTexts.historyByGroup(i).forEach { (group, entries) ->
                    Text(text = group, style = ElementTheme.typography.fontBodySmMedium, color = ElementTheme.colors.textPrimary, modifier = Modifier.padding(top = 4.dp))
                    entries.forEach { line ->
                        Text(text = "· $line", style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary)
                    }
                }
            }
        }
        info?.let { i ->
            val others = i.groups.count { it.roomId != roomId && it.membership in setOf(null, "join") }
            if (others > 0) {
                Text(
                    text = "Also in $others other Connect Bern group" + if (others == 1) "" else "s",
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            }
        }
    }
    ListItem(
        content = { Text(CbTexts.REMOVE_MEMBER_LABEL) },
        supportingContent = { Text("Out of every Connect Bern group at once. 5 seconds to undo.") },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Block())),
        style = ListItemStyle.Destructive,
        enabled = !busy,
        // No message here: the server takes room_id only together with an event_id.
        onClick = { CbRemoval.engine.start(CbRemoveTarget(userId, displayName, null, null)) },
    )
    CbRemovalStatus(userId, Modifier.padding(horizontal = 16.dp))
}

/**
 * The messages screen's "snackbar" for a removal started from the long-press menu: the countdown
 * with Undo, then the result for a few seconds.
 */
@Composable
fun CbUndoBar(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { CbMod.ensureFresh(context) }
    val states by CbRemoval.engine.states.collectAsState()
    val current = states.values.lastOrNull() ?: return
    if (current is CbRemovalState.Done || current is CbRemovalState.Undone) {
        LaunchedEffect(current) {
            delay(8_000)
            CbRemoval.engine.dismiss(current.target.userId)
        }
    }
    CbRemovalStatus(current.target.userId, modifier.padding(horizontal = 12.dp, vertical = 8.dp))
}

/** Settings → "Connect Bern spam alerts" (global account data, shared with Cinny and the server). */
@Composable
fun CbSpamAlertsPreference() {
    if (!rememberCbVisible()) return
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf<Boolean?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { on = CbSettings.read() }
    ListItem(
        content = { Text("Connect Bern spam alerts") },
        supportingContent = {
            Text(
                if (failed) "Could not save — try again"
                else "A notification when a message in a Connect Bern group looks like spam, with a button to remove the sender from all groups"
            )
        },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Notifications())),
        trailingContent = ListItemContent.Switch(checked = on == true, enabled = on != null),
        enabled = on != null,
        onClick = {
            val want = on != true
            on = want
            scope.launch {
                val ok = CbSettings.write(want)
                failed = !ok
                if (!ok) on = !want
            }
        },
    )
}

/** For the long-press menu (not composable): is "Remove from all CB groups + delete" offered here? */
fun cbOfferMessageAction(roomId: String?, isMine: Boolean, isRemote: Boolean, eventId: String?, senderId: String?): Boolean =
    CbModRules.offerMessageAction(CbMod.isVisible, roomId, CbMod.groups.value, isMine, isRemote, eventId, senderId, CbMod.userId)
