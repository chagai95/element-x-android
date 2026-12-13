# In progress: cb instant remove + delete same message everywhere

Branch: `chagai/feat/cb-instant-remove-delete-same-message-everywhere`
Started: 2026-12-13 — done, see CBMOD.md § chagai.40

## What it should do

- No 5-second wait before "remove from all Connect Bern groups" (notification, alert card, long-press, member sheet).
- Button "Delete from all CB groups + remove user"; result also says in how many other groups the same message was deleted (server does it).

## Changelog entry (paste into ./release.sh --notes)

Connect Bern: no 5-second wait; one tap also deletes the same spam message in the other groups
