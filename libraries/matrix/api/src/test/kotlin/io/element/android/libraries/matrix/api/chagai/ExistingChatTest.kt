/*
 * Fork (Matrix Chat).
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 */

package io.element.android.libraries.matrix.api.chagai

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * The room shapes below are the real ones of the bridges on chagai.website (2026-11-26), with
 * made-up ids: what `GET /rooms/{id}/state` returns for a WhatsApp / Telegram private chat, a
 * WhatsApp group, and a plain Matrix direct chat.
 */
class ExistingChatTest {
    private val me = "@me:example.org"
    private val waBot = "@whatsappbot:example.org"
    private val annaLid = "@whatsapp_lid-208000000000001:example.org"
    private val annaPhone = "@whatsapp_41790000001:example.org"
    private val myWaPuppet = "@whatsapp_41760000000:example.org"

    private fun member(user: String, membership: String, extra: String = "") =
        """{"type":"m.room.member","state_key":"$user","content":{"membership":"$membership"$extra}}"""

    private fun bridge(protocol: String, channel: String, bot: String, dm: Boolean, type: String = "m.bridge") =
        """{"type":"$type","state_key":"example.org/$protocol","content":{"channel":{"id":"$channel"},"bridgebot":"$bot","protocol":{"id":"$protocol"}""" +
            (if (dm) ""","com.beeper.room_type":"dm","com.beeper.room_type.v2":"dm"""" else "") + "}}"

    private fun functional(vararg bots: String) =
        """{"type":"io.element.functional_members","state_key":"","content":{"service_members":[${bots.joinToString(",") { "\"$it\"" }}]}}"""

    private fun state(vararg events: String) = events.joinToString(",", "[", "]")

    /** His private WhatsApp chat with Anna after the bridge moved it to the LID id: the phone-number puppet left. */
    private val annaChat = state(
        """{"type":"m.room.create","state_key":"","content":{"room_version":"12"}}""",
        bridge("whatsapp", "208000000000001@lid", waBot, dm = true),
        bridge("whatsapp", "208000000000001@lid", waBot, dm = true, type = "uk.half-shot.bridge"),
        functional(waBot),
        member(me, "join", ""","fi.mau.double_puppet_source":"mautrix-whatsapp""""),
        member(annaPhone, "leave", ""","reason":"Migrating to LIDs""""),
        member(annaLid, "join"),
        member(waBot, "join"),
        """{"type":"m.room.name","state_key":"","content":{"name":"Anna (WA)"}}""",
    )

    private fun waGroup(vararg people: String) = state(
        bridge("whatsapp", "120363000000000001@g.us", waBot, dm = false),
        member(me, "join"),
        member(waBot, "join"),
        *people.map { member(it, "join") }.toTypedArray(),
    )

    private class FakeSource(
        val shared: List<String>?,
        val counts: Map<String, Long> = emptyMap(),
        val states: Map<String, String> = emptyMap(),
        val direct: String? = null,
    ) : ExistingChatSource {
        val stateRequests = mutableListOf<String>()
        override suspend fun sharedRooms(target: String) = shared
        override suspend fun joinedCount(roomId: String) = counts[roomId]
        override suspend fun roomState(roomId: String): String? {
            stateRequests += roomId
            return states[roomId]
        }
        override suspend fun directChats() = direct
    }

    private suspend fun find(source: ExistingChatSource, target: String) = ExistingChatSearch(source).find(me, target)

    @Test
    fun `LID ghost tapped in a group - finds the private chat among 17 shared rooms`() = runTest {
        val groups = (1..16).map { "!group$it:example.org" }
        val source = FakeSource(
            shared = groups + "!anna:example.org",
            counts = groups.associateWith { 300L } + ("!anna:example.org" to 3L),
            states = mapOf("!anna:example.org" to annaChat),
            // What the account's list really looks like: only the OLD phone-number id points at the room.
            direct = """{"$annaPhone":["!anna:example.org"]}""",
        )
        assertThat(find(source, annaLid)).isEqualTo(ExistingChat.Found(RoomId("!anna:example.org")))
        // The big groups are never downloaded.
        assertThat(source.stateRequests).containsExactly("!anna:example.org")
    }

    @Test
    fun `phone-number ghost tapped - the chat moved to the LID id - found through the direct-chat list`() = runTest {
        val source = FakeSource(
            // She is in one group under her phone-number id; the private chat no longer contains that id.
            shared = listOf("!group1:example.org"),
            counts = mapOf("!group1:example.org" to 120L),
            states = mapOf("!anna:example.org" to annaChat),
            direct = """{"$annaPhone":["!dead-old-room:example.org","!anna:example.org"]}""",
        )
        assertThat(find(source, annaPhone)).isEqualTo(ExistingChat.Found(RoomId("!anna:example.org")))
    }

    @Test
    fun `ghost with no private chat - none, even with a small shared group`() = runTest {
        val stranger = "@whatsapp_lid-208000000000099:example.org"
        val source = FakeSource(
            shared = listOf("!big:example.org", "!tiny:example.org"),
            counts = mapOf("!big:example.org" to 306L, "!tiny:example.org" to 3L),
            // A WhatsApp GROUP of just the two of us looks like a private chat by size, and is not one.
            states = mapOf("!tiny:example.org" to waGroup(stranger)),
            direct = "{}",
        )
        assertThat(find(source, stranger)).isEqualTo(ExistingChat.None)
    }

    @Test
    fun `normal Matrix user - found through the direct-chat list`() = runTest {
        val dave = "@dave:matrix.org"
        val chat = state(member(me, "join"), member(dave, "join"))
        val source = FakeSource(
            shared = listOf("!public:example.org", "!dave:example.org"),
            counts = mapOf("!public:example.org" to 4000L, "!dave:example.org" to 2L),
            states = mapOf("!dave:example.org" to chat),
            direct = """{"$dave":["!dave:example.org"]}""",
        )
        assertThat(find(source, dave)).isEqualTo(ExistingChat.Found(RoomId("!dave:example.org")))
    }

    @Test
    fun `normal Matrix user - a two-person room that is not a direct chat is not opened`() = runTest {
        val dave = "@dave:matrix.org"
        val source = FakeSource(
            shared = listOf("!project:example.org"),
            counts = mapOf("!project:example.org" to 2L),
            states = mapOf("!project:example.org" to state(member(me, "join"), member(dave, "join"))),
            direct = "{}",
        )
        assertThat(find(source, dave)).isEqualTo(ExistingChat.None)
        // …but one created as a direct chat is, even when the list forgot it.
        val flagged = FakeSource(
            shared = listOf("!dm:example.org"),
            counts = mapOf("!dm:example.org" to 2L),
            states = mapOf("!dm:example.org" to state(member(me, "join"), member(dave, "join", ""","is_direct":true"""))),
        )
        assertThat(find(flagged, dave)).isEqualTo(ExistingChat.Found(RoomId("!dm:example.org")))
    }

    @Test
    fun `several candidate rooms - only the one the bridge names for this person counts`() = runTest {
        // The second account has no double puppet: its own WhatsApp puppet sits in every private chat.
        fun chatWith(other: String, channel: String) = state(
            bridge("whatsapp", channel, waBot, dm = true),
            functional(waBot),
            member(me, "join"),
            member(myWaPuppet, "join"),
            member(other, "join"),
            member(waBot, "join"),
        )
        val bob = "@whatsapp_lid-208000000000002:example.org"
        val states = mapOf(
            "!anna:example.org" to chatWith(annaLid, "208000000000001@lid"),
            "!bob:example.org" to chatWith(bob, "208000000000002@lid"),
            "!trio:example.org" to waGroup(annaLid, bob),
        )
        val counts = mapOf("!anna:example.org" to 4L, "!bob:example.org" to 4L, "!trio:example.org" to 4L)
        // Anna: three small shared rooms, one is her chat.
        val forAnna = FakeSource(shared = listOf("!trio:example.org", "!anna:example.org"), counts = counts, states = states)
        assertThat(find(forAnna, annaLid)).isEqualTo(ExistingChat.Found(RoomId("!anna:example.org")))
        // My own puppet is in BOTH private chats and is the partner of neither: nothing is opened.
        val forMyPuppet = FakeSource(shared = states.keys.toList(), counts = counts, states = states)
        assertThat(find(forMyPuppet, myWaPuppet)).isEqualTo(ExistingChat.None)
    }

    @Test
    fun `two private chats with the same person - none rather than a guess`() = runTest {
        val twin = state(bridge("whatsapp", "208000000000001@lid", waBot, dm = true), member(me, "join"), member(annaLid, "join"), member(waBot, "join"))
        val source = FakeSource(
            shared = listOf("!a:example.org", "!b:example.org"),
            counts = mapOf("!a:example.org" to 3L, "!b:example.org" to 3L),
            states = mapOf("!a:example.org" to twin, "!b:example.org" to twin),
            direct = """{"$annaLid":["!a:example.org"]}""",
        )
        assertThat(find(source, annaLid)).isEqualTo(ExistingChat.None)
    }

    @Test
    fun `telegram and signal - my own puppet is in the chat too, the channel id tells who it is with`() = runTest {
        val tgBot = "@telegrambot:example.org"
        val friend = "@telegram_500000001:example.org"
        val mine = "@telegram_400000001:example.org"
        val chat = state(bridge("telegram", "user:500000001", tgBot, dm = true), member(me, "join"), member(friend, "join"), member(mine, "join"), member(tgBot, "join"))
        val source = FakeSource(shared = listOf("!tg:example.org"), counts = mapOf("!tg:example.org" to 4L), states = mapOf("!tg:example.org" to chat))
        assertThat(find(source, friend)).isEqualTo(ExistingChat.Found(RoomId("!tg:example.org")))
        assertThat(find(source, mine)).isEqualTo(ExistingChat.None)

        val uuid = "39a4fdb0-0000-4b38-9118-d1a000000001"
        val sgChat = state(
            bridge("signal", uuid, "@signalbot:example.org", dm = true),
            member(me, "join"),
            member("@signal_$uuid:example.org", "join"),
            member("@signal_30527cf1-0000-44d9-8c86-ef2000000002:example.org", "join"),
            member("@signalbot:example.org", "join"),
        )
        val signal = FakeSource(shared = listOf("!sg:example.org"), counts = mapOf("!sg:example.org" to 4L), states = mapOf("!sg:example.org" to sgChat))
        assertThat(find(signal, "@signal_$uuid:example.org")).isEqualTo(ExistingChat.Found(RoomId("!sg:example.org")))
    }

    @Test
    fun `a puppet that shares hundreds of rooms is one of my own - nothing is inspected`() = runTest {
        val rooms = (1..400).map { "!r$it:example.org" }
        val source = FakeSource(shared = rooms, counts = rooms.associateWith { 4L }, direct = "{}")
        assertThat(find(source, myWaPuppet)).isEqualTo(ExistingChat.None)
        assertThat(source.stateRequests).isEmpty()
    }

    @Test
    fun `many small shared rooms - at most twelve are inspected, smallest first`() = runTest {
        val rooms = (1..40).map { "!r$it:example.org" }
        val source = FakeSource(
            shared = rooms + "!anna:example.org",
            counts = rooms.associateWith { 5L } + ("!anna:example.org" to 3L),
            states = rooms.associateWith { waGroup(annaLid) } + ("!anna:example.org" to annaChat),
        )
        assertThat(find(source, annaLid)).isEqualTo(ExistingChat.Found(RoomId("!anna:example.org")))
        assertThat(source.stateRequests).hasSize(ExistingChatLogic.MAX_ROOMS_TO_INSPECT)
        assertThat(source.stateRequests.first()).isEqualTo("!anna:example.org")
    }

    @Test
    fun `offline - unknown, not 'no chat' - and myself is never a chat`() = runTest {
        assertThat(find(FakeSource(shared = null, direct = null), annaLid)).isEqualTo(ExistingChat.Unknown)
        // The server cannot list shared rooms (older server) but the list knows the chat: still found.
        val listOnly = FakeSource(shared = null, states = mapOf("!anna:example.org" to annaChat), direct = """{"$annaPhone":["!anna:example.org"]}""")
        assertThat(find(listOnly, annaPhone)).isEqualTo(ExistingChat.Found(RoomId("!anna:example.org")))
        assertThat(find(FakeSource(shared = listOf("!x:example.org")), me)).isEqualTo(ExistingChat.None)
    }

    @Test
    fun `a room I am not in, a left person in a plain group, and broken answers are never a chat`() = runTest {
        val notJoined = state(bridge("whatsapp", "208000000000001@lid", waBot, dm = true), member(me, "leave"), member(annaLid, "join"))
        val facts = ExistingChatLogic.parseState(notJoined)!!
        assertThat(ExistingChatLogic.isChatWith(facts, me, annaLid, viaDirectList = true)).isFalse()
        // The direct-chat list names a bridged GROUP for her old id (stale list): refused.
        val group = ExistingChatLogic.parseState(waGroup(annaLid))!!
        assertThat(ExistingChatLogic.isChatWith(group, me, annaPhone, viaDirectList = true)).isFalse()
        // The old id never was in this private chat: refused, whatever the list says.
        val other = ExistingChatLogic.parseState(state(bridge("whatsapp", "208000000000002@lid", waBot, dm = true), member(me, "join"), member("@whatsapp_lid-208000000000002:example.org", "join")))!!
        assertThat(ExistingChatLogic.isChatWith(other, me, annaPhone, viaDirectList = true)).isFalse()
        assertThat(ExistingChatLogic.parseState("not json")).isNull()
        assertThat(ExistingChatLogic.parseState("""{"errcode":"M_FORBIDDEN"}""")).isNull()
        assertThat(ExistingChatLogic.directRoomsFor("not json", annaLid)).isEmpty()
        assertThat(ExistingChatLogic.directRoomsFor("""{"type":"m.direct","content":{"$annaLid":["!a:example.org"]}}""", annaLid)).containsExactly("!a:example.org")
        assertThat(ExistingChatLogic.directRoomsFor("""{"$annaLid":"oops"}""", annaLid)).isEmpty()
    }

    @Test
    fun `remote ids`() {
        assertThat(ExistingChatLogic.remoteId(annaLid)).isEqualTo("208000000000001")
        assertThat(ExistingChatLogic.remoteId(annaPhone)).isEqualTo("41790000001")
        assertThat(ExistingChatLogic.remoteId("@dave:matrix.org")).isNull()
        assertThat(ExistingChatLogic.channelKey("208000000000001@lid")).isEqualTo("208000000000001")
        assertThat(ExistingChatLogic.channelKey("41790000001@s.whatsapp.net")).isEqualTo("41790000001")
        assertThat(ExistingChatLogic.channelKey("user:500000001")).isEqualTo("500000001")
    }
}
