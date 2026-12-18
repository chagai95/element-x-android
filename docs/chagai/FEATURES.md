# What this fork adds

Element X Android, as "Matrix Chat", plus the features below. Everything here is additive —
no upstream feature is removed or disabled. For the merge-oriented list of every difference and
the files it lives in, see `FORK_CHANGES.md`.

---

## 1. Pre-configured for chagai.website

The sign-in screen offers and pre-fills **chagai.website** instead of matrix.org. "Change
account provider" still works, matrix.org is still in the suggestion list, and the provider last
actually signed in to still wins over the default — so this only changes the very first run.

### Server compatibility — checked, and it passes

Element X does **not** speak the classic `/sync` API. It requires **Simplified Sliding Sync**
(MSC4186, the successor to MSC3575), implemented natively in Synapse 1.114+. A server without it
cannot be logged into at all, no matter how the app is configured, so this was checked first
(read-only, against the live server):

```
GET https://chagai.website/.well-known/matrix/client
  → m.homeserver.base_url = https://mx.chagai.website

GET https://mx.chagai.website/_matrix/client/versions
  → unstable_features."org.matrix.simplified_msc3575": true     ← the decisive line
  → versions up to v1.12

GET https://mx.chagai.website/_matrix/client/v3/login
  → flows: m.login.password, com.devture.shared_secret_auth, m.login.application_service
```

So: **sliding sync is supported — no Synapse upgrade is needed**, and the server authenticates
with a **password**, not OIDC/MAS. Element X supports both; typing `chagai.website` takes the
app through well-known discovery to `mx.chagai.website` and lands on the password screen.

The OAuth client metadata is still configured correctly (client/logo/ToS/policy URIs all under
`chagai.website`, redirect scheme `website.chagai.matrixchat`) so that the day the homeserver
moves to MAS/OIDC, nothing has to change in the app.

## 2. Installs beside the real Element X

Application id `website.chagai.matrixchat`. Both apps can be installed at once, with separate
data, separate notifications and separate sessions. Nothing of his existing setup is at risk
from trying a build.

## 3. Branding

Name, launcher icon, themed icon, splash and store metadata — see `BRANDING.md` for the file
list. The About screen links to the fork's source, as the AGPL requires.

## 4. Call reminders (alarm-style)

A reminder to **phone someone** that rings like a clock alarm instead of arriving as a quiet
notification: full screen, over the lock screen, on the alarm audio stream so it cuts through
silent and Do Not Disturb, with **Call now / Done / Snooze**.

Since round 2 it is **properly loud**: a foreground service takes the alarm stream to maximum
for the duration (and puts it back), plays one of five tones generated from scratch by
`tools/chagai/make_tones.py`, ramps from 40 % to full over ten seconds, and vibrates on a
repeating waveform — because a notification channel can only ever be as loud as the alarm volume
already is, which is what "it's not ringing loudly" meant.

Implemented in `features/callreminders/{api,impl}`; the full design, the event schema, the
loudness work and the server side live in `CALL-REMINDERS.md`.

## 5. Notes

Notes built into the app, where **each note is a Matrix message in a private "📝 Notes" room** —
so they sync across devices, survive a reinstall, are end-to-end encrypted, keep their own edit
history, can be read in any Matrix client, and are shared by inviting someone to the room.

A grid of coloured, pinnable notes with checklists, instant in-memory search, trash and restore,
a due time that rings through the full call-reminder alarm, share-sheet capture from any app, and
launcher shortcuts. Each note also keeps a **version history**: finishing an edit session that
changed the note keeps what it said before, a History section in the editor shows the trail, and
**Restore** brings an old version back without losing the current one. Versions live on the
phone; the room's `m.replace` chain stays the authoritative cross-device history.

Inspired feature-by-feature by Chagai's own 2019 note app, **Supernote** — `SUPERNOTE-INVENTORY.md`
records what it had and what came across; `NOTES.md` is the design. Implemented in
`features/notes/{api,impl}`.

## 6. Website visitors and bridged calls ring like a phone call

