# Voice transcripts and translation (chagai.22) — parity with his Cinny

Matrix Chat now shows the transcripts and translations his Cinny web client shows, from the same
two services on his own server. Nothing is posted to any chat; nothing goes to a cloud service.

## The transcript in the notification (chagai.32)

A notification for a **voice message** used to say only "Voice message". Now it still appears at
once, exactly as before, and a little later the same notification quietly changes to
**"🎤 the transcript"** (no second sound, vibration or pop-up). Pull it down to read a long one.

| | |
|---|---|
| Which messages | voice, audio and video messages (the same three the timeline transcribes). Marker 🎤 for voice/audio, 🎥 for video. A caption the sender wrote stays, with the transcript on the line under it; the "Voice message" label or a bare file name is replaced. |
| Where the text comes from | `GET /apptranscribe/transcript?event_id&room_id` — **lookup only**. The notification never asks the server to transcribe (the server does that by itself, usually within 20–90 s). No server change. |
| When it looks | six times: about **15, 30, 60, 105, 165 and 240 s** after the notification (one WorkManager job per message, first run after 15 s, then WorkManager's linear backoff of 15 s; any network). A draft (`improving`) is shown at once and replaced by the final text on a later look. |
| When it stops | final text shown · nothing after the 6th look (notification stays "Voice message") · the notification is gone · the server says it will never transcribe that chat (`skipped`) · the server refuses the request (400/401/403/404) · the switch is off. |
| Never re-posted | before asking the server, and again right before changing anything, the app checks that this chat's notification is still on the phone **and still holds this message**. Dismissed, read (here or elsewhere), chat opened, app locked with a PIN → nothing is asked and nothing is posted. |
| Grouping, buttons | only the text of that one message line is replaced; the builder is recovered from the notification on the phone, so the other messages, the chat grouping, **Mark as read**, **Quick reply**, **Open link**, the tap/swipe intents stay. Ring / call notifications are never touched (they are not chat-message notifications). |
| Lock screen | it is the same line of the same notification, so it is shown or hidden exactly like a text message (Android's lock-screen setting; with the app's PIN lock there is only the "N new messages" notification and no transcript). |
| Length | up to 1000 characters, then "…" (line breaks become spaces). Android's messaging-style notification shows one line collapsed and the whole text when expanded. |
| Switch | Settings → Transcription & translation → **Show transcripts in notifications** (default on). Independent of "Show transcripts automatically", which is about the chat only. |
| Only his server | only for an account on chagai.website; the token of any other account is never sent. |

**Log** (in the PUSHTRACE family, the text itself is never logged, only its length):
`PUSHTRACE kind=transcript step=<scheduled|skipped|try|shown|stopped> event=$… room=!… …`

| step | meaning |
|---|---|
| `scheduled type=voice firstTryIn=15s` | a voice/audio/video message became a notification; look-ups are queued |
| `skipped reason=…` | not queued: switched off, or the account is not on chagai.website |
| `try n=2 answer=pending next=retry` | one look: the server's answer (`none`, `pending`, `improving`, `http-500`, `error:…`, `notification not there yet`) |
| `shown n=3 chars=212 status=done posted=true` | the notification line was rewritten |
| `stopped n=6 reason="no transcript in time" transcriptShown=false` | the end. A **warning** when no transcript was shown for a reason that is not normal (no transcript in time, server not reachable, refused); "notification gone", "switched off", "final transcript" are info |

A missing transcript, read from the log: no `scheduled` line → the message was not a voice/audio/
video message or the push never became a notification; `scheduled` but no `try` → Android did not
run the background job (Doze, the phone's battery manager); `try … answer=none/pending` up to n=6 →
the server had no transcript within 4 minutes (look at the server's transcription); `stopped
reason="notification gone"` → it was dismissed/read first.

**Code** (all fork files, `libraries/push/impl/.../notifications/chagai/`): `VoiceTranscriptRules.kt`
(every decision, no Android), `VoiceTranscriptNotification.kt` (rewrites one line),
`VoiceTranscriptUpdater.kt` (one look), `VoiceTranscriptWorker.kt` (WorkManager + the hook),
`VoiceTranscriptTrace.kt`. Upstream files touched: `DefaultNotifiableEventResolver.kt` (one call,
`.alsoFetchTranscript(context, content)`) and `libraries/push/impl/build.gradle.kts` (+1 dependency).
Tests: `VoiceTranscriptRulesTest`, `VoiceTranscriptNotificationTest`.

**Not tested on a phone.** Known limits: Android may run the look-ups late (Doze; Xiaomi's and
realme's battery managers) — the app must be allowed to run in the background ("no restrictions",
Autostart), the same condition as for calls; a late look still updates the notification if it is
still there. A message that arrives in the same few milliseconds in which the line is rewritten
could be overwritten by the rewrite (it reappears with the next message of that chat).

## Video messages too (chagai.29)

Since chagai.29 a **video message** gets exactly what a voice message gets: the "Transcript" line
under it (the server's automatic transcript appears by itself when "show transcripts automatically"
is on), long-press → **Show transcript**, and the same tap-to-transcribe fallback when the server
has nothing stored. There is **no length limit and no "video notes only" rule** — every video
message qualifies, as he asked ("keep it as it is and add the feature for videos as well").

- App side only: one function, `transcribableMediaSource()` in `TranscribeTranslateUnderBubble.kt`,
  decides which messages get a transcript (voice, audio, video); the long-press sheet asks the same
  function, so the two places cannot drift apart again.
- No server change: `app_transcribe_api.py` already looks in the daemon's video transcripts and
  its on-the-spot path already takes any downloadable media.
- Worth knowing: tapping "Transcript" on a long video that the server has not transcribed makes it
  download and transcribe the whole file on the spot, so that can take a while (the chip shows
  "Transcribing now…"). The limits are the voice ones, unchanged: the server gives the download
  3 minutes and the app waits 4 minutes for the answer, then shows the error with **Retry** (the
  server stores a result once it finishes, so a retry after that is a quick lookup).
- Tests: `ChagaiTranscribeTranslateActionsTest` (features/messages/impl).

## Parity table

| Feature | Cinny (web) | Matrix Chat (this fork) |
|---|---|---|
| Transcript of a voice message, reusing the server's automatic transcript (no 🎤 react needed) | 🎤 button on the audio player → popover | **Under the voice message, without a tap** (lookup only — never makes the server transcribe); Settings switch to make it one tap on "Transcript" instead |
| Transcribe on the spot when the server has nothing yet (local Whisper) | yes (same button) | yes — "Transcript" chip, or long-press → **Show transcript**; "Looking up…" → "Transcribing now…" |
| Encrypted (E2EE) voice notes | yes (sends the key material) | yes (same fields, from the media source) |
| Draft → better version while you look (poll 5 s, max 2 min) | yes | yes (same state machine, ported and tested) |
| Origin line: "From automatic transcription · model · polished · time" | yes | yes |
| Copy transcript | yes | yes |
| Retry on error | yes | yes |
| Default language for an on-the-spot transcription | Settings → Transcription | Settings → Transcription & translation (phone-only, like Cinny's local setting) |
| Translate a transcript | no (only by flag-reacting, server side) | **yes** — "Translate ⌄" in the transcript box |
| "Translate ⌄" under text messages | yes | yes (switchable off) |
| Translate from the message menu | no | **yes** — long-press → **Translate** |
| Language picker | yes (⌄) | yes (⌄) |
| Preferred language | Settings → Translation | Settings → Transcription & translation — **the same setting** (account data `in.cinny.translation`) |
| Auto-translate everywhere | yes | yes — same setting |
| Auto-translate one chat (overrides global) | room settings → Translation | room details → Translation, or ⌄ → "Auto-translate this chat" — same setting |
| Per-chat target language | yes | yes — same setting |
| "Use global setting" (remove a chat's override) | yes | yes (+ "Reset N chats" in Settings) |
| Own messages are not auto-translated | yes | yes |
| Messages already in the target language stay quiet when auto-translating | shows "already in this language" | hidden by default (switch in Settings) |
| Results cached | per tab, in memory | in memory + on the phone (app cache), one fetch per message |
| Server URL / secret override | Settings fields | not needed: fixed to his server, login with his own Matrix account |
| Check the connection | no | Settings → "Check the connection" |

## How it works

| | Endpoint (his Traefik on mx.chagai.website) | Service on the box |
|---|---|---|
| Transcript (lookup first, Whisper fallback) | `POST /apptranscribe/transcribe` | `matrix-os/web/app_transcribe_api.py` (`matrix-app-transcribe-api`, :8778) |
| Transcript (lookup only) | `GET /apptranscribe/transcript?event_id&room_id` | same |
| Translate | `POST /translate-api/translate` | `matrix-os/web/app_translate_api.py` (`matrix-app-translate-api`, :8781), offline argos |

**Auth:** `Authorization: Bearer <the session's Matrix access token>`. The services accept it
since 2026-11-22 (additive — `matrix-os/web/matrix_token_auth.py`): they check it with Synapse
`/account/whoami` (cached 10 min by SHA-256, never logged), allow local `@*:chagai.website`
accounts (`APP_MATRIX_AUTH_USERS`), and for a transcript also ask Synapse whether *this account*
can read that event (`/rooms/{room}/event/{event}` with the caller's token). Cinny's shared
secrets keep working unchanged. Kill switch: `APP_MATRIX_AUTH_OFF=1` in the service env.

The app only ever sends a token of an account **on chagai.website** (`TtHook.isAvailable`);
signed in elsewhere, the feature hides itself.

**Shared settings:** global account data `in.cinny.translation`
`{globalAuto, globalTargetLang, rooms:{roomId:{auto, targetLang}}}` — exactly what Cinny's
`translationConfig.ts` reads and writes. The app reads it at session start, when a chat opens
(≥ 60 s since the last read) and when room details / Settings open; every write is
read → change → write and keeps keys it does not know.

## Code map

| Piece | Where |
|---|---|
| Models, JSON, Cinny config, poll machine, languages | `features/transcribetranslate/api/.../model/*` (+ tests in `src/test`) |
| HTTP client, caches, settings, hook | `features/transcribetranslate/api/.../{TtApi,TtRepository,TtSettings,TtHook}.kt` |
| UI under messages, room details section | `features/transcribetranslate/api/.../ui/*` |
| Session observer, Settings screen | `features/transcribetranslate/impl/*` |
| Transcript in the notification (chagai.32) | `libraries/push/impl/.../notifications/chagai/VoiceTranscript*.kt` (hook: `DefaultNotifiableEventResolver`) |
| Timeline hook | `features/messages/impl/.../timeline/components/chagai/TranscribeTranslateUnderBubble.kt` (called once from `TimelineItemEventRow`) |
| Long-press actions | `features/messages/impl/.../actionlist/ChagaiTranscribeTranslateActions.kt` |

## Test

00. (chagai.32) Have someone send a voice message while the chat is not open → "Voice message"
   notification as before → within a minute or two it reads "🎤 …" without a new sound; pull it
   down for the whole text; Mark as read / Quick reply still there.
0. (chagai.29) Open a chat with a video message → "Transcript" (or the transcript itself) is under
   it; long-press the video → **Show transcript**.
1. Open a chat with a voice message older than a minute → its transcript is under it with
   "From automatic transcription · large-v3 …". Tap **Translate** under it → English (or ⌄ → Italian).
2. Long-press an Italian text message → **Translate** → the English translation appears under it.
3. Room details → Translation → **Auto-translate this chat** on → new messages from the other
   side arrive with their translation. Open the same chat in Cinny → its room settings show the
   switch on too.
4. Settings → Transcription & translation → **Check the connection** → "Transcripts: working ·
   Translation: working".
