# Per-chat "Call link": the call button rings, both phones meet on the link (chagai.44 → reworked in chagai.47)

Card `matrix-chat-room-call-link`. Asked 2026-12-17, reworked 2026-12-18.

## What he gets (chagai.47)
- Chat → room details → **Calls → Call link**: type a link (Jitsi e.g. `meet.chagai.website/molly`, Google Meet, any https URL); blank removes it.
- In that chat, the **normal call button** (voice or video, top bar / room details / member page) does this:
  1. **Caller**: a "Calling… / Ringing…" screen with a ringback tone and a hang-up button. The other phone **rings** like a real
     incoming call (also locked / app closed, via push).
  2. **Callee** taps **Answer** → their phone opens the link (Jitsi app / Meet app / browser).
  3. **Caller**: the moment the other side answers, the caller's phone opens **the same link** by itself.
  4. Callee **declines** → caller sees "Declined", nothing opens. **No answer** in 60 s → "No answer", the other phone stops
     ringing, nothing opens. Caller hangs up → the other phone stops ringing (within ~3 s) and shows a missed call.
- chagai.44's separate **"Join call link" button is gone** (top bar and room details) — he asked for the normal call button to do it.
- Chats without a link: the call button is the stock Element Call, unchanged.

## Storage of the link (unchanged from chagai.44)
1. Room state `website.chagai.call_link`, state key `""`, content `{"url":"https://…"}` — preferred: all his devices and every member see it.
2. If the server refuses (403: not enough power level; custom state events need `state_default`, usually 50), room account data
   `PUT /user/{me}/rooms/{room}/account_data/website.chagai.call_link` with the same content — private to his account, on all his devices.
   (The Molly chat is like this: he has power 0 there.)
3. Reading: account data wins over state (his own choice beats one someone else set). `{}` = cleared (Matrix has no delete).
4. Only `http(s)` URLs are accepted (a call link must never launch an arbitrary scheme). Bare hosts get `https://`.

## chagai.47: how the two phones talk (decision + why)
**Classic Matrix VoIP signalling, sent by the app through the client API, unencrypted:**

| Step | Event | Content (besides `call_id`, `party_id`, `version: "1"`) |
|---|---|---|
| caller rings | `m.call.invite` | `lifetime: 60000`, placeholder `offer` SDP, **`website.chagai.call_link: {"url": …}`** |
| callee answers | `m.call.answer` | placeholder `answer` SDP, `website.chagai.answered_by_link: true` |
| caller confirms | `m.call.select_answer` | `selected_party_id` |
| callee declines | `m.call.reject` | — |
| caller hangs up / 60 s timeout | `m.call.hangup` | `reason: user_hangup` / `invite_timeout` |

Why this and not an Element Call ring (`m.rtc.notification`):
- **The caller must know that the callee answered.** A classic call has an explicit answer event. With Element Call the callee
  would have to *join the MatrixRTC session* (an `m.call.member` room state event) to be seen — that makes every client show
  "call in progress" and needs cleanup; a decline (`m.rtc.decline`) exists but no "answered elsewhere" signal.
- **The receiving phone already rings for classic invites** (chagai.44), also from push with the app closed: the server's
  default push rule `.m.rule.call` (type `m.call.invite`) pushes it with the ring sound.

Why **the link travels inside the invite**: the caller's link may be stored only in the caller's private account data (the Molly
chat). The callee cannot read that, so the invite carries it; the callee uses **the invite's link first**, then its own setting
for the chat. Both phones therefore always open the same URL.

Why **unencrypted**: the callee reads the invite (`GET /rooms/{id}/event/{eventId}`) and the caller reads the replies
(`GET /rooms/{id}/messages?filter={"types":["m.call.answer","m.call.reject","m.call.hangup"]}`) with plain HTTP while the
app may be in the background; encrypted events would need the Rust SDK to decrypt, and the SDK timeline does not expose
answer/hangup events at all. Unencrypted `m.call.invite` is also what `.m.rule.call` matches (an encrypted one only gets the
generic message push). Nothing secret is in these events: a meeting link and a placeholder SDP (there is no media).
All of this is only for accounts on chagai.website (session token never goes to another server).

Polling: the caller every 1.5 s while ringing (screen on, ≤ 60 s); a ringing callee every 3 s (caller hung up / answered on
his other phone). Server cost: trivial.

