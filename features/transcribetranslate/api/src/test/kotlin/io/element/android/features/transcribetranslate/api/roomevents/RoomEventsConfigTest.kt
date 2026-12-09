/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.roomevents

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test

/** The per-chat switch, shared with his Cinny (room account data `website.chagai.timeline`). */
class RoomEventsConfigTest {
    @Test
    fun `the event type is the one agreed with Cinny`() {
        assertThat(RoomEventsConfig.ROOM_TYPE).isEqualTo("website.chagai.timeline")
    }

    @Test
    fun `a chat without the setting hides events`() {
        assertThat(RoomEventsConfig.parseShowEvents(null)).isFalse()
        assertThat(RoomEventsConfig.parseShowEvents("")).isFalse()
        assertThat(RoomEventsConfig.parseShowEvents("{}")).isFalse()
        assertThat(RoomEventsConfig.parseShowEvents("not json")).isFalse()
        assertThat(RoomEventsConfig.parseShowEvents("[true]")).isFalse()
        assertThat(RoomEventsConfig.parseShowEvents("""{"show_events":"true"}""")).isFalse()
        assertThat(RoomEventsConfig.parseShowEvents("""{"show_events":1}""")).isFalse()
        assertThat(RoomEventsConfig.parseShowEvents("""{"show_events":false}""")).isFalse()
    }

    @Test
    fun `only a JSON true shows events`() {
        assertThat(RoomEventsConfig.parseShowEvents("""{"show_events":true}""")).isTrue()
        assertThat(RoomEventsConfig.parseShowEvents("""{"other":1,"show_events":true}""")).isTrue()
    }

    @Test
    fun `writing keeps the other fields and round-trips`() {
        val written = RoomEventsConfig.showEventsJson("""{"other":"x","show_events":false}""", true)
        val obj = Json.parseToJsonElement(written).jsonObject
        assertThat(obj["other"].toString()).isEqualTo("\"x\"")
        assertThat(RoomEventsConfig.parseShowEvents(written)).isTrue()
        assertThat(RoomEventsConfig.parseShowEvents(RoomEventsConfig.showEventsJson(written, false))).isFalse()
        assertThat(RoomEventsConfig.showEventsJson(null, true)).isEqualTo("""{"show_events":true}""")
        assertThat(RoomEventsConfig.showEventsJson("garbage", false)).isEqualTo("""{"show_events":false}""")
    }
}
