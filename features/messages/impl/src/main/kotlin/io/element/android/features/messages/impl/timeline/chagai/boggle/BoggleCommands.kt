/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.messages.impl.timeline.chagai.boggle

import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.slashcommands.api.SlashCommandSuggestion
import java.util.Locale

/**
 * Fork (Matrix Chat, "Boggle in the chat"): the composer's Boggle commands.
 *
 *  - `/boggle [minutes]`  a new game + my own Ready (what the Boggle app's "New game" sends). `30s` works too.
 *  - `/bogglestart`       the host starts the waiting game: a random board for everyone who is ready.
 *  - `/ready`             Ready for the waiting game (same as the button).
 *  - `/words w1 w2 …`     my words for the running game (only the first list counts, as in the app).
 *
 * Checked before Element's own slash commands, so they work whether that feature flag is on or not.
 */
sealed interface BoggleCommand {
    data class New(val durationS: Int) : BoggleCommand
    data object Start : BoggleCommand
    data object Ready : BoggleCommand
    data class Words(val words: List<String>) : BoggleCommand
    data class Invalid(val message: String) : BoggleCommand
}

class BoggleCommandException(message: String) : Exception(message)

object BoggleCommands {
    private data class Info(val command: String, val parameters: String?, val description: String)

    private val INFO = listOf(
        Info("/boggle", "[minutes]", "Start a Boggle game in this chat"),
        Info("/bogglestart", null, "Start the waiting Boggle game (host)"),
        Info("/ready", null, "Ready for the waiting Boggle game"),
        Info("/words", "<word> <word> …", "Send your Boggle words"),
    )

    /** Composer suggestions for "/b…", "/w…", "/r…" (the text without the slash, as the suggestion processor gives it). */
    fun suggestions(typed: String): List<SlashCommandSuggestion> {
        val t = typed.removePrefix("/").lowercase(Locale.ROOT)
        if (t.isEmpty()) return emptyList() // a bare "/" keeps Element's own list
        return INFO.filter { it.command.removePrefix("/").startsWith(t) }
            .map { SlashCommandSuggestion(command = it.command, parameters = it.parameters, description = it.description) }
    }

    /** Null when the text is not a Boggle command (then the normal composer handling goes on). */
    fun parse(text: CharSequence): BoggleCommand? {
        val s = text.toString().trim()
        if (!s.startsWith("/")) return null
        val cmd = s.substringBefore(' ').substringBefore('\n').lowercase(Locale.ROOT)
        val rest = s.substring(cmd.length).trim()
        return when (cmd) {
            "/boggle" -> parseDuration(rest)
            "/bogglestart", "/boggle-start", "/startboggle" -> BoggleCommand.Start
            "/ready", "/boggleready" -> BoggleCommand.Ready
            "/words" -> {
                val words = BoggleProtocol.canonWords(rest)
                if (words.isEmpty()) BoggleCommand.Invalid("Write your words after /words, separated by spaces.") else BoggleCommand.Words(words)
            }
            else -> null
        }
    }

    private fun parseDuration(arg: String): BoggleCommand {
        if (arg.isEmpty()) return BoggleCommand.New(BoggleProtocol.DEFAULT_DURATION_S)
        val a = arg.lowercase(Locale.ROOT).replace(" ", "")
        val seconds = when {
            a.endsWith("s") -> a.removeSuffix("s").toIntOrNull()
            a.endsWith("min") -> a.removeSuffix("min").toDoubleOrNull()?.let { (it * 60).toInt() }
            a.endsWith("m") -> a.removeSuffix("m").toDoubleOrNull()?.let { (it * 60).toInt() }
            else -> a.toDoubleOrNull()?.let { (it * 60).toInt() }
        }
        return if (seconds == null || seconds < 10 || seconds > 30 * 60) {
            BoggleCommand.Invalid("Use /boggle or /boggle <minutes> (for example /boggle 3, or /boggle 30s).")
        } else {
            BoggleCommand.New(seconds)
        }
    }

    /** Runs a command in [room]; a failure carries a message for the person. */
    suspend fun execute(command: BoggleCommand, room: JoinedRoom, now: Long = System.currentTimeMillis()): Result<Unit> {
        val me = room.sessionId.value
        val state = BoggleRegistry.get(room.roomId.value)
        return runCatching {
            when (command) {
                is BoggleCommand.Invalid -> throw BoggleCommandException(command.message)
                is BoggleCommand.New -> {
                    val waiting = state.games.lastOrNull { it.isOpen(now) }
                    if (waiting != null) {
                        throw BoggleCommandException(
                            "A Boggle game by ${BoggleRender.displayName(waiting.host, state.names)} is already waiting: tap Ready on it" +
                                if (waiting.host == me) ", or start it with /bogglestart." else "."
                        )
                    }
                    val gameId = BoggleProtocol.newGameId()
                    send(room, BoggleProtocol.EV_NEW, BoggleProtocol.newContent(gameId, command.durationS).toString())
                    send(room, BoggleProtocol.EV_READY, BoggleProtocol.readyContent(gameId).toString())
                }
                BoggleCommand.Ready -> {
                    val game = state.games.lastOrNull { it.isOpen(now) } ?: throw BoggleCommandException("There is no Boggle game waiting in this chat.")
                    if (me in game.ready) throw BoggleCommandException("You are already ready.")
                    send(room, BoggleProtocol.EV_READY, BoggleProtocol.readyContent(game.id).toString())
                }
                BoggleCommand.Start -> {
                    val game = state.games.lastOrNull { it.isOpen(now) }
                        ?: throw BoggleCommandException("There is no Boggle game waiting in this chat. Start one with /boggle.")
                    if (game.host != me) {
                        throw BoggleCommandException("Only ${BoggleRender.displayName(game.host, state.names)} can start this game (they made it).")
                    }
                    if (game.ready.isEmpty()) throw BoggleCommandException("Nobody is ready yet.")
                    val content = BoggleProtocol.startContent(game, BoggleProtocol.rollLetters(), game.ready, now + BoggleProtocol.START_LEAD_MS)
                    send(room, BoggleProtocol.EV_START, content.toString())
                }
                is BoggleCommand.Words -> {
                    val game = state.games.lastOrNull { it.start != null }
                    val start = game?.start ?: throw BoggleCommandException("There is no Boggle round running in this chat.")
                    when {
                        me !in start.players -> throw BoggleCommandException("You are not playing in this round (you weren't ready when it started).")
                        game.words.containsKey(me) -> throw BoggleCommandException("Your words are already in. Only the first list counts.")
                        now > start.deadlineTs -> throw BoggleCommandException("Too late: this round is over.")
                        now < start.startTs -> throw BoggleCommandException("Wait for the board to appear first.")
                    }
                    send(room, BoggleProtocol.EV_WORDS, BoggleProtocol.wordsContent(game.id, command.words).toString())
                }
            }
        }
    }

    private suspend fun send(room: JoinedRoom, type: String, content: String) {
        room.sendRawEvent(type, content).getOrThrow()
        BoggleRepository.refreshSoon(room.roomId.value)
    }
}
