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
    namespace = "io.element.android.features.transcribetranslate.api"
}

dependencies {
    // Fork (Matrix Chat, chagai.22): voice-message transcripts and message translation from his
    // own server, like his Cinny web app. Everything lives in this module; the timeline, the
    // action sheet, room details and Settings only call into it (one-line hooks).
    implementation(projects.appconfig)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.uiStrings)
    implementation(libs.androidx.corektx)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.core)

    testCommonDependencies(libs)
}
