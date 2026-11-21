/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
plugins {
    id("io.element.android-compose-library")
}

android {
    namespace = "io.element.android.features.callreminders.api"
}

dependencies {
    implementation(projects.libraries.matrix.api)
    // The per-chat "Ring like a call" section is drawn with the app's own components, so it
    // looks like every other row of the room's notification settings.
    implementation(projects.libraries.designsystem)
    implementation(libs.androidx.corektx)
}
