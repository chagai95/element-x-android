/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.libraries.push.impl.notifications.factories

import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.push.impl.notifications.factories.action.OpenLinkActionFactory
import io.element.android.libraries.push.impl.notifications.fixtures.aNotifiableMessageEvent
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

class OpenLinkActionFactoryTest : RobolectricTest() {
    private val reel = "https://www.instagram.com/reel/abc/?id=1"
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun `no link, no button`() {
        assertThat(OpenLinkActionFactory.create(context, listOf(aNotifiableMessageEvent()))).isNull()
        assertThat(OpenLinkActionFactory.create(context, emptyList())).isNull()
    }

    @Test
    fun `an Instagram link gives one Open link button`() {
        val action = OpenLinkActionFactory.create(context, listOf(aNotifiableMessageEvent().copy(instagramUrl = reel)))!!
        assertThat(action.title.toString()).isEqualTo("Open link")
        assertThat(action.actionIntent).isNotNull()
        val target = OpenLinkActionFactory.pick(listOf(aNotifiableMessageEvent().copy(instagramUrl = reel)))!!
        assertThat(target.url).isEqualTo(reel)
        assertThat(target.isInstagram).isTrue()
    }

    @Test
    fun `newest Instagram message wins, any room`() {
        val old = aNotifiableMessageEvent().copy(instagramUrl = "https://www.instagram.com/p/old/")
        val new = aNotifiableMessageEvent().copy(instagramUrl = reel)
        assertThat(OpenLinkActionFactory.pick(listOf(old, aNotifiableMessageEvent(), new))!!.url).isEqualTo(reel)
    }

    @Test
    fun `callbot call link keeps its Open call button and wins`() {
        val call = aNotifiableMessageEvent(senderId = UserId("@callbot:chagai.website")).copy(linkUrl = "https://meet.chagai.website/x")
        val ig = aNotifiableMessageEvent().copy(instagramUrl = reel)
        val target = OpenLinkActionFactory.pick(listOf(ig, call))!!
        assertThat(target.isInstagram).isFalse()
        assertThat(OpenLinkActionFactory.create(context, listOf(call))!!.title.toString()).isEqualTo("Open call")
    }
}