The website's "call me" ping (from the callbot) gets an **Open call** button on its notification
that opens the call in his Jitsi app (his own build first, then the stock Jitsi app, then the
browser). Any chat can be set, in its **Notifications** settings, to
**Ring like a call** (in the callbot's chat the section is called "Website visitors"): a new
message then brings up a full-screen incoming-call screen, over the lock screen — swipe or tap
**Open call**, or **Dismiss** — that stops by itself after 40 seconds and leaves a "Missed"
notification (with the same two buttons). A second message in the same chat while it rings is
folded into that ring, so the buttons never change under his finger. **Open …** and **Dismiss**
(on the screen and on every call notification) also mark the chat read, like "Mark as read" —
for a WhatsApp chat that means read on WhatsApp too; doing nothing leaves it unread. Every
bridge's call notice uses the same screen with **Open <App>** — WhatsApp, Signal, Telegram,
Messenger, Instagram, LinkedIn, Teams — opening the caller's chat where possible, ringing with
the phone's ringtone; switch in Call reminders → Settings. Implemented in
`features/callreminders/impl/incoming`.

**On a locked phone (chagai.30):** swiping or tapping **Open …** (or **Open the chat instead**)
no longer ends the call. The call screen stays, goes quiet and says **Unlock to open WhatsApp**
(or "open link", "open call", "open the chat") while the phone asks for the unlock. Unlock and it
opens, and only then is the call ended and the chat marked read. Back out of the unlock and the
call rings on for what is left of its 40 seconds; let them run out and the usual "Missed"
notification appears, chat still unread. Dismiss is unchanged. With the phone unlocked nothing
changed.

**Instagram links:** a notification whose message contains an Instagram reel/post/story link
(also a link forwarded into any other chat) gets an **Open link** button next to Mark as read and
Quick reply. It opens the link in the Instagram app (or the browser), marks the chat read and
clears the notification. No preview is loaded.
From chagai.26 this also works for the way the Instagram bridge really sends a Reel (a video or
photo whose caption is the link), and the notification shows the short link instead of raw
`[link](link?…)` markdown.

**Polls:** somebody answering a poll (WhatsApp groups) never produces a notification. A new poll
still notifies with its question. The rare generic "You have 1 new message." notification opens
the chat it belongs to when all its messages are from one chat.

## 7. Quiet message notifications, and logs that reach the server by themselves (chagai.18)

Message notifications (chats, groups, mentions) **no longer vibrate**; they still make their sound
and pop up as before. Calls, chats set to "Ring like a call" and call reminders still ring and
vibrate. To get vibration back for messages: Android Settings → Apps → Matrix Chat → Notifications
→ "Noisy notifications" → Vibration.

**Settings → Notifications → "Send app logs to my server"** (default on, also in Developer
options): the app sends its own logs to his server every 15 minutes, and right away after a crash
or a notification problem, so a missing notification can be looked into without asking for a
report. "No crash reporting" below still holds for third parties: nothing goes anywhere but his
own server. Implemented in `features/rageshake/impl/.../chagai/LiveLogs*`, `PushTrace`.

---

## 8. Muted chats stay out of the main chat list (2026-11-26)

A muted chat (bell-off icon) no longer appears in the main chat list, however recent its last
message — nor under **Unread**, **People** or **Rooms**. All muted chats are under the new
**Muted** chip (next to Favorites), newest first, and it combines with the other chips (Muted +
Unread = muted chats with something new). **Favorites** still lists a muted favourite, invitations
are never hidden, and **search finds muted chats exactly as before**. Mute a chat and it leaves the
main list; unmute it and it is back. "Muted" is the app's *Mute* setting; "Mentions only" chats
stay in the main list. Nothing changes on the server or in his other apps. Details: `MUTED-CHATS.md`.

## 9. Updates itself (chagai.31)

- **Update now** downloads the new version from chagai.website and installs it directly; it never
  opens F-Droid or another store. The file is checked first (size, checksum, same signing key).
- **Update automatically** (Settings, on by default): checked every few hours in the background and
  installed by itself where Android allows it. Where Android wants a confirmation there is one
  notification, "Update to chagai.N ready - tap to install". Never during a call.
- Settings shows **Installed by: …** and says when another app (F-Droid) owns the updates.
- Detail and how to read a failed update from the log: `UPDATER.md`.

## Deliberate non-goals

- **No Google Play flavour.** The `gplay` flavour's Firebase config is bound to Element's own
  package name and Firebase project and cannot work under a different application id. The
  `fdroid` flavour (UnifiedPush) is what ships. See `BUILD.md`.
- **No analytics, no crash reporting.** The PostHog and Sentry keys are left empty, so those
  providers are compiled in but inert, and the opt-in prompt has nothing to send anywhere.
- **No renaming of internal packages or on-disk stores.** It would orphan existing app data and
  make every upstream merge a conflict. See `BRANDING.md` §7.

## Voice transcripts and translation (chagai.22)

The same transcripts and translations as his Cinny web app, from his own server (Whisper for voice,
offline argos for text — nothing goes to a cloud service, nothing is posted to the chat):

- **Voice messages** show their transcript right underneath — the one his server already made
  automatically, so no 🎤 reaction and no tap are needed. When there is none yet, tap
  **Transcript** (or long-press → **Show transcript**) and the server transcribes it on the spot.
  Copy it, translate it, hide it.
- **Video messages** get the very same thing since chagai.29 — transcript line under the video,
  long-press → **Show transcript**, tap to transcribe when there is none yet. Any video, no length
  limit.
- **Text messages**: long-press → **Translate** always works. The small **Translate ⌄** button
  under messages is **off by default** (chagai.36). Turn it on per chat: chat details →
  Translation → **Show Translate button in this chat**. Even then it only appears under messages
  that are clearly in a language you don't read — the phone checks the language itself (nothing is
  sent anywhere for that); too short or unsure = no button. Which languages you read: Settings →
  Transcription & translation → **Languages I read** (default English, German, Hebrew). Both are
  shared with the Cinny web app. The same goes for the Translate button on a voice / video
  transcript; long-press → Translate on a voice message translates its transcript.
