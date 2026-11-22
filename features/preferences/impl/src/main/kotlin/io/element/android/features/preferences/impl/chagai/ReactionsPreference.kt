/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.preferences.impl.chagai

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.preferences.impl.R
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text

/**
 * Fork (Matrix Chat, chagai.19): Settings → App settings → "Reactions", opening the reaction
 * favourites screen of the emoji module (by class name, so this module needs no new dependency).
 */
@Composable
fun ReactionsPreference() {
    val context = LocalContext.current
    ListItem(
        content = { Text(stringResource(R.string.chagai_preferences_reactions)) },
        supportingContent = { Text(stringResource(R.string.chagai_preferences_reactions_description)) },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Reaction())),
        onClick = {
            context.startActivity(Intent().setClassName(context, REACTIONS_ACTIVITY))
        },
    )
}

private const val REACTIONS_ACTIVITY = "io.element.android.libraries.emoji.impl.chagai.ReactionsSettingsActivity"
