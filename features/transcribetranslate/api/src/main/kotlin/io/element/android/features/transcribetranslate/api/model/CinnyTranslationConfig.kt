/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Fork (chagai.22): the translation settings his Cinny web client keeps in global account data
 * `in.cinny.translation` (Cinny's `translationConfig.ts`):
 *
 * ```
 * { "globalAuto": false, "globalTargetLang": "en",
 *   "rooms": { "!room:server": { "auto": true, "targetLang": "it" } } }
 * ```
 *
 * The phone reads and writes the very same event, so "auto-translate this chat" and the preferred
 * language are one setting on both apps. Writing keeps every field it does not know (a later Cinny
 * may add some) — [raw] is the document as read, and [toJson] only replaces our three keys.
 */
data class CinnyTranslationConfig(
    val globalAuto: Boolean = false,
    val globalTargetLang: String = DEFAULT_TARGET_LANG,
    val rooms: Map<String, RoomTranslation> = emptyMap(),
    private val raw: JsonObject = JsonObject(emptyMap()),
) {
    data class RoomTranslation(
        /** null = follow the global setting (Cinny only treats a boolean as an override). */
        val auto: Boolean? = null,
        val targetLang: String? = null,
        val raw: JsonObject = JsonObject(emptyMap()),
    )

    data class Effective(val auto: Boolean, val targetLang: String, val isOverride: Boolean)

    /** Room override beats global — `resolveRoomAutoTranslate` in Cinny. */
    fun resolve(roomId: String): Effective {
        val room = rooms[roomId]
        return if (room?.auto != null) {
            Effective(auto = room.auto, targetLang = room.targetLang ?: globalTargetLang, isOverride = true)
        } else {
            Effective(auto = globalAuto, targetLang = globalTargetLang, isOverride = false)
        }
    }

    /** null removes the override ("Use global setting"). */
    fun withRoom(roomId: String, room: RoomTranslation?): CinnyTranslationConfig =
        copy(rooms = if (room == null) rooms - roomId else rooms + (roomId to room))

    fun toJson(): String {
        val roomsJson = JsonObject(
            rooms.mapValues { (_, r) ->
                JsonObject(
                    r.raw.toMutableMap().apply {
                        remove("auto")
                        remove("targetLang")
                        r.auto?.let { put("auto", JsonPrimitive(it)) }
                        r.targetLang?.let { put("targetLang", JsonPrimitive(it)) }
                    }
                )
            }
        )
        val out = raw.toMutableMap<String, JsonElement>().apply {
            put("globalAuto", JsonPrimitive(globalAuto))
            put("globalTargetLang", JsonPrimitive(globalTargetLang))
            put("rooms", roomsJson)
        }
        return Json.encodeToString(JsonObject.serializer(), JsonObject(out))
    }

    companion object {
        const val ACCOUNT_DATA_TYPE = "in.cinny.translation"
        const val DEFAULT_TARGET_LANG = "en"

        fun parse(json: String?): CinnyTranslationConfig {
            if (json.isNullOrBlank()) return CinnyTranslationConfig()
            val obj = parseObject(json)
            val rooms = (obj["rooms"] as? JsonObject).orEmpty().mapNotNull { (roomId, value) ->
                val r = value as? JsonObject ?: return@mapNotNull null
                roomId to RoomTranslation(
                    auto = (r["auto"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull,
                    targetLang = r.string("targetLang")?.takeIf { it.isNotBlank() },
                    raw = r,
                )
            }.toMap()
            return CinnyTranslationConfig(
                globalAuto = (obj["globalAuto"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: false,
                globalTargetLang = obj.string("globalTargetLang")?.takeIf { it.isNotBlank() } ?: DEFAULT_TARGET_LANG,
                rooms = rooms,
                raw = obj,
            )
        }
    }
}
