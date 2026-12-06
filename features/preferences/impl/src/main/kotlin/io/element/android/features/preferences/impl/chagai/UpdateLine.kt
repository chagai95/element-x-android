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
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text

/**
 * Fork (Matrix Chat): the update block just above the version at the bottom of Settings.
 *
 * - chagai.31: the switch **"Update automatically"** (default on), **"Installed by: …"** (who
 *   installed the app; on Android 14+ also who owns its updates, with a hint when that is another
 *   app and silent updates therefore cannot work) and a hint when Android's "install unknown apps"
 *   permission is still missing for this app.
 * - chagai.19: the status line — "Update available → chagai.N" (tap = download from his server and
 *   install), "Downloading… n %", or "Up to date · tap to check". Separate from the version text,
 *   whose taps unlock the developer options.
 */
@Composable
fun ColumnScope.UpdateLine() {
    val context = LocalContext.current
    val status by AppUpdates.status.collectAsState()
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
    if (!inspection && !AppUpdates.mayInstallPackages(context)) {
        SmallLine(
            text = stringResource(R.string.chagai_update_allow_installs),
            accent = true,
            onClick = { openInstallPermission(context) },
        )
    }

    val available = status as? UpdateStatus.Available
    val (text, onClick) = when (val s = status) {
        is UpdateStatus.Available -> stringResource(R.string.chagai_update_available_line, s.release.shortName) to { AppUpdates.update(context, s.release) }
        is UpdateStatus.Downloading -> stringResource(R.string.chagai_update_downloading_line, s.percent) to null
        is UpdateStatus.Installing -> stringResource(R.string.chagai_update_installing_line, s.release.shortName) to { AppUpdates.update(context, s.release) }
        is UpdateStatus.InstallFailed -> stringResource(R.string.chagai_update_install_failed_line, s.message) to { AppUpdates.update(context, s.release) }
        UpdateStatus.Checking -> stringResource(R.string.chagai_update_checking) to null
        UpdateStatus.Failed -> stringResource(R.string.chagai_update_check_failed) to { AppUpdates.checkNow(context); Unit }
        UpdateStatus.UpToDate, UpdateStatus.Unknown -> stringResource(R.string.chagai_update_up_to_date) to { AppUpdates.checkNow(context); Unit }
    }
    Text(
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .clickable(enabled = onClick != null, onClick = onClick ?: {})
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        textAlign = TextAlign.Center,
        text = text,
        style = if (available != null) ElementTheme.typography.fontBodyMdMedium else ElementTheme.typography.fontBodySmRegular,
        color = if (available != null) ElementTheme.colors.textActionAccent else ElementTheme.colors.textSecondary,
    )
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