- **Auto-translate** every chat or just one (room details → Translation), with its own language —
  the same switches as in Cinny, shared through his account.
- **In the notification too** (chagai.32): a voice (audio, video) message still notifies at once as
  "Voice message"; when the server has the transcript, usually within a minute or two, the same
  notification quietly becomes "🎤 the text" — no second sound, expandable for a long one, never
  brought back once dismissed or read. Switch: "Show transcripts in notifications" (default on).
- **In the chat list too** (chagai.33): a chat whose latest message is a voice (audio, video)
  message shows "🎤 the text" instead of "Voice message" — "Name: 🎤 …" in a group, also for his own
  voice messages. The list appears at once as before; the text comes from the phone when it is
  already there, otherwise from the server (lookup only, a few looks for a fresh message, then
  remembered). Switch: "Show transcripts in the chat list" (default on).
- **Settings → Transcription & translation**: show transcripts automatically, language for new
  transcriptions, translate into, auto-translate everywhere, the languages I read, check the
  connection, clear the saved results.

Details and the parity table: `TRANSCRIBE-TRANSLATE.md`.


## Open chat from a member (chagai.27)

Tap somebody in a group → **Open chat** (under *View profile*) goes straight to the private chat
he already has with that person — the WhatsApp / Telegram / Signal / Instagram one, or a plain
Matrix direct chat. It never creates a new chat: when there is none the row reads "No chat with
this person yet". The profile's **Message** button opens the same existing chat.

How the chat is found (WhatsApp people have two ids, and the app's built-in lookup misses the chat
for the one shown in groups): `OPEN-CHAT.md`.


## Connect Bern group moderation (chagai.37)

Against spam in the Connect Bern groups (his main account only — hidden for every other account):

