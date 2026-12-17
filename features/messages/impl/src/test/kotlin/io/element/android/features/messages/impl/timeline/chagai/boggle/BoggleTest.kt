/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.timeline.chagai.boggle

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.aTimelineItemDebugInfo
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemBoggleContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemUnknownContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Test
import java.util.Random

class BoggleTest {
    private val host = "@boggle-test1:chagai.website"
    private val guest = "@boggle-test2:chagai.website"
    private val names = mapOf(host to "Test One", guest to "Test Two")
    private val letters = listOf("A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L", "M", "N", "O", "QU")

    private fun ev(type: String, sender: String, ts: Long, content: String) =
        BoggleProtocol.parseEvent(
            """{"type":"website.chagai.boggle.$type","sender":"$sender","origin_server_ts":$ts,"event_id":"${'$'}e$ts","content":$content}"""
        )!!

    private val startJson =
        """{"game_id":"g1","letters":[${letters.joinToString(",") { "\"$it\"" }}],"players":["$guest","$host"],"start_ts":10000,""" +
            """"rules":{"id":"classic","duration_s":60,"grace_s":40},"dictionary":{"id":"en-INT-sowpods"}}"""

    private val game1 = listOf(
        ev("new", host, 1000, """{"game_id":"g1","rules":{"duration_s":60}}"""),
        ev("ready", host, 1001, """{"game_id":"g1","ready":true}"""),
        ev("ready", guest, 2000, """{"game_id":"g1","ready":true}"""),
        ev("start", host, 3000, startJson),
        ev("words", guest, 50_000, """{"game_id":"g1","words":["cab","fig"]}"""),
        ev("words", guest, 51_000, """{"game_id":"g1","words":["late","second"]}"""),
        ev("words", host, 200_000, """{"game_id":"g1","words":["abc"]}"""),
    )

    // ------------------------------------------------------------------ protocol

    @Test
    fun `parse ignores other events and the settings state event`() {
        assertThat(BoggleProtocol.parseEvent("""{"type":"m.room.message","sender":"@a:b","content":{}}""")).isNull()
        assertThat(BoggleProtocol.parseEvent("""{"type":"website.chagai.boggle.settings","state_key":"","sender":"@a:b","content":{}}""")).isNull()
        assertThat(BoggleProtocol.parseEvent("not json")).isNull()
        assertThat(BoggleProtocol.parseEvent(null)).isNull()
    }

    @Test
    fun `games are rebuilt like the app does`() {
        val g = BoggleProtocol.buildGames(game1.shuffled(Random(1))).single()
        assertThat(g.host).isEqualTo(host)
        assertThat(g.plannedDurationS).isEqualTo(60)
        assertThat(g.ready).containsExactly(host, guest).inOrder()
        val s = g.start!!
        assertThat(s.letters).isEqualTo(letters)
        assertThat(s.endTs).isEqualTo(70_000)
        assertThat(s.deadlineTs).isEqualTo(110_000)
        // first list counts, the host's came after the deadline
        assertThat(g.words[guest]!!.words).containsExactly("cab", "fig")
        assertThat(g.words[guest]!!.counts).isTrue()
        assertThat(g.words[host]!!.counts).isFalse()
    }

    @Test
    fun `a start from someone else than the host does not count, a withdrawn ready does not count`() {
        val evs = listOf(
            ev("new", host, 1000, """{"game_id":"g2"}"""),
            ev("ready", guest, 1100, """{"game_id":"g2","ready":true}"""),
            ev("ready", guest, 1200, """{"game_id":"g2","ready":false}"""),
            ev("start", guest, 1300, startJson.replace("g1", "g2")),
        )
        val g = BoggleProtocol.buildGames(evs).single()
        assertThat(g.start).isNull()
        assertThat(g.ready).isEmpty()
        assertThat(g.plannedDurationS).isEqualTo(180)
    }

