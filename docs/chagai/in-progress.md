# In progress: smart translate button

Branch: `chagai/feat/smart-translate-button`
Started: 2026-12-08

## What it should do

- The "Translate" button under messages is off by default; on per chat ("Show Translate button in
  this chat", room account data `website.chagai.translate`, shared with Cinny).
- Where on: only under messages surely in a language he does not read (on-phone check; languages
  he reads = global account data `website.chagai.translate.settings`, default en/de/he).
- Long-press → Translate always works (text and transcripts). A showing translation stays.
- Detail: `TRANSCRIBE-TRANSLATE.md` § "The smart Translate button".

## Changelog entry (paste into ./release.sh --notes)

smart translate button
