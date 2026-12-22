/*
 * Copyright 2026 Chagai (Matrix Chat fork of Element X).
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.notifications.channels.chagai

import android.app.NotificationChannel
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import com.google.common.truth.Truth.assertThat
import io.element.android.features.enterprise.test.FakeEnterpriseService
import io.element.android.libraries.preferences.api.store.NotificationSound
import io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore
import io.element.android.libraries.push.impl.notifications.channels.CALL_NOTIFICATION_CHANNEL_ID
import io.element.android.libraries.push.impl.notifications.channels.DefaultNotificationChannels
import io.element.android.libraries.push.impl.notifications.channels.NOISY_NOTIFICATION_CHANNEL_ID_BASE
import io.element.android.libraries.push.impl.notifications.channels.RINGING_CALL_NOTIFICATION_CHANNEL_ID_BASE
import io.element.android.services.toolbox.test.strings.FakeStringProvider
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Config(sdk = [Build.VERSION_CODES.TIRAMISU])
class NoVibrateMessagesTest : RobolectricTest() {
    private fun channel(id: String, importance: Int = NotificationManagerCompat.IMPORTANCE_DEFAULT, sound: String? = null) =
        mockk<NotificationChannel>(relaxed = true) {
            every { this@mockk.id } returns id
            every { this@mockk.importance } returns importance
            every { this@mockk.sound } returns sound?.toUri()
            every { audioAttributes } returns null
        }

    private fun build(manager: NotificationManagerCompat) = DefaultNotificationChannels(
        notificationManager = manager,
        stringProvider = FakeStringProvider(),
        context = RuntimeEnvironment.getApplication(),
        enterpriseService = FakeEnterpriseService(),
        appPreferencesStore = InMemoryAppPreferencesStore(messageSound = NotificationSound.ElementDefault),
        coroutineDispatchers = io.element.android.libraries.core.coroutine.CoroutineDispatchers.Default,
    )

    @Test
    fun `message channel id is new and not in the legacy family`() {
        assertThat(NOISY_NOTIFICATION_CHANNEL_ID_BASE).isEqualTo(NoVibrateMessages.NOISY_BASE)
        assertThat(NoVibrateMessages.isLegacyNoisy(NOISY_NOTIFICATION_CHANNEL_ID_BASE)).isFalse()
        assertThat(NoVibrateMessages.isLegacyNoisy("${NOISY_NOTIFICATION_CHANNEL_ID_BASE}_v3")).isFalse()
        assertThat(NoVibrateMessages.isLegacyNoisy("DEFAULT_NOISY_NOTIFICATION_CHANNEL_ID_V2")).isTrue()
        assertThat(NoVibrateMessages.isLegacyNoisy("DEFAULT_NOISY_NOTIFICATION_CHANNEL_ID_V2_v4")).isTrue()
        assertThat(NoVibrateMessages.isLegacyNoisy(CALL_NOTIFICATION_CHANNEL_ID)).isFalse()
        assertThat(NoVibrateMessages.isLegacyNoisy(RINGING_CALL_NOTIFICATION_CHANNEL_ID_BASE)).isFalse()
    }

    @Test
    fun `importance worth keeping`() {
        assertThat(NoVibrateMessages.importanceToKeep(NotificationManagerCompat.IMPORTANCE_HIGH)).isEqualTo(NotificationManagerCompat.IMPORTANCE_HIGH)
        assertThat(NoVibrateMessages.importanceToKeep(NotificationManagerCompat.IMPORTANCE_LOW)).isEqualTo(NotificationManagerCompat.IMPORTANCE_LOW)
        assertThat(NoVibrateMessages.importanceToKeep(NotificationManagerCompat.IMPORTANCE_NONE)).isNull()
        assertThat(NoVibrateMessages.importanceToKeep(NotificationManagerCompat.IMPORTANCE_UNSPECIFIED)).isNull()
    }

    @Test
    fun `carriedFrom picks the newest legacy channel`() {
        val carried = NoVibrateMessages.carriedFrom(
            listOf(
                channel("DEFAULT_NOISY_NOTIFICATION_CHANNEL_ID_V2", NotificationManagerCompat.IMPORTANCE_DEFAULT, "content://old"),
                channel("DEFAULT_NOISY_NOTIFICATION_CHANNEL_ID_V2_v2", NotificationManagerCompat.IMPORTANCE_HIGH, "content://newer"),
                channel(CALL_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_MAX),
            )
        )
        assertThat(carried?.importance).isEqualTo(NotificationManagerCompat.IMPORTANCE_HIGH)
        assertThat(carried?.sound).isEqualTo("content://newer".toUri())
        assertThat(NoVibrateMessages.carriedFrom(listOf(channel(CALL_NOTIFICATION_CHANNEL_ID)))).isNull()
    }

    @Test
    fun `first start migrates - old channel deleted, new one silent-vibration with the kept importance and tone`() {
        val created = mutableListOf<NotificationChannelCompat>()
        val manager = mockk<NotificationManagerCompat>(relaxed = true) {
            every { notificationChannels } returns listOf(
                channel("DEFAULT_NOISY_NOTIFICATION_CHANNEL_ID_V2_v1", NotificationManagerCompat.IMPORTANCE_HIGH, "content://tone"),
                channel(CALL_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH),
            )
            every { createNotificationChannel(capture(created)) } returns Unit
        }
        val channels = build(manager)

        verify { manager.deleteNotificationChannel("DEFAULT_NOISY_NOTIFICATION_CHANNEL_ID_V2_v1") }
        verify(exactly = 0) { manager.deleteNotificationChannel(CALL_NOTIFICATION_CHANNEL_ID) }
        val noisyId = channels.getChannelIdForTest()
        assertThat(noisyId).startsWith(NoVibrateMessages.NOISY_BASE)
        val noisy = created.single { it.id == noisyId }
        assertThat(noisy.shouldVibrate()).isFalse()
        assertThat(noisy.importance).isEqualTo(NotificationManagerCompat.IMPORTANCE_HIGH)
        assertThat(noisy.sound).isEqualTo("content://tone".toUri())
        // Calls keep vibrating.
        assertThat(created.single { it.id == CALL_NOTIFICATION_CHANNEL_ID }.shouldVibrate()).isTrue()
        assertThat(created.single { it.id.startsWith(RINGING_CALL_NOTIFICATION_CHANNEL_ID_BASE) }.shouldVibrate()).isTrue()
    }

    @Test
    fun `fresh install - message channel does not vibrate, default importance`() {
        val created = mutableListOf<NotificationChannelCompat>()
        val manager = mockk<NotificationManagerCompat>(relaxed = true) {
            every { notificationChannels } returns emptyList()
            every { createNotificationChannel(capture(created)) } returns Unit
        }
        build(manager)
        val noisy = created.single { it.id == NoVibrateMessages.NOISY_BASE }
        assertThat(noisy.shouldVibrate()).isFalse()
        assertThat(noisy.importance).isEqualTo(NotificationManagerCompat.IMPORTANCE_DEFAULT)
        assertThat(noisy.sound).isNotNull()
    }

    @Test
    fun `changing the tone keeps a raised importance and still no vibration`() {
        val created = mutableListOf<NotificationChannelCompat>()
        val current = channel(NoVibrateMessages.NOISY_BASE, NotificationManagerCompat.IMPORTANCE_HIGH)
        val manager = mockk<NotificationManagerCompat>(relaxed = true) {
            every { notificationChannels } returns emptyList()
            every { getNotificationChannel(NoVibrateMessages.NOISY_BASE) } returns current
            every { createNotificationChannel(capture(created)) } returns Unit
        }
        val channels = build(manager)
        channels.recreateNoisyChannel(NotificationSound.ElementFade, version = 2)
        val recreated = created.single { it.id == "${NoVibrateMessages.NOISY_BASE}_v2" }
        assertThat(recreated.importance).isEqualTo(NotificationManagerCompat.IMPORTANCE_HIGH)
        assertThat(recreated.shouldVibrate()).isFalse()
    }
}
