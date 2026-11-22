/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.transcribetranslate.api.R
import io.element.android.features.transcribetranslate.api.model.TtLanguages
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text

/** Max width of the boxes under a bubble, so they line up with it on wide screens. */
internal val TT_MAX_WIDTH = 420.dp

/** A small tappable "icon + label" chip, quiet enough to sit under every message. */
@Composable
internal fun TtChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    loading: Boolean = false,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
        } else if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = ElementTheme.colors.iconSecondary)
        }
        Text(text = text, style = ElementTheme.typography.fontBodySmMedium, color = ElementTheme.colors.textSecondary)
    }
}

/** The "⌄" next to a chip: the language list, plus optional extra rows at the bottom. */
@Composable
internal fun TtLanguageChevron(
    selected: String?,
    onPick: (String) -> Unit,
    extra: (@Composable (close: () -> Unit) -> Unit)? = null,
) {
    val expanded = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    Box {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable { expanded.value = true }
                .padding(horizontal = 4.dp, vertical = 3.dp),
        ) {
            Icon(
                imageVector = CompoundIcons.ChevronDown(),
                contentDescription = stringResource(R.string.chagai_tt_translate_choose),
                modifier = Modifier.size(16.dp),
                tint = ElementTheme.colors.iconSecondary,
            )
        }
        DropdownMenu(expanded = expanded.value, onDismissRequest = { expanded.value = false }) {
            TtLanguages.translation.forEach { lang ->
                DropdownMenuItem(
                    text = { Text("${lang.flag}  ${lang.name}" + if (lang.code == selected) "  ✓" else "") },
                    onClick = {
                        expanded.value = false
                        onPick(lang.code)
                    },
                )
            }
            if (extra != null) {
                HorizontalDivider()
                extra { expanded.value = false }
            }
        }
    }
}

/** The grey box a transcript or a translation sits in; the text is selectable. */
@Composable
internal fun TtBox(
    header: String?,
    text: String,
    modifier: Modifier = Modifier,
    footer: (@Composable () -> Unit)? = null,
    maxLines: Int = Int.MAX_VALUE,
) {
    Column(
        modifier = modifier
            .widthIn(max = TT_MAX_WIDTH)
            .clip(RoundedCornerShape(10.dp))
            .background(ElementTheme.colors.bgSubtleSecondary)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (header != null) {
            Text(text = header, style = ElementTheme.typography.fontBodyXsMedium, color = ElementTheme.colors.textSecondary)
        }
        SelectionContainer {
            Text(text = text, style = ElementTheme.typography.fontBodyMdRegular, color = ElementTheme.colors.textPrimary, maxLines = maxLines)
        }
        footer?.invoke()
    }
}

@Composable
internal fun TtNote(text: String, modifier: Modifier = Modifier, critical: Boolean = false) {
    Text(
        text = text,
        modifier = modifier,
        style = ElementTheme.typography.fontBodyXsRegular,
        color = if (critical) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textSecondary,
    )
}

internal fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("transcript", text))
}

/** A short, human reason for a failure (never the message text). */
internal fun Throwable.shortReason(): String = when (this) {
    is io.element.android.features.transcribetranslate.api.TtApi.HttpError -> when (code) {
        401 -> "your server did not accept this login"
        403 -> "not allowed for this message"
        else -> message ?: "HTTP $code"
    }
    is java.net.UnknownHostException, is java.net.ConnectException -> "no connection to your server"
    is java.net.SocketTimeoutException -> "your server took too long"
    else -> message ?: javaClass.simpleName
}
