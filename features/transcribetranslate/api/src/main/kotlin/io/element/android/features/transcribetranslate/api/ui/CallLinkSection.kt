/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Modifier
import io.element.android.appconfig.ChagaiCallLinks
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.transcribetranslate.api.R
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRepository
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRepository.SaveResult
import io.element.android.features.transcribetranslate.api.calllink.CallLinkRules
import io.element.android.libraries.designsystem.components.dialogs.TextFieldDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.components.preferences.PreferenceCategory
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Fork (Matrix Chat, "room call link"): room details → "Calls" → **Call link** (tap to edit), and a
 * **Join call link** row when one is set. Storage and precedence: [CallLinkRules].
 */
@Composable
fun CallLinkSection(roomId: String) {
    val context = LocalContext.current
    remember { CallLinkRepository.init(context) }
    if (!CallLinkRepository.isAvailable) return
    val links by CallLinkRepository.links.collectAsState()
    val link = links[roomId]
    var editing by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(roomId) { CallLinkRepository.refresh(roomId, maxAgeMs = 0) }
    PreferenceCategory(title = stringResource(R.string.chagai_call_link_section)) {
        ListItem(
            modifier = Modifier.testTag("chagai.calllink.row"),
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Link())),
            content = { Text(stringResource(R.string.chagai_call_link_title)) },
            supportingContent = {
                Text(
                    when (link?.source) {
                        null -> stringResource(R.string.chagai_call_link_none)
                        CallLinkRules.Source.ROOM -> link.url + "\n" + stringResource(R.string.chagai_call_link_shared)
                        CallLinkRules.Source.MINE -> link.url + "\n" + stringResource(R.string.chagai_call_link_mine)
                    }
                )
            },
            onClick = { editing = true },
        )
        if (link != null) {
            ListItem(
                modifier = Modifier.testTag("chagai.calllink.join"),
                leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.VideoCall())),
                content = { Text(stringResource(R.string.chagai_call_link_join)) },
                onClick = { openCallLink(context, link.url) },
            )
        }
    }
    if (editing) {
        CallLinkDialog(roomId = roomId, current = link?.url, legacyCall = false, onDone = { editing = false })
    }
}

/**
 * The chat's top bar: a **Join call link** button when the chat has a link, and the "set a call
 * link" dialog when a classic call was just answered here without one ([CallLinkRepository.askToSet]).
 */
@Composable
fun CallLinkTopBarButton(roomId: String) {
    val context = LocalContext.current
    remember { CallLinkRepository.init(context) }
    if (!CallLinkRepository.isAvailable) return
    val links by CallLinkRepository.links.collectAsState()
    val ask by CallLinkRepository.askToSet.collectAsState()
    LaunchedEffect(roomId) { CallLinkRepository.refresh(roomId) }
    val link = links[roomId]
    if (link != null) {
        IconButton(
            modifier = Modifier.testTag("chagai.calllink.topbar"),
            onClick = { openCallLink(context, link.url) },
        ) {
            Icon(imageVector = CompoundIcons.Link(), contentDescription = stringResource(R.string.chagai_call_link_join))
        }
    }
    if (ask == roomId) {
        CallLinkDialog(roomId = roomId, current = link?.url, legacyCall = true, onDone = { CallLinkRepository.clearAskToSet() })
    }
}

@Composable
fun CallLinkDialog(roomId: String, current: String?, legacyCall: Boolean, onDone: () -> Unit) {
    val context = LocalContext.current.applicationContext
    TextFieldDialog(
        title = stringResource(R.string.chagai_call_link_title),
        content = stringResource(if (legacyCall) R.string.chagai_call_link_dialog_text_legacy else R.string.chagai_call_link_dialog_text),
        value = current.orEmpty(),
        placeholder = stringResource(R.string.chagai_call_link_placeholder),
        validation = { it.isNullOrBlank() || CallLinkRules.normalize(it) != null },
        onValidationErrorMessage = stringResource(R.string.chagai_call_link_invalid),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        submitText = stringResource(R.string.chagai_call_link_save),
        onDismissRequest = onDone,
        onSubmit = { text ->
            onDone()
            // Not the dialog's own scope: it leaves composition with onDone(), which would cancel the save half-way.
            saveScope.launch {
                val msg = when (val r = CallLinkRepository.set(roomId, text)) {
                    SaveResult.SavedForChat -> context.getString(R.string.chagai_call_link_saved_chat)
                    SaveResult.SavedForMe -> context.getString(R.string.chagai_call_link_saved_me)
                    SaveResult.Cleared -> context.getString(R.string.chagai_call_link_cleared)
                    SaveResult.CannotClearShared -> context.getString(R.string.chagai_call_link_cannot_clear)
                    SaveResult.Invalid -> context.getString(R.string.chagai_call_link_invalid)
                    is SaveResult.Failed -> context.getString(R.string.chagai_call_link_failed, r.reason)
                }
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        },
    )
}

private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/** Opens a call link: a Jitsi link in his Jitsi app when installed, anything else in its own app or the browser. */
fun openCallLink(context: Context, url: String): Boolean = runCatching {
    context.startActivity(ChagaiCallLinks.openIntent(context, url))
    Timber.tag("CallLink").i("CALLLINK step=opened jitsi=%s", ChagaiCallLinks.isJitsiLink(url))
    true
}.getOrElse {
    Timber.tag("CallLink").w("CALLLINK step=open-failed err=%s", it.javaClass.simpleName)
    false
}
