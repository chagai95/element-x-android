/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.preferences.impl.R
import io.element.android.libraries.designsystem.theme.components.Text

/**
 * Fork (Matrix Chat, chagai.19): the line just above the version at the bottom of Settings.
 * "Update available → chagai.N" (tap = update), "Downloading… n %", or "Up to date · tap to
 * check". Separate from the version text, whose taps unlock the developer options.
 */
@Composable
fun ColumnScope.UpdateLine() {
    val context = LocalContext.current
    val status by AppUpdates.status.collectAsState()
    LaunchedEffect(Unit) { if (status == UpdateStatus.Unknown) AppUpdates.checkNow(context) }
    val available = status as? UpdateStatus.Available
    val (text, onClick) = when (val s = status) {
        is UpdateStatus.Available -> stringResource(R.string.chagai_update_available_line, s.release.shortName) to { AppUpdates.update(context, s.release) }
        is UpdateStatus.Downloading -> stringResource(R.string.chagai_update_downloading_line, s.percent) to null
        UpdateStatus.Checking -> stringResource(R.string.chagai_update_checking) to null
        UpdateStatus.Failed -> stringResource(R.string.chagai_update_check_failed) to { AppUpdates.checkNow(context); Unit }
        UpdateStatus.UpToDate, UpdateStatus.Unknown -> stringResource(R.string.chagai_update_up_to_date) to { AppUpdates.checkNow(context); Unit }
    }
    Text(
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .clickable(enabled = onClick != null, onClick = onClick ?: {})
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        textAlign = TextAlign.Center,
        text = text,
        style = if (available != null) ElementTheme.typography.fontBodyMdMedium else ElementTheme.typography.fontBodySmRegular,
        color = if (available != null) ElementTheme.colors.textActionAccent else ElementTheme.colors.textSecondary,
    )
    if (available != null && AppUpdates.hasStoreApp(context)) {
        Text(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .clickable { AppUpdates.downloadAndInstall(context, available.release) }
                .padding(horizontal = 16.dp, vertical = 4.dp),
            textAlign = TextAlign.Center,
            text = stringResource(R.string.chagai_update_direct),
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
        )
    }
}
