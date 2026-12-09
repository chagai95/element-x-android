/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.cbmod.api.notification

import android.content.Context
import io.element.android.features.cbmod.api.CbAccess
import io.element.android.features.cbmod.api.CbMod
import io.element.android.features.cbmod.api.CbModApi
import io.element.android.features.cbmod.api.CbModRules
import io.element.android.features.cbmod.api.model.CbAlert
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/**
 * Fork (Matrix Chat): is this pushed message a spam alert? Used while the notification is being
 * built. Only messages of the alert room are looked at (its id from the server, else its name), and
 * only for an account the server lets in; then the event is read from the homeserver (the push only
 * carries the plain text) and its `website.chagai.cbmod.alert` part parsed. At most ~6 s; anything
 * missing or failing = a normal notification without the button.
 */
object CbAlerts {
    suspend fun find(context: Context, roomId: String, eventId: String, roomName: String?): CbAlert? {
        CbMod.init(context)
        if (CbMod.userId == null || CbMod.access.value == CbAccess.FORBIDDEN) return null
        if (!CbModRules.mayBeAlertRoom(roomId, roomName, CbMod.alertRoomId)) return null
        return try {
            withTimeoutOrNull(6_000L) {
                if (CbMod.access.value == CbAccess.UNKNOWN) CbMod.refresh(force = true)
                if (!CbMod.isVisible) return@withTimeoutOrNull null
                val alert = CbAlert.fromEventJson(CbMod.api().rawEvent(roomId, eventId))
                Timber.tag("CbMod").i("CBMOD step=alert-push found=%s", alert != null)
                alert
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: CbModApi.HttpError) {
            Timber.tag("CbMod").w("CBMOD step=alert-push code=%d", e.code)
            null
        } catch (e: Exception) {
            Timber.tag("CbMod").w("CBMOD step=alert-push error=%s", e.javaClass.simpleName)
            null
        }
    }
}
