/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api

import io.element.android.features.cbmod.api.model.CbJson
import io.element.android.features.cbmod.api.model.bool
import io.element.android.features.transcribetranslate.api.TtHook
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Fork (Matrix Chat): the "Connect Bern spam alerts" switch = global account data
 * `website.chagai.cbmod.settings` `{"spam_alerts": bool, "suspect_alerts": bool}`, shared with his
 * Cinny and read by the server before every alert (missing = on). Other keys (`suspect_alerts`)
 * are kept as they are.
 */
object CbSettings {
    /** Absent / unreadable = ON, as the server reads it (contract § 4). */
    const val DEFAULT_SPAM_ALERTS = true

    fun spamAlerts(json: String?): Boolean = CbJson.obj(json)?.bool("spam_alerts") ?: DEFAULT_SPAM_ALERTS

    /** The new account-data JSON: [current] with `spam_alerts` set, every other key untouched. */
    fun withSpamAlerts(current: String?, on: Boolean): String {
        val base = CbJson.obj(current) ?: JsonObject(emptyMap())
        return JsonObject(base + ("spam_alerts" to JsonPrimitive(on))).toString()
    }

    suspend fun read(): Boolean? {
        val s = TtHook.session?.takeIf { TtHook.isAvailable } ?: return null
        return runCatching { spamAlerts(s.getAccountData(CbMod.SETTINGS_TYPE)) }.getOrNull()
    }

    suspend fun write(on: Boolean): Boolean {
        val s = TtHook.session?.takeIf { TtHook.isAvailable } ?: return false
        val current = runCatching { s.getAccountData(CbMod.SETTINGS_TYPE) }.getOrNull()
        return s.setAccountData(CbMod.SETTINGS_TYPE, withSpamAlerts(current, on))
    }
}
