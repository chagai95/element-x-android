/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.emoji.impl.chagai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import io.element.android.compound.colors.SemanticColorsLightDark
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.designsystem.theme.ElementThemeApp
import io.element.android.libraries.di.AppScope
import io.element.android.libraries.emoji.api.recentemojis.GetRecentEmojis
import io.element.android.libraries.emoji.impl.EmojibaseProvider
import io.element.android.libraries.emoji.impl.picker.DefaultEmojiPickerPresenter
import io.element.android.libraries.emoji.impl.picker.DefaultEmojiPickerRenderer
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList

/**
 * Fork (chagai.19): Settings → Reactions. Started from the Settings screen (outside the session
 * graph), so it edits the process-wide [EmojiFavoritesStore]; the session's
 * [EmojiFavoritesSync] writes the change to account data a few seconds later (or, if no session
 * is running, on the next one).
 */
class ReactionsSettingsActivity : ComponentActivity() {
    @Inject lateinit var appPreferencesStore: AppPreferencesStore

    @Inject lateinit var featureFlagService: FeatureFlagService

    @Inject lateinit var buildMeta: BuildMeta

    @Inject lateinit var emojibaseProvider: EmojibaseProvider

    @Inject lateinit var dispatchers: CoroutineDispatchers

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        bindings<ReactionsSettingsBindings>().inject(this)
        val store = EmojiFavoritesStore.get(this)

        setContent {
            ElementThemeApp(
                appPreferencesStore = appPreferencesStore,
                featureFlagService = featureFlagService,
                compoundLight = SemanticColorsLightDark.default.light,
                compoundDark = SemanticColorsLightDark.default.dark,
                buildMeta = buildMeta,
            ) {
                val doc by store.doc.collectAsState()
                // Emojibase's own forms, so "❤" counted from WhatsApp shows as "❤️" (normally the session already loaded them).
                val canonicalReady by produceState(store.canonical.isNotEmpty()) {
                    if (!value) {
                        runCatching { store.canonical = emojibaseProvider.getStore().allEmojis.associate { EmojiKeys.normalise(it.unicode) to it.unicode } }
                        value = true
                    }
                }
                val preview = remember(doc, canonicalReady) { QuickRowOrder.order(doc, UPSTREAM_SUGGESTIONS, emptyList(), store::display) }
                ReactionsSettingsScreen(
                    doc = doc,
                    preview = preview,
                    display = store::display,
                    onBack = { finish() },
                    onMode = store::setMode,
                    onPicks = store::setPicks,
                    onReset = store::resetStats,
                    pickerSheet = { onPick ->
                        val presenter = remember {
                            DefaultEmojiPickerPresenter(
                                emojibaseProvider = emojibaseProvider,
                                getRecentEmojis = GetRecentEmojis {
                                    Result.success(store.doc.value.recent().map { store.display(it.emoji) }.toImmutableList())
                                },
                                coroutineDispatchers = dispatchers,
                            )
                        }
                        val pickerState = presenter.present()
                        DefaultEmojiPickerRenderer().Render(
                            state = pickerState,
                            onSelectEmoji = { onPick(it.unicode) },
                            selectedEmojis = remember(doc) { persistentSetOf<String>().addAll(doc.picks) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(480.dp),
                        )
                    },
                )
            }
        }
    }

    companion object {
        /** Upstream's fixed suggestions (DefaultActionListPresenter), the row's last resort. */
        val UPSTREAM_SUGGESTIONS = listOf("👍️", "👎️", "🔥", "❤️", "👏")
    }
}

@ContributesTo(AppScope::class)
interface ReactionsSettingsBindings {
    fun inject(activity: ReactionsSettingsActivity)
}
