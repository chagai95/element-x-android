/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.emoji.impl.chagai

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.emoji.impl.R
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

/**
 * Settings → Reactions: how the quick-reaction row is filled, his own picks (add / reorder /
 * remove), and his emoji statistics (counts, last use, reset).
 *
 * @param preview the row as the action sheet will show it right now.
 * @param pickerSheet draws the emoji picker in the "Add emoji" sheet; calls back with the emoji.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReactionsSettingsScreen(
    doc: EmojiFavoritesDoc,
    preview: List<String>,
    display: (String) -> String,
    onBack: () -> Unit,
    onMode: (ReactionsMode) -> Unit,
    onPicks: (List<String>) -> Unit,
    onReset: () -> Unit,
    pickerSheet: @Composable (onPick: (String) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    var showResetDialog by rememberSaveable { mutableStateOf(false) }
    var showAllStats by rememberSaveable { mutableStateOf(false) }
    val mostUsed = remember(doc) { doc.mostUsed() }
    val pickKeys = remember(doc) { doc.picks.map(EmojiKeys::normalise).toSet() }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                titleStr = stringResource(R.string.chagai_reactions_title),
                navigationIcon = { BackButton(onClick = onBack) },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // --- Preview ------------------------------------------------------------------
            item {
                ListSectionHeader(
                    title = stringResource(R.string.chagai_reactions_preview_header),
                    hasDivider = false,
                    description = { SupportingText(stringResource(R.string.chagai_reactions_preview_description)) },
                )
                EmojiStrip(preview.take(QuickRowOrder.VISIBLE + 3), size = 30, onClick = null)
            }
            // --- Mode ---------------------------------------------------------------------
            item { ListSectionHeader(title = stringResource(R.string.chagai_reactions_mode_header), hasDivider = true) }
            ReactionsMode.entries.forEach { mode ->
                item(key = "mode-" + mode.wire) {
                    ListItem(
                        content = { Text(stringResource(mode.title())) },
                        supportingContent = { Text(stringResource(mode.description())) },
                        trailingContent = ListItemContent.RadioButton(selected = doc.mode == mode),
                        onClick = { onMode(mode) },
                    )
                }
            }
            // --- My picks -----------------------------------------------------------------
            item {
                ListSectionHeader(
                    title = stringResource(R.string.chagai_reactions_picks_header),
                    hasDivider = true,
                    description = { SupportingText(stringResource(R.string.chagai_reactions_picks_description)) },
                )
                if (doc.picks.isEmpty()) {
                    SupportingText(stringResource(R.string.chagai_reactions_picks_empty), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
            }
            itemsIndexed(doc.picks, key = { _, emoji -> "pick-$emoji" }) { index, emoji ->
                PickRow(
                    index = index,
                    emoji = display(emoji),
                    isFirst = index == 0,
                    isLast = index == doc.picks.lastIndex,
                    onUp = { onPicks(doc.picks.move(index, index - 1)) },
                    onDown = { onPicks(doc.picks.move(index, index + 1)) },
                    onRemove = { onPicks(doc.picks.filterIndexed { i, _ -> i != index }) },
                )
            }
            item {
                OutlinedButton(
                    text = stringResource(R.string.chagai_reactions_picks_add),
                    leadingIcon = IconSource.Vector(CompoundIcons.Plus()),
                    onClick = { showPicker = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
                val suggestions = mostUsed.map { it.emoji }.filter { EmojiKeys.normalise(it) !in pickKeys }.take(12)
                if (suggestions.isNotEmpty()) {
                    SupportingText(stringResource(R.string.chagai_reactions_picks_suggestions), Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    EmojiStrip(suggestions.map(display), size = 26, onClick = { onPicks(doc.picks + it) })
                }
            }
            // --- Statistics ---------------------------------------------------------------
            item {
                ListSectionHeader(
                    title = stringResource(R.string.chagai_reactions_stats_header),
                    hasDivider = true,
                    description = { SupportingText(statsSummary(doc)) },
                )
            }
            val shown = if (showAllStats) mostUsed else mostUsed.take(STATS_COLLAPSED)
            itemsIndexed(shown, key = { _, stat -> "stat-" + EmojiKeys.normalise(stat.emoji) }) { index, stat ->
                ListItem(
                    leadingContent = ListItemContent.Custom {
                        EmojiText(display(stat.emoji), 26)
                    },
                    content = {
                        Text(stringResource(R.string.chagai_reactions_stats_count, index + 1, NumberFormat.getIntegerInstance().format(stat.count)))
                    },
                    supportingContent = {
                        Text(stringResource(R.string.chagai_reactions_stats_last, DateUtils.getRelativeTimeSpanString(stat.lastUsed).toString()))
                    },
                    onClick = if (EmojiKeys.normalise(stat.emoji) in pickKeys) null else ({ onPicks(doc.picks + stat.emoji) }),
                )
            }
            item {
                if (mostUsed.size > STATS_COLLAPSED) {
                    TextButton(
                        text = if (showAllStats) {
                            stringResource(R.string.chagai_reactions_stats_show_less)
                        } else {
                            stringResource(R.string.chagai_reactions_stats_show_all, mostUsed.size)
                        },
                        onClick = { showAllStats = !showAllStats },
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
                HorizontalDivider()
                if (doc.stats.isNotEmpty()) {
                    OutlinedButton(
                        text = stringResource(R.string.chagai_reactions_stats_reset),
                        destructive = true,
                        onClick = { showResetDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    )
                }
            }
        }
    }

    if (showPicker) {
        ModalBottomSheet(onDismissRequest = { showPicker = false }, scrollable = false) {
            pickerSheet { emoji ->
                if (EmojiKeys.normalise(emoji) !in pickKeys) onPicks(doc.picks + emoji)
                showPicker = false
            }
        }
    }
    if (showResetDialog) {
        ConfirmationDialog(
            title = stringResource(R.string.chagai_reactions_stats_reset_title),
            content = stringResource(R.string.chagai_reactions_stats_reset_content),
            submitText = stringResource(R.string.chagai_reactions_stats_reset),
            destructiveSubmit = true,
            onSubmitClick = {
                showResetDialog = false
                onReset()
            },
            onDismiss = { showResetDialog = false },
        )
    }
}

private const val STATS_COLLAPSED = 20

@Composable
private fun statsSummary(doc: EmojiFavoritesDoc): String {
    if (doc.stats.isEmpty()) return stringResource(R.string.chagai_reactions_stats_empty)
    val total = NumberFormat.getIntegerInstance().format(doc.stats.values.sumOf { it.count })
    return if (doc.resetAt > 0) {
        stringResource(R.string.chagai_reactions_stats_since_reset, total, doc.stats.size, DateFormat.getDateInstance().format(Date(doc.resetAt)))
    } else {
        stringResource(R.string.chagai_reactions_stats_summary, total, doc.stats.size)
    }
}

@Composable
private fun EmojiText(emoji: String, size: Int) {
    Text(
        text = emoji,
        style = ElementTheme.typography.fontBodyLgRegular.copy(fontSize = size.sp),
        textAlign = TextAlign.Center,
        modifier = Modifier.size(40.dp),
    )
}

@Composable
private fun SupportingText(text: String, modifier: Modifier = Modifier) {
    Text(text = text, style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary, modifier = modifier)
}

@Composable
private fun EmojiStrip(emojis: List<String>, size: Int, onClick: ((String) -> Unit)?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        emojis.forEach { emoji ->
            Box(
                modifier = Modifier
                    .size((size * 1.6).dp)
                    .then(if (onClick != null) Modifier.clickable { onClick(emoji) } else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(emoji, style = ElementTheme.typography.fontBodyLgRegular.copy(fontSize = size.sp))
            }
        }
    }
}

@Composable
private fun PickRow(
    index: Int,
    emoji: String,
    isFirst: Boolean,
    isLast: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onRemove: () -> Unit,
) {
    ListItem(
        leadingContent = ListItemContent.Custom {
            EmojiText(emoji, 26)
        },
        content = { Text(stringResource(R.string.chagai_reactions_pick_position, index + 1)) },
        trailingContent = ListItemContent.Custom {
            Row {
                IconButton(onClick = onUp, enabled = !isFirst) {
                    Icon(imageVector = CompoundIcons.ArrowUp(), contentDescription = stringResource(R.string.chagai_reactions_move_up))
                }
                IconButton(onClick = onDown, enabled = !isLast) {
                    Icon(imageVector = CompoundIcons.ArrowDown(), contentDescription = stringResource(R.string.chagai_reactions_move_down))
                }
                IconButton(onClick = onRemove) {
                    Icon(imageVector = CompoundIcons.Delete(), contentDescription = stringResource(R.string.chagai_reactions_remove))
                }
            }
        },
    )
}

internal fun <T> List<T>.move(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices || from == to) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

private fun ReactionsMode.title() = when (this) {
    ReactionsMode.SMART -> R.string.chagai_reactions_mode_smart
    ReactionsMode.PICKS -> R.string.chagai_reactions_mode_picks
    ReactionsMode.MOST_USED -> R.string.chagai_reactions_mode_most_used
    ReactionsMode.RECENT -> R.string.chagai_reactions_mode_recent
}

private fun ReactionsMode.description() = when (this) {
    ReactionsMode.SMART -> R.string.chagai_reactions_mode_smart_description
    ReactionsMode.PICKS -> R.string.chagai_reactions_mode_picks_description
    ReactionsMode.MOST_USED -> R.string.chagai_reactions_mode_most_used_description
    ReactionsMode.RECENT -> R.string.chagai_reactions_mode_recent_description
}
