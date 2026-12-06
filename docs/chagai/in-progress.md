# In progress: voice transcript in chat list

Branch: `chagai/feat/voice-transcript-in-chat-list`
Started: 2026-12-06

## What it should do

- A chat whose latest message is a voice / audio / video message shows "🎤 the text" (🎥 for a video)
  in the chat list instead of "Voice message"; "Name: 🎤 …" in a group; own voice messages too.
- The list renders at once as before; transcripts come from the phone's transcript cache or, lazily
  for rows on screen, from the server's lookup-only endpoint (never on-demand transcription).
- Fresh message: looks at 15, 30, 60, 105, 165, 240 s of age while it is the latest message; old
  message: one look; "nothing there" remembered 10 min – 24 h; 2 requests in parallel at most.
- Settings → Transcription & translation → "Show transcripts in the chat list" (default on).
- Log: `LISTTRACE kind=transcript step=…`. Detail: `TRANSCRIBE-TRANSLATE.md`.

## Changelog entry (paste into ./release.sh --notes)

The chat list now shows the transcript of a voice message: a chat whose latest message is a voice message reads "🎤 the text" instead of "Voice message" (in a group "Name: 🎤 the text"), also for audio and video messages and for your own. The list still appears at once; the text comes from the phone when it is already there, otherwise from your server within a minute or two of a new message. Switch in Settings > Transcription & translation > "Show transcripts in the chat list" (on by default).
