# In progress: locked phone call screen opens after unlock

Branch: `chagai/fix/locked-phone-call-screen-opens-after-unlock`
Started: 2026-12-05

## What it should do

- On a locked phone, "Open WhatsApp" / "Open link" / "Open the chat instead" on the call screen
  keeps the call screen up (quiet, "Unlock to open …") and asks for the unlock.
- Unlocked: open the target, then end the ring, mark the chat read, close.
- Unlock cancelled: ring on for what is left of the 40 seconds; timeout → "Missed", chat unread.
- Not locked: exactly as before. Dismiss: unchanged.

## Changelog entry (paste into ./release.sh --notes)

Call screen on a locked phone: Open WhatsApp / Open link (tap or swipe) and Open the chat now keep the call on screen, quiet, with "Unlock to open …", and open as soon as you unlock. Cancel the unlock and it rings on; nothing is marked read or lost until it has really opened.