    @Test
    fun `rolled boards use the app's dice and Qu`() {
        repeat(50) { seed ->
            val b = BoggleProtocol.rollLetters(Random(seed.toLong()))
            assertThat(b).hasSize(16)
            // every die gives one face: a perfect matching cells -> dice exists
            assertThat(matches(b.map { if (it == "QU") 'Q' else it.single() }, BoggleProtocol.DICE_NEW)).isTrue()
            assertThat(b.count { it.length > 1 }).isEqualTo(b.count { it == "QU" })
        }
    }

    private fun matches(faces: List<Char>, dice: List<String>): Boolean {
        if (faces.isEmpty()) return true
        val f = faces.first()
        return dice.indices.any { i -> f in dice[i] && matches(faces.drop(1), dice.filterIndexed { j, _ -> j != i }) }
    }

    @Test
    fun `board rows are four monospace rows with Qu`() {
        assertThat(BoggleProtocol.boardRows(letters)).containsExactly("A  B  C  D", "E  F  G  H", "I  J  K  L", "M  N  O  Qu").inOrder()
    }

    @Test
    fun `words are canonical, lower case, unique and sorted`() {
        assertThat(BoggleProtocol.canonWords("Cat dog, CAT  bird; dog. ")).containsExactly("bird", "cat", "dog").inOrder()
    }

    @Test
    fun `contents use the app's field names`() {
        val neu = BoggleProtocol.newContent("abcd1234", 120)
        assertThat(neu["game_id"]!!.jsonPrimitive.content).isEqualTo("abcd1234")
        assertThat(neu["rules"]!!.jsonObject["duration_s"]!!.jsonPrimitive.int).isEqualTo(120)
        assertThat(neu["rules"]!!.jsonObject["points"]!!.jsonObject["8+"]!!.jsonPrimitive.int).isEqualTo(11)
        assertThat(neu["dictionary"]!!.jsonObject["id"]!!.jsonPrimitive.content).isEqualTo("en-INT-sowpods")

        val g = BoggleProtocol.buildGames(listOf(ev("new", host, 1, neu.toString()))).single()
        val start = BoggleProtocol.startContent(g, letters, listOf(host, guest), 99_000)
        assertThat(start["letters"]!!.jsonArray.map { it.jsonPrimitive.content }).isEqualTo(letters)
        assertThat(start["players"]!!.jsonArray.map { it.jsonPrimitive.content }).containsExactly(host, guest)
        assertThat(start["start_ts"]!!.jsonPrimitive.long).isEqualTo(99_000)
        val rules = start["rules"]!!.jsonObject
        assertThat(rules["duration_s"]!!.jsonPrimitive.int).isEqualTo(120)
        assertThat(rules["grace_s"]!!.jsonPrimitive.int).isEqualTo(40)
        assertThat(rules["min_len"]!!.jsonPrimitive.int).isEqualTo(3)

        val words = Json.parseToJsonElement(BoggleProtocol.wordsContent("g", listOf("cat", "dog")).toString()) as JsonObject
        assertThat(words["words"]!!.jsonArray.map { it.jsonPrimitive.content }).containsExactly("cat", "dog")
        assertThat(BoggleProtocol.readyContent("g").toString()).isEqualTo("""{"game_id":"g","ready":true}""")
    }

    // ------------------------------------------------------------------ what is shown

    @Test
    fun `new game shows who is ready and offers Ready to others`() {
        val evs = game1.take(2)
        val g = BoggleProtocol.buildGames(evs).single()
        val forGuest = BoggleRender.look(evs[0], g, guest, names, now = 1500)
        assertThat(forGuest.title).isEqualTo("🎲 Test One started Boggle (1 min)")
        assertThat(forGuest.lines.first()).isEqualTo("1 ready: Test One")
        assertThat(forGuest.readyGameId).isEqualTo("g1")
        val forHost = BoggleRender.look(evs[0], g, host, names, now = 1500)
        assertThat(forHost.readyGameId).isNull()
        assertThat(forHost.lines.last()).contains("/bogglestart")
    }

