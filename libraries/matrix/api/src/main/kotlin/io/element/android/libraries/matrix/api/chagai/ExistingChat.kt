/*
 * Fork (Matrix Chat): find the one-to-one chat that ALREADY exists with a person.
 * See docs/chagai/OPEN-CHAT.md.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 */

package io.element.android.libraries.matrix.api.chagai

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The outcome of looking for the existing one-to-one chat with a person. Never creates a room. */
sealed interface ExistingChat {
    data class Found(val roomId: RoomId) : ExistingChat

    /** Looked everywhere, there is no (single, certain) chat with this person. */
    data object None : ExistingChat

    /** Could not look (offline, server error). Nothing is known. */
    data object Unknown : ExistingChat
}

/**
 * Finds the existing one-to-one chat with [UserId], bridged chats included. It only ever reads:
 * a wrong chat is worse than none, so anything unclear is [ExistingChat.None].
 */
interface ExistingChatFinder {
    suspend fun find(userId: UserId): ExistingChat
}

/** What [ExistingChatSearch] needs from the outside world. All of it is read-only. */
interface ExistingChatSource {
    /** Ids of the rooms the account shares with [target] (both joined), or null when the server cannot say. */
    suspend fun sharedRooms(target: String): List<String>?

    /** Number of joined members of a room, or null when unknown. */
    suspend fun joinedCount(roomId: String): Long?

    /** The full current state of a room as the JSON array of `GET /rooms/{id}/state`, or null (not joined, error). */
    suspend fun roomState(roomId: String): String?

    /** The account's `m.direct` account data as JSON, or null. */
    suspend fun directChats(): String?
}

/** What matters about one room, read from its state events. */
data class ChatRoomFacts(
    /** user id → membership ("join", "invite", "leave", "ban", "knock"). */
    val members: Map<String, String>,
    /** The room is a portal of a bridge (it has an `m.bridge` event). */
    val bridged: Boolean,
    /** The bridge says this portal is a private one-to-one chat. */
    val bridgeDm: Boolean,
    /** The remote ids of the bridge channel(s), normalised with [ExistingChatLogic.channelKey]. */
    val channels: Set<String>,
    /** Bridge bots and other service members: not people. */
    val bots: Set<String>,
    /** A member event carries `is_direct: true` (how a plain Matrix direct chat is created). */
    val directFlag: Boolean,
)

object ExistingChatLogic {
    /** A real contact never shares more rooms than this; one of the account's own bridge puppets does. */
    const val MAX_SHARED_ROOMS = 150

    /** Me + the person + the bridge bot + (on most bridges) my own puppet. */
    const val MAX_CHAT_MEMBERS = 5L

    /** How many small shared rooms are looked into, smallest first. */
    const val MAX_ROOMS_TO_INSPECT = 12

    private val json = Json { ignoreUnknownKeys = true }

    fun parseState(stateJson: String): ChatRoomFacts? {
        val events = runCatching { json.parseToJsonElement(stateJson) as? JsonArray }.getOrNull() ?: return null
        val members = HashMap<String, String>()
        val channels = HashSet<String>()
        val bots = HashSet<String>()
        var bridged = false
        var bridgeDm = false
        var directFlag = false
        for (element in events) {
            val event = element as? JsonObject ?: continue
            val content = event["content"] as? JsonObject ?: continue
            when (event.string("type")) {
                "m.room.member" -> {
                    val user = event.string("state_key") ?: continue
                    val membership = content.string("membership") ?: continue
                    members[user] = membership
                    if ((content["is_direct"] as? JsonPrimitive)?.content == "true") directFlag = true
                }
                "m.bridge", "uk.half-shot.bridge" -> {
                    bridged = true
                    if (content.string("com.beeper.room_type") == "dm" || content.string("com.beeper.room_type.v2") == "dm") bridgeDm = true
                    (content["channel"] as? JsonObject)?.string("id")?.let { channels.add(channelKey(it)) }
                    content.string("bridgebot")?.let { bots.add(it) }
                }
                "io.element.functional_members" -> {
                    (content["service_members"] as? JsonArray)?.forEach { member ->
                        (member as? JsonPrimitive)?.takeIf { it.isString }?.let { bots.add(it.content) }
                    }
                }
            }
        }
        return ChatRoomFacts(members, bridged, bridgeDm, channels, bots, directFlag)
    }