- **Spam alert notification** → **Delete from all CB groups + remove user**. From the lock screen the
  phone asks to unlock first. Then it happens **at once** (no 5-second wait since chagai.40): the person
  is out of every Connect Bern group, the message is deleted, and the **same message is deleted in the
  other groups too** (server: per group the person's newest message, else one further back, identical
  text after trimming; at most one per group). The notification says how it went ("Removed from 4 of
  5 groups, message deleted, same message deleted in 2 other groups" or what failed and why).
- The alert message in the "🚨 Connect Bern spam alerts" chat shows the same button.
- **Long-press** someone else's message in a Connect Bern group → **Delete from all CB groups + remove
  user** (progress and result in the bar at the bottom of the chat; no wait).
- **Tap a member** in a Connect Bern group: who added them and when, who made them admin and when
  ("unknown" when WhatsApp / Telegram does not say), and **Remove from all CB groups**.
- **Settings → Connect Bern spam alerts** turns the alert notifications on or off (shared with the
  web app and the server).

Details: `CBMOD.md`.

## Rename a chat from the top bar (chagai.41)

- A **pencil right of the chat name** in the top bar opens **Rename chat** (only for accounts on
  chagai.website). Tapping the name itself still opens the chat details.
- In a bridged chat where he lacks the rights (most old WhatsApp private chats: only the bridge bot
  has power), the app first asks that bridge for them with its admin command **`set-pl`** — sent in
  his chat with the bridge bot as `!wa doin <chat> set-pl <me> 100`, so nothing appears in the
  contact's chat and nothing reaches WhatsApp — waits up to 20 s for the new rights, then saves the
  name. Without a bot chat the command goes into the chat itself (`!wa set-pl <me> 100`).
- Bridges: WhatsApp `!wa`, Telegram `!tg`, Signal `!signal`, Messenger `!fb`, Instagram `!ig`,
  LinkedIn `!linkedin`, Teams `!msteams`. Level 100, or one below the bot when the bot itself is at
  100 (Messenger/Instagram), so the bridge can still manage him.
- Status in the dialog ("Asking the bridge for rights…", "Waiting for the bridge…"), a plain error
  when the bridge does not answer (e.g. the bridge does not list him as admin).
- Same spec in the web app (Cinny) and FluffyChat. Log lines: `RENAMETRACE step=asked|raised|bridge-timeout|done`.
- Code: `features/messages/impl/…/rename/` (`BridgeRenameRules`, `RoomRenamer`, `RoomRenameDialog`),
  pencil in `topbars/MessagesViewTopBar.kt`. Tests: `BridgeRenameRulesTest` (7), `MessagesViewTopBarRenameTest` (2).

## Boggle in the chat (chagai.45)

The Boggle app's Matrix games (`website.chagai.boggle.new/.ready/.start/.words/.result/.end/.again`)
show in the chat as plain-text rows, and can be played with composer commands. Same event types and
fields as the app (`BoggleProto.java`), so games started in either app are seen and joinable in the other.

- Rows: "🎲 X started Boggle (1 min)" with ready list + **Ready** button; the 4x4 board (letters travel
  in `.start`, shown from `start_ts`, Qu as "Qu") with a live countdown; "📝 X's words: N" (words
  shown after the round); "🏆 Boggle results" with scores, winner and counted words.
- Commands: `/boggle [minutes|30s]` (new + own ready), `/bogglestart` (host only; random board from the
  app's DICE_NEW, start in 10 s, grace 40 s like FairStart), `/ready`, `/words w1 w2 …` (first list
  counts). Suggestions appear after typing `/b`, `/r`, `/w`. Errors show the usual composer dialog.
- No word checking or scoring here: when the Boggle app hosts it sends `.result`; a Matrix-Chat-hosted
  game has no result. Lobby times out after 5 min (app's LOBBY_TTL).
- **Why the rows come from the server:** the Rust SDK timeline drops custom event types entirely, so
  `BoggleRepository` reads `/messages?filter={"types":["website.chagai.boggle.*"]}` (every 2.5 s while
  a game is live in the open chat, else 30 s; at once after sending) and `BoggleTimeline` inserts them
  by time. Only on chagai.website accounts (TtHook rule). Code: `features/messages/impl/.../timeline/chagai/boggle/`.
