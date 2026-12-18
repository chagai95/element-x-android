# Push notifications in Matrix Chat

How a message on `chagai.website` ends up waking this app, what can break, and what to tap.

---

## The short version

Matrix Chat is built from the **fdroid flavour** of Element X, which has **no Firebase**
(Element's Firebase project is bound to *their* package id and cannot work under
`website.chagai.matrixchat`). So the app uses **UnifiedPush**: an open standard where a small
separate app on the phone — a **distributor** — holds the one permanent connection, and every
app that wants push borrows it.

```
  someone posts a message
        │
        ▼
  Synapse (mx.chagai.website)
        │   POST /_matrix/push/v1/notify   {event_id, room_id}      ← no message content
        ▼
  push gateway        (matrix.gateway.unifiedpush.org — see "the wrong machine" below)
        │
        ▼
  distributor app on the phone   (ntfy)
        │   Android broadcast
        ▼
  Matrix Chat  ──── fetches the event from the homeserver ────▶ shows the notification
```

Three things must all be true:

1. a **distributor app** is installed (ntfy, NextPush, Conversations, Sunup — any of them);
2. Matrix Chat has **chosen** that distributor and got an *endpoint* URL back from it;
3. Matrix Chat has **registered a pusher** on the homeserver pointing at the matching gateway.

If any one is missing, the phone stays silent and — in stock Element X — nothing tells you.

---

## What the app does automatically

On every app start, `DefaultPushService.ensurePusherIsRegistered()` runs:

- no push provider chosen yet → take the first one that has a distributor;
- provider chosen but no distributor → take the first available distributor;
- already set up → re-register, so a pusher deleted server-side comes back.

Registering with a distributor means: `UnifiedPush.saveDistributor()` + `UnifiedPush.register()`,
then waiting (up to 30 s) for the distributor to hand back an **endpoint** such as
`https://ntfy.sh/upAbCdEf?up=1`.

### How the gateway is derived from the endpoint

Upstream takes the endpoint's host and asks `https://<host>/_matrix/push/v1/notify` for a
discovery document. A UnifiedPush-aware server answers:

```json
{"unifiedpush": {"gateway": "matrix"}}
```

…and that URL becomes the pusher's gateway; otherwise it falls back to the public
`https://matrix.gateway.unifiedpush.org/_matrix/push/v1/notify`, which relays to the endpoint
for you.

**That derivation asks the wrong machine.** The gateway has to be reachable by the
**homeserver**, and the phone has no idea what the homeserver can reach. On `chagai.website`
the two disagree badly:

| From | → `ntfy.sh` | → `matrix.gateway.unifiedpush.org` |
|---|---|---|
| the phone | fine | fine |
| the host (IPv6) | fine | fine |
| the host (IPv4) | **unreachable** — TCP 80 and 443 both black-hole | fine |
| inside the `matrix-synapse` container | **impossible** — Docker here has no IPv6 at all | **200 OK** |

So a pusher pointing at `https://ntfy.sh/_matrix/push/v1/notify` can never be delivered by this
homeserver. Other accounts on the server that use ntfy.sh prove it: their pushers carry a
`failing_since` timestamp.

The fork therefore **forces** the gateway to the public UnifiedPush one
(`UnifiedPushConfig.FORCED_PUSH_GATEWAY_HTTP_URL`). It is reachable from Synapse, and it
relays to whatever endpoint the distributor handed out — ntfy.sh included. The payload is
identical either way.

### What actually travels over the gateway

The pusher is registered with `format = EVENT_ID_ONLY`. The homeserver sends only the
**event id, room id and unread counts** — never the message text, never the sender's name. The
app then fetches the event itself over its normal authenticated connection. So neither ntfy.sh
nor any other gateway ever sees message content.

---

## Three fork fixes (26.09.4-chagai.11)

Found while debugging "no distributors have been configured" on a phone that clearly had ntfy
installed, with **zero** pushers registered on the homeserver for this app.