    @Test
    fun `the board shows at the start time with a countdown, then the round ends`() {
        val g = BoggleProtocol.buildGames(game1).single()
        val startEv = game1[3]
        val before = BoggleRender.look(startEv, g, guest, names, now = 5_000)
        assertThat(before.board).isNull()
        assertThat(before.lines.last()).isEqualTo("The board appears in 0:05")
        val during = BoggleRender.look(startEv, g, guest, names, now = 20_000)
        assertThat(during.board).hasSize(4)
        assertThat(during.lines.last()).startsWith("⏱ 0:50 left")
        assertThat(during.ticking).isTrue()
        val grace = BoggleRender.look(startEv, g, guest, names, now = 80_000)
        assertThat(grace.lines.last()).startsWith("Time's up!")
        val over = BoggleRender.look(startEv, g, guest, names, now = 200_000)
        assertThat(over.lines.last()).isEqualTo("Round over.")
        assertThat(over.ticking).isFalse()
    }

    @Test
    fun `words show the count, the words once the round is over, and why a list does not count`() {
        val g = BoggleProtocol.buildGames(game1).single()
        val first = BoggleRender.look(game1[4], g, host, names, now = 60_000)
        assertThat(first.title).isEqualTo("📝 Test Two's words: 2")
        assertThat(first.lines).isEmpty() // words stay hidden during the round
        assertThat(BoggleRender.look(game1[4], g, host, names, now = 200_000).lines).containsExactly("CAB FIG")
        assertThat(BoggleRender.look(game1[5], g, host, names, now = 200_000).lines.first()).contains("only the first one counts")
        assertThat(BoggleRender.look(game1[6], g, host, names, now = 200_000).lines.first()).contains("too late")
    }

    @Test
    fun `result shows scores and the winner`() {
        val r = ev("result", host, 300_000, """{"game_id":"g1","points":{"$host":3,"$guest":5},"counted":{"$guest":["cab","fig"]}}""")
        val look = BoggleRender.look(r, null, host, names, now = 300_000)
        assertThat(look.lines[0]).isEqualTo("Test Two 5 · Test One 3")
        assertThat(look.lines[1]).isEqualTo("Test Two wins!")
        assertThat(look.lines[2]).isEqualTo("Test Two: CAB FIG")
    }

    @Test
    fun `unknown Boggle types get one line`() {
        val e = ev("something", guest, 1, """{}""")
        assertThat(BoggleRender.look(e, null, host, names, 1).title).isEqualTo("🎲 Boggle: something from Test Two")
        assertThat(BoggleRender.displayName("@x-y:server", emptyMap())).isEqualTo("x-y")
    }

    // ------------------------------------------------------------------ commands

    @Test
    fun `commands are parsed`() {
        assertThat(BoggleCommands.parse("hello")).isNull()
        assertThat(BoggleCommands.parse("/me waves")).isNull()
        assertThat(BoggleCommands.parse("/boggle")).isEqualTo(BoggleCommand.New(180))
        assertThat(BoggleCommands.parse("/boggle 2")).isEqualTo(BoggleCommand.New(120))
        assertThat(BoggleCommands.parse("/Boggle 1.5")).isEqualTo(BoggleCommand.New(90))
        assertThat(BoggleCommands.parse("/boggle 30s")).isEqualTo(BoggleCommand.New(30))
        assertThat(BoggleCommands.parse("/boggle soon")).isInstanceOf(BoggleCommand.Invalid::class.java)
        assertThat(BoggleCommands.parse("/boggle 99")).isInstanceOf(BoggleCommand.Invalid::class.java)
        assertThat(BoggleCommands.parse("/bogglestart")).isEqualTo(BoggleCommand.Start)
        assertThat(BoggleCommands.parse("/ready")).isEqualTo(BoggleCommand.Ready)
        assertThat(BoggleCommands.parse("/words Cat dog cat")).isEqualTo(BoggleCommand.Words(listOf("cat", "dog")))
        assertThat(BoggleCommands.parse("/words")).isInstanceOf(BoggleCommand.Invalid::class.java)
    }

