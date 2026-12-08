/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.detect

/**
 * Fork (Matrix Chat, chagai.36): when is the small "Translate" button shown under a message (or in
 * a transcript's row)? The same rule as his Cinny web app:
 *
 * 1. Off by default — only in a chat whose switch "Show Translate button in this chat" is on.
 * 2. And then only when the message is **surely** in a language he does not read
 *    ([Detection.isConfidentlyNoneOf]). A language he reads, too short, mixed, emoji-only, unsure,
 *    or not checked yet → no button.
 * 3. A translation that is already showing (or was just asked for from the long-press menu) keeps
 *    its row, whatever the switch and the language say.
 *
 * Long-press → Translate is not decided here: it is always offered (`ChagaiTranscribeTranslateActions`).
 */
object InlineTranslateRule {
    /** The "Translate" button itself. [detection] null = not checked yet. */
    fun showButton(switchOn: Boolean, detection: Detection?, readLanguages: Collection<String>): Boolean =
        switchOn && detection != null && detection.isConfidentlyNoneOf(readLanguages)

    /** The row under a text message: the button, or a translation that is showing / asked for. */
    fun showRow(button: Boolean, translationShowing: Boolean, askedFromMenu: Boolean): Boolean =
        button || translationShowing || askedFromMenu
}
