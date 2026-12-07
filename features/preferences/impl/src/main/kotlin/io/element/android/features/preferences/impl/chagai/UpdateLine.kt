/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.preferences.impl.R
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.LinearProgressIndicator
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text

/**
 * Fork (Matrix Chat): the update block just above the version at the bottom of Settings.
 *
 * - chagai.31: the switch **"Update automatically"** (default on), **"Installed by: …"** (who
 *   installed the app; on Android 14+ also who owns its updates, with a hint when that is another
 *   app and silent updates therefore cannot work) and a hint when Android's "install unknown apps"
 *   permission is still missing for this app.
 * - chagai.19: the status line — "Update available → chagai.N" or "Up to date · tap to check".
 *   Separate from the version text, whose taps unlock the developer options.
 * - chagai.35: that line became a block that shows an update step by step ([UpdateBlock]).
 */
@Composable
fun ColumnScope.UpdateLine() {
    val context = LocalContext.current
    val status by AppUpdates.status.collectAsState()
    val lastAttempt by AppUpdates.lastAttempt.collectAsState()
    val inspection = LocalInspectionMode.current
    LaunchedEffect(Unit) { if (!inspection && status == UpdateStatus.Unknown) AppUpdates.checkNow(context) }

    var auto by remember { mutableStateOf(inspection || AppUpdates.isAutoEnabled(context)) }
    ListItem(
        content = { Text(stringResource(R.string.chagai_update_auto_title)) },
        supportingContent = { Text(stringResource(if (auto) R.string.chagai_update_auto_on else R.string.chagai_update_auto_off)) },
        trailingContent = ListItemContent.Switch(checked = auto),
        onClick = {
            auto = !auto
            AppUpdates.setAutoEnabled(context, auto)
        },
    )

    val source = remember(status) { if (inspection) InstallSource(null, null) else AppUpdates.installSource(context) }
    val installer = installerLabel(context, source.installer)
    SmallLine(stringResource(R.string.chagai_update_installed_by, installer))
    val blocker = UpdateRules.updateBlocker(source.updateOwner, context.packageName)
    if (blocker != null) {
        SmallLine(stringResource(R.string.chagai_update_owned_by_other, installerLabel(context, blocker)))
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && source.updateOwner != null) {
        SmallLine(stringResource(R.string.chagai_update_owned_by_self))
    }
    if (!inspection && AppUpdates.silentInstallRefused(context)) {
        SmallLine(stringResource(R.string.chagai_update_phone_always_asks))
    }
    if (!inspection && !AppUpdates.mayInstallPackages(context)) {
        SmallLine(
            text = stringResource(R.string.chagai_update_allow_installs),
            accent = true,
            onClick = { openInstallPermission(context) },
        )
    }

    UpdateBlock(
        screen = UpdateScreen.of(status),
        lastAttempt = lastAttempt,
        onAction = { action ->
            val release = status.release
            when {
                action == UpdateScreen.Action.CheckNow || release == null -> AppUpdates.checkNow(context)
                else -> AppUpdates.update(context, release, from = "settings-${action.name.lowercase()}")
            }
        },
    )
}

/**
 * chagai.35: the state of an update, always visible and never a toast — headline, a real progress
 * bar with MB and percent while downloading, the reason when something stopped it, one button for
 * what can be done next (Update now / Install / Retry), and "Last update attempt: …" below.
 * It draws [UpdateScreen], which lives in [AppUpdates] and so survives leaving this screen.
 */
@Composable
private fun ColumnScope.UpdateBlock(
    screen: UpdateScreen,
    lastAttempt: LastAttempt?,
    onAction: (UpdateScreen.Action) -> Unit,
) {
    val context = LocalContext.current
    val quiet = screen.step == UpdateScreen.Step.UpToDate || screen.step == UpdateScreen.Step.Unknown ||
        screen.step == UpdateScreen.Step.Checking || screen.step == UpdateScreen.Step.CheckFailed
    val action = screen.action
    Text(
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            // The quiet lines stay tappable as before ("Up to date · tap to check").
            .clickable(enabled = quiet && action != null, onClick = { action?.let(onAction) })
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        textAlign = TextAlign.Center,
        text = UpdateTexts.headline(context, screen),
        style = if (quiet) ElementTheme.typography.fontBodySmRegular else ElementTheme.typography.fontBodyMdMedium,
        color = when {
            screen.step == UpdateScreen.Step.Failed -> ElementTheme.colors.textCriticalPrimary
            quiet -> ElementTheme.colors.textSecondary
            else -> ElementTheme.colors.textPrimary
        },
    )
    val barModifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 32.dp, vertical = 6.dp)
    when (val bar = screen.bar) {
        is UpdateScreen.Bar.Percent -> LinearProgressIndicator(progress = { bar.percent / 100f }, modifier = barModifier)
        UpdateScreen.Bar.Busy -> if (!quiet) LinearProgressIndicator(modifier = barModifier)
        UpdateScreen.Bar.None -> Unit
    }
    UpdateTexts.detail(context, screen)?.let { SmallLine(it) }
    if (!quiet && action != null) {
        Button(
            text = UpdateTexts.action(context, action),
            onClick = { onAction(action) },
            size = ButtonSize.Medium,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(top = 8.dp, bottom = 4.dp),
        )
    }
    if (lastAttempt != null && !screen.working) {
        SmallLine(UpdateTexts.lastAttempt(context, lastAttempt))
    }
}

@Composable
private fun ColumnScope.SmallLine(text: String, accent: Boolean = false, onClick: (() -> Unit)? = null) {
    Text(
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .clickable(enabled = onClick != null, onClick = onClick ?: {})
            .padding(horizontal = 16.dp, vertical = 2.dp),
        textAlign = TextAlign.Center,
        text = text,
        style = ElementTheme.typography.fontBodySmRegular,
        color = if (accent) ElementTheme.colors.textActionAccent else ElementTheme.colors.textSecondary,
    )
}

/** "Matrix Chat itself" / "F-Droid" / "a downloaded file" / another app's name, in plain words. */
@Composable
private fun installerLabel(context: Context, packageName: String?): String =
    when (val name = UpdateRules.installerName(packageName, context.packageName)) {
        UpdateRules.InstallerName.Self -> stringResource(R.string.chagai_update_installer_self)
        is UpdateRules.InstallerName.Store -> name.name
        UpdateRules.InstallerName.DownloadedFile -> stringResource(R.string.chagai_update_installer_file)
        UpdateRules.InstallerName.Unknown -> stringResource(R.string.chagai_update_installer_unknown)
        is UpdateRules.InstallerName.Other -> remember(name.packageName) {
            runCatching {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(name.packageName, 0)).toString()
            }.getOrDefault(name.packageName)
        }
    }

private fun openInstallPermission(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
