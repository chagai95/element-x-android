/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.pushproviders.firebase

object FirebaseConfig {
    /**
     * It is the push gateway for firebase.
     * Note: pusher_http_url should have path '/_matrix/push/v1/notify' -->
     */
    // Chagai fork: Chagai's own Sygnal (it holds the FCM key for website.chagai.matrixchat);
    // matrix.org's Sygnal only knows Element's own Firebase project. See docs/chagai/PUSH.md.
    const val PUSHER_HTTP_URL: String = "https://mx.chagai.website/sygnal/_matrix/push/v1/notify"

    const val INDEX = 0
    const val NAME = "Firebase"
}
