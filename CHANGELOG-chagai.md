# Matrix Chat — changelog

Changes made in this fork, newest first.

## 26.12.3-chagai.52 — 2026-12-22

- Calls: muted chats no longer ring for calls (switch, on by default); Ring or Vibrate only for calls; per-chat Never ring for calls here; calls respect Do Not Disturb

## 26.12.3-chagai.51 — 2026-12-22

- Based on Element X 26.12.3 (was 26.09.4): three months of upstream fixes and features; all Matrix Chat features kept

## 26.09.4-chagai.50 — 2026-12-19

- Call link: when Molly calls you, her phone now also goes to the link once you answer (her phone learns the chat's link from your calls)

## 26.09.4-chagai.49 — 2026-12-19

- WhatsApp poll votes no longer pop up as 'You have N new messages.' (they slipped back in after a library update). And if that generic notification ever shows for one chat, it now has a Mark as read button.

## 26.09.4-chagai.48 — 2026-12-18

- Call link calls: when the other phone answers, your phone now stops ringing and opens the same link (before, the answer never reached you). If your call screen isn't in front, a 'They answered — tap to join' notification appears.

## 26.09.4-chagai.47 — 2026-12-18

- Call link reworked: in a chat with a call link, the normal call button rings the other phone; when they answer, both phones open the link (Jitsi/Meet). Declined or no answer: nothing opens. The separate 'Join call link' button is gone.

## 26.09.4-chagai.46 — 2026-12-18

- Google (Firebase) notifications fixed: the app now registers with the server (it was silently refused before, so phones on the Firebase option got no notifications)

## 26.09.4-chagai.45 — 2026-12-18

- Boggle in the chat: the Boggle app's games show as plain text (board, countdown, words, results) with a Ready button; play with /boggle [minutes], /bogglestart, /ready, /words w1 w2 …

## 26.09.4-chagai.44 — 2026-12-17

- Per-chat Call link (chat settings → Calls): when a call rings in that chat, Answer opens the link (Jitsi, Google Meet, any web link) instead of the built-in call; Join call link button in the chat. Classic calls from Element Web and older apps now ring with the full call screen.

## 26.09.4-chagai.43 — 2026-12-17

- Network diagnostics now ask each DNS server separately (home router vs public), to find where lookups fail

## 26.09.4-chagai.42 — 2026-12-17

- Network diagnostics when the server cannot be reached (VPN, Private DNS, DNS answers), and app logs still reach the server when DNS fails

## 26.09.4-chagai.41 — 2026-12-14

- Pencil next to the chat name: tap it to rename the chat. In WhatsApp/Telegram/Signal chats where you had no rights, the app first asks the bridge to give you them (in your bridge-bot chat, nothing reaches the contact), then saves the name.

## 26.09.4-chagai.40 — 2026-12-13

- Connect Bern: no 5-second wait — one tap removes at once; the button is now 'Delete from all CB groups + remove user' and also deletes the same spam message in the other groups

## 26.09.4-chagai.39 — 2026-12-09

- Room changes (joins, leaves, name and picture changes) and WhatsApp 'sent message history' notices are now hidden in every chat; turn them back on per chat in the chat's details: Chat history > Show room events in this chat (shared with Cinny)

## 26.09.4-chagai.38 — 2026-12-09

- Connect Bern member info: first joined, came back, removed before, who made them admin, full history per group

## 26.09.4-chagai.37 — 2026-12-09

- Connect Bern groups: spam-alert button, remove from all groups + delete with 5 s Undo, who added / made admin

## 26.09.4-chagai.36 — 2026-12-08

- Translate button: off by default, switch it on per chat (chat details → Translation), and even then it only shows under messages in a language you don't read (the phone checks the language itself; Settings → Transcription & translation → Languages I read, default English, German, Hebrew). Long-press → Translate always works, now also on voice messages.

## 26.09.4-chagai.35 — 2026-12-07

- Update now shows what it is doing: a progress bar with MB and percent, then checking, installing, and a clear reason with a Retry or Install button if anything stops it. Fixes the Xiaomi case where the phone refused the install and the app showed nothing. Adds a Last update attempt line.

## 26.09.4-chagai.34 — 2026-12-07

- Ring my phone on the website now rings like a call: ringtone at ring volume, Open call and Dismiss, stops by itself after 40 seconds, rings once. Shows who rang. Reminder alarms unchanged.

## 26.09.4-chagai.33 — 2026-12-06

- The chat list now shows the transcript of a voice message: a chat whose latest message is a voice message reads "🎤 the text" instead of "Voice message" (in a group "Name: 🎤 the text"), also for audio and video messages and for your own. The list still appears at once; the text comes from the phone when it is already there, otherwise from your server within a minute or two of a new message. Switch in Settings > Transcription & translation > "Show transcripts in the chat list" (on by default).

## 26.09.4-chagai.32 — 2026-12-06

- Voice message notifications now show the transcript: the notification still appears at once as "Voice message", and when your server has transcribed it (usually within a minute or two) it quietly changes to "🎤 the text" - no second sound, pull it down for a long one. Also for audio and video messages. Never brought back once you dismissed or read it. Switch in Settings > Transcription & translation > "Show transcripts in notifications" (on by default).

## 26.09.4-chagai.31 — 2026-12-06

- The app now updates itself: Update now downloads the new version straight from chagai.website and installs it (checked first: size, checksum, same signing key) instead of sending you to F-Droid. With "Update automatically" on (Settings, default), it checks every few hours and installs by itself where Android allows; otherwise one notification "Update to … ready - tap to install". Never during a call. Settings also shows who installed the app and whether another app owns its updates.

## 26.09.4-chagai.30 — 2026-12-05

- Call screen on a locked phone: Open WhatsApp / Open link (tap or swipe) and Open the chat now keep the call on screen, quiet, with "Unlock to open …", and open as soon as you unlock. Cancel the unlock and it rings on; nothing is marked read or lost until it has really opened.

## 26.09.4-chagai.29 — 2026-12-05

- Video messages now get a transcript, exactly like voice messages: the Transcript line under the video (shown by itself when automatic transcripts are on), long-press Show transcript, and tap to transcribe when there is none yet. Any video, no length limit.

## 26.09.4-chagai.28 — 2026-11-26

- Muted chats no longer show in the main chat list (nor under Unread, People or Rooms). They are all under the new Muted button next to Favorites, and search finds them as before. Mute a chat and it leaves the list; unmute it and it is back.

## 26.09.4-chagai.27 — 2026-11-26

- Open chat: tap a member in a group and the new Open chat row takes you straight to the private chat you already have with that person (WhatsApp, Telegram, Signal, Instagram or Matrix). It never creates a new chat; when there is none it says so. The profile's Message button opens the same existing chat.

## 26.09.4-chagai.26 — 2026-11-26

- Reels from Instagram now really get the Open link button (they arrive as a video with the link as caption, which the button had missed), and the notification shows the short link instead of raw markdown. Somebody answering a poll no longer produces a 'You have 1 new message' notification; a new poll still notifies. That generic notification now opens its chat when tapped.

## 26.09.4-chagai.25 — 2026-11-24

- Open link: a notification whose message contains an Instagram reel or post link now has an Open link button that opens it straight in Instagram and marks the chat read.

## 26.09.4-chagai.24 — 2026-11-23

- Open call: the website's call now opens in your Jitsi app, and the button no longer disappears after a few seconds. Calls from Telegram, Signal, Messenger, Instagram, LinkedIn and Teams ring like WhatsApp calls, with Open <app> and Dismiss. Open and Dismiss mark the chat read everywhere, also on the Missed notification.

## 26.09.4-chagai.23 — 2026-11-23

- 'Open link' and 'Dismiss' (call screen and notifications) now also mark the chat as read.

## 26.09.4-chagai.22 — 2026-11-22

- Voice messages now show their transcript right underneath — the one your server already made, no 🎤 and no tap needed (or tap Transcript to have it transcribed now). Text messages get a small 'Translate ⌄' and long-press → Translate; auto-translate a chat in its details — the same settings as in Cinny. Settings → Transcription & translation.

## 26.09.4-chagai.21 — 2026-11-22

- Calls ring at once: full volume from the first second (no more fade-in), no system queue between the notification and the ring.
- Chats set to 'Ring like a call' start ringing the moment the push arrives, before the message is loaded.
- 'Can a call wake this phone?' also checks the ringing notification category and ntfy's battery setting.

## 26.09.4-chagai.20 — 2026-11-22

- Google (Firebase) push via my own server is now built in, next to ntfy: Settings → Notifications → Push notification method lets you pick Firebase or ntfy.

## 26.09.4-chagai.19 — 2026-11-22

- Quick reactions are now yours: the long-press row shows your own picks, your most-used emojis (counted from your whole history) and your latest ones. Settings → Reactions: choose the mode, pick and sort your favourites, see your emoji statistics. The emoji picker has 'My picks' and 'Most used' tabs.
- The app now tells you when a newer version is out (pop-up with Update now / Later), and Settings shows 'Update available' above the version number.

## 26.09.4-chagai.18 — 2026-11-22

- Message notifications no longer vibrate; they still make their sound and pop up. Calls, chats set to ring like a call and call reminders still ring and vibrate. New: the app sends its own logs to your server every 15 minutes and right after a crash or a notification problem (Settings → Notifications → 'Send app logs to my server', on by default), and logs every step of each notification so a missing one can be traced.

## 26.09.4-chagai.17 — 2026-11-22

- WhatsApp calls now open WhatsApp Business (switch in Call reminders → Settings → 'Open WhatsApp calls in'). If you use our own ntfy server, notifications now go straight to it instead of through the public relay.

## 26.09.4-chagai.16 — 2026-11-21

- Notifications and calls keep arriving with the app closed: if the server drops the phone's push link, the app now restores it by itself within about 15 minutes (before: only when you opened the app). Chats read elsewhere are cleared more reliably, including threads and whenever the app syncs. Call reminders now shows a 'Can a call wake this phone?' checklist with one-tap fixes (full-screen call screen, battery, alarms, Xiaomi lock-screen settings).

## 26.09.4-chagai.15 — 2026-11-21

- Fixed: a chat you read somewhere else (Cinny, Element, WhatsApp) now also clears its notification on the phone while other chats are still unread, even with the app closed.

## 26.09.4-chagai.14 — 2026-11-21

- Fixed: after a quick reply then Mark as read, an empty 'Matrix Chat' notification no longer stays behind. Fixed: tapping a notification after a quick reply no longer shows 'Sorry, an error occurred'. Notifications of chats read elsewhere at 0 unread now really all go. Settings → Report a problem now sends logs to your own server (never to Element).

## 26.09.4-chagai.13 — 2026-11-21

- Notifications now show the Matrix Chat [m] icon instead of Element's
- Website ping (callbot): new Open link button that opens the real call link
- New per-chat setting (chat → Notifications): Notify / Ring like a call — rings full screen with swipe to Open link or Dismiss, stops after 40 s
- WhatsApp (and Signal/Telegram/Messenger) incoming calls show a call screen with Open WhatsApp / Dismiss (switch in Call reminders settings)
- Notifications disappear when you read the chat somewhere else (Cinny, Element, WhatsApp), even with the app closed
- Server ring requests start reliably through the alarm clock

## 26.09.4-chagai.12 — 2026-11-21

- Chats that were deleted on the server while the app was closed no longer stick around in your chat list forever. Example: the old duplicate WhatsApp chat with Elisheva that stayed 'unread' since 30 Oct. About 20 seconds after the app opens, it checks with the server and drops any chat you're no longer in. Also includes 'ring from the server': the website's call button and the reminder system can now ring this app like an alarm.

## 26.09.4-chagai.11 — 2026-10-14

- Notifications now set themselves up. The app registers for push even if the session has not been verified yet, and it uses a push gateway the server can actually reach — the old one was unreachable from the server, so nothing was ever delivered. Settings -> Notifications now always shows which app is carrying your notifications.

## 26.09.4-chagai.10 — 2026-10-14

- The alarm screen now shows who you are calling — their initials, their number and why — instead of a generic handset.
- A short buzz confirms Done, the snooze button in the notification is no longer cut off, and the quiet "next reminder" line no longer repeats the one that is ringing.
- A note that is still only on this phone says so, even when it has a checklist or a due time.

## 26.09.4-chagai.9 — 2026-10-14

- A reminder that fires now actually shows its alarm screen — before, it rang loudly with nothing on screen and no buttons to find.
- Done, Called and Snoozed are reported straight back to the chat the moment you tap them, instead of waiting for the app to be opened.
- "Call now" in the notification really opens the dialer now, and asks what happened when the call ends.
- A reminder you once ignored no longer re-rings every time you open the app.
- Notes remember what they said before: a History section shows earlier versions and Restore brings one back.
- Notes can no longer be lost to a sync, duplicated, or stranded in a second notes room — and typing in one is a lot lighter.

## 26.09.4-chagai.8 — 2026-10-13

- Dark-mode fix: a yellow note was coming out maroon (and the other colours were off too) when the phone is in dark mode. Note colours now have a proper dark-mode version each, so a yellow note is yellow at night — just not a torch. Found by looking at the real screen in night mode.

## 26.09.4-chagai.7 — 2026-10-13

- A notes widget for your home screen: your pinned notes and a + that opens a blank one, one tap from anywhere. Two fixes found by driving the app on a test phone: a note you did not title used to end up called just the first word you typed (now it takes its name from the first line when you finish writing), and the empty tick box left behind after adding a checklist item no longer shows up on the card. Under the hood: the app now ships a startup profile so the first launches after installing are quicker.

## 26.09.4-chagai.6 — 2026-10-13

- Notes are in. Each note is a message in a private 📝 Notes room on your own server, so they sync to every device, survive a reinstall, are encrypted, and you share a notebook by inviting someone to it. A grid of coloured notes you can pin, checklists you tick straight from the card, instant search as you type (try typing 'missed reminders'), a trash you can undo, and a due time that rings with the full loud alarm. Share text from any app straight into a note, and long-press the app icon for New note / Notes / Call reminders. Also: the test alarm now opens the full alarm screen, like a real one does.

## 26.09.4-chagai.5 — 2026-10-13

- The alarm is properly loud now: it turns the alarm volume up to maximum while it rings (and puts it back after), plays a looped tone of its own instead of a notification ping, buzzes on a long repeating pattern, and fades in over ten seconds so it does not hurt. Five new sounds to pick from — Marimba Rise (the new default), Pulse, Bell Cascade, Old Telephone, Sunrise — plus your phone's own alarm sound, all with a tap-to-hear preview. New switches: full alarm volume, fade-in, vibrate, blink the torch, and a one-tap button to let reminders through Do Not Disturb.

## 26.09.4-chagai.4 — 2026-10-13

- Small fix on top of the version I sent a few minutes ago: the 60-minute snooze button was being squashed to "…" — install this one instead.

## 26.09.4-chagai.3 — 2026-10-13

- Call reminders: ask for "remind me to call X at 15:00" and the phone rings like a proper alarm — full screen, alarm sound, over the lock screen, through silent mode.
- Buttons: Call now (opens the dialer), Done, Snooze 5/15/60 or tomorrow 9:00.
- If you ignore it, it goes quiet and tries again, up to three times.
- A reminders list (coming up / snoozed / done), a test-ring button, and it tells the chat what you did so WhatsApp shows it too.

## 26.09.4-chagai.2 — 2026-10-13

- Sign-in screen is fully Matrix Chat now: the [m] logo replaces the Element mark, the Element tagline is gone, and the first button is Sign in to chagai.website (Sign in manually is still right underneath).

## 26.09.4-chagai.1 — 2026-10-13

- First Matrix Chat build, from Element X 26.09.4.
- Renamed, new [m] icon, installs next to the real Element X.
- Signs in to chagai.website by default — your server already supports the fast sync Element X needs.

---

## Round 2 performance measurements (2026-10-13)

Measured on the emulator clone (x86_64, Android 13), same device, same protocol, back to back.
`adb shell am start -W` cold start of `MainActivity`, force-stopped between runs, first run after
each install discarded. **TotalTime, milliseconds.**

### What was already right, upstream

- **R8 is already on** for `release` (`optimization { enable = true }` — AGP 9's replacement for
  `isMinifyEnabled`), with the fork's keep rules under `app/proguard/`.
- **Resources are already shrunk** (`shrunk_resources_binary_format/` exists for every release
  build).
- **`androidx.profileinstaller` is already a dependency** via Compose, and AGP already merges
  every library's ART profile.

Nothing to turn on. The gap was the app's own baseline profile.

### The baseline profile

Before: `assets/dexopt/baseline.prof` was **9,686 bytes**, entirely AndroidX/Compose rules, and

```
adb shell dumpsys package dexopt | grep -A2 website.chagai.matrixchat
  x86_64: [status=verify] [reason=install]
```

`status=verify` means **none of the app's own code is AOT-compiled** after an install — the whole
startup path is interpreted and JIT-compiled while the user waits. Adding
`app/src/main/baseline-prof.txt` takes the profile to **12,864 bytes** and covers the application
object, `MainActivity`, the startup initializers, the DI graph, appnav, onboarding/login/roomlist,
Compound, the Matrix layer and both fork features.

### The numbers, and the honest reading of them

| Build | State | Runs (ms) | Mean |
|---|---|---|---|
| chagai.6 (no app profile) | fresh install, `status=verify` | 389 · 373 · 364 · 393 · 404 | **385** |
| chagai.6 | after `compile -m speed-profile` | 394 · 396 · 366 · 362 · 384 | **380** |
| chagai.7 (baseline profile) | fresh install | 367 · 359 · 397 · 402 · 426 | **390** |
| chagai.6 | fresh install (control pass) | 393 · 409 · 446 · 410 · 396 | **411** |
| chagai.7 | fresh install (second pass) | 364 · 373 · 393 · 373 · 380 | **377** |
| chagai.6 | fresh install (second control) | 391 · 388 · 384 · 379 · 368 | **382** |

**chagai.7 mean 383 ms vs chagai.6 mean 396 ms — about 3 %, which is inside the run-to-run
noise.** On this emulator the baseline profile makes **no measurable difference**, and saying
otherwise would be inventing a number.

Two things worth recording about *why*, because they are the interesting part:

1. **The first measurements were wrong, and the control caught it.** An early pass showed
   chagai.6 at 377–568 ms (mean 484), which would have made the profile look like a 20 % win.
   Re-measuring the same APK back to back gave 364–404 ms. The difference was load on the build
   server, not the app. On a shared box, a before/after taken minutes apart is not a measurement
   — only an interleaved A/B is.
2. **An x86_64 emulator is the wrong device to see this on.** A baseline profile buys the
   removal of interpretation and JIT on the startup path, and that is cheapest exactly where this
   was measured: an x86_64 image on a fast host. The benefit is largest on a real ARM phone.

It is still shipped, because the finding that motivated it is real and device-independent:
`status=verify reason=install` means his phone genuinely is interpreting the app's own code on
the first launches after every update. The profile costs 3 KB in the APK and nothing at runtime.
**The honest claim is "the right thing is now in place", not "it is 20 % faster".** Someone with
a real device and `androidx.benchmark` can measure it properly.
