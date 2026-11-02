# In progress: ring from the server

Branch: `chagai/feat/ring-from-the-server`
Started: 2026-11-02

## What it should do

- Chagai: "Can't you make it ring on my matrix account as well? Send another event type?"
- the website call button (and anything else using `ring-phone.py`) rings SchildiChat via a
  legacy `m.call.invite`, which Element-X-descended apps ignore — they only ring MatrixRTC
  rooms with an active call, which a wake-the-human ring never has
- so the fork gets its own ring event: `📞 RING: <reason>` + a metadata line (id, sent, ttl),
  posted by the server into the callbot DM; the app rings it through the real alarm path
- delivered twice on purpose — push (screen off) and the room-list observer (push broken) —
  a ledger makes that one ring, not two; past sent+ttl it stays deliberately quiet and says so
- only @me and @callbot may ring; anyone else's ring-shaped message is ignored

## Changelog entry (paste into ./release.sh --notes)

The server can now ring this app directly: the website's "call me" button and the reminder
system can make the phone ring like an alarm on your Matrix account too — not just on apps
that still understand old-style calls. A ring that arrives too late stays quiet and leaves a
note instead, and only you (or your own server) can trigger one.
