# Per-chat "Call link" and classic calls that ring (chagai.44)

Card `matrix-chat-room-call-link`. Asked 2026-12-17.

## What he gets
- Chat → room details → **Calls → Call link**: type a link (Jitsi, Google Meet, any https URL); blank removes it.
- When a call rings in that chat and he taps **Answer**, the link opens (Jitsi app / Meet app / browser) instead of the built-in call. Works for Element Call rings and for classic calls.
- **Join call link**: link icon in the chat's top bar, and a row in room details.
- **Classic calls** (`m.call.invite`, from Element Web / older or bridged clients) now ring with the normal full-screen call screen, also from push with the app in the background. Without a link, Answer opens the chat and pops up the "Call link" dialog.

## Storage (decision)
1. Room state `website.chagai.call_link`, state key `""`, content `{"url":"https://…"}` — preferred: all his devices and every member see it.
2. If the server refuses (403: not enough power level; custom state events need `state_default`, usually 50), room account data
   `PUT /user/{me}/rooms/{room}/account_data/website.chagai.call_link` with the same content — private to his account, on all his devices.
3. Reading: account data wins over state (his own choice beats one someone else set). `{}` = cleared (Matrix has no delete).
4. Only `http(s)` URLs are accepted (a call link must never launch an arbitrary scheme). Bare hosts get `https://`.

## Ring/answer flow
push → `DefaultNotifiableEventResolver` (CallInvite) → `DefaultCallNotificationEventResolver.resolveLegacyInvite`
→ `NotifiableRingingCallEvent(isLegacyCall)` → `NotificationResultProcessor` → `ElementCallEntryPoint.handleIncomingLegacyCall`
→ `DefaultElementCallEntryPoint.ring` (looks up the link ≤ 2.5 s, else cache) → `ActiveCallManager.registerIncomingCall`
→ ringing notification (CallStyle, full-screen `IncomingCallActivity`). Answer → `CallLinkAnswerActivity` when a link is set
or the call is classic; else stock `ElementCallActivity`.

## Limits (known)
- A classic call's decline/timeout is local only: no `m.call.reject`/`hangup` is sent, so the caller's client rings until its own 60 s timeout.
- A classic call the caller hangs up early keeps ringing here until 60 s (hang-ups are not pushed by the default push rules).
- Classic calls are always shown as audio calls (the push does not say whether video was offered).
- Only accounts on chagai.website (the link is read with the raw client API and the session token).

Log lines: `CALLLINK step=read|saved|cleared|answer|opened|…` (no links, no ids).