1. **A session that is not verified no longer blocks push registration.**
   Upstream refuses to register a pusher until `sessionVerifiedStatus == Verified`. Signing in
   with a password and skipping verification therefore leaves the homeserver with *nowhere to
   send a notification*, permanently and silently. A pusher carries no secrets (event-id-only)
   and an unverified session can still display notifications, so the fork only waits while the
   verification status is still `Unknown`.
   *`DefaultPushService.ensurePusherIsRegistered`, `LoggedInPresenter`.*

2. **The push gateway is one the homeserver can actually reach.**
   See the table above. `UnifiedPushConfig.FORCED_PUSH_GATEWAY_HTTP_URL` pins it to the public
   UnifiedPush matrix gateway; set it back to `null` once a distributor server the homeserver
   can reach directly is in use.
   *`UnifiedPushConfig`, `DefaultUnifiedPushGatewayUrlResolver`.*

3. **The pusher is filed under this app's own id.**
   `PUSHER_APP_ID` defaulted to upstream's `im.vector.app.android`, so Matrix Chat and a real
   Element X on the same account landed in the same pusher slot. It is now
   `website.chagai.matrixchat`.
   *`BuildTimeConfig.PUSHER_APP_ID_RELEASE`.*

Plus: **Settings → Notifications → Push notification method** is now always visible when a
distributor exists (upstream hid it whenever there was exactly one and it was already selected),
so you can always see *which* app is carrying your notifications.

---

## Two routes: Firebase (gplay flavour) and UnifiedPush (2026-11-21)

From 2026-11-21 the fork can be built as the **gplay** flavour, which carries *both* push
providers side by side; the user picks one in **Settings → Notifications → Push notification
method**. `./release.sh` picks gplay automatically once the Firebase overlay exists, else fdroid.

```
 Firebase route                                   UnifiedPush route
 Synapse ─POST─▶ mx.chagai.website/_matrix/push    Synapse ─POST─▶ matrix.gateway.unifiedpush.org
   (his own Sygnal, holds the FCM key)               ─▶ ntfy.sh ─▶ ntfy app on the phone
   ─▶ Google FCM ─▶ Play services ─▶ Matrix Chat      ─▶ Matrix Chat
```

What the fork changes for it (config only, no upstream logic touched):

| File | Change |
|---|---|
| `app/src/gplay/res/values/firebase_chagai.xml` | **generated** by `tools/chagai/firebase_overlay.py <google-services.json>`; app resources beat the library's, so Element's `vector-alpha` project is replaced without editing upstream files |
| `FirebaseConfig.PUSHER_HTTP_URL` | `https://mx.chagai.website/_matrix/push/v1/notify` (his own Sygnal; matrix.org's Sygnal only knows Element's own Firebase project). Until chagai.46 it was `…/sygnal/_matrix/push/v1/notify`, which **Synapse refuses** ("'url' must have a path of '/_matrix/push/v1/notify'") — no Firebase pusher was ever registered. |
| `release.sh` | `--flavor gplay|fdroid` (default gplay when the overlay exists) and `--no-push` |

Server side: Sygnal v0.17.0 runs from the playbook at path `/sygnal` on `mx.chagai.website` (no
new DNS/cert). The FCM app `website.chagai.matrixchat` needs the Firebase **service-account** key
in `/matrix/sygnal/data/firebase-service-account.json`; the one-shot
`~/matrix-os/staged/fcm-push-20261121/finish.sh` installs it, adds the Sygnal app, regenerates the
overlay and commits it. Without the overlay, gplay must not be shipped: it would talk to Element's
Firebase project and every FCM registration would fail.

**Live since 2026-11-22 (chagai.20).** Firebase project `matrix-eabb0`, Sygnal app
`website.chagai.matrixchat` loaded, key proven against Google. From chagai.20 on, releases are the
**gplay** flavour (default once the overlay exists); same signing key and a higher versionCode, so
F-Droid and the in-app updater treat it as a normal update over the old fdroid build. To check a
phone that switched to Firebase: its pusher on the homeserver has url
`https://mx.chagai.website/_matrix/push/v1/notify` (from chagai.46; see below) and an FCM token (not a URL) as pushkey,
and `journalctl -u matrix-sygnal` shows `Handled request … 200` per message.