## Ring/answer flow (callee)
push → `DefaultNotifiableEventResolver` (CallInvite) → `DefaultCallNotificationEventResolver.resolveLegacyInvite`
→ `NotifiableRingingCallEvent(isLegacy)` → `NotificationResultProcessor` → `ElementCallEntryPoint.handleIncomingLegacyCall`
→ `DefaultElementCallEntryPoint.ring` (reads the invite ≤ 2.5 s: call_id + caller's link; else the chat's link ≤ 2.5 s, else cache)
→ `ActiveCallManager.registerIncomingCall` → ringing notification (CallStyle, full-screen `IncomingCallActivity`).
Answer → `CallLinkAnswerActivity` → `m.call.answer` + open link. Decline → `ActiveCallManager.hangUpCall` → `m.call.reject`.

## Caller flow
call button → `DefaultElementCallEntryPoint.startCall` → (chat has a cached link) `LinkCallActivity` → `OutgoingLinkCall`
(fresh link ≤ 2.5 s → invite → poll → Answered → `openCallLink`). The chat screen keeps the chat's link fresh on the phone
(`CallLinkTopBarButton`, now invisible), so the call button knows the chat has one.

## chagai.48: "the caller keeps ringing after they answered" — fixed
- **Cause:** the answering phone never sent `m.call.answer`: the ringing notification lost the call's `call_id` (a fix found on the
  emulator in Round 31 was not committed, so .47 shipped without it). Server showed 0 answers for his 3 real calls; Molly's log showed
  `step=answer action=OpenLink` with no `step=sent`.
- **Now:** call id kept on every Answer path (regression test); recovered from the ringing call or by re-reading the invite (≤ 6 s)
  when the ring-time read failed (phone just woken, no network); answer/reject retried 5× with one txn id; caller gets
  **"They answered — tap to join"** when the answer comes while its call screen is not in front.
- **Both phones need chagai.48** (the fix is on the answering side; the notification part on the calling side).

## chagai.50: "when Molly calls me, she is not redirected" — fixed
- **Cause (server + both logs, 2026-12-19):** her calls were never link calls. Her phone had **no link for the chat** (his link is
  saved privately on his account, see Storage 2), so her call button started a plain Element Call (`call.member` +
  `rtc.notification` ring, no `m.call.invite`). His phone rang and Answer opened his link — but an Element Call has no answer
  event, so her phone never knew and she stayed in the built-in call screen alone. His calls to her were fine (invite carries the link).
- **Fix:** a chat with no link of its own now uses **the link the other person's calls carry** (source `THEIRS`): read from
  their newest `m.call.invite` in the chat (refresh, every ≤ 60 s while the chat is open) and learned the moment such a call
  rings. Precedence stays: own account data > room state > theirs. So after his first call to her on .50 (or any earlier one
  still in the chat — they are read from history), her call button makes a link call, he answers, she follows.
- Room details → Calls on her phone shows the link with "It comes from the other person's calls in this chat. Tap to set your own."
  (if she saves it there, it becomes the chat's shared link — she created the chat, so she has the rights).
- **Both phones need chagai.50** for the caller part on her side (his side needs nothing new; .48+ answers correctly).

## Limits (known)
- **The other side needs Matrix Chat chagai.47 or newer** to ring + answer into the link. Stock Element X shows the classic
  call as "Unsupported call" and does not ring → the caller gets "No answer" after 60 s. Element Web rings, but answering
  tries a real WebRTC call with the placeholder SDP and fails → the caller sees "Call ended" (no redirect).
- The callee's phone must receive pushes (e.g. Molly's account had **no pusher** on 2026-12-17 — then it only rings while the
  app is open).
- If the caller's screen is not in the foreground when the answer comes in, Android may block opening the link from the
  background; since chagai.48 a "They answered — tap to join" notification appears (on a locked phone it opens the link at once).
- An **Element Call** ring from a phone that does not know the link (older than .50, or a chat where neither side ever made a
  link call) is still answered into the callee's link, and that caller is not redirected (Element Call has no answer event).
- A classic call from Element Web (no link inside) still: Answer → the chat's own link, or the chat + "set a call link" dialog.
- Only accounts on chagai.website.

Log lines: `CALLLINK step=…` and `LINKCALL step=ringing|answered|declined|no-answer|hangup|sent|…` (no links, no ids).
