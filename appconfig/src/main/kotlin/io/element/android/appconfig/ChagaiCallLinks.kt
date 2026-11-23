/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.appconfig

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Fork (Matrix Chat): **"Open call"** opens a Jitsi call link in a Jitsi *app*, not the browser.
 *
 * Order: his own Jitsi build ([JITSI_APPS] first: `org.jitsi.meet.chagai`, "Jitsi Meet (mic
 * release)", built from ~/android-build/jitsi-meet), then the stock Jitsi Meet app, then the
 * browser.
 *
 * Both Jitsi apps declare https intent filters **only for meet.jit.si** (and alpha/beta), so an
 * `https://meet.chagai.website/…` link with `setPackage` would match nothing. Both also register
 * the `org.jitsi.meet:` scheme, and the app's JS (`_fixURIStringScheme` in
 * react/features/base/util/uri.ts) turns `org.jitsi.meet://host/room#config…` back into
 * `https://host/room#config…` — any host, the `#config.…` overrides kept. So the link is handed
 * over as that scheme, to an explicit package.
 *
 * Pure parts ([isJitsiLink], [jitsiAppUri]) are unit-tested in callreminders (`CallLinksTest`).
 */
object ChagaiCallLinks {
    /** Tried in order. Keep in step with the `<queries>` in callreminders' manifest. */
    val JITSI_APPS: List<String> = listOf("org.jitsi.meet.chagai", "org.jitsi.meet")

    /** Jitsi servers whose links are calls: his own first, then the public ones the callbot has used. */
    val JITSI_HOSTS: Set<String> = setOf(
        "meet.chagai.website",
        "meet.ffmuc.net",
        "meet.jit.si",
        "alpha.jitsi.net",
        "beta.meet.jit.si",
        "8x8.vc",
    )

    private const val JITSI_SCHEME = "org.jitsi.meet"

    fun isJitsiLink(url: String?): Boolean {
        url ?: return false
        val m = Regex("""^https?://([^/?#:]+)""", RegexOption.IGNORE_CASE).find(url.trim()) ?: return false
        return m.groupValues[1].lowercase() in JITSI_HOSTS
    }

    /** `https://meet.chagai.website/room#config.x=1` → `org.jitsi.meet://meet.chagai.website/room#config.x=1`. */
    fun jitsiAppUri(url: String): String? {
        if (!isJitsiLink(url)) return null
        return url.trim().replaceFirst(Regex("""^https?://""", RegexOption.IGNORE_CASE), "$JITSI_SCHEME://")
    }

    /**
     * The intent that opens [url]: a Jitsi app for a Jitsi link when one is installed, else the
     * browser (an ordinary VIEW of the original link). Never null; always NEW_TASK.
     */
    fun openIntent(context: Context, url: String): Intent {
        jitsiAppUri(url)?.let { appUri ->
            for (pkg in JITSI_APPS) {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(appUri))
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                    .setPackage(pkg)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (intent.resolveActivity(context.packageManager) != null) return intent
            }
        }
        return Intent(Intent.ACTION_VIEW, Uri.parse(url.trim()))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
