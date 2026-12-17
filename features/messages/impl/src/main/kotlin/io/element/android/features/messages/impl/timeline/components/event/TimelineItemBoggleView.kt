/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.timeline.components.event

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.timeline.chagai.boggle.BoggleRender
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemBoggleContent
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.ui.common.layout.ContentAvoidingLayoutData
import kotlinx.coroutines.delay

/**
 * Fork (Matrix Chat, "Boggle in the chat"): a Boggle event as plain text - a title line, the 4x4
 * board in monospace, a few status lines and, on a waiting game, a Ready button.
 */
@Composable
fun TimelineItemBoggleView(
    content: TimelineItemBoggleContent,
    onReadyClick: (gameId: String) -> Unit,
    onContentLayoutChange: (ContentAvoidingLayoutData) -> Unit,
    modifier: Modifier = Modifier,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val look = remember(content, now) { BoggleRender.look(content.event, content.game, content.me, content.names, now) }
    if (look.ticking) {
        LaunchedEffect(content) {
            while (true) {
                delay(1000)
                now = System.currentTimeMillis()
            }
        }
    }
    var sent by remember(look.readyGameId) { mutableStateOf(false) }
    Column(
        modifier = modifier.onSizeChanged { size ->
            onContentLayoutChange(ContentAvoidingLayoutData(contentWidth = size.width, contentHeight = size.height))
        },
    ) {
        Text(
            text = look.title,
            style = ElementTheme.typography.fontBodyMdMedium,
            color = ElementTheme.colors.textPrimary,
        )
        look.board?.let { rows ->
            Spacer(Modifier.height(6.dp))
            for (row in rows) {
                Text(
                    text = row,
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
                    color = ElementTheme.colors.textPrimary,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
        }
        for (line in look.lines) {
            Text(
                text = line,
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
        look.readyGameId?.let { gameId ->
            Spacer(Modifier.height(6.dp))
            Button(
                text = if (sent) "Sending…" else "Ready",
                enabled = !sent,
                size = ButtonSize.Small,
                onClick = {
                    sent = true
                    onReadyClick(gameId)
                },
            )
        }
    }
}
