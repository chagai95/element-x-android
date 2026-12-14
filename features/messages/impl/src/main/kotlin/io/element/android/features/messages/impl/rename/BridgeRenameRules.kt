/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.rename

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Fork (Matrix Chat): rename a chat from the pencil next to its name — also in bridged chats where
 * he has no rights. Same spec as Cinny (`src/app/features/room-rename/bridgeRename.ts`) and FluffyChat.
 *
 * 1. He may already set `m.room.name` → set it.
 * 2. He may not, and one of his bridge bots is in the chat with more power than him → ask that
 *    bridge with its admin command `set-pl` (mautrix bridgev2), wait for the new power levels, then
 *    set the name. Sent from his bot chat (m.direct room with exactly him + the bot) as
 *    `<prefix> doin <portal> set-pl <me> <level>` so nothing shows in the contact's chat; without a
 *    bot chat in the portal as `<prefix> set-pl <me> <level>`. Commands are never bridged.
 * 3. No such bot → "you can't rename this chat".
 * Level asked: 100 when the bot is above 100 (9001 / room creator), else one below the bot.
 */
object BridgeRenameRules {
    val BRIDGE_BOTS: Map<String, String> = mapOf(
        "whatsappbot" to "!wa",
        "telegrambot" to "!tg",
        "signalbot" to "!signal",
        "messengerbot" to "!fb",
        "instagrambot" to "!ig",
        "linkedinbot" to "!linkedin",
        "msteamsbot" to "!msteams",
    )
    const val CREATOR_LEVEL = Long.MAX_VALUE

    data class PowerLevels(
        val users: Map<String, Long> = emptyMap(),
        val usersDefault: Long = 0,
        val events: Map<String, Long> = emptyMap(),
        val stateDefault: Long = 50,
        val present: Boolean = true,
    ) {
        companion object {
            val NONE = PowerLevels(stateDefault = 0, present = false)

            fun parse(json: String?): PowerLevels {
                if (json.isNullOrBlank()) return NONE
                val o = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return NONE
                fun longMap(key: String): Map<String, Long> = (o[key] as? JsonObject)?.mapNotNull { (k, v) ->
                    runCatching { v.jsonPrimitive.intOrNull?.toLong() }.getOrNull()?.let { k to it }
                }?.toMap().orEmpty()
                fun num(key: String, def: Long): Long = runCatching { o[key]?.jsonPrimitive?.intOrNull?.toLong() }.getOrNull() ?: def
                return PowerLevels(longMap("users"), num("users_default", 0), longMap("events"), num("state_default", 50))
            }
        }
    }

    data class BridgeBot(val botId: String, val prefix: String, val botLevel: Long)

    private fun localpart(userId: String) = userId.removePrefix("@").substringBefore(':')
    private fun server(userId: String) = userId.substringAfter(':')

    fun userLevel(pl: PowerLevels, userId: String, creators: Set<String> = emptySet()): Long =
        if (userId in creators) CREATOR_LEVEL else pl.users[userId] ?: pl.usersDefault

    fun nameLevel(pl: PowerLevels): Long = if (!pl.present) 0 else pl.events["m.room.name"] ?: pl.stateDefault

    fun canSetName(pl: PowerLevels, userId: String, creators: Set<String> = emptySet()): Boolean =
        userLevel(pl, userId, creators) >= nameLevel(pl)

    fun hasBridgeBot(joined: Collection<String>, me: String): Boolean =
        joined.any { BRIDGE_BOTS.containsKey(localpart(it)) && server(it) == server(me) }

    fun findBridgeBot(joined: Collection<String>, me: String, pl: PowerLevels, creators: Set<String> = emptySet()): BridgeBot? {
        val mine = userLevel(pl, me, creators)
        val need = nameLevel(pl)
        return joined.mapNotNull { id ->
            val prefix = BRIDGE_BOTS[localpart(id)] ?: return@mapNotNull null
            if (server(id) != server(me)) return@mapNotNull null
            val lvl = userLevel(pl, id, creators)
            if (lvl <= mine || lvl < need) null else BridgeBot(id, prefix, lvl)
        }.maxByOrNull { it.botLevel }
    }

    fun targetLevel(botLevel: Long, need: Long): Long =
        if (botLevel > 100) maxOf(100, need) else maxOf(need, botLevel - 1)

    fun setPlCommand(prefix: String, portalRoomId: String, me: String, level: Long, fromManagementRoom: Boolean): String =
        if (fromManagementRoom) "$prefix doin $portalRoomId set-pl $me $level" else "$prefix set-pl $me $level"

    fun pickManagementRoom(directRoomIds: List<String>?, botId: String, me: String, joinedOf: (String) -> Collection<String>?): String? =
        directRoomIds.orEmpty().firstOrNull { rid ->
            val j = joinedOf(rid)
            j != null && j.size == 2 && botId in j && me in j
        }

    /** Room creators (room version 12+): the create event's sender + additional_creators. */
    fun creators(createEventJson: String?): Set<String> {
        val o = runCatching { Json.parseToJsonElement(createEventJson ?: return emptySet()).jsonObject }.getOrNull() ?: return emptySet()
        val content = runCatching { o["content"]?.jsonObject }.getOrNull()
        val version = runCatching { content?.get("room_version")?.jsonPrimitive?.content }.getOrNull() ?: "1"
        if ((version.toIntOrNull() ?: 0) < 12) return emptySet()
        val out = mutableSetOf<String>()
        runCatching { o["sender"]?.jsonPrimitive?.content }.getOrNull()?.let { out += it }
        runCatching { (content?.get("additional_creators") as? JsonArray)?.forEach { out += it.jsonPrimitive.content } }
        return out
    }

    const val ERR_NO_RIGHTS = "You don't have the rights to rename this chat, and no bridge here can give them to you."
    fun errBridgeRefused(bot: String) = "The bridge ($bot) did not give you the rights in time. It may not list you as a bridge admin."
}