Note (2026-11-21): `ntfy.sh` **is** reachable again from the host (IPv4 + IPv6) and from inside
the Synapse container. The forced public UnifiedPush gateway is kept anyway — it works, and it
removes the dependency on this box's flaky route to ntfy.sh.

## On the phone — the setup, once

1. Install a UnifiedPush distributor. **ntfy** (F-Droid or Play) is the one in use here.
2. Open ntfy once and let it run. Own server: Settings → Manage users → add
   `https://matrix.chagai.website` / `chagai` / password, then Settings → Default server →
   `https://matrix.chagai.website` (see "Own ntfy server"). It needs **no account and no subscription** to act as
   a distributor.
3. Battery: Android must not kill ntfy. Settings → Apps → ntfy → Battery → **Unrestricted**.
   (On Xiaomi/HyperOS also pin it in Recents and allow Autostart.)
4. Open Matrix Chat. Within a few seconds it registers by itself.
5. Check: **Settings → Notifications → Troubleshoot notifications** → *Run tests*. Everything
   should be green, including *Test push gateway* and *Test Push loop back*.

If step 4 did not happen (older build, or ntfy was asleep):
**Settings → Notifications → Push notification method → ntfy**.

---

## Reading the Troubleshoot screen

| Check | What it really means |
|---|---|
| **Check permissions** | Android's POST_NOTIFICATIONS grant. |
| **Display notification** | Local only — proves the channel works, nothing about push. |
| **Push provider support** | Which transports this *build* contains. `UnifiedPush` for the fdroid flavour. |
| **Current push provider** | A provider **and** a distributor are stored. "…but no distributors have been configured" = registration with the distributor never completed. |
| **Check UnifiedPush** | How many distributor apps are installed. Green here while the line above is red means: it found ntfy but never managed to register with it. |
| **Test push gateway** | Sends a test notify to the stored gateway URL. "No current push provider" = nothing stored yet. |
| **Test Push loop back** | Full round trip: homeserver → gateway → distributor → app, within 10 s. |

Server-side confirmation (read-only, on the box):

```sql
select app_id, app_display_name, left(pushkey, 50), to_timestamp(ts/1000), failing_since
from pushers where user_name = '@me:chagai.website';
```

A working Matrix Chat has a row with `app_id = website.chagai.matrixchat` and a `pushkey`
that is the ntfy endpoint URL. No row = the server has nowhere to push, and no amount of
phone-side fiddling will help.

---

## Own ntfy server (live since 2026-11-21 evening)

After a ~40 min silence on 2026-11-21 (19:16–19:57 UTC; most likely ntfy.sh refused a message, the
gateway answered `rejected`, and Synapse deleted the pusher) he approved running his own ntfy.

| | |
|---|---|
| Server | **`https://matrix.chagai.website`** (ntfy v2.32.0, playbook role `ntfy`, container `matrix-ntfy`) |
| Matrix gateway | `https://matrix.chagai.website/_matrix/push/v1/notify` — discovery answers `{"unifiedpush":{"gateway":"matrix"}}` |
| Access | `auth-default-access: deny-all`; anonymous may only **write** to `up*` topics; user **`chagai`** (admin) reads. Password in `~/matrix-os/data/secrets/ntfy-chagai.txt` |
| Why that hostname | ntfy refuses a sub-path (`base-url must not have a path`), so `mx.chagai.website/ntfy` is impossible; `matrix.chagai.website` already had an A record and Traefik served nothing there; `ntfy.chagai.website` would need a new DNS record at Gandi. |
| Never "rejected" | `visitor-subscriber-rate-limiting` is off (default), so the 507 → `rejected` path of ntfy.sh cannot happen. The only `rejected` our ntfy gives is for a pushkey that is **not** on `matrix.chagai.website` (an ntfy.sh endpoint sent to our gateway). |

