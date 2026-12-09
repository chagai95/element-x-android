# In progress: hide room events

Branch: `chagai/feat/hide-room-events`
Started: 2026-12-09

## What it should do

- Every chat hides room changes (joins, leaves, name/picture changes, the "N room changes" rows)
  and the WhatsApp bridge's "sent message history" / disappearing-timer notices by default.
- Room details → Chat history → "Show room events in this chat" turns them back on for that chat
  (room account data `website.chagai.timeline`, shared with Cinny).

## Changelog entry (paste into ./release.sh --notes)

Room changes and WhatsApp "sent message history" notices are hidden in every chat; turn them on per chat in the chat's details (Show room events in this chat)