    @Test
    fun `suggestions offer the Boggle commands`() {
        assertThat(BoggleCommands.suggestions("bo").map { it.command }).containsExactly("/boggle", "/bogglestart")
        assertThat(BoggleCommands.suggestions("wo").map { it.command }).containsExactly("/words")
        assertThat(BoggleCommands.suggestions("xyz")).isEmpty()
        assertThat(BoggleCommands.suggestions("")).isEmpty()
    }

    // ------------------------------------------------------------------ timeline

    @Test
    fun `unsupported rows of Boggle events become Boggle rows, others are untouched`() {
        fun item(e: BoggleProtocol.Event) = aTimelineItemEvent(
            content = TimelineItemUnknownContent,
            debugInfo = aTimelineItemDebugInfo(
                originalJson = """{"type":"${e.type}","sender":"${e.sender}","origin_server_ts":${e.ts},"content":${e.content}}""",
            ),
        )
        val other = aTimelineItemEvent(content = TimelineItemUnknownContent, debugInfo = aTimelineItemDebugInfo(originalJson = """{"type":"x.y"}"""))
        val text = aTimelineItemEvent(content = aTimelineItemTextContent("hi"))
        val items: List<TimelineItem> = listOf(text, other) + game1.take(4).reversed().map(::item)
        val out = BoggleTimeline().apply(items, "!room:server", guest)
        assertThat(out[0]).isSameInstanceAs(text)
        assertThat(out[1]).isSameInstanceAs(other)
        val boggle = out.drop(2).map { (it as TimelineItem.Event).content as TimelineItemBoggleContent }
        assertThat(boggle.map { it.event.type.substringAfterLast('.') }).containsExactly("start", "ready", "ready", "new").inOrder()
        assertThat(boggle.all { it.game?.id == "g1" }).isTrue()
        assertThat(BoggleRegistry.get("!room:server").games.single().start).isNotNull()
    }

    @Test
    fun `events from the homeserver are inserted by time among the loaded rows`() {
        val newer = aTimelineItemEvent(content = aTimelineItemTextContent("after")).copy(sentTimeMillis = 60_000)
        val older = aTimelineItemEvent(content = aTimelineItemTextContent("before")).copy(sentTimeMillis = 1_500)
        val oldest = aTimelineItemEvent(content = aTimelineItemTextContent("first")).copy(sentTimeMillis = 500)
        // newest first; game1[0] (ts 1000) is between "first" and "before", game1[1..3] after "before"
        val out = BoggleTimeline().apply(listOf(newer, older, oldest), "!r2:server", guest, serverEvents = game1.take(4))
        val kinds = out.map { e ->
            val c = (e as TimelineItem.Event).content
            if (c is TimelineItemBoggleContent) c.event.type.substringAfterLast('.') else (c as io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextContent).body
        }
        assertThat(kinds).containsExactly("after", "start", "ready", "before", "ready", "new", "first").inOrder()
        val newRow = out[5] as TimelineItem.Event
        assertThat(newRow.eventId!!.value).isEqualTo("${'$'}e1000")
        assertThat(newRow.senderId.value).isEqualTo(host)
        assertThat((newRow.content as TimelineItemBoggleContent).game!!.start).isNotNull()
    }

    @Test
    fun `a messages answer is parsed into Boggle events, oldest first`() {
        val body = """{"chunk":[
            {"type":"website.chagai.boggle.ready","sender":"$guest","origin_server_ts":20,"event_id":"${'$'}b","content":{"game_id":"g"}},
            {"type":"m.room.message","sender":"$guest","origin_server_ts":15,"event_id":"${'$'}m","content":{}},
            {"type":"website.chagai.boggle.new","sender":"$host","origin_server_ts":10,"event_id":"${'$'}a","content":{"game_id":"g"}}
        ]}"""
        assertThat(BoggleRepository.parse(body).map { it.eventId }).containsExactly("${'$'}a", "${'$'}b").inOrder()
        assertThat(BoggleRepository.parse("oops")).isEmpty()
    }
}