Verified 2026-11-21 with curl: health 200, LE certificate, anonymous publish to other topics 403,
anonymous read of `up*` 403, anonymous publish to `up*` 200, user read 200, wrong password 401;
POST notify **from inside the Synapse container** to the public URL → `{"rejected":[]}` and the
message lands on the topic; same through `matrix.gateway.unifiedpush.org` (what chagai.16 uses).

**chagai.16 needs no change** to use it: the forced public gateway relays to whatever endpoint the
distributor hands out, our server included.

**Done in chagai.17** (`chagai/OwnPushServer.kt`, applied in `onNewEndpoint`): stop depending on the public gateway when the endpoint is
ours. In `DefaultUnifiedPushGatewayUrlResolver.resolve()` (or `UnifiedPushConfig`): if the
distributor endpoint starts with `https://matrix.chagai.website/`, use
`https://matrix.chagai.website/_matrix/push/v1/notify`; otherwise keep the forced public gateway.
Never send an ntfy.sh endpoint to our gateway (it would answer `rejected` → pusher deleted).
`resolve()` gets `instance`, not the endpoint — read it from `UnifiedPushStore.getEndpoint(instance)`
or pass it through from `onNewEndpoint`.

One caveat worth knowing: when a gateway answers `{"rejected": [...]}` — which ntfy does with
`507 cannot publish to UnifiedPush topic without previously active subscriber` if the ntfy app
has been off the network for a long time — Synapse **deletes** that pusher. The app re-creates
it the next time the app starts, so this heals itself — but it is why a phone that was off the
network for days can need the app force-stopped and reopened once.

---

## Missed notifications on 2026-11-22 — the cause (read-only investigation)

Card `matrix-push-notifications`. **The phone was still on public ntfy.sh, not on our own ntfy.**
Twice that day ntfy.sh refused one push, the public gateway (`matrix.gateway.unifiedpush.org`)
answered `rejected`, and Synapse **deleted the pusher**. Everything sent until the app's 15-min
re-register (chagai.16) brought it back was never pushed:

| Pusher deleted (`deleted_pushers` stream) | Window without pushes | Never pushed |
|---|---|---|
| 107820 | 17:39:44 → 17:46:28 UTC | 7 messages (Sofia, Annie) |
| 107836 | 20:33:57 → 20:43:50 UTC | 6 messages (Molly, "Home" group) |
| 107719 (11-21, known) | ~18:16 → 18:57 UTC | 5 messages incl. a WhatsApp call |

