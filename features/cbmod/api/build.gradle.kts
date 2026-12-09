/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
import extension.testCommonDependencies

plugins {
    id("io.element.android-compose-library")
}

android {
    namespace = "io.element.android.features.cbmod.api"
}

dependencies {
    // Fork (Matrix Chat): Connect Bern group moderation — who added / made admin whom, spam alerts,
    // and one tap to remove a person from all Connect Bern groups and delete their message.
    // Everything lives in this module; the notification, the long-press sheet, the member sheet and
    // Settings only call into it (one-line hooks). The server is his own (`/cbmod/`), the session
    // and its token come from the transcribe/translate hook (installed at session start).
    implementation(projects.features.transcribetranslate.api)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.uiStrings)
    implementation(projects.libraries.workmanager.api)
    implementation(libs.androidx.corektx)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.core)

    testCommonDependencies(libs)
}
