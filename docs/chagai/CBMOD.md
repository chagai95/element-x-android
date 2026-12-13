# Connect Bern group moderation (Matrix Chat)

Fork feature, December 2026 (card `cb-group-moderation`). Same feature in his Cinny web app; the
server is `matrix-os/web/cbmod_api.py`. **The shared contract is `matrix-os/docs/cbmod-contract.md`
(final v1, 2026-12-09)** — this app codes against it.

## What he sees

| Where | What |
|---|---|
| **Notification of a spam alert** (room "🚨 Connect Bern spam alerts") | Button **"Remove from all groups + delete"**. On the lock screen Android asks for the PIN / fingerprint first (`setAuthenticationRequired`, Android 12+; older Android delivers the tap directly). Then a notification of its own: **"Removing <name> in 5 s"** with **Undo**, counting down. No Undo → the server call → the same notification shows the result, e.g. "Removed from 4 of 5 groups, message deleted. Failed: <group> (not admin in this group)". |
| **The alert message in the alert room** | A red-bordered card under it: "Possible spam by <name> in <group>", reason + score, the same button, then the countdown / Undo / result inline. |
| **Long-press on someone else's message in a CB group** | **"Remove from all CB groups + delete"** (red). Countdown with **Undo** in a bar at the bottom of the chat, then the result for 8 s. |
| **Tap a member in a CB group** (member list or timeline avatar → member sheet) | Under "Open chat" (chagai.38, contract § 2a): "First joined <date> (<group>)", "Current membership since <date>, added by <name> / adder unknown (— probably joined by themselves)" + "(came back)", "Removed before: no / yes (<date>, by <name>, <group>)", "Admin: never / made admin by <name> on <date> / not now (was admin until …) / not visible in this group" (a group bridged to both WhatsApp and Telegram — read from `/groups` `networks`, never hard-coded), "Protected: …", "Also in N other CB groups", a tappable **"Show history in every group (N)"** (per group: date · what · by whom · how we know: "WhatsApp told us who" / "synced by the bridge, adder unknown" / "WhatsApp did not say who" / "public group, never recorded"), and **"Remove from all CB groups"** (same Undo, no message deleted). chagai.37 showed only "Added by …" / "Made admin by …" and the last 3 entries. |
| **Settings** (under Transcription & translation) | **"Connect Bern spam alerts"** switch = global account data `website.chagai.cbmod.settings.spam_alerts` (missing = ON, as the server reads it; other keys such as `suspect_alerts` are kept). |

Everything is hidden for any account the server does not let in (401/403 → hidden at once; only
`@me:chagai.website` is allowed) and for accounts on other homeservers (their token is never sent).

## How it works

- Module **`features/cbmod/api`** (fork-owned, everything lives here): `CbMod` (session/token from
  `TtHook`, access state + groups cache in prefs `chagai_cbmod`, refreshed every 30 min, 6 h after a
  "no", 60 s pause after a network error), `CbModApi` (HttpURLConnection, bearer token, base
  `https://mx.chagai.website/cbmod`), `CbModRules` (every decision), `CbTexts` (every sentence),
  `CbUndoTimer` + `CbRemovalEngine` / `CbRemoval` (one removal per person at a time; a second tap
  anywhere = ignored), `CbSettings`, `model/CbModels.kt` (lenient parsing), `ui/CbModViews.kt`,
  `notification/{CbModNotifications,CbAlerts}.kt` (button, receiver, WorkManager worker, own
  channel "Connect Bern moderation", silent).
- **Notification path:** the push resolver asks `CbAlerts.find` for each message; only a message of
  the alert room (id from `/groups` `alert_room_id`, else the room name) is looked at, then the event
  is read from the homeserver (`GET /rooms/{id}/event/{id}`, the push has only the plain text) and
  `website.chagai.cbmod.alert` parsed (≤ 6 s, else no button). The tap → `CbModActionReceiver`
  (goAsync while the 5 s run) → after the countdown `CbRemoveWorker` (unique work per person, KEEP)
  makes the call, so closing the app does not lose it. Worker is DI-free (WorkManager's reflection
  fallback; checked in work-runtime 2.11.2).