The first missed event of each window is most likely the refused push itself. Over 08:59–20:52:
194 messages should have notified, 181 reached ntfy.sh, 13 never left the server (all inside the
two windows). The app woke for 182 of 185 delivered pushes within 60 s; the other 3 were
delivered while the phone was offline (18:19–18:42, no requests at all, new mobile IP after).
Push rules are fine: `wa-history-notice-silence` needs `msgtype=m.notice` **and** the bridge's
`message_history_notice` marker (silenced exactly 1 event); no room with a miss is muted; the
only rule change that week was his own mute of "Day Trips & Excursions". ntfy.sh visibly
rate-limits (429) UnifiedPush topics from this server (seen on another user's pushers); his topic
takes ~500 pushes a day, mostly badge counts. Synapse logs at WARNING, so the INFO line
"Pushkey … was rejected: removing" is never written; the deletion is only visible in
`deleted_pushers` (no timestamp — bracket it with neighbouring stream ids / ntfy.sh's cache).

**Fix: switch the phone to our own ntfy** (steps in "On the phone" above: ntfy → Manage users →
`https://matrix.chagai.website` / `chagai`; Default server → same; delete the old ntfy.sh
"Matrix Chat" subscription; reopen Matrix Chat; Troubleshoot → Run tests). chagai.17+ then
registers `https://matrix.chagai.website/_matrix/push/v1/notify`, which never rejects a valid
`up*` topic, so Synapse stops deleting the pusher. Confirm: the pusher's pushkey starts with
`https://matrix.chagai.website/up`. `applogs-scan.py` reports which one the phone is on.

Seen in passing: a stock Element X on a "realme RMX3741" (device KQYKHKNAUT) got an FCM pusher
for `@me` on 2026-11-22 16:42 — ask him whether that is his.

## Live logs (chagai.18) — the app's logs on the server

The app ships its own logs (see FORK_CHANGES §9 "Live logs" and §8 "PUSHTRACE"):

```
app (WorkManager, 15 min / 30 s after a push problem / at once after a crash)
  └─ POST https://mx.chagai.website/rageshake/<secret>/api/applogs   gzip chunk + X-Device-Id, X-Log-Name, X-Log-Offset, X-Reason, X-App-Version…
       └─ matrix-rageshake-receiver (matrix-os/bin/rageshake-receiver.py)
            └─ matrix-os/data/applogs/<device>/<YYYY-MM-DD>/<file>.gz   (appended gzip members; zcat reads them)
               matrix-os/data/applogs/<device>/uploads.jsonl            (one line per upload)
               retention 14 days, 2 GB cap (oldest days first), checked every 10 min
```

- **Read them:** dashboard `http://chagai.website:8772/applogs` (same BasicAuth): devices, days,
  files, a grep box (`PUSHTRACE`, `ERROR`, an event id), plain-text links for agents.
- **Analyse:** `matrix-os/bin/applogs-scan.py [--hours 24] [--json]` — crashes, ERROR lines grouped,
  every push received and what became of it (shown / dropped + reason / failed / *no outcome*),
  notifications posted into a blocked app or channel, the phone's last status line, his pusher
  (present? own ntfy or ntfy.sh? deleted by Synapse since the last scan?) and **pushes the ntfy
  topic really delivered that the app never logged as received**. Daily 07:45 via
  `matrix-applogs-scan.timer` with `--card`: posts to card `matrix-chat-live-logs` only when
  something is abnormal.
- Trace a missing notification: find the event id in the room → `/applogs/<device>/<day>/…?q=<event id>`
  → `received` (did the push arrive?) → `result` (resolved? filtered by push rules?) → `shown`
  (tag = room id, channel, `appEnabled`, `channelImportance`) or `dropped reason=…` → later
  `cancelled by=…` (which code path removed it, e.g. `ReadElsewhere…`).
- Grep line format: `PUSHTRACE kind=<step> event=$… room=!… via=<provider> …` (see `PushTrace.kt`).

## 2026-11-22 evening — switch confirmed
Phone (chagai.17) registered `https://matrix.chagai.website/up…?up=1` with gateway
`https://matrix.chagai.website/_matrix/push/v1/notify` at 21:34 UTC; the ntfy.sh pusher was replaced.
The own-gateway path from chagai.17 is therefore proven in the field. FluffyChat (other account)
still on ntfy.sh until it re-registers. Bridged WhatsApp calls reach the push service 1–3 s after
WhatsApp's own timestamp; phone-side time to be measured with chagai.18 PUSHTRACE.

## Calls: how fast, and the Android "VoIP push" (chagai.21, 2026-11-22)

**There is no VoIP push on Android.** iOS has PushKit, a separate channel for calls. Android's
equivalent is an FCM message sent with **priority HIGH**: it wakes the phone out of Doze at once
and lets the app start a foreground service (the ring) for a few seconds. With UnifiedPush the ntfy
app's own always-open connection plays that role; the app is then allowed to start the ring service
only if Matrix Chat's battery setting is "No restrictions" (otherwise it goes through an exact
alarm, also immediate).

**Server side (measured, read-only):** Synapse sets `prio: high` whenever the push rule's actions
include a sound or highlight tweak (or the event is encrypted) — `httppusher._build_notification_dict`.
Sygnal maps `prio != low` → FCM `android.priority = high` (v1 API). Bridged WhatsApp calls are
`m.text` "Incoming call. Use the WhatsApp app to answer." with `com.beeper.action_message.type=call`;
WhatsApp → Synapse 0.4–2 s, Synapse → our ntfy < 1 s, all `prio: high`. Badge (count-only) pushes
carry no prio, so Sygnal sends them HIGH too (~500/day) — FCM may in time deprioritise an app whose
high-priority messages mostly show nothing; ntfy has no such rule.

**Push rules added for @me (client API, 2026-11-22; record + undo `matrix-os/data/pushrules/call-ring-rules.json`):**
- `chagai-bridged-call-ring` (override, top): bridged call notices → notify + sound. Already high
  before via `.m.rule.message`; now pinned, and it also rings in a muted chat (as WhatsApp does).
- `chagai-rtc-ring-{me,room}`, `chagai-rtc-msc4075-ring-{me,room}` (override, after the room
  mutes): Element Call ring events (`m.rtc.notification`, `org.matrix.msc4075.rtc.notification`)
  mentioning @me / the room → notify + sound ring. Synapse's own MSC4075 rules are off here
  (`msc4075_enabled: false`), so in an unencrypted room these events never pushed at all.

**Other bridges' calls (2026-11-23, record + undo `matrix-os/data/pushrules/bridge-call-rules-20261123.json`):**
Signal "Incoming call" and Telegram "Started a call" (both m.notice) and Meta call logs carry
`com.beeper.action_message.type=call`, so `chagai-bridged-call-ring` (above
`.m.rule.suppress_notices`) already pushes them high. Teams' "📲 Incoming call from <name>" has no
such field → new `chagai-teams-call-ring` (sender `@msteams_*` + body `Incoming call from *`).

**Phone side — where the time went, and the fixes:**

| Step | Before | chagai.21 |
|---|---|---|
| push → app (ntfy / FCM) | instant if ntfy + Matrix Chat may run in background | unchanged; checklist now also checks ntfy's battery |
| app → fetch the message (WorkManager job + Rust SDK) | typically 1–3 s, longer cold | unchanged for ordinary chats; **skipped** for "Ring like a call" chats (early ring from the bare push) |
| message → ring code | `sendBroadcast` through the system queue | direct in-process call |
| ring service start | refused without exemption → exact alarm (150 ms) | unchanged |
| loudness | 40 % fading to 100 % over 10 s | full from the first second |

**Measure on the phone:** `/applogs/<device>/<day>/…?q=kind=ring` — `step=decided` (ring decided,
`msSincePush` = since the push reached the app, `msSinceSent` = since the sender's clock), then
`service-started` or `alarm-trampoline`, `sound-on`; early rings add `refined` / `early-stopped`.

**Not done (option for later):** a server-side "ring pinger" that sends a tiny extra push (with
"this is a call" in it) the moment a bridged call notice lands, so ordinary chats skip the fetch
too. Only worth it if the PUSHTRACE timings show the fetch step dominating.

## Firebase pusher URL fix (2026-12-18, chagai.46)

Synapse only accepts an HTTP pusher whose URL **path is exactly** `/_matrix/push/v1/notify`. The
playbook serves Sygnal under `/sygnal/` on `mx.chagai.website`, so every Firebase registration
before chagai.46 was refused by Synapse with `M_MISSING_PARAM` and the phone had **no pusher at all**.
Server: a hand-made Traefik file route (`/matrix/traefik/config/sygnal-push-root.yml`,
`Host(mx.chagai.website) && PathPrefix(/_matrix/push/)`, priority 100 → `matrix-sygnal@docker`)
exposes the same Sygnal at `https://mx.chagai.website/_matrix/push/v1/notify` (Synapse itself does
not serve `/_matrix/push/`; it answered 404 there). The old `/sygnal/` route still works.
App: `FirebaseConfig.PUSHER_HTTP_URL` points there. The app re-registers its pusher on start and
every 15 min, so an updated phone gets a pusher without any action.
