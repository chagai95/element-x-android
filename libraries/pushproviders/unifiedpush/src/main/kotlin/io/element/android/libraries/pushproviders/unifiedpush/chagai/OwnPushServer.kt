/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.pushproviders.unifiedpush.chagai

/**
 * Fork (Matrix Chat): his own ntfy server (docs/chagai/PUSH.md, "Own ntfy server").
 *
 * When the distributor hands out an endpoint on that server, the homeserver can post to that same
 * server's Matrix gateway directly, so no public relay (matrix.gateway.unifiedpush.org, ntfy.sh) sits
 * in between to refuse a message and get the pusher deleted. Any other endpoint (ntfy.sh, another
 * distributor) keeps the forced public gateway: our gateway would answer "rejected" for it, and
 * Synapse would delete the pusher.
 */
object OwnPushServer {
    const val BASE_URL = "https://matrix.chagai.website/"
    const val GATEWAY_URL = "https://matrix.chagai.website/_matrix/push/v1/notify"

    /** Our gateway for an endpoint on our server, else null (keep the usual resolution). */
    fun gatewayFor(endpointUrl: String): String? =
        GATEWAY_URL.takeIf { endpointUrl.trim().startsWith(BASE_URL, ignoreCase = true) }
}