- **POST /remove body:** `event_id` and `room_id` together or both null (the member-sheet button
  sends neither). 409 "protected" and 429 read as "Not removed: …"; 401/403 hide the feature.
  `force` is never sent (no "remove an admin anyway" button yet).
- Logs: `CBMOD step=groups|access|alert-push|notification-tap|undo|removed` (tag `CbMod`).

## Upstream files touched (one-line hooks)

- `libraries/push/impl/build.gradle.kts` (+1 dep), `…/model/NotifiableMessageEvent.kt` (+1 optional
  field `cbAlert`), `…/DefaultNotifiableEventResolver.kt` (`.withCbAlert(context)` + import),
  `…/factories/NotificationCreator.kt` (2 lines + import). Fork file: `…/chagai/CbAlertAction.kt`.
- `features/messages/impl/build.gradle.kts` (+1 dep), `actionlist/model/TimelineItemAction.kt`
  (+1 entry), `TimelineItemActionComparator.kt` (+1), `actionlist/ActionListPresenter.kt` (1 line),
  `MessagesPresenter.kt` (1 branch + import), `MessagesView.kt` (snackbar slot wraps `CbUndoBar()`).
  Fork files: `actionlist/ChagaiCbModActions.kt`, `strings_chagai_cbmod_actions.xml`,
  `timeline/components/chagai/TranscribeTranslateUnderBubble.kt` (calls `CbAlertUnderBubble`).
- `features/roommembermoderation/impl/build.gradle.kts` (+1 dep), `InternalRoomMemberModerationState.kt`
  (+`roomId`), `RoomMemberModerationPresenter.kt` (1 line), `RoomMemberModerationView.kt` (param +
  `CbMemberSection(...)` call + import).
- `features/preferences/impl/build.gradle.kts` (+1 dep), `root/PreferencesRootView.kt` (1 row).

## Tests

`:features:cbmod:api:testDebugUnitTest` — alert parsing, Undo timer (undo cancels, timeout calls
once, double tap calls once, too-late undo, ticks), result texts, hiding on 401/403, CB-group
detection, settings, the contract's own examples, and the real HTTP client against a local mock
server (token, body, 409, 429, 403, URL encoding). Never against the live `/remove`.

## Not verified / limits

- Never run on a phone or emulator: the look of the card / bar / sheet section, the lock-screen
  unlock prompt (HyperOS may behave differently), WorkManager timing under the phones' battery
  managers.
- Only the newest alert in an alert-room notification gets the button (Android: one action per kind).
- WorkManager restarting the app in a fresh process without a session → "Could not remove: Not
  signed in" (the session is normally there).
- Long-press on Admins: the server refuses with 409; no "force" button.

## chagai.40 (2026-12-13) — no wait, copies deleted everywhere
- `CbUndoTimer.DEFAULT_DELAY_MS = 0`: every removal starts at once (his request "remove the wait 5
  seconds"). The timer class stays (double-tap guard; tests run it with an explicit 5 s window).
- Button / long-press label: **"Delete from all CB groups + remove user"**.
- Server (matrix-os `cbmod_lib.remove_user`, contract § 3 addition): with `event_id` it also deletes the
  same text in the other CB groups (the person's last 2 non-deleted, non-edit messages per group, trimmed
  string compare, max one per group). Response `matching_deleted[]` {room_id,name,event_id,status
  deleted|would_delete|failed,error} → `CbRemoveResult.matchingDeleted/matchingFailed` → result text
  ", same message deleted in N other groups" / ". Copy NOT deleted in: …". Opt-out `delete_matching:false`
  (the app never sends it).
- Tests: `CbInstantRemoveTest` (7).