    /**
     * The id a bridge gives a person on the other network, taken from the puppet's Matrix id:
     * `@whatsapp_41791234567:server` → `41791234567`, `@whatsapp_lid-123:server` → `123`,
     * `@signal_<uuid>:server` → `<uuid>`. Null for a plain Matrix user.
     */
    fun remoteId(userId: String): String? {
        val localpart = userId.removePrefix("@").substringBefore(':')
        val id = localpart.substringAfter('_', missingDelimiterValue = "")
        return id.removePrefix("lid-").takeIf { it.isNotEmpty() }
    }

    /** `123@lid` / `4179…@s.whatsapp.net` → the digits, Telegram's `user:123` → `123`, anything else unchanged. */
    fun channelKey(channelId: String): String = channelId.removePrefix("user:").substringBefore('@')

    /**
     * Is this room the one-to-one chat of [me] with [target]?
     *
     * @param viaDirectList the room was named by the account's own direct-chat list for exactly
     * [target], which the bridge wrote. Then a person who is no longer in the room still counts:
     * WhatsApp moved every private chat from the phone-number puppet to the "LID" puppet and the
     * old one left, but the list still points the old id at the right room.
     */
    fun isChatWith(facts: ChatRoomFacts, me: String, target: String, viaDirectList: Boolean): Boolean {
        if (facts.members[me] != "join") return false
        val people = facts.members.filter { (user, membership) ->
            (membership == "join" || membership == "invite") && user != me && user !in facts.bots
        }.keys
        val targetMembership = facts.members[target]
        if (facts.bridged) {
            if (!facts.bridgeDm) return false
            if (target in people) {
                // Most bridges also keep my own puppet in my private chats. The person the chat is
                // WITH is the only other one, or the one the bridge names as the channel.
                return people.size == 1 || remoteId(target)?.let { it in facts.channels } == true
            }
            return viaDirectList && targetMembership != null && people.size == 1
        }
        if (viaDirectList) return targetMembership == "join" || targetMembership == "invite" || targetMembership == "leave"
        return facts.directFlag && people.size == 1 && target in people
    }

    /** The rooms the direct-chat list names for exactly [target], newest last. */
    fun directRoomsFor(directChatsJson: String?, target: String): List<String> {
        directChatsJson ?: return emptyList()
        val parsed = runCatching { json.parseToJsonElement(directChatsJson) as? JsonObject }.getOrNull() ?: return emptyList()
        // Either the bare content or the whole account-data event, whichever the SDK hands out.
        val root = (parsed["content"] as? JsonObject)?.takeIf { parsed.string("type") == "m.direct" } ?: parsed
        return (root[target] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
}

/**
 * The search itself, free of Android and of the network so it can be tested:
 * 1. the rooms shared with the person → the small ones → the one that is a private chat with them;
 * 2. else the rooms the direct-chat list names for them (plain Matrix chats, and WhatsApp people
 *    met under their old phone-number id).
 * Exactly one room must qualify.
 */
class ExistingChatSearch(private val source: ExistingChatSource) {
    suspend fun find(me: String, target: String): ExistingChat {
        if (me == target) return ExistingChat.None
        val shared = source.sharedRooms(target)
        if (shared != null && shared.size <= ExistingChatLogic.MAX_SHARED_ROOMS) {
            val small = shared.distinct()
                .mapNotNull { roomId -> source.joinedCount(roomId)?.let { roomId to it } }
                .filter { it.second <= ExistingChatLogic.MAX_CHAT_MEMBERS }
                .sortedBy { it.second }
                .take(ExistingChatLogic.MAX_ROOMS_TO_INSPECT)
                .map { it.first }
            val hits = small.filter { qualifies(it, me, target, viaDirectList = false) }
            if (hits.size == 1) return ExistingChat.Found(RoomId(hits.single()))
            if (hits.size > 1) return ExistingChat.None
        }
        val direct = ExistingChatLogic.directRoomsFor(source.directChats(), target).distinct().takeLast(ExistingChatLogic.MAX_ROOMS_TO_INSPECT)
        val hits = direct.filter { qualifies(it, me, target, viaDirectList = true) }
        return when {
            hits.size == 1 -> ExistingChat.Found(RoomId(hits.single()))
            hits.isEmpty() && shared == null -> ExistingChat.Unknown
            else -> ExistingChat.None
        }
    }

    private suspend fun qualifies(roomId: String, me: String, target: String, viaDirectList: Boolean): Boolean {
        val facts = source.roomState(roomId)?.let(ExistingChatLogic::parseState) ?: return false
        return ExistingChatLogic.isChatWith(facts, me, target, viaDirectList)
    }
}
