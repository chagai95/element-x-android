# Muted chats stay out of the main chat list

Asked 2026-11-26: *"The chess chat and other chats that are muted are showing at the top of my
list every time … put them in some place lower, or just don't show them at all. When I search, I
want to be able to find them."*

## What the user sees

| Where | Muted chats |
|---|---|
| Main list (no chip) | left out |
| **Unread**, **People**, **Rooms** chips | left out (a muted chat with unread messages is exactly the noise) |
| **Muted** chip (new, after Favorites) | only muted chats, newest first; combines with Unread / People / Rooms / Favorites |
| **Favorites** chip | untouched — a muted favourite is listed |
| **Invites** chip, invitations in the main list | untouched — an invitation is never hidden |
| Search (magnifier), share / forward pickers, spaces tab | untouched — muted chats are found as before |
| A space selected as filter | same rule as the main list |

"Muted" = the room's notification mode is **Mute** (bell-off icon). "Mentions only" is not muted.
A muted chat with a mention stays hidden: Mute means no notification at all in this app, and that
is unchanged. Nothing is written to the server: no tag, no push rule. Other clients are unaffected.

## What was there already (v26.09.4, Rust SDK 26.09.26)

- The list comes from the SDK's room list service with dynamic filters. Filter kinds available:
  All, Any, NonSpace, Space, NonLeft, Joined, ReadReceipts (unread / mentions), Favourite,
  NonFavorite, **LowPriority, NonLowPriority**, Invite, Category, None, NormalizedMatchRoomName,
  FuzzyMatchRoomName, Identifiers, DeduplicateVersions. **There is no "muted" filter and no "not"
  filter.**
- Low priority (`m.lowpriority` tag): the SDK filters exist and the translated strings
  `screen_roomlist_filter_low_priority*` are already in the resources, but this app version has no
  Kotlin code using them. Not used here: it is a *tag*, and using it would mean retagging rooms on
  the server. A low-priority chip can be added later in a few lines if wanted.
- Every list row already carries the room's own notification mode
  (`RoomInfo.userDefinedNotificationMode`, the SDK's cached value — it draws the bell-off icon), and
  the list is already rebuilt when the push rules change (`notificationSettingsChangeFlow`).

## How it works

All logic is in `features/home/impl/.../chagai/MutedChats.kt` (pure functions), wired into
`RoomListDataSource`.

1. **Mode from the chips** (`MutedChats.modeFor`): Muted selected → `OnlyMuted`; Favourites or
   Invites selected → `ShowAll`; anything else → `HideMuted`.
2. **HideMuted** — the SDK cannot exclude, so the rows are dropped client-side: one pass over the
   *loaded* rows on the computation dispatcher, before the diff cache. A row is muted when its own
   mode is MUTE **or** its id is in the muted-id set (below). No per-row lookup.
   Because the SDK loads pages by position in *its* list, the data source keeps the mapping from
   shown rows to SDK positions (`VisibleChats.rawRange`) for `updateVisibleRange`, and asks for more
   pages while fewer than 20 rows are left to show (`needsMoreRows`, once per list size, so it stops
   when the SDK has nothing more).
3. **OnlyMuted** — done by the SDK: the chip adds `Identifiers(<muted room ids>)` to the filter, so
   it is exact and paginated however many chats there are.
4. **Muted-id set** (`MutedChats.loadMutedIds`): rooms with a rule of their own
   (`getRoomsWithUserDefinedRules`) whose mode is MUTE (`getRoomNotificationSettings`). Read from the
   SDK's in-memory push rules, off the main thread, once at start and after each push-rule change
   (debounced 0.5 s). It backs up the per-row value (a row not refreshed yet) and feeds the chip.

## Verify

- `:features:home:impl:testDebugUnitTest` → `MutedChatsTest` (default hides, unread+muted,
  mention+muted, favourite+muted, invitation, Muted chip filter, mute/unmute follows, first page all
  muted loads more, visible-range translation, search includes muted).
- On the phone: a muted chat that just received a message is not in the list; chip **Muted** shows
  it; search finds it; unmute → it is back at its place.
