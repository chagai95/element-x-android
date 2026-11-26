# "Open chat" from a member (chagai.27)

Tap a member in a group → the sheet has **Open chat** under *View profile*. It goes straight to
the one-to-one chat that **already exists** with that person. It never creates a room, never
invites, never sends anything. The profile screen's **Message** button uses the same lookup.

## Why the SDK's own lookup is not enough

`MatrixClient.findDM(userId)` only reads the account's direct-chat list (`m.direct`) for exactly
that Matrix id. On his server almost everybody is a **bridge puppet**, and WhatsApp people have two
ids:

- `@whatsapp_<phone>` — the old id. The direct-chat list still files the private chat under it.
- `@whatsapp_lid-<lid>` — the id since the bridge's "LID" migration (v26.10). This is who sits in
  groups (92 % of his group members) **and** who the private chat now contains; the phone-number
  puppet *left* the private chat ("Migrating to LIDs").

So for a member tapped in a group, `findDM` says "no chat" although the chat is right there
(measured on his account: 3,447 private chats moved to the LID id, 134 LID ids in the list).

## The lookup (read-only, all on the phone)

`libraries/matrix/api/.../chagai/ExistingChat.kt` (pure logic, tested) +
`libraries/matrix/impl/.../chagai/DefaultExistingChatFinder.kt` (the requests).

1. **Shared rooms**: `GET /_matrix/client/v1/mutual_rooms?user_id=…` (Matrix 1.x, his Synapse has
   it) → the rooms both are in. More than 150 → skip (that is one of his own puppets).
2. Keep rooms with **≤ 5 joined members** (count from the SDK; for a room the phone has not synced,
   `GET /v1/room_summary/{id}`, at most 25 times), smallest first, at most 12.
3. For each, `GET /rooms/{id}/state` and decide (`ExistingChatLogic.isChatWith`):
   - he is joined;
   - bridged room (`m.bridge` / `uk.half-shot.bridge`): the bridge must say
     `com.beeper.room_type = dm` (a WhatsApp *group* of two people is not a private chat), and the
     person is the only other human (bots = `bridgebot` + `io.element.functional_members`) **or**
     the bridge channel id names them (`<lid>@lid`, `<phone>@s.whatsapp.net`, Telegram
     `user:<id>`, Signal uuid) — most bridges keep his own puppet in his private chats too;
   - plain Matrix room: exactly the two of them and a member event with `is_direct`.
4. Nothing yet → the rooms the **direct-chat list** names for exactly that id, same check, but a
   person who has *left* a bridged private chat still counts when one human is left in it. That is
   the phone-number puppet → migrated chat case, and plain Matrix direct chats.
5. Exactly one room must qualify. Zero or several → "No chat with this person yet". No answer from
   the server → "could not check".

The token is the session's own and only goes to the session's own homeserver (https only). Results
are remembered for 5 min (found) / 30 s (none).

## Verified against the live server (2026-11-26, read-only prototype of the same steps)

| tapped | result |
|---|---|
| WhatsApp LID puppet from the group in his screenshot | her private WhatsApp chat (17 shared rooms, 1 small) |
| the same person's phone-number puppet | the same chat, via the direct-chat list |
| a WhatsApp group member he never chatted with | none |
| Telegram / Signal / Instagram partner | their private chat |
| his own Telegram puppet | Saved Messages; his own Signal / Instagram / WhatsApp puppets: none |
| a plain Matrix user | their direct chat |
| second account (no double puppet), same WhatsApp person | that account's own chat with her |

Coverage of the phone-number case on his account: of 2,074 group members still shown under a
phone-number id, 612 have a private chat under the LID id; 611 are reachable through the list.

## Known limits

- A person shown under a phone-number id whose private chat was created *after* the migration and
  never got a list entry is not found (1 such person today). The mapping phone ↔ LID exists only in
  the bridge database; a tiny server lookup could close this and was deliberately not built.
- The second account's direct-chat list is not maintained by the bridge, so there only step 1–3 work.
- Not tested on a device.

## UI

`features/roommembermoderation/impl/.../chagai/OpenChat.kt`: the row is shown under *View profile*
as soon as the sheet opens — "Open chat (looking for it…)" (disabled) → **Open chat** /
"No chat with this person yet" (disabled) / "Open chat (could not check, no connection?)"
(disabled). Not shown for himself. A tap closes the sheet and opens the chat on top of the group
(Back returns to the group).
