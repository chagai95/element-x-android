/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
import extension.setupDependencyInjection

plugins {
    id("io.element.android-compose-library")
}

android {
    namespace = "io.element.android.features.transcribetranslate.impl"
}

setupDependencyInjection()

dependencies {
    api(projects.features.transcribetranslate.api)
    implementation(projects.libraries.architecture)
    implementation(projects.libraries.core)
    implementation(projects.libraries.designsystem)
    implementation(projects.libraries.di)
    implementation(projects.libraries.featureflag.api)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.preferences.api)
    implementation(projects.libraries.sessionStorage.api)
    implementation(projects.libraries.uiStrings)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.corektx)
}
