/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.rageshake.api.chagai

import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.element.android.features.rageshake.api.R
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text

/**
 * Fork (Matrix Chat, chagai.18): "Send app logs to my server" switch, shown in Settings →
 * Notifications (troubleshoot section) and in the developer options.
 */
@Composable
fun LiveLogsPreference(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val settings = remember { LiveLogsSettings(context) }
    var enabled by remember { mutableStateOf(settings.enabled) }
    val status = when {
        !enabled -> stringResource(R.string.chagai_live_logs_off)
        settings.lastError != null -> stringResource(R.string.chagai_live_logs_error, settings.lastError.orEmpty())
        settings.lastSuccessAt > 0 -> stringResource(
            R.string.chagai_live_logs_last,
            DateUtils.getRelativeTimeSpanString(settings.lastSuccessAt).toString(),
        )
        else -> stringResource(R.string.chagai_live_logs_pending)
    }
    ListItem(
        modifier = modifier,
        content = { Text(stringResource(R.string.chagai_live_logs_title)) },
        supportingContent = { Text(status) },
        trailingContent = ListItemContent.Switch(checked = enabled),
        onClick = {
            enabled = !enabled
            settings.enabled = enabled
            if (enabled) LiveLogsHook.onEnabled(context)
        },
    )
}

/** Set by the shipper so switching on schedules it at once. */
object LiveLogsHook {
    @Volatile
    var onEnabled: (android.content.Context) -> Unit = {}
}
